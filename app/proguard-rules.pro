# kotlinx.serialization (backup files + bundled detection rules)
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class com.focusguard.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.focusguard.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
