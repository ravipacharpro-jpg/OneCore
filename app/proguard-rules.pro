# Keep OneCore classes, entry points, and JSON/reflection models intact
-keep class ai.onecore.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# OkHttp / Okio / Retrofit / Kotlinx / Org.json
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn retrofit2.**
-dontwarn kotlinx.serialization.**
-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}
