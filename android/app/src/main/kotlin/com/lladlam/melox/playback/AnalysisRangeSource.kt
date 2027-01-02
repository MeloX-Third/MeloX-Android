package com.lladlam.melox.playback

import android.media.MediaDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.common.util.UnstableApi
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ensureActive

internal fun rangeTotal(header: String?,offset: Long): Long? {
    val match=Regex("bytes (\\d+)-(\\d+)/(\\d+)",RegexOption.IGNORE_CASE).matchEntire(header?.trim() ?: return null) ?: return null
    val start=match.groupValues[1].toLongOrNull() ?: return null
    val end=match.groupValues[2].toLongOrNull() ?: return null
    val total=match.groupValues[3].toLongOrNull() ?: return null
    return total.takeIf { start==offset && end in start until total && total in 1..536870912L }
}

/** Keep Media3 resolver, account guards and cache routing for every seek. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class AnalysisRangeSource(private val factory: DataSource.Factory, private val spec: DataSpec,
                                  private val context: CoroutineContext) : MediaDataSource() {
    private val block=ByteArray(128*1024)
    private var base=0L
    private var count=0
    private var total=-1L
    private var cursor=-1L
    private var opens=0
    private var stream: DataSource?=null
    private var closed=false
    private fun open(at: Long) {
        val old=stream; stream=null; old?.close()
        if (++opens>12) throw IOException("Too many media seeks")
        context.ensureActive()
        val next=factory.createDataSource()
        stream=next
        // Probe with a bounded request; later sequential reads reuse the connection.
        val length=if (total<0) block.size.toLong() else total-at
        next.open(spec.subrange(at,length))
        val header=next.responseHeaders.entries.firstOrNull { it.key.equals("Content-Range",true) }?.value?.firstOrNull()
        val size=rangeTotal(header,at) ?: throw IOException("Range unavailable")
        if (total>=0 && total!=size) throw IOException("Media length changed")
        total=size
        cursor=at
    }
    @Synchronized override fun getSize(): Long {
        if (closed) throw IOException("Closed")
        if (total<0) open(0)
        return total
    }
    @Synchronized override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size==0) return 0
        if (position<0 || position>=getSize()) return -1
        context.ensureActive()
        if (position<base || position>=base+count) {
            if (position!=cursor) open(position)
            var n=stream!!.read(block,0,block.size)
            if (n<=0) { open(position); n=stream!!.read(block,0,block.size) }
            if (n<=0) throw IOException("Short media range")
            base=position; count=n; cursor=base+n
        }
        val i=(position-base).toInt()
        val n=minOf(size,count-i)
        block.copyInto(buffer,offset,i,i+n)
        return n
    }
    @Synchronized override fun close() {
        closed=true
        val old=stream; stream=null; old?.close()
    }
}
