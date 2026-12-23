# Keep source file and line numbers for readable crash stack traces.
-keepattributes SourceFile,LineNumberTable

# Honor explicit @Keep annotations.
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# Foreground service (also kept via AndroidManifest.xml).
-keep class com.xjb.medicalquestionai.background.AnalysisForegroundService { *; }

# Room database, generated implementation, entities, DAOs, and partial update DTOs.
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class com.xjb.medicalquestionai.data.AppDatabase_Impl { *; }
-keep class com.xjb.medicalquestionai.data.QuestionEntity { *; }
-keep class com.xjb.medicalquestionai.data.FollowUpEntity { *; }
-keep class com.xjb.medicalquestionai.data.QuestionAnalysisUpdate { *; }
-keep class com.xjb.medicalquestionai.data.QuestionDao { *; }
-keep class com.xjb.medicalquestionai.data.FollowUpDao { *; }
-dontwarn androidx.room.paging.**

# Core data & update models (manual org.json parsing today; kept for safety & readable diagnostics).
-keep class com.xjb.medicalquestionai.data.AnalysisResult { *; }
-keep class com.xjb.medicalquestionai.data.AnalysisMetrics { *; }
-keep class com.xjb.medicalquestionai.data.ReasoningStep { *; }
-keep class com.xjb.medicalquestionai.data.Usage { *; }
-keep class com.xjb.medicalquestionai.data.ImageObservation { *; }
-keep class com.xjb.medicalquestionai.data.OptionAnalysis { *; }
-keep class com.xjb.medicalquestionai.data.SeenOption { *; }
-keep class com.xjb.medicalquestionai.data.Question { *; }
-keep class com.xjb.medicalquestionai.data.FollowUp { *; }
-keep class com.xjb.medicalquestionai.data.ServiceProfile { *; }
-keep class com.xjb.medicalquestionai.data.update.UpdateManifest { *; }
-keep class com.xjb.medicalquestionai.data.update.UpdateRelease { *; }
-keep class com.xjb.medicalquestionai.data.update.UpdateUiState { *; }
-keep class com.xjb.medicalquestionai.data.update.UpdateStatus { *; }

# AndroidX Security Crypto & Tink shaded protobuf reflection.
-keepclassmembers class * extends com.google.crypto.tink.shaded.protobuf.GeneratedMessageLite {
    <fields>;
}
-dontwarn com.google.api.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.gson.**
-dontwarn org.joda.time.**
-dontwarn javax.annotation.**

# OkHttp3 / Okio optional platform providers and compile-only annotations.
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
