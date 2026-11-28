package io.nekohasekai.sagernet.update

import android.content.Context
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.appRequestsViaProxy
import io.nekohasekai.sagernet.ktx.newHttpClient
import okhttp3.OkHttpClient
import java.io.File

object UpdateChecker {
    const val RELEASES_PAGE = "https://github.com/hakerhamann/Alink_VPN/releases"

    class Asset(val name: String, val size: Long, val url: String, val privateGitHub: Boolean = false)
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
            .newBuilder().followRedirects(false).followSslRedirects(false).build()

    fun customEndpoint() = DataStore.alinkUpdateUrl.ifBlank { BuildConfig.ALINK_UPDATE_URL }

    @Suppress("DEPRECATION")
    fun check(context: Context, withNotes: Boolean = false): Result {
        val endpoint = customEndpoint().ifBlank { PrivateGitHubUpdates.MANIFEST_URL }
        val key = BuildConfig.ALINK_MANIFEST_PUBLIC_KEY
        if (key.isBlank()) return Result.Failed(context.getString(R.string.alink_channel_missing))
        return try {
            val manifestUrl = SignedManifestProvider.secureUrl(endpoint)
            val privateGitHub = PrivateGitHubUpdates.isManifest(manifestUrl)
            val request = if (privateGitHub) PrivateGitHubUpdates.request(context, manifestUrl).build() else null
            val manifest = SignedManifestProvider(endpoint, key, request).latest(httpClient())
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
            if (privateGitHub) require(PrivateGitHubUpdates.isAsset(url, name))
            Result.Available(Offer(
                Release(if (privateGitHub) PrivateGitHubUpdates.BROWSER_URL else endpoint, false), version, code, abi,
                Asset(name, size, url.toString(), privateGitHub), ManifestAsset(name, size, hash), null,
                if (withNotes) manifest.getString("changelog") else "",
            ))
        } catch (error: PrivateGitHubUpdates.AccessError) {
            Result.Failed(context.getString(error.resourceId))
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
