package fr.igauto

import androidx.car.app.messaging.model.ConversationItem
import androidx.car.app.model.Row
import androidx.core.app.Person
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppendIfNewTest {
    @Test fun carTemplateConstraintsPass() {
        val reply = ConvSnapshot("reply", 1, "A", false, listOf(Msg("A", "Salut", 1)), emptySet(), null, emptyMap(), true)
        val reaction = ConvSnapshot("reaction", 2, "B", false, listOf(Msg("B", "A réagi ❤️ à votre message", 2)), emptySet(), null, emptyMap(), true)
        val sent = ConvSnapshot("sent", 3, "C", false, listOf(Msg(null, "Merci", 3)), setOf(Msg(null, "Merci", 3)), null, emptyMap(), true)
        val rows = buildConversationsTemplate(listOf(reply, reaction, sent), { "mot" }, {}, {}, { _, _ -> }).singleList!!.items
        assertTrue(rows[0] is ConversationItem)
        assertTrue(rows[1] is Row)
        assertTrue(rows[2] is Row)
    }

    @Test fun rowsStayInPlaceWhileTheCarScreenIsOpen() {
        fun conv(key: String) = ConvSnapshot(key, 1, key, false, listOf(Msg(key, "Salut", 1)), emptySet(), null, emptyMap(), true)
        val all = listOf(conv("nouvelle"), conv("b"), conv("a"))
        assertEquals(listOf("nouvelle", "a", "b"), keepRows(listOf("a", "b"), all, room = true).map { it.key })
        assertEquals(listOf("a", "b"), keepRows(listOf("a", "b"), all, room = false).map { it.key })
    }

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
        // Un prénom écrit en minuscules n'est reconnu que si c'est celui de l'expéditeur.
        assertTrue(isReaction("lea.martin a réagi ❤️ à votre message", "lea.martin"))
        // De vrais messages : les prendre pour des réactions les rendait invisibles en voiture.
        assertTrue(isReaction("A réagi ❤️ à votre message", "A"))
        assertFalse(isReaction("Ma mère a aimé ta photo de vacances, c'était où ?"))
        assertFalse(isReaction("Tom a aimé un post de Zara, tu l'as vu ?"))
        assertFalse(isReaction("Il a réagi à votre message puis il a appelé"))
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
        assertEquals("Voir lien et lien", cleanForSpeech("Voir https://example.com/a et www.example.org", "lien", "un reel"))
        assertEquals("un reel", cleanForSpeech("instagram.com/reel/abc", "lien", "un reel"))
        assertEquals("lien", cleanForSpeech("youtu.be/abc", "lien", "un reel"))
        assertEquals("3.5", cleanForSpeech("3.5", "lien", "un reel"))
        assertEquals("😂", cleanForSpeech("😂😂😂", "lien", "un reel"))
    }

    @Test fun fallbackDuplicateHasTwoMinuteWindow() {
        val h = mutableListOf(Msg("A", "ok", 1_000L))
        assertFalse(appendIfNew(h, Msg("A", "ok", 121_000L), fallback = true))
        assertTrue(appendIfNew(h, Msg("A", "ok", 121_001L), fallback = true))
    }

    @Test fun unreadAndAlertHelpers() {
        val msgs = listOf(Msg("A", "ancien", 1L), Msg(null, "moi", 2L), Msg("A", "nouveau", 3L))
        assertEquals(listOf(msgs.last()), unreadForCar(msgs, setOf(msgs[0], msgs[1])))
        assertEquals(emptyList<Msg>(), unreadForCar(listOf(Msg(null, "moi", 2L)), emptySet()))
        val readAt100 = Msg("A", "lu", 100L)
        val lateAt50 = Msg("A", "livré en retard", 50L)
        assertEquals(listOf(lateAt50), unreadForCar(listOf(readAt100, lateAt50), setOf(readAt100)))
        assertTrue(shouldAlert(10L, 15_010L))
        assertFalse(shouldAlert(10L, 15_009L))
    }

    @Test fun replyEligibilityHelpers() {
        val normal = Msg("A", "salut", 1L)
        val reaction = Msg("A", "A réagi ❤️ à votre message", 2L)
        val mine = Msg(null, "moi", 3L)
        assertTrue(canReplyTo(listOf(normal)))
        assertFalse(canReplyTo(listOf(reaction)))
        assertFalse(canReplyTo(listOf(mine)))
        assertTrue(canReplyTo(listOf(normal, reaction)))

        assertFalse(isReplyableConv(listOf(mine), setOf(mine)))
        assertFalse(isReplyableConv(listOf(reaction), emptySet()))
        assertTrue(isReplyableConv(listOf(normal, reaction), emptySet()))
        assertTrue(isReplyableConv(listOf(normal), setOf(normal)))
    }

    @Test fun myMessagesAreSignedWithMyAccountName() {
        fun person(name: String?, key: String? = null) = Person.Builder().setName(name).setKey(key).build()
        val me = person("mon_compte")
        assertTrue(isMe(null, me))
        assertTrue(isMe(person("mon_compte"), me))
        assertFalse(isMe(person("Léa"), me))
        // Un homonyme n'est pas moi quand les clés le disent.
        assertFalse(isMe(person("Alex", "42"), person("Alex", "7")))
        assertTrue(isMe(person("Autre nom", "7"), person("Alex", "7")))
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
