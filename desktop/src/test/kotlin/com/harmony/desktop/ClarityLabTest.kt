package com.harmony.desktop

import com.harmony.clarity.ClarityLab
import com.harmony.desktop.dsp.WindowsClarity
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ClarityLabTest {
    @Test fun renderMatrix() {
        val path = System.getProperty("clarity.lab")
        assumeTrue("Supply -PclarityLab=<lab folder> to run the reference matrix", path != null)
        check(WindowsClarity.available)
        val bean = java.lang.management.ManagementFactory.getThreadMXBean()
        val clock = if (bean.isCurrentThreadCpuTimeSupported && bean.isThreadCpuTimeEnabled)
            ({ bean.currentThreadCpuTime }) else null
        ClarityLab.run(File(System.getProperty("clarity.output")), intArrayOf(1024), clock) { File(path, it).inputStream() }
    }
}
