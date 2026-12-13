package com.harmony.desktop.connect

import com.harmony.core.remote.Connect
import java.io.Closeable
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.logging.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Phones on the USB cable reach this computer without Wi-Fi.
 *
 * With USB debugging on, `adb reverse` maps the phone's own [Connect.HTTP_PORT] to
 * this computer's Connect server, so the phone finds it at [Connect.USB_HOST]
 * (Discovery.overUsb); `adb forward` maps this computer's [Connect.PHONE_FILES_PORT]
 * to the phone's file server, so covers, the library and songs come back the same way.
 * Everything else (pairing, the queue, the link) is unchanged.
 *
 * Every [everyMs] it lists the phones; a phone seen for the first time (or again after
 * being unplugged, which drops its mappings) is bridged.
 */
class UsbBridge(
    private val httpPort: () -> Int,
    private val adb: String? = findAdb(),
    private val run: (List<String>) -> String? = ::exec,
    private val everyMs: Long = 3_000L,
    private val log: (String) -> Unit = { LOG.info(it) },
) : Closeable {
    /** A phone adb sees: [ready] once USB debugging was allowed for this computer on the phone. */
    data class Phone(val serial: String, val model: String, val ready: Boolean)

    private val _phones = MutableStateFlow<List<Phone>>(emptyList())
    val phones: StateFlow<List<Phone>> = _phones.asStateFlow()

    /** Whether adb was found at all: without it, USB is not offered. */
    val available: Boolean get() = adb != null

    private val bridged = HashMap<String, Int>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    fun start(): UsbBridge {
        if (adb == null || job != null) return this
        job = scope.launch {
            while (isActive) {
                runCatching { tick() }.onFailure { log("usb: ${it.message}") }
                delay(everyMs)
            }
        }
        return this
    }

    /** One look at the cable: lists the phones and bridges the ready ones not bridged yet. */
    @Synchronized
    fun tick() {
        val tool = adb ?: return
        val listed = run(listOf(tool, "devices", "-l"))?.let(::parseDevices) ?: return
        _phones.value = listed
        val port = httpPort()
        bridged.keys.retainAll(listed.filter { it.ready }.map { it.serial }.toSet())
        for (phone in listed.filter { it.ready }) {
            if (bridged[phone.serial] == port) continue
            val reverse = run(listOf(tool, "-s", phone.serial, "reverse", "tcp:${Connect.HTTP_PORT}", "tcp:$port"))
            val forward = run(listOf(tool, "-s", phone.serial, "forward", "tcp:${Connect.PHONE_FILES_PORT}", "tcp:${Connect.PHONE_FILES_PORT}"))
            if (reverse != null && forward != null) {
                bridged[phone.serial] = port
                log("usb: bridged ${phone.model} (${phone.serial.take(4)}…) to port $port")
            }
        }
    }

    override fun close() {
        job?.cancel()
        job = null
    }

    companion object {
        private val LOG = Logger.getLogger("com.harmony.connect")
        private val windows = System.getProperty("os.name").orEmpty().lowercase().contains("win")

        /** `adb devices -l`: one line per phone, "serial  state  …model:Name…". */
        fun parseDevices(text: String): List<Phone> = text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("List of devices") && !it.startsWith("*") }
            .mapNotNull { line ->
                val parts = line.split(Regex("\\s+"))
                if (parts.size < 2) return@mapNotNull null
                val state = parts[1]
                if (state != "device" && state != "unauthorized") return@mapNotNull null
                val model = parts.firstOrNull { it.startsWith("model:") }?.removePrefix("model:")?.replace('_', ' ')
                Phone(parts[0], model ?: parts[0], ready = state == "device")
            }
            .toList()

        /** adb beside the app, then the Android SDK's, then the one on the PATH; null when there is none. */
        fun findAdb(env: (String) -> String? = System::getenv, resources: String? = System.getProperty("compose.application.resources.dir")): String? {
            val exe = if (windows) "adb.exe" else "adb"
            val dirs = listOfNotNull(
                resources,
                env("ANDROID_HOME")?.let { "$it/platform-tools" },
                env("ANDROID_SDK_ROOT")?.let { "$it/platform-tools" },
                env("LOCALAPPDATA")?.let { "$it/Android/Sdk/platform-tools" },
            ) + env("PATH").orEmpty().split(File.pathSeparatorChar).filter { it.isNotBlank() }
            return dirs.map { File(it, exe) }.firstOrNull { it.isFile }?.absolutePath
        }

        /** Runs [command]; its output, or null when it failed or took too long. */
        fun exec(command: List<String>): String? = runCatching {
            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            if (!process.waitFor(15, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return@runCatching null
            }
            output.takeIf { process.exitValue() == 0 }
        }.getOrNull()
    }
}
