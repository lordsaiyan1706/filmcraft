# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class com.filmcraft.** {
    *** Companion;
}
-keepclasseswithmembers class com.filmcraft.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.filmcraft.**$$serializer { *; }
