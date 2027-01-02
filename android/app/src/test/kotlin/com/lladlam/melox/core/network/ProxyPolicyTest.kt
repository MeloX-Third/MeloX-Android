package com.lladlam.melox.core.network

import org.junit.Assert.*
import org.junit.Test

class ProxyPolicyTest {
    @Test fun defaultFollowsSystemAndDirectOverridesSavedServer() {
        assertTrue(ProxyPolicy().routed("music.163.com"))
        assertFalse(ProxyPolicy().pinProcess)
        val direct = ProxyPolicy(ProxyScope.Direct, ProxyLine.SOCKS5, "localhost", 1080)
        assertTrue(direct.pinProcess)
        assertFalse(direct.custom)
        assertFalse(direct.routed("accounts.spotify.com"))
    }
    @Test fun splitCoversCdnAndRespectsDnsBoundaries() {
        val split = ProxyPolicy(ProxyScope.MusicOnly)
        for (name in listOf("music.youtube.com", "YOUTUBE.COM.", "r1.googlevideo.com", "i.ytimg.com", "youtubei.googleapis.com", "api.spotify.com", "i.scdn.co", "audio.spotifycdn.com")) assertTrue(name, split.routed(name))
        for (name in listOf("notspotify.com", "youtube.com.example.com", "googleapis.com", "y.qq.com", "music.163.com")) assertFalse(name, split.routed(name))
        assertFalse(split.pinProcess)
        assertTrue(split.copy(line = ProxyLine.HTTP).pinProcess)
    }
    @Test fun validatesHostAndPortWithoutAcceptingCredentialsOrUrls() {
        assertEquals("127.0.0.1" to 7890, ProxyPolicy.server("127.0.0.1", "7890"))
        assertEquals("::1" to 1080, ProxyPolicy.server("[::1]", "1080"))
        assertEquals("proxy.example" to 65535, ProxyPolicy.server("proxy.example", "65535"))
        for (host in listOf("", "a:b@host", "http://host", "host/path", "host:123", "local host", "a..b")) assertNull(host, ProxyPolicy.server(host, "80"))
        for (port in listOf("0", "-1", "65536", "abc")) assertNull(ProxyPolicy.server("localhost", port))
    }
}
