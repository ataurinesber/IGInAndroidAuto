package fr.igauto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppendIfNewTest {
    @Test fun reactionsAreIgnored() {
        assertTrue(isReaction("A réagi 🖤 à votre message : bonne nuit"))
        assertTrue(isReaction("A réagi avec 🖤 à votre message : « … »"))
        assertTrue(isReaction("  LIKED YOUR MESSAGE: hello"))
        assertFalse(isReaction("bonne nuit"))
        assertFalse(isReaction("Elle a réagi hier, puis a répondu"))
    }

    @Test fun dedupAndCap() {
        val h = mutableListOf<Msg>()
        assertTrue(appendIfNew(h, Msg("Léa", "salut", 1)))
        assertFalse(appendIfNew(h, Msg("Léa", "salut", 1)))   // même notif repostée
        assertFalse(appendIfNew(h, Msg("Léa", "salut", 2)))   // mise à jour Instagram, nouvel horodatage
        assertTrue(appendIfNew(h, Msg("Bob", "salut", 3)))    // autre expéditeur
        assertTrue(appendIfNew(h, Msg("Léa", "salut", 4)))    // Léa le redit après Bob
        repeat(20) { appendIfNew(h, Msg("Bob", "m$it", 10L + it), max = 15) }
        assertEquals(15, h.size)
        assertEquals("m19", h.last().text)
    }
}
