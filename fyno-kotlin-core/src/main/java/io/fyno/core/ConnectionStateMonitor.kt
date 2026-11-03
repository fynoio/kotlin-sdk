package io.fyno.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.ConnectivityManager.NetworkCallback
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

class ConnectionStateMonitor : NetworkCallback() {
    private val networkRequest: NetworkRequest = NetworkRequest.Builder()
        .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .build()

    /** Registers once per process, however many times the SDK is initialized. */
    fun enable(context: Context) {
        synchronized(Companion) {
            if (registered) return
            appContext = context.applicationContext
            try {
                (appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager)
                    .registerNetworkCallback(networkRequest, this)
                registered = true
            } catch (e: Exception) {
                // e.g. missing ACCESS_NETWORK_STATE; the WorkManager drain still delivers.
            }
        }
    }

    override fun onAvailable(network: Network) {
        RequestHandler.kickDrain(appContext)
    }

    private companion object {
        var registered = false
        lateinit var appContext: Context
    }
}
