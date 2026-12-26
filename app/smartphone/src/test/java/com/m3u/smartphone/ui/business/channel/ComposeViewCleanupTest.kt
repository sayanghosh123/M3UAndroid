package com.m3u.smartphone.ui.business.channel

import androidx.collection.MutableObjectList
import org.junit.Assert.assertEquals
import org.junit.Test

class ComposeViewCleanupTest {
    private data class FakeViewEntry(
        val id: String,
        val ownerId: String,
        val attached: Boolean,
    )

    @Test
    fun `pruneDetachedViewsForOwner removes single and duplicate detached entries for owner only`() {
        val destroyedPlayerView = FakeViewEntry(id = "player-root", ownerId = "player-1", attached = false)
        val otherActivityDetachedView = FakeViewEntry(id = "other-detached", ownerId = "main-1", attached = false)
        val attachedSameOwnerView = FakeViewEntry(id = "player-attached", ownerId = "player-1", attached = true)
        val attachedOtherView = FakeViewEntry(id = "main-root", ownerId = "main-1", attached = true)

        val composeViews = MutableObjectList<FakeViewEntry>().apply {
            add(attachedOtherView)
            add(destroyedPlayerView)
            add(otherActivityDetachedView)
            // Duplicate entry simulating unbalanced window attach (mWindowAttachCount = 2).
            add(destroyedPlayerView)
            add(attachedSameOwnerView)
        }

        val removed = pruneDetachedViewsForOwner(composeViews) { entry ->
            !entry.attached && entry.ownerId == "player-1"
        }

        assertEquals(2, removed)
        assertEquals(3, composeViews.size)
        assertEquals(attachedOtherView, composeViews[0])
        assertEquals(otherActivityDetachedView, composeViews[1])
        assertEquals(attachedSameOwnerView, composeViews[2])
    }

    @Test
    fun `pruneDetachedViewsForOwner is a no-op when no detached entries match`() {
        val mainView = FakeViewEntry(id = "main-root", ownerId = "main-1", attached = true)
        val composeViews = MutableObjectList<FakeViewEntry>().apply {
            add(mainView)
        }

        val removed = pruneDetachedViewsForOwner(composeViews) { entry ->
            !entry.attached && entry.ownerId == "player-1"
        }

        assertEquals(0, removed)
        assertEquals(1, composeViews.size)
        assertEquals(mainView, composeViews[0])
    }
}
