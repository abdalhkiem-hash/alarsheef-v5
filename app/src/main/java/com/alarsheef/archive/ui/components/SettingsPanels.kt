package com.alarsheef.archive.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alarsheef.archive.data.repository.ArchiveRepository
import com.alarsheef.archive.scanner.WorkScheduler
import android.widget.Toast
import com.alarsheef.archive.scanner.ImportRules
import com.alarsheef.archive.onedrive.OneDriveAuth
import com.alarsheef.archive.onedrive.OneDriveProtocol
import com.alarsheef.archive.settings.SettingsPreferences
import com.alarsheef.archive.ui.theme.GlassBorder
import com.alarsheef.archive.ui.theme.GlassSoft
import com.alarsheef.archive.ui.theme.TealBright
import com.alarsheef.archive.work.BackupScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// ---------- عناصر بصرية مشتركة بأسلوب معاينة الشاشات (srow / seg / btn) ----------

/** عنوان اللوحة: كبير وعريض ووسطًا (panelTitle في المعاينة) */
@Composable
internal fun PanelTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.ExtraBold,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
    )
}

/** صف شفاف18% بحواف14 — يُستخدم داخل كل لوحات القائمة الجانبية */
@Composable
internal fun SettingRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .background(GlassSoft, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = TealBright,
                checkedThumbColor = com.alarsheef.archive.ui.theme.OnAccent,
                checkedBorderColor = Color.Transparent,
                uncheckedTrackColor = Color.White.copy(alpha = 0.3f),
                uncheckedThumbColor = Color.White,
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}

/** عنوان قسم فرعي عريض (subhead في المعاينة) */
@Composable
internal fun SubHead(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = Color.White.copy(alpha = 0.9f),
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)
    )
}

/** زر كامل العرض: أبيض90% + نص تركوازي غامق (btnFull في المعاينة) */
@Composable
internal fun BtnFull(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = com.alarsheef.archive.ui.theme.Accent,
            contentColor = com.alarsheef.archive.ui.theme.OnAccent
        )
    ) {
        Text(text, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
    }
}

/** زر حدّي شفاف بحدود بيضاء50% (btnOutline في المعاينة) */
@Composable
internal fun BtnOutline(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.5f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
    ) {
        Text(text, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
    }
}

/** مقطع اختياري (seg في المعاينة): مُفعَّل = أبيض90% ونص تركوازي */
@Composable
internal fun SegChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(
        label,
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        color = if (selected) com.alarsheef.archive.ui.theme.OnAccent else Color.White,
        modifier = modifier
            .background(
                if (selected) com.alarsheef.archive.ui.theme.Accent else GlassSoft,
                RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp)
    )
}

/** نص ملاحظة صغير باستعلاء65% (note2 في المعاينة) */
@Composable
internal fun NoteSmall(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = Color.White.copy(alpha = 0.65f),
        modifier = modifier.padding(top = 8.dp)
    )
}

/** اسم مقروء لمجلد SAF من رابطه، مثل: Android/media/.../WhatsApp Business Documents. */
internal fun folderLabel(treeUri: String): String =
    android.net.Uri.decode(treeUri.substringAfter("/tree/", treeUri)).substringAfter(':')

// ---------- اللوحات ----------

