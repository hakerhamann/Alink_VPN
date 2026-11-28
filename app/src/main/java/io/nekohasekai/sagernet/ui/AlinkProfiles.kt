package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.R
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
        val protocol = DataStore.alinkProtocol
        val eligible = if (protocol.isEmpty()) candidates else candidates.filter { it.type == protocol }
        if (eligible.isEmpty()) return@withLock false
        val groups = eligible.map { it.groupId }.distinct()
        val row = ProfileManager.getProfile(DataStore.alinkSelector)
        val saved = row?.outbound as? AutoSelector
        val selector = saved ?: AutoSelector()
        if (selector.testURL != PROBE_URL) {
            if (saved != null) groups.forEach {
                ProfileManager.clearGroupTestResults(it, listOf(ProfileManager.ResultKind.LATENCY))
            }
            selector.pool.clear()
            selector.poolRankedAt = 0
        }
        selector.name = app.getString(R.string.alink_auto_route)
        selector.testURL = PROBE_URL
        selector.connectivityURL = ""
        selector.passive = true
        val recovery = DataStore.alinkRecover
        selector.buildLimit = if (recovery) 6 else 1
        selector.expected = if (recovery) 2 else 1
        if (selector.protocolFilter != protocol) {
            selector.protocolFilter = protocol
            selector.pool.clear()
            selector.poolRankedAt = 0
        }
        selector.toleranceMs = 70
        selector.strategy = AutoSelector.STRATEGY_LATENCY
        selector.pinnedID = -1
        selector.balance = false
        selector.countryFilter = ""
        selector.nameFilter = ""
        if (selector.gids != groups) {
            selector.gids = groups.toMutableList()
            selector.poolRankedAt = 0
        }
        val id = if (row != null && saved != null) {
            val previous = row.outboundJson
            row.putOutbound(selector)
            if (row.outboundJson != previous) ProfileManager.updateProfile(row)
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
}
