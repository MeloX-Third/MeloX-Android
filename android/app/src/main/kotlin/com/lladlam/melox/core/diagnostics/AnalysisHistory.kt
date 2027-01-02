package com.lladlam.melox.core.diagnostics

/** Aggregate timing and progress only. Survives logcat rotation, not process death. */
internal object AnalysisHistory {
    private val records=ArrayDeque<String>()
    @Synchronized fun record(text: String) {
        if (records.size>=160) records.removeFirst()
        records.addLast("${System.currentTimeMillis()} ${text.take(500)}")
    }
    @Synchronized fun snapshot()=records.joinToString("\n")
}

internal data class AnalysisGap(val elapsed: Long,val sleep: Long,val awakeDelay: Long,val progress: Int)
internal class AnalysisHeartbeat(private var elapsed: Long,private var uptime: Long,private var done: Int) {
    fun tick(now: Long,up: Long,completed: Int): AnalysisGap? {
        val wall=(now-elapsed).coerceAtLeast(0L)
        val awake=(up-uptime).coerceIn(0L,wall)
        val delta=completed-done
        elapsed=now; uptime=up; done=completed
        if (wall<12000L) return null
        return AnalysisGap(wall,wall-awake,(awake-3000L).coerceAtLeast(0L),delta)
    }
}
