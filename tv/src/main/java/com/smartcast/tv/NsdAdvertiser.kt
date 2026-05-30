package com.smartcast.tv

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.smartcast.shared.DEFAULT_CONTROL_PORT

class NsdAdvertiser(private val context: Context) {
    companion object {
        private const val TAG = "SmartCastNSD"
        private const val SERVICE_TYPE = "_smartcast._tcp."
        private const val SERVICE_NAME = "SmartCast TV"
    }

    private var nsdManager: NsdManager? = null
    private var isRegistered = false

    private val registrationListener = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
            Log.d(TAG, "NSD registered: ${serviceInfo.serviceName}")
            isRegistered = true
        }

        override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            Log.e(TAG, "NSD registration failed: $errorCode")
        }

        override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
            Log.d(TAG, "NSD unregistered: ${serviceInfo.serviceName}")
            isRegistered = false
        }

        override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            Log.e(TAG, "NSD unregistration failed: $errorCode")
        }
    }

    fun register(port: Int = DEFAULT_CONTROL_PORT) {
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = SERVICE_NAME
            serviceType = SERVICE_TYPE
            setPort(port)
        }

        nsdManager = (context.getSystemService(Context.NSD_SERVICE) as NsdManager).also { manager ->
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, registrationListener)
        }
    }

    fun unregister() {
        if (isRegistered) {
            runCatching {
                nsdManager?.unregisterService(registrationListener)
            }
        }
        nsdManager = null
        isRegistered = false
    }
}
