package com.captura.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.captura.app.data.Classify
import com.captura.app.data.HttpExchange
import com.captura.app.data.ResourceType

private class HostStat(val host: String, val count: Int, val bytes: Long, val errors: Int)

private class Stats(
    val total: Int,
    val errors: Int,
    val down: Long,
    val up: Long,
    val avg: Long,
    val slowest: HttpExchange?,
    val https: Int,
    val status: List<Pair<String, Int>>,
    val types: List<Pair<ResourceType, Int>>,
    val hosts: List<HostStat>,
)

private fun computeStats(all: List<HttpExchange>): Stats {
    val done = all.filter { it.durationMs != null }
    return Stats(
        total = all.size,
        errors = all.count { Classify.isError(it) },
        down = all.sumOf { it.responseBodySize },
        up = all.sumOf { it.requestBodySize },
        avg = if (done.isEmpty()) 0L else done.sumOf { it.durationMs ?: 0L } / done.size,
        slowest = done.maxByOrNull { it.durationMs ?: 0L },
        https = all.count { it.scheme == "https" },
        status = listOf(
            "2xx sucesso" to all.count { (it.status ?: 0) in 200..299 },
            "3xx redirecionamento" to all.count { (it.status ?: 0) in 300..399 },
            "4xx erro do cliente" to all.count { (it.status ?: 0) in 400..499 },
            "5xx erro do servidor" to all.count { (it.status ?: 0) >= 500 },
            "Falha de conexão" to all.count { it.status == null && it.error != null },
        ),
        types = all.groupingBy { Classify.typeOf(it) }.eachCount().toList().sortedByDescending { it.second },
        hosts = all.groupBy { it.host }.map { (h, list) ->
            HostStat(h, list.size, list.sumOf { it.responseBodySize }, list.count { Classify.isError(it) })
        }.sortedByDescending { it.count }.take(15),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsScreen(all: List<HttpExchange>, onBack: () -> Unit, onFilterHost: (String) -> Unit) {
    val stats = remember(all) { computeStats(all) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Estatísticas") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(12.dp)
        ) {
            if (stats.total == 0) {
                Text("Ainda não há requisições capturadas.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                StatsContent(stats, onFilterHost)
            }
            Spacer(Modifier.size(48.dp))
        }
    }
}

@Composable
private fun StatsContent(stats: Stats, onFilterHost: (String) -> Unit) {
            Row {
                StatTile("Requisições", stats.total.toString(), Modifier.weight(1f))
                StatTile("Com erro", stats.errors.toString(), Modifier.weight(1f))
            }
            Row {
                StatTile("Baixado", Fmt.bytes(stats.down), Modifier.weight(1f))
                StatTile("Enviado", Fmt.bytes(stats.up), Modifier.weight(1f))
            }
            Row {
                StatTile("Tempo médio", Fmt.duration(stats.avg), Modifier.weight(1f))
                StatTile("HTTPS", "${stats.https * 100 / stats.total}%", Modifier.weight(1f))
            }
            stats.slowest?.let { s ->
                Text(
                    "Mais lenta: ${Fmt.duration(s.durationMs)} — ${s.host}${s.path.take(60)}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(4.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Section("Status")
            val maxStatus = stats.status.maxOf { it.second }.coerceAtLeast(1)
            stats.status.forEach { (label, n) -> BarRow(label, n.toString(), n.toFloat() / maxStatus) }

            Section("Tipos")
            val maxType = stats.types.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
            stats.types.forEach { (t: ResourceType, n) -> BarRow(t.label, n.toString(), n.toFloat() / maxType) }

            Section("Hosts mais acessados (toque para filtrar)")
            val maxHost = stats.hosts.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
            stats.hosts.forEach { h ->
                BarRow(
                    label = h.host,
                    value = "${h.count} • ${Fmt.bytes(h.bytes)}" + if (h.errors > 0) " • ${h.errors} erro(s)" else "",
                    fraction = h.count.toFloat() / maxHost,
                    onClick = { onFilterHost(h.host) }
                )
            }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier) {
    Card(modifier.padding(4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.size(16.dp))
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.size(6.dp))
}

@Composable
private fun BarRow(label: String, value: String, fraction: Float, onClick: (() -> Unit)? = null) {
    val base = Modifier.fillMaxWidth()
    Column((if (onClick != null) base.clickable(onClick = onClick) else base).padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium)
            Text(value, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(
            Modifier.fillMaxWidth().height(6.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(3.dp))
        ) {
            Box(
                Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).height(6.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp))
            )
        }
    }
}

