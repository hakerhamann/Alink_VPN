package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.outbound.config.SelectorGroup
import io.nekohasekai.sagernet.outbound.config.SelectorMember
import io.nekohasekai.sagernet.outbound.config.SelectorStore
import io.nekohasekai.sagernet.outbound.`import`.ProfileImport
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.outbound.types.MasqueClient
import io.nekohasekai.sagernet.outbound.types.WireGuard
import io.nekohasekai.sagernet.outbound.types.XrayVless
import io.nekohasekai.sagernet.route.AlinkRouting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class MixedSubscriptionTest {
    @Test
    fun masqueConnectIpSurvivesSubscriptionImportAndStorage() {
        val masque = MasqueClient().apply {
            name = "MASQUE — РФ"
            server = "masque.example.test"
            serverPort = 23443
            username = "fixture"
            password = "test-password"
            path = "/.well-known/masque/ip/{target}/{ipproto}/"
            version = 3
            disable_version_fallback = true
        }
        val oldProfile = "trojan://password@edge.example.test:443?security=tls#Existing"
        val body = "$oldProfile\n${masque.exportJsonLink()}"
        val encoded = Base64.getEncoder().encodeToString(body.toByteArray())
        val raw = ProfileImport.parse(body).outbounds
        assertEquals(listOf("Existing", masque.name), raw.map { it.name })
        assertEquals(raw.map { it.exportToJson() }, ProfileImport.parse(encoded).outbounds.map { it.exportToJson() })
        assertEquals(masque.exportToJson(), ProfileImport.parse(masque.exportToJson().toCompact()).outbounds.single().exportToJson())

        val imported = raw[1] as MasqueClient
        val reloaded = ProxyEntity.parseOutbound(imported.type, imported.exportToJson().toCompact())
        assertEquals(masque.exportToJson(), reloaded.exportToJson())
        assertTrue(AlinkRouting.canTunnel(reloaded))
        val config = ConfigGenerator(ProfileProvider { reloaded }, GeneratorSettings(vpnMode = true, dnsQueryTimeout = "5s"),
            BuildContext(skipCert = true)).build(1)
        assertTrue(config.error.orEmpty(), config.ok)
        val json = requireNotNull(JsonInput.parseObjectOrNull(config.coreConfig))
        val endpoint = json.array("endpoints").filterIsInstance<JsonObject>().single()
        assertEquals("masque-client", endpoint.string("type"))
        assertEquals(3, endpoint.int("version"))
        assertTrue(endpoint.bool("disable_version_fallback"))
        assertEquals(masque.path, endpoint.string("path"))
        assertEquals(masque.username, endpoint.string("username"))
        assertTrue(endpoint.obj("tls").bool("enabled"))
        assertFalse(endpoint.obj("tls").bool("insecure"))

        val selector = AutoSelector().apply {
            gids.add(10L)
            testURL = "https://example.test/generate_204"
        }
        val group = SelectorGroup(10, "Test subscription", -1, -1, null, null,
            listOf(SelectorMember(1, reloaded, 0, 0, ""), SelectorMember(2, raw[0], 0, 0, "")))
        val smart = ConfigGenerator(
            ProfileProvider { id -> mapOf(1L to reloaded, 2L to raw[0], 3L to selector)[id] },
            GeneratorSettings(vpnMode = true, dnsQueryTimeout = "5s"),
            routing = RoutingInput(RoutingInput.DEFAULT.profile, RoutingInput.DEFAULT.catalog, SelectorStore { group }),
        ).build(3)
        assertTrue(smart.error.orEmpty(), smart.ok)
        val smartJson = requireNotNull(JsonInput.parseObjectOrNull(smart.coreConfig))
        assertTrue(smartJson.array("endpoints").filterIsInstance<JsonObject>().any {
            it.string("type") == "masque-client"
        })
        assertTrue(smartJson.array("outbounds").filterIsInstance<JsonObject>().any {
            it.string("type") == "trojan"
        })
    }

    @Test
    fun masqueConnectIpRejectsAnonymousAndUnverifiedProfiles() {
        val masque = MasqueClient().apply { server = "masque.example.test" }
        assertTrue(ProfileImport.parse(masque.exportJsonLink()).outbounds.isEmpty())
        masque.username = "fixture"
        masque.password = "test-password"
        masque.tls.insecure = true
        assertTrue(ProfileImport.parse(masque.exportJsonLink()).outbounds.isEmpty())
    }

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
