package com.vartedes.panelconductor

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.vartedes.panelconductor.core.App
import com.vartedes.panelconductor.core.BalanceRec
import com.vartedes.panelconductor.core.ExpenseRec
import com.vartedes.panelconductor.core.Ledger
import com.vartedes.panelconductor.core.OfferRec
import com.vartedes.panelconductor.core.TripRec
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToLong

class MainActivity : Activity() {

    private enum class Tab(val label: String) { HOY("Hoy"), SEMANA("Semana"), VIAJES("Viajes"), CALC("Calcular"), LECTOR("Lector") }

    private val ink = Color.parseColor("#111113")
    private val muted = Color.parseColor("#6B6B70")
    private val bg = Color.parseColor("#F6F6F4")
    private val good = Color.parseColor("#1E7F4F")
    private val bad = Color.parseColor("#C0352B")
    private val amber = Color.parseColor("#B26A00")
    private val line = Color.parseColor("#E7E7E3")
    private val track = Color.parseColor("#EEEEEA")

    private val loc: Locale = Locale.forLanguageTag("es-CO")
    private val fmtTime = DateTimeFormatter.ofPattern("h:mm a", loc)
    private val fmtHm = DateTimeFormatter.ofPattern("h:mm", loc)
    private val fmtDay = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", loc)

    private lateinit var col: LinearLayout
    private val tabViews = ArrayList<TextView>()
    private var tab = Tab.HOY
    private val handler = Handler(Looper.getMainLooper())
    private val hubCb: () -> Unit = { refreshLive() }
    private val tick = object : Runnable {
        override fun run() { refreshLive(); handler.postDelayed(this, 30_000L) }
    }

