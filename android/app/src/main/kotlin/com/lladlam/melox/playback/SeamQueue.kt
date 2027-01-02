package com.lladlam.melox.playback

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Session-only LRU: no audio frames, decoder handles or lyrics retained. */
internal class SeamQueue {
    private data class Key(val a: String,val b: String,val settings: MeloXAutoMixSettings,
        val outStamp: Int,val nextStamp: Int,val sungA: Int,val sungB: Int)
    private val plans=object : LinkedHashMap<Key,SeamDecision>(24,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key,SeamDecision>?)=size>24
    }
    private fun stamp(t: MeloXAutoMixTrackAnalysis)=listOf(t.durationMs,t.frames.size,t.bpm,t.confidence,
        t.frames.hashCode(),t.tonalKey,t.localSpectrum.fold(1) { h,row -> h*31+row.contentHashCode() },
        t.beatTimesMs.contentHashCode(),t.downbeatTimesMs.contentHashCode(),t.phraseBoundariesMs.contentHashCode(),
        t.firstAudibleMs,t.lastAudibleMs,t.blockPowers.contentHashCode()).hashCode()

    fun decision(settings: MeloXAutoMixSettings, source: String, target: String,
                 a: MeloXAutoMixTrackAnalysis,b: MeloXAutoMixTrackAnalysis,
                 outLines: List<LongRange>, inLines: List<LongRange>,after: Long,
                 cues: List<SeamCue>?=null, report: (String)->Unit={}): SeamDecision? {
        val key=Key(source,target,settings,stamp(a),stamp(b),outLines.hashCode(),inLines.hashCode())
        synchronized(plans) { plans[key] }?.takeIf { it.plan.outgoingStartMs>=after }?.let { return it.copy(diagnostic="cache=hit ${it.diagnostic}") }
        val extra=if (outLines.isEmpty() && inLines.isEmpty()) emptyList() else
            SeamSearch.vocalCues(a.seamMap(),b.seamMap(),after,outLines,inLines)
        val result=SeamPlanner.choose(settings,a,b,outLines,inLines,after,cues,extra,report) ?: return null
        synchronized(plans) { plans[key]=result }
        return result
    }

    suspend fun path(tracks: List<QueueTrack>,settings: MeloXAutoMixSettings,offset: Int,seed: Int,after: Long,
                     segments: (String)->SeamMap?, full: (String)->MeloXAutoMixTrackAnalysis?,
                     lyrics: (String)->List<LongRange>, log: (String)->Unit, constrained: Boolean=false, graphFile: java.io.File?=null): List<String> {
        val a=tracks.first()
        val context=currentCoroutineContext()
        val budget=when {
            constrained || a.end-after<30000 -> 12
            a.end-after<90000 -> 32
            else -> 64
        }
        val scores=tracks.drop(1).associate { context.ensureActive(); it.id to SmartQueuePlanner.predict(a,it,settings) }
        val pool=tracks.drop(1).sortedByDescending { scores.getValue(it.id).quality }.take(budget)
        val maps=mutableMapOf<String,SeamMap>()
        for (t in listOf(a)+pool) {
            currentCoroutineContext().ensureActive()
            segments(t.id)?.let { maps[t.id]=it }
        }
        val cues=mutableMapOf<String,List<SeamCue>>()
        val left=maps[a.id]
        if (left!=null) for (b in pool) {
            currentCoroutineContext().ensureActive()
            val right=maps[b.id] ?: continue
            val matches=SeamSearch.shortlist(left,right,after)
            if (matches.isNotEmpty()) cues[b.id]=matches
        }
        val refined=mutableMapOf<String,SeamDecision>()
        val out=if (cues.isEmpty()) null else full(a.id)
        if (out!=null) for ((id,options) in cues.entries.sortedByDescending { it.value.first().let { cue -> cue.score+.025*cue.harmonicSlices/5+.012*cue.pulse } }.take(budget/4)) {
            currentCoroutineContext().ensureActive()
            val next=full(id) ?: continue
            decision(settings,a.id,id,out,next,lyrics(a.id).mixWithin(out),lyrics(id).mixWithin(next),after,options)
                ?.let { refined[id]=it }
        }
        val graph=SeamGraph(graphFile)
        val stamps=maps.mapValues { SeamGraph.fingerprint(it.value) }
        var hits=0
        val path=SmartQueuePlanner.plan(a,pool,settings,offset,seed) { x,y ->
            context.ensureActive()
            val base=if (x.id==a.id) scores.getValue(y.id) else SmartQueuePlanner.predict(x,y,settings)
            val detailed=if (x.id==a.id) refined[y.id] else null
            val sourceMap=maps[x.id]; val destMap=maps[y.id]
            when {
                detailed!=null -> QueueFit(detailed.quality,detailed.plan.strategy,detailed.plan.durationMs)
                x.id==a.id && refined.isNotEmpty() -> base.copy(quality=-5.0)
                sourceMap==null || destMap==null -> base
                else -> {
                    val preview=if (x.id==a.id) cues[y.id]?.firstOrNull()?.score else {
                        hits++
                        graph.score(stamps.getValue(x.id),stamps.getValue(y.id)) {
                            hits--
                            SeamSearch.preview(sourceMap,destMap)?.score
                        }
                    }
                    base.copy(quality=if(preview==null) base.quality*.72 else .25*base.quality+.75*preview)
                }
            }
        }
        context.ensureActive()
        graph.flush()
        log("pool=${tracks.size} shortlist=${pool.size} maps=${maps.size} spectra=${maps.values.count { it.hasSpectrum }} edges=${graph.size} hits=$hits refinedLimit=${budget/4} viable=${refined.size} first=${refined[path.firstOrNull()]?.diagnostic}")
        return path
    }
}
