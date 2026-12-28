package run.w10m.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Handler
import java.util.TimeZone

/**
 * What Windows cannot learn from Android by itself, as lines for the kernel (kernel/src/win32k/host.cpp). `tell` gets
 * each of them when it changes, and all of them after start().
 *
 * `B percent plugged charging`: the battery; percent is -1 on a device without one.
 * `N kind metered validated interface change`: the default network. kind is none, wifi, cell, eth or other; validated is 1
 * if the internet is behind it, by Android's word or by [Internet]'s; interface is its name or -. The kernel reads the
 * addresses itself; change is another number whenever they may be others.
 * `Z zone`: the time zone, as Europe/Berlin. The same line again after the clock was set.
 */
class Device(private val context: Context, private val main: Handler, private val tell: (String) -> Unit) {
    private val network = context.getSystemService(ConnectivityManager::class.java)
    private var battery = ""

    private val broadcasts = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_BATTERY_CHANGED) battery(intent) else zone()
        }
    }

    // All calls come on the main thread, for one network after the other.
    private val networks = object : ConnectivityManager.NetworkCallback() {
        private var now: Network? = null
        private var can: NetworkCapabilities? = null
        private var name = "-"
        private var change = 0
        private var said = ""
        val internet = Internet(main, ::say)

        override fun onAvailable(network: Network) {
            now = network
            can = null
            name = "-"
            internet.doubt(null)
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            if (network != now) return
            can = capabilities
            // Of a page to sign in Android is sure.
            val doubt = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
            internet.doubt(network.takeIf { doubt })
            say()
        }

        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
            if (network != now) return
            name = properties.interfaceName ?: "-"
            change++
            internet.again()
            say()
        }

        override fun onLost(network: Network) {
            if (network == now) none()
        }

        fun none() {
            now = null
            can = null
            name = "-"
            change++
            internet.doubt(null)
            say()
        }

        private fun line(c: NetworkCapabilities): String {
            val kind = when {
                c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
                c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "eth"
                else -> "other"
            }
            return "$kind ${bit(!c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))} ${bit(c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) || internet.found)}"
        }

        private fun say() {
            // Between a network and what it can do there is a moment; the next call comes at once.
            if (now != null && can == null) return
            val line = "N ${can?.let(::line) ?: "none 0 0"} $name $change"
            if (line != said) tell(line)
            said = line
        }
    }

    fun start() {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED)
        filter.addAction(Intent.ACTION_TIME_CHANGED)
        // The battery's is sticky: it is there at once.
        context.registerReceiver(broadcasts, filter, null, main)?.let(::battery)
        zone()
        if (network.activeNetwork == null) networks.none()
        network.registerDefaultNetworkCallback(networks, main)
    }

    fun stop() {
        context.unregisterReceiver(broadcasts)
        network.unregisterNetworkCallback(networks)
        networks.internet.doubt(null)
    }

    /** Whether the screen of Windows is to be seen. */
    fun seen(yes: Boolean) = networks.internet.seen(yes)

    private fun battery(intent: Intent) {
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0)
        val present = intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true) && scale > 0
        val percent = if (present) intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale else -1
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val charging = intent.getIntExtra(BatteryManager.EXTRA_STATUS, 0) == BatteryManager.BATTERY_STATUS_CHARGING
        val line = "B $percent ${bit(plugged)} ${bit(charging)}"
        // Android tells of each change of the voltage, too.
        if (line != battery) tell(line)
        battery = line
    }

    private fun zone() {
        // The default of a running process may be the old one.
        TimeZone.setDefault(null)
        tell("Z ${TimeZone.getDefault().id}")
    }

    private fun bit(yes: Boolean) = if (yes) 1 else 0
}
