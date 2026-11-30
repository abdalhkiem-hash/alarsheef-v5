package com.alarsheef.archive.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alarsheef.archive.settings.OnboardingPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OnboardingUiTest : UiTestBase(onboardingDone = false) {

    private fun done() = runBlocking { OnboardingPreferences(context).onboardingDone.first() }

    @Test
    fun nextThroughSlides_thenSkipPermission_opensHome() {
        waitText("مجلد الإدخال")
        click("التالي")
        waitText("تنظيم واضح")
        click("التالي")
        waitText("تحكم كامل بين يديك")
        click("ابدأ")
        waitText("السماح بالوصول إلى الصور")
        click("تخطي الآن")
        waitText("لا يوجد أرشيف بعد")
        assertTrue(done())
    }

    @Test
    fun skip_goesStraightToPermission() {
        click("تخطي")
        waitText("احفظ مستنداتك بذكاء")
    }
}
