package com.m3u.data.database.dao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsChannelQueryBuilderTest {
    @Test
    fun `builds bounded sqlite query filtering both group and title case-insensitively`() {
        val spec = SportsChannelQueryBuilder.buildSpec(limit = 250)

        assertTrue(spec.sql.contains("FROM streams AS s"))
        assertTrue(spec.sql.contains("JOIN playlists AS pl ON pl.url = s.playlist_url"))
        assertTrue(spec.sql.contains("s.hidden = 0"))
        assertTrue(spec.sql.contains("s.kind = 0"))
        assertTrue(spec.sql.contains("LOWER(s.`group`) LIKE ?"))
        assertTrue(spec.sql.contains("LOWER(s.title) LIKE ?"))
        assertTrue(spec.sql.contains("LIMIT ?"))

        val placeholderCount = spec.sql.count { it == '?' }
        assertEquals(placeholderCount, spec.bindArgs.size)
        assertEquals(250, spec.bindArgs.last())
        assertTrue(spec.bindArgs.contains("%sport%"))
        assertTrue(spec.bindArgs.contains("%espn%"))
        assertTrue(spec.bindArgs.contains("%bein%"))
        assertTrue(spec.bindArgs.contains("% vs %"))
        assertTrue(spec.bindArgs.contains("% v %"))
    }

    @Test
    fun `default limit is positive and bounded`() {
        val spec = SportsChannelQueryBuilder.buildSpec()
        val limit = spec.bindArgs.last() as Int
        assertTrue(limit in 100..2_000)
    }
}
