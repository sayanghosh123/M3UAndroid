package com.m3u.data.service.internal

import androidx.media3.common.Player
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContinueWatchingConditionTest {

    @Test
    fun `live dynamic stream does not support storing continue watching progress`() {
        val livePlayer = fakePlayer(
            commandGetCurrentMediaItem = true,
            isDynamic = true,
            isSeekable = false,
            contentDurationMs = 0L,
            contentPositionMs = 0L,
        )

        assertFalse(CommonContinueWatchingCondition.isStoringSupported(livePlayer))
        assertTrue(CommonContinueWatchingCondition.isResettingSupported(livePlayer, ignorePositionCondition = false))
    }

    @Test
    fun `dynamic seekable live dvr stream does not support storing continue watching progress`() {
        val dvrLivePlayer = fakePlayer(
            commandGetCurrentMediaItem = true,
            isDynamic = true,
            isSeekable = true,
            contentDurationMs = 3_600_000L,
            contentPositionMs = 1_200_000L,
        )

        assertFalse(CommonContinueWatchingCondition.isStoringSupported(dvrLivePlayer))
    }

    @Test
    fun `unseekable stream does not support storing continue watching progress`() {
        val unseekablePlayer = fakePlayer(
            commandGetCurrentMediaItem = true,
            isDynamic = false,
            isSeekable = false,
            contentDurationMs = 3_600_000L,
            contentPositionMs = 120_000L,
        )

        assertFalse(CommonContinueWatchingCondition.isStoringSupported(unseekablePlayer))
    }

    @Test
    fun `vod seekable non-dynamic stream supports storing and restoring continue watching progress`() {
        val vodPlayer = fakePlayer(
            commandGetCurrentMediaItem = true,
            isDynamic = false,
            isSeekable = true,
            contentDurationMs = 3_600_000L,
            contentPositionMs = 600_000L,
        )

        assertTrue(CommonContinueWatchingCondition.isStoringSupported(vodPlayer))
        assertTrue(CommonContinueWatchingCondition.isRestoringSupported(vodPlayer))
        assertFalse(CommonContinueWatchingCondition.isResettingSupported(vodPlayer, ignorePositionCondition = false))
    }

    @Test
    fun `vod stream near completion supports resetting continue watching progress`() {
        val vodNearEnd = fakePlayer(
            commandGetCurrentMediaItem = true,
            isDynamic = false,
            isSeekable = true,
            contentDurationMs = 100_000L,
            contentPositionMs = 95_000L,
        )

        assertTrue(CommonContinueWatchingCondition.isResettingSupported(vodNearEnd, ignorePositionCondition = false))
    }

    @Test
    fun `player without current media item command does not support storing or restoring`() {
        val unavailablePlayer = fakePlayer(
            commandGetCurrentMediaItem = false,
            isDynamic = false,
            isSeekable = true,
            contentDurationMs = 3_600_000L,
            contentPositionMs = 600_000L,
        )

        assertFalse(CommonContinueWatchingCondition.isStoringSupported(unavailablePlayer))
        assertFalse(CommonContinueWatchingCondition.isRestoringSupported(unavailablePlayer))
    }

    private fun fakePlayer(
        commandGetCurrentMediaItem: Boolean,
        isDynamic: Boolean,
        isSeekable: Boolean,
        contentDurationMs: Long,
        contentPositionMs: Long,
    ): Player = Proxy.newProxyInstance(
        Player::class.java.classLoader,
        arrayOf(Player::class.java),
    ) { _, method, args ->
        when (method.name) {
            "isCommandAvailable" -> {
                val cmd = args?.firstOrNull() as? Int
                cmd == Player.COMMAND_GET_CURRENT_MEDIA_ITEM && commandGetCurrentMediaItem
            }

            "isCurrentMediaItemDynamic" -> isDynamic
            "isCurrentMediaItemSeekable" -> isSeekable
            "getContentDuration" -> contentDurationMs
            "getContentPosition" -> contentPositionMs
            "toString" -> "FakePlayer(dynamic=$isDynamic, seekable=$isSeekable)"
            "hashCode" -> System.identityHashCode(this)
            "equals" -> false
            else -> when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                Float::class.javaPrimitiveType -> 0f
                Double::class.javaPrimitiveType -> 0.0
                else -> null
            }
        }
    } as Player
}
