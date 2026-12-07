# libhexspeech and libhexenglish resolve these classes and methods by their JNI names.
-keep class dev.selftwo.hexboard.speech.Whisper {
    native <methods>;
}
-keep class dev.selftwo.hexboard.speech.Parakeet {
    native <methods>;
}

# Drop diagnostic calls from managed release code, including dependencies.
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int) return false;
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
    public static int println(...);
}

# ONNX Runtime JNI looks up ai.onnxruntime.* classes (e.g. OnnxJavaType) by name.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
