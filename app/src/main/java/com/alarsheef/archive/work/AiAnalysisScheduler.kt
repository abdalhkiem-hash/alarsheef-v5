package com.alarsheef.archive.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** تشغيل التحليل الذكي كدفعة خلفية (يُستدعى بعد الفحص أو يدويًا) */
object AiAnalysisScheduler {

    fun start(context: Context) {
        val request = OneTimeWorkRequestBuilder<AiAnalysisWorker>().build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            AiAnalysisWorker.ONE_TIME_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    /**
     * متابعة التسمية تلقائيًا بعد توقف السحابة أو بقاء مستندات: لم يكن شيء يعيد التشغيل،
     * فيبقى الباقي بلا تسمية حتى فتح التطبيق أو الفحص التالي.
     */
    fun resumeLater(context: Context, delayMs: Long) {
        val request = OneTimeWorkRequestBuilder<AiAnalysisWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        // APPEND_OR_REPLACE لا REPLACE: قد يُستدعى من عامل المتابعة نفسه، وREPLACE كان سيلغيه وهو يعمل
        WorkManager.getInstance(context).enqueueUniqueWork(
            RESUME_WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request
        )
    }

    private const val RESUME_WORK_NAME = "ai_image_analysis_resume"

    /**
     * يُستدعى من العامل نفسه في نهاية دفعته حين يبقى أرشيف غير محلَّل.
     * KEEP يتجاهل الطلب لأن العامل ما زال قيد التشغيل بالاسم نفسه، فكان التحليل
     * يتوقف بعد أول دفعة حتى إعادة فتح التطبيق. APPEND_OR_REPLACE يُلحق دفعة
     * واحدة بعد الحالية (استدعاء واحد لكل دفعة — لا تراكم).
     */
    fun continueAfterBatch(context: Context) {
        val request = OneTimeWorkRequestBuilder<AiAnalysisWorker>().build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            AiAnalysisWorker.ONE_TIME_WORK_NAME,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request
        )
    }
}