package com.alarsheef.archive.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.alarsheef.archive.data.AppDatabase
import com.alarsheef.archive.data.dao.DayGroupDao
import com.alarsheef.archive.data.dao.SubFolderDao
import com.alarsheef.archive.data.dao.YearSummary
import androidx.room.withTransaction
import com.alarsheef.archive.data.entities.ArchivedImage
import com.alarsheef.archive.porter.ArchiveReadings
import com.alarsheef.archive.data.entities.ContentVerified
import com.alarsheef.archive.data.entities.CustomLabel
import com.alarsheef.archive.data.entities.DayGroup
import com.alarsheef.archive.data.entities.DocumentType
import com.alarsheef.archive.data.entities.ProcessedSource
import com.alarsheef.archive.data.entities.SourceApp
import com.alarsheef.archive.data.entities.SubFolder
import com.alarsheef.archive.scanner.ImportEnhancer
import com.alarsheef.archive.scanner.ImportRules
import com.alarsheef.archive.util.ArchiveNaming
import com.alarsheef.archive.util.DocumentName
import com.alarsheef.archive.util.FileUtils
import com.alarsheef.archive.util.ImageCompressor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class YearRow(val year: Int, val fileCount: Int, val latestMonth: Int, val label: String?)
data class MonthRow(val month: Int, val fileCount: Int, val label: String?, val lastImportedAt: Long? = null)
/** docCount = ملفات تحقّق النص من أنها مستندات (ACCEPTED)؛ الباقي يُعرض «صور». */
data class DayRow(val day: Int, val fileCount: Int, val lastImportedAt: Long, val label: String?, val docCount: Int = 0)
data class SubFolderRow(val id: Long, val name: String)
data class DayGroupRow(val id: Long, val dayNumber: Int)

sealed class ImportResult {
    data object Added : ImportResult()
    data class Duplicate(val newCount: Int) : ImportResult()
    data object Failed : ImportResult()
}

/** @param database يُحقن في الاختبارات فقط (قاعدة بالذاكرة)؛ الافتراضي قاعدة التطبيق. */
class ArchiveRepository(context: Context, database: AppDatabase? = null) {

    private val context = context.applicationContext
    private val db = database ?: AppDatabase.getInstance(this.context)
    private val imageDao = db.archivedImageDao()
    private val labelDao = db.customLabelDao()
    private val aiDao = db.aiDao()
    private val subFolderDao = db.subFolderDao()
    private val dayGroupDao = db.dayGroupDao()
    private val documentTypeDao = db.documentTypeDao()
    private val processedSourceDao = db.processedSourceDao()
    private val rootDir get() = this.context.filesDir

    private companion object {
        val SHA256 = Regex("[0-9a-f]{64}")
    }

    // ---------- قراءة ----------

    fun observeYearRows(): Flow<List<YearRow>> =
        combine(imageDao.observeYears(), labelDao.observeAll()) { years, labels ->
            val labelMap = labels.associate { it.scopeKey to it.label }
            years.map { y: YearSummary ->
                YearRow(y.year, y.fileCount, y.latestMonth, labelMap["y-${y.year}"])
            }
        }

    fun searchAll(query: String): Flow<List<ArchivedImage>> = imageDao.searchAll(query)

    fun observeMonthRows(year: Int): Flow<List<MonthRow>> =
        combine(imageDao.observeMonths(year), labelDao.observeAll()) { months, labels ->
            val labelMap = labels.associate { it.scopeKey to it.label }
            months.map { m -> MonthRow(m.month, m.fileCount, labelMap["m-$year-${m.month}"], m.lastImportedAt) }
        }

    fun observeDayRows(year: Int, month: Int): Flow<List<DayRow>> =
        combine(imageDao.observeDays(year, month), labelDao.observeAll()) { days, labels ->
            val labelMap = labels.associate { it.scopeKey to it.label }
            days.map { d -> DayRow(d.day, d.fileCount, d.lastImportedAt, labelMap["d-$year-$month-${d.day}"], d.docCount) }
        }

    fun observeSubFolders(year: Int, month: Int): Flow<List<SubFolderRow>> =
        subFolderDao.observeByMonth(year, month).map { list ->
            list.map { SubFolderRow(it.id, it.name) }
        }

    suspend fun createSubFolder(year: Int, month: Int, name: String): Long =
        withContext(Dispatchers.IO) {
            subFolderDao.insert(SubFolder(year = year, month = month, name = name))
        }

    suspend fun deleteSubFolder(id: Long) = withContext(Dispatchers.IO) {
        subFolderDao.delete(id)
    }

    fun observeDayGroups(year: Int, month: Int): Flow<List<DayGroupRow>> =
        dayGroupDao.observeByMonth(year, month).map { list ->
            list.map { DayGroupRow(it.id, it.dayNumber) }
        }

    suspend fun createDayGroup(year: Int, month: Int, dayNumber: Int): Long =
        withContext(Dispatchers.IO) {
            dayGroupDao.insert(DayGroup(year = year, month = month, dayNumber = dayNumber))
        }

    suspend fun deleteDayGroup(id: Long) = withContext(Dispatchers.IO) {
        dayGroupDao.delete(id)
    }

