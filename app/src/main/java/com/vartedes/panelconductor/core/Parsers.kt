package com.vartedes.panelconductor.core

/*
 * Lógica pura (sin Android) que convierte lo que se ve en pantalla en datos de ganancias.
 * Se prueba en el PC contra grabaciones reales.
 */

data class Node(val id: String, val text: String, val desc: String) {
    /** El texto visible: algunas apps (Picap) lo ponen solo en la descripción. */
    val s: String get() = (if (text.isNotBlank()) text else desc).replace(' ', ' ').replace('\n', ' ').trim()
}

data class Snap(val t: Long, val pkg: String, val nodes: List<Node>) {
    val texts: List<String> by lazy { nodes.map { it.s }.filter { it.isNotEmpty() } }
    fun has(s: String) = texts.any { it.contains(s, ignoreCase = true) }
    fun byId(id: String) = nodes.filter { it.id == id }
    /** Primer texto con dinero que aparece después de un texto que contiene [label]. */
    fun moneyAfter(label: String, within: Int = 4, exact: Boolean = false): Long? {
        val i = texts.indexOfFirst { if (exact) it.equals(label, true) else it.contains(label, true) }
        if (i < 0) return null
        for (j in i + 1..minOf(texts.size - 1, i + within)) Money.parse(texts[j])?.let { return it }
        return null
    }
}

enum class App(val pkg: String, val label: String) {
    UBER("com.ubercab.driver", "Uber"),
    PICAP("co.picap.passenger", "Picap"),
    INDRIVER("sinet.startup.inDriver", "InDriver");
    companion object {
        fun of(pkg: String): App? = when {
            pkg == UBER.pkg || pkg.startsWith("com.ubercab.driver") -> UBER
            pkg.startsWith("co.picap") || pkg.contains("picap", true) -> PICAP
            pkg.contains("indriver", true) -> INDRIVER
            else -> null
        }
    }
}

/** Lo que se puede sacar de una pantalla. */
sealed class Reading {
    abstract val app: App
    /** Total de hoy según la propia app (lo más confiable). */
    data class Today(override val app: App, val value: Long, val trips: Int? = null, val minutes: Double? = null, val km: Double? = null) : Reading()
    /** Total de la semana según la propia app. */
    data class Week(override val app: App, val startDay: Int, val startMonth: Int, val value: Long, val trips: Int? = null, val onlineMin: Int? = null) : Reading()
    /** Saldo / billetera en la app (puede ser negativo). */
    data class Balance(override val app: App, val value: Long) : Reading()
    /** Un viaje terminado con lo que te quedó. */
    data class Trip(override val app: App, val net: Long, val cash: Long? = null, val fee: Long? = null, val kind: String = "", val source: String) : Reading()
    /** Una oferta de viaje vista (para la calculadora y estadísticas). */
    data class Offer(override val app: App, val key: String, val value: Long, val perKm: Long? = null) : Reading()
}

object Money {
    private val num = Regex("-?\\d[\\d.,]*")

    /** Lee valores tipo "COP 146,889", "COP5,915.00", "30.000 COP", "14.210,5 COP", "-19.103 COP". */
    fun parse(raw: String?): Long? {
        if (raw == null) return null
        val s = raw.replace(' ', ' ').trim()
        if (!s.contains("COP") && !s.contains("$")) return null
        if (s.contains("/Km", true) || s.contains("/km")) return null
        val m = num.find(s.replace(" ", "")) ?: return null
        val neg = m.value.startsWith("-") || s.trimStart().startsWith("-")
        val v = number(m.value.trimStart('-')) ?: return null
        val r = Math.round(v)
        return if (neg) -r else r
    }

    /** Número con separadores de miles o decimales en cualquiera de los dos estilos. */
    fun number(t: String): Double? {
        var s = t.trim().trimEnd('.', ',')
        if (s.isEmpty()) return null
        val lastDot = s.lastIndexOf('.'); val lastCom = s.lastIndexOf(',')
        s = when {
            lastDot >= 0 && lastCom >= 0 -> {
                if (lastDot > lastCom) s.replace(",", "") else s.replace(".", "").replace(',', '.')
            }
            lastDot >= 0 -> if (isThousands(s, '.')) s.replace(".", "") else s
            lastCom >= 0 -> if (isThousands(s, ',')) s.replace(",", "") else s.replace(',', '.')
            else -> s
        }
        return s.toDoubleOrNull()
    }

    private fun isThousands(s: String, sep: Char): Boolean {
        val parts = s.split(sep)
        return parts.size >= 2 && parts.drop(1).all { it.length == 3 } && parts[0].length in 1..3
    }

    /** "71.4 min" → 71.4 ; "23,35 km" → 23.35 */
    fun unit(s: String, unit: String): Double? {
        val m = Regex("(-?\\d[\\d.,]*)\\s*$unit\\b", RegexOption.IGNORE_CASE).find(s) ?: return null
        val n = m.groupValues[1]
        // aquí la coma o el punto son decimales salvo que sean claramente miles
        return number(n)
    }
}

object Months {
    private val names = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")
    fun of(s: String): Int? {
        val k = s.trim().lowercase().take(3)
        val i = names.indexOf(k); return if (i >= 0) i + 1 else null
    }
}

interface Parser { fun parse(s: Snap): List<Reading> }

object UberParser : Parser {
    private val dateRange = Regex("(\\d{1,2})\\s+([a-zA-Z]{3,})\\.?\\s*-\\s*(\\d{1,2})\\s+([a-zA-Z]{3,})")
    private val hm = Regex("(\\d+)\\s*h\\s*(\\d+)\\s*m")

