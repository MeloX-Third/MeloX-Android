package com.lladlam.melox.core.network

import java.io.DataInputStream
import java.net.*
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class ProxyTransportTest {
    @Test fun splitServerDoesNotProxyOtherHostsOrFallback() {
        val route = RouteSelector(ProxyPolicy(ProxyScope.MusicOnly, ProxyLine.HTTP, "localhost", 7890))
        assertEquals(listOf(Proxy.NO_PROXY), route.select(URI("https://y.qq.com")))
        assertEquals(Proxy.Type.HTTP, route.select(URI("https://api.spotify.com")).single().type())
        assertEquals(listOf(Proxy.NO_PROXY), route.select(URI("https://example.org")))
    }

    @Test fun httpUsesConfiguredProxy() = exercise(ProxyLine.HTTP)
    @Test fun socks5SuppliesDestinationHostname() = exercise(ProxyLine.SOCKS5)

    // No upstream service or DNS required. The loopback fixture terminates both protocols.
    private fun exercise(line: ProxyLine) {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 4000
            val task = FutureTask<Unit> {
                server.accept().use { sock ->
                    sock.soTimeout = 4000
                    val input = DataInputStream(sock.getInputStream())
                    val output = sock.getOutputStream()
                    if (line == ProxyLine.SOCKS5) {
                        assertEquals(5, input.readUnsignedByte())
                        input.readFully(ByteArray(input.readUnsignedByte()))
                        output.write(byteArrayOf(5, 0)); output.flush()
                        assertEquals(0x05010003, input.readInt())
                        val name = ByteArray(input.readUnsignedByte()).also(input::readFully)
                        assertEquals("target.invalid", name.decodeToString())
                        assertEquals(80, input.readUnsignedShort())
                        output.write(byteArrayOf(5,0,0,1,127,0,0,1,0,80)); output.flush()
                    }
                    val reader = input.bufferedReader()
                    val target = if (line == ProxyLine.HTTP) "http://target.invalid/path" else "/path"
                    assertEquals("GET $target HTTP/1.1", reader.readLine())
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    output.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".toByteArray())
                    output.flush()
                }
            }
            Thread(task).apply { isDaemon = true; start() }
            val route = RouteSelector(ProxyPolicy(ProxyScope.All, line, "127.0.0.1", server.localPort))
            val client = OkHttpClient.Builder().proxySelector(route).callTimeout(5, TimeUnit.SECONDS).build()
            client.newCall(Request.Builder().url("http://target.invalid/path").build()).execute().use {
                assertEquals("ok", it.body.string())
            }
            task.get(5, TimeUnit.SECONDS)
        }
    }
}
