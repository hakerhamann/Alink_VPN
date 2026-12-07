package io.nekohasekai.sagernet.ui

import android.os.Bundle
import android.os.SystemClock
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorClient
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorStatus
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.LayoutAlinkHomeBinding
import io.nekohasekai.sagernet.ktx.HttpGetOptions
import io.nekohasekai.sagernet.ktx.httpGet
import io.nekohasekai.sagernet.widget.bars
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class AlinkHomeFragment : ToolbarFragment(R.layout.layout_alink_home) {
    private var binding: LayoutAlinkHomeBinding? = null
    private var health: AlinkHealth.Result? = null
    private var healthJob: Job? = null
    private var activeKey: Pair<String?, Long>? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val controls = LayoutAlinkHomeBinding.bind(view)
        binding = controls
        val main = requireActivity() as MainActivity
        val padding = view.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            v.updatePadding(top = padding + insets.bars().top)
            insets
        }
        controls.power.setOnClickListener { main.toggleService() }
        controls.mode.setOnClickListener { selectMode() }
        controls.mode.setOnLongClickListener { excludeFromAutomatic(); true }
        controls.importProfile.setOnClickListener { AlinkImportDialog.show(main) }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { AutoSelectorClient.status.collect { refresh() } }
                launch {
                    while (true) {
                        refresh()
                        delay(1000)
                    }
                }
            }
        }
        refresh()
    }

    override fun onStop() {
        super.onStop()
        resetHealth()
    }

    override fun onDestroyView() {
        resetHealth()
        binding = null
        super.onDestroyView()
    }

    internal fun refresh() {
        val controls = binding ?: return
        val main = activity as? MainActivity ?: return
        val service = DataStore.serviceState
        val automatic = DataStore.alinkAutomatic
        val selector = AutoSelectorClient.status.value
        val activeName = selector.selectedName.ifBlank { main.alinkProfileName.orEmpty() }
        val hasActive = service.connected && (!automatic || selector.selectedId > 0)
        val key = if (hasActive && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            activeName to selector.lastSwitchMs
        } else null
        if (activeKey != key) {
            resetHealth()
            activeKey = key
            if (key != null) {
                healthJob = viewLifecycleOwner.lifecycleScope.launch {
                    while (true) {
                        health = AlinkHealth.check()
                        refresh()
                        delay(60_000)
                    }
                }
            }
        }

        val lastHealth = health
        controls.status.setText(when {
            service == BaseService.State.Stopping -> R.string.alink_stopping
            selector.phase == AutoSelectorStatus.PHASE_MEASURING -> R.string.alink_searching
            automatic && selector.exhaustedSinceMs > 0 && selector.selectedId <= 0 -> R.string.alink_no_servers
            hasActive && lastHealth != null && lastHealth.ru.ok && lastHealth.global.ok -> R.string.alink_connected
            hasActive && lastHealth != null -> R.string.alink_limited
            hasActive && selector.lastSwitchMs > 0 &&
                System.currentTimeMillis() - selector.lastSwitchMs < 3000 -> R.string.alink_switching
            hasActive -> R.string.alink_verifying
            service.started -> if (automatic) R.string.alink_searching else R.string.alink_connecting
            DataStore.serviceError.isNotBlank() -> R.string.alink_error
            else -> R.string.alink_disconnected
        })
        controls.power.isActivated = hasActive && lastHealth?.let { it.ru.ok && it.global.ok } == true
        controls.power.isEnabled = service != BaseService.State.Stopping
        controls.power.contentDescription = getString(if (service.canStop) R.string.alink_stop else R.string.alink_start)
        controls.profileName.text = activeName.takeIf { hasActive && it.isNotBlank() } ?: getString(R.string.alink_server_none)
        controls.mode.setText(if (automatic) R.string.alink_auto else R.string.alink_manual)
        controls.mode.isEnabled = !service.started && service != BaseService.State.Stopping
        controls.latency.text = lastHealth?.let { report ->
            listOf(report.ru, report.global).filter { it.ok }.maxOfOrNull { it.millis }
        }?.let { getString(R.string.alink_latency_value, it) } ?: getString(R.string.alink_unknown)
        controls.duration.text = if (hasActive) DateUtils.formatElapsedTime(
            (SystemClock.elapsedRealtime() - DataStore.alinkConnectedSince).coerceAtLeast(0) / 1000
        ) else getString(R.string.alink_unknown)
        controls.received.text = Formatter.formatFileSize(requireContext(), main.alinkTraffic.rxTotal)
        controls.sent.text = Formatter.formatFileSize(requireContext(), main.alinkTraffic.txTotal)
        controls.ruValue.setText(lastHealth?.ru?.display ?: R.string.alink_unknown)
        controls.globalValue.setText(lastHealth?.global?.display ?: R.string.alink_unknown)
    }

    private fun resetHealth() {
        healthJob?.cancel()
        healthJob = null
        activeKey = null
        health = null
    }

    private fun excludeFromAutomatic() {
        val context = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val candidates = withContext(Dispatchers.IO) { AlinkProfiles.candidates() }
            val store = DataStore.configurationStore
            val excluded = store.getStringList("alink_excluded", emptyList()).toSet()
            val chosen = candidates.map { it.id.toString() in excluded }.toBooleanArray()
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.alink_exclusions)
                .setMultiChoiceItems(candidates.map { it.displayName() }.toTypedArray(), chosen) { _, index, checked ->
                    chosen[index] = checked
                }
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val ids = candidates.filterIndexed { index, _ -> chosen[index] }.map { it.id.toString() }
                    store.putStringList("alink_excluded", ids)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun selectMode() {
        val context = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val candidates = withContext(Dispatchers.IO) { AlinkProfiles.candidates() }
            val profileLabels = candidates.map { it.displayName() }
            val labels = listOf(getString(R.string.alink_auto)) + profileLabels
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.alink_choose_mode)
                .setItems(labels.toTypedArray()) { _, position ->
                    DataStore.alinkAutomatic = position == 0
                    if (position > 0) DataStore.selectedProxy = candidates[position - 1].id
                    refresh()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }
}