    override fun parse(s: Snap): List<Reading> {
        val out = ArrayList<Reading>()
        // 1. contador de HOY en el inicio (a veces muestra el reto "3 | 31": eso se ignora)
        s.byId("ub__earnings_tracker_counter_content_status").firstOrNull()?.let { n ->
            Money.parse(n.s)?.let { out += Reading.Today(App.UBER, it) }
        }
        // 2. tarjeta "Último viaje" → lo que ganaste en el viaje
        val bt = s.byId("ub__bulletin_card_view_title").firstOrNull()?.s ?: ""
        if (bt.contains("Último viaje", true) || bt.contains("Ultimo viaje", true)) {
            s.byId("ub__bulletin_card_view_amount").firstOrNull()?.let { n ->
                Money.parse(n.s)?.let { out += Reading.Trip(App.UBER, net = it, kind = bt.substringAfter("viaje").trim(), source = "ultimo_viaje") }
            }
        }
        // 3. billetera: "Saldo" seguido del valor
        if (s.has("Billetera")) {
            s.moneyAfter("Saldo", within = 2, exact = true)?.let { out += Reading.Balance(App.UBER, it) }
        }
        // 4. ganancias de la semana con fechas "23 nov - 30 nov"
        s.byId("ub__date_picker_title").firstOrNull()?.let { n ->
            val m = dateRange.find(n.s)
            val v = s.byId("ub__text").firstNotNullOfOrNull { Money.parse(it.s) }
                ?: s.byId("ub__value").firstNotNullOfOrNull { Money.parse(it.s) }
            val mon = m?.let { Months.of(it.groupValues[2]) }
            if (m != null && v != null && mon != null) {
                var trips: Int? = null; var online: Int? = null
                val labels = s.byId("ub__stat_item_label"); val values = s.byId("ub__stat_item_value")
                for (i in labels.indices) {
                    val value = values.getOrNull(i)?.s ?: continue
                    when {
                        labels[i].s.equals("Viajes", true) -> trips = value.toIntOrNull()
                        labels[i].s.equals("Conectado", true) -> hm.find(value)?.let { online = it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }
                    }
                }
                out += Reading.Week(App.UBER, m.groupValues[1].toInt(), mon, v, trips, online)
            }
        }
        return out
    }
}

object PicapParser : Parser {
    private val idRe = Regex("^ID (\\w{4,6})$")

    override fun parse(s: Snap): List<Reading> {
        val out = ArrayList<Reading>()
        val tx = s.texts
        // 1. fin de viaje: "Califica tu servicio" + "Tus ganancias" + valor + "Tuyo X / Comisión Y"
        if (s.has("Tus ganancias") && (s.has("Califica tu servicio") || s.has("Resumen de pago"))) {
            val tuyo = tx.firstOrNull { it.startsWith("Tuyo", true) }?.let { Money.parse(it) }
            val net = tuyo ?: s.moneyAfter("Tus ganancias", within = 3)
            if (net != null) {
                val fee = tx.firstOrNull { it.startsWith("Comisión", true) || it.startsWith("Comision", true) }?.let { Money.parse(it) }
                val cash = tx.firstOrNull { it.startsWith("Llevas en efectivo", true) }?.let { Money.parse(it) }
                val kind = when { s.has("Paquetes") && !s.has("Personas") -> "Mensajería"; else -> "" }
                out += Reading.Trip(App.PICAP, net = net, cash = cash, fee = fee, kind = kind, source = "fin_viaje")
            }
        }
        // 2. Mis ganancias → Hoy: viajes, plata, minutos, km
        if (s.has("Mis ganancias")) {
            val iv = tx.indexOfFirst { it.equals("Viajes", true) }
            val period = if (iv >= 0) tx.getOrNull(iv + 1) else null
            if (iv >= 0 && period.equals("Hoy", true)) {
                val trips = tx.getOrNull(iv + 2)?.toIntOrNull()
                val value = tx.drop(iv + 2).take(3).firstNotNullOfOrNull { Money.parse(it) }
                val minutes = tx.firstNotNullOfOrNull { Money.unit(it, "min") }
                val km = tx.firstNotNullOfOrNull { if (it.contains("/")) null else Money.unit(it, "km") }
                if (value != null) out += Reading.Today(App.PICAP, value, trips, minutes, km)
            }
            s.moneyAfter("Saldo Pica", within = 2)?.let { out += Reading.Balance(App.PICAP, it) }
        } else if (tx.any { it.startsWith("Saldo Pica", true) }) {
            s.moneyAfter("Saldo Pica", within = 2)?.let { out += Reading.Balance(App.PICAP, it) }
        }
        // 3. oferta: "ID xxxxx" + "Tu ganancia final" + valor
        if (s.has("Tu ganancia final")) {
            val key = tx.firstNotNullOfOrNull { idRe.find(it)?.groupValues?.get(1) }
            val v = s.moneyAfter("Tu ganancia final", within = 2)
            val perKm = tx.firstOrNull { it.contains("COP/Km", true) }?.let { Money.number(it.substringBefore("COP").trim()) }?.let { Math.round(it) }
            if (key != null && v != null) out += Reading.Offer(App.PICAP, key, v, perKm)
        }
        return out
    }
}

object Parsers {
    fun forPkg(pkg: String): Parser? = when (App.of(pkg)) {
        App.UBER -> UberParser
        App.PICAP -> PicapParser
        else -> null
    }
}
