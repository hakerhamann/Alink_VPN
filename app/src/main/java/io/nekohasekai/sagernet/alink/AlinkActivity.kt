package io.nekohasekai.sagernet.alink

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.widget.doAfterTextChanged
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.BootReceiver
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.aidl.SpeedDisplayData
import io.nekohasekai.sagernet.bg.BaseService.State
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.bg.test.TestSpec
import io.nekohasekai.sagernet.route.AlinkSmartOverrides
import io.nekohasekai.sagernet.route.AlinkRouting
import io.nekohasekai.sagernet.route.AlinkTrafficMode
import io.nekohasekai.sagernet.ui.test.TestSessionClient
import io.nekohasekai.sagernet.update.PrivateGitHubUpdates
import io.nekohasekai.sagernet.update.SignedManifestProvider
import io.nekohasekai.sagernet.update.UpdateChecker
import io.nekohasekai.sagernet.bg.VpnAuthClient
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorClient
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorStatus
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupRepo
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.group.SubscriptionClient
import io.nekohasekai.sagernet.ktx.launchCustomTab
import io.nekohasekai.sagernet.outbound.config.DnsServers
import io.nekohasekai.sagernet.ui.AlinkProfiles
import io.nekohasekai.sagernet.ui.ScannerActivity
import io.nekohasekai.sagernet.ui.SubscribeFlows
import io.nekohasekai.sagernet.ui.VpnAuthActivity
import io.nekohasekai.sagernet.update.UpdateActivity
import io.nekohasekai.sagernet.update.UpdateScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The entire ALink screen flow. The VPN and subscription engines live in the background process. */
class AlinkActivity : AppCompatActivity(), SagerConnection.Callback {
    private enum class Page {
        WELCOME, PERMISSIONS, TUNNEL, ROUTES, PROTOCOLS, ROUTING, APP_RULES, SMART_APPS, PROFILES, SETTINGS, DIAGNOSTICS, EXPERT, IMPORT;

        val tab: Page? get() = when (this) {
            WELCOME, PERMISSIONS, IMPORT -> null
            PROTOCOLS -> ROUTES
            ROUTING, APP_RULES, SMART_APPS, DIAGNOSTICS, EXPERT -> SETTINGS
            else -> this
        }
    }

    private enum class ServerFilter { AUTO, FAVORITES, ALL }

    private val destinations = listOf(
        Triple(Page.TUNNEL, R.string.alink_ref_home, AlinkIcon.HOME),
        Triple(Page.ROUTES, R.string.alink_tab_routes, AlinkIcon.SERVER),
        Triple(Page.PROFILES, R.string.alink_ref_profiles, AlinkIcon.PROFILE),
        Triple(Page.SETTINGS, R.string.alink_ref_settings, AlinkIcon.SETTINGS),
    )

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
    private var hasCheckedHealth = false
    private var healthLatency = 0
    private var speedBps = -1L
    private var settingsLoading = true
    private var preferences = Preferences()
    private var serverFilter = ServerFilter.AUTO
    private var serverQuery = ""
    private var protocolQuery = ""
    private var appQuery = ""
    private var routingBack = Page.SETTINGS
    private var protocolBack = Page.ROUTES
    private var apps = emptyList<Pair<String, String>>()
    private var browsers = emptySet<String>()
    private var appsLoading = false
    private var notificationRequested = false
    private var diagnosticsRunning = false
    private var diagnosticsLatency: Int? = null
    private var healthGeneration = 0
    private var probe = TestSessionClient.state.value
    private var waiting = false
    private var requestingConsent = false
    private var startTimeout: Job? = null
    private var pendingStart: Job? = null
    private var libraryLoad: Job? = null
    private var message: Int? = null

    private lateinit var root: LinearLayout
    private lateinit var toolbar: LinearLayout
    private lateinit var navDivider: View
    private lateinit var tabs: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private lateinit var banner: TextView
    private var tunnel: TunnelUi? = null
    private var input: EditText? = null

    private data class TunnelUi(
        val orbit: AlinkOrbit,
        val control: LinearLayout,
        val orbLabel: TextView,
        val glyph: FrameLayout,
        val status: TextView,
        val statusIcon: FrameLayout,
        val cards: LinearLayout,
        val metrics: LinearLayout,
        val ping: TextView,
        val speed: TextView,
        val hint: TextView,
        var lastSignal: AlinkOrbit.Signal? = null,
        var currentCards: HomeCards? = null,
    )

    private data class HomeCards(
        val connected: Boolean, val server: String, val type: String, val automatic: Boolean,
        val protocol: String, val traffic: AlinkTrafficMode,
    )

    private data class Preferences(
        val introduced: Boolean = false,
        val boot: Boolean = false,
        val recover: Boolean = true,
        val protocol: String = "",
        val favorites: Set<String> = emptySet(),
        val traffic: AlinkTrafficMode = AlinkTrafficMode.FULL,
        val manual: Set<String> = emptySet(),
        val smartOverrides: List<String> = emptyList(),
        val autoUpdate: Boolean = false,
        val prefetchUpdate: Boolean = false,
        val customUpdate: Boolean = false,
        val githubUpdate: Boolean = false,
        val ipv6: Boolean = true,
        val mtu: Int = 1399,
        val dns: String = "",
    )

    private data class Library(
        val profiles: List<ProxyEntity>,
        val sources: List<ProxyGroup>,
        val automatic: Boolean,
        val selectedId: Long,
        val preferences: Preferences,
    )

