package com.harmony.desktop

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** The listener's tags, playlists and paired phones survive crashes, damaged files and a quick close. */
class SavingTest {
    @get:Rule val tmp = TemporaryFolder()
    private val file get() = File(tmp.root, "user.json")

    private fun damaged(name: String) = tmp.root.listFiles()!!.filter { it.name.startsWith("$name.damaged-") }

    @Test fun `a damaged user file is kept aside, not written over with nothing`() {
        val torn = UserData(playlists = listOf(Playlist("Evening mix", listOf("/m/1.flac")))).toJson().dropLast(9)
        file.writeText(torn)
        val store = UserStore(file)
        store.setPref("radio", true)
        store.flush()
        assertEquals("true", UserData.fromJson(file.readText())!!.prefs["radio"])
        assertEquals(torn, damaged("user.json").single().readText())
    }

    @Test fun `damaged settings, with the paired phones in them, are kept aside too`() {
        val settings = File(tmp.root, "settings.json").apply { writeText("""{"phones":{"tok":"Pixel 8"},"vol""") }
        SettingsStore(settings)
        assertTrue(damaged("settings.json").single().readText().contains("Pixel 8"))
    }

    @Test fun `damaged plays and history are kept aside too`() {
        val plays = File(tmp.root, "plays.json").apply { writeText("{\"/a.flac\":{\"count\":41") }
        PlayStats(plays).run { record("/b.flac"); flush() }
        assertTrue(damaged("plays.json").single().readText().contains("41"))
        val history = File(tmp.root, "history.json").apply { writeText("[{\"title\":\"Kept\"") }
        ListenHistory(history).run { clear(); flush() }
        assertTrue(damaged("history.json").single().readText().contains("Kept"))
    }

    @Test fun `nothing readable is null, never an empty library of tags`() {
        assertNull(UserData.fromJson("{\"tags\":[{"))
        assertNull(UserData.fromJson(""))
        assertNotNull(UserData.fromJson("{}"))
    }

    @Test fun `whoever reads while it is being saved sees the old file or the new one, never a part`() {
        val f = File(tmp.root, "big.json")
        val texts = listOf("a".repeat(400_000), "b".repeat(300_000))
        f.writeSafely(texts[0])
        val stop = AtomicBoolean()
        val torn = AtomicBoolean()
        val reader = thread { while (!stop.get()) runCatching { f.readText() }.onSuccess { if (it !in texts) torn.set(true) } }
        // On Windows a reader can hold the file for a moment: a save may fail then, but must leave it whole.
        repeat(40) { i -> runCatching { f.writeSafely(texts[i % 2]) } }
        stop.set(true)
        reader.join()
        assertFalse(torn.get())
        assertArrayEquals("no leftovers", arrayOf("big.json"), tmp.root.list())
    }

    @Test fun `a change made just before the app closes is on the disk`() {
        val store = UserStore(file)
        repeat(50) { store.setPref("k", "$it") }
        store.flush()
        assertEquals("49", UserData.fromJson(file.readText())!!.prefs["k"])
    }

    @Test fun `changes from several threads at once are all kept`() {
        val store = UserStore(file)
        List(8) { t -> thread { repeat(50) { store.setPref("$t-$it", "x") } } }.forEach { it.join() }
        store.flush()
        assertEquals(400, UserData.fromJson(file.readText())!!.prefs.size)
    }

    @Test fun `a save that fails is tried again`() {
        val dir = File(tmp.root, "gone")
        val f = File(dir, "x.json")
        dir.writeText("a file where the folder should be")
        val late = LateFile(f, delayMs = 1)
        late.save { "kept" }
        late.flush()
        assertTrue(dir.delete())
        late.flush()
        assertEquals("kept", f.readText())
    }
}
