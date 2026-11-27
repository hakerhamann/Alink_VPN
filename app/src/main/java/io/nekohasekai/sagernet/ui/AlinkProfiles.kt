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
    private val selection = Mutex()

    fun candidates(): List<ProxyEntity> = GroupRepo.all().filterNot { it.archive }
        .flatMap { ProfileManager.members(it.id) }
        .filter { AlinkRouting.canTunnel(it.outbound) && it.type != "autoselector" }

    suspend fun prepareSelection(): Boolean = selection.withLock {
        val candidates = candidates()
        if (!DataStore.alinkAutomatic) return@withLock candidates.any { it.id == DataStore.selectedProxy }
        if (candidates.isEmpty()) return@withLock false
        val groups = candidates.map { it.groupId }.distinct()
        val row = ProfileManager.getProfile(DataStore.alinkSelector)
        val saved = row?.outbound as? AutoSelector
        val selector = saved ?: AutoSelector().apply {
            name = app.getString(R.string.alink_auto)
            passive = true
            buildLimit = 4
            expected = 2
            toleranceMs = 150
        }
        selector.testURL = DataStore.alinkGlobalProbe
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
