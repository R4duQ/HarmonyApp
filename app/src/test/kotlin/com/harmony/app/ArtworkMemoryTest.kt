package com.harmony.app

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import coil.memory.MemoryCache
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** Covers stay within their limit, and none is kept while Harmony is out of sight. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ArtworkMemoryTest {
    // Not started (no onCreate): only its image loader and its trimming are used.
    private val app = HarmonyApplication().also {
        ReflectionHelpers.callInstanceMethod<Any?>(
            Application::class.java, it, "attach",
            ClassParameter.from(Context::class.java, ApplicationProvider.getApplicationContext<Application>().baseContext),
        )
    }
    private val loader = app.newImageLoader().also(Coil::setImageLoader)
    private val key = MemoryCache.Key("cover")

    @After fun tearDown() = Coil.reset()

    @Test fun coversAreDroppedOnceTheAppIsOutOfSight() {
        val covers = loader.memoryCache!!
        assertEquals(24 * 1024 * 1024, covers.maxSize)
        covers[key] = MemoryCache.Value(Bitmap.createBitmap(135, 135, Bitmap.Config.ARGB_8888))
        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertNotNull("still on screen", covers[key])
        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertNull(covers[key])
        assertEquals(0, covers.size)
    }
}
