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
        assertTrue(isReaction("A aimé votre photo"))
        assertTrue(isReaction("Marie a réagi 😂 à votre story"))
        assertTrue(isReaction("Tom liked your reel"))
        assertTrue(isReaction("a aimé votre message"))
        assertFalse(isReaction("bonne nuit"))
        assertFalse(isReaction("Elle a réagi hier, puis a répondu"))
        assertFalse(isReaction("J'ai aimé ton message d'hier"))
        assertFalse(isReaction("J'ai vu ta story hier"))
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
        assertEquals("un reel", cleanForSpeech("instagram.com/reel/abc"))
        assertEquals("lien", cleanForSpeech("youtu.be/abc"))
        assertEquals("3.5", cleanForSpeech("3.5"))
        assertEquals("😂", cleanForSpeech("😂😂😂"))
    }

    @Test fun fallbackDuplicateHasTwoMinuteWindow() {
        val h = mutableListOf(Msg("A", "ok", 1_000L))
        assertFalse(appendIfNew(h, Msg("A", "ok", 121_000L), fallback = true))
        assertTrue(appendIfNew(h, Msg("A", "ok", 121_001L), fallback = true))
    }

    @Test fun unreadAndAlertHelpers() {
        val msgs = listOf(Msg("A", "ancien", 1L), Msg(null, "moi", 2L), Msg("A", "nouveau", 3L))
        assertEquals(listOf(msgs.last()), unreadForCar(msgs, setOf(msgs[0], msgs[1])))
        val readAt100 = Msg("A", "lu", 100L)
        val lateAt50 = Msg("A", "livré en retard", 50L)
        assertEquals(listOf(lateAt50), unreadForCar(listOf(readAt100, lateAt50), setOf(readAt100)))
        assertTrue(shouldAlert(10L, 15_010L))
        assertFalse(shouldAlert(10L, 15_009L))
    }

    @Test fun displayTitleFallsBackToLatestSender() {
        val c = Conv("key", 1)
        assertEquals("Conversation", c.displayTitle())
        c.msgs += Msg("Léa", "salut", 1)
        assertEquals("Léa", c.displayTitle())
        c.title = "Discussion"
        assertEquals("Discussion", c.displayTitle())
        c.title = "  "
        assertEquals("Léa", c.displayTitle())
    }

    @Test fun ownReplyEchoWithinFiveMinutesIsRecognized() {
        val history = listOf(Msg(null, "D'accord", 1_000_000L))
        assertTrue(isEchoOfMine(history, Msg(null, "D'accord", 1_300_000L)))
        assertFalse(isEchoOfMine(history, Msg(null, "D'accord", 1_300_001L)))
        assertFalse(isEchoOfMine(history, Msg("Léa", "D'accord", 1_000_000L)))
        assertFalse(isEchoOfMine(history, Msg(null, "Autre texte", 1_000_000L)))
    }
}
