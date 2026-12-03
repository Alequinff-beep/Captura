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
        startService(
            Intent(this, CaptureVpnService::class.java)
                .setAction(CaptureVpnService.ACTION_START)
                .putExtra(CaptureVpnService.EXTRA_CHROME_ONLY, pendingChromeOnly)
        )
        Toast.makeText(this, "Captura iniciada. Se o Chrome já estava aberto, feche e abra de novo.", Toast.LENGTH_LONG).show()
    }

    fun stopCapture() {
        startService(Intent(this, CaptureVpnService::class.java).setAction(CaptureVpnService.ACTION_STOP))
    }
}

@Composable
fun AppRoot(activity: MainActivity) {
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    val all by TrafficStore.items.collectAsState()
    val running by CaptureVpnService.running.collectAsState()
    val selected = selectedId?.let { id -> all.firstOrNull { it.id == id } }
    if (selected != null) {
        BackHandler { selectedId = null }
        DetailScreen(selected, onBack = { selectedId = null })
    } else {
        ListScreen(activity, all, running, onOpen = { selectedId = it })
    }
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
