# Keep generated serializers in minified builds, including the TV preview.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class dev.wattz.plexui.data.**$$serializer { *; }
-keepclassmembers @kotlinx.serialization.Serializable class dev.wattz.plexui.data.** {
    *** Companion;
}
-keepclasseswithmembers @kotlinx.serialization.Serializable class dev.wattz.plexui.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Strip verbose, debug, and info log calls in minified release builds (warnings & errors remain).
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

