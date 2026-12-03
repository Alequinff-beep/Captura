package com.captura.app.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.captura.app.CapturaApp
import com.captura.app.data.ResourceType
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.captura.app.cert.CertManager
import com.captura.app.data.TrafficStore
import com.captura.app.vpn.CaptureVpnService

class MainActivity : ComponentActivity() {

    /** Incrementa a cada onResume: usado para reverificar se o certificado foi instalado. */
    val resumeTick = mutableIntStateOf(0)
    private var pendingChromeOnly = true

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) startCapture()
        else Toast.makeText(this, "Permissão de VPN negada", Toast.LENGTH_LONG).show()
    }
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        Thread { CertManager.ensureInit(applicationContext) }.start()
        setContent { CapturaTheme { AppRoot(this) } }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
    }

    fun requestStart(chromeOnly: Boolean) {
        pendingChromeOnly = chromeOnly
        val consent = VpnService.prepare(this)
        if (consent != null) vpnPermission.launch(consent) else startCapture()
    }

    private fun startCapture() {
        try {
            startService(
                Intent(this, CaptureVpnService::class.java)
                    .setAction(CaptureVpnService.ACTION_START)
                    .putExtra(CaptureVpnService.EXTRA_CHROME_ONLY, pendingChromeOnly)
            )
            Toast.makeText(this, "Captura iniciada. Se o Chrome já estava aberto, feche e abra de novo.", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Não foi possível iniciar: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun stopCapture() {
        try {
            startService(Intent(this, CaptureVpnService::class.java).setAction(CaptureVpnService.ACTION_STOP))
        } catch (e: Exception) {
            Toast.makeText(this, "Não foi possível parar: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** Erro salvo da última vez que o app fechou sozinho (ou null). */
    fun readLastCrash(): String? = try {
        val f = CapturaApp.crashFile(application)
        if (f.exists()) f.readText() else null
    } catch (_: Exception) {
        null
    }

    fun clearLastCrash() {
        try { CapturaApp.crashFile(application).delete() } catch (_: Exception) { }
    }
}

@Composable
fun AppRoot(activity: MainActivity) {
    var crash by remember { mutableStateOf(activity.readLastCrash()) }
    val clipboard = LocalClipboardManager.current
    crash?.let { text ->
        AlertDialog(
            onDismissRequest = { },
            title = { Text("O app fechou da última vez") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text("Copie o erro abaixo e mande para quem está desenvolvendo o app:")
                    Text(text, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(text))
                    Toast.makeText(activity, "Erro copiado", Toast.LENGTH_SHORT).show()
                }) { Text("Copiar") }
            },
            dismissButton = {
                TextButton(onClick = { activity.clearLastCrash(); crash = null }) { Text("Fechar") }
            }
        )
    }
    val stack = remember { mutableStateListOf<Screen>(Screen.Home) }
    var query by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf(ResourceType.ALL) }
    val all by TrafficStore.items.collectAsState()
    val running by CaptureVpnService.running.collectAsState()

    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun home() { while (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun filterHost(host: String) { query = host; type = ResourceType.ALL; home() }

    BackHandler(enabled = stack.size > 1) { pop() }

    when (val screen = stack.last()) {
        Screen.Home -> ListScreen(
            activity = activity,
            all = all,
            running = running,
            query = query,
            onQuery = { query = it },
            type = type,
            onType = { type = it },
            onOpen = { push(Screen.Detail(it)) },
            onNavigate = { push(it) },
        )
        is Screen.Detail -> {
            val idx = all.binarySearchBy(screen.id) { it.id }
            if (idx < 0) {
                LaunchedEffect(screen.id) { pop() }
            } else {
                DetailScreen(
                    e = all[idx],
                    onBack = { pop() },
                    onOpenExchange = { push(Screen.Detail(it)) },
                    onEdit = { push(Screen.Composer(screen.id)) },
                    onFilterHost = { filterHost(it) },
                )
            }
        }
        is Screen.Composer -> ComposerScreen(
            source = screen.sourceId?.let { TrafficStore.get(it) },
            onBack = { pop() },
            onSent = { id -> pop(); push(Screen.Detail(id)) },
        )
        Screen.Rules -> RulesScreen(onBack = { pop() })
        Screen.Stats -> StatsScreen(all = all, onBack = { pop() }, onFilterHost = { filterHost(it) })
    }
}

/** Telas do app (pilha simples de navegação). */
sealed interface Screen {
    data object Home : Screen
    data class Detail(val id: Long) : Screen
    data class Composer(val sourceId: Long?) : Screen
    data object Rules : Screen
    data object Stats : Screen
}

@Composable
fun CapturaTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val dark = isSystemInDarkTheme()
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(ctx)
        Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
