package com.lladlam.melox.playback

import java.io.File

/** Content-addressed directed preview scores only. Never cache lyric decisions or final cuts here. */
internal class SeamGraph(private val file: File?) {
    private val scores=object: LinkedHashMap<Pair<Long,Long>,Double>(256,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Long,Long>,Double>?)=size>4096
    }
    private var dirty=false
    init {
        file?.takeIf { it.isFile }?.let { source ->
            runCatching { AnalysisBinary.readEdges(source) }.getOrNull()?.let { scores.putAll(it) }
        }
    }
    fun score(from: Long,to: Long,compute: ()->Double?): Double? {
        val key=from to to
        scores[key]?.let { return it }
        val value=compute()?.takeIf { it.isFinite() } ?: return null
        scores[key]=value
        dirty=true
        return value
    }
    val size get()=scores.size
    fun flush() {
        val dest=file ?: return
        if (!dirty || dest.parentFile?.isDirectory!=true) return
        runCatching {
            val tmp=File.createTempFile("edges-",".part",dest.parentFile)
            try {
                AnalysisBinary.writeEdges(tmp,scores)
                check(tmp.renameTo(dest))
                dirty=false
            } finally { tmp.delete() }
        }
    }
    companion object {
        fun fingerprint(map: SeamMap): Long {
            var h=map.duration
            for (point in map.points) {
                h=h*1000003+point.copy(spectrum=null).hashCode()
                h=h*1000003+point.spectrum.contentHashCode()
            }
            return h
        }
    }
}
