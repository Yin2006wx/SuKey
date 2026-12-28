# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# disable obfuscation
-dontobfuscate

# Keep JNI interface and native-accessed classes
-keep class com.osfans.trime.core.* { *; }
-keep class com.osfans.trime.core.data.DataManager {
    public static java.lang.String resolveDeployedResourcePath(java.lang.String);
}
-keep class com.osfans.trime.data.opencc.OpenCCDictManager { *; }
-keep class com.osfans.trime.data.userdict.UserDictManager { *; }

# Keep Vosk offline ASR & JNA bindings for Release R8 builds
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.Structure { *; }
-dontwarn com.sun.jna.**
-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn org.vosk.**

# Keep ACRA and crash reporting
# ACRA loads the report sender through ServiceLoader; keep it for release builds.
-keep class com.osfans.trime.crashreport.AcraReportSenderFactory { *; }
-keep class com.osfans.trime.crashreport.AcraReportSender { *; }

# Remove compiler-generated null checks while preserving explicit checkNotNull (!!).
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    static void checkExpressionValueIsNotNull(...);
    static void checkNotNullExpressionValue(...);
    static void checkReturnedValueIsNotNull(...);
    static void checkFieldIsNotNull(...);
    static void checkParameterIsNotNull(...);
    static void checkNotNullParameter(...);
}

# Uncomment this to preserve the line number information for
# debugging stack traces.
-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile
