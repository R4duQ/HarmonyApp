package com.harmony.desktop.connect

import com.harmony.core.remote.Connect
import java.io.Closeable
import java.io.File
import java.util.concurrent.CompletableFuture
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
 * Every [everyMs] it checks the cable and repairs missing mappings.
 */
class UsbBridge(
    private val httpPort: () -> Int,
    private val adb: String? = findAdb(),
    private val run: (List<String>) -> String? = ::exec,
    private val everyMs: Long = 3_000L,
    private val log: (String) -> Unit = { LOG.info(it) },
) : Closeable {
    /** A phone adb sees: [ready] once USB debugging was allowed for this computer on the phone. */
    data class Phone(val serial: String, val model: String, val ready: Boolean, val connected: Boolean = false, val compatibility: Boolean = false)

    private val _phones = MutableStateFlow<List<Phone>>(emptyList())
    val phones: StateFlow<List<Phone>> = _phones.asStateFlow()

    /** Whether adb was found at all: without it, USB is not offered. */
    val available: Boolean get() = adb != null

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

    /** One PC port serves one phone. Keep its owner, never rebind it to a second phone. */
    @Synchronized
    fun tick() {
        val tool = adb ?: return
        val listed = run(listOf(tool, "devices", "-l"))?.let(::parseDevices).orEmpty()
        val ready = listed.filter { it.ready }
        val port = httpPort()
        val forwards = if (ready.isNotEmpty()) forwards() else null
        if (forwards == null || port !in 1..65535) {
            _phones.value = listed
            return
        }
        val owner = forwards.firstOrNull { it.local == files }
        val phone = if (owner == null) ready.first() else ready.firstOrNull { it.serial == owner.serial }
        if (phone == null || (owner != null && owner.remote != files)) {
            _phones.value = listed
            return
        }
        val serial = phone.serial
        // USB authorisation is not a connection. Check the actual routes even when a quick
        // replug (or a restart of adb) kept the same serial between two device lists.
        val connected = (owner != null || command(serial, "forward", "--no-rebind", files, files) != null) &&
            ensureReverse(serial, port)
        if (connected && _phones.value.none { it.serial == serial && it.connected }) {
            log("usb: bridged ${phone.model} to port $port")
        }
        val extra = compatibility
        if (extra != null) {
            if (extra !in forwards) compatibility = null
            else if (!ownsPort(extra.serial, extra.port)) removeExtra(forwards)
        }
        _phones.value = listed.map {
            if (it.serial == serial) it.copy(connected = connected, compatibility = compatibility?.serial == serial)
            else it
        }
    }

    private val files = "tcp:${Connect.PHONE_FILES_PORT}"
    private val control = "tcp:${Connect.HTTP_PORT}"
    private data class Route(val serial: String, val local: String, val remote: String) {
        val port: Int get() = local.removePrefix("tcp:").toInt()
    }
    private var compatibility: Route? = null
    private var ownReverse: Pair<String, String>? = null

    private fun command(serial: String, vararg args: String): String? {
        return run(listOf(adb ?: return null, "-s", serial) + args)
    }

    private fun forwards(): List<Route>? {
        val tool = adb ?: return null
        return run(listOf(tool, "forward", "--list"))?.lineSequence()?.mapNotNull { line ->
            val parts = line.trim().split(space)
            if (parts.size == 3 && parts[1].startsWith("tcp:")) Route(parts[0], parts[1], parts[2]) else null
        }?.toList()
    }

    private fun ensureReverse(serial: String, port: Int): Boolean {
        val mappings = command(serial, "reverse", "--list") ?: return false
        val target = "tcp:$port"
        val current = mappings.lineSequence().map { it.trim().split(space) }
            .firstOrNull { it.size >= 2 && it[it.lastIndex - 1] == control }?.last()
        if (current == target) return true
        // Only change an existing target if this instance created it.
        if (current != null && ownReverse != (serial to current)) return false
        val result = if (current == null) command(serial, "reverse", "--no-rebind", control, target)
            else command(serial, "reverse", control, target)
        if (result != null) ownReverse = serial to target
        return result != null
    }

    /**
     * Android build 217 could start a second listener while Phone Link held 47802.
     * Only forward the port requested by a paired phone, after verifying the socket
     * belongs to Harmony on that USB device. Never replace another application's route.
     */
    @Synchronized
    fun prepareFiles(port: Int): Boolean {
        if (port !in 1024..65535 || port == Connect.HTTP_PORT || port == Connect.DISCOVERY_PORT) return false
        if (_phones.value.none { it.connected }) tick()
        val serial = _phones.value.singleOrNull { it.connected }?.serial ?: return false
        if (port == Connect.PHONE_FILES_PORT) return true
        val target = Route(serial, "tcp:$port", "tcp:$port")
        val mappings = forwards() ?: return false
        if (mappings.none { it.serial == serial && it.local == files && it.remote == files }) return false
        if (!ownsPort(serial, port)) {
            log("usb: Harmony does not have the requested audio port open")
            return false
        }
        val existing = mappings.firstOrNull { it.local == target.local }
        if (existing != null) return existing == target
        if (!removeExtra(mappings)) return false
        if (command(serial, "forward", "--no-rebind", target.local, target.remote) == null) {
            log("usb: the additional audio port is busy")
            return false
        }
        compatibility = target
        _phones.value = _phones.value.map { if (it.serial == serial) it.copy(compatibility = true) else it }
        log("usb: audio route ready for the phone's second listener")
        return true
    }

    /** Only the package UID and Harmony's listening sockets are read. */
    private fun ownsPort(serial: String, port: Int): Boolean {
        val packages = command(serial, "shell", "cmd package list packages -U com.harmony.app") ?: return false
        val uid = packageUid.find(packages)?.groupValues?.get(1)?.toIntOrNull() ?: return false
        val app = uid % 100000 - 10000
        if (app < 0) return false
        val name = "u${uid / 100000}_a$app"
        val sockets = command(serial, "shell", "toybox netstat -ltn -e | grep LISTEN | grep -w -E '$uid|$name'") ?: return false
        return sockets.lineSequence().any { row ->
            val cols = row.trim().split(space)
            cols.size >= 7 && (cols[0] == "tcp" || cols[0] == "tcp6") &&
                cols[3].substringAfterLast(':') == port.toString() && cols[5] == "LISTEN" &&
                (cols[6] == uid.toString() || cols[6] == name)
        }
    }

    private fun removeExtra(mappings: List<Route>): Boolean {
        val old = compatibility ?: return true
        if (old in mappings && command(old.serial, "forward", "--remove", old.local) == null) return false
        compatibility = null
        return true
    }

    @Synchronized
    override fun close() {
        job?.cancel()
        job = null
        if (compatibility != null) forwards()?.let(::removeExtra)
        _phones.value = emptyList()
    }

    companion object {
        private val space = Regex("\\s+")
        private val packageUid = Regex("""(?m)^package:com\.harmony\.app\s+uid:(\d+)\s*$""")
        private val LOG = Logger.getLogger("com.harmony.connect")
        private val windows = System.getProperty("os.name").orEmpty().lowercase().contains("win")

        /**
         * Whether the phone adb calls [model] ("XQ DE54") is the paired phone named [name]
         * ("Sony XQ-DE54"): the model, letters and digits only, is part of the name.
         */
        fun sameDevice(model: String, name: String): Boolean {
            fun key(text: String) = text.lowercase().filter(Char::isLetterOrDigit)
            val m = key(model)
            return m.length >= 3 && key(name).contains(m)
        }

        /** `adb devices -l`: one line per phone, "serial  state  …model:Name…". */
        fun parseDevices(text: String): List<Phone> = text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("List of devices") && !it.startsWith("*") }
            .mapNotNull { line ->
                val parts = line.split(space)
                if (parts.size < 2) return@mapNotNull null
                val serial = parts[0]
                // Windows often omits the usb: field. Exclude network adb and emulators explicitly.
                if (':' in serial || serial.startsWith("emulator-") || serial.contains("_adb-tls-connect._tcp")) return@mapNotNull null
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
            // Drain while waiting. A blocking readText before waitFor bypasses the timeout.
            val output = CompletableFuture.supplyAsync { process.inputStream.bufferedReader().use { it.readText() } }
            try {
                if (process.waitFor(4, TimeUnit.SECONDS) && process.exitValue() == 0) output.get(1, TimeUnit.SECONDS)
                else null
            } finally {
                if (process.isAlive) process.destroyForcibly()
            }
        }.getOrNull()
    }
}
