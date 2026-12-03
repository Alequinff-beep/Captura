package com.captura.app.proxy

import android.util.Log
import com.captura.app.cert.CertManager
import com.captura.app.data.HttpExchange
import com.captura.app.data.Settings
import com.captura.app.data.TrafficStore
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Proxy HTTP local (127.0.0.1) que:
 *  - recebe as requisições do Chrome (HTTP direto ou CONNECT para HTTPS);
 *  - abre o TLS com um certificado emitido pela CA do app (MITM);
 *  - repassa a requisição ao servidor real e devolve a resposta ao Chrome;
 *  - registra tudo (headers, cookies, corpos) no TrafficStore.
 */
class ProxyServer(private val port: Int) {

    companion object {
        private const val TAG = "CapturaProxy"
        const val MAX_CAPTURE = 8 * 1024 * 1024
        private const val SOCKET_TIMEOUT = 300_000

        private val SKIP_REQUEST = setOf(
            "host", "connection", "proxy-connection", "keep-alive", "transfer-encoding", "te",
            "upgrade", "content-length", "expect", "proxy-authorization", "trailer"
        )
        private val SKIP_RESPONSE = setOf(
            "connection", "proxy-connection", "keep-alive", "transfer-encoding", "upgrade", "trailer"
        )
        private val BODY_REQUIRED = setOf("POST", "PUT", "PATCH", "PROPPATCH", "REPORT")
        private val CRLF = "\r\n".toByteArray(Charsets.US_ASCII)
    }

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val pool: ExecutorService = Executors.newCachedThreadPool()
    private val openSockets: MutableSet<Socket> = ConcurrentHashMap.newKeySet()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    fun start() {
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 128)
        serverSocket = ss
        running.set(true)
        Thread({ acceptLoop(ss) }, "captura-accept").start()
    }

    fun stop() {
        running.set(false)
        closeQuietly(serverSocket)
        openSockets.forEach { closeQuietly(it) }
        openSockets.clear()
        pool.shutdownNow()
        client.connectionPool.evictAll()
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running.get()) {
            val s = try { ss.accept() } catch (e: IOException) { break }
            openSockets.add(s)
            try {
                pool.execute {
                    try {
                        handleClient(s)
                    } catch (e: Throwable) {
                        Log.d(TAG, "conexão encerrada: ${e.message}")
                    } finally {
                        closeQuietly(s)
                        openSockets.remove(s)
                    }
                }
            } catch (e: RejectedExecutionException) {
                closeQuietly(s)
                break
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.soTimeout = SOCKET_TIMEOUT
        socket.tcpNoDelay = true
        val rawIn = socket.getInputStream()
        val rawOut = socket.getOutputStream()
        // Leitura sem buffer: nada da conversa TLS pode ficar "preso" num buffer antes do handshake.
        val first = HttpIO.readHead(rawIn) ?: return
        val parts = first.startLine.split(" ")
        if (parts.size < 3) {
            HttpIO.writeSimpleResponse(rawOut, 400, "Bad Request", "Requisição inválida")
            return
        }
        if (parts[0].equals("CONNECT", ignoreCase = true)) {
            val (host, port) = HttpIO.splitHostPort(parts[1], 443)
            if (Settings.isBlocked(host)) {
                recordBlocked("CONNECT", "https://$host:$port", host, "")
                rawOut.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                rawOut.flush()
                return
            }
            rawOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.US_ASCII))
            rawOut.flush()
            if (Settings.isBypassed(host)) {
                tunnelRaw(rawIn, rawOut, host, port)
                return
            }
            if (port == 80) {
                serveLoop(BufferedInputStream(rawIn), BufferedOutputStream(rawOut), "http", host, port, null)
                return
            }
            val ssl = try {
                val ctx = CertManager.sslContextFor(host)
                val s = ctx.socketFactory.createSocket(socket, host, port, true) as SSLSocket
                s.useClientMode = false
                s.soTimeout = SOCKET_TIMEOUT
                s.startHandshake()
                s
            } catch (e: Exception) {
                recordTlsFailure(host, port, e)
                return
            }
            openSockets.add(ssl)
            try {
                serveLoop(BufferedInputStream(ssl.inputStream), BufferedOutputStream(ssl.outputStream), "https", host, port, null)
            } finally {
                closeQuietly(ssl)
                openSockets.remove(ssl)
            }
        } else {
            serveLoop(BufferedInputStream(rawIn), BufferedOutputStream(rawOut), "http", null, 80, first)
        }
    }

    private fun serveLoop(
        input: InputStream, out: OutputStream, scheme: String,
        tunnelHost: String?, tunnelPort: Int, firstHead: HttpHead?
    ) {
        var head = firstHead ?: HttpIO.readHead(input) ?: return
        while (true) {
            val keepAlive = handleRequest(head, input, out, scheme, tunnelHost, tunnelPort)
            if (!keepAlive) return
            head = HttpIO.readHead(input) ?: return
        }
    }

    /** Processa uma requisição. Retorna true se a conexão com o Chrome pode continuar aberta. */
    private fun handleRequest(
        head: HttpHead, input: InputStream, out: OutputStream,
        scheme: String, tunnelHost: String?, tunnelPort: Int
    ): Boolean {
        val parts = head.startLine.split(" ", limit = 3)
        if (parts.size < 3) {
            HttpIO.writeSimpleResponse(out, 400, "Bad Request", "Requisição inválida")
            return false
        }
        val method = parts[0].uppercase()
        val target = parts[1]
        val version = parts[2].trim()
        val displayUrl = buildDisplayUrl(target, scheme, tunnelHost, tunnelPort, head.header("Host"))
        val httpUrl = displayUrl?.toHttpUrlOrNull()
        if (displayUrl == null || httpUrl == null) {
            HttpIO.writeSimpleResponse(out, 400, "Bad Request", "URL inválida: $target")
            return false
        }
        val keepAlive = !version.equals("HTTP/1.0", ignoreCase = true) &&
            head.header("Connection")?.contains("close", ignoreCase = true) != true &&
            head.header("Proxy-Connection")?.contains("close", ignoreCase = true) != true

        if (Settings.isBlocked(httpUrl.host)) {
            recordBlocked(method, displayUrl, httpUrl.host, pathOf(httpUrl), head.headers, version)
            HttpIO.writeSimpleResponse(out, 403, "Forbidden", "Bloqueado pelo app Captura")
            return false
        }

        val isUpgrade = head.header("Upgrade") != null &&
            head.header("Connection")?.contains("upgrade", ignoreCase = true) == true
        if (isUpgrade) {
            tunnelUpgrade(method, head, displayUrl, httpUrl, version, input, out)
            return false
        }

        val body = HttpIO.readRequestBody(head, input, out)
        val id = TrafficStore.nextId()
        TrafficStore.add(
            HttpExchange(
                id = id,
                startedAt = System.currentTimeMillis(),
                method = method,
                url = displayUrl,
                scheme = httpUrl.scheme,
                host = httpUrl.host,
                path = pathOf(httpUrl),
                requestProtocol = version,
                requestHeaders = head.headers,
                requestBody = cap(body),
                requestBodySize = body.size.toLong(),
            )
        )
        val startNs = System.nanoTime()

        val request = try {
            buildUpstreamRequest(method, httpUrl, head, body)
        } catch (e: Exception) {
            fail(id, startNs, "Requisição inválida: ${e.message}")
            HttpIO.writeSimpleResponse(out, 400, "Bad Request", e.message ?: "erro")
            return false
        }

        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            fail(id, startNs, "Falha ao conectar no servidor: ${e.javaClass.simpleName}: ${e.message}")
            HttpIO.writeSimpleResponse(
                out, 502, "Bad Gateway",
                "Captura: não foi possível conectar em ${httpUrl.host}\n${e.message}"
            )
            return false
        }

        response.use { resp ->
            val respHeaders = resp.headers.toList()
            val reason = resp.message.ifBlank { HttpIO.reasonPhrase(resp.code) }
            val tls = resp.handshake?.let { "${it.tlsVersion.javaName} • ${it.cipherSuite.javaName}" } ?: ""
            val proto = resp.protocol.toString().uppercase()
            TrafficStore.update(id) {
                it.copy(
                    status = resp.code, statusMessage = reason, responseProtocol = proto,
                    responseHeaders = respHeaders, tlsInfo = tls, durationMs = elapsed(startNs)
                )
            }

            val noBody = method == "HEAD" || resp.code in 100..199 || resp.code == 204 || resp.code == 304
            val contentLength = resp.header("Content-Length")?.trim()?.toLongOrNull()
            val chunked = !noBody && contentLength == null

            val sb = StringBuilder()
            sb.append("HTTP/1.1 ").append(resp.code).append(' ').append(reason).append("\r\n")
            for ((n, v) in respHeaders) {
                if (n.lowercase() !in SKIP_RESPONSE) sb.append(n).append(": ").append(v).append("\r\n")
            }
            if (chunked) sb.append("Transfer-Encoding: chunked\r\n")
            sb.append(if (keepAlive) "Connection: keep-alive\r\n" else "Connection: close\r\n")
            sb.append("\r\n")

            val captured = ByteArrayOutputStream()
            var total = 0L
            var truncated = false
            try {
                out.write(sb.toString().toByteArray(Charsets.UTF_8))
                if (!noBody) {
                    val src = resp.body?.byteStream()
                    if (src != null) {
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = src.read(buf)
                            if (n < 0) break
                            if (n == 0) continue
                            if (chunked) {
                                out.write(Integer.toHexString(n).toByteArray(Charsets.US_ASCII))
                                out.write(CRLF)
                                out.write(buf, 0, n)
                                out.write(CRLF)
                            } else {
                                out.write(buf, 0, n)
                            }
                            out.flush()
                            total += n
                            if (captured.size() + n <= MAX_CAPTURE) captured.write(buf, 0, n) else truncated = true
                        }
                    }
                    if (chunked) out.write("0\r\n\r\n".toByteArray(Charsets.US_ASCII))
                }
                out.flush()
            } catch (e: IOException) {
                TrafficStore.update(id) {
                    it.copy(
                        responseBody = captured.toByteArray(), responseBodySize = total,
                        responseBodyTruncated = true, durationMs = elapsed(startNs),
                        error = "Transferência interrompida: ${e.message}"
                    )
                }
                return false
            }
            TrafficStore.update(id) {
                it.copy(
                    responseBody = captured.toByteArray(), responseBodySize = total,
                    responseBodyTruncated = truncated, durationMs = elapsed(startNs)
                )
            }
        }
        return keepAlive
    }

    private fun buildUpstreamRequest(method: String, url: HttpUrl, head: HttpHead, body: ByteArray): Request {
        val hb = Headers.Builder()
        var acceptEncoding = false
        for ((n, v) in head.headers) {
            val ln = n.lowercase()
            if (ln == "accept-encoding") { acceptEncoding = true; continue }
            if (ln in SKIP_REQUEST) continue
            try { hb.addUnsafeNonAscii(n, v) } catch (_: IllegalArgumentException) { }
        }
        // br/zstd são trocados por gzip/deflate para o corpo poder ser exibido no app.
        hb.set("Accept-Encoding", if (acceptEncoding) "gzip, deflate" else "identity")

        var reqBody = when {
            body.isNotEmpty() -> body.toRequestBody(null)
            method in BODY_REQUIRED -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        if (method == "GET" || method == "HEAD") reqBody = null
        return Request.Builder().url(url).headers(hb.build()).method(method, reqBody).build()
    }

    /** WebSocket e outros "Upgrade": registra o handshake e repassa os bytes sem decodificar. */
    private fun tunnelUpgrade(
        method: String, head: HttpHead, displayUrl: String, url: HttpUrl,
        version: String, input: InputStream, out: OutputStream
    ) {
        val id = TrafficStore.nextId()
        TrafficStore.add(
            HttpExchange(
                id = id, startedAt = System.currentTimeMillis(), method = method, url = displayUrl,
                scheme = url.scheme, host = url.host, path = pathOf(url), requestProtocol = version,
                requestHeaders = head.headers, isWebSocket = true
            )
        )
        val startNs = System.nanoTime()
        val upstream = try {
            openRawUpstream(url)
        } catch (e: Exception) {
            fail(id, startNs, "Falha ao abrir conexão Upgrade/WebSocket: ${e.message}")
            HttpIO.writeSimpleResponse(out, 502, "Bad Gateway", e.message ?: "erro")
            return
        }
        openSockets.add(upstream)
        try {
            val uIn = BufferedInputStream(upstream.getInputStream())
            val uOut = BufferedOutputStream(upstream.getOutputStream())
            val sb = StringBuilder().append(method).append(' ').append(pathOf(url)).append(" HTTP/1.1\r\n")
            for ((n, v) in head.headers) {
                val ln = n.lowercase()
                if (ln == "proxy-connection" || ln == "proxy-authorization") continue
                sb.append(n).append(": ").append(v).append("\r\n")
            }
            sb.append("\r\n")
            uOut.write(sb.toString().toByteArray(Charsets.UTF_8))
            uOut.flush()

            val respHead = HttpIO.readHead(uIn) ?: throw EOFException("O servidor fechou a conexão")
            val sp = respHead.startLine.split(" ", limit = 3)
            TrafficStore.update(id) {
                it.copy(
                    status = sp.getOrNull(1)?.toIntOrNull(), statusMessage = sp.getOrNull(2) ?: "",
                    responseProtocol = sp.getOrNull(0) ?: "", responseHeaders = respHead.headers,
                    durationMs = elapsed(startNs),
                    remoteNote = "Conexão WebSocket/Upgrade: os frames são repassados sem decodificação."
                )
            }
            val rb = StringBuilder(respHead.startLine).append("\r\n")
            respHead.headers.forEach { (n, v) -> rb.append(n).append(": ").append(v).append("\r\n") }
            rb.append("\r\n")
            out.write(rb.toString().toByteArray(Charsets.UTF_8))
            out.flush()

            Thread({
                pipe(input, uOut)
                closeQuietly(upstream)
            }, "captura-ws").start()
            val received = pipe(uIn, out)
            TrafficStore.update(id) {
                it.copy(
                    responseBodySize = received,
                    remoteNote = "Conexão WebSocket/Upgrade encerrada. $received bytes recebidos do servidor " +
                        "(frames repassados sem decodificação)."
                )
            }
        } catch (e: Exception) {
            fail(id, startNs, "Erro no túnel Upgrade/WebSocket: ${e.message}")
        } finally {
            closeQuietly(upstream)
            openSockets.remove(upstream)
        }
    }

    private fun openRawUpstream(url: HttpUrl): Socket {
        val raw = Socket()
        raw.connect(InetSocketAddress(url.host, url.port), 20_000)
        if (!url.isHttps) return raw
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val s = factory.createSocket(raw, url.host, url.port, true) as SSLSocket
        s.startHandshake()
        if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(url.host, s.session)) {
            s.close()
            throw SSLPeerUnverifiedException("Certificado do servidor não corresponde a ${url.host}")
        }
        return s
    }

    private fun pipe(src: InputStream, dst: OutputStream): Long {
        var total = 0L
        val buf = ByteArray(16 * 1024)
        try {
            while (true) {
                val n = src.read(buf)
                if (n < 0) break
                dst.write(buf, 0, n)
                dst.flush()
                total += n
            }
        } catch (_: IOException) {
        }
        return total
    }

    private fun recordBlocked(
        method: String, url: String, host: String, path: String,
        headers: List<Pair<String, String>> = emptyList(), version: String = "HTTP/1.1"
    ) {
        TrafficStore.add(
            HttpExchange(
                id = TrafficStore.nextId(), startedAt = System.currentTimeMillis(), method = method,
                url = url, scheme = if (url.startsWith("https")) "https" else "http", host = host, path = path,
                requestProtocol = version, requestHeaders = headers, status = 403, statusMessage = "Forbidden",
                durationMs = 0, tag = "Bloqueada",
                remoteNote = "Host na lista de bloqueio: o app respondeu 403 e nada foi enviado ao servidor."
            )
        )
    }

    /** Host na lista "não descriptografar": repassa os bytes do TLS sem ler o conteúdo. */
    private fun tunnelRaw(clientIn: InputStream, clientOut: OutputStream, host: String, port: Int) {
        val id = TrafficStore.nextId()
        TrafficStore.add(
            HttpExchange(
                id = id, startedAt = System.currentTimeMillis(), method = "CONNECT",
                url = "https://$host:$port", scheme = "https", host = host, path = "",
                requestProtocol = "HTTP/1.1", requestHeaders = emptyList(), tag = "Túnel",
                remoteNote = "Host na lista \"não descriptografar\": o tráfego passa direto, sem leitura."
            )
        )
        val startNs = System.nanoTime()
        val upstream = Socket()
        try {
            upstream.connect(InetSocketAddress(host, port), 20_000)
        } catch (e: Exception) {
            fail(id, startNs, "Falha ao conectar em $host:$port: ${e.message}")
            closeQuietly(upstream)
            return
        }
        openSockets.add(upstream)
        try {
            TrafficStore.update(id) {
                it.copy(status = 200, statusMessage = "Connection Established", durationMs = elapsed(startNs))
            }
            val upOut = upstream.getOutputStream()
            Thread({
                pipe(clientIn, upOut)
                closeQuietly(upstream)
            }, "captura-tunnel").start()
            val received = pipe(upstream.getInputStream(), clientOut)
            TrafficStore.update(id) {
                it.copy(
                    responseBodySize = received,
                    remoteNote = "Host na lista \"não descriptografar\": o tráfego passou direto, sem leitura. " +
                        "$received bytes recebidos do servidor."
                )
            }
        } finally {
            closeQuietly(upstream)
            openSockets.remove(upstream)
        }
    }

    private fun recordTlsFailure(host: String, port: Int, e: Exception) {
        val msg = e.message ?: e.javaClass.simpleName
        val certIssue = listOf("certificate", "unknown_ca", "unknown ca", "bad_certificate")
            .any { msg.contains(it, ignoreCase = true) }
        if (!certIssue) {
            Log.d(TAG, "TLS $host: $msg")
            return
        }
        TrafficStore.add(
            HttpExchange(
                id = TrafficStore.nextId(), startedAt = System.currentTimeMillis(), method = "CONNECT",
                url = "https://$host:$port", scheme = "https", host = host, path = "",
                requestProtocol = "HTTP/1.1", requestHeaders = emptyList(),
                error = "O Chrome recusou o certificado da Captura. Instale o certificado CA " +
                    "(tela inicial) e reinicie o Chrome.\nDetalhe: $msg"
            )
        )
    }

    private fun buildDisplayUrl(target: String, scheme: String, host: String?, port: Int, hostHeader: String?): String? {
        if (target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true)) return target
        if (!target.startsWith("/")) return null
        val authority = if (host != null) {
            val h = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
            val isDefault = (scheme == "https" && port == 443) || (scheme == "http" && port == 80)
            if (isDefault) h else "$h:$port"
        } else {
            hostHeader ?: return null
        }
        return "$scheme://$authority$target"
    }

    private fun pathOf(url: HttpUrl) = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")

    private fun cap(body: ByteArray) = if (body.size <= MAX_CAPTURE) body else body.copyOf(MAX_CAPTURE)

    private fun elapsed(startNs: Long) = (System.nanoTime() - startNs) / 1_000_000

    private fun fail(id: Long, startNs: Long, msg: String) =
        TrafficStore.update(id) { it.copy(error = msg, durationMs = elapsed(startNs)) }

    private fun closeQuietly(c: Closeable?) {
        try { c?.close() } catch (_: Exception) { }
    }
}
