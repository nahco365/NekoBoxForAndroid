package io.nekohasekai.sagernet.automation

import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.ui.AutomationActivity
import kotlinx.coroutines.*
import java.util.Calendar

internal const val REFRESH = "io.nekohasekai.sagernet.SCENE_REFRESH"
internal const val OPEN_NODE = "io.nekohasekai.sagernet.SCENE_NODE"
internal const val UPDATED = "io.nekohasekai.sagernet.SCENE_UPDATED"
private const val CHANNEL = "automation"
private const val NOTIFICATION = 4071

// Passive mode has no started service. Android releases the observer when both
// the visible activity and the running proxy have unbound.
internal class SceneClient : ServiceConnection {
    private var owner: Context? = null
    fun update(context: Context) {
        val passive = SceneStore.read().mode == Mode.ACTIVE
        if (!passive) close()
        else if (owner == null && context.bindService(Intent(context, AutomationService::class.java),
                this, Context.BIND_AUTO_CREATE)) owner = context
    }
    fun close() {
        owner?.unbindService(this)
        owner = null
    }
    override fun onServiceConnected(name: ComponentName, service: IBinder) = Unit
    override fun onServiceDisconnected(name: ComponentName) = Unit
}

class AutomationBoot : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val plan = SceneStore.read()
        if (plan.mode == Mode.ALWAYS && plan.boot) AutomationService.start(context, false)
    }
}

