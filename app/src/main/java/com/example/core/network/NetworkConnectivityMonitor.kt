package com.example.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.example.core.diagnostics.VeltrixDiagnostics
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

    private fun updateOnlineState(next: Boolean, source: String) {
        val prev = _isOnline.value
        _isOnline.value = next
        if (prev != next) {
            VeltrixDiagnostics.logNetwork(
                event = if (next) "network_online" else "network_offline",
                details = "source=$source",
                isError = !next
            )
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateOnlineState(checkCurrentlyOnline(), "onAvailable")
        }

        override fun onLost(network: Network) {
            updateOnlineState(checkCurrentlyOnline(), "onLost")
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities
        ) {
            updateOnlineState(hasUsableInternet(networkCapabilities), "onCapabilitiesChanged")
        }

        override fun onUnavailable() {
            updateOnlineState(false, "onUnavailable")
        }
    }

    fun start() {
        val cm = connectivityManager ?: return
        if (registered) return
        val current = checkCurrentlyOnline()
        _isOnline.value = current
        VeltrixDiagnostics.logNetwork(
            event = "monitor_started",
            details = "online=$current"
        )
        runCatching {
            cm.registerDefaultNetworkCallback(networkCallback)
            registered = true
        }.onFailure { err ->
            VeltrixDiagnostics.logNetwork(
                event = "monitor_register_failed",
                details = "${err.javaClass.simpleName}: ${err.message}",
                isError = true
            )
        }
    }

    fun stop() {
        val cm = connectivityManager ?: return
        if (!registered) return
        runCatching {
            cm.unregisterNetworkCallback(networkCallback)
        }.onFailure { err ->
            VeltrixDiagnostics.logNetwork(
                event = "monitor_unregister_failed",
                details = "${err.javaClass.simpleName}: ${err.message}",
                isError = true
            )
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
