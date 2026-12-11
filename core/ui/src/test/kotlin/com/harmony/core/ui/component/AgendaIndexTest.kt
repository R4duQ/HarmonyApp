package com.harmony.core.ui.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgendaIndexTest {

    @Test
    fun `buildLetterSectionIndex maps symbols diacritics and section header counts accurately`() {
        val titles = listOf(
            "99 Problems",
            "$$$",
            "Ăla Bun",
            "Alpha",
            "Beta",
            "Șarpe",
            "Zebra",
        )
        val index = buildLetterSectionIndex(titles)

        assertEquals(setOf("#", "A", "B", "S", "Z"), index.letters)
        assertEquals(0, index.firstItemIndexByLetter["#"])
        assertEquals(0, index.headerCountBeforeLetter["#"])
        assertEquals(2, index.firstItemIndexByLetter["A"])
        assertEquals(1, index.headerCountBeforeLetter["A"])
        assertEquals(4, index.firstItemIndexByLetter["B"])
        assertEquals(2, index.headerCountBeforeLetter["B"])
        assertEquals(5, index.firstItemIndexByLetter["S"])
        assertEquals(3, index.headerCountBeforeLetter["S"])
        assertEquals(6, index.firstItemIndexByLetter["Z"])
        assertEquals(4, index.headerCountBeforeLetter["Z"])
    }

    @Test
    fun `computeNeonProximity peaks at center falls off smoothly and zeroes past falloff`() {
        val center = computeNeonProximity(itemCenterX = 100f, glowCenterX = 100f, falloffPx = 60f)
        val mid = computeNeonProximity(itemCenterX = 130f, glowCenterX = 100f, falloffPx = 60f)
        val far = computeNeonProximity(itemCenterX = 170f, glowCenterX = 100f, falloffPx = 60f)

        assertEquals(1f, center, 0.0001f)
        assertEquals(0.5f, mid, 0.0001f)
        assertEquals(0f, far, 0.0001f)
    }

    @Test
    fun `resolveAgendaLetterAt resolves letters and clamps both ends`() {
        assertEquals(27, AGENDA_LETTERS.size)
        assertEquals("#", AGENDA_LETTERS.first())
        assertEquals("Z", AGENDA_LETTERS.last())

        // step = 38px, padStart = 14px
        assertEquals(0, resolveAgendaLetterAt(contentX = 0f, padStartPx = 14f, stepPx = 38f))
        assertEquals(0, resolveAgendaLetterAt(contentX = 20f, padStartPx = 14f, stepPx = 38f))
        assertEquals(1, resolveAgendaLetterAt(contentX = 60f, padStartPx = 14f, stepPx = 38f))
        assertEquals(26, resolveAgendaLetterAt(contentX = 5000f, padStartPx = 14f, stepPx = 38f))
        assertTrue(AGENDA_LETTERS[resolveAgendaLetterAt(contentX = 60f, padStartPx = 14f, stepPx = 38f)] == "A")
    }
}
