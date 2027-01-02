package com.lladlam.melox.playback

import org.junit.Assert.*
import org.junit.Test

class SmartQueuePlannerTest {
    private val edge = QueueEdge(.6,.35,.45,.2,.9,0.0,true)
    private fun track(id: String, energy: Double = .5) = QueueTrack(id,120.0,.95,energy,edge,edge,0,0,180000)
    private val settings = MeloXAutoMixSettings()

    @Test fun beamAvoidsGreedyDeadEnd() {
        val scores = mapOf("AB" to .98,"AC" to .91,"CB" to .89,"BD" to .93)
        val result = SmartQueuePlanner.plan(track("A"),listOf(track("B"),track("C"),track("D")),settings,0,1) { a,b ->
            QueueFit(scores[a.id+b.id] ?: .25,AutoMixStrategy.Energy,10000)
        }
        assertEquals(listOf("C","B","D"),result)
    }

    @Test fun noTempoCutoffAndTimingProtectsSinging() {
        val a = track("a").copy(outro=900)
        val b = track("b").copy(bpm=92.0,intro=1000)
        val fit = SmartQueuePlanner.predict(a,b,settings)
        assertTrue(fit.quality > .28)
        assertTrue(fit.span <= 1900)
        assertTrue(SmartQueuePlanner.predict(a,b.copy(intro=18000),settings).span > fit.span)
    }

    @Test fun fourDistinctFutureSongsAndStableSeed() {
        val a = track("a")
        val pool = listOf(a,a)+(1..10).flatMap { listOf(track("$it"),track("$it")) }
        for (style in QueueStyle.entries) {
            fun path() = SmartQueuePlanner.plan(a,pool,settings.copy(queueStyle=style),2,99)
            assertEquals(4,path().distinct().size)
            assertFalse("a" in path())
            assertEquals(path(),path())
        }
    }

    @Test fun energyDirection() {
        fun first(style: QueueStyle) = SmartQueuePlanner.plan(track("a"),listOf(track("low",.40),track("high",.6)),
            settings.copy(queueStyle=style),0,1).first()
        assertEquals("low",first(QueueStyle.Fall))
        assertEquals("high",first(QueueStyle.Rise))
    }

    @Test fun keyDetectionAbstainsOnFlatChroma() {
        assertNull(estimateQueueKey(DoubleArray(12) { 1.0 }))
        assertEquals(0,estimateQueueKey(doubleArrayOf(6.35,2.23,3.48,2.33,4.38,4.09,2.52,5.19,2.39,3.66,2.29,2.88)))
    }
}
