package io.nekohasekai.sagernet.automation

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.location.LocationManagerCompat
import android.location.LocationManager

internal fun Context.canReadWifi(): Boolean =
    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
        LocationManagerCompat.isLocationEnabled(getSystemService(LocationManager::class.java)!!)

internal data class Access(
    val link: Link, val handle: Long, val ssid: String?, val bssid: String?
)

internal class NetworkWatcher(private val context: Context, private val changed: () -> Unit) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)!!
    private val handler = Handler(Looper.getMainLooper())
    private val registrations = mutableListOf<ConnectivityManager.NetworkCallback>()
    private val wifi = mutableMapOf<Network, WifiInfo>()
    private var best: Network? = null
    private var identity = false
    private var generation = 0

    fun start(readIdentity: Boolean) {
        close()
        identity = readIdentity
        val version = generation
        fun event(network: Network, caps: NetworkCapabilities?, physical: Boolean = true) {
            handler.post {
                if (version != generation) return@post
                if (physical && identity && Build.VERSION.SDK_INT >= 31) {
                    val info = caps?.transportInfo as? WifiInfo
                    if (info != null) wifi[network] = info else wifi.remove(network)
                }
                changed()
            }
        }

        // Listen passively. Requesting a cellular network here could keep its radio awake.
        val physical = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        val observer = if (Build.VERSION.SDK_INT >= 31 && identity) {
            object : ConnectivityManager.NetworkCallback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = event(n, c)
                override fun onLost(n: Network) = event(n, null)
            }
        } else object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = event(n, c)
            override fun onAvailable(n: Network) = event(n, null)
            override fun onLost(n: Network) = event(n, null)
        }
        manager.registerNetworkCallback(physical, observer)
        registrations.add(observer)
        if (Build.VERSION.SDK_INT >= 31) {
            val preferred = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (generation == version) {
                        best = network
                        changed()
                    }
                }
                override fun onLost(network: Network) {
                    if (generation == version && best == network) {
                        best = null
                        changed()
                    }
                }
            }
            manager.registerBestMatchingNetworkCallback(physical, preferred, handler)
            registrations.add(preferred)
        }
        if (Build.VERSION.SDK_INT >= 24) {
            // The default callback redacts location. Never overwrite the Wi-Fi
            // identity obtained from the permission-aware physical callback.
            val default = object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = event(n, c, false)
                override fun onAvailable(n: Network) = event(n, null, false)
                override fun onLost(n: Network) = event(n, null, false)
            }
            manager.registerDefaultNetworkCallback(default)
            registrations.add(default)
        }
        changed()
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun current(): Access? {
        val active = manager.activeNetwork ?: return null
        val top = manager.getNetworkCapabilities(active) ?: return null
        val network = if (!top.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) active else {
            // The tunnel itself must never count as a new mobile or Wi-Fi network.
            best ?: manager.allNetworks.filter { n ->
                val c = manager.getNetworkCapabilities(n) ?: return@filter false
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                    c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                    (top.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        top.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
            }.singleOrNull() ?: return null
        }
        val caps = manager.getNetworkCapabilities(network) ?: return null
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ||
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return null
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            return Access(Link.MOBILE, network.networkHandle, null, null)
        }
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return null
        val info = if (!identity || !context.canReadWifi()) null else if (Build.VERSION.SDK_INT >= 31) wifi[network]
            else context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo
        val ssid = info?.ssid?.takeUnless { it.isBlank() || it == WifiManager.UNKNOWN_SSID }?.removeSurrounding("\"")
        val bssid = info?.bssid?.takeUnless { it.isBlank() || it == "02:00:00:00:00:00" }
        return Access(Link.WIFI, network.networkHandle, ssid, bssid)
    }

    fun close() {
        generation++
        registrations.forEach { runCatching { manager.unregisterNetworkCallback(it) } }
        registrations.clear()
        wifi.clear()
        best = null
    }
}
