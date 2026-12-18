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

    fun categories(profiles: List<ProxyEntity>) =
        ServerGroups(DataStore.alinkGlobalIp, DataStore.alinkGroupOverrides, profiles)

    private fun scope() = ServerGroup.from(DataStore.alinkServerGroup)

    suspend fun prepareSelection(): Boolean = selection.withLock {
        val candidates = candidates()
        if (!DataStore.alinkAutomatic) return@withLock candidates.any { it.id == DataStore.selectedProxy }
        prepareAutomatic(candidates, scope())
    }

    suspend fun selectRoute(id: Long?, group: ServerGroup?): Long? = selection.withLock {
        val candidates = candidates()
        if (id != null) {
            if (candidates.none { it.id == id }) return@withLock null
            DataStore.selectedProxy = id
        } else {
            if (candidates.isEmpty()) return@withLock null
            if (!prepareAutomatic(candidates, group)) return@withLock null
        }
        DataStore.alinkServerGroup = group?.name.orEmpty()
        DataStore.alinkAutomatic = id == null
        DataStore.selectedProxy
    }

    private suspend fun prepareAutomatic(candidates: List<ProxyEntity>, group: ServerGroup?): Boolean {
        val allowed = group?.let { categories(candidates).members(it) }
        if (allowed?.isEmpty() == true) return false
        val groups = candidates.map { it.groupId }.distinct()
        if (groups.isEmpty()) return false
        val row = ProfileManager.getProfile(DataStore.alinkSelector)
        val saved = row?.outbound as? AutoSelector
        val selector = saved ?: AutoSelector()
        configure(selector, groups, allowed, saved != null)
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
        return true
    }

    /** Boot, package replacement and Android Always-on can start the saved profile before the UI runs. */
    suspend fun refreshManagedSelector(profile: ProxyEntity) {
        if (profile.id != DataStore.alinkSelector || profile.outbound !is AutoSelector) return
        AutoSelectorProfiles.writes.withLock {
            val row = ProfileManager.getProfile(profile.id) ?: return
            val selector = row.outbound as? AutoSelector ?: return
            val profiles = candidates()
            val allowed = scope()?.let { categories(profiles).members(it) }
            configure(selector, profiles.map { it.groupId }.distinct(), allowed, true)
            val previous = row.outboundJson
            row.putOutbound(selector)
            if (row.outboundJson != previous) ProfileManager.updateOutbound(row)
            profile.putOutbound(selector)
        }
    }

    private fun configure(selector: AutoSelector, groups: List<Long>, allowed: Set<Long>?, saved: Boolean) {
        val testUrl = PROBE_URL
        if (selector.testURL != testUrl && saved) groups.forEach {
            ProfileManager.clearGroupTestResults(it, listOf(ProfileManager.ResultKind.LATENCY))
        }
        val preferred = DataStore.alinkAutoPreferredGroup
        val tiers = if (preferred > 0 && preferred in groups) listOf(AutoSelector.Tier(preferred)) else emptyList()
        if (selector.testURL != testUrl || selector.protocolFilter.isNotEmpty() || selector.allowedMembers != allowed ||
            selector.nameFilter.isNotEmpty() || selector.tiers != tiers || selector.gids != groups) {
            selector.pool.clear()
            selector.poolRankedAt = 0
        }
        val policy = AlinkAutoPolicy.fromStored(DataStore.alinkAutoPolicy)
        val recovery = DataStore.alinkRecover
        selector.name = app.getString(R.string.alink_auto_route)
        selector.testURL = testUrl
        selector.connectivityURL = ""
        selector.allowedMembers = allowed
        selector.passive = DataStore.alinkAutoPassive
        selector.buildLimit = if (recovery) DataStore.alinkAutoPoolSize.coerceIn(2, 32) else 1
        selector.expected = if (recovery) DataStore.alinkAutoReadySize.coerceIn(1, selector.buildLimit) else 1
        selector.protocolFilter = ""
        selector.intervalSec = DataStore.alinkAutoInterval.takeIf { it >= 10 } ?: policy.intervalSec
        selector.toleranceMs = DataStore.alinkAutoTolerance.takeIf { it >= 10 } ?: policy.toleranceMs
        selector.maxRTTms = DataStore.alinkAutoMaxRtt.coerceAtLeast(0)
        selector.interruptOnSwitch = DataStore.alinkAutoInterrupt
        selector.strategy = if (tiers.isEmpty()) AutoSelector.STRATEGY_LATENCY else AutoSelector.STRATEGY_PRIORITY
        selector.tiers = tiers.toMutableList()
        selector.pinnedID = -1
        val balance = DataStore.alinkAutoBalance
        selector.balance = recovery && balance in setOf("rotate", "connection")
        selector.balanceMode = if (balance == "connection") "connection" else "rotate"
        selector.countryFilter = ""
        selector.nameFilter = ""
        selector.gids = groups.toMutableList()
    }
}
