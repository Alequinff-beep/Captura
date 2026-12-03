package com.captura.app.ui

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import com.captura.app.data.Replayer
import com.captura.app.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.captura.app.data.BodyDecoder
import com.captura.app.data.Cookies
import com.captura.app.data.Exporters
import com.captura.app.data.HttpExchange
import com.captura.app.data.ParsedCookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    e: HttpExchange,
    onBack: () -> Unit,
    onOpenExchange: (Long) -> Unit,
    onEdit: () -> Unit,
    onFilterHost: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var copyMenuOpen by remember { mutableStateOf(false) }
    val tabs = listOf("Geral", "Requisição", "Resposta", "Cookies")
    val canReplay = Replayer.canReplay(e)

    fun copy(label: String, text: String) {
        clipboard.setText(AnnotatedString(text))
        Toast.makeText(ctx, "$label copiado", Toast.LENGTH_SHORT).show()
    }

    fun replay() {
        Toast.makeText(ctx, "Reenviando…", Toast.LENGTH_SHORT).show()
        scope.launch {
            val id = withContext(Dispatchers.IO) {
                Replayer.send(e.method, e.url, e.requestHeaders, e.requestBody, "Repetida")
            }
            onOpenExchange(id)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("${e.method}  ${statusText(e)}", style = MaterialTheme.typography.titleMedium)
                        Text(e.host, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
                },
                actions = {
                    if (canReplay) {
                        IconButton(onClick = { replay() }) { Icon(Icons.Filled.Refresh, "Repetir requisição") }
                        IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, "Editar e reenviar") }
                    }
                    Box {
                        IconButton(onClick = { copyMenuOpen = true }) { Icon(Icons.Filled.Share, "Copiar e compartilhar") }
                        DropdownMenu(expanded = copyMenuOpen, onDismissRequest = { copyMenuOpen = false }) {
                            DropdownMenuItem(text = { Text("Copiar URL") }, onClick = {
                                copyMenuOpen = false; copy("URL", e.url)
                            })
                            DropdownMenuItem(text = { Text("Copiar como cURL") }, onClick = {
                                copyMenuOpen = false; copy("cURL", Exporters.toCurl(e))
                            })
                            DropdownMenuItem(text = { Text("Copiar como fetch (JavaScript)") }, onClick = {
                                copyMenuOpen = false; copy("fetch", Exporters.toFetch(e))
                            })
                            DropdownMenuItem(text = { Text("Copiar como Python (requests)") }, onClick = {
                                copyMenuOpen = false; copy("Código Python", Exporters.toPython(e))
                            })
                            DropdownMenuItem(text = { Text("Copiar requisição HTTP bruta") }, onClick = {
                                copyMenuOpen = false; copy("Requisição", Exporters.toRawRequest(e))
                            })
                            DropdownMenuItem(text = { Text("Copiar resposta HTTP bruta") }, onClick = {
                                copyMenuOpen = false; copy("Resposta", Exporters.toRawResponse(e))
                            })
                            DropdownMenuItem(text = { Text("Copiar corpo da resposta") }, onClick = {
                                copyMenuOpen = false; copy("Corpo", Exporters.responseBodyText(e))
                            })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Compartilhar tudo") }, onClick = {
                                copyMenuOpen = false
                                shareText(ctx, "${e.method} ${e.url}", Exporters.toText(e))
                            })
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, "Mais opções") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Mostrar só ${e.host}") }, onClick = {
                                menuOpen = false; onFilterHost(e.host)
                            })
                            DropdownMenuItem(text = { Text("Bloquear ${e.host}") }, onClick = {
                                menuOpen = false
                                val added = Settings.addBlocked(e.host)
                                Toast.makeText(ctx, if (added) "Bloqueado. Veja em Regras de hosts." else "Esse host já está nas regras",
                                    Toast.LENGTH_LONG).show()
                            })
                            DropdownMenuItem(text = { Text("Não descriptografar ${e.host}") }, onClick = {
                                menuOpen = false
                                val added = Settings.addBypass(e.host)
                                Toast.makeText(ctx, if (added) "O HTTPS desse host vai passar direto" else "Esse host já está nas regras",
                                    Toast.LENGTH_LONG).show()
                            })
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                tabs.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) }
            }
            key(tab) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)
                ) {
                    SelectionContainer {
                        Column {
                            when (tab) {
                                0 -> OverviewTab(e)
                                1 -> RequestTab(e)
                                2 -> ResponseTab(e)
                                else -> CookiesTab(e)
                            }
                        }
                    }
                    Spacer(Modifier.size(48.dp))
                }
            }
        }
    }
}

@Composable
private fun OverviewTab(e: HttpExchange) {
    KV("URL", e.url)
    KV("Método", e.method)
    e.tag?.let { KV("Marcador", it) }
    KV("Status", e.status?.let { "$it ${e.statusMessage}" } ?: if (e.error != null) "Falhou" else "Aguardando…")
    e.error?.let { KV("Erro", it, isError = true) }
    KV("Host", e.host)
    KV("Protocolo (Chrome → app)", e.requestProtocol)
    if (e.responseProtocol.isNotEmpty()) KV("Protocolo (app → servidor)", e.responseProtocol)
    if (e.tlsInfo.isNotEmpty()) KV("TLS com o servidor", e.tlsInfo)
    KV("Início", Fmt.dateTime(e.startedAt))
    KV("Duração", Fmt.duration(e.durationMs))
    KV("Tamanho da requisição", Fmt.bytes(e.requestBodySize))
    KV("Tamanho da resposta", Fmt.bytes(e.responseBodySize) + if (e.responseBodyTruncated) " (capturado parcialmente)" else "")
    e.responseHeader("Content-Type")?.let { KV("Content-Type", it) }
    val sent = Cookies.fromRequest(e.requestHeaders).size
    val recv = Cookies.fromSetCookie(e.responseHeaders).size
    KV("Cookies", "$sent enviados • $recv recebidos (Set-Cookie)")
    if (e.remoteNote.isNotEmpty()) KV("Observação", e.remoteNote)
}

