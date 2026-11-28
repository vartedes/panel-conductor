package com.vartedes.panelconductor

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.vartedes.panelconductor.core.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Punto único de datos de la app: el libro de cuentas, guardado en el celular.
 * El lector (servicio) escribe aquí y la pantalla se entera al instante.
 */
object Hub {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<() -> Unit>()
    @Volatile private var loaded: Ledger? = null
    private lateinit var file: File

    fun ledger(ctx: Context): Ledger {
        loaded?.let { return it }
        synchronized(this) {
            loaded?.let { return it }
            file = File(ctx.applicationContext.filesDir, "libro.json")
            val l = Ledger()
            try { if (file.exists()) read(l, JSONObject(file.readText())) } catch (_: Throwable) {}
            loaded = l
            return l
        }
    }

    /** Cambia el libro (en el hilo de quien llama), guarda en segundo plano y avisa a la pantalla. */
    fun edit(ctx: Context, block: (Ledger) -> Boolean) {
        val l = ledger(ctx)
        val changed = synchronized(l) { block(l) }
        if (changed) { save(l); notifyUi() }
    }

    fun listen(f: () -> Unit) { listeners += f }
    fun unlisten(f: () -> Unit) { listeners -= f }
    fun notifyUi() { main.post { listeners.toList().forEach { it() } } }

    private fun save(l: Ledger) {
        val json = synchronized(l) { write(l).toString() }
        io.execute {
            try {
                val tmp = File(file.parentFile, "libro.tmp"); tmp.writeText(json); tmp.renameTo(file)
            } catch (_: Throwable) {}
        }
    }

    // ---------- JSON ----------

    private fun write(l: Ledger): JSONObject {
        val o = JSONObject()
        o.put("trips", JSONArray().apply { l.trips.forEach { put(JSONObject().put("t", it.t).put("a", it.app.name).put("n", it.net).put("c", it.cash).put("f", it.fee).put("k", it.kind).put("s", it.source).put("m", it.manual)) } })
        o.put("offers", JSONArray().apply { l.offers.forEach { put(JSONObject().put("t", it.t).put("a", it.app.name).put("k", it.key).put("v", it.value).put("p", it.perKm)) } })
        o.put("exp", JSONArray().apply { l.expenses.forEach { put(JSONObject().put("t", it.t).put("y", it.type).put("v", it.value)) } })
        o.put("shifts", JSONArray().apply { l.shifts.forEach { put(JSONObject().put("s", it.start).put("e", it.end).put("km", it.km)) } })
        o.put("day", JSONObject().apply { l.dayOfficial.forEach { (k, v) -> put(k, JSONObject().put("v", v.value).put("at", v.at).put("n", v.trips).put("min", v.minutes).put("km", v.km)) } })
        o.put("week", JSONObject().apply { l.weekOfficial.forEach { (k, v) -> put(k, JSONObject().put("v", v.value).put("at", v.at).put("n", v.trips).put("on", v.onlineMin)) } })
        o.put("bal", JSONObject().apply { l.balances.forEach { (k, v) -> put(k.name, JSONObject().put("v", v.value).put("at", v.at)) } })
        o.put("lastB", JSONObject().apply { l.lastBulletin.forEach { (k, v) -> put(k.name, v) } })
        return o
    }

    private fun JSONObject.longOrNull(k: String): Long? = if (has(k) && !isNull(k)) getLong(k) else null
    private fun JSONObject.intOrNull(k: String): Int? = if (has(k) && !isNull(k)) getInt(k) else null
    private fun JSONObject.dblOrNull(k: String): Double? = if (has(k) && !isNull(k)) getDouble(k) else null
    private fun app(s: String) = try { App.valueOf(s) } catch (_: Throwable) { null }

    private fun read(l: Ledger, o: JSONObject) {
        o.optJSONArray("trips")?.let { a -> for (i in 0 until a.length()) { val j = a.getJSONObject(i); val ap = app(j.getString("a")) ?: continue
            l.trips += TripRec(j.getLong("t"), ap, j.getLong("n"), j.longOrNull("c"), j.longOrNull("f"), j.optString("k"), j.optString("s"), j.optBoolean("m")) } }
        o.optJSONArray("offers")?.let { a -> for (i in 0 until a.length()) { val j = a.getJSONObject(i); val ap = app(j.getString("a")) ?: continue
            l.offers += OfferRec(j.getLong("t"), ap, j.getString("k"), j.getLong("v"), j.longOrNull("p")) } }
        o.optJSONArray("exp")?.let { a -> for (i in 0 until a.length()) { val j = a.getJSONObject(i); l.expenses += ExpenseRec(j.getLong("t"), j.getString("y"), j.getLong("v")) } }
        o.optJSONArray("shifts")?.let { a -> for (i in 0 until a.length()) { val j = a.getJSONObject(i); l.shifts += ShiftRec(j.getLong("s"), j.longOrNull("e"), j.optDouble("km", 0.0)) } }
        o.optJSONObject("day")?.let { d -> d.keys().forEach { k -> val j = d.getJSONObject(k); l.dayOfficial[k] = DayOfficial(j.getLong("v"), j.getLong("at"), j.intOrNull("n"), j.dblOrNull("min"), j.dblOrNull("km")) } }
        o.optJSONObject("week")?.let { d -> d.keys().forEach { k -> val j = d.getJSONObject(k); l.weekOfficial[k] = WeekOfficial(j.getLong("v"), j.getLong("at"), j.intOrNull("n"), j.intOrNull("on")) } }
        o.optJSONObject("bal")?.let { d -> d.keys().forEach { k -> val ap = app(k) ?: return@forEach; val j = d.getJSONObject(k); l.balances[ap] = BalanceRec(j.getLong("v"), j.getLong("at")) } }
        o.optJSONObject("lastB")?.let { d -> d.keys().forEach { k -> val ap = app(k) ?: return@forEach; l.lastBulletin[ap] = d.getLong(k) } }
    }
}

/** Ajustes de costos para la calculadora. */
object CostSettings {
    data class Costs(val gallon: Long, val kmPerGallon: Double, val wearPerKm: Long, val goalPerKm: Long)
    fun get(ctx: Context): Costs {
        val p = ctx.getSharedPreferences("costos", Context.MODE_PRIVATE)
        return Costs(p.getLong("gal", 16000), p.getFloat("kmgal", 90f).toDouble(), p.getLong("wear", 60), p.getLong("goal", 1000))
    }
    fun set(ctx: Context, c: Costs) {
        ctx.getSharedPreferences("costos", Context.MODE_PRIVATE).edit()
            .putLong("gal", c.gallon).putFloat("kmgal", c.kmPerGallon.toFloat()).putLong("wear", c.wearPerKm).putLong("goal", c.goalPerKm).apply()
    }
}
