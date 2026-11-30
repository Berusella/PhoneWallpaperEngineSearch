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
# Everything except the generated protobuf messages and the unified-service stubs stays whole.
-keep class !in.dragonbra.javasteam.protobufs.**,!in.dragonbra.javasteam.rpc.service.**,in.dragonbra.javasteam.** { *; }
# Protobuf messages and service stubs: a class that is used keeps its name and every member
# (full protobuf finds field accessors by method name; JavaSteam creates services and builders by
# reflection from their class), and is not optimised; classes nothing refers to are dropped.
# That is most of the 5,500 generated classes (chat, store, family groups ...).
-keep,allowshrinking class in.dragonbra.javasteam.protobufs.** { *; }
-keepclassmembers class in.dragonbra.javasteam.protobufs.** { *; }
-keep,allowshrinking class in.dragonbra.javasteam.rpc.service.** { *; }
-keepclassmembers class in.dragonbra.javasteam.rpc.service.** { *; }
# steam-core's WorkshopDownloader reads DepotDownloader.SupportedWorkshopFileTypes by reflection
# (kept by the rule above; named here so a later narrowing can't drop it).
-keepclassmembers class in.dragonbra.javasteam.depotdownloader.DepotDownloader { *** SupportedWorkshopFileTypes; *** getSupportedWorkshopFileTypes(); }

# ---- protobuf-java (full runtime: reflection over generated code and its own internals) ---
-keep class com.google.protobuf.** { *; }

# ---- BouncyCastle: registered as the "BC" provider; algorithms load by class name ---------
# The provider and every algorithm mapping it loads by name stay; the engines they use are
# referenced from there. The post-quantum provider (pqc) is not registered by the app; its
# classes and the 1.2 MB of Picnic tables are left out (BouncyCastleProvider skips mappings
# whose class is missing). CryptoCheck tests every cipher sign-in and downloads use.
-keep class org.bouncycastle.jce.provider.** { *; }
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jcajce.** { *; }
-keep class !org.bouncycastle.pqc.**,org.bouncycastle.crypto.** { *; }
-keep class org.bouncycastle.asn1.** { *; }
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
