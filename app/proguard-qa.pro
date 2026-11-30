# qa only (debug-signed, minified like release): the instrumented tests run in the same process
# and call library code the app itself may not use. Keeping these libraries whole changes nothing
# that the release rules decide for JavaSteam, protobuf, BouncyCastle, ktor or zstd.
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
# All of androidx: the test runner uses androidx.tracing, androidx.concurrent and others that the
# app ships but (after shrinking) would not have whole. None of it is reflection-sensitive app code.
-keep class androidx.** { *; }
-keep class com.google.common.** { *; }
-dontwarn com.google.common.**
-dontwarn androidx.test.**
