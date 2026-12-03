package com.captura.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/**
 * Preferências salvas: modo "somente Chrome" e as regras de hosts.
 *  - Bloquear: o proxy responde 403 e a requisição não chega ao servidor.
 *  - Não descriptografar: o HTTPS passa direto (túnel), útil para sites/apps que não aceitam a CA.
 * "exemplo.com" vale também para os subdomínios; "*.exemplo.com" idem.
 */
object Settings {
    private const val KEY_BLOCKED = "blocked_hosts"
    private const val KEY_BYPASS = "bypass_hosts"
    private const val KEY_CHROME_ONLY = "chrome_only"

    private var prefs: SharedPreferences? = null

    private val _blocked = MutableStateFlow<List<String>>(emptyList())
    val blocked: StateFlow<List<String>> = _blocked

    private val _bypass = MutableStateFlow<List<String>>(emptyList())
    val bypass: StateFlow<List<String>> = _bypass

    @Synchronized
    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("captura", Context.MODE_PRIVATE)
        prefs = p
        _blocked.value = load(p, KEY_BLOCKED)
        _bypass.value = load(p, KEY_BYPASS)
    }

    var chromeOnly: Boolean
        get() = prefs?.getBoolean(KEY_CHROME_ONLY, true) ?: true
        set(v) { prefs?.edit()?.putBoolean(KEY_CHROME_ONLY, v)?.apply() }

    fun addBlocked(input: String): Boolean = add(_blocked, KEY_BLOCKED, input)
    fun removeBlocked(host: String) = remove(_blocked, KEY_BLOCKED, host)
    fun addBypass(input: String): Boolean = add(_bypass, KEY_BYPASS, input)
    fun removeBypass(host: String) = remove(_bypass, KEY_BYPASS, host)

    fun isBlocked(host: String) = matches(host, _blocked.value)
    fun isBypassed(host: String) = matches(host, _bypass.value)

    /** Aceita "https://site.com/caminho", "site.com:443", "*.site.com"… e devolve só o host. */
    fun normalize(input: String): String? {
        var s = input.trim().lowercase(Locale.ROOT)
        s = s.removePrefix("https://").removePrefix("http://")
        s = s.substringBefore('/').substringBefore('?')
        if (!s.startsWith("[")) s = s.substringBefore(':')
        s = s.trim('.')
        return s.ifEmpty { null }
    }

    fun matches(host: String, patterns: List<String>): Boolean {
        if (patterns.isEmpty()) return false
        val h = host.lowercase(Locale.ROOT)
        return patterns.any { p ->
            val base = p.removePrefix("*.")
            h == base || h.endsWith(".$base")
        }
    }

    @Synchronized
    private fun add(flow: MutableStateFlow<List<String>>, key: String, input: String): Boolean {
        val n = normalize(input) ?: return false
        if (n in flow.value) return false
        flow.value = (flow.value + n).sorted()
        save(key, flow.value)
        return true
    }

    @Synchronized
    private fun remove(flow: MutableStateFlow<List<String>>, key: String, host: String) {
        flow.value = flow.value - host
        save(key, flow.value)
    }

    private fun load(p: SharedPreferences, key: String): List<String> =
        (p.getString(key, "") ?: "").split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    private fun save(key: String, list: List<String>) {
        prefs?.edit()?.putString(key, list.joinToString("\n"))?.apply()
    }
}
