package com.captura.app

import android.app.Application
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Guarda o erro quando o app fecha sozinho, para mostrar na próxima abertura.
 */
class CapturaApp : Application() {

    override fun onCreate() {
        super.onCreate()
        com.captura.app.data.Settings.init(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                val header = "Data: ${SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.US).format(Date())}\n" +
                    "Aparelho: ${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
                    "Thread: ${thread.name}\n\n"
                crashFile(this).writeText(header + sw.toString().take(20_000))
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, error)
        }
    }

    companion object {
        fun crashFile(app: Application): File = File(app.filesDir, "ultimo_erro.txt")
    }
}
