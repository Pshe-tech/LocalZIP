# R8 / ProGuard rules for 7-Zip Mobile

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Apache Commons Compress (reflection-based codecs and stream factories)
-keep class org.apache.commons.compress.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn org.apache.commons.io.**
-dontwarn org.brotli.dec.**
-dontwarn com.github.luben.zstd.**

# Zip4j
-keep class net.lingala.zip4j.** { *; }
-dontwarn net.lingala.zip4j.**

# XZ for Java
-keep class org.tukaani.xz.** { *; }

# LZ4-Java (pure-Java and unsafe/JNI fallbacks)
-keep class net.jpountz.** { *; }
-dontwarn net.jpountz.**

# Zstd-JNI (native JNI callbacks & classes)
-keep class com.github.luben.zstd.** { *; }
-keepclassmembers class com.github.luben.zstd.** {
    native <methods>;
    <init>(...);
}

# libarchive-android (JNI native bindings for ISO & CAB reading)
-keep class me.zhanghai.android.libarchive.** { *; }
-keepclassmembers class me.zhanghai.android.libarchive.** {
    native <methods>;
    <init>(...);
    *;
}

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.aistudio.sevenzipmobile.**$$serializer { *; }
-keepclassmembers class com.aistudio.sevenzipmobile.** {
    *** Companion;
}
-keepclasseswithmembers class com.aistudio.sevenzipmobile.** {
    kotlinx.serialization.KSerializer serializer(...);
}
