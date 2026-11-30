import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// mpkg-core: the Scene -> .mpkg converter's format code (container, TEX, LZ4, shader patch,
// scene.json edit, sizes, file names, admission checks). Plain JVM Kotlin with no dependencies,
// so it is unit-tested on the JVM and used unchanged by the Android app and the cli.
// Image decoding is behind the ImageDecoder interface: BitmapFactory in the app, ImageIO in the
// cli and the tests. Kept apart from steam-core, which drags in JavaSteam and has nothing to do
// with file formats.
plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    testImplementation(libs.junit)
}

tasks.test {
    // The tests make PNG and JPEG fixtures with ImageIO.
    systemProperty("java.awt.headless", "true")
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
