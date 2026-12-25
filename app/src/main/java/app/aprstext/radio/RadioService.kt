package app.aprstext.radio

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.aprstext.R
import app.aprstext.data.RadioKind
import app.aprstext.ui.MainActivity
import app.aprstext.ui.nameOf
import com.michael.aprs.core.Msg
import com.michael.aprs.core.PublicChat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Keeps the radio link running with the screen off, from Connect to Disconnect. */
class RadioService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watching: Job? = null
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val engine = Engine.get(this)
        if (intent?.action == STOP) { stopSelf(); return START_NOT_STICKY }
        channels(this)
        try {
            ServiceCompat.startForeground(this, 1, status("Connecting…", engine), types(engine))
        } catch (e: Exception) {
            engine.say("Android wouldn't let the radio link start: ${e.message}")
            stopSelf(); return START_NOT_STICKY
        }
        if (awake == null) awake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aprstext:radio").also { @Suppress("WakelockTimeout") it.acquire() }
        engine.onIncoming = { m -> scope.launch { notify(engine, m) } }
        engine.start()
        watching?.cancel()
        watching = scope.launch {
            combine(engine.status, engine.settings.config, engine.relayed) { s, c, n -> s.text + if (c.digipeater != "off") " · digipeater on, $n repeated" else "" }
                .collect { getSystemService(NotificationManager::class.java).notify(1, status(it, engine)) }
        }
        return START_NOT_STICKY
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun types(e: Engine): Int {
        var t = 0
        if (granted(Manifest.permission.BLUETOOTH_CONNECT)) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (e.config.kind == RadioKind.DIGIRIG && granted(Manifest.permission.RECORD_AUDIO)) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        return t
    }

    private fun open(peer: String?) = PendingIntent.getActivity(this, peer.hashCode(),
        Intent(this, MainActivity::class.java).putExtra(PEER, peer).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun status(text: String, e: Engine) = NotificationCompat.Builder(this, STATUS)
        .setSmallIcon(R.drawable.ic_stat).setContentTitle(e.config.call.ifEmpty { getString(R.string.app_name) }).setContentText(text)
        .setOngoing(true).setSilent(true).setContentIntent(open(null))
        .addAction(0, "Disconnect", PendingIntent.getService(this, 2, Intent(this, RadioService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE))
        .build()

    private suspend fun notify(e: Engine, m: Msg) {
        val contacts = e.dao.contacts().first()
        val public = m.peer == PublicChat.KEY
        val name = nameOf(m.from ?: m.peer, contacts) + if (public) " · Public" else app.aprstext.ui.kindOf(m.peer)?.let { " · $it" } ?: ""
        val n = NotificationCompat.Builder(this, if (public) PUBLIC else MESSAGES).setSmallIcon(R.drawable.ic_stat).setContentTitle(name).setContentText(m.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(m.text)).setAutoCancel(true).setContentIntent(open(m.peer))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE).setSilent(e.demo).build()
        getSystemService(NotificationManager::class.java).notify(m.peer, 2, n)
    }

    override fun onDestroy() {
        Engine.get(this).stop()
        awake?.release(); awake = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val STOP = "stop"
        private const val STATUS = "status"
        private const val MESSAGES = "messages"
        private const val PUBLIC = "public"
        const val PEER = "peer"

        fun start(ctx: Context) = ContextCompat.startForegroundService(ctx, Intent(ctx, RadioService::class.java))
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, RadioService::class.java)) }
        fun clear(ctx: Context, peer: String) = ctx.getSystemService(NotificationManager::class.java).cancel(peer, 2)

        private fun channels(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel(STATUS, "Radio connection", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel(PUBLIC, "Public chat", NotificationManager.IMPORTANCE_DEFAULT),
        ))
    }
}
