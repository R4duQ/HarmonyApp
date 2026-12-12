package com.harmony.buildlogic

import com.android.build.api.dsl.CommonExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.assign
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

/**
 * Shared Android + Kotlin configuration for every Android module in the project.
 * Single source of truth for SDK levels and compiler settings.
 */
internal fun Project.configureKotlinAndroid(
    commonExtension: CommonExtension<*, *, *, *, *, *>,
) {
    commonExtension.apply {
        compileSdk = 35

        defaultConfig {
            minSdk = 29
        }

        compileOptions {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
    }

    // CI verifies both SDK jars once, before parallel test workers start.
    // Local developers can use the same directory or keep Robolectric's default resolver.
    providers.environmentVariable("HARMONY_ROBOLECTRIC_SDK_DIR").orNull?.let { dir ->
        val sdks = fileTree(dir) { include("android-all-instrumented-*.jar") }
        tasks.withType<Test>().configureEach {
            inputs.files(sdks).withPathSensitivity(PathSensitivity.NAME_ONLY)
            systemProperty("robolectric.dependency.dir", dir)
        }
    }

    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions {
            jvmTarget = JvmTarget.JVM_17
            freeCompilerArgs.addAll(
                // Opt in to APIs used pervasively (Media3 UnstableApi handled per-file).
                "-Xcontext-receivers",
            )
        }
    }
}
