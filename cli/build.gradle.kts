import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    application
    alias(libs.plugins.shadow)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

// The Android build of zstd-jni. Termux's JVM links against Android's libc (bionic), so
// the glibc .so files inside the normal zstd-jni jar cannot load there; the arm64 .so from
// the Android AAR can. We copy it into the fat jar and point zstd-jni at it at runtime.
val zstdAndroid: Configuration by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    implementation(project(":steam-core"))
    // `convert`: the Scene -> .mpkg converter, the same code the app runs.
    implementation(project(":mpkg-core"))
    implementation(libs.zstd.jni)
    // ktor logs through SLF4J; bind it to a no-op logger so library logging stays off.
    runtimeOnly(libs.slf4j.nop)
    zstdAndroid("com.github.luben:zstd-jni:${libs.versions.zstd.get()}@aar")
}

val extractZstdAndroid by tasks.registering(Sync::class) {
    from({ zipTree(zstdAndroid.singleFile) }) {
        include("jni/arm64-v8a/*.so")
        eachFile { path = "native/android-arm64/$name" }
    }
    includeEmptyDirs = false
    into(layout.buildDirectory.dir("generated/zstd-android"))
}

sourceSets.main {
    resources.srcDir(extractZstdAndroid)
}

application {
    mainClass.set("weworkshop.cli.MainKt")
}

tasks.shadowJar {
    archiveFileName.set("we-spike.jar")
    mergeServiceFiles()
    // BouncyCastle is a signed jar; its signature files are invalid once merged.
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/*.EC")
    manifest {
        attributes("Multi-Release" to "true")
    }
}
