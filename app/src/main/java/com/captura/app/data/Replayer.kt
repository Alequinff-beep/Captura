package com.captura.app.data

import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.Proxy
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Reenvia requisições (repetir / editar e reenviar) direto do app e registra o resultado na lista. */
object Replayer {
    private const val MAX_CAPTURE = 8 * 1024 * 1024
    private val SKIP = setOf(
        "host", "connection", "proxy-connection", "keep-alive", "transfer-encoding", "te",
        "upgrade", "content-length", "expect", "trailer", "proxy-authorization"
    )
    private val BODY_REQUIRED = setOf("POST", "PUT", "PATCH", "PROPPATCH", "REPORT")

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    fun canReplay(e: HttpExchange) = e.method != "CONNECT" && !e.isWebSocket && e.url.toHttpUrlOrNull() != null

    /** Bloqueante: chame fora da thread principal. Retorna o id da nova entrada. */
    fun send(method: String, url: String, headers: List<Pair<String, String>>, body: ByteArray, tag: String): Long {
        val m = method.trim().uppercase(Locale.ROOT).ifEmpty { "GET" }
        val httpUrl = url.trim().toHttpUrlOrNull()
        val id = TrafficStore.nextId()
        TrafficStore.add(
            HttpExchange(
                id = id,
                startedAt = System.currentTimeMillis(),
                method = m,
                url = url.trim(),
                scheme = httpUrl?.scheme ?: "",
                host = httpUrl?.host ?: url.trim(),
                path = httpUrl?.let { it.encodedPath + (it.encodedQuery?.let { q -> "?$q" } ?: "") } ?: "",
                requestProtocol = "HTTP/1.1",
                requestHeaders = headers,
                requestBody = body,
                requestBodySize = body.size.toLong(),
                tag = tag,
            ),
            force = true
        )
        if (httpUrl == null) {
            TrafficStore.update(id) { it.copy(error = "URL inválida. Use o formato https://site.com/caminho") }
            return id
        }
        val start = System.nanoTime()
        try {
            val hb = Headers.Builder()
            var acceptEncoding = false
            for ((n, v) in headers) {
                val ln = n.lowercase(Locale.ROOT)
                if (ln == "accept-encoding") { acceptEncoding = true; continue }
                if (ln in SKIP) continue
                try { hb.addUnsafeNonAscii(n, v) } catch (_: IllegalArgumentException) { }
            }
            hb.set("Accept-Encoding", if (acceptEncoding) "gzip, deflate" else "identity")
            var rb: RequestBody? = when {
                body.isNotEmpty() -> body.toRequestBody(null)
                m in BODY_REQUIRED -> ByteArray(0).toRequestBody(null)
                else -> null
            }
            if (m == "GET" || m == "HEAD") rb = null
            val request = Request.Builder().url(httpUrl).headers(hb.build()).method(m, rb).build()
            client.newCall(request).execute().use { resp ->
                val captured = ByteArrayOutputStream()
                var total = 0L
                var truncated = false
                resp.body?.byteStream()?.use { src ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = src.read(buf)
                        if (n < 0) break
                        total += n
                        if (captured.size() + n <= MAX_CAPTURE) captured.write(buf, 0, n) else truncated = true
                    }
                }
                val elapsed = (System.nanoTime() - start) / 1_000_000
                TrafficStore.update(id) {
                    it.copy(
                        status = resp.code,
                        statusMessage = resp.message,
                        responseProtocol = resp.protocol.toString().uppercase(Locale.ROOT),
                        responseHeaders = resp.headers.toList(),
                        responseBody = captured.toByteArray(),
                        responseBodySize = total,
                        responseBodyTruncated = truncated,
                        durationMs = elapsed,
                        tlsInfo = resp.handshake?.let { h -> "${h.tlsVersion.javaName} • ${h.cipherSuite.javaName}" } ?: "",
                    )
                }
            }
        } catch (e: Exception) {
            val elapsed = (System.nanoTime() - start) / 1_000_000
            TrafficStore.update(id) {
                it.copy(error = "${e.javaClass.simpleName}: ${e.message}", durationMs = elapsed)
            }
        }
        return id
    }
}