    /**
     * يحذف اليوم كاملًا: اليوم اليدوي (إن وُجد) **و**ملفاته. كان يكتفي بأحدهما —
     * يوم يدوي فيه ملفات يبقى بملفاته، ويوم بلا مجموعة تُمسح صفوفه فقط فتبقى
     * الملفات على القرص وصفوف الذكاء الاصطناعي يتيمة.
     */
    suspend fun deleteDayOrGroup(year: Int, month: Int, day: Int) = withContext(Dispatchers.IO) {
        dayGroupDao.observeByMonth(year, month).first()
            .filter { it.dayNumber == day }
            .forEach { dayGroupDao.delete(it.id) }
        deleteDay(year, month, day)
    }

    fun observeDayImages(year: Int, month: Int, day: Int): Flow<List<ArchivedImage>> =
        imageDao.observeImagesForDay(year, month, day)

    // ---------- لوحة الرئيسية (بطاقة الإحصاء + آخر الصور) ----------

    /** إحصاء شامل جاهز لعرضه في بطاقة الرئيسية: الملفات، الألبومات، المستندات، الوجوه، صور اليوم. */
    data class DashboardStats(
        val totalFiles: Int,
        val albumCount: Int,
        val documentCount: Int,
        val faceCount: Int,
        val todayCount: Int,
        val lastImportedAt: Long? = null
    )

    fun observeDashboardStats(year: Int): Flow<DashboardStats> {
        val startOfDay = FileUtils.startOfToday()
        return combine(
            imageDao.observeOverallStats(year),
            imageDao.observeTodayCount(startOfDay),
            aiDao.observeDocumentCount(year),
            aiDao.observeFaceGroupRows(),
            imageDao.observeLastImportedAt()
        ) { overall, today, docs, faceGroups, lastImported ->
            DashboardStats(
                totalFiles = overall.totalFiles,
                albumCount = overall.albumCount,
                documentCount = docs,
                faceCount = faceGroups.size,
                todayCount = today,
                lastImportedAt = lastImported
            )
        }
    }

    fun observeRecentImages(limit: Int = 8): Flow<List<ArchivedImage>> =
        imageDao.observeRecentImages(limit)

    /**
     * المساحة الفعلية المستخدمة على القرص لكل الملفات المؤرشفة (بايت).
     * قراءة IO لمرة واحدة (لا Flow) — تُستدعى عند فتح الرئيسية فقط، لا تتكرر مع كل تغيير.
     */
    suspend fun computeStorageUsedBytes(): Long = withContext(Dispatchers.IO) {
        imageDao.getAllStoredPaths().sumOf { path ->
            runCatching { File(path).length() }.getOrDefault(0L)
        }
    }

    // ---------- قراءات لمرة واحدة للتصدير والمشاركة بالعناقيد ----------

    suspend fun allForExport(): List<ArchivedImage> = imageDao.getAllOnce()

    suspend fun byYearForExport(year: Int): List<ArchivedImage> = imageDao.getByYearOnce(year)

    suspend fun byMonthForExport(year: Int, month: Int): List<ArchivedImage> =
        imageDao.getByMonthOnce(year, month)

    suspend fun byDayForExport(year: Int, month: Int, day: Int): List<ArchivedImage> =
        imageDao.getByDayOnce(year, month, day)

    // ---------- تسميات مخصصة ----------

    suspend fun setLabel(scopeKey: String, label: String) {
        if (label.isBlank()) labelDao.clearLabel(scopeKey) else labelDao.setLabel(CustomLabel(scopeKey, label))
    }

    // ---------- حذف ----------

    /**
     * يحذف كل بقايا التحليل الذكي لصور محددة (نصوص OCR + وسوم + أعضاء وجوه)
     * مع ملفات الوجوه المقصوصة، ليبقى الأرشيف متماسكًا عند حذف الصور أو إعادة التحليل.
     * التقسيم إلى دفعات حماية من حد أقصى المتغيرات في SQLite (999).
     */
    private suspend fun cleanupAiRowsForImages(images: List<ArchivedImage>) {
        val ids = images.map { it.id }
        if (ids.isEmpty()) return
        ids.chunked(400).forEach { chunk ->
            aiDao.cropPathsForImageIds(chunk).forEach { runCatching { File(it).delete() } }
            aiDao.deleteOcrForImageIds(chunk)
            aiDao.deleteLabelsForImageIds(chunk)
            aiDao.deleteMembersForImageIds(chunk)
            aiDao.deleteCloudMetaForImageIds(chunk)
        }
    }

    suspend fun deleteYear(year: Int) = withContext(Dispatchers.IO) {
        cleanupAiRowsForImages(imageDao.getByYearAll(year))
        File(rootDir, "archive/$year").deleteRecursively()
        imageDao.deleteYear(year)
        labelDao.clearAllUnderPrefix("y-$year")
        labelDao.clearAllUnderPrefix("m-$year-")
        labelDao.clearAllUnderPrefix("d-$year-")
    }

    suspend fun deleteMonth(year: Int, month: Int) = withContext(Dispatchers.IO) {
        cleanupAiRowsForImages(imageDao.getByMonthAll(year, month))
        val monthStr = FileUtils.twoDigits(month)
        File(rootDir, "archive/$year/$monthStr").deleteRecursively()
        imageDao.deleteMonth(year, month)
        labelDao.clearLabel("m-$year-$month")
        labelDao.clearAllUnderPrefix("d-$year-$month-")
    }

