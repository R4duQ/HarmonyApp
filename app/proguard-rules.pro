# Media3 session classes are referenced reflectively by system controllers.
-keep class androidx.media3.session.** { *; }

# JNI entry points: names must survive obfuscation for the native bridge.
-keepclasseswithmembernames class com.harmony.core.dsp.NativeAnalyzer {
    native <methods>;
}

# libharmonyshuffle (Rust) exports its natives by their JNI names: keep the class and method names.
-keep class com.harmony.core.dsp.SmartShuffleNative {
    native <methods>;
}

# Room, Hilt, Compose, Coroutines, DataStore all ship consumer rules via AGP;
# no additional keeps required. Verify with a minified release install before
# every release (see docs/release-checklist.md).

# youtubedl-android (the YouTube converter). It unpacks Python and yt-dlp with
# commons-compress, whose zip extra-field registry creates classes through
# Class.newInstance(). Without these keeps R8 drops their constructors and the
# downloader can't start ("class X is not a concrete class"). Same rules as the
# youtubedl-android README.
-keep class com.yausername.** { *; }
-keep class org.apache.commons.compress.archivers.zip.** { *; }

# NewPipe Extractor (YouTube's audio for online mixes): the rules its README asks for.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.tools.**
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
# Its protobuf messages find their own fields by name.
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }

# The diagnostics log names the online mix's verdicts and outcomes (identify=NO_MATCH,
# outcome=NotAvailable). Without these the release build writes them as "m0" or "Z".
-keepclassmembernames enum com.harmony.domain.online.** { <fields>; }
-keepnames class com.harmony.domain.online.PrepareOutcome$*
-keepnames class com.harmony.domain.online.FingerprintResult$*

# ONNX Runtime's native code finds its Java classes by name (TensorInfo, OrtException...).
-keep class ai.onnxruntime.** { *; }
