package com.tobiasschuerg.shelfbox

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface

/** Since Android 17 connections to the home network time out until the user allows them. */
object LocalNetwork {

    const val PERMISSION = Manifest.permission.ACCESS_LOCAL_NETWORK

    /** Whether [PERMISSION] has to be asked for before [host] can be reached. Servers on the internet don't need it. */
    suspend fun needsPermission(context: Context, host: String): Boolean {
        return isPermissionMissing(context) && isLocal(host)
    }

    /** Whether [PERMISSION] has to be asked for before talking to another device in the home network, in both directions. */
    fun isPermissionMissing(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 37 && ContextCompat.checkSelfPermission(context, PERMISSION) != PackageManager.PERMISSION_GRANTED

    /** Where other devices in the home network reach this one, IPv4 only. Empty without a network. */
    suspend fun ownAddresses(): List<String> = withContext(Dispatchers.IO) {
        try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                // Point to point are VPNs
                .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
                .flatMap { it.inetAddresses.toList() }
                .filter { it is Inet4Address && it.isSiteLocalAddress }
                .mapNotNull { it.hostAddress }
        } catch (_: IOException) {
            emptyList()
        }
    }

    private suspend fun isLocal(host: String): Boolean {
        // Names only the home network knows, .local ones can't even be resolved without the permission
        if (host.endsWith(".local", ignoreCase = true) || ('.' !in host && ':' !in host)) return true
        return withContext(Dispatchers.IO) {
            try {
                InetAddress.getAllByName(host).any(::isLocal)
            } catch (_: IOException) {
                false
            }
        }
    }

    internal fun isLocal(address: InetAddress): Boolean =
        address.isSiteLocalAddress || address.isLinkLocalAddress ||
            // Unique local addresses, fc00::/7
            (address is Inet6Address && (address.address[0].toInt() and 0xfe) == 0xfc)
}
