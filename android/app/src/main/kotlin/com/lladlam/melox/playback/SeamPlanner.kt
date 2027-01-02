package com.lladlam.melox.playback

import kotlin.math.*

internal data class SeamDecision(val plan: MeloXAutoMixPlan, val quality: Double, val diagnostic: String)

internal object SeamPlanner {
    // A word gap inside a sung line is not a safe cut. Leave a small breath on both sides.
    internal fun cutAllowed(ms: Long, lines: List<LongRange>): Boolean {
        if (ms==0L) return true
        val before=lines.lastOrNull { it.first<=ms }
        val after=lines.firstOrNull { it.first>ms }
        return (before==null || ms-before.last>=200) && (after==null || after.first-ms>=160) &&
            (before==null || after==null || after.first-before.last>=650)
    }

    private fun error(grid: LongArray, at: Long): Long {
        val i=grid.binarySearch(at)
        if(i>=0) return 0
        return min(grid.getOrNull(-i-1)?.minus(at) ?: 500L, grid.getOrNull(-i-2)?.let { at-it } ?: 500L)
    }

    internal fun commonShift(ratio: Double, cap: Double): Double {
        val shift=(ratio-1)/(ratio+1)
        return if (abs(shift)<=min(.03,cap)) shift else 0.0
    }

    private fun phase(out: MeloXAutoMixTrackAnalysis, next: MeloXAutoMixTrackAnalysis,
                      start: Long, entry: Long, span: Long, oldRate: Float, newRate: Float): Double? {
        val grid=next.beatTimesMs
        if (grid.size<3 || out.beatTimesMs.size<3) return null
        var index=grid.binarySearch(entry).let { if(it<0) -it-1 else it }
        var sum=0.0; var count=0
        var even=0.0; var odd=0.0; var nEven=0; var nOdd=0
        val until=entry+MeloXAutoMixEnvelope.contentDuration(span,newRate,1f,common=true)
        while(index<grid.size && grid[index]<until) {
            val time=grid[index++]
            val progress=MeloXAutoMixEnvelope.progress(time-entry,span,newRate,1f,common=true)
            if (progress !in 0.15..0.85) continue
            val x=start+MeloXAutoMixEnvelope.contentDuration(span,1f,oldRate,progress,common=true).roundToLong()
            val err=min(180L,error(out.beatTimesMs,x))
            if (index%2==0) { even+=err; nEven++ } else { odd+=err; nOdd++ }
            sum+=err; count++
        }
        if (next.bpm>out.bpm*1.7 && nEven>=3 && nOdd>=3) return min(even/nEven,odd/nOdd)
        return if(count>=3) sum/count else null
    }

    fun choose(settings: MeloXAutoMixSettings, out: MeloXAutoMixTrackAnalysis, next: MeloXAutoMixTrackAnalysis,
               outLines: List<LongRange>, inLines: List<LongRange>, after: Long=0,
               cues: List<SeamCue>?=null, extra: List<SeamCue> = emptyList(), report: (String)->Unit = {}): SeamDecision? {
        if (!settings.seamless || out.frames.isEmpty() || next.frames.isEmpty()) return null
        val ranked=cues ?: SeamSearch.shortlist(out.seamMap(),next.seamMap(),after)
        val continuity=MixContinuity(out,next)
        val earliest=max(after,SeamSearch.earliest(out.durationMs))
        val last=out.durationMs-MeloXAutoMixPlanner.HANDOFF_GUARD_MS
        var winner: SeamDecision?=null
        var tested=0; var rejected=0
        val reasons=mutableMapOf<String,Int>()
        fun reject(key: String) { reasons[key]=(reasons[key] ?: 0)+1 }
        for (cue in (ranked.take(16)+extra).distinct()) {
            val initial=cue.entry
            if (initial !in 0..SeamSearch.latestEntry(next.durationMs)) continue
            val reliable=min(out.confidence,next.confidence)>=settings.minimumConfidence && cue.pulse>.30
            val cap=min(.03,settings.maxTempoAdjustment)
            val correction=if (settings.tempoMatching && reliable && cue.span>=6000)
                commonShift(cue.ratio,cap) else 0.0
            for (shift in listOf(0.0,correction).distinct()) {
                val oldRate=(1-shift).toFloat(); val newRate=(1+shift).toFloat()
                val span=min(cue.span,((last-cue.start)/(.1+.9*oldRate)).toLong())
                if (span !in 1500L..32000L) continue
                val incomingLength=MeloXAutoMixEnvelope.contentDuration(span,newRate,1f,common=true)
                fun safe(ms: Long)=ms in 0..SeamSearch.latestEntry(next.durationMs) &&
                    ms+incomingLength<=next.durationMs-500 && cutAllowed(ms,inLines)
                if (!safe(initial)) { reject("entry"); continue }
                val offsets=if(reliable) -120L..120L step 20 else -40L..40L step 20
                val choice=offsets.mapNotNull { delta ->
                    val start=cue.start+delta
                    val end=start+MeloXAutoMixEnvelope.contentDuration(span,1f,oldRate,common=true).toLong()
                    if(start<earliest || end>last || !cutAllowed(end,outLines)) return@mapNotNull null
                    val drift=if(reliable) phase(out,next,start,initial,span,oldRate,newRate) else null
                    Triple(start,end,drift)
                }.minByOrNull { (start,_,drift) -> (drift ?: 0.0)+abs(start-cue.start)*.015 }
                if (choice==null) { reject("exit"); continue }
                val (start,end,initialDrift)=choice
                var entry=initial
                var drift=initialDrift
                if (initialDrift!=null && initialDrift>10) for (delta in -100L..100L step 20) {
                    if (delta==0L || !safe(initial+delta)) continue
                    val error=phase(out,next,start,initial+delta,span,oldRate,newRate) ?: continue
                    if (error+abs(delta)*.015 < (drift ?: initialDrift)) { drift=error; entry=initial+delta }
                }
                if (shift!=0.0 && (drift==null || drift>35)) { reject("tempo"); continue }
                val incoming=inLines.filter { it.first>=entry }
                if (cue.pulse>.60 && drift!=null && drift>65) { reject("drift"); continue }
                val outgoing=outLines.filter { it.last<=end }
                val voices=MixVoices(out,next,outgoing,incoming,settings.fadeCurve)
                fun clock(delta: Long, from: Float,to: Float): Long = when {
                    delta<0 -> -1
                    delta>MeloXAutoMixEnvelope.contentDuration(span,from,to,common=true) -> span+1
                    else -> (span*MeloXAutoMixEnvelope.progress(delta,span,from,to,common=true)).roundToLong()
                }
                val first=incoming.firstOrNull()?.let { clock(it.first-entry,newRate,1f) }
                val tail=outgoing.lastOrNull()?.let { clock(it.last-start,1f,oldRate) }
                val x=start+MeloXAutoMixEnvelope.contentDuration(span,1f,oldRate,.5,common=true).toLong()
                val y=entry+MeloXAutoMixEnvelope.contentDuration(span,newRate,1f,.5,common=true).toLong()
                val base=AutoMixProfile.forPair(out,next,x,y,first!=null && first<=3000)
                fun energy(t: MeloXAutoMixTrackAnalysis,ms: Long)=t.frameAt(ms)?.energy?.toDouble() ?: 0.0
                val drop=energy(out,start)-energy(out,end)
                val rise=energy(next,entry+span)-energy(next,entry)
                val off=(drift?.div(125.0) ?: 1.0).coerceIn(0.0,1.0)
                val beat=if (reliable && drift!=null && drift<=30) cue.pulse else 0.0
                val options=mixChoices(base,span,tail,first,drop,rise,beat,off,off,cue.phrase)
                for (option in options) {
                    tested++
                    val anchor=out.downbeatTimesMs.filter { it in start+span*3/10..start+span*7/10 }.minByOrNull { abs(it-x) }
                    val swap=if (beat>.38 && anchor!=null && base.bass>.30)
                        clock(anchor-start,1f,oldRate).toDouble()/span else null
                    val profile=option.profile.protected().copy(bassSwap=swap,highCenter=.32,commonTempo=shift!=0.0)
                    val risk=voices.risk(start,entry,span,oldRate,newRate,profile)
                    val edge=voices.edges(start,entry,span,oldRate,newRate,profile)
                    val q=continuity.evaluate(start,entry,span,oldRate,newRate,profile,settings.fadeCurve,seamless=true)
                    val veto=risk.veto(span) ?: q.reject(span,edge,risk.supportedMs>120)
                    if (veto!=null ||
                        q.hole>400 || q.dip>7 || q.overlap<min(700L,span/4) || risk.exposedMs>600) {
                        reject(veto ?: if (risk.exposedMs>600) "voice" else "continuity"); rejected++; continue
                    }
                    val support=.025*cue.harmonicSlices/5 + .015*beat
                    val score=cue.score+support-.32*(q.cost+edge.penalty+risk.cost+option.penalty+q.blendCost(span,risk))-
                        .035*max(0.0,q.dip-3)-.09*cue.pulse*off-.8*abs(shift)-.05*abs(span-16000)/16000
                    if (!score.isFinite() || score<.42) { reject("score"); continue }
                    if (score<=(winner?.quality ?: 0.0)) continue
                    val phaseEvidence=when {
                        min(out.confidence,next.confidence)<settings.minimumConfidence -> "confidence"
                        cue.pulse<=.30 -> "pulse"
                        drift==null -> "grid"
                        else -> "measured"
                    }
                    val plan=MeloXAutoMixPlan(span,entry,outgoingStartMs=start,
                        outgoingEndOffsetMs=last-end,outgoingEndRate=oldRate,incomingStartRate=newRate,
                        usedSmartAnalysis=true,profile=profile,analysisMode="seamless",strategy=option.strategy,
                        estimatedOverlapMs=q.overlap)
                    winner=SeamDecision(plan,score,"start=$start end=$end entry=$entry duration=$span strategy=${option.strategy} "+
                        "driftMs=$drift phase=$phaseEvidence color=${cue.color} harmony=${cue.harmony} harmonicSlices=${cue.harmonicSlices}/5 pulse=${cue.pulse} ratio=${cue.ratio} swap=$swap exposedMs=${risk.exposedMs} $q")
                }
            }
        }
        val stats="cues=${ranked.size} breaths=${extra.size} tested=$tested veto=$rejected reasons=$reasons"
        if (winner==null) report(stats)
        return winner?.let { it.copy(diagnostic="$stats score=${it.quality} ${it.diagnostic}") }
    }
}
