package com.alarsheef.archive.porter

import com.alarsheef.archive.data.entities.AiCloudMeta
import com.alarsheef.archive.data.entities.ImageLabel
import com.alarsheef.archive.data.entities.OcrText
import org.json.JSONArray
import org.json.JSONObject

/**
 * قراءات ملف واحد (نص OCR + نتيجة Gemini + الوسوم) كما تُحفظ في metadata.json، حتى لا تُعاد
 * القراءة بعد الاستعادة. معرّف الصورة لا يُحفظ: يتغيّر في كل استعادة ويُمرَّر عند القراءة.
 */
data class ArchiveReadings(
    val ocr: OcrText?,
    val cloud: AiCloudMeta?,
    val labels: List<ImageLabel>,
    val analyzedAt: Long?,
) {
    val isEmpty: Boolean get() = ocr == null && cloud == null && labels.isEmpty() && analyzedAt == null

    fun toJson(): JSONObject = JSONObject().apply {
        analyzedAt?.let { put("analyzedAt", it) }
        ocr?.let { put("ocr", JSONObject().put("text", it.text).put("at", it.recognizedAt)) }
        cloud?.let { c ->
            // put بقيمة null يُسقط الحقل: الفرق بين null و«» في reference مقصود ويبقى
            put(
                "cloud", JSONObject()
                    .put("description", c.description)
                    .put("vendor", c.vendor)
                    .put("invoiceDate", c.invoiceDate)
                    .put("amount", c.amount)
                    .put("currency", c.currency)
                    .put("details", c.details)
                    .put("model", c.model)
                    .put("at", c.analyzedAt)
                    .put("reference", c.reference)
            )
        }
        if (labels.isNotEmpty()) {
            put("labels", JSONArray().also { arr ->
                labels.forEach {
                    arr.put(
                        JSONObject().put("label", it.label)
                            .put("confidence", it.confidence.toDouble()).put("at", it.createdAt)
                    )
                }
            })
        }
    }

    companion object {
        /** null إن لم توجد قراءات. حقل تالف يُتجاهل وحده: الصورة أهم من قراءتها. */
        fun fromJson(json: JSONObject?, imageId: Long): ArchiveReadings? {
            if (json == null) return null
            val ocr = runCatching {
                json.optJSONObject("ocr")?.let { OcrText(imageId, it.getString("text"), it.optLong("at")) }
            }.getOrNull()
            val cloud = runCatching {
                json.optJSONObject("cloud")?.let {
                    AiCloudMeta(
                        imageId = imageId,
                        description = it.getString("description"),
                        vendor = it.text("vendor"),
                        invoiceDate = it.text("invoiceDate"),
                        amount = it.text("amount"),
                        currency = it.text("currency"),
                        details = it.text("details"),
                        model = it.optString("model"),
                        analyzedAt = it.optLong("at"),
                        reference = it.text("reference"),
                    )
                }
            }.getOrNull()
            val labels = runCatching {
                val arr = json.optJSONArray("labels") ?: JSONArray()
                (0 until arr.length()).map { i ->
                    arr.getJSONObject(i).let {
                        ImageLabel(
                            imageId = imageId, label = it.getString("label"),
                            confidence = it.optDouble("confidence", 0.0).toFloat(), createdAt = it.optLong("at")
                        )
                    }
                }
            }.getOrDefault(emptyList())
            val analyzedAt = json.optLong("analyzedAt").takeIf { it > 0 }
            return ArchiveReadings(ocr, cloud, labels, analyzedAt).takeUnless { it.isEmpty }
        }

        private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key)
    }
}
