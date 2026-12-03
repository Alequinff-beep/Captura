package com.captura.app.data

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Exporters {

    fun toCurl(e: HttpExchange): String {
        fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"
        val sb = StringBuilder("curl")
        if (e.method != "GET") sb.append(" -X ").append(e.method)
        sb.append(' ').append(q(e.url))
        var compressed = false
        for ((n, v) in e.requestHeaders) {
            val ln = n.lowercase(Locale.ROOT)
            if (ln in setOf("content-length", "host", "proxy-connection", "connection")) continue
            if (ln == "accept-encoding") { compressed = true; continue }
            sb.append(" \\\n  -H ").append(q("$n: $v"))
        }
        if (compressed) sb.append(" \\\n  --compressed")
        if (e.requestBody.isNotEmpty()) {
            val ct = e.requestHeader("Content-Type")
            if (BodyDecoder.isText(ct, e.requestBody)) {
                sb.append(" \\\n  --data-raw ").append(q(String(e.requestBody, BodyDecoder.charset(ct))))
            } else {
                sb.append(" \\\n  --data-binary @corpo.bin  # corpo binário de ${e.requestBody.size} bytes")
            }
        }
        return sb.toString()
    }

    /** Texto completo (requisição + resposta) para compartilhar. */
    fun toText(e: HttpExchange, maxBody: Int = 200_000): String {
        val sb = StringBuilder()
        sb.append(e.method).append(' ').append(e.url).append('\n')
        e.status?.let { sb.append("Status: ").append(it).append(' ').append(e.statusMessage).append('\n') }
        e.error?.let { sb.append("Erro: ").append(it).append('\n') }
        sb.append("\n===== REQUISIÇÃO =====\n")
        sb.append(e.method).append(' ').append(e.path).append(' ').append(e.requestProtocol).append('\n')
        e.requestHeaders.forEach { (n, v) -> sb.append(n).append(": ").append(v).append('\n') }
        sb.append('\n').append(bodyText(e.requestBody, e.requestHeader("Content-Type"), null, maxBody)).append('\n')
        sb.append("\n===== RESPOSTA =====\n")
        if (e.status != null) {
            sb.append(e.responseProtocol).append(' ').append(e.status).append(' ').append(e.statusMessage).append('\n')
            e.responseHeaders.forEach { (n, v) -> sb.append(n).append(": ").append(v).append('\n') }
            sb.append('\n').append(
                bodyText(e.responseBody, e.responseHeader("Content-Type"), e.responseHeader("Content-Encoding"), maxBody)
            ).append('\n')
        } else {
            sb.append("(sem resposta)\n")
        }
        return sb.toString()
    }

    private fun bodyText(raw: ByteArray, ct: String?, enc: String?, max: Int): String {
        if (raw.isEmpty()) return "(sem corpo)"
        val decoded = BodyDecoder.decode(raw, enc)
        if (!BodyDecoder.isText(ct, decoded)) return "[corpo binário: ${decoded.size} bytes]"
        val t = BodyDecoder.toText(decoded, ct)
        return if (t.length > max) t.take(max) + "\n… (cortado)" else t
    }

    /** Exporta tudo em HAR 1.2 (abre no Chrome DevTools, Charles, Reqable etc.). */
    fun toHar(list: List<HttpExchange>): String {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US)
        val maxBody = 1_000_000
        fun headersJson(h: List<Pair<String, String>>) = JSONArray().apply {
            h.forEach { (n, v) -> put(JSONObject().put("name", n).put("value", v)) }
        }
        fun cookiesJson(c: List<ParsedCookie>) = JSONArray().apply {
            c.forEach { ck ->
                val o = JSONObject().put("name", ck.name).put("value", ck.value)
                ck.attributes.forEach { (k, v) ->
                    when (k.lowercase(Locale.ROOT)) {
                        "path" -> o.put("path", v)
                        "domain" -> o.put("domain", v)
                        "expires" -> o.put("expires", v)
                        "httponly" -> o.put("httpOnly", true)
                        "secure" -> o.put("secure", true)
                    }
                }
                put(o)
            }
        }
        fun content(raw: ByteArray, ct: String?, enc: String?): JSONObject {
            val decoded = BodyDecoder.decode(raw, enc)
            val o = JSONObject().put("size", decoded.size).put("mimeType", ct ?: "")
            if (decoded.isEmpty()) return o
            val slice = if (decoded.size > maxBody) decoded.copyOf(maxBody) else decoded
            if (BodyDecoder.isText(ct, slice)) o.put("text", String(slice, BodyDecoder.charset(ct)))
            else o.put("text", Base64.encodeToString(slice, Base64.NO_WRAP)).put("encoding", "base64")
            return o
        }

        val entries = JSONArray()
        for (e in list) {
            val query = JSONArray()
            e.url.toHttpUrlOrNull()?.let { u ->
                for (i in 0 until u.querySize) {
                    query.put(JSONObject().put("name", u.queryParameterName(i)).put("value", u.queryParameterValue(i) ?: ""))
                }
            }
            val req = JSONObject()
                .put("method", e.method).put("url", e.url).put("httpVersion", e.requestProtocol)
                .put("headers", headersJson(e.requestHeaders))
                .put("queryString", query)
                .put("cookies", cookiesJson(Cookies.fromRequest(e.requestHeaders)))
                .put("headersSize", -1).put("bodySize", e.requestBodySize)
            if (e.requestBody.isNotEmpty()) {
                val ct = e.requestHeader("Content-Type")
                val c = content(e.requestBody, ct, null)
                req.put("postData", JSONObject().put("mimeType", ct ?: "").put("text", c.optString("text")))
            }
            val resp = JSONObject()
                .put("status", e.status ?: 0).put("statusText", e.error ?: e.statusMessage)
                .put("httpVersion", e.responseProtocol)
                .put("headers", headersJson(e.responseHeaders))
                .put("cookies", cookiesJson(Cookies.fromSetCookie(e.responseHeaders)))
                .put("content", content(e.responseBody, e.responseHeader("Content-Type"), e.responseHeader("Content-Encoding")))
                .put("redirectURL", e.responseHeader("Location") ?: "")
                .put("headersSize", -1).put("bodySize", e.responseBodySize)
            val time = e.durationMs ?: 0
            entries.put(
                JSONObject()
                    .put("startedDateTime", iso.format(Date(e.startedAt)))
                    .put("time", time)
                    .put("request", req)
                    .put("response", resp)
                    .put("cache", JSONObject())
                    .put("timings", JSONObject().put("send", 0).put("wait", time).put("receive", 0))
            )
        }
        val log = JSONObject()
            .put("version", "1.2")
            .put("creator", JSONObject().put("name", "Captura").put("version", "1.0"))
            .put("entries", entries)
        return JSONObject().put("log", log).toString(1)
    }
}

/** Salva arquivos na pasta Downloads (sem precisar de permissão de armazenamento). */
object DownloadsSaver {
    fun save(ctx: Context, name: String, mime: String, data: ByteArray): Boolean {
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
        return try {
            val os = resolver.openOutputStream(uri) ?: throw IllegalStateException("sem stream")
            os.use { it.write(data) }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            false
        }
    }
}
