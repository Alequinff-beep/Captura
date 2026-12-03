package com.captura.app.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.captura.app.cert.CertManager
import com.captura.app.data.Classify
import com.captura.app.data.DownloadsSaver
import com.captura.app.data.Exporters
import com.captura.app.data.HttpExchange
import com.captura.app.data.ResourceType
import com.captura.app.data.Settings
import com.captura.app.data.TrafficStore
import com.captura.app.vpn.CaptureVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListScreen(
    activity: MainActivity,
    all: List<HttpExchange>,
    running: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    type: ResourceType,
    onType: (ResourceType) -> Unit,
    onOpen: (Long) -> Unit,
    onNavigate: (Screen) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var chromeOnly by remember { mutableStateOf(Settings.chromeOnly) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmRegen by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val status by CaptureVpnService.status.collectAsState()
    val paused by TrafficStore.paused.collectAsState()

    // Tipo de cada requisição calculado uma vez por atualização da lista.
    val types = remember(all) { all.associate { it.id to Classify.typeOf(it) } }
    val counts = remember(all, types) {
        ResourceType.values().associateWith { t ->
            all.count { Classify.matches(it, t, types[it.id] ?: ResourceType.OTHER) }
        }
    }
    val filtered = remember(all, query, type, types) {
        val q = query.trim()
        all.asReversed().filter { e ->
            Classify.matches(e, type, types[e.id] ?: ResourceType.OTHER) && (q.isEmpty() || matchesQuery(e, q))
        }
    }

    fun saveCa() {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                CertManager.ensureInit(ctx.applicationContext)
                DownloadsSaver.save(ctx, "Captura_CA.crt", "application/x-x509-ca-cert", CertManager.caDer())
            }
            Toast.makeText(
                ctx,
                if (ok) "Salvo em Downloads/Captura_CA.crt" else "Não foi possível salvar o certificado",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Captura") },
                actions = {
                    IconButton(onClick = { onNavigate(Screen.Composer(null)) }) {
                        Icon(Icons.Filled.Add, "Nova requisição")
                    }
                    IconButton(onClick = { if (all.isNotEmpty()) confirmClear = true }) {
                        Icon(Icons.Filled.Delete, "Limpar lista")
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, "Mais opções") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(if (paused) "Retomar gravação" else "Pausar gravação") },
                                onClick = { menuOpen = false; TrafficStore.setPaused(!paused) }
                            )
                            DropdownMenuItem(text = { Text("Nova requisição") }, onClick = {
                                menuOpen = false; onNavigate(Screen.Composer(null))
                            })
                            DropdownMenuItem(text = { Text("Regras de hosts") }, onClick = {
                                menuOpen = false; onNavigate(Screen.Rules)
                            })
                            DropdownMenuItem(text = { Text("Estatísticas") }, onClick = {
                                menuOpen = false; onNavigate(Screen.Stats)
                            })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Exportar lista filtrada em HAR") }, onClick = {
                                menuOpen = false
                                val snapshot = filtered.reversed()
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        val name = "captura_${System.currentTimeMillis()}.har"
                                        DownloadsSaver.save(ctx, name, "application/octet-stream",
                                            Exporters.toHar(snapshot).toByteArray())
                                    }
                                    Toast.makeText(ctx, if (ok) "HAR salvo em Downloads (${snapshot.size} requisições)" else "Falha ao exportar",
                                        Toast.LENGTH_LONG).show()
                                }
                            })
                            DropdownMenuItem(text = { Text("Salvar certificado CA") }, onClick = {
                                menuOpen = false; saveCa()
                            })
                            DropdownMenuItem(text = { Text("Gerar novo certificado CA") }, onClick = {
                                menuOpen = false; confirmRegen = true
                            })
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { if (running) activity.stopCapture() else activity.requestStart(chromeOnly) },
                icon = { Icon(if (running) Icons.Filled.Close else Icons.Filled.PlayArrow, null) },
                text = { Text(if (running) "Parar" else "Iniciar captura") }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 96.dp)
        ) {
            item { CertificateCard(activity, onSave = { saveCa() }) }
            if (paused) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Gravação pausada: o Chrome continua funcionando, mas nada novo entra na lista.",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall
                            )
                            TextButton(onClick = { TrafficStore.setPaused(false) }) { Text("Retomar") }
                        }
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Somente Chrome", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (running) status.ifBlank { "Capturando…" }
                            else if (chromeOnly) "Só o Chrome passa pelo proxy"
                            else "Todos os apps (alguns podem falhar no HTTPS)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = chromeOnly,
                        onCheckedChange = { chromeOnly = it; Settings.chromeOnly = it },
                        enabled = !running
                    )
                }
            }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQuery,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    singleLine = true,
                    placeholder = { Text("Buscar em URL, status, headers, cookies") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Filled.Clear, "Limpar") }
                    }
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(ResourceType.values().toList(), key = { it.name }) { t ->
                        FilterChip(
                            selected = type == t,
                            onClick = { onType(t) },
                            label = { Text("${t.label} ${counts[t] ?: 0}") }
                        )
                    }
                }
                Text(
                    "${filtered.size} de ${all.size} requisições",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider()
            }
            if (filtered.isEmpty()) {
                item {
                    Text(
                        when {
                            all.isNotEmpty() -> "Nada corresponde ao filtro."
                            running -> "Aguardando requisições… abra um site no Chrome."
                            else -> "Toque em “Iniciar captura” e depois use o Chrome."
                        },
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(filtered, key = { it.id }) { e -> ExchangeRow(e) { onOpen(e.id) } }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Limpar a lista?") },
            text = { Text("As ${all.size} requisições capturadas serão apagadas.") },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; TrafficStore.clear() }) { Text("Limpar") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancelar") } }
        )
    }

    if (confirmRegen) {
        AlertDialog(
            onDismissRequest = { confirmRegen = false },
            title = { Text("Gerar novo certificado?") },
            text = { Text("O certificado atual deixará de funcionar. Você precisará salvar e instalar o novo nas Configurações. Pare a captura antes.") },
            confirmButton = {
                TextButton(enabled = !running, onClick = {
                    confirmRegen = false
                    scope.launch {
                        withContext(Dispatchers.IO) { CertManager.regenerate(ctx.applicationContext) }
                        activity.resumeTick.intValue++
                        Toast.makeText(ctx, "Novo certificado gerado", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Gerar") }
            },
            dismissButton = { TextButton(onClick = { confirmRegen = false }) { Text("Cancelar") } }
        )
    }
}

/** Busca em URL, método, status, marcador, valores de headers (inclui cookies) e erro. */
private fun matchesQuery(e: HttpExchange, q: String): Boolean {
    if (e.url.contains(q, ignoreCase = true)) return true
    if (e.method.equals(q, ignoreCase = true)) return true
    if (e.status?.toString() == q) return true
    if (e.tag?.contains(q, ignoreCase = true) == true) return true
    if (e.error?.contains(q, ignoreCase = true) == true) return true
    if (e.requestHeaders.any { it.second.contains(q, ignoreCase = true) || it.first.equals(q, ignoreCase = true) }) return true
    if (e.responseHeaders.any { it.second.contains(q, ignoreCase = true) || it.first.equals(q, ignoreCase = true) }) return true
    return false
}

@Composable
private fun CertificateCard(activity: MainActivity, onSave: () -> Unit) {
    val ctx = LocalContext.current
    var installed by remember { mutableStateOf<Boolean?>(null) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val tick = activity.resumeTick.intValue
    LaunchedEffect(tick) {
        installed = withContext(Dispatchers.IO) {
            runCatching {
                CertManager.ensureInit(ctx.applicationContext)
                CertManager.isInstalledInUserStore()
            }.getOrDefault(false)
        }
    }
    val ok = installed == true
    Card(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (ok) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(if (ok) Icons.Filled.Lock else Icons.Filled.Warning, null)
                Spacer(Modifier.width(12.dp))
                Text(
                    when (installed) {
                        true -> "Certificado CA instalado"
                        false -> "Certificado CA não instalado: o HTTPS não será lido"
                        null -> "Verificando certificado…"
                    },
                    modifier = Modifier.weight(1f),
                    fontWeight = FontWeight.SemiBold
                )
                Text(if (expanded || installed == false) "▲" else "▼")
            }
            if (expanded || installed == false) {
                Spacer(Modifier.size(8.dp))
                Text(
                    "1. Toque em “Salvar certificado”. O arquivo Captura_CA.crt vai para a pasta Downloads.\n" +
                        "2. Toque em “Abrir Configurações” e vá em Segurança → Mais configurações de segurança → " +
                        "Criptografia e credenciais → Instalar um certificado → Certificado de CA.\n" +
                        "3. Confirme o aviso, escolha Captura_CA.crt em Downloads e pronto.\n\n" +
                        "Samsung: Biometria e segurança → Outras configurações de segurança → " +
                        "Instalar do armazenamento do dispositivo → Certificado CA.\n" +
                        "Se não achar, pesquise “certificado CA” na busca das Configurações.\n\n" +
                        "Depois, feche e abra o Chrome.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.size(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onSave) { Text("Salvar certificado") }
                    OutlinedButton(onClick = { openCertificateSettings(ctx) }) { Text("Abrir Configurações") }
                }
            }
        }
    }
}

@Composable
private fun ExchangeRow(e: HttpExchange, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Column(Modifier.width(72.dp)) {
            Text(
                e.method,
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                modifier = Modifier
                    .background(methodColor(e.method), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
            Spacer(Modifier.size(4.dp))
            Text(statusText(e), color = statusColor(e), fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            e.tag?.let { tag ->
                Spacer(Modifier.size(4.dp))
                Text(
                    tag,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    maxLines = 1,
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                (if (e.scheme == "https") "🔒 " else "") + e.host,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                e.path.ifEmpty { "/" },
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val ct = e.responseHeader("Content-Type")?.substringBefore(';') ?: ""
            Text(
                listOf(
                    Fmt.time(e.startedAt),
                    Fmt.duration(e.durationMs),
                    if (e.status != null) Fmt.bytes(e.responseBodySize) else "",
                    ct,
                    if (e.isWebSocket) "WebSocket" else ""
                ).filter { it.isNotBlank() }.joinToString(" • "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
    HorizontalDivider()
}
