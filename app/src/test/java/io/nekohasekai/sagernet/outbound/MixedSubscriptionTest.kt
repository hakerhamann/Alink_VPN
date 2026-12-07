package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.`import`.ProfileImport
import io.nekohasekai.sagernet.outbound.types.WireGuard
import io.nekohasekai.sagernet.outbound.types.XrayVless
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class MixedSubscriptionTest {
    @Test
    fun importsTheSameProfilesFromRawAndBase64() {
        val id = "00000000-0000-4000-8000-000000000001"
        val key = Base64.getEncoder().encodeToString(ByteArray(32) { 7 })
        val peer = Base64.getEncoder().encodeToString(ByteArray(32) { 9 })
        val config = """
            [Interface]
            PrivateKey = $key
            Address = 10.0.0.2/32, fd00:1234::2/128
            DNS = 8.8.8.8, 8.8.4.4
            MTU = 1399
            Jc = 0
            I1 = <b 0x010203>
            [Peer]
            PublicKey = $peer
            Endpoint = wg.example.test:51821
            AllowedIPs = 0.0.0.0/0, ::/0
            PersistentKeepalive = 25
        """.trimIndent()
        val awg = Base64.getUrlEncoder().withoutPadding().encodeToString(config.toByteArray())
        val body = listOf(
            "vless://$id@edge.example.test:443?encryption=none&security=tls&fp=chrome&type=tcp&flow=xtls-rprx-vision#Vision",
            "trojan://password@example.test:443?security=tls&sni=example.test&type=grpc&serviceName=test&alpn=h2#Trojan",
            "hysteria2://password@example.test:443?sni=example.test&alpn=h3#Hysteria2",
            "tuic://$id:pass%3Aword@example.test:443?sni=example.test&congestion_control=bbr&udp_relay_mode=native&alpn=h3#TUIC",
            "vless://$id@192.0.2.10:443?encryption=none&security=tls&sni=edge.example.test&type=ws&host=ws.example.test&path=%2Fa#WS",
            "vpn://$awg",
        ).joinToString("\n")

        val raw = ProfileImport.parse(body).outbounds
        val encoded = ProfileImport.parse(Base64.getEncoder().encodeToString(body.toByteArray())).outbounds
        assertEquals(6, raw.size)
        assertEquals(raw.map { it.exportToJson() }, encoded.map { it.exportToJson() })
        val wg = raw.filterIsInstance<WireGuard>().single()
        assertTrue(wg.enable_amnezia)
        assertEquals(listOf("10.0.0.2/32", "fd00:1234::2/128"), wg.address)
        assertEquals(listOf("8.8.8.8", "8.8.4.4"), wg.profileDns)
        assertEquals(listOf("0.0.0.0/0", "::/0"), wg.peer.allowedIps)
        assertEquals("<b 0x010203>", wg.i1)
    }

    @Test
    fun realityXhttpRetainsExtraAndAutoMode() {
        val id = "00000000-0000-4000-8000-000000000002"
        val publicKey = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 3 })
        val extra = "%7B%22xPaddingBytes%22%3A%22100-1000%22%7D"
        val link = "vless://$id@example.test:443?encryption=none&security=reality&sni=example.test&fp=chrome" +
            "&pbk=$publicKey&sid=00112233&type=xhttp&mode=auto&path=%2Fsample&extra=$extra#XHTTP"
        val outbound = ProfileImport.parse(link).outbounds.single() as XrayVless
        val built = outbound.buildXray(BuildContext.DEFAULT)
        assertTrue(built.error, built.ok)
        val settings = built.json.obj("streamSettings").obj("xhttpSettings")
        assertEquals("/sample", settings.string("path"))
        assertEquals("auto", settings.string("mode"))
        assertEquals("100-1000", settings.obj("extra").string("xPaddingBytes"))
    }
}
