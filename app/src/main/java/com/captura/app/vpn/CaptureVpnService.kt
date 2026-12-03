package com.captura.app.vpn

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.captura.app.R
import com.captura.app.cert.CertManager
import com.captura.app.proxy.ProxyServer
import com.captura.app.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * VPN "local": não envia nada para fora. Ela só serve para dizer ao Android/Chrome
 * para usar o nosso proxy em 127.0.0.1 (VpnService.Builder.setHttpProxy).
 * Como o tráfego vai por proxy HTTP, o Chrome também desliga o QUIC/HTTP3 e usa TCP.
 */
class CaptureVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.captura.app.START"
        const val ACTION_STOP = "com.captura.app.STOP"
        const val EXTRA_CHROME_ONLY = "chrome_only"
        const val PROXY_PORT = 8899
        private const val CHANNEL = "captura"
        private const val NOTIF_ID = 1
        private const val TAG = "CapturaVpn"

        val CHROME_PACKAGES = listOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary")

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running

        private val _status = MutableStateFlow("")
        val status: StateFlow<String> = _status
    }

    private var tun: ParcelFileDescriptor? = null
    private var proxy: ProxyServer? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            _running.value = false
            _status.value = ""
            try {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            } catch (_: Exception) {
            }
            // Fechar sockets TLS faz I/O de rede: nunca na thread principal (o Android encerra o app).
            Thread({
                closeResources()
                stopSelf()
            }, "captura-stop").start()
            return START_NOT_STICKY
        }
        val chromeOnly = intent?.getBooleanExtra(EXTRA_CHROME_ONLY, true) ?: true
        try {
            goForeground(chromeOnly)
        } catch (e: Exception) {
            Log.e(TAG, "falha ao exibir notificação", e)
        }
        Thread({
            try {
                startCapture(chromeOnly)
            } catch (e: Exception) {
                Log.e(TAG, "falha ao iniciar", e)
                _status.value = "Erro ao iniciar: ${e.message}"
                closeResources()
                _running.value = false
                try {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                } catch (_: Exception) {
                }
                stopSelf()
            }
        }, "captura-start").start()
        return START_NOT_STICKY
    }

    @Synchronized
    private fun startCapture(chromeOnly: Boolean) {
        closeResources()
        CertManager.ensureInit(applicationContext)

        val p = ProxyServer(PROXY_PORT)
        p.start()
        proxy = p

        val builder = Builder()
            .setSession("Captura")
            .setMtu(1500)
            .addAddress("10.215.173.1", 32)
            .addRoute("10.215.173.2", 32) // rota "fantasma": o tráfego real vai pelo proxy
            .setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", PROXY_PORT))

        var allowed = 0
        if (chromeOnly) {
            for (pkg in CHROME_PACKAGES) {
                try {
                    builder.addAllowedApplication(pkg)
                    allowed++
                } catch (_: PackageManager.NameNotFoundException) {
                }
            }
        }
        if (allowed == 0) builder.addDisallowedApplication(packageName)

        tun = builder.establish() ?: throw IllegalStateException("O Android não autorizou a VPN")
        _status.value = when {
            chromeOnly && allowed > 0 -> "Capturando o Chrome"
            chromeOnly -> "Chrome não encontrado: capturando todos os apps"
            else -> "Capturando todos os apps"
        }
        _running.value = true
    }

    private fun goForeground(chromeOnly: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Captura ativa", NotificationManager.IMPORTANCE_LOW))
        val stopPi = PendingIntent.getService(
            this, 1, Intent(this, CaptureVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openPi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_capture)
            .setContentTitle("Captura ativa")
            .setContentText(if (chromeOnly) "Interceptando HTTP/HTTPS do Chrome" else "Interceptando HTTP/HTTPS")
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(0, "Parar", stopPi)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIF_ID, notification, type)
    }

    @Synchronized
    private fun closeResources() {
        try { tun?.close() } catch (_: Exception) { }
        tun = null
        try { proxy?.stop() } catch (e: Exception) { Log.w(TAG, "erro ao parar proxy", e) }
        proxy = null
    }

    /** Fecha tudo fora da thread principal. */
    private fun closeInBackground() {
        Thread({ closeResources() }, "captura-close").start()
    }

    override fun onRevoke() {
        // Outra VPN foi ligada ou o usuário desligou pelo sistema.
        _running.value = false
        _status.value = ""
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        closeInBackground()
        stopSelf()
    }

    override fun onDestroy() {
        _running.value = false
        closeInBackground()
        super.onDestroy()
    }
}
