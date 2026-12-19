package io.nekohasekai.sagernet.alink

import android.view.View
import android.widget.LinearLayout
import com.google.android.material.progressindicator.LinearProgressIndicator
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.ui.profiles.SubscriptionInfoCard

internal fun ZenSurface.subscriptionCard(
    source: ProxyGroup,
    profiles: List<ProxyEntity>,
    busy: Boolean,
    failed: Boolean,
    refresh: () -> Unit,
    manage: () -> Unit,
    details: () -> Unit,
) = cardContainer().apply {
    val info = source.subInfo
    val error = failed && !busy
    val status = when {
        busy -> context.getString(R.string.alink_source_updating)
        error -> context.getString(R.string.alink_source_failed)
        source.subLastUpdate > 0L -> context.getString(
            R.string.grp_last_update, SubscriptionInfoCard.displayTime(source.subLastUpdate),
        )
        else -> ""
    }
    add(row().apply {
        addView(column().apply {
            minimumHeight = dp(48)
            gravity = android.view.Gravity.CENTER_VERTICAL
            add(label(source.displayName()))
            if (status.isNotEmpty()) add(text(status, 12, if (error) ZenPalette.accentDark else ZenPalette.secondary), 4)
            if (!busy) setOnClickListener { manage() }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        addView(iconButton(AlinkIcon.REFRESH, context.getString(R.string.alink_source_refresh, source.displayName()), refresh).apply {
            isEnabled = !busy
            alpha = if (busy) 0.45f else 1f
        })
    })
    if (info.valid && (info.hasQuota || info.expire > 0)) {
        add(column().apply {
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = box(ZenPalette.raised, 10)
            if (info.hasQuota) {
                add(text(context.getString(R.string.subinfo_label_traffic), 12, ZenPalette.secondary))
                add(text(SubscriptionInfoCard.quotaText(context, info), 16, strong = true), 3)
                if (info.total > 0) {
                    add(LinearProgressIndicator(context).apply {
                        max = 1000
                        setIndicatorColor(ZenPalette.accent)
                        trackColor = ZenPalette.edge
                        trackCornerRadius = dp(3)
                        progress = (info.percentUsed.coerceIn(0.0, 100.0) * 10).toInt()
                    }, 8, 6)
                    add(text(context.getString(R.string.alink_source_remaining,
                        SubscriptionInfoCard.quotaSize(info.remaining)), 12, ZenPalette.secondary), 5)
                }
            }
            if (info.expire > 0) {
                if (info.hasQuota) add(View(context).apply { setBackgroundColor(ZenPalette.edge) }, 10, 1)
                add(text(context.getString(R.string.subinfo_expires, SubscriptionInfoCard.displayTime(info.expire)),
                    13, strong = true), if (info.hasQuota) 10 else 0)
                val color = if (info.expire <= System.currentTimeMillis() / 1000) ZenPalette.accentDark else ZenPalette.success
                add(text(SubscriptionInfoCard.expiryText(context, info.expire), 12, color), 3)
            }
        }, 12)
    }
    val count = profiles.size
    val types = profiles.groupingBy { it.displayType() }.eachCount().toSortedMap()
    add(row().apply {
        minimumHeight = dp(48)
        addView(column().apply {
            add(text(resources.getQuantityString(R.plurals.liquid_profiles, count, count), 14, strong = true))
            if (count > 0) add(text(types.entries.joinToString("   ·   ") { "${it.key} × ${it.value}" },
                13, ZenPalette.secondary), 4)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (count > 0) {
            addView(icon(AlinkIcon.CHEVRON, ZenPalette.accent), LinearLayout.LayoutParams(dp(20), dp(20)))
            background = ripple(box(android.graphics.Color.TRANSPARENT, 8))
            setOnClickListener { details() }
        }
    }, 10)
}