@Composable
private fun RequestTab(e: HttpExchange) {
    HeadersBlock("Cabeçalhos da requisição", "${e.method} ${e.path.ifEmpty { "/" }} ${e.requestProtocol}", e.requestHeaders)
    val query = remember(e.url) {
        e.url.toHttpUrlOrNull()?.let { u ->
            (0 until u.querySize).map { i -> u.queryParameterName(i) to (u.queryParameterValue(i) ?: "") }
        } ?: emptyList()
    }
    if (query.isNotEmpty()) {
        SectionTitle("Parâmetros da URL (${query.size})")
        query.forEach { (n, v) -> HeaderLine(n, v) }
    }
    SectionTitle("Corpo da requisição")
    BodyBlock(e.requestBody, e.requestBodySize, false, e.requestHeader("Content-Type"), null)
}

@Composable
private fun ResponseTab(e: HttpExchange) {
    if (e.status == null) {
        Text(e.error ?: "Aguardando resposta…", color = MaterialTheme.colorScheme.error)
        return
    }
    HeadersBlock("Cabeçalhos da resposta", "${e.responseProtocol} ${e.status} ${e.statusMessage}", e.responseHeaders)
    SectionTitle("Corpo da resposta")
    BodyBlock(
        e.responseBody, e.responseBodySize, e.responseBodyTruncated,
        e.responseHeader("Content-Type"), e.responseHeader("Content-Encoding")
    )
    e.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
}

@Composable
private fun CookiesTab(e: HttpExchange) {
    val sent = remember(e) { Cookies.fromRequest(e.requestHeaders) }
    val recv = remember(e) { Cookies.fromSetCookie(e.responseHeaders) }
    SectionTitle("Enviados pelo Chrome – Cookie (${sent.size})")
    if (sent.isEmpty()) Text("Nenhum cookie enviado.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    sent.forEach { CookieCard(it) }
    e.requestHeaders.filter { it.first.equals("cookie", true) }.forEach {
        SectionTitle("Header Cookie bruto")
        Text(it.second, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    }
    SectionTitle("Recebidos do site – Set-Cookie (${recv.size})")
    if (recv.isEmpty()) Text("Nenhum Set-Cookie na resposta.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    recv.forEach { CookieCard(it) }
}

@Composable
private fun CookieCard(c: ParsedCookie) {
    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(c.name, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text(c.value.ifEmpty { "(vazio)" }, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            c.attributes.forEach { (k, v) ->
                Text(
                    if (v.isEmpty()) "• $k" else "• $k: $v",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Spacer(Modifier.size(12.dp))
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    HorizontalDivider(Modifier.padding(vertical = 4.dp))
}

@Composable
private fun KV(k: String, v: String, isError: Boolean = false) {
    Column(Modifier.padding(vertical = 5.dp)) {
        Text(k, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(
            v,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun HeadersBlock(title: String, startLine: String, headers: List<Pair<String, String>>) {
    SectionTitle("$title (${headers.size})")
    Text(startLine, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    Spacer(Modifier.size(4.dp))
    headers.forEach { (n, v) -> HeaderLine(n, v) }
}

@Composable
private fun HeaderLine(name: String, value: String) {
    val color = MaterialTheme.colorScheme.primary
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold)) { append(name) }
            append(": ")
            append(value)
        },
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        modifier = Modifier.padding(vertical = 2.dp)
    )
}

@Composable
private fun BodyBlock(raw: ByteArray, totalSize: Long, truncated: Boolean, contentType: String?, contentEncoding: String?) {
    if (raw.isEmpty()) {
        Text(
            if (totalSize > 0) "(${Fmt.bytes(totalSize)} — não capturado)" else "(sem corpo)",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    val decoded = remember(raw, contentEncoding) { BodyDecoder.decode(raw, contentEncoding) }
    val info = buildString {
        append(Fmt.bytes(totalSize))
        if (decoded.size != raw.size) append(" (descompactado: ${Fmt.bytes(decoded.size.toLong())})")
        if (truncated) append(" — capturado parcialmente")
        contentEncoding?.let { append(" • $it") }
    }
    Text(info, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.size(6.dp))

    if (BodyDecoder.isImage(contentType)) {
        val bmp = remember(decoded) { decodeScaled(decoded) }
        if (bmp != null) {
            Image(
                bmp.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                contentScale = ContentScale.Fit
            )
            Text("${bmp.width} × ${bmp.height}px", style = MaterialTheme.typography.labelSmall)
            return
        }
    }
    val text = remember(decoded, contentType) {
        try {
            if (BodyDecoder.isText(contentType, decoded)) {
                val t = BodyDecoder.toText(decoded, contentType)
                if (t.length > 60_000) t.take(60_000) + "\n\n… (exibição cortada; use Compartilhar para ver o restante)" else t
            } else {
                "[binário]\n" + BodyDecoder.hexDump(decoded, 2048)
            }
        } catch (e: Throwable) {
            "(não foi possível exibir o corpo: ${e.message})"
        }
    }
    // Blocos menores renderizam muito mais rápido que um Text gigante.
    text.chunked(4000).forEach { part ->
        Text(part, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp)
    }
}

/** Decodifica a imagem reduzida (evita falta de memória com imagens grandes). */
private fun decodeScaled(bytes: ByteArray): android.graphics.Bitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
} catch (_: Throwable) {
    null
}
