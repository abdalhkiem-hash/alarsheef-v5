package com.alarsheef.archive.ai

/**
 * فحص صحة Gemini: هل المفتاح موجود وصالح، وهل كل نموذج يستجيب.
 * تصنيف الرد ورسائله دوال نقية تُختبر على JVM؛ النداء الفعلي في [GeminiRepository.ping].
 */
object GeminiHealth {

    enum class Status { OK, KEY_MISSING, KEY_REJECTED, MODEL_NOT_FOUND, RATE_LIMITED, UNAVAILABLE, NETWORK, OTHER }

    /** [until] موعد عودة النموذج إن كان التطبيق يتخطاه الآن. */
    class ModelResult(
        val model: String, val status: Status, val httpCode: Int?, val millis: Long, val until: Long? = null,
    )

    class Report(val keyConfigured: Boolean, val results: List<ModelResult>)

    /** يحوّل رمز HTTP إلى حالة. 400 للمفتاح غير الصالح (يردّه Google INVALID_ARGUMENT)، لأن طلب الفحص ثابت وسليم. */
    fun classify(httpCode: Int?, networkFailed: Boolean): Status = when {
        networkFailed -> Status.NETWORK
        httpCode == null -> Status.OTHER
        httpCode in 200..299 -> Status.OK
        httpCode == 400 || httpCode == 401 || httpCode == 403 -> Status.KEY_REJECTED
        httpCode == 404 -> Status.MODEL_NOT_FOUND
        httpCode == 429 -> Status.RATE_LIMITED
        httpCode in 500..599 -> Status.UNAVAILABLE
        else -> Status.OTHER
    }

    fun isOk(status: Status): Boolean = status == Status.OK

    /** رسالة عربية قصيرة لكل حالة. */
    fun message(status: Status): String = when (status) {
        Status.OK -> "متاح ✓"
        Status.KEY_MISSING -> "المفتاح غير مضبوط في local.properties"
        Status.KEY_REJECTED -> "المفتاح مرفوض أو غير صالح"
        Status.MODEL_NOT_FOUND -> "النموذج غير متاح لهذا المفتاح"
        Status.RATE_LIMITED -> "بلغ حدّه المجاني — يعمل التطبيق على النماذج الأخرى"
        Status.UNAVAILABLE -> "خدمة Google مشغولة، أعد المحاولة لاحقًا"
        Status.NETWORK -> "لا اتصال بالإنترنت"
        Status.OTHER -> "رد غير متوقع"
    }

    /** يفحص النموذج الفعّال، فإن لم يوجد (404) فحص البديل أيضًا. المفتاح المفقود يعيد تقريرًا بلا نداء شبكة. */
    suspend fun check(): Report {
        if (!GeminiRepository.isConfigured()) return Report(false, emptyList())
        suspend fun run(model: String): ModelResult {
            val ping = GeminiRepository.ping(model)
            val status = classify(ping.httpCode, ping.networkFailed)
            // المفتاح والشبكة سليمان لكن التطبيق يتخطى النموذج الآن: السبب الحقيقي وموعد العودة
            val skip = GeminiRepository.skipInfo(model)
            if (status == Status.OK && skip != null) {
                val why = if (skip.second.contains("429")) Status.RATE_LIMITED else Status.UNAVAILABLE
                return ModelResult(model, why, null, ping.millis, skip.first)
            }
            return ModelResult(model, status, ping.httpCode, ping.millis)
        }
        // حالة كل نموذج في السلسلة. المفتاح المرفوض أو انقطاع الشبكة يوقف الفحص
        // لأن بقية النماذج ستفشل للسبب نفسه.
        val results = ArrayList<ModelResult>()
        for (model in GeminiRepository.MODEL_CHAIN) {
            val result = run(model)
            results += result
            if (result.status == Status.KEY_REJECTED || result.status == Status.NETWORK) break
        }
        return Report(true, results)
    }
}
