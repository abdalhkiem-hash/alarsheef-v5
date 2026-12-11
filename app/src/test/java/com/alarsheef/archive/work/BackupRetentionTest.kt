package com.alarsheef.archive.work

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupRetentionTest {

    private fun at(day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance().apply { clear(); set(2026, Calendar.NOVEMBER, day, hour, minute, 0) }.timeInMillis

    @Test
    fun keepsNewestBackupsAndIgnoresOtherFiles() {
        val names = listOf(
            "notes.txt", null, "alarsheef-backup-100.zip", "alarsheef-backup-300.zip",
            "alarsheef-archive (8).zip", "alarsheef-backup-200.zip", "alarsheef-backup-abc.zip"
        )
        assertEquals(listOf("alarsheef-backup-100.zip"), LocalBackupWorker.namesToDelete(names, 2) { true })
        assertTrue(LocalBackupWorker.namesToDelete(names) { true }.isEmpty())
    }

    @Test
    fun brokenFilesNeverPushOutGoodOnes() {
        val good = (1..7).map { "alarsheef-backup-$it.zip" }
        val broken = (8..10).map { "alarsheef-backup-$it.zip" }
        assertEquals(broken, LocalBackupWorker.namesToDelete(good + broken) { it in good })
        // تعذّر الفحص: لا حذف
        assertTrue(LocalBackupWorker.namesToDelete(good + broken) { if (it in good) true else null }.isEmpty())
    }

    @Test
    fun zipEnding() {
        val bytes = ByteArrayOutputStream().also { o ->
            ZipOutputStream(o).use { it.putNextEntry(ZipEntry("a")); it.write(ByteArray(500)); it.closeEntry() }
        }.toByteArray()
        assertTrue(LocalBackupWorker.endsLikeZip(bytes.takeLast(22).toByteArray()))
        assertFalse(LocalBackupWorker.endsLikeZip(bytes.dropLast(5).takeLast(22).toByteArray()))
        assertFalse(LocalBackupWorker.endsLikeZip(ByteArray(0)))
    }

    @Test
    fun dailyRunReturnsToEndOfDay_whateverTimeLastBackupRan() {
        // نسخة 13:39 لا تجر موعد الغد إلى 13:39
        assertEquals(at(29, 23, 30), BackupScheduler.nextRunAt(at(29, 13, 39), at(29, 14, 0), false))
        assertEquals(at(30, 23, 30), BackupScheduler.nextRunAt(at(29, 23, 31), at(29, 23, 32), false))
        assertEquals(at(30, 23, 30), BackupScheduler.nextRunAt(at(30, 0, 10), at(30, 0, 11), false))
        assertEquals(at(30, 23, 30), BackupScheduler.nextRunAt(at(29, 23, 30), at(29, 23, 31), false))
    }

    @Test
    fun missedRunIsDueNow() {
        val now = at(30, 10, 10)
        assertEquals(now, BackupScheduler.nextRunAt(at(29, 13, 39), now, false))
        assertEquals(now, BackupScheduler.nextRunAt(0L, now, false))
        // ساعة الهاتف أُرجعت إلى الوراء
        assertEquals(now, BackupScheduler.nextRunAt(at(30, 12, 0), now, false))
    }

    @Test
    fun weeklyRun() {
        assertEquals(at(27, 23, 30), BackupScheduler.nextRunAt(at(20, 23, 31), at(25, 9, 0), true))
        assertEquals(at(27, 23, 30), BackupScheduler.nextRunAt(at(21, 8, 0), at(25, 9, 0), true))
    }
}
