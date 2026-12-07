package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorProfiles
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupRepo
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.route.AlinkRouting
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object AlinkProfiles {
    const val PROBE_URL = "https://www.gstatic.com/generate_204"
    private val selection = Mutex()

    fun candidates(): List<ProxyEntity> = GroupRepo.all().filterNot { it.archive }
        .flatMap { ProfileManager.members(it.id) }
        .filter { AlinkRouting.canTunnel(it.outbound) && it.type != "autoselector" }

    suspend fun prepareSelection(): Boolean = selection.withLock {
        val candidates = candidates()
        if (!DataStore.alinkAutomatic) return@withLock candidates.any { it.id == DataStore.selectedProxy }
        val groups = candidates.map { it.groupId }.distinct()
        if (groups.isEmpty()) return@withLock false
        val row = ProfileManager.getProfile(DataStore.alinkSelector)
        val saved = row?.outbound as? AutoSelector
        val selector = saved ?: AutoSelector()
        configure(selector, groups, saved != null)
        val id = if (row != null && saved != null) {
            val previous = row.outboundJson
            row.putOutbound(selector)
            if (row.outboundJson != previous) ProfileManager.updateOutbound(row)
            row.id
        } else {
            GroupRepo.all().firstOrNull { !it.isSubscription && !it.archive }?.let {
                ProfileManager.addProfile(selector, it.id).id
            } ?: ProfileManager.addProfile(selector, GroupRepo.add(
                io.nekohasekai.sagernet.database.ProxyGroup(name = app.getString(R.string.alink_manual))
            ).id).id
        }
        DataStore.alinkSelector = id
        DataStore.selectedProxy = id
        true
    }

    /** Boot, package replacement and Android Always-on can start the saved profile before the UI runs. */
    suspend fun refreshManagedSelector(profile: ProxyEntity) {
        if (profile.id != DataStore.alinkSelector || profile.outbound !is AutoSelector) return
        AutoSelectorProfiles.writes.withLock {
            val row = ProfileManager.getProfile(profile.id) ?: return
            val selector = row.outbound as? AutoSelector ?: return
            val groups = candidates().map { it.groupId }.distinct()
            configure(selector, groups, true)
            val previous = row.outboundJson
            row.putOutbound(selector)
            if (row.outboundJson != previous) ProfileManager.updateOutbound(row)
            profile.putOutbound(selector)
        }
    }

    private fun configure(selector: AutoSelector, groups: List<Long>, saved: Boolean) {
        if (selector.testURL != PROBE_URL && saved) groups.forEach {
            ProfileManager.clearGroupTestResults(it, listOf(ProfileManager.ResultKind.LATENCY))
        }
        val preferred = DataStore.alinkAutoPreferredGroup
        val tiers = if (preferred > 0 && preferred in groups) listOf(AutoSelector.Tier(preferred)) else emptyList()
        if (selector.testURL != PROBE_URL || selector.protocolFilter.isNotEmpty() ||
            selector.tiers != tiers || selector.gids != groups) {
            selector.pool.clear()
            selector.poolRankedAt = 0
        }
        val policy = AlinkAutoPolicy.fromStored(DataStore.alinkAutoPolicy)
        val recovery = DataStore.alinkRecover
        selector.name = app.getString(R.string.alink_auto_route)
        selector.testURL = PROBE_URL
        selector.connectivityURL = ""
        selector.passive = DataStore.alinkAutoPassive
        selector.buildLimit = if (recovery) 6 else 1
        selector.expected = if (recovery) 2 else 1
        selector.protocolFilter = ""
        selector.intervalSec = policy.intervalSec
        selector.toleranceMs = policy.toleranceMs
        selector.strategy = if (tiers.isEmpty()) AutoSelector.STRATEGY_LATENCY else AutoSelector.STRATEGY_PRIORITY
        selector.tiers = tiers.toMutableList()
        selector.pinnedID = -1
        selector.balance = false
        selector.countryFilter = ""
        selector.nameFilter = ""
        selector.gids = groups.toMutableList()
    }
}
