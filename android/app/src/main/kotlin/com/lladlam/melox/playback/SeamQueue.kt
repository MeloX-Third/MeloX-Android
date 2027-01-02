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
                 cues: List<SeamCue>?=null): SeamDecision? {
        val key=Key(source,target,settings,stamp(a),stamp(b),outLines.hashCode(),inLines.hashCode())
        synchronized(plans) { plans[key] }?.takeIf { it.plan.outgoingStartMs>=after }?.let { return it.copy(diagnostic="cache=hit ${it.diagnostic}") }
        val extra=if (outLines.isEmpty() && inLines.isEmpty()) emptyList() else
            SeamSearch.vocalCues(a.seamMap(),b.seamMap(),after,outLines,inLines)
        val result=SeamPlanner.choose(settings,a,b,outLines,inLines,after,cues,extra) ?: return null
        synchronized(plans) { plans[key]=result }
        return result
    }

    suspend fun path(tracks: List<QueueTrack>,settings: MeloXAutoMixSettings,offset: Int,seed: Int,after: Long,
                     segments: (String)->SeamMap?, full: (String)->MeloXAutoMixTrackAnalysis?,
                     lyrics: (String)->List<LongRange>, log: (String)->Unit): List<String> {
        val a=tracks.first()
        val pool=tracks.drop(1).sortedByDescending { SmartQueuePlanner.predict(a,it,settings).quality }.take(10)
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
        if (out!=null) for ((id,options) in cues.entries.sortedByDescending { it.value.first().score }.take(3)) {
            currentCoroutineContext().ensureActive()
            val next=full(id) ?: continue
            decision(settings,a.id,id,out,next,lyrics(a.id).mixWithin(out),lyrics(id).mixWithin(next),after,options)
                ?.let { refined[id]=it }
        }
        val path=SmartQueuePlanner.plan(a,pool,settings,offset,seed) { x,y ->
            val base=SmartQueuePlanner.predict(x,y,settings)
            val detailed=if (x.id==a.id) refined[y.id] else null
            val sourceMap=maps[x.id]; val destMap=maps[y.id]
            when {
                detailed!=null -> QueueFit(detailed.quality,detailed.plan.strategy,detailed.plan.durationMs)
                x.id==a.id && refined.isNotEmpty() -> base.copy(quality=-5.0)
                sourceMap==null || destMap==null -> base
                else -> {
                    val cue=if (x.id==a.id) cues[y.id]?.firstOrNull()
                        else SeamSearch.shortlist(sourceMap,destMap).firstOrNull()
                    base.copy(quality=if(cue==null) base.quality*.72 else .25*base.quality+.75*cue.score)
                }
            }
        }
        log("pool=${tracks.size} shortlist=${pool.size} maps=${maps.size} viable=${refined.size} first=${refined[path.firstOrNull()]?.diagnostic}")
        return path
    }
}