internal object AlinkHealth {
    data class Probe(val ok: Boolean, val millis: Long, val country: String? = null, val exitIp: String? = null) {
        val display: Int get() = if (ok) R.string.alink_available else R.string.alink_unavailable
    }

    data class Result(val ru: Probe, val global: Probe)

    suspend fun check(): Result = coroutineScope {
        val ru = async { checkDirection(global = false) }
        val global = async { checkDirection(global = true) }
        Result(ru.await(), global.await())
    }

    suspend fun checkDirection(global: Boolean): Probe = withContext(Dispatchers.IO) {
        if (global) probe(DataStore.alinkGlobalProbe, DataStore.alinkGlobalIp, trace = true)
        else probe(DataStore.alinkRuProbe, DataStore.alinkRuIp, trace = false)
    }

    private fun probe(url: String, expected: String, trace: Boolean): Probe {
        val start = SystemClock.elapsedRealtime()
        val endpoint = url.toHttpUrlOrNull()
            ?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
            ?: return Probe(ok = false, millis = 0)
        val response = httpGet(endpoint.toString(), HttpGetOptions(useProxy = true, maxBytes = 4096, allowRedirects = false))
        val body = if (response.ok) response.data.toString(Charsets.UTF_8) else ""
        val matchedIp = ipv4(body, trace)?.takeIf { it == expected }
        return Probe(matchedIp != null, SystemClock.elapsedRealtime() - start,
            if (matchedIp != null && trace) traceCountry(body) else null, matchedIp)
    }

    fun traceCountry(body: String): String? =
        body.lineSequence().singleOrNull { it.startsWith("loc=") }?.substringAfter('=')?.trim()
            ?.takeIf { it.length == 2 && it.all { letter -> letter in 'A'..'Z' } && it in countryCodes }

    private val countryCodes = java.util.Locale.getISOCountries().toSet()

    fun ipv4(body: String, trace: Boolean): String? {
        val candidate = if (trace) body.lineSequence().singleOrNull { it.startsWith("ip=") }?.substring(3)
            else body.trim()
        return candidate?.trim()?.takeIf { value ->
            val parts = value.split('.')
            parts.size == 4 && parts.all { octet -> octet.isNotEmpty() &&
                octet.length <= 3 && octet.all { it in '0'..'9' } && octet.toInt() in 0..255 }
        }
    }
}
