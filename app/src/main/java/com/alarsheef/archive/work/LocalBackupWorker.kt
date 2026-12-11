package com.alarsheef.archive.work

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore.Downloads
import android.provider.MediaStore.MediaColumns
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.alarsheef.archive.data.repository.ArchiveRepository
import com.alarsheef.archive.porter.ArchivePorter
import com.alarsheef.archive.porter.PorterResult
import com.alarsheef.archive.settings.SettingsPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipFile

/**
 * نسخ احتياطي بالخلفية: يصدّر الأرشيف إلى ZIP في ذاكرة التطبيق ويفحصه، ثم ينسخه إلى مجلد
 * الوجهة ويتأكد من وصوله كاملًا، وعندها فقط يُسجَّل وقت النسخة وتُحذف النسخ القديمة.
 * لا تعمل نسختان معًا، والملف الناقص يُحذف عند الفشل أو الإلغاء.
 */
class LocalBackupWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        LOCK.withLock {
            val prefs = SettingsPreferences(applicationContext)
            if (!prefs.backupEnabled.first()) return@withLock Result.success()

            val manual = inputData.getBoolean(KEY_MANUAL, false)
            val last = prefs.lastBackupAt.first()
            val now = System.currentTimeMillis()
            val weekly = prefs.backupFrequency.first() == "weekly"
            val needed = if (manual) now - last !in 0..MANUAL_GAP_MS
            else BackupScheduler.dueAt(last, now, weekly) <= now

            val ok = !needed || backUp(prefs)
            // يثبّت موعد الدورة التالية؛ الفشل يُعاد بعد ساعة بدل انتظار يوم كامل
            if (prefs.backupEnabled.first()) {
                BackupScheduler.schedule(applicationContext, if (ok) 0L else RETRY_MS)
            }
            Result.success()
        }
    }

    private suspend fun backUp(prefs: SettingsPreferences): Boolean {
        val temp = File(applicationContext.cacheDir, "backup-export.zip")
        try {
            val repository = ArchiveRepository(applicationContext)
            val images = repository.allForExport()
            // أرشيف فارغ لا يُنسخ: لا قيمة له وقد يزيح نسخًا سليمة
            if (images.isEmpty()) return false
            val result = ArchivePorter(applicationContext, repository).exportTo(Uri.fromFile(temp), images, withReadings = true)
            if (result !is PorterResult.Success || result.count == 0) return false
            check(ZipFile(temp).use { it.size() } == result.count + 1) { "ملف التصدير ناقص" }

            val target = openTarget(prefs)
            copyTo(target, temp)
            prefs.setLastBackupAt(System.currentTimeMillis())
            Log.i(TAG, "اكتملت النسخة: ${result.count} ملفًا، ${temp.length()} بايت")
            runCatching { target.prune() }.onFailure { Log.w(TAG, "تنظيف النسخ القديمة: ${it.message}") }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "فشلت النسخة: ${e.javaClass.simpleName}: ${e.message}")
            return false
        } finally {
            temp.delete()
        }
    }

    private suspend fun copyTo(target: BackupTarget, source: File) {
        val uri = target.create("$BACKUP_PREFIX${System.currentTimeMillis()}.zip")
        var done = false
        try {
            val out = applicationContext.contentResolver.openOutputStream(uri) ?: error("تعذّر فتح الوجهة")
            out.use { o ->
                source.inputStream().use { input ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        o.write(buffer, 0, n)
                    }
                }
            }
            val size = sizeOf(applicationContext, uri)
            // بعض المجلدات السحابية لا تعلن الحجم فورًا
            check(size < 0 || size == source.length()) { "لم تصل النسخة كاملة: $size" }
            check(isCompleteZip(applicationContext, uri) != false) { "نهاية النسخة ناقصة" }
            target.publish(uri)
            done = true
        } finally {
            if (!done) withContext(NonCancellable) { runCatching { target.delete(uri) } }
        }
    }

    /** مجلد المستخدم؛ وإن لم يُحدَّد أو فُقد إذنه فمجلد Download/AlarsheefBackup (يبقى بعد حذف التطبيق). */
    private suspend fun openTarget(prefs: SettingsPreferences): BackupTarget {
        val folder = prefs.backupFolderUri.first()
            ?.let { runCatching { DocumentFile.fromTreeUri(applicationContext, Uri.parse(it)) }.getOrNull() }
            ?.takeIf { it.canWrite() }
        return when {
            folder != null -> FolderTarget(applicationContext, folder)
            Build.VERSION.SDK_INT >= 29 -> DownloadsTarget(applicationContext)
            else -> error("لا مجلد للنسخ")
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "local_archive_backup"
        const val KEY_MANUAL = "manual"
        private const val TAG = "LocalBackup"
        private const val BACKUP_PREFIX = "alarsheef-backup-"
        private const val MANUAL_GAP_MS = 60_000L
        private const val RETRY_MS = 60 * 60_000L

        /** نسخة يومية: نحتفظ بأسبوع كامل. */
        const val DAILY_BACKUPS_TO_KEEP = 7
        const val DEFAULT_BACKUP_DIR = "AlarsheefBackup"
        private val LOCK = Mutex()

        /**
         * أسماء ملفاتنا التي تُحذف بعد نسخة ناجحة: الناقصة ([complete] = false)، وما زاد عن أحدث
         * [keep] نسخة سليمة. ما تعذّر فحصه (null) يُترك ولا يُحسب، فلا يزيح ملف تالف نسخة سليمة.
         */
        internal fun namesToDelete(
            names: List<String?>,
            keep: Int = DAILY_BACKUPS_TO_KEEP,
            complete: (String) -> Boolean?,
        ): List<String> {
            val ours = names.filterNotNull().filter { stampOf(it) != null }
            val state = ours.associateWith { complete(it) }
            val broken = ours.filter { state[it] == false }
            val old = ours.filter { state[it] == true }
                .sortedByDescending { stampOf(it) }
                .drop(keep.coerceAtLeast(1))
            return broken + old
        }

        private fun stampOf(name: String): Long? {
            if (!name.startsWith(BACKUP_PREFIX) || !name.endsWith(".zip")) return null
            return name.removePrefix(BACKUP_PREFIX).removeSuffix(".zip").toLongOrNull()
        }

        /** ملف ZIP كامل ينتهي بسجل النهاية «PK 05 06» (22 بايت بلا تعليق، كما يكتبه التطبيق). */
        internal fun endsLikeZip(tail: ByteArray): Boolean =
            tail.size == 22 && tail[0] == 0x50.toByte() && tail[1] == 0x4B.toByte() &&
                tail[2] == 5.toByte() && tail[3] == 6.toByte()
    }
}

