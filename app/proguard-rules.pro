# Keep kotlinx.serialization serializers & @Serializable models across all app packages
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.teatime.music.**$$serializer { *; }
-keepclassmembers class com.teatime.music.** {
    *** Companion;
}
-keepclasseswithmembers class com.teatime.music.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class com.teatime.music.** { *; }

# Keep Media3 PlaybackService
-keep class com.teatime.music.player.PlaybackService { *; }

# Keep QuickJS native bindings & bridge classes
-keep class com.dokar.quickjs.** { *; }
-keep class com.teatime.music.source.engine.** { *; }

# Suppress benign warnings from OkHttp / Jsoup optional JVM references
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.jsoup.**
-dontwarn javax.annotation.**
