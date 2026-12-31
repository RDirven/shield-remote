package nl.shieldremote.app

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.net.Inet4Address

data class FoundShield(val name: String, val host: String)

/** Zoekt Android TV-apparaten via mDNS zolang de flow wordt gelezen. */
class ShieldFinder(private val context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)

    fun search(): Flow<List<FoundShield>> = callbackFlow {
        // Hoofdthread: callbacks komen op volgorde binnen. Een eigen executor afsluiten kan niet veilig,
        // want NsdManager stuurt ook na het stoppen nog een melding.
        val executor = context.mainExecutor
        val found = linkedMapOf<String, FoundShield>()
        val watchers = mutableMapOf<String, NsdManager.ServiceInfoCallback>()

        fun publish() {
            trySend(found.values.toList())
        }

        fun watch(service: NsdServiceInfo) {
            val name = service.serviceName
            if (isClosedForSend) return // het zoeken is net gestopt
            if (name in watchers) return
            val callback = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                    Log.w(TAG, "Opvragen van $name mislukt: $errorCode")
                    watchers.remove(name)
                }

                override fun onServiceUpdated(info: NsdServiceInfo) {
                    val address = info.hostAddresses.firstOrNull { it is Inet4Address } ?: return
                    found[name] = FoundShield(name, address.hostAddress ?: return)
                    publish()
                }

                override fun onServiceLost() {
                    found.remove(name)
                    publish()
                }

                override fun onServiceInfoCallbackUnregistered() = Unit
            }
            watchers[name] = callback
            nsd.registerServiceInfoCallback(service, executor, callback)
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(service: NsdServiceInfo) = watch(service)
            override fun onServiceLost(service: NsdServiceInfo) {
                found.remove(service.serviceName)
                watchers.remove(service.serviceName)?.let { runCatching { nsd.unregisterServiceInfoCallback(it) } }
                publish()
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "Zoeken mislukt: $errorCode")
                close()
            }

            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, null, executor, listener)
        awaitClose {
            runCatching { nsd.stopServiceDiscovery(listener) }
            watchers.values.forEach { runCatching { nsd.unregisterServiceInfoCallback(it) } }
            watchers.clear()
        }
    }

    private companion object {
        const val TAG = "ShieldFinder"
        const val SERVICE_TYPE = "_androidtvremote2._tcp"
    }
}
