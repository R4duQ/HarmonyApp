plugins {
    alias(libs.plugins.harmony.android.library)
    alias(libs.plugins.harmony.hilt)
}

android {
    namespace = "com.harmony.data.library"
}

dependencies {
    implementation(projects.domain.library)
    implementation(projects.core.database)
    implementation(projects.core.media) // MetadataExtractor.songId for artist ids
    implementation(libs.paging.runtime)
    implementation(projects.core.model)
    implementation(projects.core.common)
    implementation(projects.core.datastore) // Dolby playback/download switches
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
    testImplementation(libs.kotlinx.coroutines.test)
}
