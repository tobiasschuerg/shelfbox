package com.tobiasschuerg.shelfbox

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress

/** Since Android 17 connections to the home network time out until the user allows them. */
object LocalNetwork {

    const val PERMISSION = Manifest.permission.ACCESS_LOCAL_NETWORK

    /** Whether [PERMISSION] has to be asked for before [host] can be reached. Servers on the internet don't need it. */
    suspend fun needsPermission(context: Context, host: String): Boolean {
        if (Build.VERSION.SDK_INT < 37) return false
        if (ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED) return false
        return isLocal(host)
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
