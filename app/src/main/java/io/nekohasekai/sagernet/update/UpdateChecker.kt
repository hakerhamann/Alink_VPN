package io.nekohasekai.sagernet.update

import android.content.Context
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.appRequestsViaProxy
import io.nekohasekai.sagernet.ktx.newHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.File

object UpdateChecker {
    const val RELEASES_PAGE = "https://github.com/hakerhamann/Alink_VPN/releases"

    internal const val RELEASE_MANIFEST_URL = "$RELEASES_PAGE/latest/download/alink-update.json"
    private const val PAGES_MANIFEST_URL = "https://hakerhamann.github.io/Alink_VPN/alink-update.json"
    private const val CONTENTS_MANIFEST_URL = "https://api.github.com/repos/hakerhamann/Alink_VPN/contents/alink-update.json"

    class Asset(val name: String, val size: Long, val url: String)
    class Release(val htmlUrl: String, val prerelease: Boolean)
    class ManifestAsset(val name: String, val size: Long, val sha256: String)

    class Offer(
        val release: Release,
        val versionName: String,
        val versionCode: Long,
        val abi: String?,
        val apk: Asset?,
        val expected: ManifestAsset?,
        val browserReason: String?,
        val notes: String,
        internal val signedDocument: String = "",
    ) {
        val installable get() = apk != null && expected != null && browserReason == null
    }

    sealed class Result {
        object UpToDate : Result()
        class Available(val offer: Offer) : Result()
        class Failed(val message: String) : Result()
    }

    fun httpClient(timeoutSeconds: Long = 30): OkHttpClient =
        newHttpClient(viaProxy = appRequestsViaProxy(), timeoutSeconds = timeoutSeconds)
            .newBuilder().followRedirects(true).followSslRedirects(false).build()

    internal fun manifestEndpoint(configured: String): String {
        if (configured.isBlank()) return RELEASE_MANIFEST_URL
        val url = configured.toHttpUrlOrNull() ?: return configured
        val contents = url.querySize == 1 && url.queryParameter("ref") == "ota/stable" &&
            url.newBuilder().query(null).build().toString() == CONTENTS_MANIFEST_URL
        return if (url.toString() == PAGES_MANIFEST_URL || contents) RELEASE_MANIFEST_URL else configured
    }

    internal fun releaseAssetUrl(version: String, name: String) = "$RELEASES_PAGE/download/v$version/$name"

    internal fun endpoint(): String {
        val configured = DataStore.alinkUpdateUrl.ifBlank { BuildConfig.ALINK_UPDATE_URL }
        return manifestEndpoint(configured)
    }

    fun check(context: Context, withNotes: Boolean = false): Result =
        checkEndpoint(context, endpoint(), withNotes, null)

    internal fun cached(context: Context, document: String) = checkEndpoint(context, endpoint(), true, document)

    @Suppress("DEPRECATION")
    private fun checkEndpoint(context: Context, endpoint: String, withNotes: Boolean, cached: String?): Result {
        val key = BuildConfig.ALINK_MANIFEST_PUBLIC_KEY
        if (key.isBlank()) return Result.Failed(context.getString(R.string.alink_channel_missing))
        return try {
            val builtInChannel = endpoint == RELEASE_MANIFEST_URL
            val document = cached ?: SignedManifestProvider(endpoint, key).document(httpClient())
            val manifest = SignedManifestProvider.verify(document, key)
            require(manifest.getInt("schema") == 1 && manifest.getString("packageName") == context.packageName)
            val code = manifest.getLong("versionCode")
            val installed = PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0))
            if (code <= installed) return Result.UpToDate
            require(code <= Int.MAX_VALUE)
            val minSdk = manifest.getInt("minSdk")
            if (minSdk !in 26..Build.VERSION.SDK_INT) return Result.Failed(context.getString(R.string.alink_update_incompatible))
            val assets = manifest.getJSONObject("assets")
            val abi = installedAbi(context) ?: Build.SUPPORTED_ABIS.firstOrNull(assets::has)
            if (abi == null || !assets.has(abi)) return Result.Failed(context.getString(R.string.alink_update_incompatible))
            val asset = assets.getJSONObject(abi)
            val name = asset.getString("name")
            val hash = asset.getString("sha256")
            val size = asset.getLong("size")
            val url = SignedManifestProvider.secureUrl(asset.getString("url"))
            val version = manifest.getString("versionName")
            require(version.isNotBlank() && version.length <= 64)
            require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}[.]apk")))
            require(hash.matches(Regex("[0-9a-f]{64}")) && size in 1..250_000_000)
            if (builtInChannel) require(
                version.matches(Regex("[0-9]+[.][0-9]+[.][0-9]+")) && url.toString() == releaseAssetUrl(version, name)
            )
            Result.Available(Offer(
                Release(if (builtInChannel) "$RELEASES_PAGE/tag/v$version" else endpoint, false), version, code, abi,
                Asset(name, size, url.toString()), ManifestAsset(name, size, hash), null,
                if (withNotes) manifest.optString("changelog") else "", document,
            ))
        } catch (_: Exception) {
            Result.Failed(context.getString(R.string.alink_update_check_failed))
        }
    }

    fun installedAbi(context: Context): String? {
        val directory = context.applicationInfo.nativeLibraryDir ?: return null
        return when (File(directory).name) {
            "arm64" -> "arm64-v8a"
            "arm" -> "armeabi-v7a"
            "x86_64" -> "x86_64"
            else -> null
        }
    }
}
