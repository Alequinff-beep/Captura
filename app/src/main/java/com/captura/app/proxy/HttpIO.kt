package com.captura.app.proxy

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Linha inicial + cabeçalhos de uma mensagem HTTP/1.x, na ordem original. */
class HttpHead(val startLine: String, val headers: List<Pair<String, String>>) {
    fun header(name: String): String? =
        headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
}

object HttpIO {
    private const val MAX_LINE = 64 * 1024
    private const val MAX_HEADERS = 300
    const val MAX_REQUEST_BODY = 64L * 1024 * 1024

    /** Lê uma linha terminada em \n (remove o \r). Retorna null no fim do fluxo. */
    fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b == -1) {
                if (buf.size() == 0) return null
                break
            }
            if (b == '\n'.code) break
            if (buf.size() >= MAX_LINE) throw IOException("Linha HTTP muito longa")
            buf.write(b)
        }
        val bytes = buf.toByteArray()
        val len = if (bytes.isNotEmpty() && bytes[bytes.size - 1] == '\r'.code.toByte()) bytes.size - 1 else bytes.size
        return String(bytes, 0, len, Charsets.UTF_8)
    }

    fun readHead(input: InputStream): HttpHead? {
        var start = readLine(input) ?: return null
        while (start.isEmpty()) start = readLine(input) ?: return null
        val headers = ArrayList<Pair<String, String>>()
        while (true) {
            val line = readLine(input) ?: throw EOFException("Cabeçalho HTTP incompleto")
            if (line.isEmpty()) break
            if (headers.size >= MAX_HEADERS) throw IOException("Cabeçalhos demais")
            val i = line.indexOf(':')
            if (i <= 0) continue
            headers += line.substring(0, i).trim() to line.substring(i + 1).trim()
        }
        return HttpHead(start, headers)
    }

    fun readRequestBody(head: HttpHead, input: InputStream, out: OutputStream): ByteArray {
        val te = head.header("Transfer-Encoding")
        val chunked = te != null && te.contains("chunked", ignoreCase = true)
        val cl = head.header("Content-Length")?.trim()?.toLongOrNull()
        if (!chunked && (cl == null || cl <= 0)) return ByteArray(0)
        if (head.header("Expect")?.equals("100-continue", ignoreCase = true) == true) {
            out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
        }
        if (chunked) return readChunked(input)
        if (cl!! > MAX_REQUEST_BODY) throw IOException("Corpo da requisição grande demais")
        return readExactly(input, cl.toInt())
    }

    private fun readChunked(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val line = readLine(input) ?: throw EOFException("Chunk incompleto")
            val size = line.substringBefore(';').trim().toLongOrNull(16)
                ?: throw IOException("Tamanho de chunk inválido: $line")
            if (size == 0L) {
                while (true) {
                    val trailer = readLine(input) ?: break
                    if (trailer.isEmpty()) break
                }
                break
            }
            if (out.size() + size > MAX_REQUEST_BODY) throw IOException("Corpo da requisição grande demais")
            out.write(readExactly(input, size.toInt()))
            readLine(input)
        }
        return out.toByteArray()
    }

    fun readExactly(input: InputStream, n: Int): ByteArray {
        val b = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = input.read(b, off, n - off)
            if (r < 0) throw EOFException("Conexão encerrada no meio do corpo")
            off += r
        }
        return b
    }

    fun writeSimpleResponse(out: OutputStream, code: Int, reason: String, message: String) {
        val body = message.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: text/plain; charset=utf-8\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        try {
            out.write(head.toByteArray(Charsets.US_ASCII))
            out.write(body)
            out.flush()
        } catch (_: IOException) {
        }
    }

    /** "host:443", "[::1]:443" ou "host" → (host, porta) */
    fun splitHostPort(s: String, defaultPort: Int): Pair<String, Int> {
        if (s.startsWith("[")) {
            val end = s.indexOf(']')
            if (end > 0) {
                val host = s.substring(1, end)
                val port = s.substring(end + 1).removePrefix(":").toIntOrNull() ?: defaultPort
                return host to port
            }
        }
        val i = s.lastIndexOf(':')
        if (i > 0 && s.indexOf(':') == i) {
            return s.substring(0, i) to (s.substring(i + 1).toIntOrNull() ?: defaultPort)
        }
        return s to defaultPort
    }

    fun reasonPhrase(code: Int): String = when (code) {
        100 -> "Continue"; 101 -> "Switching Protocols"
        200 -> "OK"; 201 -> "Created"; 202 -> "Accepted"; 204 -> "No Content"; 206 -> "Partial Content"
        301 -> "Moved Permanently"; 302 -> "Found"; 303 -> "See Other"; 304 -> "Not Modified"
        307 -> "Temporary Redirect"; 308 -> "Permanent Redirect"
        400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"
        405 -> "Method Not Allowed"; 409 -> "Conflict"; 410 -> "Gone"; 413 -> "Payload Too Large"
        415 -> "Unsupported Media Type"; 422 -> "Unprocessable Entity"; 429 -> "Too Many Requests"
        500 -> "Internal Server Error"; 501 -> "Not Implemented"; 502 -> "Bad Gateway"
        503 -> "Service Unavailable"; 504 -> "Gateway Timeout"
        else -> "Status"
    }
}
