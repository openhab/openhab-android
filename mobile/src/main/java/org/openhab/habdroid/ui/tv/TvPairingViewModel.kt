/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */

package org.openhab.habdroid.ui.tv

import android.app.Application
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import androidx.core.content.getSystemService
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.openhab.habdroid.model.ServerPath
import org.openhab.habdroid.util.TvPairing

/**
 * Waits for a phone to send server URL and credentials after it scanned the QR code shown on the TV.
 * See [TvPairing] for details.
 */
class TvPairingViewModel(application: Application) : AndroidViewModel(application) {
    private val _invitation = MutableStateFlow<TvPairing.Invitation?>(null)

    /**
     * Content of the QR code, or null if the TV isn't connected to a network
     */
    val invitation: StateFlow<TvPairing.Invitation?> = _invitation.asStateFlow()

    private val receivedPaths = Channel<ServerPath>(Channel.CONFLATED)
    val received = receivedPaths.receiveAsFlow()

    @Volatile
    private var serverSocket: ServerSocket? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                ServerSocket(0).use { socket ->
                    serverSocket = socket
                    val addressJob = launch {
                        observeLocalAddress().collect { host ->
                            _invitation.value = host?.let { TvPairing.Invitation.create(it, socket.localPort) }
                        }
                    }
                    try {
                        while (isActive) {
                            val client = runInterruptible { socket.accept() }
                            client.use { handleClient(it) }
                        }
                    } finally {
                        addressJob.cancel()
                    }
                }
            } catch (e: IOException) {
                // The socket is closed on purpose when the screen is left
                if (isActive) {
                    Log.e(TAG, "Pairing server failed", e)
                    _invitation.value = null
                }
            }
        }
    }

    private fun handleClient(client: Socket) {
        val invitation = _invitation.value ?: return
        val path = try {
            client.soTimeout = TvPairing.TIMEOUT_MILLIS
            readLine(client.getInputStream())?.let { message -> TvPairing.decrypt(message, invitation.key) }
        } catch (e: IOException) {
            Log.d(TAG, "Failed to read from ${client.inetAddress}", e)
            null
        }
        try {
            client.getOutputStream().write(
                ((if (path != null) TvPairing.RESPONSE_OK else TvPairing.RESPONSE_ERROR) + "\n").toByteArray()
            )
        } catch (e: IOException) {
            Log.d(TAG, "Failed to respond to ${client.inetAddress}", e)
        }
        if (path != null) {
            Log.d(TAG, "Received server ${path.url} from ${client.inetAddress}")
            // Each code can only be used once
            _invitation.value = TvPairing.Invitation.create(invitation.host, invitation.port)
            receivedPaths.trySend(path)
        }
    }

    /**
     * Reads a line, but at most [TvPairing.MAX_MESSAGE_LENGTH] bytes to not run out of memory
     */
    private fun readLine(input: InputStream): String? {
        val buffer = StringBuilder()
        while (buffer.length < TvPairing.MAX_MESSAGE_LENGTH) {
            val c = input.read()
            if (c == '\n'.code) {
                return buffer.toString()
            }
            if (c < 0) {
                return null
            }
            buffer.append(c.toChar())
        }
        return null
    }

    private fun observeLocalAddress(): Flow<String?> = callbackFlow {
        val connectivityManager = getApplication<Application>().getSystemService<ConnectivityManager>()
        // Not limited to networks with internet access, as the server is usually in the local network. Excludes VPNs.
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            private val addresses = LinkedHashMap<Network, String>()

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                val address = findLocalAddress(linkProperties)
                if (address != null) {
                    addresses[network] = address
                } else {
                    addresses.remove(network)
                }
                trySend(addresses.values.firstOrNull())
            }

            override fun onLost(network: Network) {
                addresses.remove(network)
                trySend(addresses.values.firstOrNull())
            }
        }
        connectivityManager?.registerNetworkCallback(request, callback)
        awaitClose { connectivityManager?.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    private fun findLocalAddress(linkProperties: LinkProperties): String? = linkProperties.linkAddresses
        .map { linkAddress -> linkAddress.address }
        .filterNot { address -> address.isLoopbackAddress || address.isLinkLocalAddress }
        // The phone is in the same network, so prefer IPv4 addresses
        .minByOrNull { address -> if (address is Inet4Address) 0 else 1 }
        ?.hostAddress

    override fun onCleared() {
        // Unblocks accept()
        try {
            serverSocket?.close()
        } catch (_: IOException) {
            // Ignored
        }
    }

    companion object {
        private val TAG = TvPairingViewModel::class.java.simpleName
    }
}
