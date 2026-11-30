package com.alarsheef.archive.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alarsheef.archive.data.entities.ContentVerified
import com.alarsheef.archive.util.FileUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** التصفح: شهر ← يوم ← ملفات ← عارض، وزر الإضافة، والمراجعة. */
@RunWith(AndroidJUnit4::class)
class BrowseUiTest : UiTestBase() {

    private val february = FileUtils.monthArabicName(2)
    private val march = FileUtils.monthArabicName(3)

    override fun prepare() {
        seed("فاتورة أولى", 2024, 2, 5)
        seed("فاتورة ثانية", 2024, 2, 5)
        seed("عقد", 2024, 2, 9)
        seed("حوالة", 2024, 3, 1)
        seed("غامض", 2024, 3, 2, ContentVerified.AMBIGUOUS)
    }

    private fun openYear() {
        waitText("آخر تحديث للأرشيف")
        click("آخر تحديث للأرشيف")
        waitText("قائمة الأشهر")
    }

    private fun openMonth() { openYear(); click(february); waitText("أيام الشهر التي تحتوي على ملفات") }
    private fun openDay() { openMonth(); click("5 $february"); waitText("فاتورة_أولى") }

    private fun longPress(name: String) {
        rule.onAllNodesWithText(name).onFirst().performTouchInput { longClick() }
        rule.waitForIdle()
    }

    private fun byName(name: String) = rows().first { it.fileName.startsWith(name) }

    // ---------- الشهر ----------

    @Test
    fun month_listSearchAndBack() {
        openYear()
        waitText(march)
        type(february)
        waitGone(march)
        type("لا شيء")
        waitText("لا توجد نتائج")
        clickIcon("رجوع")
        waitText("فحص الآن يدويًا")
    }

    @Test
    fun month_labelAndDelete() {
        openYear()
        clickIcon("خيارات", last = true)
        waitText("تصدير هذا الشهر (ZIP)")
        click("تسمية مخصصة")
        type("شهر الجرد", index = 1)
        click("حفظ")
        waitText("شهر الجرد")

        val before = rows().size
        clickIcon("خيارات", last = true)
        click("حذف")
        click("حذف نهائيًا")
        waitFor { rows().size < before }
        assertEquals("حُذف شهر واحد فقط", 1, rows().map { it.month }.toSet().size)
    }

    // ---------- اليوم ----------

    @Test
    fun day_addValid_duplicate_andImpossibleDate() {
        openMonth()
        clickIcon("إضافة")
        click("إضافة يوم")
        type("30", index = 1)
        click("إنشاء")
        waitText("رقم اليوم يجب أن يكون بين 1 و29")

        type("20", index = 1)
        click("إنشاء")
        waitText("تم إنشاء يوم 20/2/2024")
        waitText("يوم يدوي — لا ملفات بعد")

        clickIcon("إضافة")
        click("إضافة يوم")
        type("20", index = 1)
        click("إنشاء")
        waitText("يوم 20/2/2024 موجود مسبقًا")
    }

    @Test
    fun day_countsSearchAndDelete() {
        openMonth()
        waitText("5 $february")
        type("9")
        waitGone("5 $february")
        clickIcon("خيارات")
        click("حذف")
        click("حذف نهائيًا")
        waitFor { rows().none { it.day == 9 } }
        assertEquals(2, rows().count { it.day == 5 })
    }

    // ---------- الملفات ----------

    @Test
    fun files_searchFiltersGrid() {
        openDay()
        type("ثانية")
        waitGone("فاتورة_أولى")
        waitText("فاتورة_ثانية")
    }

    @Test
    fun files_longPressSelect_selectAll_cancel() {
        openDay()
        longPress("فاتورة_أولى")
        waitText("1 محدد")
        clickIcon("تحديد الكل")
        waitText("2 محدد")
        clickIcon("إلغاء التحديد")
        waitGone("2 محدد")
        longPress("فاتورة_أولى")
        waitText("1 محدد")
        back()
        waitGone("1 محدد")
        waitText("فاتورة_أولى")
    }

