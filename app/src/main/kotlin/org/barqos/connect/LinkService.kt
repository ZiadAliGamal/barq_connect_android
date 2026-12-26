// SPDX-License-Identifier: GPL-3.0-or-later
package org.barqos.connect

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.barqos.connect.device.Pc
import org.barqos.connect.device.PcBattery
import org.barqos.connect.device.PcEvent
import org.barqos.connect.ui.MainActivity

/** Keeps the link up while the app is not on screen, and shows what the computers send. */
class LinkService : Service() {
    /** This service in the language of the app. */
    private val words get() = Languages.speaking(this)

    private val scope: CoroutineScope = MainScope()
    private lateinit var notifications: NotificationManager
    private var multicast: WifiManager.MulticastLock? = null
    private var ringtone: Ringtone? = null
    private var ringing: Job? = null
    private var nextId = FIRST_EVENT_ID

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            connect.control.battery = intent.toBattery() ?: return
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = connect.links.refresh()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifications = getSystemService(NotificationManager::class.java)
        createChannels()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        ServiceCompat.startForeground(this, STATUS_ID, buildStatus(emptyList()), type)

        val wifi = applicationContext.getSystemService(WifiManager::class.java)
        multicast = wifi?.createMulticastLock("barq-connect")?.apply {
            setReferenceCounted(false)
            acquire()
        }
        val level = ContextCompat.registerReceiver(
            this, batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        level?.toBattery()?.let { connect.control.battery = it }
        connect.links.start()
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(networkCallback)
        scope.launch { connect.registry.events.collect(::onEvent) }
        scope.launch { followStatus() }
        scope.launch { lookForComputers() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopSelf()
            ACTION_SILENCE -> silence()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        silence()
        scope.cancel()
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networkCallback)
        unregisterReceiver(batteryReceiver)
        multicast?.release()
        connect.links.stop()
        connect.registry.closeAll()
        super.onDestroy()
    }

    private suspend fun followStatus() {
        connect.registry.pcs.map { pcs -> pcs.filter { it.isPaired && it.isConnected } }
            .map { pcs -> pcs.map(Pc::name) }
            .distinctUntilChanged()
            .collect { notifications.notify(STATUS_ID, buildStatus(it)) }
    }

    /**
     * Announces this phone until a computer it knows is connected. When both sides find each other in the same moment
     * they open two connections and may each keep a different one, so both end; asking again a moment later settles it.
     */
    private suspend fun lookForComputers() {
        connect.registry.pcs.map { pcs -> pcs.any { it.isPaired && it.isConnected } }
            .distinctUntilChanged()
            .collectLatest { isConnected ->
                if (isConnected) return@collectLatest
                retryDelays().forEach { pause ->
                    delay(pause)
                    connect.links.broadcastIdentity()
                }
            }
    }

    // ---- notifications ----

    private fun createChannels() {
        notifications.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_STATUS, words.getString(R.string.channel_status), NotificationManager.IMPORTANCE_MIN),
                NotificationChannel(CHANNEL_EVENTS, words.getString(R.string.channel_events), NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(CHANNEL_RING, words.getString(R.string.channel_ring), NotificationManager.IMPORTANCE_HIGH)
                    .apply { setSound(null, null) }, // the ringtone plays by itself, as loud as an alarm
            )
        )
    }

    private fun buildStatus(names: List<String>): Notification {
        val text = if (names.isEmpty()) words.getString(R.string.status_looking) else words.getString(R.string.status_connected, names.joinToString())
        val stop = PendingIntent.getService(this, 1, intent(this).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_barq_b_mono)
            .setContentTitle(text)
            .setContentIntent(openApp())
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, words.getString(R.string.disconnect), stop).build())
            .build()
    }

    private fun openApp() =
        PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun onEvent(event: PcEvent) {
        when (event) {
            is PcEvent.Ring -> ring(event.pc)
            is PcEvent.Ping -> show(words.getString(R.string.event_ping, event.pc), event.text)
            is PcEvent.Text -> {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(event.pc, event.text))
            }
            is PcEvent.Link -> show(words.getString(R.string.event_link, event.pc), event.url, Intent(Intent.ACTION_VIEW, Uri.parse(event.url)))
            is PcEvent.FileReceived -> show(words.getString(R.string.event_file, event.name), words.getString(R.string.event_file_place))
            is PcEvent.FileFailed -> show(words.getString(R.string.event_file_failed, event.name), words.getString(R.string.try_again))
            is PcEvent.PairingRefused, is PcEvent.PairingTimedOut, is PcEvent.ClocksDiffer, is PcEvent.Unpaired -> Unit // on screen
        }
    }

    private fun show(title: String, text: String?, open: Intent? = null) {
        val tap = open?.let { PendingIntent.getActivity(this, nextId, it, PendingIntent.FLAG_IMMUTABLE) } ?: openApp()
        val note = Notification.Builder(this, CHANNEL_EVENTS)
            .setSmallIcon(R.drawable.ic_barq_b_mono)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        notifications.notify(nextId++, note)
    }

    // ---- "find my phone" ----

    private fun ring(pc: String) {
        silence()
        val sound = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        ringtone = RingtoneManager.getRingtone(this, sound)?.apply {
            audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isLooping = true
            play()
        }
        val stop = PendingIntent.getService(this, 2, intent(this).setAction(ACTION_SILENCE), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, CHANNEL_RING)
            .setSmallIcon(R.drawable.ic_ring)
            .setContentTitle(words.getString(R.string.event_ring, pc))
            .setContentText(words.getString(R.string.event_ring_stop))
            .setContentIntent(stop)
            .setDeleteIntent(stop)
            .build()
        notifications.notify(RING_ID, note)
        ringing = scope.launch(Dispatchers.Main) {
            delay(RING_TIME)
            silence()
        }
    }

    private fun silence() {
        ringing?.cancel()
        ringtone?.stop()
        ringtone = null
        notifications.cancel(RING_ID)
    }

    companion object {
        private const val ACTION_STOP = "org.barqos.connect.STOP"
        private const val ACTION_SILENCE = "org.barqos.connect.SILENCE"
        private const val CHANNEL_STATUS = "status"
        private const val CHANNEL_EVENTS = "events"
        private const val CHANNEL_RING = "ring"
        private const val STATUS_ID = 1
        private const val RING_ID = 2
        private const val FIRST_EVENT_ID = 100
        private val RING_TIME = 30.seconds

        private fun intent(context: Context) = Intent(context, LinkService::class.java)

        fun start(context: Context) = ContextCompat.startForegroundService(context, intent(context))

        /** 1, 2, 4, 8, 16 seconds, then twice a minute for as long as it takes. */
        fun retryDelays(): Sequence<Duration> = generateSequence(1.seconds) { minOf(it * 2, 30.seconds) }

        internal fun Intent.toBattery(): PcBattery? {
            val scale = getIntExtra(BatteryManager.EXTRA_SCALE, 0)
            if (scale <= 0) return null
            val percent = getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale
            return PcBattery(percent.coerceIn(0, 100), getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
        }
    }
}
