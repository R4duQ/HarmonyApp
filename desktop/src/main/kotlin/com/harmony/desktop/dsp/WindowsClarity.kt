package com.harmony.desktop.dsp

import java.io.File

/** The packaged DLL is the very same harmonyeq crate as the phone's .so. */
object WindowsClarity {
    val available: Boolean by lazy {
        runCatching {
            val bundle = System.getProperty("compose.application.resources.dir")
            val test = System.getenv("HARMONY_EQ_HOST_LIB_DIR")
            val dir = bundle ?: test
            if (dir != null) System.load(File(dir, "harmonyeq.dll").absolutePath)
            else System.loadLibrary("harmonyeq")
            val token = com.harmony.core.model.ClarityNative.create(48000, 2)
            check(token != 0L)
            com.harmony.core.model.ClarityNative.destroy(token)
        }.isSuccess
    }
}
