package dev.wattz.plexui.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

interface OnlineStateProvider {
    val isOnline: StateFlow<Boolean>
}

class NetworkMonitor(
    context: Context,
    scope: CoroutineScope? = null,
) : OnlineStateProvider {
    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _isOnline = MutableStateFlow(if (scope == null) readCurrentOnline() else true)
    override val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    init {
        if (scope != null) {
            scope.launch(Dispatchers.IO) {
                _isOnline.value = readCurrentOnline()
                registerCallback()
            }
        } else {
            registerCallback()
        }
    }

    private fun registerCallback() {
        runCatching {
            connectivityManager?.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        _isOnline.value = true
                    }

                    override fun onCapabilitiesChanged(
                        network: Network,
                        networkCapabilities: NetworkCapabilities,
                    ) {
                        _isOnline.value = networkCapabilities.hasCapability(
                            NetworkCapabilities.NET_CAPABILITY_INTERNET,
                        )
                    }

                    override fun onLost(network: Network) {
                        _isOnline.value = readCurrentOnline()
                    }
                },
            )
        }
    }

    private fun readCurrentOnline(): Boolean {
        val cm = connectivityManager ?: return true
        return runCatching {
            val active = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }
}
