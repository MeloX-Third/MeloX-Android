package com.lladlam.melox.playback

import kotlin.math.*

enum class QueueStyle { Seamless, Natural, DJ, Rise, Fall, Wave, Shuffle }

// Krumhansl profiles: 0..11 major, 12..23 minor. Abstain on weak tonal evidence.
internal fun estimateQueueKey(chroma: DoubleArray): Int? {
    val major = doubleArrayOf(6.35,2.23,3.48,2.33,4.38,4.09,2.52,5.19,2.39,3.66,2.29,2.88)
    val minor = doubleArrayOf(6.33,2.68,3.52,5.38,2.60,3.53,2.54,4.75,3.98,2.69,3.34,3.17)
    val mean = chroma.average()
    if (mean <= 0 || chroma.max() < mean * 1.15) return null
    val scores = (0..23).map { key ->
        val profile = if (key < 12) major else minor
        val center = profile.average()
        val norm = sqrt(profile.sumOf { (it-center).pow(2) } * chroma.sumOf { (it-mean).pow(2) })
        chroma.indices.sumOf { (chroma[it]-mean)*(profile[(it+24-key)%12]-center) } / norm
    }
    val best = scores.indices.maxBy { scores[it] }
    return best.takeIf { scores[it] > .5 && scores.count { s -> s > scores[best]-.035 } == 1 }
}

internal data class QueueEdge(val energy: Double, val low: Double, val mid: Double,
    val high: Double, val pulse: Double, val slope: Double, val phrase: Boolean)

internal data class QueueTrack(val id: String, val bpm: Double, val confidence: Double,
    val energy: Double, val head: QueueEdge, val tail: QueueEdge, val key: Int?,
    val start: Long, val end: Long, val artist: String = "", val intro: Long? = null, val outro: Long? = null, val spectrumMask: Int = -1)

internal fun MeloXAutoMixTrackAnalysis.queueTrack(id: String): QueueTrack {
    fun edge(start: Long, end: Long): QueueEdge {
        val samples = (0..59).mapNotNull { frameAt(start + (end-start)*it/60) }
        fun mean(f: (MeloXAutoMixFrame) -> Float) = samples.sumOf { f(it).toDouble() } / max(1,samples.size)
        val slope = samples.takeLast(15).sumOf { it.energy.toDouble() } - samples.take(15).sumOf { it.energy.toDouble() }
        return QueueEdge(mean { it.energy },mean { it.lowRatio },mean { it.midRatio },mean { it.highRatio },
            samples.maxOfOrNull { it.onset.toDouble() } ?: 0.0, slope/15, phraseBoundariesMs.any { it in start..end })
    }
    val a = firstAudibleMs
    val b = max(a,lastAudibleMs)
    val head = edge(a,min(b,a+12000))
    val tail = edge(max(a,b-12000),b)
    val energy = frames.sumOf { it.energy.toDouble() } / max(1,frames.size)
    val intensity = .55*energy + .25*((bpm-65)/110).coerceIn(0.0,1.0) + .20*(head.pulse+tail.pulse)/2
    return QueueTrack(id,bpm,confidence,intensity.coerceIn(0.0,1.0),head,tail,tonalKey,a,b, spectrumMask=SpectrumUpgrade.coverage(durationMs,localSpectrum))
}

internal data class QueueFit(val quality: Double, val strategy: AutoMixStrategy, val span: Long)

internal object SmartQueuePlanner {
    private fun harmonic(a: Int?, b: Int?): Double {
        if (a == null || b == null) return .5
        fun relative(k: Int) = if (k >= 12) (k+3)%12 else k
        return when (abs(relative(a)-relative(b))) { 0 -> 1.0; 5,7 -> .85; else -> .25 }
    }

