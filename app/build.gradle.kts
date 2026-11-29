import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// CI passes these; a local build without them produces an unsigned release APK.
val keystoreFile: String? = System.getenv("ANDROID_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
// Every CI run gets a higher versionCode, so each APK installs as an update of the last.
val ciVersionCode: Int = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1

android {
    namespace = "io.github.berusella.wesearch"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.berusella.wesearch"
        // 30 (Android 11): the storage model below ("All files access") starts there,
        // and the target phone runs Android 11.
        minSdk = 30
        targetSdk = 36
        versionCode = ciVersionCode
        versionName = "0.2.$ciVersionCode"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystoreFile != null) {
            create("release") {
                storeFile = file(keystoreFile)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
                enableV1Signing = false // minSdk 30 never needs the JAR signature
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            // No R8 for the prototype. The real app needs keep rules for JavaSteam (reflection
            // on DepotDownloader.SupportedWorkshopFileTypes, UnifiedService subclasses created
            // by reflection, protobuf-generated classes) and BouncyCastle's provider classes.
            isMinifyEnabled = false
            if (keystoreFile != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "/META-INF/INDEX.LIST",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "/DebugProbesKt.bin",
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":steam-core"))
    // The Android build of zstd-jni: classes plus jni/<abi>/libzstd-jni-*.so for every ABI.
    // The plain jar must not be on the classpath; its glibc libraries cannot load on Android.
    implementation("com.github.luben:zstd-jni:${libs.versions.zstd.get()}@aar")
    // Full BouncyCastle, registered as "BC" at startup (see CryptoSetup).
    implementation(libs.bouncycastle)
    // ktor logs through SLF4J; keep it quiet.
    runtimeOnly(libs.slf4j.nop)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines)

    testImplementation(libs.junit)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}
