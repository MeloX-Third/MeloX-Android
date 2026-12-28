package com.lladlam.melox.ui.search

import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.SourceId
import com.lladlam.melox.core.network.MeloXSearchKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRetryTest {
    private val request = SubmittedSearchKey(
        query = "夜曲",
        kind = MeloXSearchKind.Songs,
        source = MusicSource.QQMusic,
        unifiedEnabled = false,
        unifiedSources = setOf(SourceId.fromBuiltIn(MusicSource.QQMusic)),
        trigger = 3,
        selectedPlugin = null,
        page = 2,
        pluginGeneration = 1L,
        neteasePluginSearchEnabled = false,
    )
    private val failed = SubmittedSearchState(request, "连接超时")
    private val retry = request.copy(trigger = request.trigger + 1)

    @Test fun retryBypassesCacheAndCanFailAgainBeforeSuccess() {
        assertFalse(failed.isRetry(request))
        assertTrue(failed.isRetry(retry))
        assertFalse(failed.isCached(retry))
        val next = retry.copy(trigger = retry.trigger + 1)
        assertTrue(SubmittedSearchState(retry, "网络不可用").isRetry(next))
        val success = SubmittedSearchState(retry)
        assertTrue(success.isCached(retry))
        assertFalse(success.isRetry(next))
    }

    @Test fun onlyOneRefreshCanBeSentForTheDisplayedRequest() {
        val next = failed.nextAttempt(request, request.trigger)
        org.junit.Assert.assertEquals(retry, next)
        org.junit.Assert.assertNull(failed.nextAttempt(request, retry.trigger))
        org.junit.Assert.assertNull(failed.nextAttempt(request.copy(source = MusicSource.Netease), request.trigger))
        org.junit.Assert.assertNull(failed.nextAttempt(request.copy(query = "晴天"), request.trigger))
        org.junit.Assert.assertNull(failed.begin().nextAttempt(request, request.trigger))
    }

    @Test fun failedCategoryDoesNotReuseTheOriginalTabsClearedRows() {
        val songs = SubmittedSearchState(request)
        val albums = request.copy(kind = MeloXSearchKind.Albums)
        assertTrue(songs.isCached(request))
        assertFalse(songs.isCached(albums))
        val replacing = songs.begin()
        assertTrue(replacing.showScopes)
        assertFalse(replacing.isCached(request))
        val failure = SubmittedSearchState(albums, "专辑搜索失败")
        assertTrue(failure.showScopes)
        assertFalse(failure.isCached(albums))
        assertFalse(failure.isCached(request))
        assertFalse(failure.isRetry(request))
    }

    @Test fun changedInputsDoNotInheritPreviousFailure() {
        assertFalse(failed.isRetry(retry.copy(query = "晴天")))
        assertFalse(failed.isRetry(retry.copy(source = MusicSource.Netease)))
        assertFalse(failed.isRetry(retry.copy(kind = MeloXSearchKind.Albums)))
        assertFalse(failed.isRetry(retry.copy(page = 1)))
        assertFalse(failed.isRetry(retry.copy(unifiedSources = emptySet())))
    }
}
