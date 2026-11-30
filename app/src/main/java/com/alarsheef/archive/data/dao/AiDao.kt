package com.alarsheef.archive.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.alarsheef.archive.data.entities.AiCloudMeta
import com.alarsheef.archive.data.entities.FaceGroup
import com.alarsheef.archive.data.entities.FaceGroupMember
import com.alarsheef.archive.data.entities.ImageLabel
import com.alarsheef.archive.data.entities.OcrText
import kotlinx.coroutines.flow.Flow

/** مجموعة وجوه مع عدد أعضائها ومساحة أول رقم وجد فيها (للعرض كغلاف) */
data class FaceGroupRow(val groupKey: String, val name: String?, val memberCount: Int, val coverCropPath: String?)

/** ممثل مجموعة (أول بصمة) — يُستخدم لمطابقة الوجوه الجديدة عبر تشغيلات متعددة */
data class FaceGroupRep(val groupKey: String, val repHash: String)

/** عضو مجموعة مع معلومة مسار الصورة الأصلية — لتعديل العارض عند النقر */
data class FaceMemberRow(
    val memberId: Long,
    val groupKey: String,
    val cropPath: String,
    val imageId: Long,
    val imagePath: String,   // مسار الصورة الأصلية في archived_images
    val year: Int,
    val month: Int,
    val day: Int
)

@Dao
interface AiDao {

    // ---------- OCR ----------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOcr(ocr: OcrText)

    @Query("SELECT * FROM ocr_texts WHERE imageId = :imageId")
    fun observeOcrByImage(imageId: Long): Flow<OcrText?>

    // ---------- الوسوم التلقائية ----------

    @Insert
    suspend fun insertLabels(labels: List<ImageLabel>)

    @Query("DELETE FROM image_labels WHERE imageId = :imageId")
    suspend fun deleteLabelsForImage(imageId: Long)

    @Query("SELECT * FROM image_labels WHERE imageId = :imageId ORDER BY confidence DESC")
    fun observeLabelsForImage(imageId: Long): Flow<List<ImageLabel>>

    // ---------- نتائج التحليل السحابي (Gemini: وصف + فاتورة) ----------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCloudMeta(meta: AiCloudMeta)

    @Query("SELECT * FROM ai_cloud_meta WHERE imageId = :imageId")
    fun observeCloudMeta(imageId: Long): Flow<AiCloudMeta?>

    @Query("DELETE FROM ai_cloud_meta WHERE imageId IN (:ids)")
    suspend fun deleteCloudMetaForImageIds(ids: List<Long>)

    // ---------- استخراج رقم المرجع للمستندات المحلَّلة قبل إضافة الحقل ----------
    // reference = NULL تعني «لم يُسأل عنه بعد»؛ «» تعني «سُئل ولا رقم واضح»، فلا يُعاد السؤال.

    @Query(
        """SELECT i.* FROM archived_images i JOIN ai_cloud_meta m ON m.imageId = i.id
           WHERE m.reference IS NULL
             AND (m.vendor IS NOT NULL OR m.amount IS NOT NULL OR m.details IS NOT NULL)
             AND i.contentVerified NOT IN (2, 3)
           ORDER BY i.capturedAt DESC LIMIT :limit"""
    )
    suspend fun imagesMissingReference(limit: Int): List<com.alarsheef.archive.data.entities.ArchivedImage>

    @Query(
        """SELECT COUNT(*) FROM ai_cloud_meta m JOIN archived_images i ON m.imageId = i.id
           WHERE m.reference IS NULL
             AND (m.vendor IS NOT NULL OR m.amount IS NOT NULL OR m.details IS NOT NULL)
             AND i.contentVerified NOT IN (2, 3)"""
    )
    fun observeMissingReferenceCount(): Flow<Int>

    @Query("UPDATE ai_cloud_meta SET reference = :reference WHERE imageId = :imageId")
    suspend fun setReference(imageId: Long, reference: String)

    // ---------- مجموعات الوجوه ----------

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertFaceGroup(group: FaceGroup)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertFaceMember(member: FaceGroupMember)

    @Query(
        """SELECT g.groupKey AS groupKey, g.name AS name, COUNT(m.id) AS memberCount,
                  MIN(m.cropPath) AS coverCropPath
           FROM face_groups g LEFT JOIN face_group_members m ON g.groupKey = m.groupKey
           GROUP BY g.groupKey ORDER BY memberCount DESC"""
    )
    fun observeFaceGroupRows(): Flow<List<FaceGroupRow>>

