package com.alarsheef.archive.work

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.alarsheef.archive.settings.SettingsPreferences
import kotlinx.coroutines.flow.first
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * جدولة النسخ الاحتياطي (يومي/أسبوعي) عند نهاية اليوم 23:30.
 *
 * WorkManager يحسب كل دورة من وقت تنفيذ سابقتها ويتجاهل initialDelay بعد الدورة الأولى،
 * فكان الموعد ينحرف إلى ساعة آخر تنفيذ. لذلك يُثبَّت موعد الدورة التالية صراحةً عند كل
 * تشغيل للتطبيق وبعد كل تنفيذ، محسوبًا من وقت آخر نسخة ناجحة. النسخة الفائتة (الهاتف مغلق
 * أو مقيّد) تُنفَّذ عند أول فرصة.
 */
object BackupScheduler {

    private const val HOUR = 23
    private const val MINUTE = 30

    suspend fun schedule(context: Context, minDelayMs: Long = 0L) {
        val prefs = SettingsPreferences(context)
        val weekly = prefs.backupFrequency.first() == "weekly"
        val now = System.currentTimeMillis()
        val next = maxOf(nextRunAt(prefs.lastBackupAt.first(), now, weekly), now + minDelayMs)

        val request = PeriodicWorkRequestBuilder<LocalBackupWorker>(if (weekly) 7L else 1L, TimeUnit.DAYS)
            .setNextScheduleTimeOverride(next)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            LocalBackupWorker.UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    /** موعد استحقاق النسخة: أول 23:30 بعد آخر نسخة (وبعد ستة أيام أخرى إن كان أسبوعيًا). */
    internal fun dueAt(lastBackupAt: Long, now: Long, weekly: Boolean): Long {
        // ساعة الهاتف أُعيدت إلى الوراء: وقت في المستقبل لا يؤجل النسخ
        if (lastBackupAt <= 0L || lastBackupAt > now) return 0L
        return Calendar.getInstance().apply {
            timeInMillis = lastBackupAt
            set(Calendar.HOUR_OF_DAY, HOUR); set(Calendar.MINUTE, MINUTE)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= lastBackupAt) add(Calendar.DAY_OF_MONTH, 1)
            if (weekly) add(Calendar.DAY_OF_MONTH, 6)
        }.timeInMillis
    }

    /** موعد التنفيذ: الاستحقاق، أو الآن إن فات. */
    internal fun nextRunAt(lastBackupAt: Long, now: Long, weekly: Boolean): Long =
        maxOf(dueAt(lastBackupAt, now, weekly), now)

    /** نسخة فورية لمرة واحدة — عند تفعيل الإعداد أو اختيار المجلد */
    fun runOnce(context: Context) {
        val request = OneTimeWorkRequestBuilder<LocalBackupWorker>()
            .setInputData(workDataOf(LocalBackupWorker.KEY_MANUAL to true))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            LocalBackupWorker.UNIQUE_WORK_NAME + "_once",
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(LocalBackupWorker.UNIQUE_WORK_NAME)
        WorkManager.getInstance(context).cancelUniqueWork(LocalBackupWorker.UNIQUE_WORK_NAME + "_once")
    }
}
