package com.vartedes.panelconductor

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Precio oficial del galón de gasolina corriente en Colombia (lo fija MinEnergía/CREG cada mes).
 * Se descarga de gasolina.json en el repositorio de la app, que se actualiza solo cada mes.
 * El conductor puede poner su propio precio (el de su estación) y ese manda.
 */
object FuelPrice {
    private const val URL_JSON = "https://raw.githubusercontent.com/vartedes/panel-conductor/main/gasolina.json"
    private const val P = "gasolina"
    private val io = Executors.newSingleThreadExecutor()

    /** Precios incluidos en la app por si no hay internet (noviembre 2026, CREG). */
    private val BUILT_IN = linkedMapOf(
        "Bogotá" to 16331L, "Medellín" to 16251L, "Cali" to 16339L, "Barranquilla" to 15964L,
        "Cartagena" to 15921L, "Montería" to 16171L
    )
    private const val BUILT_IN_MONTH = "noviembre 2026"

    data class Info(
        val city: String,
        val price: Long,          // el que se usa en las cuentas
        val official: Long?,      // precio oficial de la ciudad
        val month: String,        // a qué mes corresponde el oficial
        val manual: Boolean,      // true si el conductor puso su propio precio
        val cities: List<String>
    )

    fun get(ctx: Context): Info {
        val p = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)
        val city = p.getString("city", "Bogotá") ?: "Bogotá"
        val table = table(ctx)
        val official = table.first[city] ?: table.first["Bogotá"]
        val manual = p.getLong("manual", 0L)
        val useManual = manual > 0
        return Info(city, if (useManual) manual else (official ?: 16331L), official, table.second, useManual, table.first.keys.toList())
    }

    fun setCity(ctx: Context, city: String) {
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putString("city", city).apply(); Hub.notifyUi()
    }

    /** 0 o menos = volver al precio oficial. */
    fun setManual(ctx: Context, price: Long) {
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putLong("manual", price).apply(); Hub.notifyUi()
    }

    /** Descarga el precio del mes si la copia tiene más de 12 horas. Avisa a la pantalla si cambió. */
    fun refresh(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        val p = app.getSharedPreferences(P, Context.MODE_PRIVATE)
        if (!force && System.currentTimeMillis() - p.getLong("fetchedAt", 0L) < 12 * 3600_000L) return
        io.execute {
            try {
                val c = URL(URL_JSON).openConnection() as HttpURLConnection
                c.connectTimeout = 8000; c.readTimeout = 8000; c.useCaches = false
                val body = c.inputStream.bufferedReader().use { it.readText() }
                c.disconnect()
                val o = JSONObject(body)
                if (o.optJSONObject("ciudades") == null) return@execute
                val changed = p.getString("json", "") != body
                p.edit().putString("json", body).putLong("fetchedAt", System.currentTimeMillis()).apply()
                if (changed) Hub.notifyUi()
            } catch (_: Throwable) { }
        }
    }

    private fun table(ctx: Context): Pair<Map<String, Long>, String> {
        val s = ctx.getSharedPreferences(P, Context.MODE_PRIVATE).getString("json", null) ?: return BUILT_IN to BUILT_IN_MONTH
        return try {
            val o = JSONObject(s)
            val c = o.getJSONObject("ciudades")
            val m = LinkedHashMap<String, Long>()
            c.keys().forEach { k -> m[k] = c.getLong(k) }
            if (m.isEmpty()) BUILT_IN to BUILT_IN_MONTH else m to o.optString("mes", "")
        } catch (_: Throwable) { BUILT_IN to BUILT_IN_MONTH }
    }
}
