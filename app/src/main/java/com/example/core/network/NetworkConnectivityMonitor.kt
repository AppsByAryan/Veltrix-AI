package com.example.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Observes Android network connectivity using ConnectivityManager.registerDefaultNetworkCallback
 * (requires normal install-time ACCESS_NETWORK_STATE permission).
 *
 * Exposes an honest, real-time [isOnline] StateFlow so VELTRIX can inform users immediately
 * when offline while keeping cached data readable and preventing misleading cloud actions.
 */
class NetworkConnectivityMonitor(context: Context) {

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _isOnline = MutableStateFlow(checkCurrentlyOnline())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private var registered = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _isOnline.value = checkCurrentlyOnline()
        }

        override fun onLost(network: Network) {
            _isOnline.value = checkCurrentlyOnline()
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities
        ) {
            _isOnline.value = hasUsableInternet(networkCapabilities)
        }

        override fun onUnavailable() {
            _isOnline.value = false
        }
    }

    fun start() {
        val cm = connectivityManager ?: return
        if (registered) return
        _isOnline.value = checkCurrentlyOnline()
        runCatching {
            cm.registerDefaultNetworkCallback(networkCallback)
            registered = true
        }.onFailure { err ->
            Log.w(TAG, "Unable to register default network callback: ${err.message}")
        }
    }

    fun stop() {
        val cm = connectivityManager ?: return
        if (!registered) return
        runCatching {
            cm.unregisterNetworkCallback(networkCallback)
        }.onFailure { err ->
            Log.w(TAG, "Unable to unregister default network callback: ${err.message}")
        }
        registered = false
    }

    private fun checkCurrentlyOnline(): Boolean {
        val cm = connectivityManager ?: return true
        return runCatching {
            val activeNetwork = cm.activeNetwork ?: return false
            val capabilities = cm.getNetworkCapabilities(activeNetwork) ?: return false
            hasUsableInternet(capabilities)
        }.getOrDefault(true)
    }

    private fun hasUsableInternet(capabilities: NetworkCapabilities): Boolean {
        val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val hasValidated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        return hasInternet && hasValidated
    }

    private companion object {
        const val TAG = "NetworkConnectivity"
    }
}
