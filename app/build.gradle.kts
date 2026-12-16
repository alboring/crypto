import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// Release signing credentials are resolved in this order:
//   1. Environment variables (CI / secure local shell): CRYPTORADAR_STORE_FILE, CRYPTORADAR_STORE_PASSWORD,
//      CRYPTORADAR_KEY_ALIAS, CRYPTORADAR_KEY_PASSWORD
//   2. A local-only keystore.properties file (git-ignored, must live outside version control)
// Never commit the JKS or its passwords. See README.md "发布签名与密钥管理".
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

fun signingValue(envKey: String, propertyKey: String): String? =
    System.getenv(envKey)?.takeIf { it.isNotBlank() }
        ?: keystoreProperties.getProperty(propertyKey)

val releaseStoreFilePath = signingValue("CRYPTORADAR_STORE_FILE", "storeFile")?.trim().orEmpty()
val releaseStorePassword = signingValue("CRYPTORADAR_STORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingValue("CRYPTORADAR_KEY_ALIAS", "keyAlias")?.trim()
val releaseKeyPassword = signingValue("CRYPTORADAR_KEY_PASSWORD", "keyPassword")
val hasReleaseSigning = releaseStoreFilePath.isNotEmpty() &&
    !releaseStorePassword.isNullOrEmpty() &&
    !releaseKeyAlias.isNullOrEmpty() &&
    !releaseKeyPassword.isNullOrEmpty()

android {
    namespace = "com.cryptoradar.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.cryptoradar.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 21
        versionName = "2.31"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFilePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                // v3 enables key rotation; v1 is unnecessary because minSdk is 26.
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    lint {
        // Baseline keeps CI honest: new findings fail the build, legacy ones stay visible.
        baseline = file("lint-baseline.xml")
        warningsAsErrors = false
        abortOnError = true
        checkDependencies = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        // App 2.2: exports schemas and exposes them to instrumentation migration tests.
        getByName("androidTest").assets.srcDirs(files("$projectDir/schemas"))
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)

    // Jetpack Compose & Material 3
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    // Kotlin Coroutines & Lifecycle ViewModel Compose
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)

    // Retrofit 2 + OkHttp 4 (with LoggingInterceptor) + Kotlinx Serialization
    implementation(libs.retrofit.core)
    implementation(libs.retrofit.converter.kotlinx.serialization)
    implementation(platform(libs.okhttp.bom))
    implementation(libs.okhttp.core)
    implementation(libs.okhttp.logging.interceptor)
    implementation(libs.kotlinx.serialization.json)

    // Jetpack DataStore Preferences
    implementation(libs.androidx.datastore.preferences)

    // AndroidX WorkManager
    implementation(libs.androidx.work.runtime.ktx)

    // Unit Testing
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    // JVM unit tests need a real org.json implementation: the Android mockable jar only
    // ships stubs (JSONObject.NULL is null and instance methods throw). Test-only:
    // the shipped APK keeps the Android platform org.json and gains no runtime dependency.
    testImplementation(libs.org.json)

    // Instrumented Testing
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.core.ktx)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.work.testing)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
