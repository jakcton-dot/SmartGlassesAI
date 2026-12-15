package com.jacobo.smartglasses

import android.Manifest
import android.app.Notification
import android.app.RemoteInput
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.core.content.ContextCompat
import com.google.firebase.Firebase
import com.google.firebase.appcheck.appCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.initialize
import com.jacobo.smartglasses.ui.theme.SmartGlassesAITheme
import com.jacobo.smartglasses.ui.theme.isDark

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Firebase.initialize(context = this)
        Firebase.appCheck.installAppCheckProviderFactory(
            DebugAppCheckProviderFactory.getInstance()
        )

        val settings = AppSettings.get(this)
        val even = EvenEngine.get(this)

        // Si «Hola Even» estaba activado, se vuelve a encender al abrir la app.
        if (settings.wakeWordEnabled && PhoneActions.hasMic(this)) {
            EvenListenerService.start(this)
        }

        setContent {
            val dark = settings.themeMode.isDark()

            // Barras del sistema (hora, batería) con colores acordes al tema.
            DisposableEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                val style = if (dark) SystemBarStyle.dark(transparent)
                else SystemBarStyle.light(transparent, transparent)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }

            SmartGlassesAITheme(themeMode = settings.themeMode, accent = settings.accent) {
                SmartGlassesApp(
                    settings = settings,
                    even = even,
                    lifecycleOwner = this@MainActivity,
                    openNotificationSettings = {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    },
                    openAccessibilitySettings = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    pairedBluetooth = { pairedDevices() }
                )
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Sin el servicio de «Hola Even», Android no deja usar el micrófono en segundo plano.
        EvenEngine.get(this).onAppHidden()
    }

    private fun pairedDevices(): String {
        if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            return "Concede el permiso Bluetooth en los ajustes de la aplicación para ver dispositivos vinculados."
        return try {
            val bluetooth = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            val devices = bluetooth.adapter?.bondedDevices.orEmpty()
            if (devices.isEmpty()) "No hay dispositivos Bluetooth vinculados." else devices.joinToString("\n") { it.name ?: it.address }
        } catch (e: SecurityException) {
            "Falta el permiso Bluetooth."
        }
    }
}

data class GlassesNotice(val app: String, val title: String, val message: String, val timestamp: Long)

/**
 * Un chat al que se puede responder desde la notificación (Snapchat, WhatsApp,
 * Instagram…): guarda el botón "Responder" de esa notificación.
 */
class ReplyTarget(
    val app: String,
    val packageName: String,
    val contact: String,
    val lastMessage: String,
    val action: Notification.Action,
    val timestamp: Long
)

class GlassesNotificationListener : NotificationListenerService() {
    companion object {
        @Volatile var instance: GlassesNotificationListener? = null
            private set
    }

    private val history = LinkedHashMap<String, GlassesNotice>()
    private val replies = LinkedHashMap<String, ReplyTarget>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        activeNotifications?.forEach { record(it) }
    }

    override fun onListenerDisconnected() {
        instance = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) record(sbn)
    }

    private fun record(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val message = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && message.isBlank()) return
        val app = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (_: Exception) { sbn.packageName }
        synchronized(history) {
            history[sbn.key] = GlassesNotice(app, title.take(120), message.take(400), sbn.postTime)
            while (history.size > 50) history.remove(history.keys.first())
        }

        // ¿Tiene botón "Responder"? Entonces Even puede contestar ese chat.
        val isSummary = sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0
        val replyAction = findReplyAction(sbn.notification)
        if (!isSummary && replyAction != null && title.isNotBlank()) {
            synchronized(replies) {
                val key = "${sbn.packageName}|$title"
                replies.remove(key)
                replies[key] = ReplyTarget(app, sbn.packageName, title, message.take(300), replyAction, sbn.postTime)
                while (replies.size > 30) replies.remove(replies.keys.first())
            }
        }
    }

    private fun findReplyAction(n: Notification): Notification.Action? {
        val all = n.actions.orEmpty().toList() + Notification.WearableExtender(n).actions
        return all.firstOrNull { action -> action.remoteInputs?.any { it.allowFreeFormInput } == true }
    }

    /** Chats a los que se puede responder, del más reciente al más viejo. */
    fun replyTargets(): List<ReplyTarget> = synchronized(replies) { replies.values.sortedByDescending { it.timestamp } }

    /**
     * Envía [text] usando el botón "Responder" de la notificación.
     * Es lo mismo que escribir en la notificación y tocar enviar.
     */
    fun sendReply(target: ReplyTarget, text: String): Boolean {
        val inputs = target.action.remoteInputs ?: return false
        val intent = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        val results = Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, text) } }
        RemoteInput.addResultsToIntent(inputs, intent, results)
        return try {
            target.action.actionIntent.send(this, 0, intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun notificationSummary(): String {
        val items = synchronized(history) { history.values.sortedByDescending { it.timestamp }.take(20) }
        if (items.isEmpty()) return "No hay notificaciones accesibles. Puede que aún no hayan llegado o que otras apps oculten su contenido."
        return items.joinToString("\n") {
            val time = DateFormat.format("dd/MM HH:mm", it.timestamp)
            "[$time] ${it.app}: ${it.title} — ${it.message}"
        }
    }
}
