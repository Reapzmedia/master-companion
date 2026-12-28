package com.mastercompanion.server

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import timber.log.Timber

class HttpRequest(val method: String, val path: String, val headers: Map<String, String>, val body: String)
class HttpResponse(val status: Int, val type: String, val body: String)

/**
 * A deliberately tiny HTTP/1.1 server: one request per connection, small bodies, at most four at
 * a time. That is all a macro pad and one web page need, and it keeps a full server framework
 * out of the app.
 */
class HttpServer(port: Int, private val handler: (HttpRequest) -> HttpResponse) {
    private val socket = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(port)) }
    private val pool = ThreadPoolExecutor(1, 4, 30, TimeUnit.SECONDS, ArrayBlockingQueue(16), ThreadPoolExecutor.DiscardPolicy())
    val port: Int get() = socket.localPort

    private val acceptor = thread(name = "bridge-http", isDaemon = true) {
        while (!socket.isClosed) {
            try {
                val client = socket.accept()
                pool.execute { serve(client) }
            } catch (e: IOException) {
                if (!socket.isClosed) Timber.w(e, "Bridge accept failed")
            }
        }
    }

    fun stop() {
        runCatching { socket.close() }
        pool.shutdownNow()
        acceptor.interrupt()
    }

    private fun serve(client: Socket) = client.use {
        try {
            it.soTimeout = 5_000
            val response = try {
                read(BufferedInputStream(it.getInputStream()))?.let(handler) ?: HttpResponse(400, TEXT, "Bad request")
            } catch (e: TooLarge) {
                HttpResponse(413, TEXT, "Too large")
            }
            val body = response.body.toByteArray()
            val head = "HTTP/1.1 ${response.status} ${REASONS[response.status] ?: "OK"}\r\n" +
                "Content-Type: ${response.type}\r\nContent-Length: ${body.size}\r\n" +
                "Cache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nConnection: close\r\n\r\n"
            it.getOutputStream().apply { write(head.toByteArray()); write(body); flush() }
        } catch (_: IOException) {
            // The other side went away.
        } catch (e: Exception) {
            Timber.w(e, "Bridge request failed")
        }
    }

    private class TooLarge : Exception()

    private fun read(input: InputStream): HttpRequest? {
        var budget = 16_384
        fun line(): String? {
            val out = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0) return null
                if (--budget < 0) throw TooLarge()
                if (c == '\n'.code) return out.toString().trimEnd('\r')
                out.append(c.toChar())
            }
        }
        val start = line()?.split(" ") ?: return null
        if (start.size != 3) return null
        val headers = mutableMapOf<String, String>()
        while (true) {
            val l = line() ?: return null
            if (l.isEmpty()) break
            headers[l.substringBefore(':').trim().lowercase()] = l.substringAfter(':', "").trim()
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length !in 0..65_536) throw TooLarge()
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(body, read, length - read)
            if (n < 0) return null
            read += n
        }
        return HttpRequest(start[0], start[1].substringBefore('?'), headers, String(body))
    }

    companion object {
        const val TEXT = "text/plain; charset=utf-8"
        const val JSON = "application/json; charset=utf-8"
        const val HTML = "text/html; charset=utf-8"
        private val REASONS = mapOf(200 to "OK", 400 to "Bad Request", 401 to "Unauthorized", 404 to "Not Found",
            405 to "Method Not Allowed", 413 to "Payload Too Large", 500 to "Internal Server Error")
    }
}
