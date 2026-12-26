plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.koratime"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.koratime.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        // العربية والإنجليزية؛ الافتراضية تُفرض من Lang.kt لا من إعداد الجهاز
        resourceConfigurations += listOf("ar", "en")
    }

    // مفتاح توقيع ثابت بين البنايات: بدونه يولّد كل بناء مفتاحاً عشوائياً،
    // فيرفض أندرويد تثبيت التحديث فوق النسخة القديمة («التطبيق غير مثبّت»)
    // ويضطر المستخدم لحذفها وفقد إعداداته. المسار يضعه إجراء البناء.
    signingConfigs {
        getByName("debug") {
            val shared = System.getenv("KT_KEYSTORE")?.let { file(it) }
            if (shared != null && shared.exists()) {
                storeFile = shared
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    // النسخة الموزّعة «release» لا «debug»: نسخة التصحيح أبطأ بكثير في Compose
    // (تنقّل الأقسام والقوائم والصور)، وتوقَّع بالمفتاح نفسه فتثبت فوق القديمة
    buildTypes {
        release {
            // R8 يعمل: بدونه تبقى في كل رسم لـ Compose نداءات التتبّع ومعلومات
            // المصدر (يحذفها R8 بقواعد Compose)، والشيفرة ٣٠ م.ب بلا تحسين، فكل
            // التبويبات أثقل. كان أوقف البثّ للتلفزيون مرة: البثّ ومكتباته تبقى
            // كما هي بلا حذف ولا تغيير أسماء (proguard-rules.pro)
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // نسخة العرض للمشتري: التطبيق نفسه مع عدّاد وقفل عن بُعد (src/demo).
        // معرّف مستقل فتُثبَّت بجانب الأساسية ولا تكتب فوقها، ولا تُبنى إلا
        // بإجراء android-demo.yml
        create("demo") {
            initWith(getByName("release"))
            applicationIdSuffix = ".demo"
            versionNameSuffix = "-demo"
            matchingFallbacks += listOf("release")
        }
    }

    // فحص lint في بناء release قد يوقف النسخة لتحذير لا يمسّ عملها
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.core)
    implementation(libs.androidx.browser)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.ui)
    implementation(libs.media3.cast)
    implementation(libs.play.cast.framework)
    implementation(libs.androidx.mediarouter)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.webkit)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.serialization.json)
}

// مصدر واحد للبيانات: ملفا القنوات والتعريب يعيشان في مشروع الآيفون،
// ويُنسخان هنا قبل كل بناء حتى لا تفترق النسختان.
val sharedResources = rootProject.file("../KoraTime/KoraTime/Resources")
val sharedNames = listOf("channels.json", "ar-names.json")
val sharedFiles = sharedNames.map { File(sharedResources, it) }

// المهمة كانت تُكتب بـ from(dir){include(...)} فتخرج NO-SOURCE بصمت، وكان
// ملف التثبيت يُبنى على النسخة المحفوظة في git بدل المصدر — أي قنوات قديمة
// بلا أي إنذار. التسمية الصريحة لا تحتمل هذا الالتباس، والتحقّق أدناه يوقف
// البناء بدل أن يمرّره ناقصاً.
sharedFiles.forEach { source ->
    require(source.isFile) { "المورد المشترك مفقود: ${source.absolutePath}" }
}

val copySharedResources by tasks.registering(Copy::class) {
    sharedFiles.forEach { from(it) }
    into(layout.projectDirectory.dir("src/main/assets"))
}

tasks.named("preBuild") {
    dependsOn(copySharedResources)
}
