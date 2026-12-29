import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// مفتاح التوقيع يأتي من متغيرات البيئة فقط (GitHub Secrets). بدونه يوقَّع release بمفتاح تجريبي.
val keystorePath: String? = System.getenv("SIGNING_KEYSTORE")?.takeIf { it.isNotBlank() }

android {
    namespace = "app.matrixremote"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.irremote.control"
        minSdk = 24
        targetSdk = 37
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 6
        versionName = System.getenv("VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "1.2.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // عنوان السيرفر، من gradle.properties. النسخة التجريبية تأخذ منه المحتوى فقط، والاشتراك في الموقّعة.
        val api = (System.getenv("API_BASE_URL")?.takeIf { it.isNotBlank() } ?: providers.gradleProperty("apiBaseUrl").get()).trim().trimEnd('/')
        require(Regex("https://[a-z0-9.-]+").matches(api)) { "API_BASE_URL must be https://host" }
        buildConfigField("String", "API_BASE", "\"$api\"")
        buildConfigField("boolean", "TEST_SIGNED", (keystorePath == null).toString())
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            // الاختبارات لا تكلم السيرفر الحقيقي.
            buildConfigField("String", "API_BASE", "\"\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (keystorePath != null) "release" else "debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // اللغة تتغير من داخل التطبيق، فكل نسخة تحمل اللغتين.
    bundle { language { enableSplit = false } }

    androidResources { localeFilters += listOf("ar", "en") }

    testOptions { unitTests {
            isIncludeAndroidResources = true
            all { it.maxParallelForks = 3 }
        } }

    // نفس اختبارات الواجهة تعمل محليًا على Robolectric وعلى emulator في CI.
    sourceSets {
        getByName("test").kotlin.directories.add("src/sharedTest/kotlin")
        getByName("androidTest").kotlin.directories.add("src/sharedTest/kotlin")
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkDependencies = true
        // "خطوة خطوة" و"واحد واحد" تكرار مقصود في العربية.
        disable += "Typos"
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core-ir"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.datastore)
    implementation(libs.core.ktx)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.billing)
    implementation(libs.okhttp)

    testImplementation(testFixtures(project(":core-ir")))
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.test.junit)

    androidTestImplementation(testFixtures(project(":core-ir")))
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.kotlin.test)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.junit)
    androidTestImplementation(libs.espresso)
    debugImplementation(libs.compose.ui.test.manifest)
}
