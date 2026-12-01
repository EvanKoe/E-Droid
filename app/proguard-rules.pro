# kotlinx.serialization: keep generated serializers for the index models.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class app.edroid.**$$serializer { *; }
-keepclassmembers class app.edroid.** { *** Companion; }
-keepclasseswithmembers class app.edroid.** { kotlinx.serialization.KSerializer serializer(...); }

# Shizuku instantiates the user service by class name in another process.
-keep class app.edroid.data.install.shizuku.ShellInstallService { *; }
-keep class app.edroid.data.install.shizuku.IShellInstaller** { *; }
