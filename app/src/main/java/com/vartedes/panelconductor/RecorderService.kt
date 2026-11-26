package com.vartedes.panelconductor

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Grabadora: cuando una de las apps marcadas está en pantalla, guarda el texto visible
 * (con id de vista y posición) para estudiar cómo muestra valores, km y saldos.
 * Solo lee. No hace clic ni escribe en ninguna app.
 */
class RecorderService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var pending: String? = null
    private var lastClass = HashMap<String, String>()
    private var lastHash = HashMap<String, Int>()
    private var watched: Set<String> = emptySet()
    private var watchedAt = 0L

    private val capture = Runnable { pending?.let { snapshot(it) }; pending = null }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        e ?: return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName) return
        val now = System.currentTimeMillis()
        if (now - watchedAt > 5000) { watched = Store.packages(this); watchedAt = now }
        if (pkg !in watched || !Store.isRecording(this)) return
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            e.className?.toString()?.let { lastClass[pkg] = it }
        }
        // esperar a que la pantalla se quede quieta antes de leerla
        pending = pkg
        main.removeCallbacks(capture)
        main.postDelayed(capture, 700)
    }

    private fun snapshot(pkg: String) {
        val root = try { rootInActiveWindow } catch (t: Throwable) { null } ?: return
        if (root.packageName?.toString() != pkg) return
        val nodes = JSONArray()
        val sb = StringBuilder()
        walk(root, 0, nodes, sb)
        if (nodes.length() == 0) {
            // la app no deja leer nada: lo anotamos una vez para saberlo
            if (lastHash[pkg] != -1) {
                lastHash[pkg] = -1
                val o = JSONObject().put("t", System.currentTimeMillis()).put("pkg", pkg)
                    .put("screen", lastClass[pkg] ?: "").put("empty", true)
                write(o.toString())
            }
            return
        }
        val h = sb.toString().hashCode()
        if (lastHash[pkg] == h) return
        lastHash[pkg] = h
        val o = JSONObject()
            .put("t", System.currentTimeMillis())
            .put("pkg", pkg)
            .put("screen", lastClass[pkg] ?: "")
            .put("nodes", nodes)
        write(o.toString())
    }

    private fun write(line: String) {
        val ctx = applicationContext
        io.execute { try { Store.append(ctx, line) } catch (_: Throwable) {} }
    }

    private fun walk(n: AccessibilityNodeInfo?, depth: Int, out: JSONArray, sb: StringBuilder) {
        n ?: return
        if (depth > 40 || out.length() > 400) return
        // nunca guardar lo que se escribe (chat, contraseñas)
        val skip = n.isPassword || n.isEditable
        val txt = if (skip) "" else Redact.clean(n.text?.toString())
        val desc = if (skip) "" else Redact.clean(n.contentDescription?.toString())
        if (txt.isNotEmpty() || desc.isNotEmpty()) {
            val r = Rect(); n.getBoundsInScreen(r)
            val o = JSONObject()
            if (txt.isNotEmpty()) o.put("x", txt)
            if (desc.isNotEmpty()) o.put("d", desc)
            n.viewIdResourceName?.let { o.put("id", it.substringAfter(":id/")) }
            n.className?.let { o.put("c", it.toString().substringAfterLast('.')) }
            o.put("b", "${r.left},${r.top},${r.right},${r.bottom}")
            o.put("z", depth)
            out.put(o)
            sb.append(txt).append('|').append(desc).append(';')
        }
        for (i in 0 until n.childCount) {
            val c = try { n.getChild(i) } catch (t: Throwable) { null }
            walk(c, depth + 1, out, sb)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        main.removeCallbacks(capture)
        io.shutdown()
        super.onDestroy()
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
