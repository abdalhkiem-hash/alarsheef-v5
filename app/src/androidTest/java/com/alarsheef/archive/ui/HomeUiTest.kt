package com.alarsheef.archive.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class HomeUiTest : UiTestBase() {

    override fun prepare() {
        seed("فاتورة الكهرباء", 2024, 2, 5)
        seed("عقد المحل", 2024, 3, 7)
        seed("حوالة قديمة", 2023, 6, 1)
    }

    private fun openDrawer(row: String) {
        clickIcon("القائمة")
        click(row, last = true)
    }

    @Test
    fun dashboard_showsStatsAndRecentImages() {
        waitText("آخر تحديث للأرشيف")
        waitText("آخر الصور")
        assertTrue(hasIcon("عقد_المحل.png") || hasIcon("عقد_المحل.webp"))
        waitText("الصور اليوم")
    }

    @Test
    fun search_findsByName_andOpensViewer() {
        waitText("آخر الصور")
        type("الكهرباء")
        waitText("5/2/2024")
        assertTrue(!has("7/3/2024"))
        click("5/2/2024")
        rule.waitUntil(10_000) { hasIcon("إعادة تسمية") }
        waitText("فاتورة_الكهرباء", substring = true)
    }

    @Test
    fun search_withoutMatch_showsNoResults_andClearingReturns() {
        waitText("آخر الصور")
        type("غير موجود إطلاقا")
        waitText("لا توجد نتائج")
        type("")
        waitText("آخر الصور")
    }

    @Test
    fun quickButtons_showConfirmation() {
        click("فحص الآن يدويًا")
        waitText("بدأ الفحص اليدوي — قد يستغرق دقيقة")
        waitGone("بدأ الفحص اليدوي — قد يستغرق دقيقة")
        click("تشغيل التحليل الفوري")
        waitText("بدأ التحليل الفوري في الخلفية")
    }

    @Test
    fun yearsList_collapsesAndExpands() {
        scrollToText("2023")
        scrollToText("كل السنوات")
        click("كل السنوات")
        waitGone("2023")
        click("كل السنوات")
        scrollToText("2023")
    }

    @Test
    fun yearLabel_isSavedAndShown() {
        scrollToText("2023")
        clickIcon("خيارات", last = true)
        click("تسمية مخصصة")
        type("سنة الافتتاح", index = 1)
        click("حفظ")
        waitText("سنة الافتتاح")
        waitText("2023 · 1 ملف")
    }

    @Test
    fun deleteYear_cancelKeeps_confirmDeletesOnlyThatYear() {
        scrollToText("2023")
        clickIcon("خيارات", last = true)
        click("حذف")
        waitText("هل تريد حذف سنة 2023 كاملة", substring = true)
        click("إلغاء")
        waitGone("تأكيد الحذف")
        assertEquals(3, rows().size)

        clickIcon("خيارات", last = true)
        click("حذف")
        click("حذف نهائيًا")
        waitFor { rows().size == 2 }
        assertTrue(rows().all { it.year == 2024 && File(it.storedPath).exists() })
    }

    @Test
    fun shareYear_opensChooserWithFiles() {
        intercept(Intent.ACTION_CHOOSER)
        scrollToText("2023")
        clickIcon("خيارات", last = true)
        click("مشاركة كل ملفات السنة")
        waitFor { lastIntent != null }
        @Suppress("DEPRECATION")
        val inner = lastIntent!!.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, inner.action)
        assertTrue(inner.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test
    fun drawer_opensEveryPanel_andBackReturnsHome() {
        for ((row, content) in listOf(
            "الإعدادات" to "الاستيراد التلقائي اليومي",
            "تصدير / استيراد الأرشيف" to "تصدير الأرشيف كامل (ZIP)",
            "النسخة الاحتياطية" to "تفعيل النسخ الاحتياطي التلقائي",
            "حول التطبيق" to "تطبيق الأرشيف — الإصدار 5.0.0",
        )) {
            openDrawer(row)
            waitText(content)
            clickIcon("رجوع")
            waitText("فحص الآن يدويًا")
        }
        openDrawer("الذكاء الاصطناعي")
        rule.waitUntil(10_000) { hasIcon("رجوع") }
        back()
        waitText("فحص الآن يدويًا")
    }

    @Test
    fun backOnHome_asksBeforeExit() {
        waitText("فحص الآن يدويًا")
        back()
        waitText("هل تريد الخروج من الأرشيف؟")
        click("إلغاء")
        waitGone("هل تريد الخروج من الأرشيف؟")
    }

    @Test
    fun facesTile_opensFacesScreen() {
        click("الوجوه")
        waitGone("فحص الآن يدويًا")
        back()
        waitText("فحص الآن يدويًا")
    }

    @Test
    fun exportAll_writesZip_thenImportAfterWipe_restoresEverything() {
        val zip = File(context.cacheDir, "ui-export.zip")
        intercept(Intent.ACTION_CREATE_DOCUMENT, Intent().setData(Uri.fromFile(zip)))
        intercept(Intent.ACTION_OPEN_DOCUMENT, Intent().setData(Uri.fromFile(zip)))
        openDrawer("تصدير / استيراد الأرشيف")
        click("تصدير الأرشيف كامل (ZIP)")
        waitText("تم تصدير 3 ملف")
        ZipFile(zip).use { assertEquals(4, it.size()) }

        val before = rows().map { Triple(it.fileName, it.year, it.day) }.toSet()
        runBlocking { repository.deleteImages(rows()) }
        click("استيراد أرشيف من ملف ZIP")
        waitText("تم استيراد 3 ملف جديد (المكرر يُتجاهل)")
        assertEquals(before, rows().map { Triple(it.fileName, it.year, it.day) }.toSet())
        zip.delete()
    }

    @Test
    fun autoImportSwitch_isSaved() {
        openDrawer("الإعدادات")
        waitText("الاستيراد التلقائي اليومي")
        rule.onAllNodes(toggle).onFirst().assertIsOff().performClick()
        waitFor { runBlocking { prefs.autoImport.first() } }
        rule.onAllNodes(toggle).onFirst().assertIsOn().performClick()
        waitFor { !runBlocking { prefs.autoImport.first() } }
    }

    @Test
    fun backupPanel_switchAndFrequencyAreSaved() {
        // أرشيف فارغ: تفعيل النسخ لا يكتب ملفًا على الهاتف
        runBlocking { repository.deleteImages(rows()) }
        openDrawer("النسخة الاحتياطية")
        waitText("تفعيل النسخ الاحتياطي التلقائي")
        assertTrue(!has("أسبوعي"))
        rule.onAllNodes(toggle).onFirst().performClick()
        waitText("أسبوعي")
        click("أسبوعي")
        waitFor { runBlocking { prefs.backupFrequency.first() } == "weekly" }
        click("يومي")
        waitFor { runBlocking { prefs.backupFrequency.first() } == "daily" }
        rule.onAllNodes(toggle).onFirst().performClick()
        waitGone("أسبوعي")
        waitFor { !runBlocking { prefs.backupEnabled.first() } }
    }
}
