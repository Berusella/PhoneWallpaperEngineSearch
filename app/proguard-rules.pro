# R8 keep rules for WE Search (release and qa). Correctness before size: anything reached by
# reflection, JNI, ServiceLoader or protobuf descriptors is kept. Narrowed only where the
# minified emulator test showed it safe (see README, "R8").

# Stack traces in Copy log stay readable enough; line numbers map back with mapping.txt.
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*
-renamesourcefileattribute SourceFile

# ---- JavaSteam ---------------------------------------------------------------------------
# Handlers, unified services (created by reflection from their class), callbacks, the depot
# downloader, enums looked up by value, and the generated protobuf messages (full protobuf:
# field accessors are found by method name through the descriptors).
-keep class in.dragonbra.javasteam.** { *; }
# steam-core's WorkshopDownloader reads DepotDownloader.SupportedWorkshopFileTypes by reflection
# (kept by the rule above; named here so a later narrowing can't drop it).
-keepclassmembers class in.dragonbra.javasteam.depotdownloader.DepotDownloader { *** SupportedWorkshopFileTypes; *** getSupportedWorkshopFileTypes(); }

# ---- protobuf-java (full runtime: reflection over generated code and its own internals) ---
-keep class com.google.protobuf.** { *; }

# ---- BouncyCastle: registered as the "BC" provider; algorithms load by class name ---------
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

# ---- zstd-jni (native code looks up classes, fields and methods by name) and xz (LZMA) ----
-keep class com.github.luben.zstd.** { *; }
-keep class org.tukaani.xz.** { *; }

# ---- ktor (JavaSteam's HTTP and WebSocket client); its engine is found by ServiceLoader ----
-keep class io.ktor.** { *; }
-dontwarn io.ktor.**
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**
-dontwarn reactor.blockhound.**

# ---- OkHttp (Coil, JavaSteam): optional TLS platforms --------------------------------------
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# ---- kotlinx.serialization: every @Serializable class of the app and steam-core -------------
-keepclassmembers @kotlinx.serialization.Serializable class io.github.berusella.wesearch.**, weworkshop.** {
    static ** Companion;
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
    <fields>;
    <init>(...);
}
-keep class io.github.berusella.wesearch.**$$serializer { *; }
-keep class weworkshop.**$$serializer { *; }
-keepclassmembers enum io.github.berusella.wesearch.** { *; }

# ---- the app's own code and steam-core -----------------------------------------------------
# Small next to the libraries; kept whole so the release build behaves like the qa build the
# emulator tests (which also calls into it).
-keep class io.github.berusella.wesearch.** { *; }
-keep class weworkshop.** { *; }

# Coil's animated decoder is set per request (no ServiceLoader), referenced from code; keep it whole anyway.
-keep class coil3.gif.** { *; }
