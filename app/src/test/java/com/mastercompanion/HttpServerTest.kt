package com.mastercompanion

import com.mastercompanion.server.HttpResponse
import com.mastercompanion.server.HttpServer
import java.net.Socket
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpServerTest {
    private val server = HttpServer(0) { HttpResponse(200, HttpServer.TEXT, "${it.method} ${it.path} ${it.headers["x-auth-token"]} ${it.body}") }

    @After fun stop() = server.stop()

    private fun raw(text: String) = Socket("127.0.0.1", server.port).use {
        it.getOutputStream().write(text.toByteArray()); it.getOutputStream().flush()
        it.getInputStream().readBytes().decodeToString()
    }

    @Test fun `answers requests with bodies and UTF-8`() {
        val request = Request.Builder().url("http://127.0.0.1:${server.port}/command?x=1").header("X-Auth-Token", "t").post("{é}".toRequestBody()).build()
        repeat(20) { OkHttpClient().newCall(request).execute().use { assertEquals("POST /command t {é}", it.body!!.string()) } }
    }

    @Test fun `refuses nonsense and oversized requests`() {
        assertTrue(raw("nonsense\r\n\r\n").startsWith("HTTP/1.1 400"))
        assertTrue(raw("POST / HTTP/1.1\r\nContent-Length: 99999999\r\n\r\n").startsWith("HTTP/1.1 413"))
        assertTrue(raw("GET / HTTP/1.1\r\nContent-Length: -5\r\n\r\n").startsWith("HTTP/1.1 413"))
    }
}
