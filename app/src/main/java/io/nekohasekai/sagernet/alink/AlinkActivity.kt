package io.nekohasekai.sagernet.alink

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.bg.BaseService.State
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.bg.test.TestSpec
import io.nekohasekai.sagernet.route.AlinkAllowlist
import io.nekohasekai.sagernet.route.AlinkRouting
import io.nekohasekai.sagernet.route.AlinkTrafficMode
import io.nekohasekai.sagernet.ui.test.TestSessionClient
import io.nekohasekai.sagernet.update.SignedManifestProvider
import io.nekohasekai.sagernet.bg.VpnAuthClient
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorClient
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorStatus
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupRepo
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.group.SubscriptionClient
import io.nekohasekai.sagernet.ui.AlinkProfiles
import io.nekohasekai.sagernet.ui.SubscribeFlows
import io.nekohasekai.sagernet.ui.VpnAuthActivity
import io.nekohasekai.sagernet.update.UpdateActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The entire ALink screen flow. The VPN and subscription engines live in the background process. */
class AlinkActivity : AppCompatActivity(), SagerConnection.Callback {
    private enum class Page { TUNNEL, ROUTES, IMPORT }

    private val ui by lazy { AlinkSurface(this) }
    private val connection = SagerConnection(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND, true)
    private var page = Page.TUNNEL
    private var state = State.Idle
    private var runningName: String? = null
    private var selector = AutoSelectorStatus.IDLE
    private var profiles = emptyList<ProxyEntity>()
    private var sources = emptyList<ProxyGroup>()
    private var subscriptionStates = emptyMap<Long, Int>()
    private var loading = true
    private var automatic = true
    private var selectedId = 0L
    private var changing = false
    private var healthy = false
    private var healthGeneration = 0
    private var probe = TestSessionClient.state.value
    private var waiting = false
    private var requestingConsent = false
    private var startTimeout: Job? = null
    private var libraryLoad: Job? = null
    private var message: Int? = null

    private lateinit var root: LinearLayout
    private lateinit var tabs: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private lateinit var banner: TextView
    private var tunnel: TunnelUi? = null
    private var input: EditText? = null

    private data class TunnelUi(
        val orbit: AlinkOrbit,
        val state: TextView,
        val detail: TextView,
        val connect: TextView,
        val route: TextView,
    )

    private data class Library(
        val profiles: List<ProxyEntity>,
        val sources: List<ProxyGroup>,
        val automatic: Boolean,
        val selectedId: Long,
    )

