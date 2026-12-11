# libharmonydsp and libharmonyshuffle (Rust) export their natives by their JNI names:
# keep the classes and native method names.
-keep class com.harmony.core.dsp.NativeAnalyzer {
    native <methods>;
}
-keep class com.harmony.core.dsp.SmartShuffleNative {
    native <methods>;
}
