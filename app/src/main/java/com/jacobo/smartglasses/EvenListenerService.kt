package com.jacobo.smartglasses

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * "Even activo": mantiene el micrófono de Even funcionando cuando la app no
 * está en pantalla. Se usa en dos casos:
 *  1. «Hola Even» está activado (espera su nombre todo el tiempo).
 *  2. Estás hablando con Even y abres otra app (para que siga escuchándote).
 *
 * Android exige una notificación mientras tanto. En Android 16 (One UI 8 en
 * Samsung) esa notificación se muestra como "Live Update": un chip arriba a
 * la izquierda y una píldora en la Now Bar. Su diseño se configura en
 * Ajustes → Now Bar.
 */
class EvenListenerService : Service() {

    companion object {
        private const val CHANNEL_ID = "even_status"
        private const val NOTIFICATION_ID = 41
        private const val ACTION_STOP_WAKE = "com.jacobo.smartglasses.STOP_WAKE"
        private const val ACTION_END_TALK = "com.jacobo.smartglasses.END_TALK"
        private const val ACTION_TALK = "com.jacobo.smartglasses.TALK"
        private const val ACTION_SHUSH = "com.jacobo.smartglasses.SHUSH"

        /** Extra de Android 16 para pedir que la notificación sea un "Live Update". */
        private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, EvenListenerService::class.java))
            } catch (e: Exception) {
                Log.e("SmartGlassesAI", "No se pudo iniciar el servicio de Even", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, EvenListenerService::class.java))
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastKey = ""

    // Revisa el estado de Even y actualiza la Now Bar si algo cambió.
    private val refresher = object : Runnable {
        override fun run() {
            val key = stateKey()
            if (key != lastKey) {
                lastKey = key
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
            }
            // Con el estilo "Ola de voz" se actualiza más seguido mientras Even habla.
            val even = EvenEngine.get(this@EvenListenerService)
            val fast = even.speaking && AppSettings.get(this@EvenListenerService).nowBarStyle == NowBarStyle.VOZ
            handler.postDelayed(this, if (fast) 350L else 500L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val even = EvenEngine.get(this)
        val settings = AppSettings.get(this)

        when (intent?.action) {
            ACTION_STOP_WAKE -> {
                settings.wakeWordEnabled = false
                even.disableWake()
                even.releaseServiceIfIdle()
                return START_NOT_STICKY
            }
            ACTION_END_TALK -> {
                even.endFromNotification()
                return START_NOT_STICKY
            }
            ACTION_TALK -> {
                if (!even.conversationActive && PhoneActions.hasMic(this)) even.toggleConversation()
                return START_NOT_STICKY
            }
            ACTION_SHUSH -> {
                even.interrupt()
                return START_NOT_STICKY
            }
        }

        createChannel()
        try {
            val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            lastKey = stateKey()
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
        } catch (e: Exception) {
            // Por ejemplo: Android no deja empezar a usar el micrófono desde segundo plano.
            Log.e("SmartGlassesAI", "No se pudo iniciar el servicio de Even", e)
            stopSelf()
            return START_NOT_STICKY
        }

        even.serviceRunning = true
        if (settings.wakeWordEnabled) even.enableWake()
        handler.removeCallbacks(refresher)
        handler.post(refresher)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresher)
        val even = EvenEngine.get(this)
        even.serviceRunning = false
        even.disableWake()
        super.onDestroy()
    }

    /** Resumen de todo lo que se ve en la Now Bar: si cambia, se redibuja. */
    private fun stateKey(): String {
        val even = EvenEngine.get(this)
        val s = AppSettings.get(this)
        val stage = EvenStage.of(even)
        val level = if (s.nowBarStyle == NowBarStyle.VOZ && stage == EvenStage.SPEAKING) (even.voiceLevel * 8).toInt() else 0
        return listOf(
            stage, level, s.nowBarStyle, s.nowBarColor, s.nowBarChip, s.nowBarShowMessage, s.nowBarButtons,
            s.liveStatusChip, s.wakeWordEnabled, even.conversationActive,
            if (s.nowBarShowMessage) NowBar.text(stage, even, s) else ""
        ).joinToString("|")
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, "Estado de Even", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Muestra si Even está escuchando, pensando o hablando."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun serviceIntent(action: String, code: Int): PendingIntent = PendingIntent.getService(
        this, code,
        Intent(this, EvenListenerService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildNotification(): Notification {
        val even = EvenEngine.get(this)
        val settings = AppSettings.get(this)
        val stage = EvenStage.of(even)
        val accent = settings.nowBarColor.color.toArgb()

        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(stage.icon)
            .setColor(accent)
            .setContentTitle(NowBar.title(stage))
            .setContentText(NowBar.text(stage, even, settings))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(openApp)
            .setCategory(Notification.CATEGORY_STATUS)

        // Botones
        if (settings.nowBarButtons) {
            if (even.conversationActive || even.mode == EvenMode.ONE_SHOT) {
                if (even.speaking) {
                    builder.addAction(Notification.Action.Builder(null, "Callar", serviceIntent(ACTION_SHUSH, 3)).build())
                }
                builder.addAction(Notification.Action.Builder(null, "Terminar", serviceIntent(ACTION_END_TALK, 2)).build())
            } else {
                builder.addAction(Notification.Action.Builder(null, "Hablar", serviceIntent(ACTION_TALK, 4)).build())
            }
        }
        if (settings.wakeWordEnabled) {
            builder.addAction(Notification.Action.Builder(null, "Apagar «Hola Even»", serviceIntent(ACTION_STOP_WAKE, 1)).build())
        }

        // Android 16+: "Live Update" (chip arriba a la izquierda / Now Bar de Samsung).
        if (Build.VERSION.SDK_INT >= 36 && settings.liveStatusChip) {
            val progress = NowBar.progress(stage, settings, even.voiceLevel)
            val style = Notification.ProgressStyle()
                .setStyledByProgress(true)
                .setProgressTrackerIcon(Icon.createWithResource(this, stage.icon))

            if (settings.nowBarStyle == NowBarStyle.ETAPAS) {
                // 4 tramos (espera, escucha, piensa, habla) separados por puntos.
                style.setProgressSegments(
                    listOf(
                        Notification.ProgressStyle.Segment(25).setColor(accent),
                        Notification.ProgressStyle.Segment(25).setColor(accent),
                        Notification.ProgressStyle.Segment(25).setColor(accent),
                        Notification.ProgressStyle.Segment(25).setColor(accent)
                    )
                )
                style.setProgressPoints(
                    listOf(25, 50, 75).map { Notification.ProgressStyle.Point(it).setColor(accent) }
                )
            } else {
                style.setProgressSegments(listOf(Notification.ProgressStyle.Segment(100).setColor(accent)))
            }

            if (progress == null) style.setProgressIndeterminate(true) else style.setProgress(progress)

            builder.setStyle(style)
            builder.setShortCriticalText(NowBar.chipText(stage, settings))
            builder.addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        }

        return builder.build()
    }
}