    // estado de la calculadora (se conserva al cambiar de pestaña)
    private var cPrice = ""
    private var cPick = ""
    private var cKm = ""
    private var cMin = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val scroll = ScrollView(this).apply { setBackgroundColor(bg); layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(24))
        }
        scroll.addView(col)
        root.addView(scroll)

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            gravity = Gravity.CENTER_VERTICAL
        }
        for (t in Tab.values()) {
            val v = TextView(this).apply {
                text = t.label; textSize = 14f; gravity = Gravity.CENTER
                minHeight = dp(52)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(2); rightMargin = dp(2) }
                setOnClickListener { tab = t; render(); scroll.scrollTo(0, 0) }
            }
            tabViews.add(v)
            bar.addView(v)
        }
        val sep = View(this).apply { setBackgroundColor(line); layoutParams = LinearLayout.LayoutParams(-1, dp(1)) }
        root.addView(sep)
        root.addView(bar)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        render()
        Hub.listen(hubCb)
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 30_000L)
    }

    override fun onPause() {
        super.onPause()
        Hub.unlisten(hubCb)
        handler.removeCallbacks(tick)
    }

    /** Solo repinta las pestañas de datos; Calcular y Lector tienen campos que no se deben borrar. */
    private fun refreshLive() {
        if (tab == Tab.HOY || tab == Tab.SEMANA || tab == Tab.VIAJES) render()
    }

    private fun render() {
        col.removeAllViews()
        for ((i, t) in Tab.values().withIndex()) {
            val v = tabViews[i]
            val sel = t == tab
            v.setTextColor(if (sel) Color.WHITE else muted)
            v.typeface = Typeface.create(Typeface.DEFAULT, if (sel) Typeface.BOLD else Typeface.NORMAL)
            v.background = GradientDrawable().apply { setColor(if (sel) ink else Color.TRANSPARENT); cornerRadius = dp(12).toFloat() }
        }
        try {
            when (tab) {
                Tab.HOY -> renderHoy()
                Tab.SEMANA -> renderSemana()
                Tab.VIAJES -> renderViajes()
                Tab.CALC -> renderCalc()
                Tab.LECTOR -> renderLector()
            }
        } catch (t: Throwable) {
            col.addView(text("Algo falló al mostrar esta pantalla: ${t.message}", 14f, bad))
        }
    }

    // ---------- HOY ----------

    private fun renderHoy() {
        val l = Hub.ledger(this)
        val now = System.currentTimeMillis()
        val today = l.day(now)
        var sums: List<Pair<App, Ledger.Sum>> = emptyList()
        var bals: List<Pair<App, BalanceRec>> = emptyList()
        var active = false
        var shiftKm = 0.0
        var shiftStart = 0L
        var exp = 0L
        synchronized(l) {
            sums = App.values().map { it to l.daySum(today, it) }
            bals = l.balances.entries.map { it.key to it.value }
            val s = l.activeShift()
            if (s != null) { active = true; shiftKm = s.km; shiftStart = s.start }
            exp = l.expensesIn(today, today)
        }
        val total = sums.sumOf { it.second.value }
        val trips = sums.sumOf { it.second.trips }
        val updated = sums.mapNotNull { it.second.updatedAt }.filter { it > 0L }.maxOrNull()

        col.addView(headline("Hoy", capital(today.format(fmtDay))))

        col.addView(card {
            addView(text("Llevas hoy", 14f, muted))
            addView(text(money(total), 38f, ink, bold = true))
            if (total == 0L && updated == null) {
                addView(text("Aún no hay datos de hoy: abre Uber o Picap", 14f, muted).pad(top = 2))
            } else {
                val upd = if (updated != null) " · Actualizado ${clock(updated)}" else ""
                addView(text("${viajes(trips)}$upd", 14f, muted).pad(top = 2))
            }
        })

        col.addView(card {
            for ((a, s) in sums) {
                val sub = when {
                    s.official -> "Dato de la app" + (s.updatedAt?.let { " · ${clockHm(it)}" } ?: "")
                    s.trips > 0 -> "Según viajes detectados"
                    else -> "Sin datos hoy"
                }
                val extra = if (a == App.PICAP) {
                    listOfNotNull(s.minutes?.let { "${it.toInt()} min" }, s.km?.let { "${fmt1(it)} km" }).joinToString(" · ").ifEmpty { null }
                } else null
                addView(appBlock(a, s, sub, extra, if (total > 0L) s.value.toDouble() / total else 0.0))
            }
        })

        col.addView(card {
            addView(text("Saldos en las apps", 16f, ink, bold = true))
            if (bals.isEmpty()) {
                addView(text("Abre la billetera de Uber o Mis ganancias en Picap para leer el saldo", 14f, muted).pad(top = 4))
            } else {
                for ((a, b) in bals.sortedBy { it.first.ordinal }) {
                    addView(kv("${a.label} · leído ${clock(b.at)}", money(b.value), if (b.value < 0) bad else ink, top = 8))
                }
            }
        })

        col.addView(card {
            addView(text("Jornada", 16f, ink, bold = true))
            if (active) {
                val mins = (now - shiftStart) / 60000.0
                addView(kv("Recorrido", "${fmt1(shiftKm)} km", top = 8))
                addView(kv("Tiempo", hm(mins), top = 4))
                if (shiftKm > 0.2) addView(kv("\$ por km", money((total / shiftKm).roundToLong()), top = 4))
                addView(button("Terminar jornada") { GpsService.stop(this@MainActivity); handler.postDelayed({ render() }, 700L) })
            } else {
                addView(text("No hay jornada activa.", 14f, muted).pad(top = 4))
                addView(button("Iniciar jornada (GPS)") { startShift() })
            }
            addView(text("Los km se cuentan con el GPS del celular, incluso con la pantalla apagada.", 12f, muted).pad(top = 8))
        })

        col.addView(card {
            addView(text("Gastos de hoy", 16f, ink, bold = true))
            addView(kv("Gastos", money(exp), top = 8))
            addView(kv("Te queda", money(total - exp), if (total - exp < 0) bad else good, top = 4))
            addView(button("Agregar gasto", ghost = true) { addExpenseDialog() })
        })
    }

    private fun startShift() {
        val need = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (need.isEmpty()) beginShift() else requestPermissions(need.toTypedArray(), REQ_PERMS)
    }

    private fun beginShift() {
        GpsService.start(this)
        handler.postDelayed({ render() }, 700L)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMS) return
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) beginShift()
        else toast("Sin permiso de ubicación no puedo contar los km")
    }

    private fun addExpenseDialog() {
        val types = listOf("Gasolina", "Peaje", "Parqueadero", "Lavado", "Mantenimiento", "Comida", "Plan de datos", "Otro")
        val box = dialogBox()
        val sp = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, types) }
        box.addView(sp)
        val et = field("Valor (pesos)", "")
        box.addView(et)
        AlertDialog.Builder(this).setTitle("Agregar gasto").setView(box)
            .setPositiveButton("Guardar") { _, _ ->
                val v = num(et.text.toString())?.roundToLong() ?: 0L
                if (v <= 0L) { toast("Escribe un valor"); return@setPositiveButton }
                val type = types[sp.selectedItemPosition]
                val now = System.currentTimeMillis()
                Hub.edit(this) { it.expenses += ExpenseRec(now, type, v); true }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    // ---------- SEMANA ----------

    private fun renderSemana() {
        val l = Hub.ledger(this)
        val now = System.currentTimeMillis()
        val today = l.day(now)
        val mon = l.monday(today)
        val sun = mon.plusDays(6)
        var sums: List<Pair<App, Ledger.Sum>> = emptyList()
        var days: List<Pair<LocalDate, Long>> = emptyList()
        var exp = 0L
        var km = 0.0
        var mins = 0.0
        synchronized(l) {
            sums = App.values().map { it to l.weekSum(today, it) }
            days = (0..6).map { i -> val d = mon.plusDays(i.toLong()); d to App.values().sumOf { a -> l.daySum(d, a).value } }
            exp = l.expensesIn(mon, sun)
            km = l.kmIn(mon, sun)
            mins = l.minutesIn(mon, sun, now)
        }
        val total = sums.sumOf { it.second.value }
        val trips = sums.sumOf { it.second.trips }

        col.addView(headline("Semana", "${mon.dayOfMonth}/${mon.monthValue} al ${sun.dayOfMonth}/${sun.monthValue}"))

        col.addView(card {
            addView(text("Llevas esta semana", 14f, muted))
            addView(text(money(total), 38f, ink, bold = true))
            addView(text(viajes(trips), 14f, muted).pad(top = 2, bottom = 8))
            addView(kv("Gastos", money(exp), top = 4))
            addView(kv("Te queda", money(total - exp), if (total - exp < 0) bad else good, top = 4))
            if (km > 0.0) addView(kv("Km recorridos", "${fmt1(km)} km", top = 4))
            if (mins > 0.0) {
                addView(kv("Horas de jornada", hm(mins), top = 4))
                if (mins >= 3.0) addView(kv("\$ por hora", money((total / (mins / 60.0)).roundToLong()), top = 4))
            }
        })

        col.addView(card {
            for ((a, s) in sums) {
                val sub = when {
                    s.official -> "Dato de la app"
                    s.trips > 0 -> "Según viajes detectados"
                    else -> "Sin datos esta semana"
                }
                val extra = if (a == App.UBER && s.minutes != null) "Conectado ${hm(s.minutes)}" else null
                addView(appBlock(a, s, sub, extra, if (total > 0L) s.value.toDouble() / total else 0.0))
            }
        })

        val labels = mapOf(DayOfWeek.MONDAY to "L", DayOfWeek.TUESDAY to "M", DayOfWeek.WEDNESDAY to "M", DayOfWeek.THURSDAY to "J",
            DayOfWeek.FRIDAY to "V", DayOfWeek.SATURDAY to "S", DayOfWeek.SUNDAY to "D")
        val maxV = max(1L, days.maxOf { it.second })
        col.addView(card {
            addView(text("Día por día", 16f, ink, bold = true))
            for ((d, v) in days) {
                val future = d.isAfter(today)
                val isToday = d == today
                val color = if (future) Color.parseColor("#D5D5D0") else if (isToday) good else ink
                val r = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
                }
                r.addView(text("${labels[d.dayOfWeek]} ${d.dayOfMonth}", 13f, if (future) muted else ink, bold = isToday).also {
                    it.layoutParams = LinearLayout.LayoutParams(dp(46), -2)
                })
                r.addView(bar(if (future) 0.0 else v.toDouble() / maxV, color).also { it.layoutParams = LinearLayout.LayoutParams(0, dp(10), 1f) })
                r.addView(text(if (future) "" else money(v), 13f, if (isToday) good else ink, bold = isToday).also {
                    it.gravity = Gravity.END
                    it.layoutParams = LinearLayout.LayoutParams(dp(92), -2)
                })
                addView(r)
            }
        })
    }

    // ---------- VIAJES ----------

    private fun renderViajes() {
        val l = Hub.ledger(this)
        val now = System.currentTimeMillis()
        val today = l.day(now)
        var list: List<TripRec> = emptyList()
        var offers: List<OfferRec> = emptyList()
        synchronized(l) {
            list = l.trips.sortedByDescending { it.t }.take(100)
            offers = l.offers.filter { l.day(it.t) == today }
        }

        col.addView(headline("Viajes", "Los últimos ${list.size}"))
        col.addView(button("Agregar viaje manual") { addTripDialog() }.also {
            (it.layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(12)
        })

        if (list.isEmpty()) {
            col.addView(card { addView(text("Todavía no hay viajes. Cuando termines uno en Uber o Picap aparece aquí; para InDriver agrégalo a mano.", 14f, muted)) })
        }
        var lastDay: LocalDate? = null
        var cur: LinearLayout? = null
        for (t in list) {
            val d = l.day(t.t)
            if (d != lastDay || cur == null) {
                lastDay = d
                col.addView(text(if (d == today) "Hoy · ${capital(d.format(fmtDay))}" else capital(d.format(fmtDay)), 13f, muted, bold = true).pad(top = 6, bottom = 6))
                cur = card { }
                col.addView(cur)
            }
            cur!!.addView(tripRow(t))
        }

        col.addView(card {
            addView(text("Ofertas vistas hoy", 16f, ink, bold = true))
            if (offers.isEmpty()) {
                addView(text("Todavía no se ha visto ninguna oferta hoy.", 14f, muted).pad(top = 4))
            } else {
                addView(kv("Cantidad", "${offers.size}", top = 8))
                addView(kv("Valor promedio", money(offers.sumOf { it.value } / offers.size), top = 4))
                val pk = offers.mapNotNull { it.perKm }
                if (pk.isNotEmpty()) addView(kv("Promedio por km", money(pk.sum() / pk.size), top = 4))
            }
        })
    }

    private fun tripRow(t: TripRec): View {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            setOnLongClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setMessage("¿Borrar este viaje de ${t.app.label} por ${money(t.net)}?")
                    .setPositiveButton("Borrar") { _, _ -> Hub.edit(this@MainActivity) { l2 -> l2.trips.remove(t) } }
                    .setNegativeButton("Cancelar", null).show()
                true
            }
        }
        r.addView(badge(t.app))
        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        val title = t.app.label + (if (t.kind.isNotBlank()) " · ${t.kind}" else "") + (if (t.manual) " · manual" else "")
        mid.addView(text(title, 15f, ink, bold = true))
        mid.addView(text(clock(t.t), 12f, muted))
        val parts = listOfNotNull(t.cash?.let { "Efectivo ${money(it)}" }, t.fee?.let { "Comisión ${money(it)}" })
        if (parts.isNotEmpty()) mid.addView(text(parts.joinToString(" · "), 12f, muted))
        r.addView(mid)
        r.addView(text(money(t.net), 16f, if (t.net < 0) bad else ink, bold = true))
        return r
    }

    private fun addTripDialog() {
        val apps = App.values().toList()
        val box = dialogBox()
        val sp = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, apps.map { it.label }) }
        box.addView(sp)
        val et = field("Lo que te quedó (pesos)", "")
        box.addView(et)
        val cb = CheckBox(this).apply { text = "Pagó en efectivo"; textSize = 15f; setTextColor(ink); minHeight = dp(44) }
        box.addView(cb)
        AlertDialog.Builder(this).setTitle("Agregar viaje manual").setView(box)
            .setPositiveButton("Guardar") { _, _ ->
                val v = num(et.text.toString())?.roundToLong() ?: 0L
                if (v <= 0L) { toast("Escribe un valor"); return@setPositiveButton }
                val app = apps[sp.selectedItemPosition]
                val efectivo = cb.isChecked
                val now = System.currentTimeMillis()
                Hub.edit(this) { it.trips += TripRec(now, app, v, if (efectivo) v else null, null, "", "manual", manual = true); true }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    // ---------- CALCULAR ----------

    private fun renderCalc() {
        col.addView(headline("Calcular", "¿Te conviene el viaje?"))
        val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        col.addView(card {
            addView(label("Precio del viaje (pesos)"))
            addView(field("Ej. 12000", cPrice) { cPrice = it; updateCalc(holder) })
            addView(label("Km a recoger"))
            addView(field("Ej. 1.5", cPick, decimal = true) { cPick = it; updateCalc(holder) })
            addView(label("Km del viaje"))
            addView(field("Ej. 6", cKm, decimal = true) { cKm = it; updateCalc(holder) })
            addView(label("Minutos"))
            addView(field("Ej. 18", cMin, decimal = true) { cMin = it; updateCalc(holder) })
        })
        col.addView(holder)
        updateCalc(holder)

        val c = CostSettings.get(this)
        col.addView(card {
            addView(text("Mis costos", 16f, ink, bold = true))
            addView(text("Estos valores son de ejemplo; cámbialos por los tuyos. Los de inicio suponen una moto.", 12f, muted).pad(top = 4, bottom = 4))
            addView(label("Precio del galón (pesos)"))
            val fGal = field("", c.gallon.toString()); addView(fGal)
            addView(label("Km por galón"))
            val fKmGal = field("", trimNum(c.kmPerGallon), decimal = true); addView(fKmGal)
            addView(label("Desgaste por km (pesos)"))
            val fWear = field("", c.wearPerKm.toString()); addView(fWear)
            addView(label("Meta neta por km (pesos)"))
            val fGoal = field("", c.goalPerKm.toString()); addView(fGoal)
            addView(button("Guardar costos") {
                val gal = num(fGal.text.toString())?.roundToLong()
                val kmg = num(fKmGal.text.toString())
                val wear = num(fWear.text.toString())?.roundToLong()
                val goal = num(fGoal.text.toString())?.roundToLong()
                if (gal == null || kmg == null || kmg <= 0.0 || wear == null || goal == null) { toast("Revisa los números"); return@button }
                CostSettings.set(this@MainActivity, CostSettings.Costs(gal, kmg, wear, goal))
                toast("Costos guardados")
                updateCalc(holder)
            })
        })
    }

    private fun updateCalc(holder: LinearLayout) {
        holder.removeAllViews()
        val c = CostSettings.get(this)
        val price = num(cPrice) ?: 0.0
        val pick = num(cPick) ?: 0.0
        val km = num(cKm) ?: 0.0
        val minutes = num(cMin) ?: 0.0
        if (price <= 0.0) {
            holder.addView(card { addView(text("Escribe el precio del viaje para ver si conviene.", 14f, muted)) })
            return
        }
        val totalKm = pick + km
        val fuelPerKm = c.gallon.toDouble() / c.kmPerGallon
        val costPerKm = fuelPerKm + c.wearPerKm.toDouble()
        val cost = totalKm * costPerKm
        val net = price - cost
        val goal = c.goalPerKm.toDouble()
        holder.addView(card {
            if (totalKm <= 0.0) {
                addView(text("Escribe los km (a recoger y del viaje) para calcular.", 14f, muted))
                return@card
            }
            val perKm = net / totalKm
            val (label, color) = when {
                net <= 0.0 -> "Pierdes plata" to bad
                perKm >= goal -> "Buen viaje" to good
                perKm >= 0.75 * goal -> "Regular" to amber
                else -> "No conviene" to bad
            }
            addView(TextView(this@MainActivity).apply {
                text = label; textSize = 22f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(dp(12), dp(14), dp(12), dp(14))
                background = GradientDrawable().apply { setColor(color); cornerRadius = dp(14).toFloat() }
            })
            addView(kv("Gasolina y desgaste", money(cost.roundToLong()), top = 12))
            addView(kv("Te queda", money(net.roundToLong()), if (net < 0) bad else ink, top = 4))
            addView(kv("Por km (${fmt1(totalKm)} km)", money(perKm.roundToLong()), top = 4))
            if (minutes > 0.0) addView(kv("Por hora", money((net / (minutes / 60.0)).roundToLong()), top = 4))
            addView(kv("Tu meta por km", money(c.goalPerKm), top = 4))
            if (net > 0.0 && perKm < goal) {
                val ask = (ceil((goal * totalKm + cost) / 100.0) * 100.0).toLong()
                addView(text("Para llegar a tu meta pide unos ${money(ask)}", 14f, ink, bold = true).pad(top = 10))
            }
        })
    }

    // ---------- LECTOR ----------

    private fun renderLector() {
        col.addView(headline("Lector", "Lee las ganancias de las apps"))
        val on = serviceOn()
        col.addView(card {
            addView(text(if (on) "● Leyendo Uber y Picap" else "● Apagado", 18f, if (on) good else bad, bold = true))
            if (on) {
                addView(text("Solo lee la pantalla de las apps cuando las abres.", 14f, muted).pad(top = 4))
            } else {
                addView(text("Actívalo en Accesibilidad → Apps instaladas → Panel Conductor – lector. Si sale en gris o bloqueado, primero toca \"Permitir ajustes restringidos\".", 14f, muted).pad(top = 4, bottom = 6))
                addView(button("Abrir Accesibilidad") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
                addView(button("Permitir ajustes restringidos", ghost = true) {
                    toast("En la pantalla que abre: toca ⋮ (arriba a la derecha) → Permitir ajustes restringidos")
                    openAppInfo()
                })
            }
        })

        col.addView(card {
            addView(text("Que Xiaomi no la cierre", 16f, ink, bold = true))
            addView(text("Activa Inicio automático y en Ahorro de batería elige Sin restricciones. Si no, HyperOS la apaga a mitad del turno.", 14f, muted).pad(top = 4, bottom = 6))
            addView(button("Inicio automático", ghost = true) { openAutostart() })
            addView(button("Batería de la app", ghost = true) { openAppInfo() })
        })

        val rec = Store.isRecording(this)
        col.addView(card {
            addView(text("Modo diagnóstico", 16f, ink, bold = true))
            addView(text("Graba las pantallas para mejorar el lector cuando una app cambie. Déjalo apagado normalmente.", 14f, muted).pad(top = 4))
            addView(text(if (rec) "● Grabando" else "● Apagado", 14f, if (rec) bad else muted, bold = true).pad(top = 8))
            addView(button(if (rec) "Apagar diagnóstico" else "Encender diagnóstico", ghost = rec) {
                Store.setRecording(this@MainActivity, !rec); render()
            })
        })

        if (rec) {
            val chosen = if (Store.hasChosen(this)) Store.packages(this).toMutableSet() else defaultChoice().toMutableSet()
            if (!Store.hasChosen(this)) Store.setPackages(this, chosen)
            val counts = Store.counts(this)
            col.addView(card {
                addView(text("Apps que se graban", 16f, ink, bold = true))
                addView(text("Solo se graba lo que marques. Deja marcadas Uber, Picap e InDriver.", 14f, muted).pad(top = 4, bottom = 6))
                for ((label, pkg) in launcherApps(chosen)) {
                    val n = counts[pkg] ?: 0
                    addView(CheckBox(this@MainActivity).apply {
                        text = if (n > 0) "$label  ·  $n pantallas" else label
                        textSize = 15f
                        setTextColor(ink)
                        isChecked = pkg in chosen
                        minHeight = dp(44)
                        setOnCheckedChangeListener { _, c ->
                            if (c) chosen.add(pkg) else chosen.remove(pkg)
                            Store.setPackages(this@MainActivity, chosen)
                        }
                    })
                }
            })
            val f = Store.file(this)
            val kb = if (f.exists()) f.length() / 1024 else 0L
            col.addView(card {
                addView(text("Enviar la grabación", 16f, ink, bold = true))
                addView(text(
                    if (kb == 0L) "Todavía no hay nada grabado. Abre Uber, Picap o InDriver y haz un turno normal."
                    else "Grabado: $kb KB · ${counts.values.sum()} pantallas. Al terminar el turno, expórtalo y mándamelo por el chat.",
                    14f, muted).pad(top = 4, bottom = 6))
                addView(button("Exportar archivo") { export() })
                addView(button("Borrar grabación", ghost = true) {
                    AlertDialog.Builder(this@MainActivity)
                        .setMessage("¿Borrar todo lo grabado?")
                        .setPositiveButton("Borrar") { _, _ -> Store.clear(this@MainActivity); render() }
                        .setNegativeButton("Cancelar", null).show()
                })
            })
        }

        col.addView(text("Solo lee la pantalla, no toca ni acepta nada. Tus datos se quedan en el celular.", 12f, muted).pad(top = 8))
        col.addView(text("Versión ${BuildConfig.VERSION_NAME}", 12f, muted).pad(top = 4))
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
            .filter { it.second != packageName && com.vartedes.panelconductor.core.App.of(it.second) != null }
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

    // ---------- formato ----------

    private fun money(v: Long): String {
        val s = abs(v).toString()
        val sb = StringBuilder()
        for ((i, ch) in s.withIndex()) {
            if (i > 0 && (s.length - i) % 3 == 0) sb.append('.')
            sb.append(ch)
        }
        return (if (v < 0) "-\$ " else "\$ ") + sb
    }

    private fun zone(): ZoneId = ZoneId.systemDefault()
    private fun clock(t: Long): String = Instant.ofEpochMilli(t).atZone(zone()).format(fmtTime)
    private fun clockHm(t: Long): String = Instant.ofEpochMilli(t).atZone(zone()).format(fmtHm)
    private fun fmt1(d: Double): String = String.format(loc, "%.1f", d)
    private fun hm(minutes: Double): String { val m = minutes.toInt(); return "${m / 60} h ${m % 60} m" }
    private fun viajes(n: Int) = if (n == 1) "1 viaje" else "$n viajes"
    private fun capital(s: String) = s.replaceFirstChar { it.uppercase() }
    private fun trimNum(d: Double): String = if (d == Math.floor(d)) d.toLong().toString() else d.toString()
    private fun num(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()

    private fun appColor(a: App): Int = when (a) {
        App.UBER -> Color.parseColor("#111113")
        App.PICAP -> Color.parseColor("#D6266E")
        App.INDRIVER -> Color.parseColor("#4E8A00")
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

    private fun headline(title: String, sub: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 0, 0, dp(14))
        addView(text(title, 26f, ink, bold = true))
        addView(text(sub, 14f, muted).pad(top = 2))
    }

    private fun label(s: String) = text(s, 13f, muted).pad(top = 10, bottom = 2)

    /** Fila "etiqueta ........ valor". */
    private fun kv(k: String, v: String, color: Int = ink, top: Int = 0): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
        addView(text(k, 14f, muted).also { it.layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        addView(text(v, 15f, color, bold = true))
    }

    private fun card(body: LinearLayout.() -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(14))
        background = GradientDrawable().apply {
            setColor(Color.WHITE); cornerRadius = dp(18).toFloat(); setStroke(dp(1), line)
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
            if (ghost) setStroke(dp(1), line)
        }
        minHeight = dp(50)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun field(hintText: String, init: String, decimal: Boolean = false, onChange: ((String) -> Unit)? = null): EditText =
        EditText(this).apply {
            hint = hintText
            inputType = InputType.TYPE_CLASS_NUMBER or (if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0)
            textSize = 17f
            setTextColor(ink)
            setSingleLine()
            setText(init)
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            if (onChange != null) addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { onChange(s?.toString() ?: "") }
            })
        }

    private fun dialogBox() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(22), dp(12), dp(22), dp(4))
    }

    private fun badge(a: App): TextView = TextView(this).apply {
        text = a.label.take(1); textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        background = GradientDrawable().apply { setColor(appColor(a)); cornerRadius = dp(10).toFloat() }
        layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(12) }
    }

    /** Barra fina; la parte llena es [frac] (0..1) del ancho. El que la usa le pone el layoutParams. */
    private fun bar(frac: Double, color: Int): LinearLayout {
        val f = frac.coerceIn(0.0, 1.0)
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 1000f
            background = GradientDrawable().apply { setColor(track); cornerRadius = dp(5).toFloat() }
            addView(View(this@MainActivity).apply {
                background = GradientDrawable().apply { setColor(color); cornerRadius = dp(5).toFloat() }
                layoutParams = LinearLayout.LayoutParams(0, -1, (f * 1000.0).toFloat())
            })
        }
    }

    /** Fila de una app: insignia, nombre, valor, viajes, línea chica y barra de participación. */
    private fun appBlock(a: App, s: Ledger.Sum, sub: String, extra: String?, share: Double): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(8) }
        }
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        r.addView(badge(a))
        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        mid.addView(text(a.label, 16f, ink, bold = true))
        mid.addView(text(sub, 12f, muted))
        if (extra != null) mid.addView(text(extra, 12f, muted))
        r.addView(mid)
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        right.addView(text(money(s.value), 17f, if (s.value < 0) bad else ink, bold = true).also { it.gravity = Gravity.END })
        right.addView(text(viajes(s.trips), 12f, muted).also { it.gravity = Gravity.END })
        r.addView(right)
        box.addView(r)
        box.addView(bar(share, appColor(a)).also { it.layoutParams = LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(8) } })
        return box
    }

    companion object {
        private const val REQ_PERMS = 21
    }
}
