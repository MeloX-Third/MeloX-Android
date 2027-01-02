package com.lladlam.melox.usb

/** Stereo PCM alternate setting. UAC2 rates are verified on its clock source at open. */
internal data class UsbAudioStream(
    val interfaceNumber: Int,
    val alternate: Int,
    val endpoint: Int,
    val maxPacketSize: Int,
    val interval: Int,
    val bytesPerSample: Int,
    val bitResolution: Int,
    val rates: List<Int>,
    val rateRange: IntRange?,
    val frequencyControl: Boolean,
    val clock: UsbClock? = null,
    val feedback: Int = 0,
    val feedbackBytes: Int = 0,
) {
    fun supports(rate: Int): Boolean = rate in rates || rateRange?.contains(rate) == true

    fun packetsPerSecond(speed: Int): Int? = when (speed) {
        // The existing full-speed profile uses one transaction per millisecond.
        2 -> if (interval == 1 && maxPacketSize <= 1023) 1000 else null
        // High-speed ISO bInterval is an exponent in 125 µs microframes.
        3 -> if (interval in 1..4 && maxPacketSize <= 1024) 8000 shr (interval - 1) else null
        else -> null
    }

    fun canPlay(rate: Int, speed: Int): Boolean {
        val packets = packetsPerSecond(speed) ?: return false
        return rate in 1..192_000 && (clock != null || supports(rate)) &&
            ((rate.toLong() + packets - 1) / packets) * bytesPerSample * 2 <= maxPacketSize
    }
}

internal data class UsbClock(val control: Int, val id: Int, val writable: Boolean)

internal object UsbAudioDescriptors {
    fun parse(raw: ByteArray): List<UsbAudioStream> {
        fun u(at: Int) = raw[at].toInt() and 255
        fun triple(at: Int) = u(at) or (u(at + 1) shl 8) or (u(at + 2) shl 16)
        val result = mutableListOf<UsbAudioStream>()
        var number = -1; var alt = 0; var streaming = false
        var pcm = false; var format = false; var endpoint = 0; var maxPacket = 0
        var interval = 0; var bytesPerSample = 0; var bitResolution = 0; var dataEndpoint = false
        var rates = emptyList<Int>(); var range: IntRange? = null; var frequencyControl = false
        var configurations = 0
        var uac2 = false; var ac = false; var terminal = 0
        val clocks = mutableMapOf<Int, UsbClock>()
        val terminals = mutableMapOf<Int, Int>()
        var async = false; var feedback = 0; var feedbackBytes = 0; var syncAddress = 0
        fun flush() {
            val clock = if (uac2) terminals[terminal]?.let(clocks::get) else null
            if (async && (feedback == 0 || syncAddress != 0 && syncAddress != feedback)) return
            if (streaming && pcm && format && alt > 0 && endpoint != 0 &&
                (if (uac2) clock != null else rates.isNotEmpty() || range != null)) {
                result += UsbAudioStream(number, alt, endpoint, maxPacket, interval, bytesPerSample, bitResolution,
                    rates, range, frequencyControl, clock, if (async) feedback else 0, if (async) feedbackBytes else 0)
            }
        }
        var at = 0
        while (at + 2 <= raw.size) {
            val length = u(at); val type = u(at + 1)
            if (length < 2 || at + length > raw.size) return emptyList()
            when (type) {
                2 -> { // Android's UsbDevice interfaces refer to the first configuration.
                    if (++configurations > 1) break
                }
                4 -> {
                    if (length < 9) return emptyList()
                    flush()
                    number = u(at + 2); alt = u(at + 3)
                    uac2 = u(at + 7) == 0x20
                    ac = u(at + 5) == 1 && u(at + 6) == 1 && uac2
                    if (ac) { clocks.clear(); terminals.clear() }
                    terminal = 0; async = false; feedback = 0; feedbackBytes = 0; syncAddress = 0
                    streaming = u(at + 5) == 1 && u(at + 6) == 2 && (uac2 || u(at + 7) == 0)
                    pcm = false; format = false; endpoint = 0; maxPacket = 0
                    interval = 0; bytesPerSample = 0; bitResolution = 0; dataEndpoint = false
                    rates = emptyList(); range = null; frequencyControl = false
                }
                0x24 -> if (ac && length >= 4) {
                    val id = u(at + 3)
                    when (u(at + 2)) {
                        0x0a -> if (length >= 8 && id != 0 && (u(at + 5) and 1) != 0) {
                            clocks[id] = UsbClock(number, id, u(at + 5) and 3 == 3)
                        }
                        // USB streaming input terminal, directly linked to a clock source.
                        2 -> if (length >= 17 && id != 0 && u(at + 4) == 1 && u(at + 5) == 1) terminals[id] = u(at + 7)
                    }
                } else if (streaming && uac2 && length >= 3) {
                    when (u(at + 2)) {
                        1 -> if (length >= 16) {
                            terminal = u(at + 3)
                            pcm = u(at + 5) == 1 && u(at + 6) == 1 && triple(at + 7) == 0 && u(at + 10) == 2
                        }
                        2 -> if (length >= 6) {
                            bytesPerSample = u(at + 4); bitResolution = u(at + 5)
                            format = u(at + 3) == 1 && bytesPerSample in 2..4 && bitResolution in 16..(bytesPerSample * 8)
                        }
                    }
                } else if (streaming && length >= 3) {
                    when (u(at + 2)) {
                        1 -> if (length >= 7) pcm = u(at + 5) == 1 && u(at + 6) == 0
                        2 -> if (length >= 8) {
                            bytesPerSample = u(at + 5); bitResolution = u(at + 6)
                            format = u(at + 3) == 1 && u(at + 4) == 2 &&
                                bytesPerSample in 2..4 && bitResolution in 16..(bytesPerSample * 8)
                            val count = u(at + 7)
                            if (count == 0) {
                                if (length < 14) return emptyList()
                                val low = triple(at + 8); val high = triple(at + 11)
                                if (low <= high && low > 0) range = low..high
                            } else {
                                if (length < 8 + count * 3) return emptyList()
                                rates = List(count) { triple(at + 8 + it * 3) }.filter { it > 0 }
                            }
                        }
                    }
                }
                5 -> if (streaming) {
                    if (length < 7) return emptyList()
                    val attributes = u(at + 3)
                    val sync = (attributes shr 2) and 3
                    dataEndpoint = false
                    val packet = u(at + 4) or (u(at + 5) shl 8)
                    val address = u(at + 2)
                    if (address in 0x81..0x8f && attributes and 0x3f == 0x11 && packet in 3..4 && u(at + 6) in 1..10) {
                        if (feedback != 0) return emptyList()
                        feedback = address; feedbackBytes = packet
                    }
                    if (address in 1..15 && attributes and 3 == 1 && sync in 1..3 &&
                        (attributes shr 4) and 3 == 0 && (sync == 1 || length < 9 || u(at + 8) == 0)) {
                        // High-bandwidth multi-transaction endpoints need a different scheduler.
                        if (packet in 1..1024 && endpoint == 0) {
                            async = sync == 1
                            syncAddress = if (length >= 9) u(at + 8) else 0
                            endpoint = address
                            maxPacket = packet; interval = u(at + 6); dataEndpoint = true
                        }
                    }
                }
                0x25 -> if (!uac2 && dataEndpoint && length >= 4 && u(at + 2) == 1) {
                    frequencyControl = u(at + 3) and 1 != 0
                }
            }
            at += length
        }
        flush()
        return result
    }
}
