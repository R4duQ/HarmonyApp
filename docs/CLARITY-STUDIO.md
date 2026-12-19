# Clarity Studio in Harmony

Harmony supplies its own processor and interface. They work locally without a plug-in, DAW, microphone or network. The functional reference is the [Gullfoss manual](https://www.soundtheory.com/static/Gullfoss%20Operation%20Manual.pdf) and the [version history](https://www.soundtheory.com/static/Gullfoss%20Changelog.pdf). The following equations, bands, time constants and matching policy are Harmony's design. Measuring similarity to a commercial processor requires separate reference renders.

## Getting started

On Android open the equalizer from Listen. On Windows open Settings → Sound studio. Enable the main equalizer and Clarity, then choose **Open Clarity Studio → Presets → Balanced**. A migrated Classic profile first offers **Use Clarity Studio**. Default controls are neutral. Balanced sets Recover and Tame to 50% and resets Bias and Brighten. It preserves Gain, Boost, limits, reference and mode.

Use Bypass for a matched comparison. Gain stays on both sides. Session temporarily bypasses local instances, remembers local Bypass and is never saved as a preference. Switching Clarity off fades back to the existing chain. A queue already containing music finishes in time order. The next clean stream starts without Clarity latency. Use Info to pick independent Standard qualities for playback and offline rendering. Restart the stream after changing mode or playback quality.

## Audio contract

- `core/model` owns the versioned settings, PCM protocol, WAV reader, sidechain timebase and offline renderer. The settings patch uses 16 floats. Telemetry uses a header of 28 floats followed by five arrays of 40 values for frequency, applied EQ, source power in dB, masking threshold and frequency mask. The editor in `shared/clarity` reads this state on its own clock. Closing the editor leaves processing active.
- `native/harmonyeq/src/studio.rs` analyses the original sample rate in 40 auditory bands between 20 Hz and the lower of 20 kHz and 0.449 times the sample rate. Each channel has separate analysis and filter state. The mean of channel powers drives one common correction. Opposite polarities retain their energy. The native stage accepts one to eight channels, Windows outputs stereo and the auxiliary input accepts mono or stereo WAV.
- Sample clocks drive 1,000 model updates and 300 EQ decisions per second, including at 44.1 kHz. A coefficient glide runs each output frame. The graph refresh setting affects reporting only. A smooth gate around A and B changes both the masking model and the adaptive correction. A crossing selects the outside region. Equal limits close the adaptive range. Global Boost and level matching remain independent of that mask.
- The model compares the level, audibility, neighbouring excess and recent history in each band. Bias moves the boundary used to classify bands before Recover and Tame are applied. Brighten redistributes the adaptive action. Both controls have zero effect on PCM when Recover and Tame are zero. Positive and negative indications use the largest requested upward and downward corrections. The Bias indicator uses twice the confidence-weighted Recover share minus one. Brightness compares the weighted spectral centroids on a bounded log-frequency axis.
- Boost scales a differential listening contour anchored near 1 kHz with a bounded factor of `36 × tanh(Boost / 36)`. User gain is applied after the automatic trim. The matcher combines predicted loudness and filtered dry/wet energy. It cannot infer listening SPL. The ±15 dB target bound, short-term attack guard, filter overlap fit and gradual movement constrain the result. The plot measures the cascade with the actual coefficients, including the phase of a partial bypass blend. The independent Gain readout is separate.
- Sample peaks are held independently above −12 dBFS. Tap the meters to reset. For true peak and integrated loudness measurements use the FFmpeg analysis script. The real-time matcher is a lighter estimator.

| Mode | Delay at 48 kHz | Filter sections per analysis band | Fit iterations | Attack / release |
| --- | ---: | ---: | ---: | --- |
| Standard Normal | 1,008 frames | 2 | 3 | 21 / 180 ms |
| Standard Better | 1,008 frames | 3 | 5 | 21 / 180 ms |
| Standard Best | 1,008 frames | 4 | 7 | 21 / 180 ms |
| Live | 96 frames | 1 | 3 | 10 / 120 ms |
| Master | 1,008 frames | 4 | 9 | 34 / 240 ms |

All modes use double-precision filters. Master uses a lower local excess threshold and finer edits. Delay is the nearest integer frame to 21 or 2 ms. Drivers, networks and other stages have independent latency. The queue produces no artificial leading samples during playback and drains the last real frames once. The impulse test adapter writes the measured start delay as padding only for raw impulse files.

## Integration and storage

Android inserts the new stage after preamp and high-pass and before manual EQ and output protection. The existing Auto settings survive the temporary suspension. Media3 and the float sink account for queued frames and stream offsets. An active bit-perfect USB DAC route bypasses DSP. Windows inserts the stage after Winamp, parametric EQ and tone, before leveling, volume and output protection. The output clock counts written frames. A separate input ring retains the original PCM32 words for the untouched route.

Connect runs the stage at the receiving player. The sender does not bake these settings into transferred music. A PC link over USB uses the same receiver rule as Wi-Fi. USB DAC bit-perfect output is a different route.

A local WAV is chosen explicitly. The reader accepts RIFF PCM 16/24/32 and 32-bit float. It loads a bounded float buffer off the playback thread, up to 96 MiB and further limited on Android. A positive offset delays the reference. The reader interpolates up and low-passes before reducing sample rate. A connected reference past its end supplies silence. An unavailable file falls back to Main. Seek resets the position of both sources. A reference can be reused by independent offline renders. The offline API takes events at exact input frames and returns PCM to the caller. It never writes to the original music or the Online Mix cache.

Settings schema 2 preserves old Classic playback. Windows migrates legacy `boost` or `boostDb` into Gain, initializes new Boost at zero and converts normalized Recover/Tame into percentages. Android retains `eq_clarity_live`, `eq_clarity_intensity` and `eq_clarity_balance`. Selecting the new profile is explicit. Classic does not select the new Live mode.

## Reproducing the tests on Windows

Use the repository's [build instructions](BUILDING.md), Rust, JDK 17, Android SDK/NDK and the Windows resources including FFmpeg. In PowerShell from the repository root run

```powershell
cargo test --manifest-path native/Cargo.toml --locked --release -p harmonyeq --features testing -- --test-threads=1
cargo build --manifest-path native/Cargo.toml --locked --release -p harmonyeq
$env:HARMONY_EQ_HOST_LIB_DIR = (Resolve-Path native/target/release).Path
Copy-Item native/target/release/harmonyeq.dll desktop/resources/windows/
./gradlew.bat :core:model:test :core:eq-engine:testDebugUnitTest :playback:service:testDebugUnitTest :feature:equalizer:compileDebugKotlin :app:compileDebugKotlin
./gradlew.bat :app:assembleDebug -PharmonyAbi=arm64-v8a -PharmonyPreview=true
./gradlew.bat -p desktop test --tests "*Clarity*" --tests "*EngineAndConnectTest*" "-PffmpegDir=$PWD/desktop/resources/windows"
./gradlew.bat -p desktop createDistributable -PharmonyPreview=true
```

With a custom Cargo target directory, point the environment variable and the DLL copy at that build's release directory. Preview builds have a separate Android application ID and Windows profile. The flag is optional. The default application keeps its existing identity.

For the comparison, set `$lab` to an absolute path containing `cazuri.json` and `wav-48000` from the extended Harmony lab. Use an isolated emulator. Select its serial and ABI explicitly. The instrumentation APK is a stand-alone test application for the library.

```powershell
./gradlew.bat -p desktop test --tests "*ClarityLabTest" "-PclarityLab=$lab"
./gradlew.bat :core:eq-engine:assembleDebugAndroidTest "-PclarityLab=$lab" -PharmonyAbi=x86_64
adb -s $serial install -r -t core/eq-engine/build/outputs/apk/androidTest/debug/eq-engine-debug-androidTest.apk
adb -s $serial shell am instrument -w -e class com.harmony.core.eq.ClarityInstrumentedTest com.harmony.core.eq.test/androidx.test.runner.AndroidJUnitRunner
adb -s $serial pull /sdcard/Android/data/com.harmony.core.eq.test/files/clarity-renders/. android-renders
python tools/clarity/verify_matrix.py desktop/build/clarity-renders android-renders strict.json
python tools/clarity/verify_matrix.py --allow-rounding desktop/build/clarity-renders android-renders quantization.json
python tools/clarity/measure_music.py $lab desktop/build/clarity-renders music.json
python "$lab/compara_lot.py" desktop/build/clarity-renders android-renders --iesire comparison.json
```

NumPy is required. Install FFmpeg and FFprobe on PATH for loudness and comparison. Use fresh output filenames. Strict verification returns a failure for any differing WAV hash and still records sample errors. The optional rounding criterion accepts at most one 24-bit integer step in at most 0.01% of samples per WAV. It reports exact counts and RMS error. Check spectral and loudness differences independently. A missed block budget in the offline benchmark measures elapsed wall time and does not by itself prove a playback dropout.

To compare against an authorized reference render, use the same material, channel layout, settings, gain and alignment. Keep separate calibration and evaluation pieces. Record raw and compensated latency, spectrum, transient envelope, stereo and level differences, then blind-test at matched loudness.
