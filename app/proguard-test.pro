# The qa build's instrumented-test APK (R8 runs on it too, against the minified app). Test
# classes are found by reflection (JUnit runner, @Test), so they and the test libraries stay.
-keep class io.github.berusella.wesearch.** { *; }
-keep class org.junit.** { *; }
-keep class junit.** { *; }
-keep class androidx.test.** { *; }
-keep class org.hamcrest.** { *; }
-dontwarn com.google.errorprone.annotations.**
-dontwarn org.junit.**
-dontwarn androidx.test.**
-dontwarn org.hamcrest.**
