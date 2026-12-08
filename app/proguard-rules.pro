-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Room / WorkManager instantiates generated RoomDatabase implementations (WorkDatabase_Impl) via reflection.
-keepclassmembers class * extends androidx.room.RoomDatabase {
    public <init>();
}

-keep class org.apache.commons.compress.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn org.apache.commons.io.**
-dontwarn org.brotli.dec.**
-dontwarn com.github.luben.zstd.**

-keep class net.lingala.zip4j.** { *; }
-dontwarn net.lingala.zip4j.**

-keep class org.tukaani.xz.** { *; }

-keep class net.jpountz.** { *; }
-keep class at.yawk.lz4.** { *; }
-dontwarn net.jpountz.**
-dontwarn at.yawk.lz4.**

-keep class com.github.luben.zstd.** { *; }
-keepclassmembers class com.github.luben.zstd.** {
    native <methods>;
    <init>(...);
}

-keep class me.zhanghai.android.libarchive.** { *; }
-keepclassmembers class me.zhanghai.android.libarchive.** {
    native <methods>;
    <init>(...);
    *;
}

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
