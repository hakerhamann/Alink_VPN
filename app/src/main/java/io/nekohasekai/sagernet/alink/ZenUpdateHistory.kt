package io.nekohasekai.sagernet.alink

import android.widget.LinearLayout
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.R
import java.text.DateFormat
import java.time.Instant
import java.util.Date

/** Public stable Releases, newest first. Available offline even with a custom update channel. */
internal object ZenUpdateHistory {
    data class Release(val version: String, val published: String, val description: Int)

    val releases = listOf(
        Release("0.10.24", "2026-12-21T21:24:08Z", R.string.updates_v24),
        Release("0.10.23", "2026-12-21T14:43:47Z", R.string.updates_v23),
        Release("0.10.22", "2026-12-21T01:23:40Z", R.string.updates_v22),
        Release("0.10.21", "2026-12-20T01:37:47Z", R.string.updates_v21),
        Release("0.10.20", "2026-12-19T09:52:59Z", R.string.updates_v20),
        Release("0.10.19", "2026-12-18T15:42:54Z", R.string.updates_v19),
        Release("0.10.18", "2026-12-11T06:08:49Z", R.string.updates_v18),
        Release("0.10.17", "2026-12-09T11:47:47Z", R.string.updates_v17),
        Release("0.10.16", "2026-12-09T10:49:25Z", R.string.updates_v16),
        Release("0.10.15", "2026-12-07T14:20:46Z", R.string.updates_v15),
        Release("0.10.14", "2026-12-07T13:08:58Z", R.string.updates_v14),
        Release("0.10.13", "2026-12-06T17:02:24Z", R.string.updates_v13),
        Release("0.10.12", "2026-12-06T16:51:04Z", R.string.updates_v12),
    )

    fun draw(ui: ZenSurface, body: LinearLayout) = with(ui) {
        val ctx = body.context
        val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        fun entry(version: String, date: Date, notes: Int, installed: Boolean = false) {
            body.add(cardContainer().apply {
                add(text("ALink VPN $version", 16, if (installed) ZenPalette.success else ZenPalette.ink, true))
                val stamp = if (installed) R.string.updates_installed else R.string.updates_published
                add(text(ctx.getString(stamp, format.format(date)), 12, ZenPalette.secondary), 4)
                add(text(ctx.getString(notes), 13), 9)
            }, 10)
        }
        body.add(label(ctx.getString(R.string.updates_log)), 20)
        val installed = ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime
        entry(BuildConfig.VERSION_NAME, Date(installed), R.string.updates_v25, installed = true)
        releases.forEach { entry(it.version, Date.from(Instant.parse(it.published)), it.description) }
    }
}
