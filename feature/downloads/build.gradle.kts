plugins {
    alias(libs.plugins.harmony.android.library)
    alias(libs.plugins.harmony.hilt)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "com.harmony.feature.downloads"
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

// NewPipe Extractor is Java to us, but carries a few classes built with Kotlin 2.5, which this compiler
// would refuse to have around at all.
kotlin { compilerOptions { freeCompilerArgs.add("-Xskip-metadata-version-check") } }

dependencies {
    // The download runtime behind SpotiFlacBackend: Mornye 5's Rust runtime and
    // its UniFFI bindings (scripts/ci/build-mornye-backend.sh). It replaced
    // SpotiFLAC's Go runtime upstream, and in Harmony.
    implementation(projects.vendor.mornye)
    implementation(projects.core.ui)
    implementation(projects.core.common)
    implementation(projects.core.database)
    // Persists the Soulseek format preference (FLAC / MP3) across restarts.
    implementation(projects.core.datastore)
    implementation(projects.domain.analysis)
    // ScanLibraryUseCase: a finished download triggers an incremental scan so
    // the track appears without a manual rescan.
    implementation(projects.domain.library)
    implementation(projects.domain.playback)
    // Online mixes: the preparer behind CandidatePreparer.
    implementation(projects.domain.online)
    // "Send to phone": the transfer protocol shared with the Windows app.
    implementation(projects.core.remote)
    implementation(projects.core.model)
    implementation(projects.core.media)
    implementation(libs.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(projects.data.analysis)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)

    // Free, on-device yt-dlp + FFmpeg conversion.
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")

    // YouTube's audio for online mixes, without starting Python. GPLv3.
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.27.3") {
        // Built with Kotlin 2.5, whose library this project's compiler can't read; what it uses of it is in ours too.
        exclude(group = "org.jetbrains.kotlin")
    }

    testImplementation(libs.junit)
    // Design screenshots on the JVM (DownloadsDesignShots): build/shots/.
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation(libs.kotlinx.coroutines.test)
    // android.jar's org.json is a stub in local unit tests; the search tests parse real JSON.
    testImplementation("org.json:json:20240303")
    debugImplementation(platform(libs.compose.bom))
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
