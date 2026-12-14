# kotlinx.serialization keeps its own generated serializers (its library ships the rules).

# TensorFlow Lite (YAMNet, the music map) calls its Java classes from native code.
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**

# ONNX Runtime (the speech and text models): its native code finds its Java classes by name (for example
# OrtException and the tensor types), so R8 must keep and not rename them. The first minified build left out OrtException.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
