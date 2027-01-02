package com.lladlam.melox.usb

import org.junit.Assert.*
import org.junit.Test

class UsbAsyncTest {
    private fun bytes(vararg v: Int) = v.map(Int::toByte).toByteArray()
    private val control = bytes(9,4,0,0,0,1,1,32,0, 8,36,10,7,3,3,0,0,
        17,36,2,1,1,1,0,7,2,3,0,0,0,0,0,0,0)
    private val audio = bytes(9,4,1,1,2,1,2,32,0, 16,36,1,1,0,1,1,0,0,0,2,3,0,0,0,0,
        6,36,2,1,4,24, 7,5,1,5,56,0,1)
    private val feedback = bytes(7,5,129,17,4,0,4)

    @Test fun uac2RequiresMatchingClockAndExplicitFeedback() {
        val s = UsbAudioDescriptors.parse(control + audio + feedback).single()
        assertEquals(UsbClock(0,7,true), s.clock)
        assertEquals(129, s.feedback); assertEquals(4, s.feedbackBytes)
        assertTrue(s.canPlay(48000,3)); assertFalse(s.canPlay(96000,3))
        assertTrue(UsbAudioDescriptors.parse(audio + feedback).isEmpty())
        assertTrue(UsbAudioDescriptors.parse(control + audio).isEmpty())
        assertTrue(UsbAudioDescriptors.parse(control + audio + feedback.copyOf().apply { this[4] = 8 }).isEmpty())
    }
    @Test fun uac1FeedbackMustMatchSynchAddress() {
        val uac1 = bytes(9,4,2,1,2,1,2,0,0, 7,36,1,1,1,1,0, 11,36,2,1,2,2,16,1,128,187,0,
            9,5,2,5,196,0,1,0,129)
        assertEquals(129, UsbAudioDescriptors.parse(uac1 + feedback).single().feedback)
        assertTrue(UsbAudioDescriptors.parse(uac1 + feedback.copyOf().apply { this[2] = 130.toByte() }).isEmpty())
    }
    @Test fun clockReadbackRequiredAndReadOnlyClockNeverWritten() {
        var hz = bytes(68,172,0,0)
        val clock = UsbClock(1,7,true)
        assertFalse(clock.copy(writable = false).configure(48000) { type, _, data ->
            assertEquals(0xa1,type); hz.copyInto(data); 4
        })
        assertFalse(clock.configure(48000) { _, _, data -> hz.copyInto(data); 4 })
        assertTrue(clock.configure(48000) { type, index, data ->
            assertEquals(0x701,index)
            if (type == 0x21) hz = data.clone() else hz.copyInto(data)
            4
        })
        assertArrayEquals(bytes(128,187,0,0),hz)
    }
}
