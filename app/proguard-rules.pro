# Rules for NewPipeExtractor (Rhino JS engine)
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.tools.**

# Keep Room entities & serialized models
-keep class com.audiostream.ai.data.local.entity.** { *; }
-keep class com.audiostream.ai.data.remote.** { *; }
-keep class com.audiostream.ai.ai.DetectedAd* { *; }

# sherpa-onnx JNI
-keep class com.k2fsa.sherpa.onnx.** { *; }