class AutomationService : Service() {
    companion object {
        // Keep a passive session's last decision when leaving and returning to
        // the main screen. Reopening the screen must not undo a manual stop.
        private var sessionPlan = Plan()
        private var sessionTrigger = Trigger()
        internal fun start(context: Context, interactive: Boolean): Boolean = try {
            ContextCompat.startForegroundService(context, Intent(context, AutomationService::class.java)
                .putExtra("interactive", interactive))
            true
        } catch (_: RuntimeException) {
            SceneStore.log(context.getString(R.string.scene_restricted))
            false
        }

        internal fun configure(context: Context, plan: Plan): Boolean {
            SceneStore.save(plan)
            val boot = ComponentName(context, AutomationBoot::class.java)
            context.packageManager.setComponentEnabledSetting(boot,
                if (plan.mode == Mode.ALWAYS && plan.boot) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            if (plan.mode != Mode.ALWAYS) context.stopService(Intent(context, AutomationService::class.java))
            context.sendBroadcast(Intent(REFRESH).setPackage(context.packageName))
            return plan.mode != Mode.ALWAYS || start(context, true)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var watcher: NetworkWatcher
    private val binder = Binder()
    private var plan = Plan()
    private var trigger = Trigger()
    private var pending: Job? = null
    private var timer: Job? = null
    private var status = ""
    private var full = false
    private var signalsRegistered = false
    private val refresh = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val updated = SceneStore.read()
            if (updated.mode != Mode.ALWAYS) {
                if (full) stopForeground(true)
                full = false
                observe(updated)
            }
        }
    }
    private val signals = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            schedule()
            nextBoundary()
        }
    }

    override fun onCreate() {
        super.onCreate()
        watcher = NetworkWatcher(this) { schedule() }
        ContextCompat.registerReceiver(this, refresh, IntentFilter(REFRESH), ContextCompat.RECEIVER_NOT_EXPORTED)
        val config = SceneStore.read()
        if (config.mode == Mode.ACTIVE) observe(config)
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val config = SceneStore.read()
        if (config.mode != Mode.ALWAYS) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.scene_title), NotificationManager.IMPORTANCE_LOW)
            )
        }
        status = getString(R.string.scene_wait)
        val baseType = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        val withWifi = config.needsIdentity && canReadWifi() && intent?.getBooleanExtra("interactive", false) == true
        try {
            if (Build.VERSION.SDK_INT >= 29 && withWifi) {
                startForeground(NOTIFICATION, notification(), baseType or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION, notification(), baseType)
            else if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION, notification(), 0)
            else startForeground(NOTIFICATION, notification())
        } catch (_: RuntimeException) {
            SceneStore.log(getString(R.string.scene_restricted))
            stopSelf()
            return START_NOT_STICKY
        }
        full = true
        if (intent?.getBooleanExtra("interactive", false) == true) sessionTrigger = Trigger()
        observe(config)
        return START_STICKY
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, AutomationActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_service_active)
            .setContentTitle(getString(R.string.scene_title))
            .setContentText(status).setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true).setOngoing(true).setSilent(true).build()
    }

    private fun observe(config: Plan) {
        pending?.cancel()
        timer?.cancel()
        watcher.close()
        if (signalsRegistered) unregisterReceiver(signals)
        signalsRegistered = false
        if (sessionPlan != config) {
            sessionPlan = config
            sessionTrigger = Trigger()
        }
        trigger = sessionTrigger
        plan = config
        if (plan.mode == Mode.OFF || plan.rules.none { it.enabled }) return
        val filter = IntentFilter()
        if (plan.rules.any { it.enabled && it.charging != null }) {
            filter.addAction(Intent.ACTION_POWER_CONNECTED)
            filter.addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        if (plan.rules.any { it.enabled && it.hasTime }) {
            filter.addAction(Intent.ACTION_TIME_CHANGED)
            filter.addAction(Intent.ACTION_TIMEZONE_CHANGED)
            filter.addAction(Intent.ACTION_SCREEN_ON)
        }
        if (plan.needsIdentity) filter.addAction(android.location.LocationManager.MODE_CHANGED_ACTION)
        if (filter.countActions() > 0) {
            ContextCompat.registerReceiver(this, signals, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            signalsRegistered = true
        }
        try {
            watcher.start(plan.needsIdentity)
        } catch (_: RuntimeException) {
            report(getString(R.string.scene_restricted))
        }
        nextBoundary()
    }

    private fun nextBoundary() {
        timer?.cancel()
        val times = plan.rules.filter { it.enabled && it.hasTime }.flatMap { listOf(it.from, it.until) }
        if (times.isEmpty()) return
        val now = Calendar.getInstance()
        val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val remaining = times.minOf { (it - minute + 1439) % 1440 + 1 }
        timer = scope.launch {
            delay(remaining * 60000L - now.get(Calendar.SECOND) * 1000L - now.get(Calendar.MILLISECOND) + 100L)
            schedule()
            nextBoundary()
        }
    }

    private fun schedule() {
        pending?.cancel()
        pending = scope.launch {
            delay(850) // Coalesce capability changes and the Wi-Fi/cellular handover.
            try {
                evaluate()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                report(getString(R.string.scene_restricted))
            }
        }
    }

    private suspend fun evaluate() {
        val access = watcher.current() ?: return
        val now = Calendar.getInstance()
        val conditions = Conditions(access.link, access.ssid, access.bssid,
            now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE),
            getSystemService(BatteryManager::class.java)!!.isCharging)
        val rule = plan.firstMatch(conditions)
        val unknown = rule != null && rule.matches(conditions) == null
        val key = if (unknown) "unknown" else rule?.id
        val network = access.link.name + "/" + access.handle
        if (trigger.repeats(network, key)) return
        // Do not consume a rule if a newer network event cancels the database read.
        val node = if (rule?.action == Action.NODE) rule.node else DataStore.selectedProxy
        val exists = unknown || rule == null || rule.action == Action.DISCONNECT ||
            (node > 0 && withContext(Dispatchers.IO) { SagerDatabase.proxyDao.getById(node) != null })
        if (!trigger.changed(network, key)) return
        if (unknown) return report(getString(R.string.scene_hidden))
        if (rule == null) return report(getString(R.string.scene_no_match))
        if (rule.action == Action.DISCONNECT) {
            SagerNet.stopService()
            return report(rule.name + " · " + getString(R.string.scene_disconnect))
        }
        if (!exists) {
            return report(rule.name + " · " + getString(R.string.scene_missing))
        }
        if (DataStore.serviceMode == Key.MODE_VPN && VpnService.prepare(this) != null) {
            return report(getString(R.string.scene_authorize))
        }
        ContextCompat.startForegroundService(this, Intent(this, SagerConnection.serviceClass).putExtra(OPEN_NODE, node))
        report(rule.name + " · " + getString(R.string.scene_connecting))
    }

    private fun report(text: String) {
        status = text
        SceneStore.log(text)
        if (full) getSystemService(NotificationManager::class.java)!!.notify(NOTIFICATION, notification())
        sendBroadcast(Intent(UPDATED).setPackage(packageName))
    }

    override fun onDestroy() {
        scope.cancel()
        watcher.close()
        unregisterReceiver(refresh)
        if (signalsRegistered) unregisterReceiver(signals)
        super.onDestroy()
    }
}
