package com.captura.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicLong

/** Uma requisição capturada e sua resposta. */
data class HttpExchange(
    val id: Long,
    val startedAt: Long,
    val method: String,
    val url: String,
    val scheme: String,
    val host: String,
    val path: String,
    val requestProtocol: String,
    val requestHeaders: List<Pair<String, String>>,
    val requestBody: ByteArray = ByteArray(0),
    val requestBodySize: Long = 0,
    val status: Int? = null,
    val statusMessage: String = "",
    val responseProtocol: String = "",
    val responseHeaders: List<Pair<String, String>> = emptyList(),
    val responseBody: ByteArray = ByteArray(0),
    val responseBodySize: Long = 0,
    val responseBodyTruncated: Boolean = false,
    val durationMs: Long? = null,
    val tlsInfo: String = "",
    val remoteNote: String = "",
    val error: String? = null,
    val isWebSocket: Boolean = false,
    /** Marcador exibido na lista: "Repetida", "Editada", "Bloqueada", "Túnel"… */
    val tag: String? = null,
) {
    fun requestHeader(name: String): String? =
        requestHeaders.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    fun responseHeader(name: String): String? =
        responseHeaders.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    // Igualdade por identidade: cada atualização cria um objeto novo (bom para o Compose).
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = id.hashCode()
}

object TrafficStore {
    private const val MAX_ITEMS = 3000
    private val ids = AtomicLong(0)
    private val _items = MutableStateFlow<List<HttpExchange>>(emptyList())
    val items: StateFlow<List<HttpExchange>> = _items

    private val _paused = MutableStateFlow(false)
    /** Gravação pausada: o tráfego continua passando, mas não entra na lista. */
    val paused: StateFlow<Boolean> = _paused

    fun setPaused(value: Boolean) { _paused.value = value }

    fun nextId(): Long = ids.incrementAndGet()

    fun get(id: Long): HttpExchange? {
        val list = _items.value
        val idx = list.binarySearchBy(id) { it.id }
        return if (idx >= 0) list[idx] else null
    }

    fun add(e: HttpExchange, force: Boolean = false) = synchronized(this) {
        if (_paused.value && !force) return@synchronized
        val list = _items.value
        val trimmed = if (list.size >= MAX_ITEMS) list.drop(list.size - MAX_ITEMS + 1) else list
        _items.value = trimmed + e
    }

    fun update(id: Long, transform: (HttpExchange) -> HttpExchange) = synchronized(this) {
        val list = _items.value
        // Os ids são crescentes: busca binária em vez de percorrer a lista toda.
        val idx = list.binarySearchBy(id) { it.id }
        if (idx < 0) return@synchronized
        val copy = ArrayList(list)
        copy[idx] = try { transform(list[idx]) } catch (_: Exception) { list[idx] }
        _items.value = copy
    }

    fun clear() = synchronized(this) { _items.value = emptyList() }
}
