# StoryMotion ProGuard / R8 keep rules for Firestore DTOs, Moshi adapters, and crash diagnostics.
# Note: isMinifyEnabled is currently false in app/build.gradle.kts; these rules ensure release
# builds remain safe if R8 shrinking/minification is enabled before Play distribution.

-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Preserve @Keep classes/members and all Firestore / Moshi model DTOs
-keep @androidx.annotation.Keep class * { *; }
-keep class com.storymotion.app.model.** { *; }

# Moshi codegen adapters & KotlinJsonAdapterFactory metadata
-keepclassmembers class * {
    @com.squareup.moshi.FromJson <methods>;
    @com.squareup.moshi.ToJson <methods>;
}
-keep class **JsonAdapter {
    public <init>(com.squareup.moshi.Moshi);
}
-keepclassmembers class kotlin.Metadata {
    public <methods>;
}
