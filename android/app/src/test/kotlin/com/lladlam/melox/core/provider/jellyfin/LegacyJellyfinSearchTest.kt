package com.lladlam.melox.core.provider.jellyfin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyJellyfinSearchTest {
    @Test fun matchesOnlyTheSameServerPathAndAccount() {
        val session = JellyfinSession("http://192.168.1.42:8096/media/", "fixture", "user1")
        assertTrue(LegacyJellyfinSearch.sameLibrary(session, "user1", "http://192.168.1.42:8096/media"))
        assertFalse(LegacyJellyfinSearch.sameLibrary(session, "user2", session.baseUrl))
        assertFalse(LegacyJellyfinSearch.sameLibrary(session, "user1", "http://192.168.1.42:8096/other"))
        assertFalse(LegacyJellyfinSearch.sameLibrary(session, "user1", "http://192.168.1.43:8096/media"))
        assertFalse(LegacyJellyfinSearch.sameLibrary(session.copy(accessToken = ""), "user1", session.baseUrl))
    }
}
