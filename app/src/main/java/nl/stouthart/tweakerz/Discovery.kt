package nl.stouthart.tweakerz

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.io.IOException
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A search by mDNS for one of this device's adbd services, as adb's host side does: the pairing service shows while
 * Settings shows a pairing code, the connect service while Wireless debugging is on. Other devices on the network show
 * too; this device's is the one at an address of its own. [found] gets its port when it shows, and null when it goes.
 */
internal class Discovery(context: Context, private val type: String, private val found: (Int?) -> Unit) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val callbacks = mutableListOf<NsdManager.ServiceInfoCallback>() // Used on the executor only.
    private var stopped = false // The same

    private val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(service: NsdServiceInfo) {
            if (stopped) return // Found as the search ended: a callback now would stay for good.
            val callback = object : NsdManager.ServiceInfoCallback {
                private var mine = false

                override fun onServiceUpdated(info: NsdServiceInfo) {
                    mine = info.hostAddresses.any(::isMine)
                    if (mine) found(info.port)
                }

                override fun onServiceLost() {
                    if (mine) found(null)
                }

                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit
                override fun onServiceInfoCallbackUnregistered() = Unit
            }
            // On the executor, where a throw would end the app: a service it can't follow is one less to try.
            runCatching { nsd.registerServiceInfoCallback(service, executor, callback) }
                .onSuccess { callbacks += callback }
        }

        override fun onServiceLost(service: NsdServiceInfo) = Unit
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
    }

    /** Starts the search, on any network. */
    fun start() = nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, null as Network?, executor, listener)

    fun stop() = executor.execute {
        stopped = true
        for (callback in callbacks) try {
            nsd.unregisterServiceInfoCallback(callback)
        } catch (e: Exception) {
            // Gone already: on the executor, a throw would end the app.
        }
        callbacks.clear()
        try {
            nsd.stopServiceDiscovery(listener)
        } catch (e: Exception) {
            // The same
        }
    }

    companion object {
        const val PAIRING = "_adb-tls-pairing._tcp"
        const val CONNECT = "_adb-tls-connect._tcp"

        /** Where NsdManager calls back: one thread for the app's life, as a callback may come after a search ends. */
        private val executor = Executors.newSingleThreadExecutor()

        /** Android 17's local network access, without which a search shows the system's device picker. */
        fun allowed(context: Context) = Build.VERSION.SDK_INT < 37 ||
            context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

        /** The port of this device's [type] service, or null if none shows within [timeoutMs]. Blocks. */
        fun port(context: Context, type: String, timeoutMs: Long): Int? {
            if (!allowed(context)) throw IOException(context.getString(R.string.local_network_needed))
            val ports = LinkedBlockingQueue<Int>()
            val search = Discovery(context, type) { if (it != null) ports.offer(it) }
            search.start()
            try {
                return ports.poll(timeoutMs, TimeUnit.MILLISECONDS)
            } finally {
                search.stop()
            }
        }

        /** One of this device's own addresses. */
        private fun isMine(address: InetAddress) =
            runCatching { NetworkInterface.getByInetAddress(address) != null }.getOrDefault(false)
    }
}
