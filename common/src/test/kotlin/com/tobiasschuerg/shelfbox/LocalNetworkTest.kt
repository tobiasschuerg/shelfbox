package com.tobiasschuerg.shelfbox

import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress

class LocalNetworkTest {

    @Test
    fun `tells home network addresses from public ones`() {
        val local = listOf("192.168.1.10", "10.0.2.2", "172.16.0.5", "169.254.1.1", "fe80::1", "fd12:3456::1")
        val public = listOf("8.8.8.8", "172.32.0.1", "2001:4860:4860::8888", "127.0.0.1")

        assertEquals(local, (local + public).filter { LocalNetwork.isLocal(InetAddress.getByName(it)) })
    }
}
