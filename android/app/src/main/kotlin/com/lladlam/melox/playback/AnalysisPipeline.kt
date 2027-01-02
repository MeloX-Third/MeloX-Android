package com.lladlam.melox.playback

import java.io.Closeable
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

internal data class AnalysisBudget(val downloads: Int, val decoders: Int)

internal fun analysisBudget(cores: Int, charging: Boolean, powerSave: Boolean, thermal: Int,
                           lowMemory: Boolean, playing: Boolean, metered: Boolean): AnalysisBudget {
    if (powerSave || thermal >= 2 || lowMemory || cores <= 3) return AnalysisBudget(1,1)
    val fast = charging && !playing && thermal == 0 && cores >= 8
    return AnalysisBudget(if (metered) 1 else 2, when {
        fast -> 3
        playing || thermal > 0 || cores < 6 -> 1
        else -> 2
    })
}

/** Re-evaluate at admission, never abort the song already being decoded. */
private class Slots {
    private val active = AtomicInteger()
    suspend fun <T> use(limit: () -> Int, block: suspend () -> T): T {
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = active.get()
            if (n < limit() && active.compareAndSet(n,n+1)) break
            delay(75)
        }
        return try { block() } finally { active.decrementAndGet() }
    }
}

/** Producer owns the lease up to send; the channel or consumer owns it afterwards. */
internal suspend fun <T, R : Closeable> analysisPipeline(
    items: List<T>, budget: () -> AnalysisBudget,
    cached: (T) -> Boolean, fetch: suspend (T) -> R, decode: suspend (T,R) -> Unit,
    finished: (T,Exception?,Boolean) -> Unit,
) = coroutineScope {
    val ready = Channel<Pair<T,R>>(capacity = 2, onUndeliveredElement = { it.second.close() })
    val network = Slots()
    val cpu = Slots()
    val consumers = List(3) {
        launch {
            for ((item,lease) in ready) {
                val error = try {
                    lease.use { cpu.use({ budget().decoders }) { decode(item,lease) } }
                    null
                } catch (cancel: CancellationException) { throw cancel }
                catch (failure: Exception) { failure }
                ensureActive()
                finished(item,error,false)
            }
        }
    }
    try {
        runAnalysisBatch(items,process = { item ->
            if (cached(item)) finished(item,null,true)
            else {
                val resource = network.use({ budget().downloads }) { fetch(item) }
                ready.send(item to resource)
            }
        }) { item,error -> if (error != null) finished(item,error,false) }
        ready.close()
        consumers.joinAll()
    } finally { ready.cancel() }
}
