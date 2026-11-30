package com.alarsheef.archive.ui

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.alarsheef.archive.MainActivity
import com.alarsheef.archive.data.AppDatabase
import com.alarsheef.archive.data.entities.ContentVerified
import com.alarsheef.archive.data.entities.SourceApp
import com.alarsheef.archive.data.repository.ArchiveRepository
import com.alarsheef.archive.settings.OnboardingPreferences
import com.alarsheef.archive.settings.SettingsPreferences
import com.alarsheef.archive.testutil.IsolatedArchive.Companion.noon
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import java.io.File

/**
 * أساس اختبارات الشاشات: التطبيق الحقيقي كاملًا ببياناته، لكن في تطبيق الاختبار المنفصل فقط.
 * كل اختبار يبدأ بأرشيف فارغ ثم يضيف ما يحتاجه عبر [seed].
 */
abstract class UiTestBase(private val onboardingDone: Boolean = true) {

    protected val context: Context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    protected val prefs by lazy { SettingsPreferences(context) }
    protected val db by lazy { AppDatabase.getInstance(context) }
    protected val repository by lazy { ArchiveRepository(context) }

    private val monitors = mutableListOf<Instrumentation.ActivityMonitor>()

    private val cleanState = object : ExternalResource() {
        override fun before() {
            // حاجز أمان: هذه الاختبارات تمسح البيانات، فلا تبدأ أبدًا على تطبيق المستخدم
            check(context.packageName.endsWith(".uitest")) { "اختبارات الشاشات ممنوعة على ${context.packageName}" }
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .executeShellCommand("input keyevent KEYCODE_WAKEUP").close()
            WorkManager.getInstance(context).cancelAllWork().result.get()
            runBlocking {
                prefs.setAutoImport(false)
                prefs.setBackupEnabled(false)
                prefs.setBackupFrequency("daily")
                prefs.setImportAutoCrop(true)
                prefs.setImportAutoEnhance(true)
                OnboardingPreferences(context).setOnboardingDone(onboardingDone)
            }
            db.clearAllTables()
            File(context.filesDir, "archive").deleteRecursively()
            prepare()
        }
    }

    protected val rule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(cleanState).around(rule)

    /** بيانات الاختبار قبل فتح الشاشة. */
    protected open fun prepare() {}

    @After
    fun removeMonitors() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        monitors.forEach { instrumentation.removeMonitor(it) }
    }

    // ---------- بيانات ----------

    private var seeded = 0

    protected fun pngFile(name: String = "seed.png"): File {
        val n = ++seeded
        val bitmap = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb((n * 47) % 256, (n * 91) % 256, (n * 13) % 256))
        return File(context.cacheDir, "${n}_$name").apply {
            outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    protected fun seed(
        name: String, year: Int, month: Int, day: Int,
        status: ContentVerified = ContentVerified.ACCEPTED,
    ) = runBlocking {
        repository.importFile(
            pngFile(), SourceApp.MANUAL_IMPORT, originalDate = noon(year, month, day),
            contentVerified = status, preferredBaseName = name,
        )
        Unit
    }

    protected fun rows() = runBlocking { db.archivedImageDao().getAllOnce() }

    // ---------- تفاعل ----------

    /** الشاشة لم تُرسم بعد (فتح التطبيق/عودة من النوم) = العنصر غير موجود بعد، لا فشل. */
    private fun drawn(find: () -> Boolean): Boolean = try { find() } catch (e: IllegalStateException) { false }

    protected fun has(text: String, substring: Boolean = false): Boolean = drawn {
        rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }

    protected fun waitText(text: String, substring: Boolean = false) =
        rule.waitUntil(10_000) { has(text, substring) }

    protected fun waitGone(text: String, substring: Boolean = false) =
        rule.waitUntil(10_000) { !has(text, substring) }

    protected fun waitFor(condition: () -> Boolean) = rule.waitUntil(10_000) { condition() }

    protected fun click(text: String, last: Boolean = false) {
        waitText(text)
        rule.onAllNodesWithText(text).let { if (last) it.onLast() else it.onFirst() }.performClick()
        rule.waitForIdle()
    }

    protected fun hasIcon(description: String): Boolean =
        drawn { rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty() }

    protected fun clickIcon(description: String, last: Boolean = false) {
        rule.waitUntil(10_000) { hasIcon(description) }
        rule.onAllNodesWithContentDescription(description).let { if (last) it.onLast() else it.onFirst() }.performClick()
        rule.waitForIdle()
    }

    /** يكتب في حقل الإدخال ذي الترتيب [index]. */
    protected fun type(value: String, index: Int = 0) {
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size > index }
        rule.onAllNodes(hasSetTextAction())[index].performTextReplacement(value)
        rule.waitForIdle()
    }

    protected fun scrollToIcon(description: String) {
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasContentDescription(description))
        rule.waitForIdle()
    }

    protected fun scrollToText(text: String) {
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text))
        rule.waitForIdle()
    }

    protected fun back() {
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    protected val toggle = SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState)

    /** يعترض نافذة نظام (مشاركة/منتقي ملفات) فلا تُفتح، ويعيد [data] نتيجةً لها. */
    protected fun intercept(action: String, data: Intent? = null): Instrumentation.ActivityMonitor {
        val result = Instrumentation.ActivityResult(if (data == null) Activity.RESULT_CANCELED else Activity.RESULT_OK, data)
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? =
                if (intent.action == action) { lastIntent = intent; result } else null
        }
        InstrumentationRegistry.getInstrumentation().addMonitor(monitor)
        monitors += monitor
        return monitor
    }

    @Volatile
    protected var lastIntent: Intent? = null
}
