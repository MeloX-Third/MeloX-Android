package com.lladlam.melox.dlna

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CancellationException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaTransportPolicyTest {
    @Test fun serviceCancellationWhilePollingDoesNotPreventStopOrProxyClose() = runBlocking {
        val lock = Mutex(locked = true)
        val polling = Job()
        val service = Job()
        val session = this
        var closed = false
        lateinit var release: Job
        val actions = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val transport = DlnaService("urn:schemas-upnp-org:service:AVTransport:1", "http://127.0.0.1:${server.address.port}/av")
        server.createContext("/av") { exchange ->
            exchange.use {
                actions += it.requestHeaders.getFirst("SOAPACTION").substringAfter('#').trim('"')
                it.sendResponseHeaders(500, -1)
            }
        }
        server.start()
        try {
            CoroutineScope(coroutineContext + service).launch(start = CoroutineStart.UNDISPATCHED) {
                release = session.releaseDlnaSession(lock, { polling.cancel() }) {
                    stopDlnaOutput(transport, AutoCloseable { closed = true })
                }
            }
            yield()
            assertTrue(polling.isCancelled)
            assertFalse(closed)
            service.cancel()
            lock.unlock()
            release.join()
            assertEquals(listOf("Stop"), actions.toList())
            assertTrue(closed)
        } finally {
            server.stop(0)
        }
    }

    @Test fun previousHonoursPreferenceAtFiveSeconds() {
        assertFalse(shouldRestartDlnaTrack(4_999L, true))
        assertTrue(shouldRestartDlnaTrack(5_000L, true))
        assertFalse(shouldRestartDlnaTrack(5_000L, false))
        assertFalse(shouldRestartDlnaTrack(90_000L, false))
    }

    @Test fun expiryOnlyPausesAndNeverToggles() {
        val calls = mutableListOf<String>()
        pauseDlnaForSleepTimer { calls += it; emptyMap() }
        assertEquals(listOf("Pause"), calls)
    }

    @Test fun alreadyPausedOrStoppedRendererIsNotRestartedOrReset() {
        for (state in listOf("PAUSED_PLAYBACK", "STOPPED", "NO_MEDIA_PRESENT")) {
            val calls = mutableListOf<String>()
            pauseDlnaForSleepTimer {
                calls += it
                if (it == "Pause") error("already idle")
                mapOf("CurrentTransportState" to state)
            }
            assertEquals(listOf("Pause", "GetTransportInfo"), calls)
        }
    }

    @Test fun rendererThatRejectsPauseAndKeepsPlayingIsStopped() {
        val calls = mutableListOf<String>()
        pauseDlnaForSleepTimer {
            calls += it
            if (it == "Pause") error("unsupported")
            mapOf("CurrentTransportState" to "PLAYING")
        }
        assertEquals(listOf("Pause", "GetTransportInfo", "Stop"), calls)
    }

    @Test fun timerHandlesSoapFaultEvenWhenRendererReturnsHttpSuccess() {
        assertEquals(listOf("Pause", "GetTransportInfo", "Stop"), timerActions("PLAYING"))
    }

    @Test fun rejectedPauseOnPausedRendererDoesNotResetPosition() {
        assertEquals(listOf("Pause", "GetTransportInfo"), timerActions("PAUSED_PLAYBACK", pauseStatus = 500))
    }

    @Test fun rejectedStopWithSoapFaultMustNotReportSuccess() {
        val failure = assertThrows(IllegalStateException::class.java) {
            timerActions("PLAYING", rejectStop = true)
        }
        assertTrue(failure.message.orEmpty().contains("Stop"))
    }

    private fun timerActions(
        state: String,
        pauseStatus: Int = 200,
        rejectStop: Boolean = false,
    ): List<String> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val service = DlnaService("urn:schemas-upnp-org:service:AVTransport:1", "http://127.0.0.1:${server.address.port}/av")
        val actions = CopyOnWriteArrayList<String>()
        server.createContext("/av") { request ->
            request.use {
                val action = it.requestHeaders.getFirst("SOAPACTION").substringAfter('#').trim('"')
                val body = it.requestBody.bufferedReader().readText()
                actions += if (body.contains("<InstanceID>0</InstanceID>") && body.contains("<u:$action ")) action else "bad request"
                // A successful HTTP exchange can still contain a rejected UPnP command.
                val payload = when (action) {
                    "Pause" -> "<s:Fault><detail><UPnPError><errorCode>701</errorCode></UPnPError></detail></s:Fault>"
                    "GetTransportInfo" -> "<GetTransportInfoResponse><CurrentTransportState>$state</CurrentTransportState></GetTransportInfoResponse>"
                    "Stop" -> if (rejectStop) {
                        "<s:Fault><faultcode>s:Server</faultcode><faultstring>Stop denied</faultstring></s:Fault>"
                    } else "<StopResponse/>"
                    else -> error("Unexpected action: $action")
                }
                val response = "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body>$payload</s:Body></s:Envelope>".toByteArray()
                it.sendResponseHeaders(if (action == "Pause") pauseStatus else 200, response.size.toLong())
                it.responseBody.write(response)
            }
        }
        server.start()
        try {
            pauseDlnaForSleepTimer { DlnaController.call(service, it) }
            return actions.toList()
        } finally {
            server.stop(0)
        }
    }

    @Test fun unreachableRendererDoesNotReportSuccessfulPause() {
        val calls = mutableListOf<String>()
        val failure = assertThrows(IllegalStateException::class.java) {
            pauseDlnaForSleepTimer { calls += it; error(it) }
        }
        assertEquals("Stop", failure.message)
        assertEquals(listOf("Pause", "GetTransportInfo", "Stop"), calls)
    }

    @Test fun cancellationNeverFallsThroughToStop() {
        for (cancelAt in listOf("Pause", "GetTransportInfo")) {
            val calls = mutableListOf<String>()
            assertThrows(CancellationException::class.java) {
                pauseDlnaForSleepTimer {
                    calls += it
                    if (it == cancelAt) throw CancellationException()
                    error("unsupported")
                }
            }
            assertEquals(cancelAt, calls.last())
        }
    }
}
