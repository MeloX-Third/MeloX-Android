package com.lladlam.melox.ui.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lladlam.melox.core.library.NeteasePlaylistSummary
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Each opened page owns its result, including when the same title is reopened. */
internal class SearchCategoryRequest {
    private var result by mutableStateOf<Result<List<NeteasePlaylistSummary>>?>(null)
    val loading get() = result == null
    val values get() = result?.getOrNull().orEmpty()
    val error get() = result?.exceptionOrNull()?.message

    suspend fun load(fetch: suspend () -> List<NeteasePlaylistSummary>) {
        if (result != null) return
        val response = searchCatch("类别加载失败", fetch)
        currentCoroutineContext().ensureActive()
        result = response
    }
}