    suspend fun deleteDay(year: Int, month: Int, day: Int) = withContext(Dispatchers.IO) {
        cleanupAiRowsForImages(imageDao.getByDayAll(year, month, day))
        val monthStr = FileUtils.twoDigits(month)
        val dayStr = FileUtils.twoDigits(day)
        File(rootDir, "archive/$year/$monthStr/$dayStr").deleteRecursively()
        imageDao.deleteDay(year, month, day)
        labelDao.clearLabel("d-$year-$month-$day")
    }

    // ---------- نقل / حذف ملفات محددة ----------

    /** ينقل الملفات فعليًا ثم يحدّث قاعدة البيانات. لو الملف الأصلي مفقود ما نحدّث السجل حتى لا يصير مسار وهمي */
    suspend fun moveImages(
        images: List<ArchivedImage>,
        targetYear: Int,
        targetMonth: Int,
        targetDay: Int
    ): Int = withContext(Dispatchers.IO) {
        val targetDir = FileUtils.dayFolder(rootDir, targetYear, targetMonth, targetDay)
        var moved = 0
        images.forEach { img ->
            // في مكانه أصلًا: النقل كان يعيد تسميته "_1" بلا داعٍ ويُحتسب منقولًا
            if (img.year == targetYear && img.month == targetMonth && img.day == targetDay) return@forEach
            val source = File(img.storedPath)
            if (!source.exists()) return@forEach
            val ext = source.extension.ifBlank { "jpg" }
            val newName = FileUtils.uniqueName(source.nameWithoutExtension, ext, targetDir)
            val destination = File(targetDir, newName)
            val ok = source.renameTo(destination) || runCatching {
                source.copyTo(destination, overwrite = true); source.delete()
            }.isSuccess
            if (ok) {
                imageDao.moveImage(img.id, targetYear, targetMonth, targetDay, destination.absolutePath)
                moved++
            }
        }
        moved
    }

    suspend fun deleteImages(images: List<ArchivedImage>) = withContext(Dispatchers.IO) {
        if (images.isEmpty()) return@withContext
        cleanupAiRowsForImages(images)
        images.forEach { File(it.storedPath).delete() }
        images.map { it.id }.chunked(400).forEach { imageDao.deleteByIds(it) }
    }

    /** يحذف ما أرشفَه مجلد الإدخال قبل اليوم: السجل والملف. المصادر الأخرى تبقى. */
    suspend fun removeInboxCapturedBefore(startOfTodayMillis: Long): Int = withContext(Dispatchers.IO) {
        val stale = imageDao.inboxCapturedBefore(startOfTodayMillis)
        if (stale.isEmpty()) return@withContext 0
        deleteImages(stale)
        stale.size
    }

    // ---------- مشاركة ----------

