# Keep kotlinx.serialization generated serializers and annotations
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.local.smartrecipesbridge.**$$serializer { *; }
-keepclassmembers class com.local.smartrecipesbridge.** {
    *** Companion;
}
-keepclasseswithmembers class com.local.smartrecipesbridge.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
