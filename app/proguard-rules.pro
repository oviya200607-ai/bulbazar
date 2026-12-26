# Keep native methods and JNI bindings across all packages
-keepclasseswithmembernames class * {
    native <methods>;
}

# S-NeTRA native C++ JNI bridge classes
-keep class org.itantra.stcts.BrotliNative { *; }
-keep class org.itantra.whisper.WhisperTurboNative { *; }

# ONNX Runtime (IndicTrans2, IndicConformer, Piper TTS)
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Sherpa-ONNX (Whisper Small, VITS Rasa 13, Zipformer, streaming ASR/TTS)
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# Vosk offline recognizer
-keep class org.vosk.** { *; }
-dontwarn org.vosk.**

# Deep Java Library (DJL) tokenizers and HuggingFace bindings
-keep class ai.djl.** { *; }
-dontwarn ai.djl.**

# S-NeTRA Wire & Model classes (reflection, serialization, byte encodings)
-keep class org.itantra.wire.** { *; }
-keep class org.itantra.app.model.** { *; }
-keep class org.itantra.app.transport.WireFrame* { *; }
-keep class org.snetra.wire.** { *; }

# Kotlin Coroutines & Flow reflection safety
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
