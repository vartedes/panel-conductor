package com.vartedes.panelconductor.core

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/*
 * El libro de cuentas: junta las lecturas de las apps y responde "cuánto llevo hoy / esta semana".
 * Sin Android: se prueba en el PC.
 */

data class TripRec(val t: Long, val app: App, val net: Long, val cash: Long?, val fee: Long?, val kind: String, val source: String, val manual: Boolean = false)
data class OfferRec(val t: Long, val app: App, val key: String, val value: Long, val perKm: Long?)
data class DayOfficial(var value: Long, var at: Long, var trips: Int?, var minutes: Double?, var km: Double?)
data class WeekOfficial(var value: Long, var at: Long, var trips: Int?, var onlineMin: Int?)
data class BalanceRec(val value: Long, val at: Long)
data class ExpenseRec(val t: Long, val type: String, val value: Long)
data class ShiftRec(val start: Long, var end: Long?, var km: Double)

class Ledger(private val zone: ZoneId = ZoneId.systemDefault()) {
    val trips = ArrayList<TripRec>()
    val offers = ArrayList<OfferRec>()
    val expenses = ArrayList<ExpenseRec>()
    val shifts = ArrayList<ShiftRec>()
    /** "2026-11-27|UBER" → total oficial del día */
    val dayOfficial = HashMap<String, DayOfficial>()
    /** "2026-11-23|UBER" (lunes de la semana) → total oficial de la semana */
    val weekOfficial = HashMap<String, WeekOfficial>()
    val balances = HashMap<App, BalanceRec>()
    /** Para no contar dos veces la tarjeta "Último viaje" de Uber. */
    val lastBulletin = HashMap<App, Long>()

    fun day(t: Long): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
    fun monday(d: LocalDate): LocalDate = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    private fun dk(d: LocalDate, a: App) = "$d|${a.name}"

    /** Devuelve true si algo cambió. */
    fun apply(r: Reading, t: Long): Boolean {
        when (r) {
            is Reading.Today -> {
                val k = dk(day(t), r.app)
                val cur = dayOfficial[k]
                if (cur != null && cur.value == r.value && cur.trips == r.trips) return false
                dayOfficial[k] = DayOfficial(r.value, t, r.trips ?: cur?.trips, r.minutes ?: cur?.minutes, r.km ?: cur?.km)
                return true
            }
            is Reading.Week -> {
                val today = day(t)
                var start = try { LocalDate.of(today.year, r.startMonth, r.startDay) } catch (e: Exception) { return false }
                if (start.isAfter(today.plusDays(1))) start = start.minusYears(1)
                // Solo la semana actual. Si se ve un día suelto (valor menor), se queda el mayor.
                if (monday(start) != monday(today)) return false
                val k = dk(monday(today), r.app)
                val cur = weekOfficial[k]
                if (cur != null && cur.value >= r.value) return false
                weekOfficial[k] = WeekOfficial(r.value, t, r.trips, r.onlineMin)
                return true
            }
            is Reading.Balance -> {
                val cur = balances[r.app]
                if (cur != null && cur.value == r.value) return false
                balances[r.app] = BalanceRec(r.value, t); return true
            }
            is Reading.Trip -> {
                if (r.source == "ultimo_viaje") {
                    val last = lastBulletin[r.app]
                    lastBulletin[r.app] = r.net
                    if (last == r.net) return false
                    if (last == null && trips.none { it.app == r.app }) return true // primera vez: puede ser un viaje viejo
                } else {
                    val dup = trips.any { it.app == r.app && it.net == r.net && it.cash == r.cash && it.fee == r.fee && t - it.t < 15 * 60_000 }
                    if (dup) return false
                }
                trips += TripRec(t, r.app, r.net, r.cash, r.fee, r.kind, r.source)
                return true
            }
            is Reading.Offer -> {
                if (offers.any { it.app == r.app && it.key == r.key }) return false
                offers += OfferRec(t, r.app, r.key, r.value, r.perKm)
                while (offers.size > 400) offers.removeAt(0)
                return true
            }
        }
    }

    // ---------- consultas ----------

    data class Sum(val value: Long, val trips: Int, val official: Boolean, val updatedAt: Long?, val minutes: Double? = null, val km: Double? = null)

    fun daySum(d: LocalDate, a: App): Sum {
        val ts = trips.filter { it.app == a && day(it.t) == d }
        val off = dayOfficial[dk(d, a)]
        return if (off != null) {
            val after = ts.filter { it.t > off.at }
            val n = off.trips?.let { it + after.size } ?: ts.size
            Sum(off.value + after.sumOf { it.net }, n, true, maxOf(off.at, after.maxOfOrNull { it.t } ?: 0), off.minutes, off.km)
        } else Sum(ts.sumOf { it.net }, ts.size, false, ts.maxOfOrNull { it.t })
    }

    fun weekSum(anyDay: LocalDate, a: App): Sum {
        val mon = monday(anyDay)
        val days = (0..6).map { mon.plusDays(it.toLong()) }.filter { !it.isAfter(day(System.currentTimeMillis()).plusDays(1)) }
        val byDays = days.map { daySum(it, a) }
        val fromDays = Sum(byDays.sumOf { it.value }, byDays.sumOf { it.trips }, byDays.any { it.official }, byDays.mapNotNull { it.updatedAt }.maxOrNull())
        val off = weekOfficial[dk(mon, a)] ?: return fromDays
        val after = trips.filter { it.app == a && it.t > off.at && monday(day(it.t)) == mon }
        val fromOff = Sum(off.value + after.sumOf { it.net }, (off.trips ?: 0) + after.size, true, off.at, off.onlineMin?.toDouble())
        return if (fromOff.value >= fromDays.value) fromOff else fromDays
    }

    fun expensesIn(from: LocalDate, to: LocalDate) = expenses.filter { val d = day(it.t); !d.isBefore(from) && !d.isAfter(to) }.sumOf { it.value }
    fun kmIn(from: LocalDate, to: LocalDate) = shifts.filter { val d = day(it.start); !d.isBefore(from) && !d.isAfter(to) }.sumOf { it.km }
    fun minutesIn(from: LocalDate, to: LocalDate, now: Long) = shifts.filter { val d = day(it.start); !d.isBefore(from) && !d.isAfter(to) }
        .sumOf { ((it.end ?: now) - it.start) / 60000.0 }
    fun activeShift(): ShiftRec? = shifts.lastOrNull { it.end == null }
}
