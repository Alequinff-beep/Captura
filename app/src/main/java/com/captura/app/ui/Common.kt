package com.captura.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.security.KeyChain
import androidx.compose.ui.graphics.Color
import com.captura.app.cert.CertManager
import com.captura.app.data.HttpExchange
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Fmt {
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())
    private val dateTimeFmt = SimpleDateFormat("dd/MM/yyyy HH:mm:ss.SSS", Locale.getDefault())

    fun time(ms: Long): String = synchronized(timeFmt) { timeFmt.format(Date(ms)) }
    fun dateTime(ms: Long): String = synchronized(dateTimeFmt) { dateTimeFmt.format(Date(ms)) }

    fun bytes(n: Long): String = when {
        n < 1024 -> "$n B"
        n < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", n / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", n / (1024.0 * 1024.0))
    }

    fun duration(ms: Long?): String = when {
        ms == null -> "…"
        ms < 1000 -> "$ms ms"
        else -> String.format(Locale.US, "%.2f s", ms / 1000.0)
    }
}

fun methodColor(method: String): Color = when (method) {
    "GET" -> Color(0xFF2E7D32)
    "POST" -> Color(0xFFEF6C00)
    "PUT", "PATCH" -> Color(0xFF1565C0)
    "DELETE" -> Color(0xFFC62828)
    "CONNECT" -> Color(0xFF6A1B9A)
    else -> Color(0xFF546E7A)
}

fun statusColor(e: HttpExchange): Color = when {
    e.error != null && e.status == null -> Color(0xFFC62828)
    e.status == null -> Color(0xFF78909C)
    e.status < 300 -> Color(0xFF2E7D32)
    e.status < 400 -> Color(0xFF1565C0)
    e.status < 500 -> Color(0xFFEF6C00)
    else -> Color(0xFFC62828)
}

fun statusText(e: HttpExchange): String = when {
    e.status != null -> e.status.toString()
    e.error != null -> "ERRO"
    else -> "…"
}

/** Abre a tela de segurança para instalar o certificado CA. */
fun openCertificateSettings(ctx: Context) {
    val candidates = buildList {
        if (Build.VERSION.SDK_INT < 30) {
            // Até o Android 10 o app ainda pode abrir o instalador direto.
            add(KeyChain.createInstallIntent().apply {
                putExtra(KeyChain.EXTRA_CERTIFICATE, CertManager.caDer())
                putExtra(KeyChain.EXTRA_NAME, "Captura CA")
            })
        }
        add(Intent(Settings.ACTION_SECURITY_SETTINGS))
        add(Intent(Settings.ACTION_SETTINGS))
    }
    for (intent in candidates) {
        try {
            ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
        }
    }
}

fun shareText(ctx: Context, title: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, if (text.length > 400_000) text.take(400_000) + "\n… (cortado)" else text)
    }
    ctx.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
