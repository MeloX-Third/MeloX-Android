package com.lladlam.melox.ui.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeQuickRequestTest {
    @Test fun returningAndReopeningEvenTheSameListRejectsOldResults() {
        val old = HomeQuickRequest("每日推荐")
        assertFalse(old.accepts(null, null))
        assertFalse(old.accepts(HomeQuickRequest("每日推荐"), null))
        assertFalse(old.accepts(HomeQuickRequest("热歌榜"), null))
        assertTrue(old.accepts(old, null))
    }

    @Test fun similarResultsCannotReplacePlaybackAfterASeedChange() {
        val request = HomeQuickRequest("相似歌曲", 42L)
        assertTrue(request.accepts(request, 42L))
        assertFalse(request.accepts(request, 43L))
        assertFalse(request.accepts(request, null))
        assertFalse(request.accepts(null, 42L))
    }

    @Test fun onlyStableListActionsUseTheCache() {
        for (action in listOf("每日推荐", "热歌榜", "私人雷达")) {
            assertEquals(action, HomeQuickRequest(action).cacheKey)
        }
        for (action in listOf("私人漫游", "相似歌曲", "心动模式")) {
            assertNull(HomeQuickRequest(action).cacheKey)
        }
    }
}