    // Shared AutoMix strategy competition, evaluated on compact 12s edges instead of decoding pairs.
    fun predict(a: QueueTrack, b: QueueTrack, settings: MeloXAutoMixSettings): QueueFit {
        val x = a.tail
        val y = b.head
        val gap = listOf(.5,1.0,2.0).minOf { abs(a.bpm-b.bpm*it) } / max(1.0,a.bpm)
        val drift = max(0.0,gap - if (settings.tempoMatching) settings.maxTempoAdjustment else 0.0)
        val pulse = min(x.pulse,y.pulse)*min(a.confidence,b.confidence).coerceIn(0.0,1.0)
        fun crowd(u: Double,v: Double) = (2*min(u,v)).coerceIn(0.0,1.0)
        val profile = AutoMixProfile(.5,0.0,crowd(x.low,y.low),crowd(x.mid,y.mid),crowd(x.high,y.high))
        val spectrum = (abs(x.low-y.low)+abs(x.mid-y.mid)+abs(x.high-y.high))*.5
        val drop = max(0.0,-x.slope)
        val rise = max(0.0,y.slope)
        val budget = minOf(24000L,(a.end-a.start)/2,(b.end-b.start)/2)
        val fallback = QueueFit(.28,AutoMixStrategy.Crossfade, min(4000L,budget))
        if (budget < 1500 || min(a.confidence,b.confidence) < settings.minimumConfidence && x.energy+y.energy < .05) return fallback
        val safe = vocalWindow(a.outro,b.intro,budget)
        val choices = mixChoices(profile,budget,a.outro?.let { budget-it },b.intro,drop,rise,pulse,drift,
            if (drift < .04) .0 else 1.0,x.phrase && y.phrase,safe < budget)
        return choices.map { choice ->
            val strategy = choice.strategy
            val window = strategy.window
            val span = min(safe,window.target(budget,pulse,drift).toLong())
            val rhythm = 1 - min(1.0, drift*6+gap*.7)*window.rhythm
            val contour = 1 - abs(drop-rise).coerceAtMost(1.0)
            val clearance = if (a.outro == null || b.intro == null) .5 else min(1.0,safe.toDouble()/window.low)
            val body = 1 - abs(x.energy-y.energy).coerceAtMost(1.0)
            val fit = (.78-choice.penalty-.22*window.timing(span,min(budget,window.high).toDouble())).coerceIn(0.0,1.0)
            val diversity = if (a.artist.isNotBlank() && a.artist == b.artist) 0.0 else 1.0
            val emphasis = when (strategy) {
                AutoMixStrategy.Beat -> rhythm*pulse
                AutoMixStrategy.Phrase -> contour*rhythm
                AutoMixStrategy.EQ -> 1 - min(1.0,abs(spectrum-.3))
                AutoMixStrategy.Outro -> min(1.0,drop+rise)
                AutoMixStrategy.VocalSafe -> clearance
                AutoMixStrategy.Energy -> body
                AutoMixStrategy.Crossfade -> .5
            }
            val quality = .22*fit+.08*emphasis+.15*contour+.15*clearance+.12*body+.10*rhythm+.08*harmonic(a.key,b.key)+
                .07*(1-abs(spectrum-.3))+.03*diversity
            QueueFit(quality,strategy,span)
        }.filter { it.quality.isFinite() }.maxByOrNull { it.quality } ?: fallback
    }

    fun plan(source: QueueTrack, pool: List<QueueTrack>, settings: MeloXAutoMixSettings, position: Int,
             seed: Int, evaluate: (QueueTrack,QueueTrack) -> QueueFit = { a,b -> predict(a,b,settings) }): List<String> {
        data class Path(val tracks: List<QueueTrack>, val score: Double)
        val candidates = pool.distinctBy { it.id }.filter { it.id != source.id }
        val cache = HashMap<Pair<String,String>,QueueFit>()
        val deep=settings.seamless && candidates.size in 49..64
        val width = if (deep) 10 else if (settings.seamless && candidates.size>=32) 8 else 6
        var beam = listOf(Path(listOf(source),0.0))
        repeat(min(if (deep) 6 else 4,candidates.size)) { depth ->
            val next = mutableListOf<Path>()
            for (path in beam) {
                val a = path.tracks.last()
                for (b in candidates) {
                    if (path.tracks.any { it.id == b.id }) continue
                    val fit = cache.getOrPut(a.id to b.id) { evaluate(a,b) }
                    val bonus = when (settings.queueStyle) {
                        QueueStyle.Seamless -> .06*(1-abs(a.energy-b.energy)) + .05*harmonic(a.key,b.key)
                        QueueStyle.Natural -> 0.0
                        QueueStyle.DJ -> .10*fit.span/24000 + if (fit.strategy in listOf(AutoMixStrategy.Beat,AutoMixStrategy.Phrase)) .08 else 0.0
                        QueueStyle.Rise -> -.55*abs(b.energy-a.energy-.085)
                        QueueStyle.Fall -> -.55*abs(b.energy-a.energy+.085)
                        QueueStyle.Wave -> -.42*abs(b.energy-(.5+.23*sin((position+depth+1)*PI/4)))
                        QueueStyle.Shuffle -> .16*kotlin.random.Random(seed xor a.id.hashCode()*31 xor b.id.hashCode()).nextDouble()
                    }
                    val score = path.score + (fit.quality+bonus)*.80.pow(depth)
                    if (next.size == width && score <= next.last().score) continue
                    val index = next.indexOfFirst { score > it.score }
                    next.add(if (index < 0) next.size else index,Path(path.tracks+b,score))
                    if (next.size > width) next.removeAt(width)
                }
            }
            beam = next
        }
        return beam.first().tracks.drop(1).map { it.id }
    }
}
