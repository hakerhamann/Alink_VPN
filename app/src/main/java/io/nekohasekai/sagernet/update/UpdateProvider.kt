package io.nekohasekai.sagernet.update

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

internal interface UpdateProvider {
    fun latest(client: OkHttpClient): JSONObject
}

internal class SignedManifestProvider(
    url: String,
    private val publicKey: String,
    private val privateRequest: Request? = null,
) : UpdateProvider {
    private val endpoint = secureUrl(url)

    override fun latest(client: OkHttpClient): JSONObject {
        val request = privateRequest ?: Request.Builder().url(endpoint).header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            if (privateRequest != null) PrivateGitHubUpdates.requireAccess(response.code)
            require(response.isSuccessful) { "HTTPS ${response.code}" }
            val body = requireNotNull(response.body)
            val source = body.source()
            require(!source.request(MAX_BYTES + 1)) { "Update manifest is too large" }
            return verify(source.readUtf8(), publicKey)
        }
    }

    companion object {
        private const val MAX_BYTES = 256 * 1024L

        fun secureUrl(url: String): HttpUrl = url.toHttpUrl().also {
            require(it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.fragment == null)
        }

        fun verify(document: String, publicKey: String): JSONObject {
            val envelope = JSONObject(document)
            val decoder = Base64.getDecoder()
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decoder.decode(publicKey)))
            val payload = decoder.decode(envelope.getString("payload"))
            val signature = Signature.getInstance("SHA256withECDSA")
            signature.initVerify(key)
            signature.update(payload)
            require(signature.verify(decoder.decode(envelope.getString("signature")))) { "Invalid update manifest signature" }
            return JSONObject(payload.toString(Charsets.UTF_8))
        }
    }
}
