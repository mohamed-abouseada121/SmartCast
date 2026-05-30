package com.smartcast.mobile

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.smartcast.shared.DEFAULT_CONTROL_PORT
import com.smartcast.shared.ReceiverDevice

class NsdDiscovery(
    private val context: Context,
    private val onDevicesChanged: (List<ReceiverDevice>) -> Unit,
) {
    companion object {
        private const val TAG = "SmartCastNSD"
        private const val SERVICE_TYPE = "_smartcast._tcp."
    }

    private var nsdManager: NsdManager? = null
    private val discoveredDevices = mutableListOf<ReceiverDevice>()
    private var isDiscovering = false

    private val discoveryListener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) {
            Log.w(TAG, "Discovery started for: $serviceType")
            isDiscovering = true
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            Log.w(TAG, "Service found: ${serviceInfo.serviceName}")
            nsdManager?.resolveService(serviceInfo, resolveListener())
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            Log.w(TAG, "Service lost: ${serviceInfo.serviceName}")
            synchronized(discoveredDevices) {
                discoveredDevices.removeAll { it.name == serviceInfo.serviceName }
                onDevicesChanged(discoveredDevices.toList())
            }
        }

        override fun onDiscoveryStopped(serviceType: String) {
            Log.w(TAG, "Discovery stopped")
            isDiscovering = false
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.e(TAG, "Discovery start FAILED: $errorCode")
            isDiscovering = false
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.e(TAG, "Discovery stop failed: $errorCode")
        }
    }

    private fun resolveListener() = object : NsdManager.ResolveListener {
        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            Log.e(TAG, "Resolve failed: ${serviceInfo.serviceName} error=$errorCode")
        }

        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
            val host = serviceInfo.host?.hostAddress ?: return
            val port = serviceInfo.port
            val device = ReceiverDevice(
                name = serviceInfo.serviceName,
                host = host,
                port = port,
            )
            Log.d(TAG, "Resolved: $host:$port (${serviceInfo.serviceName})")
            synchronized(discoveredDevices) {
                discoveredDevices.removeAll { it.host == host && it.port == port }
                discoveredDevices.add(device)
                onDevicesChanged(discoveredDevices.toList())
            }
        }
    }

    fun startDiscovery() {
        if (isDiscovering) return
        Log.w(TAG, "Starting NSD discovery for $SERVICE_TYPE")
        runCatching {
            nsdManager = (context.getSystemService(Context.NSD_SERVICE) as NsdManager).also { manager ->
                manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            }
        }.onFailure { e ->
            Log.e(TAG, "Failed to start discovery", e)
        }
    }

    fun stopDiscovery() {
        if (isDiscovering) {
            runCatching {
                nsdManager?.stopServiceDiscovery(discoveryListener)
            }
        }
        nsdManager = null
        isDiscovering = false
    }
}
