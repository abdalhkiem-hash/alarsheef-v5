import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

// ---------- مفتاح Gemini السحابي ----------
// يُقرأ بالأولوية: local.properties (متجاهل في Git — المكان الآمن)
// ثم gradle.properties (مُتتبَّع في Git — للاستخدام في CI بقيم بيئة فقط)
// ثم متغيّر البيئة GEMINI_API_KEY
val geminiApiKey: String = run {
    fun loadProps(fileName: String): Properties = Properties().apply {
        val f = rootProject.file(fileName)
        if (f.exists()) f.inputStream().use { load(it) }
    }
    (loadProps("local.properties").getProperty("GEMINI_API_KEY")
        ?: loadProps("gradle.properties").getProperty("GEMINI_API_KEY")
        ?: System.getenv("GEMINI_API_KEY")
        ?: "").trim()
}

val geminiApiKeyLiteral: String =
    "\"" + geminiApiKey.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.alarsheef.archive"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.alarsheef.archive"
        minSdk = 26
        targetSdk = 34
        versionCode = 5
        versionName = "5.0.0"

        manifestPlaceholders["redirectScheme"] = "com.alarsheef.archive"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // مفتاح Gemini يُحقن في BuildConfig ولا يظهر في المستودع (مصدره ملفات محليّة)
        buildConfigField("String", "GEMINI_API_KEY", geminiApiKeyLiteral)

        // تصدير مخططات Room (exportSchema=true) إلى app/schemas لاستخدامها
        // في اختبارات الترحيل (MigrationTestHelper) ومراجعة المخطط يدويًا
        ksp {
            arg("room.schemaLocation", "$projectDir/schemas")
        }
    }

    sourceSets {
        // اختبارات الترحيل تقرأ المخطط المصدَّر من مجلد assets
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }

    // كل اختبارات الجهاز تعمل على تطبيق منفصل (com.alarsheef.archive.uitest) ببيانات منفصلة:
    // لا يصل أمر اختبار إلى أرشيف المستخدم، ولو ألغى Gradle تثبيت التطبيق بعد الاختبار.
    testBuildType = "uitest"

    buildTypes {
        create("uitest") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".uitest"
            matchingFallbacks += "debug"
            buildConfigField("String", "GEMINI_API_KEY", "\"\"")
            manifestPlaceholders["redirectScheme"] = "com.alarsheef.archive.uitest"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        // اختبارات JVM تمرّ على android.util.Log (سجلات القرار) — تُعاد قيم افتراضية بدل رمي استثناء
        unitTests {
            isReturnDefaultValues = true
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")

    // Compose
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // Room (data layer — added now, used starting the Home-screen step)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // DataStore (onboarding-complete flag, settings later)
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // WorkManager (daily automatic scan)
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // ML Kit Face Detection (on-device) — يستثني الصور الشخصية من السحب التلقائي
    implementation("com.google.mlkit:face-detection:16.1.6")

    // OCR لاتيني مدمج. يُستخدم إن لم يقرأ المحرك العربي النص.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // قراءة عربية على الجهاز. الإنجليزية مدمجة في المكتبة، والعربية في assets/tessdata.
    implementation("dev.ffmpegkit-maintained:tesseract-android:5.5.0")

    // ML Kit Document Scanner (Google Play services) — مسح المستندات بالحواف وتصحيح المنظور
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")

    // DocumentFile — منتقي مجلدات SAF لمجلد الاستيراد المخصص والنسخ الاحتياطي
    implementation("androidx.documentfile:documentfile:1.0.1")

    // ExifInterface — تطبيق اتجاه الدوران عند معالجة الصور المستوردة
    implementation("androidx.exifinterface:exifinterface:1.3.7")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Coil (real image thumbnails + full-screen viewer)
    implementation("io.coil-kt:coil-compose:2.6.0")

    debugImplementation("androidx.compose.ui:ui-tooling")

    // ---------- الاختبارات ----------
    testImplementation("junit:junit:4.13.2")
    // org.json الحقيقي لاختبار قراءة ردود Microsoft على JVM (في أندرويد يأتي مع النظام)
    testImplementation("org.json:json:20231013")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.room:room-testing:2.6.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.06.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
