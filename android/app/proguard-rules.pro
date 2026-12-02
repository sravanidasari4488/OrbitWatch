# kotlinx.serialization keeps its generated serializers via the consumer rules shipped with the library.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keep,includedescriptorclasses class com.orbitwatch.app.**$$serializer { *; }
-keepclassmembers class com.orbitwatch.app.** { *** Companion; }
-keepclasseswithmembers class com.orbitwatch.app.** { kotlinx.serialization.KSerializer serializer(...); }
# Retrofit service interfaces
-keep interface com.orbitwatch.app.data.remote.** { *; }