    @Query(
        """SELECT m.id AS memberId, m.groupKey AS groupKey, m.cropPath AS cropPath,
                  i.id AS imageId, i.storedPath AS imagePath, i.year AS year, i.month AS month, i.day AS day
           FROM face_group_members m JOIN archived_images i ON m.imageId = i.id
           WHERE m.groupKey = :groupKey ORDER BY i.year DESC, i.month DESC, i.day DESC"""
    )
    fun observeFaceMembers(groupKey: String): Flow<List<FaceMemberRow>>

    @Query("UPDATE face_groups SET name = :name WHERE groupKey = :groupKey")
    suspend fun renameFaceGroup(groupKey: String, name: String?)

    @Query("SELECT cropPath FROM face_group_members WHERE groupKey = :groupKey")
    suspend fun cropPathsForGroup(groupKey: String): List<String>

    @Query("DELETE FROM face_group_members WHERE groupKey = :groupKey")
    suspend fun deleteFaceGroupMembers(groupKey: String)

    @Query("DELETE FROM face_groups WHERE groupKey = :groupKey")
    suspend fun deleteFaceGroup(groupKey: String)

    // ---------- التنظيف: إعادة تحليل / حذف صور ----------

    @Query("SELECT * FROM face_group_members WHERE imageId = :imageId")
    suspend fun membersForImage(imageId: Long): List<FaceGroupMember>

    @Query("DELETE FROM face_group_members WHERE imageId = :imageId")
    suspend fun deleteMembersForImage(imageId: Long)

    @Query("SELECT cropPath FROM face_group_members WHERE imageId IN (:ids)")
    suspend fun cropPathsForImageIds(ids: List<Long>): List<String>

    @Query("DELETE FROM ocr_texts WHERE imageId IN (:ids)")
    suspend fun deleteOcrForImageIds(ids: List<Long>)

    @Query("DELETE FROM image_labels WHERE imageId IN (:ids)")
    suspend fun deleteLabelsForImageIds(ids: List<Long>)

    @Query("DELETE FROM face_group_members WHERE imageId IN (:ids)")
    suspend fun deleteMembersForImageIds(ids: List<Long>)

    @Query("SELECT groupKey, MIN(descriptorHash) AS repHash FROM face_group_members GROUP BY groupKey")
    suspend fun faceGroupRepresentatives(): List<FaceGroupRep>

    @Query(
        """SELECT DISTINCT g.name FROM face_groups g
           JOIN face_group_members m ON g.groupKey = m.groupKey
           WHERE m.imageId IN (:ids) AND g.name IS NOT NULL AND g.name != ''"""
    )
    suspend fun namedGroupsForImages(ids: List<Long>): List<String>

    // ---------- قراءات ملف واحد للنسخ الاحتياطي ----------

    @Query("SELECT * FROM ocr_texts WHERE imageId = :imageId")
    suspend fun ocrOnce(imageId: Long): OcrText?

    @Query("SELECT * FROM ai_cloud_meta WHERE imageId = :imageId")
    suspend fun cloudMetaOnce(imageId: Long): AiCloudMeta?

    @Query("SELECT * FROM image_labels WHERE imageId = :imageId ORDER BY id")
    suspend fun labelRowsOnce(imageId: Long): List<ImageLabel>

    // ---------- استعلامات مساعدة للبحث والاقتراحات ----------

    @Query("SELECT label FROM image_labels WHERE imageId = :imageId")
    suspend fun labelsForImage(imageId: Long): List<String>

    @Query("SELECT text FROM ocr_texts WHERE imageId = :imageId")
    suspend fun textForImage(imageId: Long): String?

    /** عدد الصور المصنَّفة "مستند/ملف نصي" ضمن سنة معيّنة — لبطاقة إحصاء الرئيسية. */
    @Query(
        """SELECT COUNT(DISTINCT l.imageId) FROM image_labels l
           JOIN archived_images i ON l.imageId = i.id
           WHERE l.label = 'مستند / ملف نصي' AND i.year = :year AND i.contentVerified NOT IN (2, 3)"""
    )
    fun observeDocumentCount(year: Int): Flow<Int>
}