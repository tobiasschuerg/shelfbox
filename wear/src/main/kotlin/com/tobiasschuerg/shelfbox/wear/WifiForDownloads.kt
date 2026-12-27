package com.tobiasschuerg.shelfbox.wear

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.tobiasschuerg.shelfbox.data.dataGraph
import com.tobiasschuerg.shelfbox.playback.DownloadState
import com.tobiasschuerg.shelfbox.playback.PlaybackGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * A watch usually reaches the internet through the phone over Bluetooth, too slow for whole books, and keeps Wi-Fi off
 * meanwhile. This turns Wi-Fi on while something is downloading and holds the downloads back until then.
 */
class WifiForDownloads(private val context: Context) {

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val downloads = PlaybackGraph.get(context).downloads.apply { networkReady.value = false }
    private val scope = MainScope()
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var wanted = false

    /** Whether downloads can run, they wait for Wi-Fi otherwise. */
    val ready: StateFlow<Boolean> = downloads.networkReady.asStateFlow()

    init {
        scope.launch {
            // Counts too, a further download asks again after no Wi-Fi was found
            downloads.states.map { states -> states.count { it.value is DownloadState.Running } }.distinctUntilChanged().collect { running ->
                wanted = running > 0
                if (wanted) request() else release()
            }
        }
    }

    /** Looks for Wi-Fi again if downloads still wait for it, called when the app is opened. */
    fun retry() {
        if (wanted) request()
    }

    private fun request() {
        if (callback != null) return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            // A server in the home network needs no internet
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val created = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onMain(this) { use(network) }
            override fun onLost(network: Network) = onMain(this) { use(null) }
            override fun onUnavailable() = onMain(this) {
                Log.i(TAG, "No Wi-Fi for the downloads")
                callback = null // already unregistered
            }
        }
        callback = created
        connectivity.requestNetwork(request, created, TIMEOUT_MS)
    }

    private fun release() {
        callback?.let(connectivity::unregisterNetworkCallback)
        callback = null
        if (downloads.networkReady.value) use(null)
    }

    /** Callbacks come on another thread, and may still come after the request was given up. */
    private fun onMain(from: ConnectivityManager.NetworkCallback, block: () -> Unit) {
        scope.launch { if (callback === from) block() }
    }

    private fun use(network: Network?) {
        // The Bluetooth connection stays the default one, so the app has to choose Wi-Fi itself
        connectivity.bindProcessToNetwork(network)
        // Connections of the other network, closing them is no work for the main thread
        scope.launch(Dispatchers.IO) { context.dataGraph.okHttp.connectionPool.evictAll() }
        downloads.networkReady.value = network != null
    }

    private companion object {
        const val TAG = "WifiForDownloads"
        const val TIMEOUT_MS = 60_000
    }
}
