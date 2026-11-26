package com.vartedes.panelconductor

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MainActivity : Activity() {

    private val ink = Color.parseColor("#111113")
    private val muted = Color.parseColor("#6B6B70")
    private val bg = Color.parseColor("#F6F6F4")
    private val good = Color.parseColor("#1E7F4F")
    private val bad = Color.parseColor("#C0352B")

    private lateinit var col: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        val scroll = ScrollView(this).apply { setBackgroundColor(bg) }
        col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(40))
        }
        scroll.addView(col)
        setContentView(scroll)
    }

    override fun onResume() { super.onResume(); build() }

    private fun build() {
        col.removeAllViews()
        col.addView(text("Panel Conductor", 26f, ink, bold = true))
        col.addView(text("Versión grabadora · trabaja normal y al final exporta el archivo", 14f, muted).also { it.setPadding(0, dp(4), 0, dp(16)) })

        // 1. estado del lector
        val on = serviceOn()
        col.addView(card {
            addView(text("1 · Lector de pantalla", 16f, ink, bold = true))
            addView(text(if (on) "● Activado" else "● Apagado", 15f, if (on) good else bad, bold = true).pad(top = 6))
            addView(text(
                if (on) "Está leyendo las apps que marcaste abajo."
                else "Actívalo en Accesibilidad → Apps instaladas → Panel Conductor – lector. Si sale en gris o bloqueado, primero toca \"Permitir ajustes restringidos\".",
                14f, muted).pad(top = 4, bottom = 10))
            if (!on) {
                addView(button("Abrir Accesibilidad") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
                addView(button("Permitir ajustes restringidos", ghost = true) {
                    toast("En la pantalla que abre: toca ⋮ (arriba a la derecha) → Permitir ajustes restringidos")
                    openAppInfo()
                })
            } else {
                val rec = Store.isRecording(this@MainActivity)
                addView(button(if (rec) "Pausar grabación" else "Reanudar grabación", ghost = rec) {
                    Store.setRecording(this@MainActivity, !rec); build()
                })
            }
        })

        // 2. Xiaomi
        col.addView(card {
            addView(text("2 · Que Xiaomi no la cierre", 16f, ink, bold = true))
            addView(text("Activa Inicio automático y en Ahorro de batería elige Sin restricciones. Si no, HyperOS la apaga a mitad del turno.", 14f, muted).pad(top = 4, bottom = 10))
            addView(button("Inicio automático", ghost = true) { openAutostart() })
            addView(button("Batería de la app", ghost = true) { openAppInfo() })
        })

        // 3. apps
        val chosen = if (Store.hasChosen(this)) Store.packages(this).toMutableSet() else defaultChoice().toMutableSet()
        if (!Store.hasChosen(this)) Store.setPackages(this, chosen)
        val counts = Store.counts(this)
        col.addView(card {
            addView(text("3 · Apps que se leen", 16f, ink, bold = true))
            addView(text("Solo se lee lo que marques. Deja marcadas Uber, Picap e InDriver.", 14f, muted).pad(top = 4, bottom = 6))
            for ((label, pkg) in launcherApps(chosen)) {
                val n = counts[pkg] ?: 0
                val cb = CheckBox(this@MainActivity).apply {
                    text = if (n > 0) "$label  ·  $n pantallas" else label
                    textSize = 15f
                    setTextColor(ink)
                    isChecked = pkg in chosen
                    minHeight = dp(44)
                    setOnCheckedChangeListener { _, c ->
                        if (c) chosen.add(pkg) else chosen.remove(pkg)
                        Store.setPackages(this@MainActivity, chosen)
                    }
                }
                addView(cb)
            }
        })

        // 4. exportar
        val f = Store.file(this)
        val kb = if (f.exists()) f.length() / 1024 else 0
        col.addView(card {
            addView(text("4 · Enviar la grabación", 16f, ink, bold = true))
            addView(text(
                if (kb == 0L) "Todavía no hay nada grabado. Abre Uber, Picap o InDriver y haz un turno normal."
                else "Grabado: $kb KB · ${counts.values.sum()} pantallas. Al terminar el turno, expórtalo y mándamelo por el chat.",
                14f, muted).pad(top = 4, bottom = 10))
            addView(button("Exportar archivo") { export() })
            addView(button("Borrar grabación", ghost = true) {
                AlertDialog.Builder(this@MainActivity)
                    .setMessage("¿Borrar todo lo grabado?")
                    .setPositiveButton("Borrar") { _, _ -> Store.clear(this@MainActivity); build() }
                    .setNegativeButton("Cancelar", null).show()
            })
        })

        col.addView(text("Solo lee texto en pantalla, no toca ni acepta nada. Teléfonos y correos se borran antes de guardar, y lo que escribes en chats no se guarda.", 12f, muted).pad(top = 8))
    }

    // ---------- acciones ----------

    private fun serviceOn(): Boolean {
        val want = ComponentName(this, RecorderService::class.java).flattenToString()
        val list = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val split = TextUtils.SimpleStringSplitter(':'); split.setString(list)
        for (s in split) if (s.equals(want, true) || s.equals(want.replace(".RecorderService", "/.RecorderService"), true)) return true
        return list.contains(packageName)
    }

    private fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun openAutostart() {
        val i = Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
        try { startActivity(i) } catch (t: Throwable) {
            toast("Busca Inicio automático en Ajustes → Apps")
            openAppInfo()
        }
    }

    private fun launcherApps(chosen: Set<String>): List<Pair<String, String>> {
        val pm = packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val all = pm.queryIntentActivities(i, PackageManager.MATCH_ALL)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .filter { it.second != packageName }
            .distinctBy { it.second }
        val (top, rest) = all.partition { it.second in chosen || isHint(it) }
        return top.sortedBy { it.first.lowercase() } + rest.sortedBy { it.first.lowercase() }
    }

    private fun isHint(p: Pair<String, String>) =
        Store.HINTS.any { h -> p.first.lowercase().contains(h) || p.second.lowercase().contains(h) }

    private fun defaultChoice(): Set<String> = launcherApps(emptySet()).filter { isHint(it) }.map { it.second }.toSet()

    private fun export() {
        val src = Store.file(this)
        if (!src.exists() || src.length() == 0L) { toast("No hay nada grabado todavía"); return }
        try {
            val dir = File(cacheDir, "export").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val out = File(dir, "grabacion-panel-conductor-${System.currentTimeMillis() / 1000}.zip")
            ZipOutputStream(out.outputStream()).use { z ->
                z.putNextEntry(ZipEntry("grabacion.jsonl"))
                src.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
            val uri = FileProvider.getUriForFile(this, "$packageName.files", out)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "Enviar grabación"))
        } catch (t: Throwable) { toast("No se pudo exportar: ${t.message}") }
    }

    // ---------- vistas ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setLineSpacing(0f, 1.15f)
    }

    private fun TextView.pad(top: Int = 0, bottom: Int = 0) = apply { setPadding(0, dp(top), 0, dp(bottom)) }

    private fun card(body: LinearLayout.() -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(14))
        background = GradientDrawable().apply {
            setColor(Color.WHITE); cornerRadius = dp(18).toFloat(); setStroke(dp(1), Color.parseColor("#E7E7E3"))
        }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        body()
    }

    private fun button(label: String, ghost: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 15f
        setTextColor(if (ghost) ink else Color.WHITE)
        gravity = Gravity.CENTER
        stateListAnimator = null
        background = GradientDrawable().apply {
            setColor(if (ghost) Color.WHITE else ink); cornerRadius = dp(14).toFloat()
            if (ghost) setStroke(dp(1), Color.parseColor("#E7E7E3"))
        }
        minHeight = dp(50)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        setOnClickListener { onClick() }
    }
}