    fun getShareUri(image: ArchivedImage): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(image.storedPath))

    fun getShareUriForFile(file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    /**
     * يدمج الصور المحددة بترتيبها في ملف PDF واحد داخل مساحة الكاش.
     * الصور اللي تعذّر فك ترميزها تُتخطى بدل ما يطيح التطبيق، ويُرجع null لو ما نجحت ولا صفحة.
     */
    suspend fun mergeImagesToPdf(images: List<ArchivedImage>): File? = withContext(Dispatchers.IO) {
        if (images.isEmpty()) return@withContext null
        val document = PdfDocument()
        var pageNumber = 0
        try {
            images.forEach { img ->
                val bitmap = BitmapFactory.decodeFile(img.storedPath) ?: return@forEach
                try {
                    pageNumber++
                    val pageInfo = PdfDocument.PageInfo
                        .Builder(bitmap.width, bitmap.height, pageNumber)
                        .create()
                    val page = document.startPage(pageInfo)
                    page.canvas.drawBitmap(bitmap, 0f, 0f, null)
                    document.finishPage(page)
                } finally {
                    bitmap.recycle()
                }
            }
            if (pageNumber == 0) return@withContext null
            val outFile = File(context.cacheDir, "merged_${System.currentTimeMillis()}.pdf")
            FileOutputStream(outFile).use { document.writeTo(it) }
            outFile
        } catch (e: Exception) {
            null
        } finally {
            document.close()
        }
    }

    // ---------- استيراد مع فحص التكرار بالبصمة الرقمية ----------

    /**
     * @param countDuplicate يزيد عدّاد "استُلمت N مرات" عند التكرار.
     * @param originalPath المسار الأصلي للملف في مصدره؛ يُعبَّأ لملفات الفحص
     *        التلقائي الثابتة فقط (يُستخدم لتخطي إعادة معالجة نفس الملف يوميًا).
     * @param originalDate تاريخ الملف الأصلي (التقاط/استلام) بالمللي ثانية؛
     *        يُستخدم لوضعه في مجلد تاريخه الصحيح بدل تاريخ الاستيراد.
     */
    suspend fun importFile(
        sourceFile: File,
        sourceApp: SourceApp,
        deleteSourceAfterImport: Boolean = true,
        countDuplicate: Boolean = true,
        originalPath: String? = null,
        originalDate: Long? = null,
        contentVerified: ContentVerified = ContentVerified.UNVERIFIED,
        /** بادئة نوع المستند للاسم المؤقت (فاتورة/حوالة...)؛ null = "IMG". */
        namePrefix: String? = null,
        /** الاسم الأصلي في المصدر، يُحفظ للعرض فقط. */
        originalName: String? = null,
        /** اسم اختاره المستخدم (بلا امتداد): يُستخدم كما هو ويُقفل فلا تغيّره التسمية الذكية. */
        preferredBaseName: String? = null,
        /** نص قرأته بوابة الاستيراد (OCR) — يُحفظ مع الملف فلا يُعاد OCR عليه عند التحليل. */
        ocrText: String? = null,
    ): ImportResult = withContext(Dispatchers.IO) {
        var destination: File? = null
        var compressed: ImageCompressor.Result? = null
        try {
            if (!sourceFile.exists() || sourceFile.length() == 0L) return@withContext ImportResult.Failed

            val hash = FileUtils.sha256Of(sourceFile)
            val existing = imageDao.findByContentHash(hash)
            if (existing != null) {
                if (countDuplicate) imageDao.incrementReceivedCount(existing.id)
                // إضافة يدوية صريحة لملف مخفي (معلّق/مرفوض): يُظهَر بدل رسالة "موجود من قبل"
                // عن ملف لا يراه المستخدم في أي شاشة.
                if (countDuplicate && (existing.contentVerified == ContentVerified.AMBIGUOUS ||
                        existing.contentVerified == ContentVerified.REJECTED)
                ) {
                    imageDao.updateContentVerified(existing.id, ContentVerified.UNVERIFIED)
                }
                // تملأ مسار المصدر على السجل الموجود إن كان فارغًا، حتى لا يُعاد
                // اكتشاف نفس الملف في كل فحص (بوابة المسارات السريعة تعتمد عليه).
                if (originalPath != null && existing.originalPath == null) {
                    imageDao.claimOriginalPath(existing.id, originalPath)
                }
                if (deleteSourceAfterImport) sourceFile.delete()
                return@withContext ImportResult.Duplicate(existing.receivedCount + if (countDuplicate) 1 else 0)
            }

            val dateMillis = originalDate?.takeIf { it > 0 }
                ?: sourceFile.lastModified().takeIf { it > 0 }
                ?: System.currentTimeMillis()
            val (year, month, day) = FileUtils.dayParts(dateMillis)
            val targetDir = FileUtils.dayFolder(rootDir, year, month, day)
            // الضغط بعد حساب البصمة على الأصل. null = تُحفظ الصورة كما هي.
            // PDF يُحفظ كما هو بلا أي معالجة صورة
            compressed = if (sourceFile.extension.equals("pdf", ignoreCase = true)) null
            else ImageCompressor.compress(context, sourceFile)
            val ext = compressed?.extension ?: sourceFile.extension.ifBlank { "jpg" }
            val chosenName = preferredBaseName
                ?.let { com.alarsheef.archive.util.ArchiveNaming.sanitize(it) }
                ?.takeIf { it.isNotBlank() }
            val prefix = namePrefix?.takeIf { it.isNotBlank() } ?: "IMG"
            val baseName = chosenName
                ?: "${prefix}_${year}${FileUtils.twoDigits(month)}${FileUtils.twoDigits(day)}_${System.currentTimeMillis() % 100000}"
            val destName = FileUtils.uniqueName(baseName, ext, targetDir)
            val destFile = File(targetDir, destName)
            destination = destFile

            (compressed?.file ?: sourceFile).copyTo(destFile, overwrite = true)
            val capturedAt = dateMillis
            if (deleteSourceAfterImport) sourceFile.delete()

            val newId = imageDao.insert(
                ArchivedImage(
                    fileName = destName,
                    storedPath = destFile.absolutePath,
                    contentHash = hash,
                    sourceApp = sourceApp,
                    receivedCount = 1,
                    year = year, month = month, day = day,
                    importedAt = System.currentTimeMillis(),
                    capturedAt = capturedAt,
                    originalPath = originalPath,
                    contentVerified = contentVerified,
                    originalName = originalName?.takeIf { it.isNotBlank() },
                    nameLocked = chosenName != null
                )
            )
            // فشل حفظ النص لا يُفشل الاستيراد — التحليل يعيد قراءته لاحقًا
            if (!ocrText.isNullOrBlank()) {
                runCatching {
                    aiDao.upsertOcr(
                        com.alarsheef.archive.data.entities.OcrText(newId, ocrText, System.currentTimeMillis())
                    )
                }
            }
            ImportResult.Added
        } catch (e: Exception) {
            // لو فشل الإدراج (تضارب فهرس التفرّد عند سباق فحصين) يبقى الملف المنسوخ
            // على القرص بلا سجل — نحذفه حتى لا يتراكم كملف يتيم.
            destination?.let { dest -> runCatching { if (dest.exists()) dest.delete() } }
            ImportResult.Failed
        } finally {
            compressed?.let { runCatching { it.file.delete() } }
        }
    }

    /**
     * يستورد ملفًا عبر content URI (MediaStore أو SAF): ينسخه مؤقتًا إلى الكاش
     * ثم يستدعي [importFile] العادي. الملف المؤقت يُحذف بعد الاستيراد.
     */
    suspend fun importFile(
        sourceUri: Uri,
        sourceApp: SourceApp,
        deleteSourceAfterImport: Boolean = true,
        countDuplicate: Boolean = false,
        originalPath: String? = null,
    ): ImportResult = withContext(Dispatchers.IO) {
        try {
            val ext = contentExtension(context, sourceUri)
            // نقطة لا شرطة سفلية: "import_123_png" بلا امتداد كان يُخزَّن كل ملف ".jpg"
            val temp = File(context.cacheDir, "import_${System.nanoTime()}.$ext")
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            } ?: return@withContext ImportResult.Failed
            try {
                importFile(
                    temp, sourceApp, deleteSourceAfterImport, countDuplicate, originalPath,
                    originalName = contentDisplayName(context, sourceUri)
                )
            } finally {
                runCatching { temp.delete() }
            }
        } catch (e: Exception) {
            ImportResult.Failed
        }
    }

    private fun contentDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else null
        } ?: uri.lastPathSegment
    }.getOrNull()

    private fun contentExtension(context: Context, uri: Uri): String {
        val name = contentDisplayName(context, uri) ?: "file"
        return name.substringAfterLast('.', "").ifBlank { "jpg" }
    }

    /**
     * يعيد تسمية ملف مؤرشف على القرص وفي القاعدة معًا (الاسم الجديد بلا امتداد؛ الامتداد يبقى).
     * @param lock true للتسمية اليدوية: يُقفل الاسم فلا تغيّره إعادة التسمية الذكية لاحقًا.
     * @return الصف المحدَّث، أو null إن فشلت العملية (يُعاد الملف لاسمه الأول عند فشل القاعدة).
     */
    suspend fun renameImage(image: ArchivedImage, newBaseName: String, lock: Boolean): ArchivedImage? =
        withContext(Dispatchers.IO) {
            val clean = com.alarsheef.archive.util.ArchiveNaming.sanitize(newBaseName)
            if (clean.isBlank()) return@withContext null
            val source = File(image.storedPath)
            if (!source.exists()) return@withContext null
            val dir = source.parentFile ?: return@withContext null
            val ext = source.extension.ifBlank { "jpg" }
            val locked = lock || image.nameLocked
            if (source.nameWithoutExtension == clean) {
                if (locked != image.nameLocked) {
                    imageDao.renameImage(image.id, image.fileName, image.storedPath, locked)
                }
                return@withContext image.copy(nameLocked = locked)
            }
            val newName = FileUtils.uniqueName(clean, ext, dir)
            val destination = File(dir, newName)
            if (!source.renameTo(destination)) return@withContext null
            try {
                imageDao.renameImage(image.id, newName, destination.absolutePath, locked)
            } catch (e: Exception) {
                destination.renameTo(source)
                return@withContext null
            }
            image.copy(fileName = newName, storedPath = destination.absolutePath, nameLocked = locked)
        }

    /**
     * استعادة ملف من أرشيف ZIP سابق: يُثبَّت في تاريخه الأصلي
     */
    suspend fun importIntoDate(
        sourceFile: File,
        sourceApp: SourceApp,
        year: Int,
        month: Int,
        day: Int,
        capturedAt: Long,
        preferredName: String?,
        contentVerified: ContentVerified = ContentVerified.UNVERIFIED,
        originalName: String? = null,
        originalPath: String? = null,
        nameLocked: Boolean = false,
        /** بصمة الأصل قبل الضغط كما في النسخة؛ بصمة الملف المضغوط وحدها لا تكشف التكرار. */
        contentHash: String? = null,
        /** قراءات الملف المحفوظة، بمعرّف الصورة الجديد. */
        readings: (Long) -> ArchiveReadings? = { null },
    ): ImportResult = withContext(Dispatchers.IO) {
        try {
            if (!sourceFile.exists() || sourceFile.length() == 0L) return@withContext ImportResult.Failed

            val fileHash = FileUtils.sha256Of(sourceFile)
            val hash = contentHash?.lowercase()?.takeIf { SHA256.matches(it) } ?: fileHash
            val existing = imageDao.findByContentHash(hash) ?: imageDao.findByContentHash(fileHash)
            if (existing != null) {
                readings(existing.id)?.let { fillMissingReadings(existing, it) }
                return@withContext ImportResult.Duplicate(-1)
            }

            val targetDir = FileUtils.dayFolder(rootDir, year, month, day)
            val ext = sourceFile.extension.ifBlank { "jpg" }
            val baseName = preferredName?.substringBeforeLast('.', "")?.ifBlank { null }
                ?: "IMG_${year}${FileUtils.twoDigits(month)}${FileUtils.twoDigits(day)}_${System.currentTimeMillis() % 100000}"
            val destName = FileUtils.uniqueName(baseName, ext, targetDir)
            val destination = File(targetDir, destName)

            sourceFile.copyTo(destination, overwrite = true)

            val image = ArchivedImage(
                fileName = destName,
                storedPath = destination.absolutePath,
                contentHash = hash,
                sourceApp = sourceApp,
                receivedCount = 1,
                year = year, month = month, day = day,
                importedAt = System.currentTimeMillis(),
                capturedAt = capturedAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
                originalPath = originalPath?.takeIf { it.isNotBlank() },
                contentVerified = contentVerified,
                originalName = originalName?.takeIf { it.isNotBlank() },
                nameLocked = nameLocked
            )
            // معًا في معاملة واحدة: التحليل الخلفي لا يرى الصورة بلا قراءاتها فيعيد طلبها من Gemini
            db.withTransaction {
                val id = imageDao.insert(image)
                readings(id)?.let { fillMissingReadings(image.copy(id = id), it) }
            }
            ImportResult.Added
        } catch (e: Exception) {
            ImportResult.Failed
        }
    }

    /** قراءات ملف للنسخ الاحتياطي. */
    suspend fun readingsOf(image: ArchivedImage): ArchiveReadings = ArchiveReadings(
        ocr = aiDao.ocrOnce(image.id),
        cloud = aiDao.cloudMetaOnce(image.id),
        labels = aiDao.labelRowsOnce(image.id),
        analyzedAt = image.aiAnalyzedAt,
    )

    /** يكمل الناقص فقط: قراءة موجودة على الجهاز أحدث من النسخة ولا تُستبدل. */
    private suspend fun fillMissingReadings(image: ArchivedImage, readings: ArchiveReadings) {
        db.withTransaction {
            readings.ocr?.let { if (aiDao.textForImage(image.id).isNullOrBlank()) aiDao.upsertOcr(it) }
            readings.cloud?.let { if (aiDao.cloudMetaOnce(image.id) == null) aiDao.upsertCloudMeta(it) }
            if (readings.labels.isNotEmpty() && aiDao.labelRowsOnce(image.id).isEmpty()) aiDao.insertLabels(readings.labels)
            readings.analyzedAt?.let { if (image.aiAnalyzedAt == null) imageDao.markAiAnalyzed(image.id, it) }
        }
    }

     suspend fun findByOriginalPath(path: String): ArchivedImage? =
         imageDao.findByOriginalPath(path)

     suspend fun findAllOriginalPaths(): List<String> =
         imageDao.findAllOriginalPaths()

     // ---------- الذكاء الاصطناعي (التحليل + الوجوه + البحث) ----------

    fun observeLabelsForImage(imageId: Long) = aiDao.observeLabelsForImage(imageId)

    fun observeOcrForImage(imageId: Long) = aiDao.observeOcrByImage(imageId)

    fun observeFaceGroupRows() = aiDao.observeFaceGroupRows()

    fun observeFaceMembers(groupKey: String) = aiDao.observeFaceMembers(groupKey)

    fun observePendingAiCount(): Flow<Int> = imageDao.observePendingAiCount()

    suspend fun pendingAiCountOnce(): Int = imageDao.pendingAiCountOnce()

    fun observePendingReviewImages(): Flow<List<ArchivedImage>> =
        imageDao.observePendingReviewImages()

    suspend fun pendingAiImages(limit: Int) = imageDao.getPendingAiImages(limit)

    suspend fun markAiAnalyzed(id: Long) = imageDao.markAiAnalyzed(id, System.currentTimeMillis())

    /** يُحدث حالة التحقق النصي للمحتوى (0=UNVERIFIED, 1=ACCEPTED, 2=AMBIGUOUS, 3=REJECTED) */
    suspend fun updateContentVerified(id: Long, status: com.alarsheef.archive.data.entities.ContentVerified) =
        imageDao.updateContentVerified(id, status)

    suspend fun resetAiAnalysisForReanalyze() = imageDao.resetAiAnalysis()

    /** النص المحفوظ للصورة (من بوابة الاستيراد أو تحليل سابق)، أو null. */
    suspend fun ocrTextFor(imageId: Long): String? = aiDao.textForImage(imageId)

    /**
     * مستندات حُلِّلت وما زالت باسمها التلقائي لأن التصنيف السحابي (مصدر الاسم الذكي) لم
     * ينجح لها بعد — نفدت الحصة يومها، أو انقطعت الشبكة — لإعادة المحاولة.
     * الأحدث أولًا، ضمن ما استُورد بعد [sinceMillis].
     */
    suspend fun imagesAwaitingLocalTypeName(limit: Int): List<ArchivedImage> =
        imageDao.imagesAwaitingLocalTypeName(limit).filter { ArchiveNaming.isAutoName(it.fileName) }

    suspend fun processedSourcePaths(): List<String> = processedSourceDao.allPaths()

    /** ملف في مجلد الإدخال اكتمل السير عليه. لا يُعلَّم التنزيل الناقص ولا الصفحة التي فشل حفظها. */
    suspend fun markSourceProcessed(path: String) {
        if (path.isBlank()) return
        processedSourceDao.insert(ProcessedSource(path))
    }

    fun observeDocumentTypes(): Flow<List<DocumentType>> = documentTypeDao.observeAll()

    suspend fun documentTypeRules(): List<DocumentName.UserType> =
        documentTypeDao.all().map { DocumentName.UserType(it.name, DocumentName.splitKeywords(it.keywords)) }

    /**
     * يدرج نوعًا مرة واحدة. الاسم يُطبَّع كما يدخل أول الملف (`أمر صرف` ← `أمر-صرف`).
     * إعادة الإضافة بنفس الاسم تدمج الكلمات. @return الاسم المخزَّن، أو null إن نقص الاسم أو الكلمة.
     */
    suspend fun addDocumentType(rawName: String, rawKeywords: String): String? = withContext(Dispatchers.IO) {
        val name = ArchiveNaming.part(rawName.trim(), 32)
        val keywords = DocumentName.splitKeywords(rawKeywords)
        if (name.isBlank() || keywords.isEmpty()) return@withContext null
        val stored = keywords.joinToString("\n")
        val existing = documentTypeDao.findByName(name)
        if (existing == null) {
            documentTypeDao.insert(
                DocumentType(name = name, keywords = stored, createdAt = System.currentTimeMillis())
            )
        } else {
            val merged = DocumentName.splitKeywords(existing.keywords + "\n" + stored).joinToString("\n")
            documentTypeDao.updateKeywords(existing.id, merged)
        }
        name
    }

    /**
     * بعد إدراج نوع: الملفات غير المقفولة التي تحمل كلمته تأخذ الاسم الجديد.
     * الاسم الذي قفله المستخدم لا يُمس.
     */
    suspend fun retitleForType(addedType: String): Int = withContext(Dispatchers.IO) {
        val types = documentTypeRules()
        var count = 0
        for (image in imageDao.unlockedWithText()) {
            val text = aiDao.textForImage(image.id) ?: continue
            val fallback = String.format(
                java.util.Locale.ROOT, "%04d-%02d-%02d", image.year, image.month, image.day
            )
            val base = ArchiveNaming.retitleBase(
                fileName = image.fileName,
                nameLocked = image.nameLocked,
                ocrText = text,
                fallbackDate = fallback,
                userTypes = types,
                addedType = addedType,
                pageNumber = ImportRules.pageNumberOf(image.originalPath, image.originalName),
            ) ?: continue
            val updated = renameImage(image, base, lock = false)
            if (updated != null && updated.fileName.substringBeforeLast('.') != image.fileName.substringBeforeLast('.')) {
                count++
            }
        }
        count
    }

    suspend fun smartNameCandidates(sinceMillis: Long, limit: Int): List<ArchivedImage> =
        imageDao.getSmartNameCandidates(sinceMillis, limit)
            .filter { com.alarsheef.archive.util.ArchiveNaming.isAutoName(it.fileName) ||
                com.alarsheef.archive.util.ArchiveNaming.isSmartName(it.fileName) }

    suspend fun smartNamedFromLocalText(): List<ArchivedImage> =
        imageDao.smartNamedFromLocalText().filter { com.alarsheef.archive.util.ArchiveNaming.isSmartName(it.fileName) }

    suspend fun saveOcrText(imageId: Long, text: String) =
        aiDao.upsertOcr(com.alarsheef.archive.data.entities.OcrText(imageId, text, System.currentTimeMillis()))

    suspend fun saveLabels(imageId: Long, labels: List<com.alarsheef.archive.ai.ClassifiedLabel>) {
        aiDao.deleteLabelsForImage(imageId)
        val now = System.currentTimeMillis()
        aiDao.insertLabels(labels.map { com.alarsheef.archive.data.entities.ImageLabel(imageId = imageId, label = it.label, confidence = it.confidence, createdAt = now) })
    }

    suspend fun unlockedWithText(): List<ArchivedImage> = imageDao.unlockedWithText()

    fun observeCloudMeta(imageId: Long) = aiDao.observeCloudMeta(imageId)

    /** يحفظ نتائج التصنيف السحابي (وصف + فاتورة) لصورة — يستبدل أي نتيجة سابقة. */
    suspend fun saveCloudMeta(
        imageId: Long,
        description: String,
        invoice: com.alarsheef.archive.ai.InvoiceInfo?,
        model: String
    ) = aiDao.upsertCloudMeta(
        com.alarsheef.archive.data.entities.AiCloudMeta(
            imageId = imageId,
            description = description,
            vendor = invoice?.vendor,
            invoiceDate = invoice?.date,
            amount = invoice?.amount,
            currency = invoice?.currency,
            details = invoice?.details,
            model = model,
            analyzedAt = System.currentTimeMillis(),
            // «» = سُئل ولا رقم واضح، فلا يدخل في استخراج المراجع المتأخر (NULL فقط للصفوف القديمة)
            reference = invoice?.reference ?: ""
        )
    )

    suspend fun imagesMissingReference(limit: Int) = aiDao.imagesMissingReference(limit)

    fun observeMissingReferenceCount() = aiDao.observeMissingReferenceCount()

    suspend fun setReference(imageId: Long, reference: String) = aiDao.setReference(imageId, reference)

    suspend fun upsertFaceGroup(groupKey: String, name: String?) =
        aiDao.insertFaceGroup(com.alarsheef.archive.data.entities.FaceGroup(groupKey, name))

    suspend fun addFaceMember(groupKey: String, imageId: Long, descriptorHash: String, cropPath: String) =
        aiDao.insertFaceMember(
            com.alarsheef.archive.data.entities.FaceGroupMember(
                imageId = imageId, groupKey = groupKey,
                descriptorHash = descriptorHash, cropPath = cropPath
            )
        )

    suspend fun faceGroupRepresentatives() = aiDao.faceGroupRepresentatives()

    suspend fun renameFaceGroup(groupKey: String, name: String?) = aiDao.renameFaceGroup(groupKey, name)

    suspend fun deleteFaceGroup(groupKey: String) {
        // ملفات القصّ كانت تبقى على القرص بلا أي سجل يشير إليها
        aiDao.cropPathsForGroup(groupKey).forEach { runCatching { File(it).delete() } }
        aiDao.deleteFaceGroupMembers(groupKey)
        aiDao.deleteFaceGroup(groupKey)
    }

    /**
     * يمسح أعضاء الوجوه + ملفات القصّ الخاصة بصورة واحدة قبل إعادة تحليلها،
     * لضمان أن "إعادة التحليل" Idempotent (لا تكرار ولا تراكم ملفات).
     */
    suspend fun purgeFaceDataForImage(imageId: Long) {
        aiDao.membersForImage(imageId).forEach { runCatching { File(it.cropPath).delete() } }
        aiDao.deleteMembersForImage(imageId)
    }

    /** اقتراحات أسماء ذكية لنطاق التسمية، تُحسب من وسومه ونصوصه وأسماء مجموعاته */
    suspend fun getScopeAiSuggestions(scopeKey: String): List<String> = withContext(Dispatchers.IO) {
        if (scopeKey.startsWith("y-")) {
            val year = scopeKey.removePrefix("y-").toIntOrNull() ?: return@withContext emptyList()
            val images = imageDao.getByYearOnce(year)
            computeSuggestions(images)
        } else if (scopeKey.startsWith("m-")) {
            val parts = scopeKey.removePrefix("m-").split("-")
            val year = parts.getOrNull(0)?.toIntOrNull() ?: return@withContext emptyList()
            val month = parts.getOrNull(1)?.toIntOrNull() ?: return@withContext emptyList()
            val images = imageDao.getByMonthOnce(year, month)
            computeSuggestions(images)
        } else if (scopeKey.startsWith("d-")) {
            val parts = scopeKey.removePrefix("d-").split("-")
            val year = parts.getOrNull(0)?.toIntOrNull() ?: return@withContext emptyList()
            val month = parts.getOrNull(1)?.toIntOrNull() ?: return@withContext emptyList()
            val day = parts.getOrNull(2)?.toIntOrNull() ?: return@withContext emptyList()
            val images = imageDao.getByDayOnce(year, month, day)
            computeSuggestions(images)
        } else {
            emptyList()
        }
    }

    private suspend fun computeSuggestions(images: List<ArchivedImage>): List<String> {
        if (images.isEmpty()) return emptyList()
        val ids = images.map { it.id }
        val allLabels = mutableListOf<String>()
        val textBuilder = StringBuilder()
        ids.take(400).forEach { id ->
            allLabels += aiDao.labelsForImage(id)
            aiDao.textForImage(id)?.let {
                if (textBuilder.length < 4000) textBuilder.append(it).append('\n')
            }
        }
        // أسماء مجموعات الوجوه المسماة الظاهرة في هذه الصور تحديدًا — على دفعات: أكثر من 999
        // معرّفًا في IN واحدة يتجاوز حد SQLite على أندرويد 11 فأقدم فينهار حوار التسمية.
        val faceNames = ids.chunked(400).flatMap { aiDao.namedGroupsForImages(it) }.distinct()
        return com.alarsheef.archive.ai.NameSuggester.suggestFor(
            labels = allLabels,
            ocrText = textBuilder.toString(),
            faceNames = faceNames
        )
    }

    suspend fun importFromUri(uri: Uri, sourceApp: SourceApp): ImportResult = withContext(Dispatchers.IO) {
        var tempFile: File? = null
        try {
            // الامتداد الحقيقي من نوع المحتوى (HEIC/GIF/AVIF كانت تُخزَّن كلها ".jpg")
            val mime = context.contentResolver.getType(uri)
            val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                ?.lowercase(java.util.Locale.ROOT)
                ?.takeIf { it in FileUtils.IMAGE_EXTENSIONS }
                ?: "jpg"
            val temp = File(context.cacheDir, "import_${System.currentTimeMillis()}.$ext")
            tempFile = temp
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            } ?: return@withContext ImportResult.Failed
            importFile(temp, sourceApp, originalName = contentDisplayName(context, uri))
        } catch (e: Exception) {
            tempFile?.delete()
            ImportResult.Failed
        }
    }

    /**
     * يضيف إلى الأرشيف نسخة محسّنة من صورة URI بجانب الأصل:
     * قصّ حدود المستند و/أو تحسين تلقائي حسب خياري الاستيراد.
     * يرجع true إذا أُضيفت نسخة محسّنة فعلاً (فشل المعالجة = صامت وfalse).
     */
    suspend fun importEnhancedFromUri(uri: Uri, autoCrop: Boolean, autoEnhance: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            if (!autoCrop && !autoEnhance) return@withContext false
            var processed: Bitmap? = null
            var temp: File? = null
            try {
                var src = decodeForEnhance(uri) ?: return@withContext false
                if (autoCrop) {
                    ImportEnhancer.cropDocument(src)?.let { cropped ->
                        if (cropped !== src) src.recycle()
                        src = cropped
                    }
                }
                val built: Bitmap = if (autoEnhance) {
                    val e = ImportEnhancer.enhance(src)
                    if (e !== src) src.recycle()
                    e
                } else src
                processed = built

                temp = File(context.cacheDir, "enh_${System.nanoTime()}.jpg")
                val out = temp
                out.outputStream().use { stream ->
                    built.compress(Bitmap.CompressFormat.JPEG, 92, stream)
                }
                built.recycle(); processed = null
                importFile(out, SourceApp.MANUAL_IMPORT) is ImportResult.Added
            } catch (e: Exception) {
                false
            } finally {
                runCatching { processed?.recycle() }
                runCatching { temp?.let { if (it.exists()) it.delete() } }
            }
        }

    /** فك ترميز URI بسقف 4096px مع تطبيق اتجاه الدوران من EXIF. */
    private fun decodeForEnhance(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 4096) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null

        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) return bitmap
        val matrix = Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    /** يجهّز ملف وجهة مؤقت + رابط FileProvider لاستخدامهما مع كاميرا النظام */
    fun createCameraCaptureTarget(): Pair<File, Uri> {
        val file = File(context.cacheDir, "capture_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return file to uri
    }
}
