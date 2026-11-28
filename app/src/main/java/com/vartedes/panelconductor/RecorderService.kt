package com.vartedes.panelconductor

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.vartedes.panelconductor.core.App
import com.vartedes.panelconductor.core.Node
import com.vartedes.panelconductor.core.Parsers
import com.vartedes.panelconductor.core.Snap
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Lector: cuando Uber, Picap o InDriver están en pantalla, lee el texto visible
 * (incluidas las ventanas flotantes, como la solicitud de viaje) y saca los valores.
 * Solo lee. No hace clic ni escribe en ninguna app.
 */
class RecorderService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var pending: String? = null
    private val lastHash = HashMap<String, Int>()
    private var extra: Set<String> = emptySet()
    private var extraAt = 0L
    private val known = App.values().map { it.pkg }.toSet()

    private val capture = Runnable { pending?.let { snapshot(it) }; pending = null }

    override fun onServiceConnected() { super.onServiceConnected(); Hub.notifyUi() }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        e ?: return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName) return
        val now = System.currentTimeMillis()
        if (now - extraAt > 5000) { extra = if (Store.isRecording(this)) Store.packages(this) else emptySet(); extraAt = now }
        if (App.of(pkg) == null && pkg !in extra) return
        pending = pkg
        main.removeCallbacks(capture)
        main.postDelayed(capture, 600)
    }

    private fun snapshot(pkg: String) {
        val roots = ArrayList<AccessibilityNodeInfo>()
        try { windows?.forEach { w -> w.root?.let { r -> if (r.packageName?.toString() == pkg) roots += r } } } catch (_: Throwable) {}
        if (roots.isEmpty()) try { rootInActiveWindow?.let { if (it.packageName?.toString() == pkg) roots += it } } catch (_: Throwable) {}
        if (roots.isEmpty()) return

        val nodes = ArrayList<Node>()
        val raw = JSONArray()
        val sb = StringBuilder()
        for (r in roots) walk(r, 0, nodes, raw, sb)
        if (nodes.isEmpty()) return
        val h = sb.toString().hashCode()
        if (lastHash[pkg] == h) return
        lastHash[pkg] = h
        val t = System.currentTimeMillis()

        // 1. sacar ganancias, saldos y viajes
        Parsers.forPkg(pkg)?.let { p ->
            val readings = try { p.parse(Snap(t, pkg, nodes)) } catch (_: Throwable) { emptyList() }
            if (readings.isNotEmpty()) Hub.edit(this) { l -> var ch = false; readings.forEach { if (l.apply(it, t)) ch = true }; ch }
        }
        // 2. modo diagnóstico: guardar la pantalla para mejorar el lector
        if (Store.isRecording(this) && pkg in Store.packages(this)) {
            val line = JSONObject().put("t", t).put("pkg", pkg).put("nodes", raw).toString()
            val ctx = applicationContext
            io.execute { try { Store.append(ctx, line) } catch (_: Throwable) {} }
        }
    }

    private fun walk(n: AccessibilityNodeInfo?, depth: Int, out: ArrayList<Node>, raw: JSONArray, sb: StringBuilder) {
        n ?: return
        if (depth > 45 || out.size > 600) return
        val skip = n.isPassword || n.isEditable
        val txt = if (skip) "" else Redact.clean(n.text?.toString())
        val desc = if (skip) "" else Redact.clean(n.contentDescription?.toString())
        if (txt.isNotEmpty() || desc.isNotEmpty()) {
            val id = n.viewIdResourceName?.substringAfter(":id/") ?: ""
            out += Node(id, txt, desc)
            val r = Rect(); n.getBoundsInScreen(r)
            val o = JSONObject()
            if (txt.isNotEmpty()) o.put("x", txt)
            if (desc.isNotEmpty()) o.put("d", desc)
            if (id.isNotEmpty()) o.put("id", id)
            o.put("b", "${r.left},${r.top},${r.right},${r.bottom}")
            raw.put(o)
            sb.append(txt).append('|').append(desc).append(';')
        }
        for (i in 0 until n.childCount) {
            val c = try { n.getChild(i) } catch (t: Throwable) { null }
            walk(c, depth + 1, out, raw, sb)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        main.removeCallbacks(capture)
        io.shutdown()
        super.onDestroy()
        Hub.notifyUi()
    }
}

/** Quita teléfonos, correos y números de documento antes de guardar. Deja los valores en pesos. */
object Redact {
    private val email = Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+")
    private val phone = Regex("(?<![\\d.,$])\\+?\\d[\\d \\-]{8,}\\d(?![\\d.,])")
    fun clean(s: String?): String {
        if (s.isNullOrBlank()) return ""
        var t = s.trim()
        if (t.length > 300) t = t.take(300)
        t = email.replace(t, "[correo]")
        t = phone.replace(t, "[número]")
        return t
    }
}
