# kotlinx.serialization (the library ships rules too; these keep the app's own models safe)
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers @kotlinx.serialization.Serializable class com.abinaavk.songs.** {
    *** Companion;
}
-keepclasseswithmembers class com.abinaavk.songs.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.abinaavk.songs.**$$serializer { *; }

# OkHttp optional TLS providers
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Google's Cast library finds this class by the name in the manifest
-keep class com.abinaavk.songs.playback.SongsCastOptions { *; }
