package com.lladlam.melox.playback

import kotlin.math.*

internal data class SeamCue(val start: Long, val entry: Long, val span: Long, val score: Double,
    val pulse: Double, val ratio: Double, val phrase: Boolean, val color: Double, val harmony: Double, val harmonicSlices: Int=0)

/** Compare five matched slices along each overlap. No PCM, player access or network calls. */
internal object SeamSearch {
    fun earliest(duration: Long) = duration-min(60_000L,duration/3)
    fun latestEntry(duration: Long) = min(30_000L,duration/5)
    private fun similar(error: Double, scale: Double) = (1-error/scale).coerceIn(0.0,1.0)
    private fun ratio(a: Float,b: Float): Double {
        if (a<=0 || b<=0) return 1.0
        val v = a.toDouble()/b
        return if (v > 4.0/3) v*.5 else if (v < 2.0/3) v*2 else v
    }
    private fun match(a: SeamMap,b: SeamMap,x: SeamPoint,y: SeamPoint,span: Long): SeamCue? {
        var energy=0.0; var color=0.0; var harmony=0.0; var loudness=0.0
        var voice=0.0; var beat=0.0; var rhythm=0.0; var harmonyN=0; var dbN=0
        var shared=0
        for (i in 0..4) {
            val offset=span*(2*i+1)/10
            val l=a.at(x.ms+offset); val r=b.at(y.ms+offset)
            if (l.energy>.025 && r.energy>.025) shared++
            if (l.db > -60 && r.db > -60) {
                loudness+=similar(abs(l.db-r.db).toDouble(),12.0); dbN++
            }
            energy+=similar(abs(l.energy-r.energy).toDouble(),.65)
            val bands=similar((abs(l.low-r.low)+abs(l.mid-r.mid)+abs(l.high-r.high)).toDouble(),1.15)
            val u=l.spectrum; val v=r.spectrum
            if (u!=null && v!=null) {
                var dot=0.0; var timbre=0.0; var lx=0.0; var ly=0.0
                for(k in 0..11) { dot+=u[k]*v[k]; lx+=u[k]*u[k]; ly+=v[k]*v[k] }
                if (lx>.5 && ly>.5) { harmony+=dot.coerceIn(0.0,1.0); harmonyN++ }
                for(k in 12..18) timbre+=abs(u[k]-v[k])*(if(k<15) 2.0 else .18)
                color+=.6*bands+.4*similar(timbre,2.0)
            } else color+=bands
            val strength=min(l.pulse,r.pulse).toDouble().coerceIn(0.0,1.0)
            beat+=strength
            rhythm+=strength*similar(abs(ratio(l.bpm,r.bpm)-1),.12)
            voice+=1.0-min(l.voice,r.voice)
        }
        if(shared<3) return null
        val structure=(x.anchor+y.anchor)/9.0+(x.change+y.change)/6.0
        val retain=1.0-.5*((a.duration-x.ms-span)/60000.0+y.ms/30000.0)
        val h=if(harmonyN>0) harmony/harmonyN else .5
        val tone=color/5
        val pulse=beat/5
        val harmonicWeight=.15*harmonyN/5
        val rhythmWeight=.14*pulse
        val evidence=.18*dbN/5
        val base=(.16*tone+.15*structure+.12*voice/5+.06*energy/5+.04*retain+
            harmonicWeight*h+rhythmWeight*rhythm/max(beat,.001)+evidence*loudness/max(dbN,1)) /
            (.53+harmonicWeight+rhythmWeight+evidence)
        val score=base-.04*(5-shared)-.06*(1-span/8000.0).coerceAtLeast(0.0)
        if (!score.isFinite()) return null
        return SeamCue(x.ms,y.ms,span,score,pulse,ratio(x.bpm,y.bpm),x.anchor>=2 && y.anchor>=2,tone,h,harmonyN)
    }

