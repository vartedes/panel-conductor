package com.vartedes.panelconductor

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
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
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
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

    private enum class Tab(val label: String) { HOY("Hoy"), SEMANA("Semana"), CALC("Calcular"), JORNADA("Jornada") }

    // ---------- paleta ----------
    private val cBg = Color.parseColor("#0A0A0B")
    private val cCard = Color.parseColor("#131316")
    private val cDivider = Color.parseColor("#26262A")
    private val cText = Color.parseColor("#F4F4F2")
    private val cSecondary = Color.parseColor("#B4B4AE")
    private val cMuted = Color.parseColor("#8A8A85")
    private val cFaint = Color.parseColor("#6E6E69")
    private val cNeg = Color.parseColor("#FF8A7A")
    private val cLime = Color.parseColor("#C8FF3D")
    private val cAmber = Color.parseColor("#FFB13D")
    private val cRed = Color.parseColor("#FF6B5E")
    private val cNav = Color.parseColor("#17171A")
    private val cNavStroke = Color.parseColor("#222226")
    private val cTrack = Color.parseColor("#17171A")
    private val cBarGray = Color.parseColor("#3A3A40")
    private val cGrid = Color.parseColor("#1E1E22")
    private val cOutline = Color.parseColor("#2A2A2F")
    private val cField = Color.parseColor("#1B1B1F")

    private val loc: Locale = Locale.forLanguageTag("es-CO")
    private val fmtTime = DateTimeFormatter.ofPattern("h:mm a", loc)
    private val dayNames = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")
    private val monShort = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")

    // ---------- tipografías ----------
    private fun numFont(w: Int): Typeface = try {
        Typeface.Builder(assets, "SpaceGrotesk.ttf").setFontVariationSettings("'wght' $w").build() ?: Typeface.DEFAULT_BOLD
    } catch (t: Throwable) { Typeface.DEFAULT_BOLD }
    private val f400: Typeface by lazy { numFont(400) }
    private val f600: Typeface by lazy { numFont(600) }
    private val f700: Typeface by lazy { numFont(700) }
    private val semi: Typeface by lazy {
        if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, 600, false) else Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private lateinit var col: LinearLayout
    private lateinit var scroll: ScrollView
    private val tabViews = ArrayList<TextView>()
    private var tab = Tab.HOY
    private var pendingAnchor: String? = null
    private var readerAnchor: View? = null
    private var fuelAnchor: View? = null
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

    // campos de Jornada sin guardar (para que un repintado no borre lo que se está escribiendo)
    private var fStation: String? = null
    private var fKmGal: String? = null
    private var fWear: String? = null
    private var fGoal: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = cBg
        window.navigationBarColor = cBg
        window.decorView.systemUiVisibility = window.decorView.systemUiVisibility and
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(cBg) }
        scroll = ScrollView(this).apply { setBackgroundColor(cBg); isVerticalScrollBarEnabled = false }
        col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(20))
        }
        scroll.addView(col, ViewGroup.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(cNav, 22, cNavStroke, 1)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            gravity = Gravity.CENTER_VERTICAL
        }
        for (t in Tab.values()) {
            val v = TextView(this).apply {
                text = t.label; textSize = 13f; gravity = Gravity.CENTER
                minHeight = dp(48)
                setOnClickListener { goTab(t) }
            }
            tabViews.add(v)
            nav.addView(v, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(2); rightMargin = dp(2) })
        }
        root.addView(nav, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), dp(6), dp(14), dp(14)) })
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        FuelPrice.refresh(this)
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

    /** Repinta las pestañas con datos; Calcular tiene campos vivos y Jornada no se toca mientras se escribe. */
    private fun refreshLive() {
        when (tab) {
            Tab.HOY, Tab.SEMANA -> render()
            Tab.JORNADA -> if (currentFocus !is EditText) render()
            Tab.CALC -> {}
        }
    }

    private fun goTab(t: Tab, anchor: String? = null) {
        tab = t
        pendingAnchor = anchor
        render(resetScroll = true)
    }

    private fun render(resetScroll: Boolean = false) {
        val y = if (resetScroll) 0 else scroll.scrollY
        col.removeAllViews()
        readerAnchor = null
        fuelAnchor = null
        updateNav()
        try {
            when (tab) {
                Tab.HOY -> renderHoy()
                Tab.SEMANA -> renderSemana()
                Tab.CALC -> renderCalc()
                Tab.JORNADA -> renderJornada()
            }
        } catch (t: Throwable) {
            col.put(text("Algo falló al mostrar esta pantalla: ${t.message}", 14f, cNeg))
        }
        val anchor = pendingAnchor
        pendingAnchor = null
        scroll.post {
            val target = when (anchor) {
                "lector" -> readerAnchor?.top
                "gas" -> fuelAnchor?.top
                else -> null
            }
            scroll.scrollTo(0, target ?: y)
        }
    }

    private fun updateNav() {
        for ((i, t) in Tab.values().withIndex()) {
            val v = tabViews[i]
            val sel = t == tab
            v.setTextColor(if (sel) cBg else cSecondary)
            v.typeface = if (sel) semi else Typeface.create("sans-serif-medium", Typeface.NORMAL)
            v.background = rounded(if (sel) cLime else Color.TRANSPARENT, 16)
        }
    }

    // ---------- datos ----------

    private class Rates(val fuelPerKm: Double, val wearPerKm: Double, val kmPerGal: Double, val goal: Long, val info: FuelPrice.Info)

    private fun rates(): Rates {
        val info = FuelPrice.get(this)
        val c = CostSettings.get(this)
        val kpg = if (c.kmPerGallon > 0.0) c.kmPerGallon else 1.0
        return Rates(info.price.toDouble() / kpg, c.wearPerKm.toDouble(), kpg, c.goalPerKm, info)
    }

    private class DayStats(
        val gross: Long, val trips: Int, val km: Double, val minutes: Double, val expenses: Long,
        val sums: List<Pair<App, Ledger.Sum>>, val updated: Long?
    )

    private fun dayStats(l: Ledger, d: LocalDate, now: Long): DayStats = synchronized(l) {
        val sums = App.values().map { it to l.daySum(d, it) }
        DayStats(
            sums.sumOf { it.second.value }, sums.sumOf { it.second.trips },
            l.kmIn(d, d), l.minutesIn(d, d, now), l.expensesIn(d, d),
            sums, sums.mapNotNull { it.second.updatedAt }.filter { it > 0L }.maxOrNull()
        )
    }

    // ---------- HOY ----------

    private fun renderHoy() {
        val l = Hub.ledger(this)
        val now = System.currentTimeMillis()
        val today = l.day(now)
        val s = dayStats(l, today, now)
        val bals: Map<App, BalanceRec> = synchronized(l) { HashMap(l.balances) }
        val r = rates()
        val on = serviceOn()

        val hasKm = s.km >= 0.2
        val costs = s.km * (r.fuelPerKm + r.wearPerKm)
        val net = s.gross - costs - s.expenses
        val netPerKm: Double? = if (hasKm) net / s.km else null
        val netPerHour: Double? = if (s.minutes >= 5.0) net / (s.minutes / 60.0) else null
        val empty = s.gross == 0L && s.trips == 0 && !hasKm && s.expenses == 0L

        // cabecera
        val head = hbox()
        val left = vbox()
        left.put(text(dateHeader(today), 12f, cMuted).also { it.letterSpacing = 0.13f })
        val status = hbox()
        val dotColor: Int
        val statusText: String
        when {
            on && s.updated != null -> { dotColor = cLime; statusText = "Leyendo Uber y Picap · ${clock(s.updated)}" }
            on -> { dotColor = cAmber; statusText = "Lector activo · esperando datos" }
            else -> { dotColor = cRed; statusText = "Lector apagado — toca para activarlo" }
        }
        status.put(dot(dotColor), w = dp(7), h = dp(7))
        status.put(text(statusText, 13f, cSecondary), 0, 0).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(6) }
        status.setOnClickListener { goTab(Tab.JORNADA, "lector") }
        left.put(status, top = 2)
        head.put(left, w = 0, weight = 1f)
        val chip = text("⛽ ${money(r.info.price)}/gal", 12f, cSecondary).apply {
            background = rounded(Color.TRANSPARENT, 20, cDivider, 1)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { goTab(Tab.JORNADA, "gas") }
        }
        head.put(chip, w = -2).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(10) }
        col.put(head)

        // héroe
        col.put(text(if (empty) "Te queda hoy" else "Te queda hoy, libre de gasolina y desgaste", 13f, cMuted), top = 26)
        col.put(bigNumber(money(net.roundToLong()), 68f, if (empty) cFaint else if (net < 0) cNeg else cLime), top = 4)
        if (!empty) {
            val summary = SpannableStringBuilder().part("Ganaste ", cSecondary).part(money(s.gross), cText, true)
                .part(" · ${viajes(s.trips)}", cSecondary)
            if (s.minutes >= 1.0) summary.part(" · ${dur(s.minutes)}", cSecondary)
            col.put(text(summary, 14f, cSecondary), top = 6)
        } else {
            col.put(text("Abre Uber o Picap y aquí verás tu plata al instante", 14f, cSecondary), top = 6)
        }

        if (!empty) {
            // 3 celdas
            val grid = hbox(false).apply { background = rounded(cGrid, 18); clipToOutline = true }
            grid.put(statCell("Km hoy", if (hasKm) fmt1(s.km) else "–"), w = 0, weight = 1f)
            grid.put(statCell("Neto por km", dashMoney(netPerKm)), w = 0, weight = 1f).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(1) }
            grid.put(statCell("Neto por hora", dashMoney(netPerHour)), w = 0, weight = 1f).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(1) }
            col.put(grid, top = 24)

            // la cuenta por km
            col.put(card {
                put(caption("La cuenta por km"))
                if (!hasKm) {
                    put(text("Inicia la jornada para contar los km", 14f, cSecondary), top = 10)
                } else {
                    put(line("Ganas por km", money((s.gross / s.km).roundToLong()), cText), top = 10)
                    val gl = SpannableStringBuilder().part("Gasolina por km ", cSecondary).part("(${trimNum(r.kmPerGal)} km/gal)", cFaint)
                    put(line(gl, negMoney(r.fuelPerKm), cNeg), top = 10)
                    put(line("Desgaste por km", negMoney(r.wearPerKm), cNeg), top = 10)
                    if (s.expenses > 0L) put(line("Gastos por km", negMoney(s.expenses / s.km), cNeg), top = 10)
                    rule(10)
                    put(line("Te queda por km", money((net / s.km).roundToLong()), cLime, size = 15f, labelColor = cText, boldLabel = true), top = 10)
                }
            }, top = 14)
        }

        // apps
        val rows = vbox()
        for ((a, sum) in s.sums) rows.put(appRow(a, sum, bals[a]), top = if (rows.childCount == 0) 0 else 8)
        col.put(rows, top = 14)
    }

    private fun appRow(a: App, s: Ledger.Sum, bal: BalanceRec?): View {
        val none = s.value == 0L && s.trips == 0
        val row = hbox().apply {
            background = rounded(cCard, 16)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            if (none) alpha = 0.55f
        }
        row.put(badge(a), w = dp(34), h = dp(34))
        val mid = vbox()
        mid.put(text(a.label, 15f, cText, bold = true))
        val sub = SpannableStringBuilder()
        if (none) sub.part("Sin viajes hoy", cMuted)
        else {
            sub.part(viajes(s.trips), cMuted)
            if (bal != null) {
                sub.part(" · ${if (a == App.PICAP) "Pica\$h" else "saldo"} ", cMuted)
                sub.part(money(bal.value), if (bal.value < 0) cNeg else cMuted)
            }
        }
        mid.put(text(sub, 12f, cMuted), top = 2)
        row.put(mid, w = 0, weight = 1f).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(12) }
        row.put(num(money(s.value), 22f, if (s.value < 0) cNeg else cText, 600), w = -2)
        return row
    }

    private fun statCell(label: String, value: String): View = vbox().apply {
        setBackgroundColor(cCard)
        setPadding(dp(12), dp(14), dp(12), dp(14))
        put(text(label, 11f, cMuted))
        put(num(value, 24f, cText, 600).also { it.maxLines = 1 }, top = 4)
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
        val sp = Spinner(this).apply { adapter = darkAdapter(types) }
        box.addView(sp, LinearLayout.LayoutParams(-1, -2))
        val et = dialogField("Valor (pesos)", false)
        box.addView(et, LinearLayout.LayoutParams(-1, -2))
        darkDialog().setTitle("Agregar gasto").setView(box)
            .setPositiveButton("Guardar") { _, _ ->
                val v = parseNum(et.text.toString())?.roundToLong() ?: 0L
                if (v <= 0L) { toast("Escribe un valor"); return@setPositiveButton }
                val type = types[sp.selectedItemPosition]
                val now = System.currentTimeMillis()
                Hub.edit(this) { it.expenses += ExpenseRec(now, type, v); true }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun addTripDialog() {
        val apps = App.values().toList()
        val box = dialogBox()
        val sp = Spinner(this).apply { adapter = darkAdapter(apps.map { it.label }) }
        box.addView(sp, LinearLayout.LayoutParams(-1, -2))
        val et = dialogField("Lo que te quedó (pesos)", false)
        box.addView(et, LinearLayout.LayoutParams(-1, -2))
        val cb = CheckBox(this).apply {
            text = "Pagó en efectivo"; textSize = 15f; setTextColor(cText); minHeight = dp(44)
            buttonTintList = ColorStateList.valueOf(cLime)
        }
        box.addView(cb, LinearLayout.LayoutParams(-1, -2))
        darkDialog().setTitle("Agregar viaje manual").setView(box)
            .setPositiveButton("Guardar") { _, _ ->
                val v = parseNum(et.text.toString())?.roundToLong() ?: 0L
                if (v <= 0L) { toast("Escribe un valor"); return@setPositiveButton }
                val app = apps[sp.selectedItemPosition]
                val efectivo = cb.isChecked
                val now = System.currentTimeMillis()
                Hub.edit(this) { it.trips += TripRec(now, app, v, if (efectivo) v else null, null, "", "manual", manual = true); true }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    // ---------- SEMANA ----------

    private class WeekStats(
        val sums: List<Pair<App, Ledger.Sum>>, val days: List<Pair<LocalDate, Long>>,
        val expenses: Long, val km: Double, val last: Long, val best: Pair<App, Double>?
    )

    private fun renderSemana() {
        val l = Hub.ledger(this)
        val now = System.currentTimeMillis()
        val today = l.day(now)
        val mon = l.monday(today)
        val sun = mon.plusDays(6)
        val r = rates()
        val w = synchronized(l) {
            val sums = App.values().map { it to l.weekSum(today, it) }
            val days = (0..6).map { i ->
                val d = mon.plusDays(i.toLong())
                d to App.values().sumOf { a -> l.daySum(d, a).value }
            }
            val last = App.values().sumOf { a -> l.weekSum(mon.minusDays(7), a).value }
            var best: Pair<App, Double>? = null
            for (a in App.values()) {
                var v = 0L
                var k = 0.0
                for (i in 0..6) {
                    val d = mon.plusDays(i.toLong())
                    if (d.isAfter(today)) break
                    val ds = l.daySum(d, a)
                    val sk = ds.km
                    if (sk != null && sk > 0.0) { v += ds.value; k += sk }
                }
                if (k >= 1.0 && v > 0L) {
                    val pk = v / k
                    val b = best
                    if (b == null || pk > b.second) best = a to pk
                }
            }
            WeekStats(sums, days, l.expensesIn(mon, sun), l.kmIn(mon, sun), last, best)
        }
        val total = w.sums.sumOf { it.second.value }
        val trips = w.sums.sumOf { it.second.trips }
        val costs = w.km * (r.fuelPerKm + r.wearPerKm)
        val net = total - costs - w.expenses

        // cabecera
        val head = hbox()
        val range = if (mon.month == sun.month) "${mon.dayOfMonth} – ${sun.dayOfMonth} ${monShort[sun.monthValue - 1]}"
        else "${mon.dayOfMonth} ${monShort[mon.monthValue - 1]} – ${sun.dayOfMonth} ${monShort[sun.monthValue - 1]}"
        head.put(text("Semana $range".uppercase(loc), 12f, cMuted).also { it.letterSpacing = 0.13f }, w = 0, weight = 1f)
        if (w.last > 0L) {
            val pct = ((total - w.last).toDouble() / w.last * 100.0).roundToLong()
            val sb = SpannableStringBuilder().part("vs. semana pasada ", cSecondary)
                .part((if (pct >= 0) "+" else "−") + abs(pct) + "%", if (pct >= 0) cLime else cNeg)
            val chip = text(sb, 12f, cSecondary).apply {
                background = rounded(Color.TRANSPARENT, 20, cDivider, 1)
                setPadding(dp(12), dp(8), dp(12), dp(8))
            }
            head.put(chip, w = -2)
        }
        col.put(head)

        // héroe
        col.put(text("Te queda esta semana", 13f, cMuted), top = 24)
        col.put(bigNumber(money(net.roundToLong()), 68f, if (net < 0) cNeg else cLime), top = 4)
        val summary = SpannableStringBuilder().part("Ganaste ", cSecondary).part(money(total), cText, true)
            .part(" · ${viajes(trips)} · ${kmShort(w.km)} km", cSecondary)
        col.put(text(summary, 14f, cSecondary), top = 6)

        // días
        val letters = mapOf(DayOfWeek.MONDAY to "L", DayOfWeek.TUESDAY to "M", DayOfWeek.WEDNESDAY to "X", DayOfWeek.THURSDAY to "J",
            DayOfWeek.FRIDAY to "V", DayOfWeek.SATURDAY to "S", DayOfWeek.SUNDAY to "D")
        val maxV = max(1L, w.days.maxOf { it.second })
        val daysBox = vbox()
        for ((d, v) in w.days) {
            val future = d.isAfter(today)
            val isToday = d == today
            val row = hbox().apply { if (future) alpha = 0.4f }
            row.put(text("${letters[d.dayOfWeek]} ${d.dayOfMonth}", 13f, if (isToday) cText else cMuted, bold = isToday), w = dp(40))
            val fill = when {
                future -> 0.0
                else -> v.toDouble() / maxV
            }
            val track = bar(fill, if (isToday) cLime else cBarGray, 6)
            track.background = if (future) dashed(cOutline, 6) else rounded(cTrack, 6)
            row.put(track, w = 0, h = dp(22), weight = 1f).also { (it.layoutParams as LinearLayout.LayoutParams).apply { leftMargin = dp(10); rightMargin = dp(10) } }
            val valueView = when {
                future -> text("—", 13f, cMuted)
                v == 0L && !isToday -> text("Descanso", 13f, cFaint)
                else -> num(money(v), 13f, cText, if (isToday) 600 else 400)
            }
            valueView.gravity = Gravity.END
            row.put(valueView, w = dp(84))
            daysBox.put(row, top = if (daysBox.childCount == 0) 0 else 10)
        }
        col.put(daysBox, top = 26)

        // cuentas claras
        col.put(card {
            put(caption("Cuentas claras"))
            var first = true
            for ((a, s) in w.sums) {
                if (s.value == 0L && s.trips == 0) continue
                put(line("${a.label} · ${viajes(s.trips)}", money(s.value), if (s.value < 0) cNeg else cText), top = 10)
                first = false
            }
            if (first) put(text("Todavía no hay ganancias esta semana", 14f, cSecondary), top = 10)
            put(line("Gasolina · ${fmt1(w.km / r.kmPerGal)} gal", negMoney(w.km * r.fuelPerKm), cNeg), top = 10)
            put(line("Desgaste · ${kmShort(w.km)} km", negMoney(w.km * r.wearPerKm), cNeg), top = 10)
            if (w.expenses > 0L) put(line("Gastos", negMoney(w.expenses.toDouble()), cNeg), top = 10)
            rule(10)
            put(line("Te queda", money(net.roundToLong()), if (net < 0) cNeg else cLime, size = 15f, labelColor = cText, boldLabel = true), top = 10)
            val b = w.best
            if (b != null) {
                put(line("Mejor app por km", "${b.first.label} · ${money(b.second.roundToLong())}/km", cText, size = 13f, labelColor = cMuted, labelSize = 13f), top = 10)
            }
        }, top = 22)
    }

    // ---------- CALCULAR ----------

    private fun renderCalc() {
        val r = rates()
        val head = hbox()
        head.put(text("¿VALE LA PENA?", 12f, cMuted).also { it.letterSpacing = 0.13f }, w = 0, weight = 1f)
        val ms = monthShort(r.info.month)
        val chip = text("Gasolina ${r.info.city} ${money(r.info.price)}" + (if (ms.isNotEmpty()) " · $ms" else ""), 12f, cSecondary).apply {
            background = rounded(Color.TRANSPARENT, 20, cDivider, 1)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        head.put(chip, w = -2)
        col.put(head)

        val verdictHolder = vbox()
        val breakdownHolder = vbox()
        col.put(verdictHolder, top = 18)

        val inputs = vbox()
        inputs.put(inputCard("Precio del viaje", bigField(cPrice, 34f, false) { cPrice = it; updateCalc(verdictHolder, breakdownHolder) }))
        val two = hbox(false)
        two.put(inputCard("Km a recoger", bigField(cPick, 24f, true) { cPick = it; updateCalc(verdictHolder, breakdownHolder) }), w = 0, weight = 1f)
        two.put(inputCard("Km del viaje", bigField(cKm, 24f, true) { cKm = it; updateCalc(verdictHolder, breakdownHolder) }), w = 0, weight = 1f)
            .also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(10) }
        inputs.put(two, top = 10)
        inputs.put(inputCard("Minutos", bigField(cMin, 24f, false) { cMin = it; updateCalc(verdictHolder, breakdownHolder) }), top = 10)
        col.put(inputs, top = 18)

        col.put(breakdownHolder, top = 14)
        updateCalc(verdictHolder, breakdownHolder)
    }

    private fun updateCalc(vh: LinearLayout, bh: LinearLayout) {
        vh.removeAllViews()
        bh.removeAllViews()
        val r = rates()
        val price = parseNum(cPrice) ?: 0.0
        val pick = parseNum(cPick) ?: 0.0
        val km = parseNum(cKm) ?: 0.0
        val minutes = parseNum(cMin) ?: 0.0
        val totalKm = pick + km
        val goal = r.goal.toDouble()
        val fuelCost = totalKm * r.fuelPerKm
        val wearCost = totalKm * r.wearPerKm
        val net = price - fuelCost - wearCost
        val ready = price > 0.0 && totalKm > 0.0

        val label: String
        val bgColor: Int
        val fg: Int
        var perKm = 0.0
        if (!ready) {
            label = "Escribe precio y km"; bgColor = cBarGray; fg = cText
        } else {
            perKm = net / totalKm
            fg = cBg
            when {
                net <= 0.0 -> { label = "Pierdes plata"; bgColor = cRed }
                perKm < 0.75 * goal -> { label = "No conviene"; bgColor = cRed }
                perKm < goal -> { label = "Regular"; bgColor = cAmber }
                else -> { label = "Buen viaje"; bgColor = cLime }
            }
        }
        val box = vbox().apply {
            background = rounded(bgColor, 22)
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        box.put(text(label, 13f, fg, bold = true).also { it.letterSpacing = 0.03f })
        box.put(bigNumber(if (ready) money(net.roundToLong()) else "–", 60f, fg, -0.042f), top = 4)
        if (ready) {
            val perHour = if (minutes > 0.0) money((net / (minutes / 60.0)).roundToLong()) else "–"
            box.put(text("te quedan · ${money(perKm.roundToLong())} por km · $perHour por hora", 14f, fg, bold = false), top = 4)
            if (net > 0.0 && perKm < goal) {
                val ask = (ceil((goal * totalKm + fuelCost + wearCost) / 100.0) * 100.0).toLong()
                box.put(text("Para tu meta pide unos ${money(ask)}", 13f, fg, bold = true), top = 6)
            }
        } else {
            box.put(text("Así sabes si te conviene antes de aceptar", 14f, fg), top = 4)
        }
        vh.put(box)

        bh.put(card {
            put(line("Km en total", kmShort(totalKm) + " km", cText))
            put(line(SpannableStringBuilder().part("Gasolina ", cSecondary).part("(${money(r.fuelPerKm.roundToLong())}/km)", cFaint), negMoney(fuelCost), cNeg), top = 10)
            put(line(SpannableStringBuilder().part("Desgaste ", cSecondary).part("(${money(r.wearPerKm.roundToLong())}/km)", cFaint), negMoney(wearCost), cNeg), top = 10)
            put(line("Tu meta", "${money(r.goal)} por km", cMuted, size = 13f, labelColor = cMuted, labelSize = 13f, boldValue = false), top = 10)
        })
    }

    // ---------- JORNADA ----------

    private fun renderJornada() {
        val l = Hub.ledger(this)
        val now = System.currentTimeMillis()
        val today = l.day(now)
        val s = dayStats(l, today, now)
        val r = rates()
        val shift: Pair<Double, Long>? = synchronized(l) { l.activeShift()?.let { Pair(it.km, it.start) } }
        val todayTrips: List<TripRec> = synchronized(l) { l.trips.filter { l.day(it.t) == today }.sortedByDescending { it.t }.take(20) }
        val todayExp: List<ExpenseRec> = synchronized(l) { l.expenses.filter { l.day(it.t) == today }.sortedByDescending { it.t } }
        val net = s.gross - s.km * (r.fuelPerKm + r.wearPerKm) - s.expenses

        col.put(text("JORNADA", 12f, cMuted).also { it.letterSpacing = 0.13f })

        // 1. jornada
        col.put(card {
            put(caption("Jornada"))
            if (shift != null) {
                val big = hbox()
                big.put(bigNumber(fmt1(shift.first), 52f, cText), w = -2)
                big.put(text("km", 18f, cMuted), w = -2).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(8) }
                put(big, top = 8)
                put(text("${dur((now - shift.second) / 60000.0)} en marcha", 14f, cSecondary), top = 4)
                val perKm = if (s.km >= 0.2) money((net / s.km).roundToLong()) else "–"
                put(line("Te queda por km", perKm, cLime, size = 15f, labelColor = cText, boldLabel = true), top = 14)
                put(button("Terminar jornada", 2) { GpsService.stop(this@MainActivity); handler.postDelayed({ render() }, 700L) }, top = 14)
            } else {
                put(button("Iniciar jornada", 0, 56) { startShift() }, top = 12)
                put(text("Cuenta los km con el GPS aunque apagues la pantalla.", 12f, cMuted), top = 10)
            }
        }, top = 14)

        // 2. gastos
        col.put(card {
            put(caption("Gastos de hoy"))
            put(num(money(s.expenses), 30f, cText, 600), top = 8)
            if (todayExp.isEmpty()) put(text("Sin gastos hoy", 14f, cSecondary), top = 4)
            for (e in todayExp) put(line("${e.type} · ${clock(e.t)}", money(e.value), cText), top = 10)
            put(button("Agregar gasto", 1) { addExpenseDialog() }, top = 14)
        }, top = 14)

        // 3. viajes
        col.put(card {
            put(caption("Viajes de hoy"))
            if (todayTrips.isEmpty()) {
                put(text("Todavía no hay viajes hoy. Cuando termines uno en Uber o Picap aparece aquí; para InDriver agrégalo a mano.", 14f, cSecondary), top = 10)
            }
            for (t in todayTrips) put(tripRow(t), top = 12)
            put(button("Agregar viaje manual", 1) { addTripDialog() }, top = 14)
        }, top = 14)

        // 4. gasolina
        val info = r.info
        val gas = card {
            put(caption("Gasolina"))
            val sp = Spinner(this@MainActivity).apply {
                adapter = darkAdapter(info.cities)
                background = rounded(cField, 14, cDivider, 1)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                minimumHeight = dp(48)
                setPopupBackgroundDrawable(rounded(cField, 12))
                setSelection(info.cities.indexOf(info.city).coerceAtLeast(0), false)
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                        val c = info.cities[pos]
                        if (c != FuelPrice.get(this@MainActivity).city) FuelPrice.setCity(this@MainActivity, c)
                    }
                    override fun onNothingSelected(p: AdapterView<*>?) {}
                }
            }
            put(sp, top = 10)
            val off = info.official ?: info.price
            val month = if (info.month.isNotBlank()) " · ${info.month}" else ""
            put(text("${money(off)} por galón$month · precio oficial", 14f, cSecondary), top = 10)
            if (info.manual) put(text("Usando el precio de tu estación: ${money(info.price)}", 13f, cLime, bold = true), top = 4)
            val et = bigField(fStation ?: (if (info.manual) info.price.toString() else ""), 22f, false) { fStation = it }
            put(inputCard("Mi estación cobra (por galón)", et), top = 12)
            put(button("Guardar precio", 0) {
                val v = parseNum(et.text.toString())?.roundToLong() ?: 0L
                if (v <= 0L) { toast("Escribe el precio del galón"); return@button }
                FuelPrice.setManual(this@MainActivity, v)
                fStation = null; hideKeyboard(); toast("Precio guardado"); render()
            }, top = 12)
            put(button("Usar precio oficial", 1) {
                FuelPrice.setManual(this@MainActivity, 0L)
                fStation = null; hideKeyboard(); render()
            }, top = 8)
            put(text("El Gobierno fija el precio cada mes; la app lo actualiza sola.", 12f, cMuted), top = 10)
        }
        fuelAnchor = gas
        col.put(gas, top = 14)

        // 5. mi moto
        val c = CostSettings.get(this)
        col.put(card {
            put(caption("Mi moto"))
            val eKm = bigField(fKmGal ?: trimNum(c.kmPerGallon), 22f, true) { fKmGal = it }
            val eWear = bigField(fWear ?: c.wearPerKm.toString(), 22f, false) { fWear = it }
            val eGoal = bigField(fGoal ?: c.goalPerKm.toString(), 22f, false) { fGoal = it }
            put(inputCard("Km por galón", eKm), top = 12)
            put(inputCard("Desgaste por km (pesos)", eWear), top = 10)
            put(inputCard("Meta neta por km (pesos)", eGoal), top = 10)
            put(button("Guardar", 0) {
                val kmg = parseNum(eKm.text.toString())
                val wear = parseNum(eWear.text.toString())?.roundToLong()
                val goal = parseNum(eGoal.text.toString())?.roundToLong()
                if (kmg == null || kmg <= 0.0 || wear == null || goal == null) { toast("Revisa los números"); return@button }
                val cur = CostSettings.get(this@MainActivity)
                CostSettings.set(this@MainActivity, CostSettings.Costs(cur.gallon, kmg, wear, goal))
                fKmGal = null; fWear = null; fGoal = null
                hideKeyboard(); toast("Guardado"); render()
            }, top = 12)
        }, top = 14)

        // 6. lector
        renderLector()

        // 7. pie
        col.put(text("Solo lee Uber, Picap e InDriver. No toca ni acepta nada. Tus datos se quedan en el celular.", 12f, cMuted), top = 8)
        col.put(text("Versión " + BuildConfig.VERSION_NAME, 12f, cFaint), top = 4)
    }

    private fun tripRow(t: TripRec): View {
        val r = hbox().apply {
            setOnLongClickListener {
                darkDialog()
                    .setMessage("¿Borrar este viaje de ${t.app.label} por ${money(t.net)}?")
                    .setPositiveButton("Borrar") { _, _ -> Hub.edit(this@MainActivity) { l2 -> l2.trips.remove(t) } }
                    .setNegativeButton("Cancelar", null).show()
                true
            }
        }
        r.put(badge(t.app), w = dp(34), h = dp(34))
        val mid = vbox()
        val kind = if (t.kind.isNotBlank()) " · ${t.kind}" else ""
        val manual = if (t.manual) " · manual" else ""
        mid.put(text(t.app.label + kind + manual, 15f, cText, bold = true))
        mid.put(text(clock(t.t), 12f, cMuted), top = 1)
        val parts = listOfNotNull(t.cash?.let { "Efectivo ${money(it)}" }, t.fee?.let { "Comisión ${money(it)}" })
        if (parts.isNotEmpty()) mid.put(text(parts.joinToString(" · "), 12f, cMuted), top = 1)
        r.put(mid, w = 0, weight = 1f).also { (it.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(12) }
        r.put(num(money(t.net), 18f, if (t.net < 0) cNeg else cText, 600), w = -2)
        return r
    }

    // ---------- LECTOR (sección de Jornada) ----------

    private fun renderLector() {
        val on = serviceOn()
        val status = card {
            put(caption("Lector"))
            put(text(if (on) "● Leyendo Uber y Picap" else "● Apagado", 18f, if (on) cLime else cRed, bold = true), top = 10)
            if (on) {
                put(text("Solo lee la pantalla de las apps cuando las abres.", 14f, cSecondary), top = 4)
            } else {
                put(text("Actívalo en Accesibilidad → Apps instaladas → Panel Conductor – lector. Si sale en gris o bloqueado, primero toca \"Permitir ajustes restringidos\".", 14f, cSecondary), top = 4)
                put(button("Abrir Accesibilidad", 0) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }, top = 12)
                put(button("Permitir ajustes restringidos", 1) {
                    toast("En la pantalla que abre: toca ⋮ (arriba a la derecha) → Permitir ajustes restringidos")
                    openAppInfo()
                }, top = 8)
            }
            rule(14)
            put(text("Que Xiaomi no la cierre", 15f, cText, bold = true), top = 12)
            put(text("Activa Inicio automático y en Ahorro de batería elige Sin restricciones. Si no, HyperOS la apaga a mitad del turno.", 14f, cSecondary), top = 4)
            put(button("Inicio automático", 1) { openAutostart() }, top = 10)
            put(button("Batería de la app", 1) { openAppInfo() }, top = 8)
        }
        readerAnchor = status
        col.put(status, top = 14)

        val rec = Store.isRecording(this)
        col.put(card {
            put(caption("Modo diagnóstico"))
            put(text("Graba las pantallas para mejorar el lector cuando una app cambie. Déjalo apagado normalmente.", 14f, cSecondary), top = 10)
            put(text(if (rec) "● Grabando" else "● Apagado", 14f, if (rec) cRed else cMuted, bold = true), top = 10)
            put(button(if (rec) "Apagar diagnóstico" else "Encender diagnóstico", if (rec) 1 else 0) {
                Store.setRecording(this@MainActivity, !rec); render()
            }, top = 10)
        }, top = 14)

        if (rec) {
            val chosen = if (Store.hasChosen(this)) Store.packages(this).toMutableSet() else defaultChoice().toMutableSet()
            if (!Store.hasChosen(this)) Store.setPackages(this, chosen)
            val counts = Store.counts(this)
            col.put(card {
                put(caption("Apps que se graban"))
                put(text("Solo se graba lo que marques. Deja marcadas Uber, Picap e InDriver.", 14f, cSecondary), top = 10)
                for ((label, pkg) in launcherApps(chosen)) {
                    val n = counts[pkg] ?: 0
                    put(CheckBox(this@MainActivity).apply {
                        text = if (n > 0) "$label  ·  $n pantallas" else label
                        textSize = 15f
                        setTextColor(cText)
                        buttonTintList = ColorStateList.valueOf(cLime)
                        isChecked = pkg in chosen
                        minHeight = dp(44)
                        setOnCheckedChangeListener { _, checked ->
                            if (checked) chosen.add(pkg) else chosen.remove(pkg)
                            Store.setPackages(this@MainActivity, chosen)
                        }
                    }, top = 4)
                }
            }, top = 14)
            val f = Store.file(this)
            val kb = if (f.exists()) f.length() / 1024 else 0L
            col.put(card {
                put(caption("Enviar la grabación"))
                put(text(
                    if (kb == 0L) "Todavía no hay nada grabado. Abre Uber, Picap o InDriver y haz un turno normal."
                    else "Grabado: $kb KB · ${counts.values.sum()} pantallas. Al terminar el turno, expórtalo y mándamelo por el chat.",
                    14f, cSecondary), top = 10)
                put(button("Exportar archivo", 0) { export() }, top = 12)
                put(button("Borrar grabación", 1) {
                    darkDialog()
                        .setMessage("¿Borrar todo lo grabado?")
                        .setPositiveButton("Borrar") { _, _ -> Store.clear(this@MainActivity); render() }
                        .setNegativeButton("Cancelar", null).show()
                }, top = 8)
            }, top = 14)
        }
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
            .filter { it.second != packageName && App.of(it.second) != null }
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

    private fun hideKeyboard() {
        currentFocus?.clearFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(window.decorView.windowToken, 0)
    }

    // ---------- formato ----------

    /** "$146.889" y, si es negativo, "−$19.103" (signo menos real). */
    private fun money(v: Long): String {
        val s = abs(v).toString()
        val sb = StringBuilder()
        for ((i, ch) in s.withIndex()) {
            if (i > 0 && (s.length - i) % 3 == 0) sb.append('.')
            sb.append(ch)
        }
        return (if (v < 0L) "−" else "") + "\$" + sb
    }

    /** Un descuento: siempre con signo menos (o "$0"). */
    private fun negMoney(d: Double): String = money(-abs(d.roundToLong()))

    private fun dashMoney(d: Double?): String = if (d == null) "–" else money(d.roundToLong())

    private fun zone(): ZoneId = ZoneId.systemDefault()
    private fun clock(t: Long): String = Instant.ofEpochMilli(t).atZone(zone()).format(fmtTime)
    private fun fmt1(d: Double): String = String.format(loc, "%.1f", d)
    private fun kmShort(d: Double): String = if (d >= 100.0) String.format(loc, "%.0f", d) else fmt1(d)
    private fun dur(minutes: Double): String {
        val m = minutes.toInt()
        return if (m / 60 == 0) "${m % 60} min" else "${m / 60} h ${m % 60} min"
    }
    private fun viajes(n: Int) = if (n == 1) "1 viaje" else "$n viajes"
    private fun trimNum(d: Double): String = if (d == Math.floor(d)) d.toLong().toString() else d.toString()
    private fun parseNum(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()
    private fun dateHeader(d: LocalDate): String =
        "${dayNames[d.dayOfWeek.value - 1]} ${d.dayOfMonth} ${monShort[d.monthValue - 1]}".uppercase(loc)
    private fun monthShort(month: String): String = month.trim().substringBefore(' ').take(3).lowercase(loc)

    private fun SpannableStringBuilder.part(s: String, color: Int, bold: Boolean = false): SpannableStringBuilder {
        val st = length
        append(s)
        setSpan(ForegroundColorSpan(color), st, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (bold) setSpan(StyleSpan(Typeface.BOLD), st, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return this
    }

    // ---------- vistas ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun rounded(color: Int, radiusDp: Int, stroke: Int = 0, strokeDp: Int = 0): GradientDrawable = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radiusDp).toFloat()
        if (strokeDp > 0) setStroke(dp(strokeDp), stroke)
    }

    private fun dashed(color: Int, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
        setColor(Color.TRANSPARENT); cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(1), color, dp(4).toFloat(), dp(3).toFloat())
    }

    private fun vbox() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun hbox(center: Boolean = true) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        if (center) gravity = Gravity.CENTER_VERTICAL
    }

    /** Agrega [v] con márgenes en dp; [w] y [h] van en píxeles (o -1/-2). Devuelve la misma vista. */
    private fun LinearLayout.put(v: View, top: Int = 0, bottom: Int = 0, w: Int = -1, h: Int = -2, weight: Float = 0f): View {
        val p = LinearLayout.LayoutParams(w, h, weight)
        p.topMargin = dp(top); p.bottomMargin = dp(bottom)
        addView(v, p)
        return v
    }

    private fun text(s: CharSequence, size: Float, color: Int, bold: Boolean = false, font: Typeface? = null): TextView = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        typeface = font ?: (if (bold) semi else Typeface.DEFAULT)
    }

    /** Número con Space Grotesk. [w]: 400, 600 o 700. */
    private fun num(s: String, size: Float, color: Int, w: Int = 600): TextView =
        text(s, size, color, font = if (w >= 700) f700 else if (w >= 600) f600 else f400).apply { maxLines = 1 }

    /** Número grande que se achica solo si no cabe. */
    private fun bigNumber(s: String, size: Float, color: Int, spacing: Float = -0.04f): TextView = num(s, size, color, 700).apply {
        letterSpacing = spacing
        includeFontPadding = false
        setAutoSizeTextTypeUniformWithConfiguration(24, size.toInt(), 2, TypedValue.COMPLEX_UNIT_SP)
    }

    private fun caption(s: String): TextView = text(s.uppercase(loc), 11f, cMuted).apply { letterSpacing = 0.127f }

    private fun dot(color: Int): View = View(this).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
    }

    private fun LinearLayout.rule(top: Int): View = put(View(this@MainActivity).apply { setBackgroundColor(cDivider) }, top = top, h = dp(1))

    private fun card(body: LinearLayout.() -> Unit): LinearLayout = vbox().apply {
        background = rounded(cCard, 18)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        body()
    }

    /** Fila "etiqueta ........ valor". */
    private fun line(
        label: CharSequence, value: CharSequence, valueColor: Int, size: Float = 14f,
        labelColor: Int = cSecondary, labelSize: Float = size, boldLabel: Boolean = false, boldValue: Boolean = true
    ): LinearLayout = hbox().apply {
        put(text(label, labelSize, labelColor, bold = boldLabel), w = 0, weight = 1f)
        put(text(value, size, valueColor, bold = boldValue), w = -2)
    }

    /** Botón: [style] 0 = lima (principal), 1 = borde (secundario), 2 = borde rojo. */
    private fun button(label: String, style: Int = 0, heightDp: Int = 48, onClick: () -> Unit): Button = Button(this).apply {
        text = label; isAllCaps = false; textSize = 15f; typeface = semi
        gravity = Gravity.CENTER
        stateListAnimator = null
        minHeight = dp(heightDp); minimumHeight = dp(heightDp)
        minWidth = 0; minimumWidth = 0
        when (style) {
            0 -> { setTextColor(cBg); background = rounded(cLime, 14) }
            2 -> { setTextColor(cRed); background = rounded(Color.TRANSPARENT, 14, cRed, 1) }
            else -> { setTextColor(cText); background = rounded(Color.TRANSPARENT, 14, cOutline, 1) }
        }
        setOnClickListener { onClick() }
    }

    private fun badge(a: App): TextView {
        val (bgC, letter) = when (a) {
            App.UBER -> cText to "U"
            App.PICAP -> Color.parseColor("#FF4F9A") to "P"
            App.INDRIVER -> Color.parseColor("#5AD1A0") to "iD"
        }
        return TextView(this).apply {
            text = letter; textSize = if (letter.length > 1) 13f else 14f; setTextColor(cBg); gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(bgC, 10)
        }
    }

    /** Barra: la parte llena es [frac] (0..1) del ancho. Quien la usa le pone el layoutParams y el fondo. */
    private fun bar(frac: Double, color: Int, radiusDp: Int): LinearLayout {
        val f = frac.coerceIn(0.0, 1.0)
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 1000f
            addView(View(this@MainActivity).apply { background = rounded(color, radiusDp) },
                LinearLayout.LayoutParams(0, -1, (f * 1000.0).toFloat()))
        }
    }

    private fun inputCard(label: String, et: EditText): View = vbox().apply {
        background = rounded(cCard, 16)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        put(text(label, 12f, cMuted))
        put(et, top = 4)
    }

    /** Campo grande, sin subrayado, con Space Grotesk. */
    private fun bigField(init: String, size: Float, decimal: Boolean, onChange: (String) -> Unit): EditText = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_NUMBER or (if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0)
        hint = "0"
        setHintTextColor(cFaint)
        setTextColor(cText)
        typeface = f600
        textSize = size
        background = null
        setPadding(0, 0, 0, 0)
        minHeight = dp(44)
        setSingleLine()
        setText(init)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { onChange(s?.toString() ?: "") }
        })
    }

    private fun dialogField(hintText: String, decimal: Boolean): EditText = EditText(this).apply {
        hint = hintText
        inputType = InputType.TYPE_CLASS_NUMBER or (if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0)
        setTextColor(cText)
        setHintTextColor(cFaint)
        textSize = 17f
        setSingleLine()
    }

    private fun darkDialog() = AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)

    private fun dialogBox() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(22), dp(12), dp(22), dp(4))
    }

    private fun darkAdapter(items: List<String>): ArrayAdapter<String> =
        object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.text = getItem(position) + "  ▾"
                v.setTextColor(cText); v.textSize = 16f
                v.setPadding(0, dp(4), 0, dp(4))
                return v
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getDropDownView(position, convertView, parent) as TextView
                v.setTextColor(cText); v.textSize = 16f
                v.setBackgroundColor(cField)
                v.setPadding(dp(16), dp(14), dp(16), dp(14))
                return v
            }
        }

    companion object {
        private const val REQ_PERMS = 21
    }
}
