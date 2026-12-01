import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
}

// CI passes these; a local build without them produces an unsigned release APK.
val keystoreFile: String? = System.getenv("ANDROID_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
// Every CI run gets a higher versionCode (the workflow run number), so each APK installs as an
// update of the last. Runs on other branches use up numbers too, so versionName shows the same
// number instead of counting builds: 0.11.<run> is the APK from run <run> (0.4: Browse, 0.5: filters,
// 0.6: detail screen and favorites, 0.7: download queue and library, 0.8: settings, offline, R8,
// 0.9: Scene to .mpkg converter, 0.10: converter revision 2 with DXT, more shader rules, option values,
// 0.11: fixes from the first security and correctness review).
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
        versionName = "0.11.$ciVersionCode"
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
        // zstd-jni is the only native library. The phone is arm64; debug builds (and the
        // instrumented tests) also carry x86_64 for the CI emulator.
        debug {
            ndk { abiFilters += setOf("arm64-v8a", "x86_64") }
        }
        release {
            ndk { abiFilters += "arm64-v8a" }
            // R8 since stage 6. The keep rules (proguard-rules.pro) cover what is reached by
            // reflection, JNI, ServiceLoader or protobuf descriptors: JavaSteam, protobuf,
            // BouncyCastle, zstd-jni, xz, ktor's engine, kotlinx.serialization.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keystoreFile != null) signingConfig = signingConfigs.getByName("release")
        }
        // The release build's R8 setup, debug-signed and with the emulator's ABI: the
        // instrumented smoke tests run against minified code (testBuildType below).
        create("qa") {
            initWith(getByName("release"))
            ndk { abiFilters += "x86_64" }
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            // What the instrumented tests call besides the app (see the file).
            proguardFiles("proguard-qa.pro")
            // R8 also runs on the test APK of a minified build.
            testProguardFiles("proguard-test.pro")
        }
    }
    testBuildType = "qa"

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
                // BouncyCastle's post-quantum Picnic tables (1.2 MB); the pqc code is not kept by R8.
                "/org/bouncycastle/pqc/**",
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        // Robolectric (screenshot tests) needs the merged resources and manifest.
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":steam-core"))
    // The Scene -> .mpkg converter (pure Kotlin; the Android image decoder is in convert/).
    implementation(project(":mpkg-core"))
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
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines)
    // results-cache.json (and later favorites, presets, jobs): plain JSON files.
    implementation(libs.kotlinx.serialization.json)
    // Thumbnails: OkHttp is already in the graph through JavaSteam. Grids decode only the
    // first frame of a GIF preview; coil-gif's AnimatedImageDecoder is set on one request only,
    // when the user taps Play on the detail screen (its service-loader entry is switched off).
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.gif)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    // Registers the empty activity createComposeRule() starts; debug builds only.
    debugImplementation(platform(libs.androidx.compose.bom))
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}

// The apk job runs the plain unit tests with -PskipScreenshots; the screenshots job records
// the Robolectric screenshot tests separately (recordRoborazziDebug).
tasks.withType<Test>().configureEach {
    if (project.hasProperty("skipScreenshots")) exclude("**/screenshots/**")
}
