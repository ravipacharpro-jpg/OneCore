# Keep OneCore classes, entry points, and JSON/reflection models intact
-keep class ai.onecore.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# OkHttp / Okio / Retrofit / Kotlinx / Tink / Annotations
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn retrofit2.**
-dontwarn kotlinx.serialization.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.bouncycastle.**
-dontwarn com.google.crypto.tink.**
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.android.gms.**
-keep class com.google.android.gms.ads.** { *; }
-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}