private interface BackupTarget {
    fun create(name: String): Uri
    fun publish(uri: Uri)
    fun delete(uri: Uri)
    fun prune()
}

private class FolderTarget(private val context: Context, private val folder: DocumentFile) : BackupTarget {
    override fun create(name: String): Uri =
        folder.createFile("application/zip", name)?.uri ?: error("تعذّر إنشاء ملف في المجلد")

    override fun publish(uri: Uri) = Unit

    override fun delete(uri: Uri) {
        DocumentFile.fromSingleUri(context, uri)?.delete()
    }

    override fun prune() {
        val files = folder.listFiles().mapNotNull { f -> f.name?.let { it to f } }.toMap()
        LocalBackupWorker.namesToDelete(files.keys.toList()) { isCompleteZip(context, files.getValue(it).uri) }
            .forEach { name -> runCatching { files.getValue(name).delete() } }
    }
}

@androidx.annotation.RequiresApi(29)
private class DownloadsTarget(private val context: Context) : BackupTarget {
    private val collection: Uri = Downloads.EXTERNAL_CONTENT_URI

    override fun create(name: String): Uri {
        val values = ContentValues().apply {
            put(MediaColumns.DISPLAY_NAME, name)
            put(MediaColumns.MIME_TYPE, "application/zip")
            put(
                MediaColumns.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/" + LocalBackupWorker.DEFAULT_BACKUP_DIR
            )
            put(MediaColumns.IS_PENDING, 1)
        }
        return context.contentResolver.insert(collection, values) ?: error("تعذّر إنشاء ملف في التنزيلات")
    }

    override fun publish(uri: Uri) {
        val values = ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }
        context.contentResolver.update(uri, values, null, null)
    }

    override fun delete(uri: Uri) {
        context.contentResolver.delete(uri, null, null)
    }

    override fun prune() {
        val files = HashMap<String, Uri>()
        context.contentResolver.query(
            collection,
            arrayOf(MediaColumns._ID, MediaColumns.DISPLAY_NAME),
            "${MediaColumns.RELATIVE_PATH} LIKE ?",
            arrayOf("%${LocalBackupWorker.DEFAULT_BACKUP_DIR}/%"),
            null
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                files[name] = ContentUris.withAppendedId(collection, c.getLong(0))
            }
        }
        LocalBackupWorker.namesToDelete(files.keys.toList()) { isCompleteZip(context, files.getValue(it)) }
            .forEach { name -> runCatching { delete(files.getValue(name)) } }
    }
}

private fun sizeOf(context: Context, uri: Uri): Long =
    context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L

/** true كامل، false ناقص يقينًا، null تعذّرت القراءة. */
private fun isCompleteZip(context: Context, uri: Uri): Boolean? = runCatching {
    context.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
        val size = fd.statSize
        when {
            size < 0 -> null
            size < 22 -> false
            else -> FileInputStream(fd.fileDescriptor).channel.let { channel ->
                val tail = java.nio.ByteBuffer.allocate(22)
                var pos = size - 22
                while (tail.hasRemaining()) {
                    val n = channel.read(tail, pos)
                    if (n < 0) break
                    pos += n
                }
                LocalBackupWorker.endsLikeZip(tail.array().copyOf(tail.position()))
            }
        }
    }
}.getOrNull()
