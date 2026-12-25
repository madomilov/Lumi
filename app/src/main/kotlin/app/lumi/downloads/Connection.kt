package app.lumi.downloads

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

enum class Connection { None, /** Mobile data, or Wi-Fi that costs money. */ Metered, WiFi }

/** What the phone is connected to, for explaining why downloads wait. */
fun connection(context: Context): Flow<Connection> = callbackFlow {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, can: NetworkCapabilities) {
            trySend(if (can.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) Connection.WiFi else Connection.Metered)
        }

        override fun onLost(network: Network) {
            trySend(Connection.None)
        }
    }
    if (manager.activeNetwork == null) trySend(Connection.None)
    manager.registerDefaultNetworkCallback(callback)
    awaitClose { manager.unregisterNetworkCallback(callback) }
}.distinctUntilChanged()
