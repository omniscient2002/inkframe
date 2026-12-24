# Inkframe Play Store / Studio ProGuard & R8 Rules

# Keep native JNI libraries intact
-keep class me.zhanghai.android.libarchive.** { *; }
-keep class com.k2fsa.sherpa.onnx.** { *; }

# Keep BuildConfig flags
-keep class dev.inkframe.BuildConfig { *; }

# Preserve readable stack traces for debugging
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
