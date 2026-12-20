package com.leafvibe.leafgif

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Date
import kotlin.system.exitProcess

// ---------- Journal de crash + écran d'erreur hors couche UI fautive ----------
// Installé dès l'Application, avant toute activité Compose/AndroidX.
// L'écran d'erreur n'utilise que le framework Android (aucun Compose),
// donc il s'affiche même si la couche Compose est la cause du crash.
class LeafGifApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val report = try {
                val sw = StringWriter(); error.printStackTrace(PrintWriter(sw))
                "LeafGIF — journal de crash\n${Date()}\n$sw"
            } catch (_: Exception) { "LeafGIF — crash sans détail lisible." }
            try { File(filesDir, "crash.txt").writeText(report) } catch (_: Exception) {}
            // Anti-boucle : si l'écran d'erreur lui-même plante, on laisse Android fermer.
            val inCrashScreen = error.stackTrace.any { it.className == CrashActivity::class.java.name }
            if (!inCrashScreen) {
                try {
                    startActivity(Intent(this, CrashActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        putExtra(CrashActivity.EXTRA_REPORT, report.take(6000))
                    })
                    Process.killProcess(Process.myPid()); exitProcess(1)
                } catch (_: Exception) { /* repli : gestionnaire par défaut */ }
            }
            previous?.uncaughtException(thread, error)
        }
    }
}

class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = intent.getStringExtra(EXTRA_REPORT)
            ?: try { File(filesDir, "crash.txt").readText().take(6000) }
               catch (_: Exception) { "Aucun journal lisible." }
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad)
        }
        root.addView(TextView(this).apply {
            text = "LeafGIF a rencontré un problème"
            textSize = 20f
        })
        root.addView(TextView(this).apply {
            text = "Tes GIF et tes catégories ne sont pas effacés. " +
                "Tu peux rouvrir LeafGIF, ou copier le journal ci-dessous pour le montrer."
            setPadding(0, pad / 2, 0, pad / 2)
        })
        root.addView(Button(this).apply {
            text = "Rouvrir LeafGIF"
            setOnClickListener {
                startActivity(Intent(this@CrashActivity, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
                finish()
            }
        })
        root.addView(Button(this).apply {
            text = "Copier le journal de crash"
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("LeafGIF crash", report))
                text = "Journal copié"
            }
        })
        root.addView(ScrollView(this).apply {
            addView(TextView(this@CrashActivity).apply { text = report; textSize = 11f })
        })
        setContentView(root)
    }

    companion object { const val EXTRA_REPORT = "crash_report" }
}
