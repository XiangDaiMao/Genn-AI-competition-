# LiteRT-LM is consumed through reflection by some Kotlin APIs; keep its public surface.
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.gson.** { *; }

# JNI entry points
-keepclasseswithmembernames class * {
    native <methods>;
}

# Vosk registers JNI functions through JNA. Preserve the reflective bridge.
-keep class com.sun.jna.** { *; }
-keep class org.vosk.** { *; }
-keepclassmembers class * extends com.sun.jna.** { public *; }

# JNA's optional desktop window helpers are unavailable on Android and unused by Vosk.
-dontwarn java.awt.Component
-dontwarn java.awt.GraphicsEnvironment
-dontwarn java.awt.HeadlessException
-dontwarn java.awt.Window

# Sherpa-ONNX JNI accesses Kotlin config fields and constructs recognition results by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }
