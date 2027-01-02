package com.lladlam.melox.playback

import java.nio.ByteBuffer
import kotlin.math.*

/** One writer (the deck's PCM processor). The consumer sees only a recent
 * post-EQ mean square. Do not retain buffers, allocate per frame, or touch the
 * reader position. Media3 can decode ahead, so this is not a speaker meter. */
internal class MixPcmMeter {
    private var sum = 0.0
    private var count = 0
    @Volatile private var power = 0.0
    @Volatile private var sequence = 0L
    private var seen = 0L
    private var receivedAt = -1L

    fun offer(buffer: ByteBuffer, sampleRate: Int, channels: Int) {
        if (channels <= 0 || sampleRate <= 0) return
        val end = buffer.limit() - 1
        var i = buffer.position()
        var total = 0.0
        while (i < end) {
            val sample = buffer.getShort(i).toDouble()
            total += sample * sample
            i += 2
        }
        count += (i - buffer.position()) / 2
        sum += total
        if (count >= max(1,sampleRate * channels / 25)) {
            power = sum / count / (32768.0 * 32768.0)
            sequence++
            count = 0
            sum = 0.0
        }
    }

    fun recent(now: Long): Double? {
        val current = sequence
        if (current != seen) {
            seen = current
            receivedAt = now
        }
        return if (receivedAt < 0 || now - receivedAt > 180) null else power
    }
}

/** Per-transition summaries. Eight buckets keep the history bounded irrespective of duration. */
internal class MixRunMeter {
    val clocks=SeamClockSamples()
    private val balance=SeamBalance()
    fun balance(now: Long,p: Double,g: MeloXAutoMixEnvelope.Gains)=
        balance.apply(now,p,g,old.recent(now),fresh.recent(now))
    val old = MixPcmMeter()
    val fresh = MixPcmMeter()
    private val weight = LongArray(8)
    private val left = DoubleArray(8)
    private val right = DoubleArray(8)
    private var previous = MeloXAutoMixEnvelope.Gains(1f,0f)
    private var lastAt = -1L
    private var largestStep = 0f
    private var shared = 0L
    private var firstShared = -1L
    private var covered = 0L
    private var quiet = 0L
    private var quietRun = 0L
    private var interrupted = false
    private var firstDecoded = -1L
    private var startAt = -1L
    val cleanClock get() = !interrupted && underruns==0 && maxTick<140 && maxHold<300 && firstDecoded>=0 && covered>2000
    private var underruns = 0
    private var maxFeedGap = 0L
    private var maxTick = 0L
    private var lastPosition = -1L
    private var hold = 0L
    private var maxHold = 0L

    fun underrun(gap: Long) {
        underruns++
        maxFeedGap = max(maxFeedGap,gap)
    }

    fun discontinuity() {
        interrupted = true
        balance.reset()
        lastAt = -1
        lastPosition = -1
        quietRun = 0
        hold = 0
    }

    fun update(now: Long, position: Long, progress: Double, gains: MeloXAutoMixEnvelope.Gains) {
        largestStep = maxOf(largestStep, abs(gains.outgoing-previous.outgoing), abs(gains.incoming-previous.incoming))
        previous = gains
        val dt = if (lastAt < 0) 0L else now-lastAt
        lastAt = now
        maxTick = max(maxTick, dt)
        hold = if (lastPosition == position) hold + dt else 0
        maxHold = max(maxHold,hold)
        lastPosition = position
        val a = old.recent(now)
        val b = fresh.recent(now)
        if (startAt<0) startAt=now
        if (firstDecoded<0 && b!=null && b>1e-7) firstDecoded=now-startAt
        if (a == null || b == null || dt !in 1L..150L) {
            quietRun = 0
            return
        }
        val l = a*gains.outgoing*gains.outgoing
        val r = b*gains.incoming*gains.incoming
        val bin = (progress * 8).toInt().coerceIn(0,7)
        weight[bin] += dt
        left[bin] += dt*l
        right[bin] += dt*r
        covered += dt
        if (sharedPower(a,b,l,r)) {
            shared += dt
            if (firstShared < 0) firstShared = position
        }
        quietRun = if (l+r < 1e-6) quietRun + dt else 0L
        quiet = max(quiet,quietRun)
    }

    fun summary(expected: Long): String {
        fun db(total: Double, ms: Long) = (10*log10(max(1e-10,total/ms))).roundToInt()
        val bands = weight.indices.joinToString(",") { i ->
            val t = weight[i]
            if (t == 0L) "na" else "${db(left[i],t)}/${db(right[i],t)}"
        }
        return "expectedSharedMs=$expected pcmProxyMs=$shared pcmCoverageMs=$covered firstPcmMs=$firstShared decodedInMs=$firstDecoded maxTrimDb100=${balance.peak} " +
            "pcmQuietRunMs=$quiet levelDbFS=$bands maxGainStep10000=${(largestStep*10000).roundToInt()} " +
            "underruns=$underruns maxFeedMs=$maxFeedGap maxTickMs=$maxTick clockHoldMs=$maxHold"
    }
}

/** Estimate decoder startup, not speaker latency. Never seek or correct a running handoff. */
internal class SeamStartup {
    private class History {
        var lead=0L
        var last=Long.MIN_VALUE
        var matches=0
    }
    private val estimates=mutableMapOf<Int,History>()
    fun lead(route: Int)=estimates[route]?.lead ?: 0L
    fun observe(route: Int, early: Long, residual: Long, clean: Boolean, middle: Long?=null) {
        val lag=early+residual
        if (!clean || route<0 || lag !in -30L..400L) return
        val state=estimates.getOrPut(route) { History() }
        val confirmed=middle!=null && abs(middle-residual)<=45L
        val target=if (confirmed) (lag+early+requireNotNull(middle))/2 else lag
        state.matches=when {
            !confirmed -> 0
            state.matches>0 && abs(state.last-target)<=40 -> state.matches+1
            else -> 1
        }
        state.last=target
        // A single late deadline must not trigger a long silent skip on the next song.
        val limit=if (state.matches>=3) 320L else 160L
        val delta=target.coerceIn(0L,limit)-state.lead
        state.lead+=if (abs(delta)<4) delta else delta.coerceIn(-100L,100L)*3/4
    }
}

internal class SeamClockSamples {
    private val values=LongArray(3)
    private var count=0
    fun sample(progress: Double, delta: Long) {
        if (count<3 && progress>=.22+.25*count && progress<.32+.25*count) values[count++]=delta
    }
    fun stable(): Long? {
        if (count!=3 || values.max()-values.min()>60L) return null
        return values.sum()-values.max()-values.min()
    }
}


// Same post-EQ reference in the planner and the dual-deck PCM proxy.
internal fun sharedPower(a: Double,b: Double,l: Double,r: Double,floor: Double=1e-6) =
    min(l,r)>max(floor,.018*max(a,b))

/** Recover only existing trim, never exceed unity combined power or amplify silence. */
internal class SeamBalance {
    private var at=-1L
    private var db=0.0
    var peak=0
        private set
    fun reset() { at=-1; db=0.0 }
    fun apply(now: Long,p: Double,g: MeloXAutoMixEnvelope.Gains,a: Double?,b: Double?): MeloXAutoMixEnvelope.Gains {
        val dt=if (at<0) 0L else (now-at).coerceIn(0,80)
        at=now
        val l=g.outgoing.toDouble(); val r=g.incoming.toDouble()
        val power=l*l+r*r
        if (p<=0 || p>=1 || power<=0) { db=0.0; return g }
        val room=(-10*log10(power)).coerceIn(0.0,.75)
        val target=if (a!=null && b!=null && a.isFinite() && b.isFinite() &&
            min(a,b)>1e-5 && max(a,b)<.35 && p in .12.. .85) {
            val ratio=(a*(1-p)+b*p)/(a*l*l+b*r*r)
            (10*log10(ratio)-.4).coerceIn(0.0,room)
        } else 0.0
        db+=(target-db)*(1-exp(-dt/350.0))
        db=minOf(db,room,(1-p)*6,p*6)
        if (db<.001) return g
        peak=max(peak,(db*100).roundToInt())
        val scale=10.0.pow(db/20)
        return MeloXAutoMixEnvelope.Gains((l*scale).toFloat(),(r*scale).toFloat())
    }
}
