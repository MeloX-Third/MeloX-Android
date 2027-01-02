package com.lladlam.melox.playback

import kotlin.math.*

/** Reuse the existing FFT. 12 peak chroma, normalized centroid/rolloff/flatness, 4 mel cepstra. */
internal class SeamSpectrum {
    private val values = DoubleArray(19)
    private val mel = DoubleArray(16)
    private var samples = 0
    fun peak(note: Int, magnitude: Double) { values[note] += magnitude }
    fun add(magnitudes: FloatArray) {
        mel.fill(0.0)
        var sum = 0.0
        var centroid = 0.0
        var logs = 0.0
        for (i in 1 until magnitudes.size) {
            val v = magnitudes[i].toDouble().coerceAtLeast(1e-9)
            logs += ln(v)
            sum += v
            centroid += v*i
            val at = melIndex[i]
            val k = at.toInt()
            mel[k] += v*v*(1-(at-k))
            if (k<15) mel[k+1] += v*v*(at-k)
        }
        if (sum < .001) return
        val n = magnitudes.size-1
        values[12] += centroid/sum/n
        var tail = .15*sum
        var roll = n
        while (roll>1 && tail>0) tail -= magnitudes[roll--]
        values[13] += roll.toDouble()/n
        values[14] += exp(logs/n)*n/sum
        for (i in mel.indices) {
            val v = ln(mel[i]+1e-8)
            for (j in 0..3) values[15+j] += v*basis[j][i]/16
        }
        samples++
    }
    fun finish(): FloatArray {
        val norm = sqrt((0..11).sumOf { values[it]*values[it] }).coerceAtLeast(1e-9)
        return FloatArray(19) { (values[it]/if (it<12) norm else max(1,samples).toDouble()).toFloat() }
    }
    companion object {
        private val melIndex = DoubleArray(1024) { 15*ln(1+it*22050.0/2048/700)/ln(1+11025.0/700) }
        private val basis = Array(4) { j -> DoubleArray(16) { cos(PI*(it+.5)*(j+1)/16) } }
    }
}

internal data class SeamPoint(val ms: Long, val energy: Float, val db: Float, val low: Float,
    val mid: Float, val high: Float, val pulse: Float, val bpm: Float, val change: Float,
    val voice: Float, val anchor: Int, val spectrum: FloatArray?)

internal data class SeamMap(val duration: Long, val points: List<SeamPoint>) {
    val hasSpectrum get() = points.any { it.spectrum != null }
    fun at(ms: Long): SeamPoint {
        val idx = points.binarySearchBy(ms) { it.ms }
        if (idx>=0) return points[idx]
        val i = (-idx-1).coerceIn(0,points.lastIndex)
        return if (i>0 && ms-points[i-1].ms < points[i].ms-ms) points[i-1] else points[i]
    }
    fun anchors(head: Boolean): List<SeamPoint> {
        val range = if (head) 0L..min(30_000L,duration/5) else (duration-min(60_000L,duration/3))..(duration-1800)
        val eligible = points.filter { it.ms in range }
        val keep = mutableListOf<SeamPoint>()
        val count = if (head) 8 else 12
        // Reserve the original entry and distribute anchors across the entire search window.
        if (head) eligible.firstOrNull()?.let { keep.add(it) }
        val ranks = eligible.sortedByDescending { it.change + it.anchor*.16 + it.energy*.12 - it.voice*.12 }
        for (spacing in listOf(if (head) 3500L else 4300L,900L)) for (p in ranks) {
            if (keep.size>=count) return keep
            if (keep.none { abs(it.ms-p.ms)<spacing }) keep += p
        }
        return keep
    }
}

internal fun MeloXAutoMixTrackAnalysis.seamMap(): SeamMap {
    val points = ArrayList<SeamPoint>()
    val seconds = (durationMs.coerceIn(0,86_400_000L)/1000).toInt()
    val times = ((0..min(62,seconds)) + (max(0,seconds-60)..seconds)).distinct()
    for (sec in times) {
        val center = sec*1000L
        fun closest(grid: LongArray): Long? {
            val idx = grid.binarySearch(center)
            if (idx>=0) return center
            return listOfNotNull(grid.getOrNull(-idx-2),grid.getOrNull(-idx-1))
                .minByOrNull { abs(it-center) }?.takeIf { it in center-480..center+480 && it in 0..durationMs }
        }
        val phrase = closest(phraseBoundariesMs)
        val bar = closest(downbeatTimesMs)
        val beat = closest(beatTimesMs)
        val t = if (sec==0) 0L else phrase ?: bar ?: beat ?: center
        var cursor = beatTimesMs.binarySearch(t-2600).let { if (it<0) -it-1 else it } + 1
        val local = ArrayList<Double>(12)
        while (cursor<beatTimesMs.size && beatTimesMs[cursor]<=t+2600) {
            local += (beatTimesMs[cursor]-beatTimesMs[cursor-1]).toDouble()
            cursor++
        }
        val interval = local.average()
        val stable = local.size>=3 && interval in 220.0..1200.0 && local.map { abs(it-interval) }.average()<interval*.12
        val frames = (0..9).mapNotNull { frameAt(t+it*100) }
        fun mean(f: (MeloXAutoMixFrame)->Float) = (frames.sumOf { f(it).toDouble() }/max(1,frames.size)).toFloat()
        val energy = mean { it.energy }
        val mid = mean { it.midRatio }
        val before = frameAt(max(0,t-420))
        val step = abs(energy-(before?.energy ?: energy))+abs(mid-(before?.midRatio ?: mid))
        val change = (step+mean { it.novelty }).coerceIn(0f,1f)
        val spec = localSpectrum.getOrNull(sec)?.takeIf { it.size==19 }
        val pulse = if (stable) frames.maxOfOrNull { it.onset } ?: 0f else 0f
        // Weak vocal likelihood only. Never treat midrange alone as evidence of lyrics.
        val voice = ((mid-.25f)*1.6f*(1-(spec?.get(14) ?: .4f))*(1-.35f*pulse)*min(1f,energy*5)).coerceIn(0f,1f)
        points += SeamPoint(t,energy,blockPowers.mixLevel(t+400)?.toFloat() ?: mean { it.loudnessDb },
            mean { it.lowRatio },mid,mean { it.highRatio },pulse,if (stable) (60000/interval).toFloat() else 0f,
            change,voice,when { phrase!=null -> 3; bar!=null -> 2; beat!=null -> 1; else -> 0 },spec)
    }
    // Repeated three-second motifs reinforce structural changes, not steady-state loops.
    val enhanced = points.mapIndexed { i,p ->
        if (i+2>=points.size || points[i+2].ms-p.ms>3200 || p.change<.12f) p else {
            val repeated = (0 until i-6).any { j -> points[j+2].ms-points[j].ms<3200 && (0..2).all { n ->
                val a=points[i+n]; val b=points[j+n]
                abs(a.low-b.low)+abs(a.mid-b.mid)+abs(a.energy-b.energy)<.15 && abs(a.change-b.change)<.2
            } }
            if (repeated) p.copy(change=min(1f,p.change*1.22f)) else p
        }
    }
    return SeamMap(durationMs,enhanced)
}
