# StoryMotion R8 / ProGuard configuration for Release minification.
# Keep rules are scoped narrowly; Moshi codegen adapters and Firebase/OkHttp/Kotlin-reflect
# rules are supplied via library consumer ProGuard files and KSP-generated adapter rules.

-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Preserve Firestore POJO DTOs annotated with @Keep (fields, constructors, @PropertyName getters)
-keep @androidx.annotation.Keep class * { *; }
