package com.example.healthdiary.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.example.healthdiary.data.sync.NetworkStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Наблюдатель за наличием интернета.
 *
 * Даёт экранам один источник правды о связности и будит
 * синхронизацию, как только сеть вернулась. Учитывает
 * NET_CAPABILITY_VALIDATED: сеть «есть», но без выхода в
 * интернет (типичный случай с перебоями) считается офлайном.
 */
class NetworkMonitor(context: Context) : NetworkStatus {

    private val connectivityManager = context.getSystemService(
        Context.CONNECTIVITY_SERVICE
    ) as ConnectivityManager

    private val _online = MutableStateFlow(readState())

    override val online: StateFlow<Boolean> = _online.asStateFlow()

    override fun isOnline(): Boolean = _online.value

    init {
        runCatching {
            connectivityManager.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {

                    override fun onAvailable(network: Network) {
                        _online.value = readState()
                    }

                    override fun onLost(network: Network) {
                        _online.value = readState()
                    }

                    override fun onCapabilitiesChanged(
                        network: Network,
                        networkCapabilities: NetworkCapabilities
                    ) {
                        _online.value = readState()
                    }
                }
            )
        }
    }

    /**
     * Чтение состояния сети. Обёрнуто в try/catch: на ряде прошивок
     * вызовы ConnectivityManager могут бросать SecurityException,
     * даже если разрешение объявлено — тогда считаем себя офлайн,
     * но не роняем приложение.
     */
    private fun readState(): Boolean = runCatching {
        val activeNetwork = connectivityManager.activeNetwork ?: return@runCatching false

        val capabilities = connectivityManager
            .getNetworkCapabilities(activeNetwork)
            ?: return@runCatching false

        capabilities.hasCapability(
            NetworkCapabilities.NET_CAPABILITY_INTERNET
        ) && capabilities.hasCapability(
            NetworkCapabilities.NET_CAPABILITY_VALIDATED
        )
    }.getOrDefault(false)
}
