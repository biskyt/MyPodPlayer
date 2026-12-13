# kotlinx.serialization keeps its own generated serializers (its library ships the rules).

# TensorFlow Lite (YAMNet, the music map) calls its Java classes from native code.
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**