@Composable
fun SettingsPanelContent(
    prefs: SettingsPreferences,
    repository: ArchiveRepository,
    scope: CoroutineScope,
    onPickImportFolder: () -> Unit,
    onPickBusinessDocsFolder: () -> Unit,
) {
    val context = LocalContext.current
    val autoImport by prefs.autoImport.collectAsStateWithLifecycle(initialValue = true)
    val importFolderUri by prefs.importFolderUri.collectAsStateWithLifecycle(initialValue = null)
    val businessDocsUri by prefs.whatsappBusinessDocumentsTreeUri.collectAsStateWithLifecycle(initialValue = null)
    val documentTypes by repository.observeDocumentTypes().collectAsStateWithLifecycle(initialValue = emptyList())
    val oneDriveAccount by OneDriveAuth.account.collectAsStateWithLifecycle()
    val oneDrivePath by prefs.oneDrivePath.collectAsStateWithLifecycle(initialValue = OneDriveProtocol.DEFAULT_PATH)
    var oneDrivePathDraft by remember { mutableStateOf<String?>(null) }
    var typeName by remember { mutableStateOf("") }
    var typeKeywords by remember { mutableStateOf("") }
    var typeMessage by remember { mutableStateOf<String?>(null) }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        cursorColor = Color.White,
        focusedBorderColor = Color.White.copy(alpha = 0.6f),
        unfocusedBorderColor = Color.White.copy(alpha = 0.35f),
        focusedLabelColor = Color.White.copy(alpha = 0.85f),
        unfocusedLabelColor = Color.White.copy(alpha = 0.65f),
    )

    Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState())) {
        PanelTitle("الإعدادات")
        SettingRow("الاستيراد التلقائي اليومي", autoImport) { enabled ->
            scope.launch {
                prefs.setAutoImport(enabled)
                if (enabled) {
                    WorkScheduler.scheduleDailyScan(context)
                    WorkScheduler.runOnce(context)
                } else {
                    WorkScheduler.cancelDailyScan(context)
                }
            }
        }

        SubHead("واتساب أعمال")
        Text(
            "صور إشعارات الحوالات والمستندات وملفات PDF التي تصل اليوم إلى واتساب أعمال تُؤرشف. واتساب العادي والمعرض والتنزيلات لا تُفحص. الإضافة اليدوية تبقى من زر الإضافة.",
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.75f),
        )
        BtnOutline(
            if (businessDocsUri != null) "تغيير مجلد مستندات واتساب أعمال" else "اختيار مجلد مستندات واتساب أعمال",
            onPickBusinessDocsFolder,
            Modifier.padding(top = 8.dp)
        )
        NoteSmall(
            if (businessDocsUri != null) {
                "المجلد الحالي: ${folderLabel(businessDocsUri!!)}\nيُفحص هذا المجلد، ويُؤرشف ملف PDF الذي وصل اليوم فقط."
            } else {
                "مطلوب لملفات PDF لأن أندرويد يمنع قراءتها دون اختيار المجلد: Android › media › com.whatsapp.w4b › WhatsApp Business › Media › WhatsApp Business Documents."
            }
        )
        Spacer(Modifier.height(14.dp))
        SubHead("ملف اليومية من OneDrive")
        Text(
            "اربط حساب OneDrive مرة واحدة. يستورد التطبيق منه كل يوم ملف «${ImportRules.DAILY_FILE_NAME}» " +
                "من مجلد تاريخ اليوم (بصيغة يوم-شهر-سنة) وحده، ويبقيه PDF كما هو. القراءة فقط ولا يُعدَّل شيء في حسابك.",
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.75f),
        )
        if (oneDriveAccount == null) {
            BtnFull(
                "ربط حساب OneDrive",
                onClick = {
                    if (!OneDriveAuth.startSignIn(context)) {
                        Toast.makeText(context, "لا يوجد متصفح لإكمال تسجيل الدخول", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.padding(top = 8.dp)
            )
        } else {
            NoteSmall("مرتبط بالحساب: $oneDriveAccount", Modifier.padding(top = 8.dp))
            OutlinedTextField(
                value = oneDrivePathDraft ?: oneDrivePath,
                onValueChange = {
                    oneDrivePathDraft = it
                    scope.launch { prefs.setOneDrivePath(it) }
                },
                label = { Text("مسار الأرشيف في OneDrive") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
            )
            NoteSmall("{year} تُستبدل بسنة اليوم تلقائيًا، فيبقى المسار صالحًا في السنة الجديدة (مثال: 2027/الارشيف).")
            BtnOutline(
                "فصل الحساب",
                onClick = { OneDriveAuth.signOut(context) },
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        Spacer(Modifier.height(10.dp))
        SubHead("مجلد محلي على الهاتف (بديل)")
        BtnOutline(
            if (importFolderUri != null) "تغيير مجلد الإدخال" else "اختيار مجلد الإدخال",
            onPickImportFolder,
            Modifier.padding(top = 8.dp)
        )
        if (importFolderUri != null) {
            NoteSmall("المجلد الحالي: ${folderLabel(importFolderUri!!)}\nيُفحص كل يوم: يُجرَّب مجلد يوم العمل (6ص ← 6ص) ثم تاريخ التقويم. إن لم يظهر المجلد أو الملف بعد، يُعاد الفحص لاحقًا.")
        } else {
            NoteSmall("بلا مجلد يبقى الفحص على واتساب أعمال فقط.")
        }
        NoteSmall("الفحص اليدوي من زر «فحص الآن يدويًا» في الشاشة الرئيسية.")

        SubHead("نوع مستند جديد")
        Text(
            "الأنواع الجاهزة: إشعار دائن، إشعار مدين، فاتورة، حوالة، إيصال، حركة صندوق، عقد، هوية. نوع آخر يُدرج مرة واحدة: اسمه في أول الملف، وكلمة تظهر على الورقة.",
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.75f),
        )
        OutlinedTextField(
            value = typeName,
            onValueChange = { typeName = it },
            label = { Text("اسم النوع") },
            placeholder = { Text("تعميد") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            colors = fieldColors,
        )
        OutlinedTextField(
            value = typeKeywords,
            onValueChange = { typeKeywords = it },
            label = { Text("كلمة على الورقة") },
            placeholder = { Text("تعميد صرف") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            colors = fieldColors,
        )
        BtnFull("إدراج النوع في القاعدة", onClick = {
            scope.launch {
                val stored = repository.addDocumentType(typeName, typeKeywords)
                if (stored == null) {
                    typeMessage = "اكتب اسم النوع وكلمة تظهر على الورقة."
                } else {
                    val renamed = repository.retitleForType(stored)
                    typeName = ""
                    typeKeywords = ""
                    typeMessage = if (renamed > 0) {
                        "أُدرج «$stored» وتحدّث اسم $renamed ملف."
                    } else {
                        "أُدرج «$stored». أي ورقة في المجلد فيها هذه الكلمة تأخذ هذا النوع."
                    }
                }
            }
        }, modifier = Modifier.padding(top = 8.dp))
        typeMessage?.let { NoteSmall(it) }
        if (documentTypes.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            documentTypes.forEach { type ->
                Text(
                    type.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 6.dp)
                )
                Text(
                    type.keywords.replace("\n", " · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.7f)
                )
            }
        }
    }
}

@Composable
fun BackupPanelContent(
    prefs: SettingsPreferences,
    scope: CoroutineScope,
    onPickBackupFolder: () -> Unit
) {
    val context = LocalContext.current
    val enabled by prefs.backupEnabled.collectAsStateWithLifecycle(initialValue = false)
    val frequency by prefs.backupFrequency.collectAsStateWithLifecycle(initialValue = "daily")
    val folderUri by prefs.backupFolderUri.collectAsStateWithLifecycle(initialValue = null)
    val lastBackupAt by prefs.lastBackupAt.collectAsStateWithLifecycle(initialValue = 0L)

    Column(Modifier.padding(20.dp)) {
        PanelTitle("النسخة الاحتياطية")

        SettingRow("تفعيل النسخ الاحتياطي التلقائي", enabled) { on ->
            scope.launch {
                prefs.setBackupEnabled(on)
                if (on) {
                    BackupScheduler.schedule(context)
                    BackupScheduler.runOnce(context)
                } else {
                    BackupScheduler.cancel(context)
                }
            }
        }

        if (enabled) {
            SubHead("التكرار")
            Row(Modifier.fillMaxWidth()) {
                SegChip("يومي", frequency == "daily", Modifier.weight(1f)) {
                    scope.launch {
                        prefs.setBackupFrequency("daily")
                        BackupScheduler.schedule(context)
                    }
                }
                Spacer(Modifier.width(8.dp))
                SegChip("أسبوعي", frequency == "weekly", Modifier.weight(1f)) {
                    scope.launch {
                        prefs.setBackupFrequency("weekly")
                        BackupScheduler.schedule(context)
                    }
                }
            }
        }

        BtnOutline(
            if (folderUri != null) "تغيير مجلد النسخ الاحتياطي" else "تحديد مجلد النسخ الاحتياطي",
            onPickBackupFolder,
            Modifier.padding(top = 14.dp)
        )
        NoteSmall(
            if (lastBackupAt > 0L) "آخر نسخة احتياطية: ${com.alarsheef.archive.util.FileUtils.formatDate(lastBackupAt)}"
            else "لم تُنفَّذ أي نسخة احتياطية بعد."
        )
        if (enabled) {
            val now = System.currentTimeMillis()
            val due = BackupScheduler.dueAt(lastBackupAt, now, frequency == "weekly")
            NoteSmall(
                if (due > now) "النسخة القادمة: ${com.alarsheef.archive.util.FileUtils.formatDate(due)} الساعة 11:30 ليلًا"
                else "النسخة مستحقة الآن، وستُنفَّذ عند أول فرصة."
            )
        }
    }
}

@Composable
fun ExportImportPanelContent(onExport: () -> Unit, onImport: () -> Unit) {
    Column(Modifier.padding(20.dp)) {
        PanelTitle("تصدير / استيراد الأرشيف")
        BtnFull("تصدير الأرشيف كامل (ZIP)", onExport)
        Spacer(Modifier.height(10.dp))
        BtnOutline("استيراد أرشيف من ملف ZIP", onImport)
        NoteSmall("التصدير يشمل كل الصور والملفات والتسميات؛ الاستيراد يدمج أرشيفًا سابقًا بدون حذف الحالي.")
    }
}

@Composable
fun AboutPanelContent() {
    Column(Modifier.padding(20.dp)) {
        PanelTitle("حول التطبيق")
        Column(
            Modifier
                .fillMaxWidth()
                .background(
                    androidx.compose.ui.graphics.Color.White.copy(alpha = 0.24f),
                    RoundedCornerShape(18.dp)
                )
                .border(1.dp, GlassBorder, RoundedCornerShape(18.dp))
                .padding(16.dp)
        ) {
            Text(
                "تطبيق الأرشيف — الإصدار 5.0.0",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Text(
                "أرشفة تلقائية للصور وملفات PDF من واتساب والاستديو والملفات، مرتبة سنة ← شهر ← يوم، مع تحكم كامل يدوي (نقل، حذف، مشاركة) وتصدير/استيراد ZIP ونسخ احتياطي فعلي.",
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}
