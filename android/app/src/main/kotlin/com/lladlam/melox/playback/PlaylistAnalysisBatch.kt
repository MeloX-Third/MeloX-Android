package com.lladlam.melox.playback

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Bound both coroutine count and in-flight downloads. No full playlist pre-scan. */
internal suspend fun <T> runAnalysisBatch(
    items: List<T>,
    process: suspend (T) -> Unit,
    finished: (T, Exception?) -> Unit,
) = coroutineScope {
    val cursor = AtomicInteger()
    repeat(minOf(2, items.size)) {
        launch {
            while (true) {
                ensureActive()
                val index = cursor.getAndIncrement()
                if (index >= items.size) break
                val item = items[index]
                val error = try {
                    process(item)
                    null
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) { failure }
                ensureActive()
                finished(item, error)
            }
        }
    }
}
