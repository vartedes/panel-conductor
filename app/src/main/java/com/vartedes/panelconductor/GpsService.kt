package com.vartedes.panelconductor

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import com.vartedes.panelconductor.core.ShiftRec

/** Cuenta los km de la jornada con el GPS, aunque la pantalla esté apagada. */
class GpsService : Service(), LocationListener {

    private var last: Location? = null
    private var pendingKm = 0.0
    private var lastSave = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        val l = Hub.ledger(this)
        if (l.activeShift() == null) Hub.edit(this) { it.shifts += ShiftRec(System.currentTimeMillis(), null, 0.0); true }
        startForegroundCompat()
        startUpdates()
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startUpdates() {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        try { lm.removeUpdates(this) } catch (_: Throwable) {}
        try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3000L, 10f, this, Looper.getMainLooper()) } catch (_: Throwable) {}
    }

    override fun onLocationChanged(loc: Location) {
        if (loc.hasAccuracy() && loc.accuracy > 40f) return
        val prev = last
        last = loc
        if (prev == null) return
        val d = prev.distanceTo(loc) / 1000.0
        val dt = (loc.time - prev.time) / 1000.0
        // ignora saltos raros del GPS (más de 150 km/h)
        if (d <= 0.005 || (dt > 0 && d / dt * 3600 > 150)) return
        pendingKm += d
        val now = System.currentTimeMillis()
        if (pendingKm >= 0.1 || now - lastSave > 60_000) {
            val add = pendingKm; pendingKm = 0.0; lastSave = now
            Hub.edit(this) { l -> val s = l.activeShift(); if (s != null) { s.km += add; true } else false }
            updateNotification()
        }
    }

    override fun onDestroy() {
        try { (getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(this) } catch (_: Throwable) {}
        val add = pendingKm
        Hub.edit(this) { l -> val s = l.activeShift(); if (s != null) { s.km += add; s.end = System.currentTimeMillis(); true } else false }
        super.onDestroy()
    }

    // ---------- notificación fija ----------

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, "Jornada", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, GpsService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val km = Hub.ledger(this).activeShift()?.km ?: 0.0
        return Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Jornada en curso")
            .setContentText(String.format("%.1f km recorridos", km))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Terminar jornada", stop).build())
            .build()
    }

    private fun startForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else startForeground(ID, notification())
    }

    private fun updateNotification() {
        try { getSystemService(NotificationManager::class.java).notify(ID, notification()) } catch (_: Throwable) {}
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    companion object {
        private const val CH = "jornada"
        private const val ID = 7
        const val ACTION_STOP = "stop"
        fun start(ctx: Context) {
            val i = Intent(ctx, GpsService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, GpsService::class.java)) }
    }
}