    private val onboardVpn: ActivityResultLauncher<Intent> = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (page == Page.PERMISSIONS) drawPage()
    }

    private val notificationPermission: ActivityResultLauncher<String> = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (page == Page.PERMISSIONS || page == Page.SETTINGS) drawPage()
    }

    private val scan: ActivityResultLauncher<Intent> = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringExtra(Intent.EXTRA_TEXT)?.let(::openImport)
        }
    }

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = savedInstanceState?.getString("page")?.let { saved ->
            Page.entries.firstOrNull { it.name == saved }
        } ?: Page.TUNNEL
        routingBack = if (savedInstanceState?.getBoolean("routingFromHome") == true) Page.TUNNEL else Page.SETTINGS
        protocolBack = if (savedInstanceState?.getBoolean("protocolFromHome") == true) Page.TUNNEL else Page.ROUTES
        requestingConsent = savedInstanceState?.getBoolean("requestingConsent") ?: false
        waiting = requestingConsent
        makeShell()
        showPage(page)
        refreshLibrary()

        onBackPressedDispatcher.addCallback(this) { goBack() }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    AutoSelectorClient.status.collect {
                        if (state.connected && it.selectedId != selector.selectedId) {
                            healthy = false
                            hasCheckedHealth = false
                            healthLatency = 0
                            healthGeneration++
                        }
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
                    val latency = withContext(Dispatchers.IO) { runCatching { service.urlTest() }.getOrDefault(-1) }
                    if (generation == healthGeneration && service == connection.service && page == Page.TUNNEL) {
                        hasCheckedHealth = true
                        healthLatency = latency
                        healthy = latency > 0 && state.connected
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
        outState.putBoolean("routingFromHome", routingBack == Page.TUNNEL)
        outState.putBoolean("protocolFromHome", protocolBack == Page.TUNNEL)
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
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        root = column().apply { background = backdrop() }
        toolbar = row()
        root.add(toolbar)
        scroll = ScrollView(this@AlinkActivity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }
        body = column()
        val content = FrameLayout(this@AlinkActivity).apply {
            addView(body, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                val width = minOf(view.width, dp(560))
                if (body.layoutParams.width != width) body.layoutParams = body.layoutParams.apply { this.width = width }
            }
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        banner = text("", 13, AlinkPalette.amber).apply {
            setPadding(dp(22), dp(7), dp(22), dp(7))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        root.add(banner)
        val footer = column().apply { setBackgroundColor(AlinkPalette.navigation) }
        navDivider = View(this@AlinkActivity).apply { setBackgroundColor(AlinkPalette.edge) }
        footer.add(navDivider, height = 1)
        tabs = row()
        footer.add(tabs)
        root.add(footer)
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
        if (page == Page.TUNNEL && target != Page.TUNNEL) healthGeneration++
        page = target
        message = null
        updateMessage()
        scroll.scrollTo(0, 0)
        drawPage()
        if (page == Page.APP_RULES || page == Page.SMART_APPS) loadApps()
    }

    private fun goBack() {
        when (page) {
            Page.WELCOME, Page.TUNNEL -> finish()
            Page.PERMISSIONS -> showPage(Page.WELCOME)
            Page.ROUTES, Page.PROFILES, Page.SETTINGS -> showPage(Page.TUNNEL)
            Page.PROTOCOLS -> showPage(protocolBack)
            Page.ROUTING -> showPage(routingBack)
            Page.APP_RULES, Page.SMART_APPS -> showPage(Page.ROUTING)
            Page.DIAGNOSTICS, Page.EXPERT -> showPage(Page.SETTINGS)
            Page.IMPORT -> showPage(Page.PROFILES)
        }
    }

    private fun drawPage(): Unit = with(ui) {
        body.removeAllViews()
        body.setPadding(dp(22), 0, dp(22), dp(18))
        tunnel = null
        input = null
        drawNavigation()
        when (page) {
            Page.WELCOME -> drawWelcome()
            Page.PERMISSIONS -> drawPermissions()
            Page.TUNNEL -> drawTunnel()
            Page.ROUTES -> drawRoutes()
            Page.PROTOCOLS -> drawProtocols()
            Page.ROUTING -> drawRouting()
            Page.APP_RULES -> drawAppRules(smart = false)
            Page.SMART_APPS -> drawAppRules(smart = true)
            Page.PROFILES -> drawProfiles()
            Page.SETTINGS -> drawSettings()
            Page.DIAGNOSTICS -> drawDiagnostics()
            Page.EXPERT -> drawExpert()
            Page.IMPORT -> drawImport()
        }
    }

    private fun drawNavigation(): Unit = with(ui) {
        toolbar.removeAllViews()
        toolbar.setPadding(dp(4), dp(26), dp(4), dp(10))
        val title = when (page) {
            Page.WELCOME -> null
            Page.TUNNEL -> R.string.app_name
            Page.ROUTES -> R.string.alink_tab_routes
            Page.PROFILES -> R.string.alink_ref_profiles
            Page.SETTINGS -> R.string.alink_ref_settings
            Page.PROTOCOLS -> R.string.alink_ref_protocols
            Page.ROUTING -> R.string.alink_ref_routing
            Page.APP_RULES -> R.string.alink_ref_apps
            Page.SMART_APPS -> R.string.alink_smart_apps
            Page.DIAGNOSTICS -> R.string.alink_ref_diagnostics
            Page.EXPERT -> R.string.alink_ref_expert
            Page.PERMISSIONS -> R.string.alink_ref_onboarding
            Page.IMPORT -> R.string.alink_action_add
        }
        toolbar.visibility = if (title == null) View.GONE else View.VISIBLE
        if (title != null) {
            val side = if (page.tab == page && page != Page.ROUTES) iconButton(AlinkIcon.MENU, getString(R.string.alink_ref_menu), ::showMenu)
            else iconButton(AlinkIcon.BACK, getString(R.string.alink_ref_back), ::goBack)
            toolbar.addView(side, LinearLayout.LayoutParams(dp(48), dp(48)))
            toolbar.addView(text(getString(title), 19, strong = true).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(0, -2, 1f))
            val action = when (page) {
                Page.TUNNEL -> iconButton(AlinkIcon.SETTINGS, getString(R.string.alink_ref_settings)) { showPage(Page.SETTINGS) }
                Page.ROUTES -> iconButton(AlinkIcon.SEARCH, getString(R.string.alink_ref_search)) { search(R.string.alink_ref_search_servers, serverQuery) { serverQuery = it } }
                Page.PROTOCOLS -> iconButton(AlinkIcon.INFO, getString(R.string.alink_ref_protocols)) {
                    MaterialAlertDialogBuilder(this@AlinkActivity).setTitle(R.string.alink_ref_protocols)
                        .setMessage(R.string.alink_ref_protocol_hint).setPositiveButton(android.R.string.ok, null).show()
                }
                Page.PROFILES -> iconButton(AlinkIcon.PLUS, getString(R.string.alink_action_add)) { showPage(Page.IMPORT) }
                Page.DIAGNOSTICS -> iconButton(AlinkIcon.COPY, getString(R.string.alink_ref_diagnostics_copy), ::copyDiagnostics)
                else -> View(this@AlinkActivity)
            }
            toolbar.addView(action, LinearLayout.LayoutParams(dp(48), dp(48)))
        }

        tabs.removeAllViews()
        val tab = page.tab
        tabs.visibility = if (tab == null) View.GONE else View.VISIBLE
        navDivider.visibility = tabs.visibility
        if (tab != null) destinations.forEach { (destination, label, glyph) ->
            val active = tab == destination
            val tint = if (active) AlinkPalette.cyan else AlinkPalette.muted
            val item = column().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(4), dp(13), dp(4), dp(7))
                minimumHeight = dp(85)
                isSelected = active
                isFocusable = true
                contentDescription = getString(label)
                background = actionBackground(Color.TRANSPARENT, 0)
                addView(icon(glyph, tint), LinearLayout.LayoutParams(dp(23), dp(23)))
                add(text(getString(label), 11, tint, active).apply {
                    gravity = Gravity.CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                }, 8)
                addView(View(this@AlinkActivity).apply {
                    setBackgroundColor(if (active) tint else Color.TRANSPARENT)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(42), dp(2)).apply { topMargin = dp(8) })
                setOnClickListener { if (page != destination) showPage(destination) }
            }
            tabs.addView(item, LinearLayout.LayoutParams(0, -1, 1f))
        }
    }

    private fun showMenu() {
        MaterialAlertDialogBuilder(this).setTitle(R.string.app_name)
            .setItems(destinations.map { getString(it.second) }.toTypedArray()) { _, index ->
                showPage(destinations[index].first)
            }
            .show()
    }

    private fun search(title: Int, current: String, save: (String) -> Unit) {
        editValue(title, current, InputType.TYPE_CLASS_TEXT) { value ->
            save(value)
            scroll.scrollTo(0, 0)
            drawPage()
            true
        }
    }

    private fun drawTunnel(): Unit = with(ui) {
        val center = FrameLayout(this@AlinkActivity)
        val orbit = AlinkOrbit(this@AlinkActivity)
        center.addView(orbit, FrameLayout.LayoutParams(-1, -1))
        val orbControl = column().apply {
            gravity = Gravity.CENTER
            background = actionBackground(Color.TRANSPARENT, 125)
            minimumWidth = dp(230)
            minimumHeight = dp(230)
            isFocusable = true
            setOnClickListener {
                if (state.connected && tunnel?.lastSignal == AlinkOrbit.Signal.ERROR) SagerNet.reloadService()
                else toggleVpn()
            }
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.Button"
                }
            }
        }
        val glyph = FrameLayout(this@AlinkActivity)
        orbControl.addView(glyph, LinearLayout.LayoutParams(dp(53), dp(53)))
        val orbLabel = text("", 18, strong = true).apply {
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        orbControl.add(orbLabel, 10)
        center.addView(orbControl, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        body.add(center, 27, 288)

        val status = row().apply { gravity = Gravity.CENTER }
        val statusIcon = FrameLayout(this@AlinkActivity)
        status.addView(statusIcon, LinearLayout.LayoutParams(dp(19), dp(19)).apply { marginEnd = dp(10) })
        val statusLabel = text("", 17, strong = true).apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        status.addView(statusLabel)
        body.add(status, -8, 34)

        val cards = column()
        body.add(cards, 29)
        val metrics = row().apply {
            background = box(AlinkPalette.panel, 16, AlinkPalette.edge)
            minimumHeight = dp(106)
            setPadding(dp(17), dp(13), dp(17), dp(13))
        }
        fun metric(glyph: AlinkIcon, title: Int, value: TextView) {
            val item = row()
            item.addView(icon(glyph, AlinkPalette.cyan), LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                marginEnd = dp(10)
            })
            item.addView(column().apply {
                add(text(getString(title), 11, AlinkPalette.muted))
                add(value, 6)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            metrics.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val ping = text("—", 17, strong = true)
        val speed = text("—", 17, strong = true)
        metric(AlinkIcon.ACTIVITY, R.string.alink_ref_latency, ping)
        metrics.addView(View(this@AlinkActivity).apply { setBackgroundColor(AlinkPalette.edge) },
            LinearLayout.LayoutParams(dp(1), dp(70)).apply { marginStart = dp(8); marginEnd = dp(13) })
        metric(AlinkIcon.SIGNAL, R.string.alink_ref_speed, speed)
        body.add(metrics, 10)
        val hint = text("", 11, AlinkPalette.muted).apply { gravity = Gravity.CENTER }
        body.add(hint, 35)
        tunnel = TunnelUi(orbit, orbControl, orbLabel, glyph, statusLabel, statusIcon, cards, metrics, ping, speed, hint)
        updateTunnel()
    }

    private fun updateTunnel(): Unit = with(ui) {
        val view = tunnel ?: return@with
        val running = state.connected && healthy
        val exhausted = state.connected && selector.active && selector.exhaustedSinceMs > 0
        val signal = when {
            state == State.Stopping -> AlinkOrbit.Signal.WAITING
            exhausted -> if (preferences.recover) AlinkOrbit.Signal.RECOVERING else AlinkOrbit.Signal.ERROR
            running -> AlinkOrbit.Signal.ACTIVE
            state.connected && hasCheckedHealth -> if (automatic && preferences.recover) AlinkOrbit.Signal.RECOVERING else AlinkOrbit.Signal.ERROR
            state.started || waiting -> AlinkOrbit.Signal.WAITING
            message == R.string.alink_tunnel_error -> AlinkOrbit.Signal.ERROR
            else -> AlinkOrbit.Signal.OFF
        }
        val color = when (signal) {
            AlinkOrbit.Signal.ACTIVE -> AlinkPalette.mint
            AlinkOrbit.Signal.RECOVERING -> AlinkPalette.amber
            AlinkOrbit.Signal.ERROR -> AlinkPalette.error
            AlinkOrbit.Signal.OFF -> AlinkPalette.muted
            AlinkOrbit.Signal.WAITING -> AlinkPalette.cyan
        }
        if (view.lastSignal != signal) {
            view.lastSignal = signal
            view.orbit.signal = signal
            view.glyph.removeAllViews()
            view.glyph.addView(icon(
                if (signal == AlinkOrbit.Signal.WAITING || signal == AlinkOrbit.Signal.RECOVERING) AlinkIcon.REFRESH else AlinkIcon.POWER,
                if (signal == AlinkOrbit.Signal.OFF) AlinkPalette.cyan else color,
            ), FrameLayout.LayoutParams(-1, -1))
            view.statusIcon.removeAllViews()
            view.statusIcon.addView(icon(when (signal) {
                AlinkOrbit.Signal.ACTIVE -> AlinkIcon.SHIELD
                AlinkOrbit.Signal.WAITING, AlinkOrbit.Signal.RECOVERING -> AlinkIcon.REFRESH
                AlinkOrbit.Signal.ERROR -> AlinkIcon.SHIELD_ALERT
                AlinkOrbit.Signal.OFF -> AlinkIcon.INFO
            }, color), FrameLayout.LayoutParams(-1, -1))
        }
        view.orbit.moving = signal == AlinkOrbit.Signal.ACTIVE && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        view.status.setText(when (signal) {
            AlinkOrbit.Signal.ACTIVE -> R.string.alink_ref_status_on
            AlinkOrbit.Signal.RECOVERING -> R.string.alink_ref_status_recovery
            AlinkOrbit.Signal.ERROR -> R.string.alink_ref_status_failed
            AlinkOrbit.Signal.WAITING -> when {
                state == State.Stopping -> R.string.alink_tunnel_stopping
                state.connected -> R.string.alink_ref_status_checking
                else -> R.string.alink_ref_status_connecting
            }
            AlinkOrbit.Signal.OFF -> R.string.alink_ref_status_off
        })
        view.status.setTextColor(if (signal == AlinkOrbit.Signal.OFF || signal == AlinkOrbit.Signal.WAITING) AlinkPalette.ink else color)
        view.orbLabel.setText(when (signal) {
            AlinkOrbit.Signal.ACTIVE -> R.string.alink_ref_orb_on
            AlinkOrbit.Signal.OFF -> R.string.alink_ref_orb_off
            AlinkOrbit.Signal.ERROR -> R.string.alink_ref_orb_retry
            else -> R.string.alink_ref_orb_wait
        })
        view.control.isEnabled = state != State.Stopping && (!loading || state.canStop)
        view.control.contentDescription = getString(when {
            signal == AlinkOrbit.Signal.WAITING && state != State.Stopping -> R.string.alink_ref_orb_cancel
            signal == AlinkOrbit.Signal.ERROR -> R.string.alink_ref_orb_retry
            state.canStop -> R.string.alink_disconnect
            else -> R.string.alink_connect
        })
        view.hint.setText(if (state.canStop && signal != AlinkOrbit.Signal.ERROR) R.string.alink_ref_orb_hint_on else R.string.alink_ref_orb_hint_off)
        val selected = profiles.firstOrNull { it.id == if (automatic) selector.selectedId else selectedId }
        val targetName = selected?.displayName() ?: selector.selectedName.ifBlank { runningName.orEmpty() }
        val protocolName = if (automatic) {
            profiles.firstOrNull { it.type == preferences.protocol }?.displayType().orEmpty()
        } else selected?.displayType().orEmpty()
        val cards = HomeCards(running, targetName, selected?.displayType().orEmpty(), automatic, protocolName, preferences.traffic)
        if (cards != view.currentCards) {
            view.currentCards = cards
            view.cards.removeAllViews()
            val serverTitle = when {
                running && targetName.isNotBlank() -> targetName
                !automatic && selected != null -> selected.displayName()
                else -> getString(R.string.alink_ref_servers_auto)
            }
            val serverDetail = when {
                running && selected != null -> listOf(selected.displayType(), getString(
                    if (automatic) R.string.alink_auto_route else R.string.alink_ref_protocol_manual,
                )).joinToString(" · ")
                !automatic && selected != null -> selected.displayType()
                else -> getString(R.string.alink_ref_servers_hint)
            }
            view.cards.add(card(serverTitle, serverDetail, AlinkIcon.SERVER, accent = AlinkPalette.cyan) { showPage(Page.ROUTES) })
            if (!running) {
                view.cards.add(card(
                    protocolName.ifBlank { getString(R.string.alink_ref_protocol_auto) },
                    getString(R.string.alink_ref_protocol_hint), AlinkIcon.BOLT, accent = AlinkPalette.cyan,
                ) { protocolBack = Page.TUNNEL; showPage(Page.PROTOCOLS) }, 9)
            }
            view.cards.add(card(
                getString(R.string.alink_ref_smart), trafficDescription(), AlinkIcon.ROUTE,
                toggle = preferences.traffic == AlinkTrafficMode.AUTO, accent = AlinkPalette.cyan,
            ) { routingBack = Page.TUNNEL; showPage(Page.ROUTING) }, 9)
        }
        view.metrics.visibility = if (running) View.VISIBLE else View.GONE
        view.ping.text = if (healthLatency > 0) getString(R.string.alink_probe_ms, healthLatency) else "—"
        view.speed.text = if (speedBps >= 0) getString(R.string.alink_ref_speed_value, speedBps * 8.0 / 1_000_000) else "—"
    }

    private fun drawWelcome(): Unit = with(ui) {
        body.add(centered(AlinkIcon.BRAND, AlinkPalette.cyan, 106), 105)
        body.add(centeredText(R.string.app_name, 29), 7)
        body.add(centeredText(R.string.alink_ref_welcome_subtitle, 13, AlinkPalette.muted), 5)
        body.add(centeredText(R.string.alink_ref_welcome, 22), 44)
        body.add(centeredText(R.string.alink_ref_welcome_hint, 13, AlinkPalette.muted), 11)
        body.add(card(getString(R.string.alink_ref_servers_auto), getString(R.string.alink_ref_servers_hint), AlinkIcon.BOLT), 30)
        body.add(card(getString(R.string.alink_ref_welcome_settings), getString(R.string.alink_ref_routing), AlinkIcon.SHIELD), 8)
        body.add(card(getString(R.string.alink_ref_smart), getString(R.string.alink_ref_smart_info), AlinkIcon.ROUTE), 8)
        body.add(button(getString(R.string.alink_ref_begin), primary = true) { showPage(Page.PERMISSIONS) }, 47)
    }

    private fun drawPermissions(): Unit = with(ui) {
        val granted = VpnService.prepare(this@AlinkActivity) == null
        body.add(centered(AlinkIcon.SHIELD, AlinkPalette.cyan, 111), 27)
        body.add(centeredText(R.string.alink_ref_required_permissions, 23), 25)
        body.add(centeredText(R.string.alink_ref_permission_details, 12, AlinkPalette.muted), 10)
        body.add(card(
            getString(R.string.alink_ref_permission_vpn), getString(R.string.alink_ref_permission_vpn_hint), AlinkIcon.SHIELD,
            toggle = granted,
        ) {
            VpnService.prepare(this@AlinkActivity)?.let { onboardVpn.launch(it) }
                ?: openSystem(Settings.ACTION_VPN_SETTINGS)
        }, 35)
        body.add(notificationsCard(), 8)
        body.add(card(
            getString(R.string.alink_ref_permission_notice), getString(R.string.alink_ref_permission_details),
            AlinkIcon.INFO, highlighted = true,
        ), 20)
        body.add(button(getString(R.string.alink_ref_continue), primary = true) {
            savePreference { DataStore.alinkIntroDone = true }
            showPage(Page.TUNNEL)
        }, 65)
    }

    private fun centered(glyph: AlinkIcon, color: Int, size: Int) = with(ui) {
        FrameLayout(this@AlinkActivity).apply {
            minimumHeight = dp(size)
            val badge = FrameLayout(this@AlinkActivity).apply {
                background = box(AlinkPalette.raised, size / 2, AlinkPalette.edge)
                val iconSize = dp(if (glyph == AlinkIcon.BRAND) size else size / 2)
                addView(icon(glyph, color), FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
            }
            if (glyph == AlinkIcon.BRAND) badge.background = null
            addView(badge, FrameLayout.LayoutParams(dp(size), dp(size), Gravity.CENTER))
        }
    }

    private fun centeredText(string: Int, size: Int, color: Int = AlinkPalette.ink) =
        ui.text(getString(string), size, color, strong = size >= 17).apply { gravity = Gravity.CENTER }

    private fun drawRoutes(): Unit = with(ui) {
        val locked = selectionLocked()
        val filters = row()
        ServerFilter.entries.zip(listOf(R.string.alink_auto_route, R.string.alink_ref_favorites, R.string.alink_ref_servers_all))
            .forEachIndexed { index, (filter, title) ->
                val active = serverFilter == filter
                val item = text(getString(title), 12, if (active) AlinkPalette.darkInk else AlinkPalette.ink, active).apply {
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    background = actionBackground(if (active) AlinkPalette.cyan else AlinkPalette.panel, 12, AlinkPalette.edge)
                    isSelected = active
                    isFocusable = true
                    setOnClickListener {
                        serverFilter = filter
                        if (filter == ServerFilter.AUTO && !automatic && !locked) setRoute(null)
                        else drawPage()
                    }
                }
                filters.addView(item, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = dp(8) })
            }
        body.add(filters, 10)
        if (serverFilter == ServerFilter.AUTO) {
            body.add(label(getString(R.string.alink_ref_recommended)), 13)
            body.add(card(
                getString(R.string.alink_auto_route), getString(R.string.alink_auto_description), AlinkIcon.BOLT,
                selected = automatic, enabled = !locked,
            ) { setRoute(null) }, 8)
        }
        if (locked && state != State.Idle) body.add(text(getString(R.string.alink_routes_locked), 12, AlinkPalette.muted), 11)
        body.add(label(getString(R.string.alink_ref_servers_title)), 17)
        val rows = probe.rows
        val sorted = profiles.asSequence()
            .filter { serverFilter != ServerFilter.FAVORITES || it.id.toString() in preferences.favorites }
            .filter { serverQuery.isBlank() || it.displayName().contains(serverQuery, true) || it.displayType().contains(serverQuery, true) }
            .sortedWith(compareBy<ProxyEntity> { probeStatus(rows[it.id]).ordinal }
                .thenBy { rows[it.id]?.latency?.takeIf { ms -> ms > 0 } ?: Int.MAX_VALUE }
                .thenBy { it.id })
            .toList()
        for (profile in sorted) {
            val selected = if (automatic) selector.selectedId == profile.id else selectedId == profile.id
            val favorite = profile.id.toString() in preferences.favorites
            val item = card(
                profile.displayName(), probeDetail(profile), if (favorite) AlinkIcon.STAR else AlinkIcon.SERVER,
                selected = if (selected) true else null, accent = if (favorite) AlinkPalette.cyan else AlinkPalette.muted,
                click = { showServer(profile) },
            )
            item.setOnLongClickListener { toggleFavorite(profile); true }
            body.add(item, 8)
        }
        if (sorted.isEmpty() && !loading) {
            val help = when {
                serverQuery.isNotBlank() -> R.string.alink_ref_search_empty
                serverFilter == ServerFilter.FAVORITES -> R.string.alink_ref_favorites_empty
                else -> R.string.alink_routes_empty
            }
            body.add(text(getString(help), 13, AlinkPalette.muted), 10)
        }
        if (profiles.isNotEmpty()) body.add(probeButton(), 13)
        body.add(card(
            getString(R.string.alink_ref_protocols), getString(R.string.alink_ref_protocol_hint), AlinkIcon.BOLT,
        ) { protocolBack = Page.ROUTES; showPage(Page.PROTOCOLS) }, 10)
    }

    private fun showServer(profile: ProxyEntity) {
        val favorite = profile.id.toString() in preferences.favorites
        val canChoose = !selectionLocked()
        val actions = buildList {
            if (canChoose) add(getString(R.string.alink_choose_server) to { chooseServer(profile) })
            add(getString(if (favorite) R.string.alink_ref_unfavorite else R.string.alink_ref_favorite) to { toggleFavorite(profile) })
        }
        MaterialAlertDialogBuilder(this).setTitle(profile.displayName())
            .setItems(actions.map { it.first }.toTypedArray()) { _, index -> actions[index].second() }.show()
    }

    private fun chooseServer(profile: ProxyEntity) {
        if (selectionLocked()) return
        if (!automatic) {
            setRoute(profile.id)
            return
        }
        MaterialAlertDialogBuilder(this).setTitle(profile.displayName())
            .setMessage(R.string.alink_ref_provider_warning)
            .setPositiveButton(R.string.alink_choose_server) { _, _ -> setRoute(profile.id) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun toggleFavorite(profile: ProxyEntity) = savePreference {
        val id = profile.id.toString()
        val ids = DataStore.alinkFavoriteIds.toMutableSet()
        if (!ids.remove(id)) ids.add(id)
        DataStore.alinkFavoriteIds = ids.toList()
    }

    private fun selectionLocked() = state != State.Stopped || waiting || changing || loading

    private fun probeButton() = ui.button(getString(if (probe.running) R.string.alink_probe_stop else R.string.alink_probe_start)) {
        if (probe.running) TestSessionClient.stop()
        else TestSessionClient.start(TestSpec(
            TestSpec.KIND_URL, profiles.map { it.id }.toLongArray(),
            url = AlinkProfiles.PROBE_URL, timeoutMs = 6500, concurrency = 3,
        ))
    }

    private fun drawProtocols(): Unit = with(ui) {
        val locked = selectionLocked()
        val results = column()
        fun renderTypes() {
            results.removeAllViews()
            val types = profiles.groupBy { it.type }.values
                .filter { protocolQuery.isBlank() || it.first().displayType().contains(protocolQuery, true) }
                .sortedBy { it.first().displayType() }
            for (type in types) {
                val profile = type.first()
                results.add(card(
                    profile.displayType(), getString(R.string.alink_route_count, type.size), AlinkIcon.LAYERS,
                    selected = automatic && preferences.protocol == profile.type, enabled = !locked,
                ) { chooseProtocol(profile.type) }, 8)
            }
            if (types.isEmpty() && !loading) results.add(text(getString(
                if (protocolQuery.isBlank()) R.string.alink_ref_protocol_empty else R.string.alink_ref_search_empty,
            ), 13, AlinkPalette.muted), 12)
        }
        body.add(searchField(R.string.alink_ref_search_protocols, protocolQuery) { query ->
            protocolQuery = query
            renderTypes()
        }, 10)
        body.add(card(
            getString(R.string.alink_ref_protocol_auto), getString(R.string.alink_ref_protocol_hint), AlinkIcon.BOLT,
            selected = automatic && preferences.protocol.isBlank(), enabled = !locked && profiles.isNotEmpty(),
        ) { chooseProtocol("") }, 13)
        body.add(label(getString(R.string.alink_ref_protocol_manual)), 15)
        renderTypes()
        body.add(results)
        if (locked && state != State.Idle) body.add(text(getString(R.string.alink_routes_locked), 12, AlinkPalette.muted), 11)
    }

    private fun chooseProtocol(type: String) {
        if (selectionLocked()) return
        savePreference {
            DataStore.alinkProtocol = type
            DataStore.alinkAutomatic = true
            if (DataStore.rememberEnable) AlinkProfiles.prepareSelection()
        }
    }

    private fun trafficDescription() = getString(when (preferences.traffic) {
        AlinkTrafficMode.AUTO -> R.string.alink_ref_smart_info
        AlinkTrafficMode.FULL -> R.string.alink_ref_full_info
        AlinkTrafficMode.MANUAL -> R.string.alink_ref_apps_info
        AlinkTrafficMode.DOMAIN -> R.string.alink_ref_domains_info
    })

    private fun drawRouting(): Unit = with(ui) {
        val mode = preferences.traffic
        val enabled = !settingsLoading && !changing && !waiting && state != State.Connecting && state != State.Stopping
        body.add(card(getString(R.string.alink_ref_smart), trafficDescription(), AlinkIcon.ROUTE, highlighted = true), 13)
        body.add(label(getString(R.string.alink_ref_routing_mode)), 16)
        body.add(card(
            getString(R.string.alink_ref_smart), getString(R.string.alink_ref_smart_info), AlinkIcon.ROUTE,
            selected = mode == AlinkTrafficMode.AUTO, enabled = enabled,
        ) { saveTraffic(AlinkTrafficMode.AUTO) }, 8)
        if (mode == AlinkTrafficMode.AUTO) {
            body.add(card(getString(R.string.alink_smart_apps), getString(R.string.alink_smart_apps_hint),
                AlinkIcon.SMARTPHONE, enabled = enabled) {
                appQuery = ""
                showPage(Page.SMART_APPS)
            }, 8)
        }
        body.add(card(
            getString(R.string.alink_traffic_full), getString(R.string.alink_ref_full_info), AlinkIcon.SHIELD,
            selected = mode == AlinkTrafficMode.FULL, enabled = enabled,
        ) { saveTraffic(AlinkTrafficMode.FULL) }, 8)
        body.add(card(
            getString(R.string.alink_ref_apps), getString(R.string.alink_ref_apps_info), AlinkIcon.SMARTPHONE,
            selected = mode == AlinkTrafficMode.MANUAL,
        ) { appQuery = ""; showPage(Page.APP_RULES) }, 8)
        body.add(card(
            getString(R.string.alink_ref_domains), getString(R.string.alink_ref_domains_info), AlinkIcon.GLOBE,
            selected = mode == AlinkTrafficMode.DOMAIN, enabled = enabled,
        ) { saveTraffic(AlinkTrafficMode.DOMAIN) }, 8)
        body.add(text(getString(R.string.alink_ref_routing_inherit), 11, AlinkPalette.muted), 14)
    }

    private fun loadApps() {
        if (appsLoading) return
        appsLoading = true
        lifecycleScope.launch {
            try {
                val (installedApps, installedBrowsers) = withContext(Dispatchers.IO) {
                    val installed = AlinkRouting.installedPackages()
                    @Suppress("DEPRECATION")
                    packageManager.getInstalledApplications(0).filter { it.packageName in installed }
                        .map { it.packageName to it.loadLabel(packageManager).toString() }
                        .sortedWith(compareBy({ it.second.lowercase() }, { it.first })) to AlinkRouting.installedBrowsers()
                }
                apps = installedApps
                browsers = installedBrowsers
            } finally {
                appsLoading = false
                if (page == Page.APP_RULES || page == Page.SMART_APPS) redrawInPlace()
            }
        }
    }

    private fun drawAppRules(smart: Boolean): Unit = with(ui) {
        val enabled = !settingsLoading && !appsLoading && !changing && !waiting &&
            state != State.Connecting && state != State.Stopping
        val selected = if (smart) AlinkRouting.smartSelection(browsers, preferences.smartOverrides) else preferences.manual
        val results = column()
        fun renderApps() {
            results.removeAllViews()
            val members = apps.filter { (id, name) -> appQuery.isBlank() || id.contains(appQuery, true) || name.contains(appQuery, true) }
            for ((id, name) in members) {
                val vpn = id in selected
                val detail = if (smart && id in browsers) getString(R.string.alink_browser_label, id) else id
                val status = getString(if (vpn) R.string.alink_ref_via_vpn else R.string.alink_ref_direct)
                results.add(card(name, "$status · $detail", AlinkIcon.SMARTPHONE, enabled = enabled,
                    toggle = vpn, accent = if (vpn) AlinkPalette.cyan else AlinkPalette.muted,
                ) {
                    if (smart) saveTraffic(AlinkTrafficMode.AUTO, smartChange = id to !vpn)
                    else saveTraffic(AlinkTrafficMode.MANUAL, manual = (if (vpn) selected - id else selected + id).toList())
                }.apply { minimumHeight = dp(63) }, 8)
            }
            if (members.isEmpty() && !appsLoading) results.add(text(getString(R.string.alink_ref_search_empty), 13, AlinkPalette.muted), 12)
        }
        body.add(searchField(R.string.alink_ref_search_apps, appQuery) { query ->
            appQuery = query
            renderApps()
        }, 10)
        body.add(card(
            getString(if (smart) R.string.alink_smart_apps else R.string.alink_ref_apps_info),
            getString(if (smart) R.string.alink_smart_apps_detail else R.string.alink_ref_routing_inherit),
            AlinkIcon.ROUTE, highlighted = true,
        ), 13)
        renderApps()
        body.add(results)
    }

    private fun drawProfiles(): Unit = with(ui) {
        body.add(label(getString(R.string.alink_ref_connections)), 13)
        if (profiles.isEmpty() && sources.isEmpty() && !loading) {
            body.add(text(getString(R.string.alink_routes_empty), 13, AlinkPalette.muted), 8)
        }
        for (profile in profiles) {
            body.add(card(
                profile.displayName(), profile.displayType(), AlinkIcon.SHIELD,
                selected = !automatic && selectedId == profile.id,
            ) { showProfile(profile) }, 8)
        }
        for (source in sources) {
            val busy = source.id in subscriptionStates
            body.add(card(source.displayName(), getString(
                if (busy) R.string.alink_source_updating else R.string.alink_sources,
            ), AlinkIcon.REFRESH, enabled = !busy) { showSource(source) }, 8)
        }
        body.add(label(getString(R.string.alink_action_add)), 18)
        body.add(card(getString(R.string.alink_ref_import_text), getString(R.string.alink_add_help), AlinkIcon.LINK) {
            showPage(Page.IMPORT)
        }, 8)
        body.add(card(getString(R.string.alink_ref_import_qr), getString(R.string.alink_ref_import_qr_hint), AlinkIcon.QR) {
            scan.launch(Intent(this@AlinkActivity, ScannerActivity::class.java).putExtra(ScannerActivity.EXTRA_RETURN_SCAN, true))
        }, 8)
        body.add(card(getString(R.string.alink_ref_import_file), getString(R.string.alink_ref_import_file_hint), AlinkIcon.FILE) {
            showPage(Page.IMPORT)
            openProfileFile()
        }, 8)
        body.add(card(getString(R.string.alink_ref_import_paste), getString(R.string.alink_ref_import_paste_hint), AlinkIcon.COPY) {
            val clipboard = getSystemService(android.content.ClipboardManager::class.java)
            val preset = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@AlinkActivity)
            if (preset.isNullOrBlank()) showMessage(R.string.alink_import_failed)
            else openImport(preset.toString())
        }, 8)
        body.add(card(
            getString(R.string.alink_ref_import_local), getString(R.string.alink_ref_import_local_hint),
            AlinkIcon.LOCK, highlighted = true,
        ), 20)
    }

    private fun showProfile(profile: ProxyEntity) {
        if (sources.any { it.id == profile.groupId } || selectionLocked()) {
            showServer(profile)
            return
        }
        MaterialAlertDialogBuilder(this).setTitle(profile.displayName()).setItems(
            arrayOf(getString(R.string.alink_choose_server), getString(R.string.alink_action_remove)),
        ) { _, index ->
            if (index == 0) chooseServer(profile) else removeProfile(profile)
        }.show()
    }

    private fun showSource(source: ProxyGroup) {
        val locked = selectionLocked()
        val actions = listOf(R.string.alink_action_refresh, R.string.alink_action_remove)
            .filter { !locked || it != R.string.alink_action_remove }
        MaterialAlertDialogBuilder(this).setTitle(source.displayName())
            .setItems(actions.map { getString(it) }.toTypedArray()) { _, which ->
                if (actions[which] == R.string.alink_action_remove) removeSource(source)
                else SubscriptionClient.refreshGroup(source.id, showDiff = false)
            }.show()
    }

    private fun drawSettings(): Unit = with(ui) {
        val ready = !settingsLoading && !changing
        body.add(label(getString(R.string.alink_ref_main_settings)), 10)
        body.add(card(getString(R.string.alink_ref_boot), getString(R.string.alink_ref_boot_hint), AlinkIcon.BOLT,
            toggle = preferences.boot, enabled = ready) {
            savePreference {
                val enabled = !DataStore.rememberEnable
                DataStore.rememberEnable = enabled
                BootReceiver.enabled = enabled
                if (enabled && DataStore.alinkAutomatic) AlinkProfiles.prepareSelection()
            }
        }, 10)
        body.add(card(getString(R.string.alink_ref_recovery), getString(R.string.alink_ref_recovery_hint), AlinkIcon.REFRESH,
            toggle = preferences.recover, enabled = ready) {
            savePreference(reload = true) {
                DataStore.alinkRecover = !DataStore.alinkRecover
                if (DataStore.alinkAutomatic) AlinkProfiles.prepareSelection()
            }
        }, 8)
        body.add(card(getString(R.string.alink_ref_routing), trafficDescription(), AlinkIcon.ROUTE) {
            routingBack = Page.SETTINGS
            showPage(Page.ROUTING)
        }, 8)
        body.add(label(getString(R.string.alink_ref_personal)), 25)
        body.add(card(getString(R.string.alink_ref_appearance), getString(R.string.alink_ref_dark), AlinkIcon.SUN) {
            MaterialAlertDialogBuilder(this@AlinkActivity).setTitle(R.string.alink_ref_appearance)
                .setMessage(R.string.alink_ref_dark).setPositiveButton(android.R.string.ok, null).show()
        }, 10)
        body.add(notificationsCard(), 8)
        body.add(label(getString(R.string.alink_ref_tools)), 25)
        body.add(card(getString(R.string.alink_ref_diagnostics), getString(R.string.alink_ref_diagnostics_hint), AlinkIcon.ACTIVITY) {
            showPage(Page.DIAGNOSTICS)
        }, 10)
        body.add(card(getString(R.string.alink_ref_expert), getString(R.string.alink_ref_expert_hint), AlinkIcon.TERMINAL) {
            showPage(Page.EXPERT)
        }, 8)
        if (!BuildConfig.IN_APP_UPDATER) return@with
        body.add(label(getString(R.string.alink_ref_updates)), 25)
        body.add(card(getString(R.string.alink_ref_update_auto), getString(R.string.alink_ref_update_auto_hint), AlinkIcon.REFRESH,
            toggle = preferences.autoUpdate, enabled = ready) {
            savePreference {
                DataStore.updateCheckAuto = !DataStore.updateCheckAuto
                UpdateScheduler.schedule(enabled = DataStore.updateCheckAuto, restart = true)
            }
        }, 10)
        body.add(card(getString(R.string.alink_ref_update_prefetch), getString(R.string.alink_ref_update_prefetch_hint), AlinkIcon.UPLOAD,
            toggle = preferences.prefetchUpdate, enabled = ready && preferences.autoUpdate) {
            savePreference {
                DataStore.alinkUpdatePrefetch = !DataStore.alinkUpdatePrefetch
                UpdateScheduler.schedule(restart = true)
            }
        }, 8)
        body.add(card(
            getString(R.string.alink_github_channel), getString(
                if (preferences.githubUpdate) R.string.alink_github_saved else R.string.alink_github_needed,
            ), AlinkIcon.LOCK, enabled = ready,
        ) { editGitHubCredential() }, 8)
        body.add(card(
            getString(R.string.alink_custom_channel), getString(
                if (preferences.customUpdate) R.string.alink_ref_update_channel_ready else R.string.alink_custom_channel_default,
            ), AlinkIcon.SERVER, enabled = ready,
        ) { editUpdateChannel() }, 8)
        body.add(card(
            getString(R.string.update_check), getString(R.string.alink_ref_update_check_version, BuildConfig.VERSION_NAME), AlinkIcon.SEARCH,
            enabled = ready,
        ) {
            if (preferences.customUpdate || preferences.githubUpdate) UpdateActivity.start(this@AlinkActivity)
            else editGitHubCredential(checkAfter = true)
        }, 8)
    }

    private fun notificationsCard(): LinearLayout = ui.card(
        getString(R.string.alink_ref_notifications), getString(R.string.alink_ref_notices_hint), AlinkIcon.BELL,
        toggle = NotificationManagerCompat.from(this).areNotificationsEnabled(),
    ) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !notificationRequested) {
            notificationRequested = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else openSystem(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
    }

    private fun openSystem(action: String) {
        runCatching {
            startActivity(Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }.onFailure { showMessage(R.string.alink_ref_diagnostics_unavailable) }
    }

    private fun drawDiagnostics(): Unit = with(ui) {
        val result = diagnosticsLatency
        val color = when {
            result == null -> AlinkPalette.cyan
            result > 0 && state.connected -> AlinkPalette.mint
            else -> AlinkPalette.amber
        }
        body.add(centered(if (result != null && result > 0) AlinkIcon.CHECK else AlinkIcon.ACTIVITY, color, 101), 35)
        body.add(centeredText(when {
            result == null -> R.string.alink_ref_diagnostics_pending
            result > 0 && state.connected -> R.string.alink_ref_status_on
            else -> R.string.alink_ref_diagnostics_unavailable
        }, 20), 11)
        body.add(label(getString(R.string.alink_ref_diagnostics_checks)), 27)
        for ((name, detail) in diagnosticRows()) body.add(card(name, detail, AlinkIcon.INFO).apply {
            minimumHeight = dp(60)
        }, 8)
        val actions = row()
        actions.addView(button(getString(R.string.alink_ref_diagnostics_run), primary = true, click = ::checkConnection)
            .apply { isEnabled = !diagnosticsRunning }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(button(getString(R.string.alink_ref_diagnostics_copy), click = ::copyDiagnostics),
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        body.add(actions, 19)
    }

    private fun diagnosticRows(): List<Pair<String, String>> {
        fun result(id: Int) = getString(id)
        val latency = diagnosticsLatency
        return listOf(
            result(R.string.alink_ref_diagnostics_transport) to result(
                if (state.connected) R.string.alink_ref_permission_vpn else R.string.alink_ref_status_off,
            ),
            result(R.string.alink_ref_diagnostics_internet) to when {
                diagnosticsRunning -> result(R.string.alink_probe_wait)
                latency == null -> result(R.string.alink_ref_diagnostics_pending)
                latency > 0 -> getString(R.string.alink_probe_ms, latency)
                else -> result(R.string.alink_ref_diagnostics_unavailable)
            },
            result(R.string.alink_ref_diagnostics_dns) to result(R.string.alink_ref_diagnostics_dns_hint),
            result(R.string.alink_ref_routing) to trafficDescription(),
            result(R.string.alink_ref_diagnostics_redundancy) to
                getString(R.string.alink_ref_diagnostics_redundancy_count, selector.membersQualified),
        )
    }

    private fun checkConnection() {
        if (diagnosticsRunning) return
        val service = connection.service
        if (!state.connected || service == null) {
            diagnosticsLatency = -1
            redrawInPlace()
            return
        }
        diagnosticsRunning = true
        redrawInPlace()
        val generation = healthGeneration
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { service.urlTest() }.getOrDefault(-1) }
            diagnosticsRunning = false
            diagnosticsLatency = if (generation == healthGeneration && state.connected) result else -1
            if (page == Page.DIAGNOSTICS) redrawInPlace()
        }
    }

    private fun copyDiagnostics() {
        if (SagerNet.trySetPrimaryClip(diagnosticRows().joinToString("\n") { (title, result) -> "$title — $result" })) {
            showMessage(R.string.alink_ref_diagnostics_copied)
        }
    }

    private fun drawExpert(): Unit = with(ui) {
        val ready = !settingsLoading && !changing
        body.add(card(getString(R.string.alink_ref_expert_hint), getString(R.string.alink_ref_expert_warning), AlinkIcon.SHIELD_ALERT,
            highlighted = true, accent = AlinkPalette.amber), 12)
        body.add(label(getString(R.string.alink_ref_expert_network)), 18)
        body.add(card("TUN", getString(R.string.alink_ref_expert_tun), AlinkIcon.SHIELD, toggle = true), 9)
        body.add(card(getString(R.string.alink_ref_expert_proxy), getString(R.string.alink_ref_expert_proxy_hint),
            AlinkIcon.GLOBE, toggle = false, enabled = false), 8)
        body.add(card("IPv6", getString(R.string.alink_ref_expert_ipv6), AlinkIcon.ROUTE, toggle = preferences.ipv6, enabled = ready) {
            savePreference(reload = true) { DataStore.alinkIpv6 = !DataStore.alinkIpv6 }
        }, 8)
        body.add(label(getString(R.string.alink_ref_expert_more)), 19)
        body.add(card("DNS", getString(R.string.alink_ref_expert_dns), AlinkIcon.GLOBE, enabled = ready) {
            editValue(R.string.alink_ref_expert_dns_hint, preferences.dns, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI) { value ->
                if (value.isNotBlank() && DnsServers.dnsAddressListProblem(value).isNotEmpty()) false
                else { savePreference(reload = true) { DataStore.alinkRemoteDns = value }; true }
            }
        }, 9)
        body.add(card("MTU", getString(R.string.alink_ref_expert_mtu, preferences.mtu), AlinkIcon.ACTIVITY, enabled = ready) {
            editValue(R.string.alink_ref_expert_mtu_hint, preferences.mtu.toString(), InputType.TYPE_CLASS_NUMBER) { value ->
                val mtu = value.toIntOrNull()?.takeIf { it in 1280..10000 }
                if (mtu == null) false else { savePreference(reload = true) { DataStore.vpnMtu = mtu }; true }
            }
        }, 8)
        body.add(card(getString(R.string.alink_ref_expert_log), getString(R.string.alink_ref_expert_log_hint), AlinkIcon.TERMINAL) {
            showPage(Page.DIAGNOSTICS)
        }, 8)
    }

    private fun searchField(hint: Int, value: String, search: (String) -> Unit) = with(ui) {
        row().apply {
            background = box(AlinkPalette.panel, 13, AlinkPalette.edge)
            setPadding(dp(12), 0, dp(12), 0)
            addView(icon(AlinkIcon.SEARCH), LinearLayout.LayoutParams(dp(18), dp(18)))
            addView(EditText(this@AlinkActivity).apply {
                background = null
                setTextColor(AlinkPalette.ink)
                setHintTextColor(AlinkPalette.muted)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setSingleLine(true)
                setHint(hint)
                setText(value)
                minimumHeight = dp(48)
                doAfterTextChanged { search(it?.toString().orEmpty().trim()) }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        }
    }

    private fun editValue(title: Int, value: String, type: Int, save: (String) -> Boolean) {
        val input = EditText(this).apply {
            inputType = type
            setSingleLine(true)
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setText(value)
            setSelection(length())
        }
        val field = ui.column().apply {
            setPadding(ui.dp(22), 0, ui.dp(22), 0)
            addView(input)
        }
        val dialog = MaterialAlertDialogBuilder(this).setTitle(title).setView(field)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null).show()
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (save(input.text.toString().trim())) dialog.dismiss()
            else input.error = getString(R.string.alink_ref_expert_invalid)
        }
    }

    private fun savePreference(reload: Boolean = false, save: suspend () -> Unit) {
        if (changing) return
        changing = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { save() }
                if (reload && state.connected) SagerNet.reloadService()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showMessage(R.string.alink_storage_error)
            } finally {
                changing = false
                refreshLibrary()
            }
        }
    }

    private fun redrawInPlace() {
        val offset = scroll.scrollY
        drawPage()
        scroll.post { scroll.scrollTo(0, offset) }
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

    private fun saveTraffic(mode: AlinkTrafficMode, manual: List<String>? = null, smartChange: Pair<String, Boolean>? = null) {
        if (waiting || changing || state == State.Connecting || state == State.Stopping) return
        changing = true
        lifecycleScope.launch {
            try {
                val canStart = withContext(Dispatchers.IO) {
                    if (manual != null) DataStore.alinkManualPackages = manual
                    smartChange?.let { (id, included) ->
                        DataStore.alinkSmartOverrides = AlinkSmartOverrides.set(DataStore.alinkSmartOverrides, id, included)
                    }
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

    private fun editGitHubCredential(checkAfter: Boolean = false) {
        val field = EditText(this).apply {
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled = false
            setHint(R.string.alink_github_token)
        }
        val builder = MaterialAlertDialogBuilder(this).setTitle(R.string.alink_github_channel)
            .setMessage(R.string.alink_github_setup).setView(field)
            .setPositiveButton(R.string.alink_github_save, null).setNegativeButton(android.R.string.cancel, null)
        if (preferences.githubUpdate) {
            builder.setNeutralButton(R.string.alink_github_remove) { _, _ ->
                savePreference {
                    PrivateGitHubUpdates.remove(this@AlinkActivity)
                    UpdateScheduler.schedule(restart = true)
                }
            }
        } else {
            builder.setNeutralButton(R.string.alink_github_create) { _, _ -> launchCustomTab(PrivateGitHubUpdates.TOKEN_SETTINGS) }
        }
        val dialog = builder.create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnDismissListener { field.text.clear() }
        dialog.show()
        val save = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
        save.setOnClickListener {
            val value = field.text.toString().trim()
            if (!PrivateGitHubUpdates.tokenFormat.matches(value)) {
                field.error = getString(R.string.alink_github_invalid_token)
                return@setOnClickListener
            }
            save.isEnabled = false
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { PrivateGitHubUpdates.save(this@AlinkActivity, value) }
                    dialog.dismiss()
                    refreshLibrary()
                    UpdateScheduler.schedule(restart = true)
                    if (checkAfter) UpdateActivity.start(this@AlinkActivity)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    save.isEnabled = true
                    field.error = getString(R.string.alink_storage_error)
                }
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
        val dialog = MaterialAlertDialogBuilder(this@AlinkActivity).setTitle(R.string.alink_custom_channel)
            .setMessage(R.string.alink_custom_channel_hint).setView(urlField)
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
                refreshLibrary()
                UpdateScheduler.schedule(restart = true)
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
                    if (id == null && DataStore.rememberEnable) AlinkProfiles.prepareSelection()
                }
                if (id != null) selectedId = id
                automatic = id == null
                if (id != null) showPage(Page.TUNNEL) else updateTunnel()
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

    private fun drawImport(): Unit = with(ui) {
        body.add(text(getString(R.string.alink_add_help), 13, AlinkPalette.muted), 12)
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
        body.add(button(getString(R.string.alink_action_file), click = ::openProfileFile), 8)
    }

    private fun receiveLink(intent: Intent?) {
        val payload = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            else -> null
        } ?: return
        openImport(payload)
    }

    private fun openProfileFile() = openFile.launch(arrayOf("text/*", "application/json", "application/octet-stream"))

    private fun openImport(payload: String) {
        if (payload.length !in 1..MAX_IMPORT_CHARS) {
            showMessage(R.string.alink_import_failed)
            return
        }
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
            if (result != R.string.alink_import_failed && page == Page.IMPORT) showPage(Page.PROFILES)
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
                        Preferences(
                            introduced = DataStore.alinkIntroDone,
                            boot = DataStore.rememberEnable,
                            recover = DataStore.alinkRecover,
                            protocol = DataStore.alinkProtocol,
                            favorites = DataStore.alinkFavoriteIds.toSet(),
                            traffic = AlinkRouting.trafficMode(),
                            manual = DataStore.alinkManualPackages.toSet(),
                            smartOverrides = DataStore.alinkSmartOverrides,
                            autoUpdate = DataStore.updateCheckAuto,
                            prefetchUpdate = DataStore.alinkUpdatePrefetch,
                            customUpdate = UpdateChecker.customEndpoint().isNotBlank(),
                            githubUpdate = PrivateGitHubUpdates.isConfigured(this@AlinkActivity),
                            ipv6 = DataStore.alinkIpv6,
                            mtu = DataStore.vpnMtu,
                            dns = DataStore.alinkRemoteDns,
                        ),
                    )
                }
                profiles = library.profiles
                sources = library.sources
                automatic = library.automatic
                selectedId = library.selectedId
                val firstLoad = settingsLoading
                preferences = library.preferences
                loading = false
                settingsLoading = false
                if (firstLoad && !preferences.introduced && profiles.isEmpty() && sources.isEmpty() && page == Page.TUNNEL) {
                    showPage(Page.WELCOME)
                } else when (page) {
                    Page.TUNNEL -> updateTunnel()
                    Page.WELCOME, Page.IMPORT -> Unit
                    else -> redrawInPlace()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showMessage(R.string.alink_storage_error)
            }
        }
    }

    private fun toggleVpn() {
        if (changing || state == State.Stopping || requestingConsent) return
        if (waiting || state.canStop) {
            pendingStart?.cancel()
            finishWaiting()
            SagerNet.stopService()
            return
        }
        if (profiles.isEmpty()) {
            showPage(Page.PROFILES)
            return
        }
        if (state != State.Stopped) return
        waiting = true
        message = null
        updateMessage()
        updateTunnel()
        pendingStart = lifecycleScope.launch {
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
            hasCheckedHealth = false
            healthLatency = 0
            speedBps = -1
            diagnosticsLatency = null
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
        if (changed && page in listOf(Page.ROUTES, Page.PROTOCOLS, Page.DIAGNOSTICS)) redrawInPlace()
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

    override fun cbSpeedUpdate(stats: SpeedDisplayData) {
        speedBps = stats.rxRateProxy
        if (page == Page.TUNNEL) updateTunnel()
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
        if (page == Page.TUNNEL) updateTunnel()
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
