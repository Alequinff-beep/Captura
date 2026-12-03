package com.captura.app.data

import java.util.Locale

enum class ResourceType(val label: String) {
    ALL("Todos"),
    API("API/JSON"),
    DOC("Documento"),
    SCRIPT("Script"),
    STYLE("CSS"),
    IMAGE("Imagem"),
    MEDIA("Mídia/Fonte"),
    OTHER("Outros"),
    ERROR("Erros"),
}

object Classify {
    private val imageExt = listOf(".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".ico", ".avif", ".bmp")
    private val mediaExt = listOf(".woff", ".woff2", ".ttf", ".otf", ".mp4", ".webm", ".mp3", ".m4a", ".m3u8", ".ts", ".ogg")

    /** Usa Content-Type, o header Sec-Fetch-Dest que o Chrome envia, e a extensão do caminho. */
    fun typeOf(e: HttpExchange): ResourceType {
        val ct = e.responseHeader("Content-Type")?.lowercase(Locale.ROOT).orEmpty()
        val dest = e.requestHeader("Sec-Fetch-Dest")?.lowercase(Locale.ROOT).orEmpty()
        val path = e.path.substringBefore('?').lowercase(Locale.ROOT)
        return when {
            e.isWebSocket -> ResourceType.API
            ct.contains("html") || dest == "document" || dest == "iframe" -> ResourceType.DOC
            ct.contains("javascript") || ct.contains("ecmascript") || dest == "script" ||
                path.endsWith(".js") || path.endsWith(".mjs") -> ResourceType.SCRIPT
            ct.contains("css") || dest == "style" || path.endsWith(".css") -> ResourceType.STYLE
            ct.startsWith("image/") || dest == "image" || imageExt.any { path.endsWith(it) } -> ResourceType.IMAGE
            ct.startsWith("video/") || ct.startsWith("audio/") || ct.contains("font") ||
                dest == "video" || dest == "audio" || dest == "font" || mediaExt.any { path.endsWith(it) } -> ResourceType.MEDIA
            ct.contains("json") || ct.contains("xml") || ct.contains("graphql") || ct.contains("protobuf") ||
                ct.contains("grpc") || ct.contains("x-www-form-urlencoded") || dest == "empty" -> ResourceType.API
            else -> ResourceType.OTHER
        }
    }

    fun isError(e: HttpExchange): Boolean = e.error != null || (e.status ?: 0) >= 400

    fun matches(e: HttpExchange, type: ResourceType, cachedType: ResourceType): Boolean = when (type) {
        ResourceType.ALL -> true
        ResourceType.ERROR -> isError(e)
        else -> cachedType == type
    }
}
