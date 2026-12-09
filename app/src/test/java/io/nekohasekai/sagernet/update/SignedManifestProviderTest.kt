package io.nekohasekai.sagernet.update

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class SignedManifestProviderTest {
    @Test
    fun acceptsOnlyTheSignedBytesAndTrustedKey() {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val trusted = generator.generateKeyPair()
        val other = generator.generateKeyPair()
        val payload = """{"versionCode":2000}""".toByteArray()
        val signature = Signature.getInstance("SHA256withECDSA").apply {
            initSign(trusted.private)
            update(payload)
        }.sign()
        val b64 = Base64.getEncoder()
        val envelope = JSONObject().put("payload", b64.encodeToString(payload))
            .put("signature", b64.encodeToString(signature))
        val trustedPin = b64.encodeToString(trusted.public.encoded)

        assertEquals(2000, SignedManifestProvider.verify(envelope.toString(), trustedPin).getInt("versionCode"))
        assertThrows(IllegalArgumentException::class.java) {
            SignedManifestProvider.verify(envelope.toString(), b64.encodeToString(other.public.encoded))
        }
        envelope.put("payload", b64.encodeToString("""{"versionCode":2001}""".toByteArray()))
        assertThrows(IllegalArgumentException::class.java) {
            SignedManifestProvider.verify(envelope.toString(), trustedPin)
        }
    }

    @Test
    fun rejectsCleartextUrlsAndUrlCredentials() {
        assertThrows(IllegalArgumentException::class.java) { SignedManifestProvider.secureUrl("http://example.test/manifest") }
        assertThrows(IllegalArgumentException::class.java) { SignedManifestProvider.secureUrl("https://secret@example.test/manifest") }
    }

    @Test
    fun migratesOnlyBuiltInChannelsToReleases() {
        val pages = "https://hakerhamann.github.io/Alink_VPN/alink-update.json"
        val api = "https://api.github.com/repos/hakerhamann/Alink_VPN/contents/alink-update.json"
        val stock = listOf("", pages, "$api?ref=ota%2Fstable", "$api?ref=ota/stable")
        stock.forEach { assertEquals(UpdateChecker.RELEASE_MANIFEST_URL, UpdateChecker.manifestEndpoint(it)) }
        val custom = listOf(
            "https://example.test/updates/alink-update.json",
            "$pages?track=beta",
            "$api?ref=main",
            "$api?ref=ota%2Fstable&custom=1",
        )
        custom.forEach { assertEquals(it, UpdateChecker.manifestEndpoint(it)) }
    }
}
