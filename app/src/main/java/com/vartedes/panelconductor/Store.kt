package com.vartedes.panelconductor

import android.content.Context
import java.io.File

/** Lo que se guarda: qué apps leer y el archivo de grabación (una línea JSON por pantalla). */
object Store {
    private const val PREFS = "panel"
    private const val KEY_PKGS = "pkgs"
    private const val KEY_ON = "recording"
    const val MAX_BYTES = 25L * 1024 * 1024

    /** Palabras para marcar solas las apps de conducción en la lista. */
    val HINTS = listOf("uber", "picap", "indriver", "driver", "conductor")

    fun file(ctx: Context) = File(ctx.filesDir, "grabacion.jsonl")


    fun packages(ctx: Context): Set<String> =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY_PKGS, null) ?: emptySet()

    fun hasChosen(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(KEY_PKGS)

    fun setPackages(ctx: Context, pkgs: Set<String>) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(KEY_PKGS, HashSet(pkgs)).apply()
    }

    fun isRecording(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, false)

    fun setRecording(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
    }

    @Synchronized
    fun append(ctx: Context, line: String) {
        val f = file(ctx)
        if (f.length() > MAX_BYTES) return
        f.appendText(line + "\n")
    }

    /** Cuántas pantallas hay grabadas por app. */
    fun counts(ctx: Context): Map<String, Int> {
        val f = file(ctx)
        if (!f.exists()) return emptyMap()
        val out = HashMap<String, Int>()
        val re = Regex("\"pkg\":\"([^\"]+)\"")
        f.forEachLine { l -> re.find(l)?.groupValues?.get(1)?.let { out[it] = (out[it] ?: 0) + 1 } }
        return out
    }

    fun clear(ctx: Context) { file(ctx).delete() }
}
