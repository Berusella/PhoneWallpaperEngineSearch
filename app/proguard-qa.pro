# qa only (debug-signed, minified like release): the instrumented tests run in the same process
# and call library code the app itself may not use. Keeping these libraries whole changes nothing
# that the release rules decide for JavaSteam, protobuf, BouncyCastle, ktor or zstd.
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class androidx.compose.** { *; }
-keep class androidx.lifecycle.** { *; }
-keep class androidx.activity.** { *; }
-keep class androidx.core.** { *; }
-keep class androidx.test.** { *; }
-dontwarn androidx.test.**