    @Test
    fun files_deleteSelected_cancelThenConfirm() {
        openDay()
        val path = byName("فاتورة_أولى").storedPath
        longPress("فاتورة_أولى")
        clickIcon("حذف")
        waitText("هل تريد حذف 1 ملف نهائيًا", substring = true)
        click("إلغاء")
        assertTrue(File(path).exists())

        clickIcon("حذف")
        click("حذف نهائيًا")
        waitGone("فاتورة_أولى")
        assertFalse("الملف يُحذف من القرص", File(path).exists())
        waitText("فاتورة_ثانية")
    }

    @Test
    fun files_deleteLastFile_returnsToDays() {
        openMonth()
        click("9 $february")
        waitText("عقد")
        longPress("عقد")
        clickIcon("حذف")
        click("حذف نهائيًا")
        waitText("أيام الشهر التي تحتوي على ملفات")
        waitGone("9 $february")
    }

    @Test
    fun files_moveSelected_toAnotherDay_andSameDayMessage() {
        openDay()
        longPress("فاتورة_أولى")
        clickIcon("نقل")
        waitText("نقل إلى يوم آخر")
        click("نقل", last = true)
        waitText("الملفات موجودة في هذا اليوم أصلًا")

        clickIcon("نقل")
        waitText("نقل إلى يوم آخر")
        // 31 فبراير غير موجود: يُحفظ في آخر أيام الشهر
        type("31", index = 3)
        click("نقل", last = true)
        waitText("تم نقل 1 ملف إلى 29/2/2024")
        val moved = byName("فاتورة_أولى")
        assertEquals(29, moved.day)
        assertTrue(File(moved.storedPath).exists())
    }

    @Test
    fun files_shareSelected_separateAndMergedPdf() {
        openDay()
        intercept(Intent.ACTION_CHOOSER)
        longPress("فاتورة_أولى")
        clickIcon("تحديد الكل")
        clickIcon("مشاركة")
        click("مشاركة كل ملف لحاله")
        waitFor { lastIntent != null }
        @Suppress("DEPRECATION")
        assertEquals(Intent.ACTION_SEND_MULTIPLE, lastIntent!!.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!.action)

        lastIntent = null
        clickIcon("مشاركة")
        click("دمج الكل في PDF واحد ومشاركته")
        waitFor { lastIntent != null }
        @Suppress("DEPRECATION")
        assertEquals("application/pdf", lastIntent!!.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!.type)
    }

    @Test
    fun files_exportDay_writesZip() {
        val zip = File(context.cacheDir, "day.zip")
        intercept(Intent.ACTION_CREATE_DOCUMENT, Intent().setData(Uri.fromFile(zip)))
        openDay()
        clickIcon("إضافة")
        click("تصدير كل الملفات (ZIP)")
        waitText("تم تصدير 2 ملف")
        assertTrue(zip.length() > 0)
        zip.delete()
    }

    // ---------- العارض ----------

    @Test
    fun viewer_navigatesZoomsShowsInfoAndCloses() {
        openDay()
        click("فاتورة_أولى")
        rule.waitUntil(10_000) { hasIcon("تكبير") }
        waitText("/ 2", substring = true)
        val firstPage = has("1 / 2")
        if (firstPage) { clickIcon("التالي"); waitText("2 / 2"); clickIcon("السابق"); waitText("1 / 2") }
        else { clickIcon("السابق"); waitText("1 / 2"); clickIcon("التالي"); waitText("2 / 2") }

        waitText("100%")
        clickIcon("تكبير")
        waitText("150%")
        clickIcon("تصغير")
        waitText("100%")
        clickIcon("تصغير")
        waitText("100%")

        clickIcon("التفاصيل")
        waitText("الجهة")
        waitText("استيراد يدوي", substring = true)
        clickIcon("التفاصيل")
        waitGone("الجهة")

        back()
        rule.waitUntil(10_000) { !hasIcon("تكبير") }
        waitText("فاتورة_أولى")
    }

