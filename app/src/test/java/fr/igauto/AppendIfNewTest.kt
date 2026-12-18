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
        assertTrue(isReaction("Marie a réagi 😂 à votre message"))
        assertTrue(isReaction("Marie : A réagi ❤️ à un message"))
        assertTrue(isReaction("Reacted 👍 to your message"))
        assertTrue(isReaction("Tom liked a message"))
        assertTrue(isReaction("a aimé votre message"))
        assertFalse(isReaction("bonne nuit"))
        assertFalse(isReaction("Elle a réagi hier, puis a répondu"))
        assertFalse(isReaction("J'ai aimé ton message d'hier"))
    }

    @Test fun dedupAndCap() {
        val h = mutableListOf<Msg>()
        assertTrue(appendIfNew(h, Msg("Léa", "salut", 1)))
        assertFalse(appendIfNew(h, Msg("Léa", "salut", 1)))   // même notif repostée
        assertTrue(appendIfNew(h, Msg("Léa", "salut", 2)))    // même texte à une autre heure
        assertTrue(appendIfNew(h, Msg("Bob", "salut", 3)))    // autre expéditeur
        assertTrue(appendIfNew(h, Msg("Léa", "salut", 4)))    // Léa le redit après Bob
        repeat(20) { appendIfNew(h, Msg("Bob", "m$it", 10L + it), max = 15) }
        assertEquals(15, h.size)
        assertEquals("m19", h.last().text)
    }

    @Test fun fallbackAndSeenHistory() {
        val h = mutableListOf<Msg>()
        val seen = linkedSetOf<Msg>()
        assertTrue(appendIfNew(h, Msg("A", "ok", 1), seen = seen))
        assertFalse(appendIfNew(h, Msg("A", "ok", 2), seen = seen, fallback = true))
        repeat(20) { appendIfNew(h, Msg("A", "m$it", 10L + it), seen = seen) }
        assertFalse(appendIfNew(h, Msg("A", "ok", 1), seen = seen))
    }

    @Test fun speechUrlsBecomeLink() {
        assertEquals("Voir lien et lien", cleanForSpeech("Voir https://example.com/a et www.example.org"))
    }

    @Test fun ownReplyEchoWithinFiveMinutesIsRecognized() {
        val history = listOf(Msg(null, "D'accord", 1_000_000L))
        assertTrue(isEchoOfMine(history, Msg(null, "D'accord", 1_300_000L)))
        assertFalse(isEchoOfMine(history, Msg(null, "D'accord", 1_300_001L)))
        assertFalse(isEchoOfMine(history, Msg("Léa", "D'accord", 1_000_000L)))
        assertFalse(isEchoOfMine(history, Msg(null, "Autre texte", 1_000_000L)))
    }
}
