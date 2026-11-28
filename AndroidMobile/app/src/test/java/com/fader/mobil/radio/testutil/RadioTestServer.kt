package com.fader.mobil.radio.testutil

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Deterministic loopback HTTP server for the radio client tests.
 *
 * The radio code talks to it over a real socket with a real OkHttp client, so
 * the tests exercise actual HTTP behaviour (status codes, headers, redirect
 * following) without depending on the public Radio Browser service.
 */
class RadioTestServer : Closeable {

    data class Recorded(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
    )

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val pool = Executors.newFixedThreadPool(4)

    val requests = CopyOnWriteArrayList<Recorded>()

    init {
        server.executor = pool
        server.start()
    }

    val baseUrl: String get() = "http://127.0.0.1:${server.address.port}"

    fun respond(
        path: String,
        body: String,
        status: Int = 200,
        contentType: String = "application/json",
    ) = respondBytes(path, body.toByteArray(Charsets.UTF_8), status, contentType)

    fun respondBytes(
        path: String,
        body: ByteArray,
        status: Int = 200,
        contentType: String = "application/octet-stream",
    ) {
        server.createContext(path) { exchange: HttpExchange ->
            requests += Recorded(
                method = exchange.requestMethod,
                path = exchange.requestURI.path,
                query = parseQuery(exchange.requestURI.rawQuery),
                headers = exchange.requestHeaders.entries.associate { (key, value) ->
                    key.lowercase() to value.joinToString(",")
                },
            )
            exchange.responseHeaders.add("Content-Type", contentType)
            exchange.sendResponseHeaders(status, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
    }

    /** Redirects every request for [path] to [location] (302). */
    fun redirect(path: String, location: String) {
        server.createContext(path) { exchange: HttpExchange ->
            requests += Recorded(
                method = exchange.requestMethod,
                path = exchange.requestURI.path,
                query = parseQuery(exchange.requestURI.rawQuery),
                headers = exchange.requestHeaders.entries.associate { (key, value) ->
                    key.lowercase() to value.joinToString(",")
                },
            )
            exchange.responseHeaders.add("Location", location)
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
    }

    private fun parseQuery(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split('&').mapNotNull { pair ->
            if (pair.isBlank()) return@mapNotNull null
            val key = pair.substringBefore('=')
            val value = if (pair.contains('=')) pair.substringAfter('=') else ""
            URLDecoder.decode(key, "UTF-8") to URLDecoder.decode(value, "UTF-8")
        }.toMap()
    }

    override fun close() {
        runCatching { server.stop(0) }
        pool.shutdownNow()
    }
}
