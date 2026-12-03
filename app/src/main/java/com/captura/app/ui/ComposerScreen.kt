package com.captura.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.captura.app.data.BodyDecoder
import com.captura.app.data.HttpExchange
import com.captura.app.data.Replayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val METHODS = listOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS")

/** Editar e reenviar uma requisição capturada, ou montar uma nova do zero. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposerScreen(source: HttpExchange?, onBack: () -> Unit, onSent: (Long) -> Unit) {
    val scope = rememberCoroutineScope()

    // Corpo binário não dá para editar como texto: é reenviado como está.
    val binaryBody: ByteArray? = remember(source?.id) {
        source?.let { s ->
            s.requestBody.takeIf { it.isNotEmpty() && !BodyDecoder.isText(s.requestHeader("Content-Type"), it) }
        }
    }
    var method by rememberSaveable { mutableStateOf(source?.method ?: "GET") }
    var url by rememberSaveable { mutableStateOf(source?.url ?: "https://") }
    var headersText by rememberSaveable {
        mutableStateOf(
            source?.requestHeaders?.joinToString("\n") { (n, v) -> "$n: $v" }
                ?: "User-Agent: Mozilla/5.0 (Linux; Android) Captura\nAccept: */*"
        )
    }
    var bodyText by rememberSaveable {
        mutableStateOf(
            if (source != null && binaryBody == null && source.requestBody.isNotEmpty())
                String(source.requestBody, BodyDecoder.charset(source.requestHeader("Content-Type")))
            else ""
        )
    }
    var sending by remember { mutableStateOf(false) }

    fun send() {
        if (sending) return
        sending = true
        val headers = headersText.lines().mapNotNull { line ->
            val i = line.indexOf(':')
            if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
        }.filter { it.first.isNotEmpty() }
        val body = binaryBody ?: bodyText.toByteArray(Charsets.UTF_8)
        val tag = if (source == null) "Nova" else "Editada"
        scope.launch {
            val id = withContext(Dispatchers.IO) { Replayer.send(method, url, headers, body, tag) }
            sending = false
            onSent(id)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (source == null) "Nova requisição" else "Editar e reenviar") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
                },
                actions = {
                    IconButton(onClick = { send() }, enabled = !sending) { Icon(Icons.Filled.Send, "Enviar") }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Método", style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(METHODS) { m ->
                    FilterChip(selected = method == m, onClick = { method = m }, label = { Text(m) })
                }
            }
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("URL") },
                modifier = Modifier.fillMaxWidth(),
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            )
            OutlinedTextField(
                value = headersText,
                onValueChange = { headersText = it },
                label = { Text("Cabeçalhos (um por linha: Nome: valor)") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            )
            if (binaryBody != null) {
                Text(
                    "Corpo binário de ${binaryBody.size} bytes: será reenviado sem alteração.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                OutlinedTextField(
                    value = bodyText,
                    onValueChange = { bodyText = it },
                    label = { Text("Corpo (opcional)") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                )
            }
            Text(
                "Dica: edite o header Cookie para testar outra sessão. O app reenvia direto ao servidor " +
                    "e o resultado aparece na lista com o marcador “${if (source == null) "Nova" else "Editada"}”.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = { send() }, enabled = !sending, modifier = Modifier.fillMaxWidth()) {
                Text(if (sending) "Enviando…" else "Enviar requisição")
            }
            Spacer(Modifier.size(48.dp))
        }
    }
}
