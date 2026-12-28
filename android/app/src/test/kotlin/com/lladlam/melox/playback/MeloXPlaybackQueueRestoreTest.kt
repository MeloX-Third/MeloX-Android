package com.lladlam.melox.playback

import org.junit.Assert.assertEquals
import org.junit.Test
import org.json.JSONObject

class MeloXPlaybackQueueRestoreTest {
    @Test
    fun unusableQueueFieldsAreIgnoredBeforeRestoring() {
        val value = JSONObject("""{"uri":null,"id":" ","entryId":"null","valid":"melox://song/7"}""")
        for (key in listOf("absent", "uri", "id", "entryId")) assertEquals(null, value.savedQueueField(key))
        assertEquals("melox://song/7", value.savedQueueField("valid"))
    }

    @Test
    fun roundTripKeepsSongFlagsButNotARemovedPlaylist() {
        val value = JSONObject("""{"origin":"base","id":"123"}""")
        val flags = SavedQueueFlags(heartMode = true, favorite = true, playlistId = 9_876_543_210L)
        flags.writeTo(value)
        val restored = JSONObject(value.toString())
        assertEquals(flags, restored.savedQueueFlags(setOf("1")))
        assertEquals(flags.copy(playlistId = null), restored.savedQueueFlags(setOf("9876543210")))
    }

    @Test
    fun legacyManualAndProviderSongsCannotInheritPlaylistMembership() {
        assertEquals(SavedQueueFlags(false, false, null), JSONObject().savedQueueFlags(emptySet()))
        val value = JSONObject("""{"id":"1","origin":"manual","playlistId":7}""")
        assertEquals(null, value.savedQueueFlags(emptySet()).playlistId)
        value.put("origin", "base").put("source", "qq")
        assertEquals(null, value.savedQueueFlags(emptySet()).playlistId)
        value.remove("source")
        for (invalid in listOf("0", "-1", "null", "7.5")) {
            assertEquals(null, value.put("playlistId", invalid).savedQueueFlags(emptySet()).playlistId)
        }
    }

    @Test
    fun insertionsPreserveTheRestoredCurrentItemAndFutureQueue() {
        val queue = mutableListOf("past", "current", "manual1", "future")
        fun insert(song: String, next: Boolean) {
            val index = manualInsertionIndex(queue.size, 1, next) { queue[it].startsWith("manual") }
            queue.add(index, song)
        }
        insert("manual2", next = false)
        insert("manual0", next = true)
        assertEquals(listOf("past", "current", "manual0", "manual1", "manual2", "future"), queue)
        assertEquals(0, manualInsertionIndex(0, -1, false) { error("no entries") })
    }

    @Test
    fun lateCloudAndControllerResultsCannotReplaceANewerQueue() {
        val requests = QueueRequests()
        val cloud = requests.begin()
        val provider = requests.begin()
        assertEquals(false, requests.current(cloud))
        assertEquals(true, requests.current(provider))
        requests.begin() // manual insertion
        assertEquals(false, requests.current(provider))
    }

    private val entries = listOf(
        SavedQueueEntry(0, "a", "first-a"),
        SavedQueueEntry(2, "b", "first-b"),
        SavedQueueEntry(3, "a", "second-a"),
    )

    @Test
    fun savedEntryWinsOverAnOldIndexAndKeepsPosition() {
        assertEquals(2 to 4200L, selectSavedQueueEntry(entries, 0, "a", "second-a", 4200L))
    }

    @Test
    fun legacySnapshotPrefersTheIndexedCopyOfTheSong() {
        assertEquals(2 to 4200L, selectSavedQueueEntry(entries, 3, "a", null, 4200L))
    }

    @Test
    fun missingSongStartsTheNextUsableEntryFromTheBeginning() {
        assertEquals(1 to 0L, selectSavedQueueEntry(entries, 1, "missing", null, 4200L))
    }
}