    @Test
    fun viewer_rename_locksNameAndKeepsFile() {
        openDay()
        click("فاتورة_أولى")
        clickIcon("إعادة تسمية")
        waitText("إعادة تسمية الملف")
        val fields = rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).fetchSemanticsNodes().size
        type("اسم جديد", index = fields - 1)
        click("حفظ")
        waitFor { rows().any { it.fileName.startsWith("اسم_جديد") } }
        val renamed = byName("اسم_جديد")
        assertTrue(renamed.nameLocked)
        assertTrue(File(renamed.storedPath).exists())
        waitText(renamed.fileName)
    }

    @Test
    fun viewer_share() {
        openDay()
        intercept(Intent.ACTION_CHOOSER)
        click("فاتورة_أولى")
        rule.waitUntil(10_000) { hasIcon("تكبير") }
        clickIcon("مشاركة", last = true)
        waitFor { lastIntent != null }
    }

    // ---------- الإضافة ----------

    @Test
    fun addMenu_showsActions() {
        openDay()
        clickIcon("إضافة")
        for (item in listOf("إنشاء — التقاط صورة", "استيراد — عدة صور من المعرض/الجهاز", "مسح مستند", "استيراد أرشيف (ZIP)", "دمج عدة صفحات")) waitText(item)
    }

    @Test
    fun addMenu_importSeveralFromGallery() {
        val uris = listOf(pngFile("g1.png"), pngFile("g2.png")).map { Uri.fromFile(it) }
        val clip = android.content.ClipData.newRawUri("", uris[0]).apply { addItem(android.content.ClipData.Item(uris[1])) }
        val data = Intent().apply { clipData = clip }
        for (a in listOf("android.provider.action.PICK_IMAGES", "androidx.activity.result.contract.action.PICK_IMAGES", Intent.ACTION_OPEN_DOCUMENT)) intercept(a, data)
        openYear()
        val before = rows().size
        clickIcon("إضافة")
        click("استيراد — عدة صور من المعرض/الجهاز")
        waitText("خيارات الاستيراد")
        click("قصّ الحواف تلقائيًا")
        click("تحسين الصورة تلقائيًا")
        click("استيراد")
        waitText("أُضيف 2 من 2", substring = true)
        waitFor { rows().size == before + 2 }
    }

    @Test
    fun mergeDialog_dayWithoutImages() {
        openDay()
        clickIcon("إضافة")
        click("دمج عدة صفحات")
        waitText("دمج عدة صفحات في PDF")
        val last = rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).fetchSemanticsNodes().size - 1
        type("28", index = last)
        click("إنشاء PDF ومشاركة")
        waitText("لا توجد صور في هذا اليوم")
        click("تم")
        waitGone("دمج عدة صفحات في PDF")
    }

    // ---------- المراجعة ----------

    private fun openPending() {
        clickIcon("القائمة")
        click("قيد المراجعة (1)")
        waitText("مراجعة المعلقة (1)")
        rule.onNode(hasContentDescription("قبول")).assertExists()
    }

    @Test
    fun pending_accept_makesImageVisible() {
        waitText("فحص الآن يدويًا")
        openPending()
        clickIcon("قبول")
        waitText("لا توجد صور معلقة للمراجعة")
        assertTrue(rows().any { it.day == 2 && it.contentVerified == ContentVerified.ACCEPTED })
    }

    @Test
    fun pending_reject_hidesImage() {
        waitText("فحص الآن يدويًا")
        openPending()
        clickIcon("رفض")
        waitText("لا توجد صور معلقة للمراجعة")
        assertTrue(rows().none { it.day == 2 })
    }
}
