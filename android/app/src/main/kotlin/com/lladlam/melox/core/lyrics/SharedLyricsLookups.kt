package com.lladlam.melox.core.lyrics

import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import org.json.JSONObject

/** One bounded HTTP call per exact lookup. A player leaving the screen cancels only its wait. */
internal class SharedLyricsLookups(
    private val scope: CoroutineScope,
    private val misses: MutableMap<String, Long>,
    private val persist: (String, Long?) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val active = mutableMapOf<String, Deferred<String?>>()

    suspend fun lookup(url: String, fetch: suspend () -> Reply): String? {
        val key = digest(url)
        val task = synchronized(this) {
            val at = misses[key]
            if (at != null) {
                if (now() - at in 0 until TTL) return null
                remove(key)
            }
            active[key]?.takeUnless { it.isCompleted } ?: start(key, fetch)
        }
        return task.await()
    }

    private fun start(key: String, fetch: suspend () -> Reply): Deferred<String?> {
        lateinit var task: Deferred<String?>
        task = scope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val reply = fetch()
            if (reply.isMiss()) synchronized(this@SharedLyricsLookups) {
                // An upload may have invalidated this request while HTTP was in flight.
                if (active[key] === task) {
                    while (misses.size >= MAX) remove(misses.minBy { it.value }.key)
                    val timestamp = now()
                    misses[key] = timestamp
                    persist(key, timestamp)
                }
            }
            reply.body.takeIf { reply.code in 200..299 }
        }
        active[key] = task
        task.invokeOnCompletion {
            synchronized(this) { if (active[key] === task) active.remove(key) }
        }
        task.start()
        return task
    }

    @Synchronized
    fun invalidate(url: String) {
        val key = digest(url)
        active.remove(key)
        remove(key)
    }

    private fun remove(key: String) {
        if (misses.remove(key) != null) persist(key, null)
    }

    data class Reply(val code: Int, val body: String?) {
        fun isMiss(): Boolean = code == 404 && body != null && runCatching {
            val json = JSONObject(body)
            json.opt("ok") == false && json.optString("error") == "not_found"
        }.getOrDefault(false)
    }

    companion object {
        const val TTL = 24L * 60 * 60 * 1000
        const val MAX = 512
        private fun digest(url: String) = MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
