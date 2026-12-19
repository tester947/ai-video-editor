-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class com.toonmaker.studio.**$$serializer { *; }
-keepclassmembers class com.toonmaker.studio.** { *** Companion; }
-keepclasseswithmembers class com.toonmaker.studio.** { kotlinx.serialization.KSerializer serializer(...); }

# whisper.cpp JNI: native methods and the progress callback called from C++
-keepclasseswithmembernames class com.toonmaker.studio.engine.speech.WhisperNative { native <methods>; }
-keep interface com.toonmaker.studio.engine.speech.WhisperNative$Progress { *; }
-keep class * implements com.toonmaker.studio.engine.speech.WhisperNative$Progress { void onProgress(int); }

# MediaPipe Tasks: its protobuf-lite messages are read by reflection on field names
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.mediapipe.**
-dontwarn com.google.protobuf.**
# Flogger (used by MediaPipe) finds its caller by walking the stack: keep its class names
-keep class com.google.common.flogger.** { *; }
-dontwarn com.google.common.flogger.**
