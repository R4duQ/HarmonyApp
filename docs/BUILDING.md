# Building and publishing Harmony

For people who build Harmony from source or publish its releases. If you only want to
use Harmony, download it from the [project page](../README.md).

## Build locally

Requires Java 17, an Android SDK with the NDK, and Rust (https://rustup.rs): the
song analyzer, equalizer and Smart Shuffle are Rust (`native/`), and Gradle
builds them with the toolchain pinned in `native/rust-toolchain.toml`. The release workflow records the SDK, NDK,
Rust and backend versions used for builds. Open the project root in Android Studio
and configure your SDK through the untracked `local.properties` file.

```sh
chmod +x gradlew
./gradlew :app:assembleDebug -PharmonyAbi=arm64-v8a
```

Downloads run on Mornye's Rust runtime. `vendor-mornye/` is ignored by Git; a
fresh Git checkout must first build it with `scripts/ci/build-mornye-backend.sh`
(it needs `rustup` and the NDK named in `.github/workflows/release.yml`).
GitHub Actions performs this step automatically.

Harmony for Windows is a separate Gradle build in `desktop/`:

```sh
./gradlew -p desktop test
```

Windows installation and update instructions: [INSTRUCTIUNI.txt](../INSTRUCTIUNI.txt).
Keep the existing signing key when updating an installed app.

## Run the Android unit tests with cached SDKs

The Android workflows use [a shared setup step](../scripts/ci/robolectric/action.yml)
to download and verify the Robolectric Android jars before Gradle starts.
Robolectric runs the tests on API 34 and reads resources for API 35. To reproduce
the setup locally in Bash with curl and sha512sum, run the following from the
project root.

```bash
export HARMONY_ROBOLECTRIC_SDK_DIR="$PWD/build/robolectric-sdks"
bash scripts/ci/robolectric/prepare.sh "$HARMONY_ROBOLECTRIC_SDK_DIR"
(cd native && cargo build --locked --release -p harmonyshuffle -p harmonyeq)
export HARMONY_SHUFFLE_HOST_LIB_DIR="$PWD/native/target/release"
export HARMONY_EQ_HOST_LIB_DIR="$HARMONY_SHUFFLE_HOST_LIB_DIR"
./gradlew :data:shuffle:testReleaseUnitTest :feature:home:testReleaseUnitTest --stacktrace
```

With the variable unset, Robolectric uses its default resolver. When changing
Robolectric, the test API or compile SDK, check the required jar names and update
[the SHA-512 manifest](../scripts/ci/robolectric/sdks.sha512) from Maven Central.
Changing the manifest also changes the Actions cache key.

## Publish on GitHub

Upload the contents of this project folder to your repository, including
`.github/`, `gradle/` and the Gradle wrapper. Keep the `.gitignore` rules in place;
do not upload local SDK settings or signing material.

The release workflow runs when a version tag is pushed, or manually from the
Actions tab (Publish Android Release, Run workflow) with the tag as input. For this
release the tag is `v1.0`; it must match `app/build.gradle.kts` (`versionCode = 233`).
Configure these repository Actions secrets before triggering a signed build:

- `HARMONY_KEYSTORE_BASE64`
- `HARMONY_KEYSTORE_PASSWORD`
- `HARMONY_KEY_ALIAS`
- `HARMONY_KEY_PASSWORD`

The workflow builds a signed arm64-v8a APK and publishes a GitHub release.
(Mornye's runtime is built for ARM only, so there is no x86_64 emulator APK.) Check whether the tag/release already exists before pushing it: the
existing workflow replaces release assets when a release with that tag exists.
Uploading these sources alone does not trigger a tagged release.

Harmony for Windows publishes itself to the `desktop-v1.0` release on every push to `main`
that touches `desktop/` or `core/remote/` (the "Harmony for Windows" workflow); its notes
come from [DESKTOP-v1.0.md](DESKTOP-v1.0.md).

## Release and verification

See [release notes](RELEASE-v1.0-STABLE.md) and
[test instructions](../tools/audit/README.md). Previous audit reports and build
instructions are preserved under [docs/history](history/README.md) as
historical evidence, not current installation instructions.

The prior audit included isolated Kotlin compilation and 135 passing JUnit tests.
It did not produce a full Android APK or validate behavior on a physical phone.
This release preparation aligns version labels; it does not establish additional
device validation.

## Images on the project page

The project page images in `docs/media/` use captures of the current Android
and Windows interfaces rendered with demo music and playback state. The hero
arranges those captures in device frames.

Third-party attribution is in [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).
