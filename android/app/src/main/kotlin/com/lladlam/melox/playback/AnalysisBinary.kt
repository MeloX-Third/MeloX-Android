package com.lladlam.melox.playback

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream
import java.util.zip.CRC32

/** Big-endian v1: no floating point quantization. The last word covers the preceding bytes. */
internal object AnalysisBinary {
    private const val DATA = 0x4d584101
    private const val SEGMENTS = 0x4d585301
    private const val INDEX = 0x4d584901

    private fun write(file: File, magic: Int, body: DataOutputStream.() -> Unit) {
        val crc = CRC32()
        DataOutputStream(CheckedOutputStream(file.outputStream().buffered(65536), crc)).use {
            it.writeInt(magic)
            it.body()
            it.writeInt(crc.value.toInt())
        }
    }

    private fun <T> read(file: File, magic: Int, body: DataInputStream.() -> T): T {
        val crc = CRC32()
        return DataInputStream(CheckedInputStream(file.inputStream().buffered(), crc)).use {
            require(it.readInt() == magic)
            val value = it.body()
            val expected = crc.value.toInt()
            require(it.readInt() == expected && it.read() == -1)
            value
        }
    }

    // Increment magic when the preview scoring formula changes.
    private const val EDGES=0x4d584501
    fun writeEdges(file: File, entries: Map<Pair<Long,Long>,Double>)=write(file,EDGES) {
        require(entries.size<=4096)
        writeInt(entries.size)
        entries.forEach { (key,value) -> writeLong(key.first); writeLong(key.second); writeDouble(value) }
    }
    fun readEdges(file: File)=read(file,EDGES) {
        val n=readInt().also { require(it in 0..4096) }
        val entries=LinkedHashMap<Pair<Long,Long>,Double>(n)
        repeat(n) { entries[readLong() to readLong()]=readDouble().also { require(it.isFinite()) } }
        entries
    }

    fun writeTrack(file: File, a: MeloXAutoMixTrackAnalysis) = write(file, DATA) {
        writeDouble(a.bpm); writeDouble(a.confidence)
        writeLong(a.firstAudibleMs); writeLong(a.lastAudibleMs); writeLong(a.durationMs)
        writeLong(a.silentLeadMs); writeInt(a.tonalKey ?: -1)
        for (array in listOf(a.beatTimesMs, a.downbeatTimesMs, a.phraseBoundariesMs)) {
            writeInt(array.size); array.forEach(::writeLong)
        }
        writeInt(a.blockPowers.size); a.blockPowers.forEach(::writeFloat)
        writeInt(a.frames.size)
        for (f in a.frames) {
            writeLong(f.timeMs); writeFloat(f.energy); writeFloat(f.lowRatio); writeFloat(f.midRatio)
            writeFloat(f.highRatio); writeFloat(f.novelty); writeFloat(f.onset); writeFloat(f.loudnessDb)
        }
        if (a.localSpectrum.isNotEmpty()) {
            writeInt(a.localSpectrum.size)
            for (row in a.localSpectrum) { require(row.size==19); row.forEach(::writeFloat) }
        }
    }

    fun readTrack(file: File) = read(file, DATA) {
        fun count(stride: Int) = readInt().also { require(it in 0..1_500_000 && it <= available()/stride) }
        fun times() = LongArray(count(8)) { readLong() }
        val bpm = readDouble(); val confidence = readDouble()
        val first = readLong(); val last = readLong(); val duration = readLong()
        val silent = readLong(); val key = readInt().takeIf { it in 0..23 }
        val beats = times(); val downbeats = times(); val phrases = times()
        val powers = FloatArray(count(4)) { readFloat() }
        val frames = List(count(36)) {
            MeloXAutoMixFrame(readLong(),readFloat(),readFloat(),readFloat(),readFloat(),readFloat(),readFloat(),readFloat())
        }
        // Original records end at the checksum. Extended records retain full precision.
        val local = if (available()<=4) emptyList() else List(count(76)) { FloatArray(19) { readFloat() } }
        MeloXAutoMixTrackAnalysis(bpm,confidence,first,last,beats,downbeats,phrases,frames,duration,powers,silent,key,local)
    }

    // One tiny independently replaceable record per key, never rewrite a global playlist index.
    fun writeIndex(file: File, data: File, track: QueueTrack) = write(file, INDEX) {
        writeLong(data.length()); writeLong(data.lastModified())
        writeDouble(track.bpm); writeDouble(track.confidence); writeDouble(track.energy)
        writeInt(track.key ?: -1); writeLong(track.start); writeLong(track.end)
        for (edge in listOf(track.head,track.tail)) {
            writeDouble(edge.energy); writeDouble(edge.low); writeDouble(edge.mid); writeDouble(edge.high)
            writeDouble(edge.pulse); writeDouble(edge.slope); writeBoolean(edge.phrase)
        }
    }

    fun readIndex(file: File, data: File, id: String) = read(file, INDEX) {
        require(data.isFile && readLong() == data.length() && readLong() == data.lastModified())
        val bpm = readDouble(); val confidence = readDouble(); val energy = readDouble()
        val key = readInt().takeIf { it in 0..23 }; val start = readLong(); val end = readLong()
        fun edge() = QueueEdge(readDouble(),readDouble(),readDouble(),readDouble(),readDouble(),readDouble(),readBoolean())
        QueueTrack(id,bpm,confidence,energy,edge(),edge(),key,start,end)
    }

    fun writeSegments(file: File, data: File, map: SeamMap) = write(file,SEGMENTS) {
        writeLong(data.length()); writeLong(data.lastModified()); writeLong(map.duration)
        writeInt(map.points.size)
        for (p in map.points) {
            writeLong(p.ms); writeFloat(p.energy); writeFloat(p.db); writeFloat(p.low); writeFloat(p.mid)
            writeFloat(p.high); writeFloat(p.pulse); writeFloat(p.bpm); writeFloat(p.change); writeFloat(p.voice)
            writeByte(p.anchor); writeBoolean(p.spectrum!=null)
            p.spectrum?.forEach { writeShort((it*2048).toInt().coerceIn(-32768,32767)) }
        }
    }

    fun readSegments(file: File, data: File) = read(file,SEGMENTS) {
        require(data.isFile && readLong()==data.length() && readLong()==data.lastModified())
        val duration = readLong()
        val size = readInt().also { require(it in 1..124) }
        SeamMap(duration,List(size) {
            SeamPoint(readLong(),readFloat(),readFloat(),readFloat(),readFloat(),readFloat(),readFloat(),
                readFloat(),readFloat(),readFloat(),readUnsignedByte(),
                if (readBoolean()) FloatArray(19) { readShort()/2048f } else null)
        })
    }
}
