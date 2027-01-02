package com.lladlam.melox.playback

import java.io.Closeable
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

internal data class AnalysisBudget(val downloads: Int, val decoders: Int)

internal fun analysisBudget(cores: Int, charging: Boolean, powerSave: Boolean, thermal: Int,
                           lowMemory: Boolean, playing: Boolean, metered: Boolean, mixing: Boolean=false, backoff: Boolean=false): AnalysisBudget {
    if (mixing || backoff || powerSave || thermal >= 2 || lowMemory || cores <= 3) return AnalysisBudget(1,1)
    val fast = charging && !playing && thermal == 0 && cores >= 8
    return AnalysisBudget(if (metered) 1 else 2, when {
        thermal > 0 || cores < 6 -> 1
        fast -> 4
        playing -> if (cores>=8) 2 else 1
        cores>=8 -> 3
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
    networkDuringDecode: (R)->Boolean = { false },
    finished: (T,Exception?,Boolean) -> Unit,
) = coroutineScope {
    val ready = Channel<Pair<T,R>>(capacity = 1, onUndeliveredElement = { it.second.close() })
    val network = Slots()
    val cpu = Slots()
    val consumers = List(4) {
        launch {
            for ((item,lease) in ready) {
                val error = try {
                    lease.use {
                        cpu.use({ budget().decoders }) {
                            if (networkDuringDecode(lease)) network.use({ budget().downloads }) { decode(item,lease) }
                            else decode(item,lease)
                        }
                    }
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

/** Compare multi-item windows only; try a lower ceiling briefly after sustained throughput loss. */
internal class AnalysisThrottle {
    private var start=-1L
    private var count=0
    private var previous=0.0
    private var until=0L
    private var ceiling=0
    fun adjust(budget: AnalysisBudget, now: Long, completed: Int): AnalysisBudget {
        if (start<0 || completed<count || ceiling!=budget.decoders) {
            start=now; count=completed; previous=0.0; ceiling=budget.decoders; until=0
        } else if (now-start>=12000 && completed-count>=3) {
            val rate=(completed-count)*1000.0/(now-start)
            if (now>=until && previous>0 && rate<previous*.60) until=now+15000
            previous=rate; start=now; count=completed
        }
        return if (now<until && ceiling>1) budget.copy(decoders=ceiling-1) else budget
    }
}

/** Bulk standard-quality jobs can stage one bounded queue of files. Keep ranges on
 * metered networks, for long tracks and when disk space is scarce. */
internal fun stageAnalysisFile(metered: Boolean, freeBytes: Long, endMs: Long): Boolean =
    !metered && freeBytes>=512L*1024*1024 && endMs in 1L..300_000L
