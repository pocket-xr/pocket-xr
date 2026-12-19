package com.hayeco.flipspaces.core.whatsnew

import com.hayeco.flipspaces.core.whatsnew.WhatsNew.Decision
import com.hayeco.flipspaces.core.whatsnew.WhatsNew.Kind
import com.hayeco.flipspaces.core.whatsnew.WhatsNew.Note
import com.hayeco.flipspaces.core.whatsnew.WhatsNew.Release
import com.hayeco.flipspaces.core.whatsnew.WhatsNew.Topic
import com.hayeco.flipspaces.core.whatsnew.WhatsNew.Tried
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unreleased: the What's New screen shows once after an update, never on a new install, and only the releases since. */
class WhatsNewTest {
    private fun note(t: Topic) = Note(t, Kind.NEW, Tried.ON_GLASSES)

    private val catalogue = listOf(
        Release("1.7.2", listOf(note(Topic.SPATIAL_MOUSE_FULL_SCREEN))),
        Release("1.7.1", listOf(note(Topic.AURA_ANCHOR_BUTTON), note(Topic.ONE_ANCHOR_BUTTON)), headline = Topic.AURA_ANCHOR_BUTTON),
        Release("1.7.0", listOf(note(Topic.XBX_HEAD_TRACKING))),
        Release("1.6.0", listOf(note(Topic.SMOOTHER_SCROLLING))),
    )

    private fun decide(lastSeen: String?, current: String, usedBefore: Boolean = true, canShow: Boolean = true) =
        WhatsNew.decide(lastSeen, current, usedBefore, canShow, catalogue)

    @Test
    fun aNewInstallSeesNothingAndRemembersItsVersion() {
        assertEquals(Decision.Quiet("1.7.3"), decide(null, "1.7.3", usedBefore = false))
    }

    @Test
    fun anUpdateFromBeforeWhatsNewSeesTheNewestReleases() {
        val d = decide(null, "1.7.3") as Decision.Show
        assertEquals(listOf("1.7.2", "1.7.1", "1.7.0"), d.releases.map { it.version })
        assertEquals("1.7.3", d.current)
    }

    @Test
    fun anUpdateSeesOnlyTheReleasesSinceTheLastSeen() {
        val d = decide("1.7.1", "1.7.3") as Decision.Show
        assertEquals(listOf("1.7.2"), d.releases.map { it.version })
    }

    @Test
    fun theSameVersionAgainShowsNothing() {
        assertEquals(Decision.Quiet(null), decide("1.7.3", "1.7.3"))
    }

    @Test
    fun anUpdateWithNoNotesIsRememberedQuietly() {
        assertEquals(Decision.Quiet("1.7.4"), decide("1.7.2", "1.7.4"))
    }

    @Test
    fun goingBackShowsNothing() {
        assertEquals(Decision.Quiet("1.7.0"), decide("1.7.2", "1.7.0"))
    }

    @Test
    fun aReleaseNewerThanThisCopyIsNeverShown() {
        val d = decide("1.6.0", "1.7.1") as Decision.Show
        assertEquals(listOf("1.7.1", "1.7.0"), d.releases.map { it.version })
    }

    @Test
    fun whenItCantShowNothingIsRemembered() {
        assertEquals(Decision.Quiet(null), decide("1.7.1", "1.7.3", canShow = false))
    }

    @Test
    fun testBuildNamesCompareByTheirVersion() {
        assertEquals(listOf(1, 7, 2), WhatsNew.parse("1.7.2-anchortest6"))
        assertEquals(listOf(1, 6, 80, 4), WhatsNew.parse("1.6.80.4"))
        assertNull(WhatsNew.parse("debug"))
        assertTrue(WhatsNew.compare(listOf(1, 7, 10), listOf(1, 7, 9)) > 0)
        assertEquals(0, WhatsNew.compare(listOf(1, 7), listOf(1, 7, 0)))
    }

    @Test
    fun theHeadlineIsTheNewestReleasesHeadlineAndTheRestFollowNewestFirst() {
        val shown = WhatsNew.latest("1.7.3", catalogue)
        assertEquals("1.7.1" to note(Topic.AURA_ANCHOR_BUTTON), WhatsNew.headline(shown))
        assertEquals(
            listOf(Topic.SPATIAL_MOUSE_FULL_SCREEN, Topic.ONE_ANCHOR_BUTTON, Topic.XBX_HEAD_TRACKING),
            WhatsNew.rest(shown).map { it.second.topic },
        )
    }

    @Test
    fun withNoHeadlineTheNewestNoteLeads() {
        val shown = WhatsNew.between("1.7.1", "1.7.3", catalogue)
        assertEquals("1.7.2" to note(Topic.SPATIAL_MOUSE_FULL_SCREEN), WhatsNew.headline(shown))
        assertTrue(WhatsNew.rest(shown).isEmpty())
    }

    @Test
    fun theRealCatalogueIsNewestFirstWithEveryTopicOnce() {
        val versions = WhatsNew.RELEASES.map { WhatsNew.parse(it.version)!! }
        assertEquals(versions.sortedWith { a, b -> WhatsNew.compare(b, a) }, versions)
        val topics = WhatsNew.RELEASES.flatMap { r -> r.notes.map { it.topic } }
        assertEquals(topics.distinct(), topics)
        for (r in WhatsNew.RELEASES) r.headline?.let { h -> assertTrue(r.notes.any { it.topic == h }) }
    }
}
