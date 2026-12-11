package com.alarsheef.archive.porter

import com.alarsheef.archive.data.entities.AiCloudMeta
import com.alarsheef.archive.data.entities.ImageLabel
import com.alarsheef.archive.data.entities.OcrText
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArchiveReadingsTest {

    private fun roundTrip(r: ArchiveReadings, id: Long) =
        ArchiveReadings.fromJson(JSONObject(r.toJson().toString()), id)

    @Test
    fun roundTrip_keepsEverything_underNewImageId() {
        val cloud = AiCloudMeta(5, "حوالة \"جوالي\"", "الشركة", "2026-11-29", "16,500", "YER", "سطر\nسطر", "gemini", 77L, "726")
        val r = ArchiveReadings(
            OcrText(5, "نص\nمتعدد | الأسطر", 66L), cloud, listOf(ImageLabel(9, 5, "مستند / ملف نصي", 0.75f, 55L)), 88L
        )
        assertEquals(
            ArchiveReadings(
                OcrText(12, "نص\nمتعدد | الأسطر", 66L), cloud.copy(imageId = 12),
                listOf(ImageLabel(0, 12, "مستند / ملف نصي", 0.75f, 55L)), 88L
            ),
            roundTrip(r, 12)
        )
    }

    @Test
    fun nullAndBlankReference_stayDifferent() {
        val base = AiCloudMeta(1, "", null, null, null, null, null, "m", 1L, null)
        assertEquals(base, roundTrip(ArchiveReadings(null, base, emptyList(), null), 1)!!.cloud)
        assertEquals("", roundTrip(ArchiveReadings(null, base.copy(reference = ""), emptyList(), null), 1)!!.cloud!!.reference)
    }

    @Test
    fun oldBackupOrDamagedField_doesNotBreakImport() {
        assertNull(ArchiveReadings.fromJson(null, 1))
        assertNull(ArchiveReadings.fromJson(JSONObject(), 1))
        val r = ArchiveReadings.fromJson(JSONObject("""{"ocr":{},"cloud":{"x":1},"labels":[1],"analyzedAt":5}"""), 1)!!
        assertNull(r.ocr)
        assertNull(r.cloud)
        assertEquals(5L, r.analyzedAt)
    }
}
