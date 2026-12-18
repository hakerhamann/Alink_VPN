package io.nekohasekai.sagernet.update

import android.content.Context
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.USER_AGENT
import kotlinx.coroutines.ensureActive
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

/** Background and foreground use separate staging paths. Only complete downloads become cache entries. */
internal object UpdateDownload {
    private fun backgroundDir(context: Context) = File(context.noBackupFilesDir, "update-prefetch")

    // Publish the original signed envelope last. A tap can then work offline after process death.
    private fun receipt(context: Context) = File(backgroundDir(context), "ready.json")

    fun ready(context: Context): UpdateChecker.Offer? {
        if (!DataStore.updateCheckAuto || !DataStore.alinkUpdatePrefetch ||
            UpdateChecker.endpoint() != UpdateChecker.RELEASE_MANIFEST_URL) return null
        val file = receipt(context)
        if (!file.isFile) return null
        val result = runCatching { UpdateChecker.cached(context, file.readText()) }.getOrNull()
        val offer = (result as? UpdateChecker.Result.Available)?.offer ?: return null
        val asset = offer.expected ?: return null
        return offer.takeIf {
            it.versionCode != DataStore.updateSkippedVersionCode &&
                File(file.parentFile, "${asset.sha256}.apk").length() == asset.size
        }
    }

    fun clearReady(context: Context) {
        receipt(context).delete()
        backgroundDir(context).listFiles()?.filter { it.extension == "apk" }?.forEach { it.delete() }
    }

    fun prepared(context: Context, offer: UpdateChecker.Offer): File? {
        val expected = offer.expected ?: return null
        return File(backgroundDir(context), "${expected.sha256}.apk")
            .takeIf { it.length() == expected.size && UpdateVerifier.sha256(it) == expected.sha256 }
    }

    suspend fun prepare(context: Context, offer: UpdateChecker.Offer) {
        val expected = requireNotNull(offer.expected)
        val directory = backgroundDir(context).apply { mkdirs() }
        val target = File(directory, "${expected.sha256}.apk")
        val file = prepared(context, offer) ?: fetch(context, offer, target)
        try {
            UpdateVerifier.verify(context, file, offer)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        if (offer.release.htmlUrl.startsWith(UpdateChecker.RELEASES_PAGE + "/tag/")) {
            val part = File.createTempFile("verified-", ".tmp", directory)
            try {
                part.writeText(offer.signedDocument)
                check(part.renameTo(receipt(context)))
            } finally {
                part.delete()
            }
        }
        // Reclaim old candidates once the new one was verified. The installer uses its own staged copy.
        directory.listFiles()?.filter { it != file && it.extension == "apk" }?.forEach { it.delete() }
    }

    suspend fun fetch(
        context: Context,
        offer: UpdateChecker.Offer,
        target: File,
        onCall: (Call) -> Unit = {},
        progress: (Long) -> Unit = {},
    ): File {
        val expected = requireNotNull(offer.expected)
        val asset = requireNotNull(offer.apk)
        val part = File.createTempFile("download-", ".part", target.parentFile)
        try {
            val request = Request.Builder().url(SignedManifestProvider.secureUrl(asset.url))
                .header("User-Agent", USER_AGENT).build()
            val call = UpdateChecker.httpClient(timeoutSeconds = 60).newCall(request)
            onCall(call)
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val input = response.body.byteStream()
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var reported = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        done += count
                        if (done > expected.size) throw IOException(context.getString(R.string.update_error_size))
                        output.write(buffer, 0, count)
                        val now = System.currentTimeMillis()
                        if (now - reported >= 500 || done == expected.size) {
                            reported = now
                            progress(done)
                        }
                    }
                    if (done != expected.size) throw IOException(context.getString(R.string.update_error_size))
                }
            }
            coroutineContext.ensureActive()
            if (UpdateVerifier.sha256(part) != expected.sha256) {
                throw UpdateVerifier.Rejected(context.getString(R.string.update_error_sha256))
            }
            if (!part.renameTo(target)) throw IOException("Cannot move verified update")
            return target
        } finally {
            part.delete()
        }
    }
}
