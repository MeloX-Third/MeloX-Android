package com.lladlam.melox.playback

/** Rows use absolute seconds. An empty row denotes unanalysed middle audio, never silence. */
internal object SpectrumUpgrade {
    const val VERSION=1
    const val COMPLETE=3
    fun firstChunk(startMs: Long)=(32-(startMs/1000%32).toInt())*MeloXBeatNet.SAMPLE_RATE
    fun ranges(duration: Long): List<LongRange> {
        require(duration in 1..86_400_000L)
        val tail=(duration/1000-60)*1000
        return if (tail<=63000) listOf(0L until duration)
        else listOf(0L until 63000L,tail until duration)
    }
    fun coverage(duration: Long, rows: List<FloatArray>): Int {
        if (duration !in 1..86_400_000L || rows.isEmpty()) return 0
        // Disregard a final sub-100ms fragment affected by encoder padding.
        val last=maxOf(0,((duration-100)/1000).toInt())
        fun has(range: IntRange)=range.all { rows.getOrNull(it)?.size==19 }
        return (if (has(0..minOf(last,62))) 1 else 0) or
            (if (has(maxOf(0,(duration/1000).toInt()-60)..last)) 2 else 0)
    }
    fun merge(base: MeloXAutoMixTrackAnalysis, parts: List<Pair<Long,List<FloatArray>>>): MeloXAutoMixTrackAnalysis {
        require(base.durationMs in 1..86_400_000L)
        val missing=FloatArray(0)
        val rows=MutableList(((base.durationMs+999)/1000).toInt()) { missing }
        for ((start,part) in parts) {
            require(start>=0 && start%1000==0L)
            part.forEachIndexed { i,row ->
                require(row.size==19 && row.all { it.isFinite() })
                val index=(start/1000).toInt()+i
                if (index in rows.indices) rows[index]=row
            }
        }
        check(coverage(base.durationMs,rows)==COMPLETE) { "Incomplete spectral windows" }
        return base.copy(localSpectrum=rows)
    }
}
