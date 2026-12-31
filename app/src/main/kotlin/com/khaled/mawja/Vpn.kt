package com.khaled.mawja

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.RouteInfo
import android.os.Build
import java.net.InetAddress

/** برنامج VPN يأخذ كل الاتصال إلى الخارج، فلا يصل شيء إلى الراوتر داخل البيت إلا إن استثنى شبكة البيت. */
object Vpn {
    @Suppress("DEPRECATION")
    private fun network(connectivity: ConnectivityManager) =
        connectivity.allNetworks.firstOrNull { connectivity.capabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }

    fun running(connectivity: ConnectivityManager): Boolean = network(connectivity) != null

    /** هل يمر هذا العنوان داخل VPN؟ عندها قد يجيب جهاز بعيد بالعنوان نفسه، فلا نرسل إليه كلمة سر. */
    fun swallows(connectivity: ConnectivityManager, address: String): Boolean {
        val network = network(connectivity) ?: return false
        val routes = connectivity.getLinkProperties(network)?.routes ?: return true
        val target = InetAddress.getByName(address)
        val best = routes.filter { it.matches(target) }.maxByOrNull { it.destination.prefixLength } ?: return false
        return Build.VERSION.SDK_INT < 33 || best.type == RouteInfo.RTN_UNICAST
    }
}