    // Build fresh candidates around breaths, rather than rounding a safe cut to a beat.
    fun vocalCues(a: SeamMap, b: SeamMap, after: Long, outLines: List<LongRange>,
                  inLines: List<LongRange>): List<SeamCue> {
        if (min(a.duration,b.duration)<12000 || a.points.isEmpty() || b.points.isEmpty()) return emptyList()
        val first=max(after,earliest(a.duration))
        val last=a.duration-MeloXAutoMixPlanner.HANDOFF_GUARD_MS
        if (last-first<1500) return emptyList()
        fun breaths(lines: List<LongRange>, range: LongRange) = lines.asSequence()
            .filter { it.last>=range.first-800 && it.first<=range.last+800 }
            .flatMap { sequenceOf(it.last+350,it.first-500) }
            .filter { it in range && SeamPlanner.cutAllowed(it,lines) }.distinct()
        val ends=(sequenceOf(last)+breaths(outLines,first+1500..last)).filter { SeamPlanner.cutAllowed(it,outLines) }
            .distinct().sortedDescending().take(7).toList()
        val entries=(sequenceOf(0L)+breaths(inLines,0L..latestEntry(b.duration))+
            b.anchors(true).asSequence().map { it.ms }.filter { SeamPlanner.cutAllowed(it,inLines) })
            .distinct().take(10).map { b.at(it).copy(ms=it,anchor=if(b.at(it).ms==it) b.at(it).anchor else 0) }.toList()
        val choices=ArrayList<SeamCue>()
        for (end in ends) for (length in longArrayOf(16000,12000,8000,5500,3200)) {
            val start=max(first,end-length)
            if (end-start<1500) continue
            val x=a.at(start).let { it.copy(ms=start,anchor=if(it.ms==start) it.anchor else 0) }
            for (y in entries) if(y.ms+end-start<=b.duration/2) match(a,b,x,y,end-start)?.let { choices.add(it) }
        }
        val ranked=choices.sortedByDescending { it.score }
        return (ranked.take(3)+ranked.distinctBy { it.entry }+ranked.distinctBy { it.start+it.span }).distinct().take(12)
    }

    // Bound work on future beam edges. Only the imminent transition warrants a full grid.
    fun preview(a: SeamMap,b: SeamMap): SeamCue? {
        if (min(a.duration,b.duration)<12000 || a.points.isEmpty() || b.points.isEmpty()) return null
        var best: SeamCue?=null
        for (i in 1..3) {
            val x=a.at(max(earliest(a.duration),a.duration-i*14000L))
            for (j in 0..2) {
                val y=b.at(min(latestEntry(b.duration),j*10000L))
                val span=minOf(12000L,a.duration-x.ms-700,b.duration/2-y.ms)
                if (span<1500 || x.ms<earliest(a.duration) || y.ms>latestEntry(b.duration)) continue
                val cue=match(a,b,x,y,span) ?: continue
                if (cue.score>(best?.score ?: Double.NEGATIVE_INFINITY)) best=cue
            }
        }
        return best
    }

    fun shortlist(a: SeamMap,b: SeamMap,after: Long=0, floorMs: Long=1500L): List<SeamCue> {
        if (a.duration<12_000 || b.duration<12_000 || a.points.isEmpty() || b.points.isEmpty()) return emptyList()
        val starts=a.anchors(false).filter { it.ms>=after }
        val entries=b.anchors(true)
        val best=ArrayList<SeamCue>()
        for (x in starts) {
            val bar=if(x.bpm>0) 240000.0/x.bpm else 2000.0
            for (y in entries) {
                val limit=minOf(32_000L,a.duration-x.ms-700,b.duration/2-y.ms)
                if (limit<floorMs) continue
                val spans=linkedSetOf(limit,min(12000L,limit))
                for (bars in listOf(4,6,8,12)) spans += (bars*bar).roundToLong()
                val ranked=spans.filter { it in floorMs..limit }.mapNotNull { match(a,b,x,y,it) }.sortedByDescending { it.score }
                best.addAll(ranked.take(2))
            }
        }
        val ranked=best.sortedByDescending { it.score }
        return (ranked.take(6)+ranked.filter { it.entry==0L }.take(2)+
            ranked.sortedBy { a.duration-it.start-it.span+it.entry }.take(2)+
            ranked.distinctBy { it.start/8000 to it.entry/6000 }).distinct().take(16)
    }
}
