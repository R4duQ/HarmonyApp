package com.harmony.feature.downloads

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Decision 5: Hi-Res 24/96 for a new install; a format already saved is kept. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QualityCeilingTest {
    private val prefs = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences(QualityCeiling.PREFERENCES, Context.MODE_PRIVATE)

    @Test fun aNewInstallAsksForHiRes() {
        prefs.edit().clear().commit()
        assertEquals(SpotiFlacOutputFormat.FLAC_HI_RES_96, QualityCeiling(prefs).ceiling.value)
    }

    @Test fun aFormatTheListenerSavedIsKept() {
        prefs.edit().clear().putString(QualityCeiling.KEY, "FLAC_LOSSLESS").commit()
        assertEquals(SpotiFlacOutputFormat.FLAC_LOSSLESS, QualityCeiling(prefs).ceiling.value)
    }

    @Test fun settingItIsRememberedAndShownAtOnce() {
        prefs.edit().clear().commit()
        val ceiling = QualityCeiling(prefs)
        ceiling.set(SpotiFlacOutputFormat.MP3_320)
        assertEquals(SpotiFlacOutputFormat.MP3_320, ceiling.ceiling.value)
        assertEquals(SpotiFlacOutputFormat.MP3_320, QualityCeiling(prefs).ceiling.value)
    }
}
