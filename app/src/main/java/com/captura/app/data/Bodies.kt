package com.captura.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

object BodyDecoder {

    /** Descompacta gzip/deflate para exibição. */
    fun decode(raw: ByteArray, contentEncoding: String?): ByteArray {
        if (raw.isEmpty()) return raw
        val enc = contentEncoding?.lowercase(Locale.ROOT)?.trim().orEmpty()
        return try {
            when {
                enc.contains("gzip") -> GZIPInputStream(ByteArrayInputStream(raw)).readAllSafe()
                enc.contains("deflate") -> {
                    val z = InflaterInputStream(ByteArrayInputStream(raw)).readAllSafe()
                    if (z.isNotEmpty()) z
                    else InflaterInputStream(ByteArrayInputStream(raw), Inflater(true)).readAllSafe()
                }
                else -> raw
            }
        } catch (e: Exception) {
            raw
        }
    }

    fun isImage(contentType: String?): Boolean {
        val ct = contentType?.lowercase(Locale.ROOT).orEmpty()
        return ct.startsWith("image/") && !ct.contains("svg")
    }

    fun isText(contentType: String?, bytes: ByteArray): Boolean {
        val ct = contentType?.lowercase(Locale.ROOT).orEmpty()
        val textHints = listOf("json", "xml", "javascript", "ecmascript", "x-www-form-urlencoded",
            "graphql", "svg", "html", "csv", "yaml", "plain")
        if (ct.startsWith("text/") || textHints.any { ct.contains(it) }) return true
        val binaryHints = listOf("image/", "video/", "audio/", "octet-stream", "protobuf", "font",
            "zip", "pdf", "wasm", "grpc")
        if (binaryHints.any { ct.contains(it) }) return false
        val n = minOf(bytes.size, 1024)
        for (i in 0 until n) if (bytes[i] == 0.toByte()) return false
        return true
    }

    fun charset(contentType: String?): Charset {
        val m = Regex("charset=([^;\\s]+)", RegexOption.IGNORE_CASE).find(contentType ?: "")
        return try {
            m?.let { Charset.forName(it.groupValues[1].trim('"', '\'')) } ?: Charsets.UTF_8
        } catch (e: Exception) {
            Charsets.UTF_8
        }
    }

    /** Texto do corpo; JSON é formatado com indentação. */
    fun toText(bytes: ByteArray, contentType: String?): String {
        val s = String(bytes, charset(contentType))
        val t = s.trim()
        // JSON muito grande não é reformatado (seria lento demais no celular).
        if (bytes.size <= 512 * 1024 && (t.startsWith("{") || t.startsWith("["))) {
            try {
                val pretty = if (t.startsWith("{")) JSONObject(t).toString(2) else JSONArray(t).toString(2)
                return pretty.replace("\\/", "/")
            } catch (_: Exception) {
            }
        }
        return s
    }

    fun hexDump(bytes: ByteArray, max: Int = 4096): String {
        val sb = StringBuilder()
        val n = minOf(bytes.size, max)
        var i = 0
        while (i < n) {
            sb.append(String.format(Locale.US, "%08x  ", i))
            for (j in 0 until 16) {
                if (i + j < n) sb.append(String.format(Locale.US, "%02x ", bytes[i + j].toInt() and 0xff))
                else sb.append("   ")
            }
            sb.append(' ')
            for (j in 0 until 16) {
                if (i + j < n) {
                    val c = bytes[i + j].toInt() and 0xff
                    sb.append(if (c in 32..126) c.toChar() else '.')
                }
            }
            sb.append('\n')
            i += 16
        }
        if (bytes.size > max) sb.append("… (mais ${bytes.size - max} bytes)")
        return sb.toString()
    }

    private fun InputStream.readAllSafe(): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        try {
            while (true) {
                val n = read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
        } catch (_: IOException) {
            // corpo truncado: devolve o que deu para descompactar
        }
        return out.toByteArray()
    }
}

data class ParsedCookie(
    val name: String,
    val value: String,
    val attributes: List<Pair<String, String>> = emptyList(),
)

object Cookies {
    /** Cookies enviados pelo Chrome (header Cookie). */
    fun fromRequest(headers: List<Pair<String, String>>): List<ParsedCookie> =
        headers.filter { it.first.equals("cookie", ignoreCase = true) }.flatMap { (_, v) ->
            v.split(';').mapNotNull { part ->
                val t = part.trim()
                if (t.isEmpty()) null
                else {
                    val i = t.indexOf('=')
                    if (i < 0) ParsedCookie(t, "") else ParsedCookie(t.substring(0, i).trim(), t.substring(i + 1).trim())
                }
            }
        }

    /** Cookies definidos pelo site (headers Set-Cookie), com atributos. */
    fun fromSetCookie(headers: List<Pair<String, String>>): List<ParsedCookie> =
        headers.filter { it.first.equals("set-cookie", ignoreCase = true) }.map { (_, v) ->
            val parts = v.split(';')
            val first = parts[0].trim()
            val i = first.indexOf('=')
            val name = if (i < 0) first else first.substring(0, i).trim()
            val value = if (i < 0) "" else first.substring(i + 1).trim()
            val attrs = parts.drop(1).mapNotNull { a ->
                val t = a.trim()
                if (t.isEmpty()) null
                else {
                    val j = t.indexOf('=')
                    if (j < 0) t to "" else t.substring(0, j).trim() to t.substring(j + 1).trim()
                }
            }
            ParsedCookie(name, value, attrs)
        }
}
