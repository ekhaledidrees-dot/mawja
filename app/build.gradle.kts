import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// التوقيع: متغيّرات البيئة أولًا (CI) ثم ملف keystore.properties المحلي. لا تكتب كلمة مرور هنا.
val keystoreProperties = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.isFile }?.reader(Charsets.UTF_8)?.use { load(it) }
}
fun signingValue(env: String, key: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: keystoreProperties.getProperty(key)

val releaseStoreFile = signingValue("ANDROID_KEYSTORE_FILE", "storeFile")

android {
    namespace = "com.khaled.mawja"
    // مكتبات Compose الحالية تشترط 37.1 فأعلى للترجمة. هذا لا يغيّر سلوك التطبيق، بخلاف targetSdk.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.khaled.mawja"
        // أندرويد 7: أدنى ما تقبله Compose 1.13 وMaterial3 1.5 وDataStore 1.3.
        minSdk = 24
        // 36 يكفي للمتجر، و37 يحجب الشبكة المحلية (فحص الراوتر) خلف إذن إضافي.
        targetSdk = 36
        // مكتبة التشفير أصلية: معماريات الهواتف، ومعها x86_64 للمحاكي.
        // للتجربة على محاكي 32 بت: ‎-PextraAbi=x86. لا تُنشر هذه النسخة.
        ndk { abiFilters += listOfNotNull("arm64-v8a", "armeabi-v7a", "x86_64", providers.gradleProperty("extraAbi").orNull) }
        versionCode = 10
        versionName = "1.8.0"
    }

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile)
                storePassword = signingValue("ANDROID_KEYSTORE_PASSWORD", "storePassword")
                keyAlias = signingValue("ANDROID_KEY_ALIAS", "keyAlias")
                keyPassword = signingValue("ANDROID_KEY_PASSWORD", "keyPassword") ?: storePassword
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            // لاحقة تسمح بتثبيت نسخة التجربة بجانب النسخة المنشورة دون لمس بياناتها.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        // التواريخ وBase64 على أندرويد 7.
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        generateLocaleConfig = true
        // نصوص المكتبات بلغتي التطبيق فقط: أندرويد 7 كان يختار منها لغة وهمية (en-XC) لقارئ الشاشة.
        localeFilters += listOf("ar", "en")
    }

    // كتلة مشفّرة لا يقرؤها إلا Google Play، وتكسر البناء القابل للتكرار في F-Droid.
    dependenciesInfo {
        includeInApk = false
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
                // نسخة conscrypt في التطبيق لمعالجات الهاتف، فلا تعمل على الحاسوب.
                it.systemProperty("robolectric.conscryptMode", "OFF")
            }
        }
    }

    lint {
        abortOnError = true
        error += "NewApi"
        // تنبيهات «يوجد إصدار أحدث» قرار ترقية لا خطأ في الكود.
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable", "OldTargetApi")
    }
}


dependencies {
    coreLibraryDesugaring(libs.desugar)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.libadb)
    implementation(libs.zxing)
    implementation(libs.conscrypt)
    implementation(libs.datastore.preferences)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.compose.ui.test)
    testImplementation(libs.coroutines.test)
    debugImplementation(libs.compose.ui.test.manifest)
}
