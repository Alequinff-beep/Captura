package com.captura.app.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.captura.app.data.Settings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RulesScreen(onBack: () -> Unit) {
    val blocked by Settings.blocked.collectAsState()
    val bypass by Settings.bypass.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Regras de hosts") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(12.dp)
        ) {
            Text(
                "As regras valem na hora, sem reiniciar a captura. “site.com” também vale para os subdomínios " +
                    "(www.site.com, api.site.com…). Você também pode adicionar pelo menu ⋮ de qualquer requisição.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            RuleSection(
                title = "Bloquear",
                description = "O Chrome recebe 403 e nada é enviado ao servidor. Bom para cortar anúncios, " +
                    "rastreadores ou testar como o site se comporta sem um serviço.",
                items = blocked,
                onAdd = { Settings.addBlocked(it) },
                onRemove = { Settings.removeBlocked(it) }
            )
            RuleSection(
                title = "Não descriptografar (túnel)",
                description = "O HTTPS desse host passa direto, sem ser lido. Use para sites que dão erro " +
                    "de certificado, ou quando você não quer ver aquele tráfego.",
                items = bypass,
                onAdd = { Settings.addBypass(it) },
                onRemove = { Settings.removeBypass(it) }
            )
            Spacer(Modifier.size(48.dp))
        }
    }
}

@Composable
private fun RuleSection(
    title: String,
    description: String,
    items: List<String>,
    onAdd: (String) -> Boolean,
    onRemove: (String) -> Unit,
) {
    val ctx = LocalContext.current
    var input by rememberSaveable(title) { mutableStateOf("") }
    Spacer(Modifier.size(16.dp))
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    Text(description, style = MaterialTheme.typography.bodySmall)
    Spacer(Modifier.size(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            singleLine = true,
            placeholder = { Text("exemplo.com") },
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Button(onClick = {
            if (onAdd(input)) input = ""
            else Toast.makeText(ctx, "Host inválido ou já está na lista", Toast.LENGTH_SHORT).show()
        }) { Text("Adicionar") }
    }
    Spacer(Modifier.size(8.dp))
    Card(Modifier.fillMaxWidth()) {
        if (items.isEmpty()) {
            Text(
                "Nenhum host.",
                modifier = Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        items.forEachIndexed { i, host ->
            if (i > 0) HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(host, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                IconButton(onClick = { onRemove(host) }) { Icon(Icons.Filled.Delete, "Remover $host") }
            }
        }
    }
}
