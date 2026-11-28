package io.nekohasekai.sagernet.update

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.util.AtomicFile
import io.nekohasekai.sagernet.R
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The GitHub Contents API accepts a repo-scoped, read-only credential for raw private files. */
internal object PrivateGitHubUpdates {
    private const val API_PATH = "/repos/hakerhamann/Alink_VPN/contents/"
    const val MANIFEST_URL = "https://api.github.com${API_PATH}alink-update.json?ref=ota%2Fstable"
    const val BROWSER_URL = "https://github.com/hakerhamann/Alink_VPN/tree/ota/stable"
    const val TOKEN_SETTINGS = "https://github.com/settings/personal-access-tokens/new"
    private val apkName = Regex("ALink-VPN-v[0-9]+[.][0-9]+[.][0-9]+-(arm64-v8a|armeabi-v7a|x86_64)[.]apk")
    private val commitSha = Regex("[0-9a-f]{40}")
    val tokenFormat = Regex("github_pat_[A-Za-z0-9_]{30,244}")

    fun isManifest(url: HttpUrl) = url == MANIFEST_URL.toHttpUrl()

    fun isAsset(url: HttpUrl, filename: String): Boolean =
        url.isHttps && url.host == "api.github.com" && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() && url.fragment == null &&
            apkName.matches(filename) && url.encodedPath == "$API_PATH$filename" &&
            url.querySize == 1 && url.queryParameter("ref")?.let(commitSha::matches) == true

    fun request(context: Context, url: HttpUrl, assetName: String? = null): Request.Builder {
        require(if (assetName == null) isManifest(url) else isAsset(url, assetName))
        val token = try {
            readToken(context)
        } catch (_: Exception) {
            throw AccessError(R.string.alink_github_credential_unreadable)
        } ?: throw AccessError(R.string.alink_github_credential_missing)
        return Request.Builder().url(url)
            .header("Accept", "application/vnd.github.raw+json")
            .header("Authorization", "Bearer $token")
    }

    fun requireAccess(code: Int) {
        if (code == 401 || code == 403 || code == 404) throw AccessError(R.string.alink_github_access_denied)
    }

    class AccessError(val resourceId: Int) : IOException()

    private const val KEY_ALIAS = "alink.private-github-updates.v1"
    private const val NONCE_SIZE = 12
    private fun tokenFile(context: Context) = AtomicFile(File(context.noBackupFilesDir, "github-update-credential"))
    fun isConfigured(context: Context): Boolean = tokenFile(context).baseFile.exists()
    fun remove(context: Context) = tokenFile(context).delete()

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun readToken(context: Context): String? {
        val file = tokenFile(context)
        if (!file.baseFile.exists()) return null
        val bytes = file.readFully()
        require(bytes.size in (NONCE_SIZE + 16)..(NONCE_SIZE + 16 + 255))
        val key = keyStore().getKey(KEY_ALIAS, null) as? SecretKey ?: error("Credential key unavailable")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, NONCE_SIZE))
        val plain = cipher.doFinal(bytes, NONCE_SIZE, bytes.size - NONCE_SIZE)
        return try {
            plain.toString(Charsets.US_ASCII).also { require(tokenFormat.matches(it)) }
        } finally {
            plain.fill(0)
        }
    }

    @Synchronized
    fun save(context: Context, token: String) {
        require(tokenFormat.matches(token))
        val key = keyStore().getKey(KEY_ALIAS, null) as? SecretKey ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
                generateKey()
            }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        check(cipher.iv.size == NONCE_SIZE)
        val plain = token.toByteArray(Charsets.US_ASCII)
        val sealed = try { cipher.doFinal(plain) } finally { plain.fill(0) }
        val file = tokenFile(context)
        val output = file.startWrite()
        try {
            output.write(cipher.iv)
            output.write(sealed)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }
}
