package com.fader.mobil.testutil

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Real local HTTP endpoint with Basic auth, Range support and optional
 * redirection. Requests (headers) are recorded so tests can assert exactly
 * which credentials reached which server.
 */
class AuthServer(
    val user: String = "user",
    val pass: String = "pass",
    var requireAuth: Boolean = true,
    var redirectTo: String? = null,
    bodySize: Int = 64 * 1024,
) {

    val body = ByteArray(bodySize) { (it % 251).toByte() }
    val requests = CopyOnWriteArrayList<Map<String, String>>()
    private val firstRequest = CountDownLatch(1)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    val auth: String = "Basic " + Base64.getEncoder().encodeToString("$user:$pass".toByteArray())
    val root: String get() = "http://127.0.0.1:${server.address.port}/"

    fun url(path: String): String = root + path

    fun start() = apply {
        server.executor = Executors.newFixedThreadPool(6)
        server.createContext("/") { exchange -> handle(exchange) }
        server.start()
    }

    fun stop() = server.stop(0)

    fun awaitFirstRequest(seconds: Long = 3): Boolean =
        firstRequest.await(seconds, TimeUnit.SECONDS)

    fun lastAuthorization(): String? = requests.lastOrNull()?.get("Authorization")

    private fun handle(exchange: HttpExchange) {
        val headers = exchange.requestHeaders.entries
            .associate { it.key to it.value.firstOrNull().orEmpty() }
        requests.add(headers)
        firstRequest.countDown()
        try {
            redirectTo?.let { target ->
                exchange.responseHeaders.add("Location", target)
                exchange.sendResponseHeaders(302, -1)
                return
            }
            if (requireAuth && headers["Authorization"] != auth) {
                exchange.sendResponseHeaders(401, -1)
                return
            }
            val range = headers["Range"]
            if (range != null) {
                val start = range.removePrefix("bytes=").substringBefore('-').toIntOrNull() ?: 0
                val suffix = body.copyOfRange(start.coerceIn(0, body.size), body.size)
                exchange.responseHeaders.add(
                    "Content-Range",
                    "bytes $start-${body.size - 1}/${body.size}",
                )
                exchange.sendResponseHeaders(206, suffix.size.toLong())
                exchange.responseBody.use { it.write(suffix) }
            } else {
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
        } finally {
            exchange.close()
        }
    }
}
