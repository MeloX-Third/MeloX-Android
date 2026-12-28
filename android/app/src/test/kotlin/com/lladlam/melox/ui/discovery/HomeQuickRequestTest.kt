package com.lladlam.melox.ui.discovery

import com.lladlam.melox.playback.QueueRequests
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeQuickRequestTest {
    private val queues = QueueRequests()

    @Test fun returningAndReopeningEvenTheSameListRejectsOldResults() {
        val playing = queues.begin()
        val old = HomeQuickRequest("每日推荐", queues)
        assertFalse(old.accepts(null, null))
        assertFalse(old.accepts(HomeQuickRequest("每日推荐", queues), null))
        assertFalse(old.accepts(HomeQuickRequest("热歌榜", queues), null))
        assertTrue(old.accepts(old, null))
        assertTrue(queues.current(playing))
    }

    @Test fun delayedPlaybackActionCannotReplaceANewerSongEvenBeforeItsControllerConnects() {
        for (action in listOf("私人漫游", "心动模式", "相似歌曲")) {
            val pending = HomeQuickRequest(action, queues, 42L)
            assertTrue(pending.accepts(pending, 42L))
            val directPlay = queues.begin()
            assertFalse(pending.accepts(pending, 42L))
            assertTrue(queues.current(directPlay))
        }
    }

    @Test fun similarResultsCannotReplacePlaybackAfterASeedChange() {
        val request = HomeQuickRequest("相似歌曲", queues, 42L)
        assertTrue(request.accepts(request, 42L))
        assertFalse(request.accepts(request, 43L))
        assertFalse(request.accepts(request, null))
        assertFalse(request.accepts(null, 42L))
    }

    @Test fun onlyStableListActionsUseTheCache() {
        for (action in listOf("每日推荐", "热歌榜", "私人雷达")) {
            assertEquals(action, HomeQuickRequest(action, queues).cacheKey)
        }
        for (action in listOf("私人漫游", "相似歌曲", "心动模式")) {
            assertNull(HomeQuickRequest(action, queues).cacheKey)
        }
    }
}
