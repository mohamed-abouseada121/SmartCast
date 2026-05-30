package com.smartcast.mobile

import java.net.NetworkInterface

object DeviceNetwork {
    fun localIpv4Address(): String? {
        return NetworkInterface.getNetworkInterfaces()
            .asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.asSequence() }
            .firstOrNull { address ->
                val host = address.hostAddress ?: return@firstOrNull false
                !address.isLoopbackAddress && host.indexOf(':') < 0
            }
            ?.hostAddress
    }
}
