package io.nekohasekai.sagernet.update

import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    fun githubCredentialIsScopedToTheChannelAndImmutableApk() {
        val base = "https://api.github.com/repos/hakerhamann/Alink_VPN/contents/"
        val apk = "ALink-VPN-v0.5.0-arm64-v8a.apk"
        val ref = "a".repeat(40)
        fun allowed(url: String) = PrivateGitHubUpdates.isAsset(url.toHttpUrl(), apk)
        assertTrue(PrivateGitHubUpdates.isManifest(PrivateGitHubUpdates.MANIFEST_URL.toHttpUrl()))
        assertTrue(allowed("$base$apk?ref=$ref"))
        assertFalse(allowed("$base$apk?ref=main"))
        assertFalse(allowed("$base$apk?ref=$ref&ref=main"))
        assertFalse(allowed("$base$apk?ref=$ref#fragment"))
        assertFalse(allowed("$base$apk?ref=$ref".replace("api.github.com", "other.example")))
        assertFalse(allowed("$base$apk?ref=$ref".replace("Alink_VPN", "OtherRepo")))
    }
}