    private val vpnConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        requestingConsent = false
        if (result.resultCode == Activity.RESULT_OK) {
            startVpn()
        } else {
            finishWaiting()
            showMessage(R.string.alink_vpn_denied)
        }
    }

    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) loadImportFile(uri)
    }

    private val openRules = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val json = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use { source ->
                        val output = StringBuilder()
                        val buffer = CharArray(4096)
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            require(output.length + count <= AlinkAllowlist.MAX_CHARS)
                            output.append(buffer, 0, count)
                        }
                        output.toString()
                    }
                }.getOrNull()
            }
            if (json == null) showMessage(R.string.alink_rules_invalid) else importRules(json)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = savedInstanceState?.getString("page")?.let(Page::valueOf) ?: Page.TUNNEL
        requestingConsent = savedInstanceState?.getBoolean("requestingConsent") ?: false
        waiting = requestingConsent
        makeShell()
        showPage(page)
        refreshLibrary()

        onBackPressedDispatcher.addCallback(this) {
            when (page) {
                Page.TUNNEL -> finish()
                Page.ROUTES -> showPage(Page.TUNNEL)
                Page.IMPORT -> showPage(Page.ROUTES)
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    AutoSelectorClient.status.collect {
                        selector = it
                        updateTunnel()
                    }
                }
                launch {
                    SubscriptionClient.states.collect {
                        subscriptionStates = it
                        refreshLibrary()
                    }
                }
                launch {
                    SubscriptionClient.reports.collect {
                        if (it.error) showMessage(R.string.alink_source_failed)
                        if (!it.reload) refreshLibrary()
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                TestSessionClient.state.collect { next ->
                    probe = next
                    if (page == Page.ROUTES) {
                        val offset = scroll.scrollY
                        drawPage()
                        scroll.post { scroll.scrollTo(0, offset) }
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    val service = connection.service
                    if (page != Page.TUNNEL || !state.connected || service == null || probe.running) {
                        delay(500)
                        continue
                    }
                    val generation = healthGeneration
                    val ok = withContext(Dispatchers.IO) { runCatching { service.urlTest() > 0 }.getOrDefault(false) }
                    if (generation == healthGeneration && service == connection.service) {
                        healthy = ok && state.connected
                        updateTunnel()
                    }
                    delay(15_000)
                }
            }
        }
        connection.connect(this, this)
        if (savedInstanceState == null) receiveLink(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveLink(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page", page.name)
        outState.putBoolean("requestingConsent", requestingConsent)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        connection.updateConnectionId(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND)
        refreshLibrary()
        lifecycleScope.launch {
            val previousError = withContext(Dispatchers.IO) { DataStore.serviceError.isNotBlank() }
            if (previousError && state == State.Stopped && message == null) showMessage(R.string.alink_tunnel_error)
        }
    }

    override fun onPause() {
        healthy = false
        healthGeneration++
        tunnel?.orbit?.moving = false
        super.onPause()
    }

    override fun onStop() {
        connection.updateConnectionId(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_BACKGROUND)
        super.onStop()
    }

    override fun onDestroy() {
        connection.disconnect(this)
        super.onDestroy()
    }

    private fun makeShell() = with(ui) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        root = column().apply { setBackgroundColor(AlinkPalette.base) }
        scroll = ScrollView(this@AlinkActivity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }
        body = column()
        val content = android.widget.FrameLayout(this@AlinkActivity).apply {
            addView(body, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        }
        // One narrow reading column on tablets, full width on phones.
        content.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            val width = minOf(view.width, dp(560))
            if (body.layoutParams.width != width) {
                body.layoutParams = body.layoutParams.apply { this.width = width }
            }
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        banner = text("", 14, AlinkPalette.amber).apply {
            setPadding(dp(22), dp(8), dp(22), dp(8))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        root.add(banner)
        tabs = row().apply { setPadding(dp(22), dp(7), dp(22), dp(10)) }
        root.add(tabs)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, keyboard.bottom))
            insets
        }
        setContentView(root)
    }

    private fun showPage(target: Page) {
        if (page == Page.IMPORT && target != Page.IMPORT) {
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(root.windowToken, 0)
        }
        page = target
        message = null
        updateMessage()
        scroll.scrollTo(0, 0)
        drawPage()
    }

    private fun drawPage() = with(ui) {
        body.removeAllViews()
        body.setPadding(dp(22), dp(20), dp(22), dp(18))
        tunnel = null
        input = null
        when (page) {
            Page.TUNNEL -> drawTunnel()
            Page.ROUTES -> drawRoutes()
            Page.IMPORT -> drawImport()
        }
        tabs.removeAllViews()
        tabs.visibility = if (page == Page.IMPORT) View.GONE else View.VISIBLE
        if (page != Page.IMPORT) {
            listOf(Page.TUNNEL to R.string.alink_tab_tunnel, Page.ROUTES to R.string.alink_tab_routes)
                .forEachIndexed { index, (target, label) ->
                    val item = button(getString(label), primary = page == target) {
                        if (page != target) showPage(target)
                    }
                    item.isSelected = page == target
                    tabs.addView(item, LinearLayout.LayoutParams(0, -2, 1f).apply {
                        if (index != 0) marginStart = dp(8)
                    })
                }
        }
    }

    private fun drawTunnel() = with(ui) {
        body.add(label("ALINK / VPN"))
        body.add(text(getString(R.string.alink_tunnel_title), 36, strong = true), 8)

        val card = column().apply {
            background = box(AlinkPalette.panel, 28, AlinkPalette.edge)
            setPadding(dp(16), dp(6), dp(16), dp(22))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val orbit = AlinkOrbit(this@AlinkActivity)
        card.add(orbit, height = 174)
        val title = text("", 24, strong = true).apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        card.add(title)
        val detail = text("", 14, AlinkPalette.muted).apply { gravity = Gravity.CENTER }
        card.add(detail, 10)
        body.add(card, 19)

        val connect = button("", primary = true, click = ::toggleVpn)
        body.add(connect, 14)
        val route = button("") { showPage(Page.ROUTES) }
        body.add(route, 8)
        if (BuildConfig.IN_APP_UPDATER) {
            body.add(button(getString(R.string.update_check)) { UpdateActivity.start(this@AlinkActivity) }, 8)
            body.add(button(getString(R.string.alink_channel)) { editUpdateChannel() }, 8)
        }
        tunnel = TunnelUi(orbit, title, detail, connect, route)
        updateTunnel()
    }

    private fun updateTunnel() {
        val view = tunnel ?: return
        val selected = profiles.firstOrNull { it.id == selectedId }
        val testing = automatic && (state.started || waiting) &&
            (selector.phase == AutoSelectorStatus.PHASE_MEASURING ||
                state.connected && selector.selectedId <= 0)
        val exhausted = state.connected && selector.active && selector.exhaustedSinceMs > 0
        val (label, signal) = when {
            exhausted -> R.string.alink_tunnel_recovering to AlinkOrbit.Signal.WAITING
            state == State.Stopping -> R.string.alink_tunnel_stopping to AlinkOrbit.Signal.WAITING
            testing -> R.string.alink_tunnel_testing to AlinkOrbit.Signal.WAITING
            state.connected -> R.string.alink_tunnel_on to AlinkOrbit.Signal.ACTIVE
            waiting || state.started -> R.string.alink_tunnel_starting to AlinkOrbit.Signal.WAITING
            else -> R.string.alink_tunnel_off to AlinkOrbit.Signal.OFF
        }
        view.orbit.signal = signal
        view.orbit.moving = signal == AlinkOrbit.Signal.ACTIVE && healthy &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        view.state.setText(label)
        view.state.setTextColor(if (signal == AlinkOrbit.Signal.ACTIVE) AlinkPalette.mint else AlinkPalette.ink)
        view.detail.text = when {
            state.connected && selector.active && selector.selectedName.isNotBlank() -> selector.selectedName
            state.connected && !selector.active && !runningName.isNullOrBlank() -> runningName
            !loading && profiles.isEmpty() -> getString(R.string.alink_routes_empty)
            else -> getString(R.string.alink_tunnel_hint)
        }
        val hasProfiles = profiles.isNotEmpty()
        view.connect.setText(when {
            state.canStop -> R.string.alink_disconnect
            !loading && !hasProfiles -> R.string.alink_action_add
            else -> R.string.alink_connect
        })
        view.connect.isEnabled = !waiting && state != State.Stopping && (!loading || state.canStop)
        view.connect.alpha = if (view.connect.isEnabled) 1f else .55f
        view.route.text = getString(R.string.alink_mode_value,
            if (automatic) getString(R.string.alink_auto_route) else selected?.displayName().orEmpty().ifBlank {
                getString(R.string.alink_choose_server)
            })
    }

    private fun drawRoutes() = with(ui) {
        body.add(label("ALINK / VPN"))
        body.add(text(getString(R.string.alink_tab_routes), 34, strong = true), 8)
        body.add(button(getString(R.string.alink_action_add), primary = true) { showPage(Page.IMPORT) }, 14)
        body.add(button(getString(R.string.alink_traffic_mode)) { showTrafficOptions() }, 8)
        val locked = state != State.Stopped || waiting || changing || loading
        if (locked) body.add(text(getString(R.string.alink_routes_locked), 14, AlinkPalette.muted), 10)
        body.add(routeRow(
            getString(R.string.alink_auto_route), getString(R.string.alink_auto_description), automatic, !locked,
        ) { setRoute(null) }, 13)

        if (!loading && profiles.isEmpty()) {
            body.add(text(getString(R.string.alink_routes_empty), 15, AlinkPalette.muted), 16)
        }
        if (profiles.isNotEmpty()) {
            body.add(label(getString(R.string.alink_route_count, profiles.size)), 21)
            body.add(button(getString(if (probe.running) R.string.alink_probe_stop else R.string.alink_probe_start)) {
                if (probe.running) TestSessionClient.stop()
                else TestSessionClient.start(TestSpec(TestSpec.KIND_URL, profiles.map { it.id }.toLongArray(),
                    url = AlinkProfiles.PROBE_URL, timeoutMs = 6500, concurrency = 3))
            }, 8)
            val rows = probe.rows
            profiles.sortedWith(compareBy<ProxyEntity> { probeStatus(rows[it.id]).ordinal }
                .thenBy { rows[it.id]?.latency?.takeIf { ms -> ms > 0 } ?: Int.MAX_VALUE }
                .thenBy { it.id }).forEach { profile ->
                val active = !automatic && selectedId == profile.id
                val row = routeRow(profile.displayName(), probeDetail(profile), active, !locked) { setRoute(profile.id) }
                if (!locked && sources.none { it.id == profile.groupId }) {
                    row.addView(button(getString(R.string.alink_action_remove)) { removeProfile(profile) },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
                }
                body.add(row, 8)
            }
        }
        if (sources.isNotEmpty()) {
            body.add(label(getString(R.string.alink_sources)), 24)
            sources.forEach { source ->
                val busy = source.id in subscriptionStates
                val card = column().apply {
                    background = box(AlinkPalette.panel, 18, AlinkPalette.edge)
                    setPadding(dp(13), dp(13), dp(13), dp(13))
                }
                card.add(text(source.displayName(), 16, strong = true))
                val actions = row()
                actions.addView(button(getString(if (busy) R.string.alink_source_updating else R.string.alink_action_refresh)) {
                    SubscriptionClient.refreshGroup(source.id, showDiff = false)
                }.apply { isEnabled = !busy }, LinearLayout.LayoutParams(0, -2, 1f))
                if (!busy && !locked) actions.addView(button(getString(R.string.alink_action_remove)) { removeSource(source) },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
                card.add(actions, 8)
                body.add(card, 8)
            }
        }
    }

    private fun routeRow(title: String, detail: String, active: Boolean, enabled: Boolean, click: () -> Unit) = with(ui) {
        row().apply {
            minimumHeight = dp(65)
            background = box(AlinkPalette.panel, 18, if (active) AlinkPalette.mint else AlinkPalette.edge)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            val choice = column().apply {
                setPadding(dp(8), dp(8), dp(8), dp(8))
                if (enabled) {
                    background = actionBackground(AlinkPalette.panel, 12)
                    isFocusable = true
                    setOnClickListener { click() }
                }
                isSelected = active
                add(text(title, 16, if (active) AlinkPalette.mint else AlinkPalette.ink, true).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                add(text(detail, 13, AlinkPalette.muted), 5)
            }
            addView(choice, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    private fun probeDetail(profile: ProxyEntity): String {
        val row = probe.rows[profile.id] ?: return profile.displayType()
        val result = when (probeStatus(row)) {
            ProbeStatus.MEASURED -> getString(R.string.alink_probe_ms, row.latency)
            ProbeStatus.TIMEOUT -> getString(R.string.alink_probe_timeout)
            ProbeStatus.UNAVAILABLE -> getString(R.string.alink_probe_unavailable)
            ProbeStatus.PENDING -> getString(if (probe.running) R.string.alink_probe_wait else R.string.alink_probe_missing)
        }
        return "${profile.displayType()} · $result"
    }

    private fun showTrafficOptions() {
        val full = getString(R.string.alink_traffic_full)
        val auto = getString(R.string.alink_traffic_auto)
        val manual = getString(R.string.alink_traffic_manual)
        val importing = getString(R.string.alink_rules_import)
        MaterialAlertDialogBuilder(this).setTitle(R.string.alink_traffic_mode)
            .setItems(arrayOf(full, auto, manual, importing)) { _, index ->
                when (index) {
                    0 -> saveTraffic(AlinkTrafficMode.FULL)
                    1 -> saveTraffic(AlinkTrafficMode.AUTO)
                    2 -> editManualApps()
                    3 -> openRules.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun editManualApps() = lifecycleScope.launch {
        val (apps, defaults) = withContext(Dispatchers.IO) {
            val installed = AlinkRouting.installedPackages()
            val chosen = DataStore.alinkManualPackages.toSet()
            val own = packageName
            val choices = packageManager.getInstalledApplications(0)
                .filter { it.packageName != own && it.packageName in installed }
                .map { it.packageName to it.loadLabel(packageManager).toString() }
                .sortedWith(compareBy({ it.second.lowercase() }, { it.first }))
            choices to chosen
        }
        val checked = BooleanArray(apps.size) { apps[it].first in defaults }
        val labels = apps.map { (id, name) -> "$name\n$id" }.toTypedArray()
        MaterialAlertDialogBuilder(this@AlinkActivity).setTitle(R.string.alink_traffic_manual)
            .setMultiChoiceItems(labels, checked) { _, index, enabled -> checked[index] = enabled }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                saveTraffic(AlinkTrafficMode.MANUAL, apps.indices.filter { checked[it] }.map { apps[it].first })
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun importRules(json: String) {
        if (json.isBlank() || runCatching { AlinkAllowlist.parse(json) }.isFailure) {
            showMessage(R.string.alink_rules_invalid)
            return
        }
        saveTraffic(AlinkTrafficMode.AUTO, rules = json)
    }

    private fun saveTraffic(mode: AlinkTrafficMode, manual: List<String>? = null, rules: String? = null) {
        if (waiting || changing || state == State.Connecting || state == State.Stopping) return
        changing = true
        lifecycleScope.launch {
            try {
                val canStart = withContext(Dispatchers.IO) {
                    if (manual != null) DataStore.alinkManualPackages = manual
                    if (rules != null) DataStore.alinkAllowlist = rules
                    DataStore.alinkTrafficMode = mode.name
                    AlinkRouting.trafficPlan().canStart
                }
                if (state.connected) {
                    if (canStart) SagerNet.reloadService() else SagerNet.stopService()
                }
                showMessage(if (canStart) R.string.alink_rules_saved else R.string.alink_no_target_apps)
            } finally {
                changing = false
                refreshLibrary()
            }
        }
    }

    private fun editUpdateChannel() = lifecycleScope.launch {
        val saved = withContext(Dispatchers.IO) { DataStore.alinkUpdateUrl }
        val urlField = EditText(this@AlinkActivity).apply {
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled = false
            setHint(R.string.alink_channel_hint)
            setText(saved)
        }
        val dialog = MaterialAlertDialogBuilder(this@AlinkActivity).setTitle(R.string.alink_channel)
            .setMessage(R.string.alink_private_source).setView(urlField)
            .setPositiveButton(android.R.string.ok, null).setNegativeButton(android.R.string.cancel, null).show()
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val entered = urlField.text.toString().trim()
            val url = runCatching { SignedManifestProvider.secureUrl(entered) }.getOrNull()
            if (entered.isNotBlank() && (url == null || url.query != null)) {
                urlField.error = getString(R.string.alink_channel_hint)
                return@setOnClickListener
            }
            lifecycleScope.launch {
                withContext(Dispatchers.IO) { DataStore.alinkUpdateUrl = url?.toString().orEmpty() }
                dialog.dismiss()
            }
        }
    }

    private fun setRoute(id: Long?) {
        if (state != State.Stopped || waiting || changing) return
        changing = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (id != null) DataStore.selectedProxy = id
                    DataStore.alinkAutomatic = id == null
                }
                if (id != null) selectedId = id
                automatic = id == null
                if (page == Page.ROUTES) showPage(Page.TUNNEL) else updateTunnel()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showMessage(R.string.alink_storage_error)
            } finally {
                changing = false
                refreshLibrary()
            }
        }
    }

    private fun drawImport() = with(ui) {
        body.add(button(getString(R.string.alink_tab_routes)) { showPage(Page.ROUTES) })
        body.add(text(getString(R.string.alink_action_add), 32, strong = true), 20)
        body.add(text(getString(R.string.alink_add_help), 15, AlinkPalette.muted), 10)
        val editor = EditText(this@AlinkActivity).apply {
            setTextColor(AlinkPalette.ink)
            setHintTextColor(AlinkPalette.muted)
            setHint(R.string.alink_add_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled = false
            gravity = Gravity.TOP or Gravity.START
            minLines = 4
            maxLines = 7
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = box(AlinkPalette.panel, 18, AlinkPalette.edge)
        }
        input = editor
        body.isFocusableInTouchMode = true
        body.requestFocus()
        body.add(editor, 16)
        body.add(button(getString(R.string.alink_import), primary = true) {
            val payload = editor.text.toString()
            if (payload.isBlank()) editor.error = getString(R.string.alink_add_hint) else importPayload(payload)
        }, 10)
        body.add(button(getString(R.string.alink_action_file)) { openFile.launch(arrayOf("text/*", "application/json", "application/octet-stream")) }, 8)
    }

    private fun receiveLink(intent: Intent?) {
        val payload = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            else -> null
        } ?: return
        if (payload.length !in 1..MAX_IMPORT_CHARS) return
        showPage(Page.IMPORT)
        input?.setText(payload)
    }

    private fun loadImportFile(uri: Uri) {
        lifecycleScope.launch {
            val payload = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                        val buffer = CharArray(8192)
                        val text = StringBuilder()
                        while (true) {
                            val read = reader.read(buffer)
                            if (read < 0) break
                            require(text.length + read <= MAX_IMPORT_CHARS)
                            text.append(buffer, 0, read)
                        }
                        text.toString().removePrefix("\uFEFF")
                    }
                }.getOrNull()
            }
            if (page != Page.IMPORT) return@launch
            if (payload.isNullOrBlank()) showMessage(R.string.alink_import_failed) else input?.setText(payload)
        }
    }

    private fun importPayload(raw: String) {
        if (changing) return
        if (raw.length > MAX_IMPORT_CHARS) {
            showMessage(R.string.alink_import_failed)
            return
        }
        val payload = raw.trim()
        val wrapped = runCatching { SubscribeFlows.subscribeLink(payload) }.getOrNull()
        val http = (wrapped?.url ?: payload).takeUnless { it.any(Char::isWhitespace) }?.toHttpUrlOrNull()
        if ((wrapped != null || http != null) && (http == null || !http.isHttps ||
                http.username.isNotEmpty() || http.password.isNotEmpty())) {
            showMessage(R.string.alink_https_required)
            return
        }
        changing = true
        lifecycleScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    if (http != null) {
                        val existing = GroupRepo.all().firstOrNull { it.url == http.toString() }
                        if (existing != null) {
                            SubscriptionClient.refreshGroup(existing.id, showDiff = false)
                            R.string.alink_source_added
                        } else if (SubscriptionClient.subscribeUrl(http.toString(), http.host, autoUpdate = true) > 0) {
                            R.string.alink_source_added
                        } else R.string.alink_import_failed
                    } else {
                        val group = GroupRepo.all().firstOrNull { !it.isSubscription && !it.archive }
                            ?: GroupRepo.add(ProxyGroup(name = getString(R.string.alink_local_profiles)))
                        if (SubscriptionClient.importText(payload, group.id).count > 0) {
                            R.string.alink_import_done
                        } else R.string.alink_import_failed
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                R.string.alink_import_failed
            } finally {
                changing = false
            }
            if (result != R.string.alink_import_failed && page == Page.IMPORT) showPage(Page.ROUTES)
            showMessage(result)
            refreshLibrary()
        }
    }

    private fun removeSource(source: ProxyGroup) = confirmRemoval(source.displayName()) {
        GroupRepo.delete(source.id)
    }

    private fun removeProfile(profile: ProxyEntity) = confirmRemoval(profile.displayName()) {
        ProfileManager.deleteProfile(profile.groupId, profile.id)
        true
    }

    private fun confirmRemoval(name: String, action: suspend () -> Boolean) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.alink_remove_title)
            .setMessage(getString(R.string.alink_remove_body, name))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.alink_action_remove) { _, _ ->
                if (state != State.Stopped || waiting || changing) return@setPositiveButton
                changing = true
                lifecycleScope.launch {
                    try {
                        val deleted = withContext(Dispatchers.IO) { action() }
                        if (!deleted) showMessage(R.string.alink_remove_failed)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        showMessage(R.string.alink_remove_failed)
                    } finally {
                        changing = false
                        refreshLibrary()
                    }
                }
            }
            .show()
    }

    private fun refreshLibrary() {
        libraryLoad?.cancel()
        libraryLoad = lifecycleScope.launch {
            try {
                val library = withContext(Dispatchers.IO) {
                    Library(
                        AlinkProfiles.candidates(),
                        GroupRepo.all().filter { it.isSubscription && !it.archive },
                        DataStore.alinkAutomatic,
                        DataStore.selectedProxy,
                    )
                }
                profiles = library.profiles
                sources = library.sources
                automatic = library.automatic
                selectedId = library.selectedId
                loading = false
                updateTunnel()
                if (page == Page.ROUTES) drawPage()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showMessage(R.string.alink_storage_error)
            }
        }
    }

    private fun toggleVpn() {
        if (waiting || changing || state == State.Stopping) return
        if (state.canStop) {
            SagerNet.stopService()
            return
        }
        if (profiles.isEmpty()) {
            showPage(Page.IMPORT)
            return
        }
        if (state != State.Stopped) return
        waiting = true
        message = null
        updateMessage()
        updateTunnel()
        lifecycleScope.launch {
            try {
                if (!withContext(Dispatchers.IO) { AlinkRouting.trafficPlan().canStart }) {
                    finishWaiting()
                    showMessage(R.string.alink_no_target_apps)
                    return@launch
                }
                if (!withContext(Dispatchers.IO) { AlinkProfiles.prepareSelection() }) {
                    finishWaiting()
                    showMessage(R.string.alink_choose_server)
                    return@launch
                }
                val consent = VpnService.prepare(this@AlinkActivity)
                if (consent == null) {
                    startVpn()
                } else {
                    requestingConsent = true
                    vpnConsent.launch(consent)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                finishWaiting()
                showMessage(R.string.alink_tunnel_error)
            }
        }
    }

    private fun startVpn() {
        waiting = true
        startTimeout?.cancel()
        try {
            SagerNet.startService()
            startTimeout = lifecycleScope.launch {
                delay(20_000)
                finishWaiting()
                showMessage(R.string.alink_tunnel_error)
            }
        } catch (_: Exception) {
            finishWaiting()
            showMessage(R.string.alink_tunnel_error)
        }
    }

    private fun finishWaiting() {
        startTimeout?.cancel()
        startTimeout = null
        waiting = false
        requestingConsent = false
        updateTunnel()
    }

    override fun stateChanged(state: State, profileName: String?, msg: String?) {
        val changed = this.state != state
        if (changed) {
            healthy = false
            healthGeneration++
        }
        this.state = state
        runningName = profileName
        if (state != State.Idle) finishWaiting()
        if (!msg.isNullOrBlank()) showMessage(R.string.alink_tunnel_error)
        if (state.connected && message == R.string.alink_tunnel_error) {
            message = null
            updateMessage()
        }
        updateTunnel()
        if (changed && page == Page.ROUTES) drawPage()
    }

    override fun onServiceConnected(service: ISagerNetService) {
        lifecycleScope.launch {
            val initial = withContext(Dispatchers.IO) {
                runCatching { State.entries[service.state] to service.profileName }.getOrNull()
            }
            if (initial != null && service == connection.service && state == State.Idle) {
                val preservingConsent = requestingConsent && initial.first == State.Stopped
                if (preservingConsent) {
                    state = State.Stopped
                    if (page == Page.ROUTES) drawPage()
                } else stateChanged(initial.first, initial.second, null)
            }
        }
    }

    override fun onServiceDisconnected() = stateChanged(State.Idle, null, null)

    override fun onBinderDied() {
        if (isDestroyed) return
        stateChanged(State.Idle, null, null)
        connection.disconnect(this)
        connection.connect(this, this)
    }

    override fun cbVpnAuthUpdate() {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        val challenge = VpnAuthClient.unprompted() ?: return
        VpnAuthClient.markPrompted(challenge)
        startActivity(VpnAuthActivity.intent(this, challenge.tag))
    }

    private fun showMessage(stringId: Int) {
        message = stringId
        updateMessage()
    }

    private fun updateMessage() {
        val stringId = message
        banner.visibility = if (stringId == null) View.GONE else View.VISIBLE
        if (stringId != null) banner.setText(stringId)
    }

    private companion object {
        const val MAX_IMPORT_CHARS = 1024 * 1024
    }
}
