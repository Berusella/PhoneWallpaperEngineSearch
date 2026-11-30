import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
}

java {
    // Java 17 bytecode so the same code can later run inside an Android app.
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api(libs.javasteam)
    api(libs.javasteam.depotdownloader)
    // JavaSteam publishes coroutines as a runtime-only dependency, but DepotDownloader's
    // constructor mentions kotlinx.coroutines.Job, and WorkshopCatalog is a suspend API, so
    // the compiler needs it here and in every front end.
    api(libs.kotlinx.coroutines)
    // Also runtime-only in JavaSteam; SteamSession and CmCatalog build PublishedFile request
    // messages, and CmCatalog's raw calls return protobuf messages.
    api(libs.protobuf.java)
    // Also runtime-only there; DownloadBookkeeping passes an okio Path to DepotConfigStore.
    implementation(libs.okio)

    // Pure-Java runtime needs of JavaSteam that it does not pull in itself. They work the
    // same on desktop and Android, so they live here.
    runtimeOnly(libs.bouncycastle)
    runtimeOnly(libs.xz)

    // zstd-jni is NOT added here: it ships native code, as a jar on desktop and an AAR on
    // Android, so each front end (cli, later app) adds the right flavour.
    compileOnly(libs.zstd.jni)

    testImplementation(libs.junit)
}
