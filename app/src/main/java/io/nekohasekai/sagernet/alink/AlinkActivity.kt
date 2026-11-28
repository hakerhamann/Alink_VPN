package io.nekohasekai.sagernet.alink

import android.animation.ValueAnimator
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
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
import com.google.android.material.bottomsheet.BottomSheetDialog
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
import io.nekohasekai.sagernet.ui.AlinkHealth
import io.nekohasekai.sagernet.ui.AlinkProfiles
import io.nekohasekai.sagernet.ui.profiles.SubscriptionInfoCard
import io.nekohasekai.sagernet.utils.AlwaysOnVpn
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
        WELCOME, PERMISSIONS, TUNNEL, ROUTES, PROTOCOLS, ROUTING, APP_RULES, SMART_APPS, PROFILES, SUBSCRIPTIONS, SETTINGS, DIAGNOSTICS, EXPERT, ABOUT, IMPORT;

        val tab: Page? get() = when (this) {
            WELCOME, PERMISSIONS, IMPORT -> null
            ROUTES, PROTOCOLS -> PROFILES
            ROUTING, APP_RULES, SMART_APPS, DIAGNOSTICS, EXPERT, ABOUT -> SETTINGS
            else -> this
        }
    }

    private enum class ServerFilter { AUTO, FAVORITES, ALL }

    private val destinations = listOf(
        Triple(Page.SUBSCRIPTIONS, R.string.liquid_subscriptions, AlinkIcon.SPARK),
        Triple(Page.PROFILES, R.string.alink_ref_profiles, AlinkIcon.LAYERS),
        Triple(Page.SETTINGS, R.string.alink_ref_settings, AlinkIcon.SETTINGS),
    )

    private val ui by lazy { AlinkSurface(this) }
    private val liquidSettings by lazy { LiquidSettings(this) }
    private val backdrop = LiquidBackdrop()
    private var liquidFrame = LiquidFrame()
    @Suppress("DEPRECATION")
    private val motion by lazy {
        SpatialMotionController(this, liquidSettings, { windowManager.defaultDisplay.rotation }) { frame ->
            liquidFrame = frame
            backdrop.light(frame)
            dashboard?.light(frame)
            ui.light(frame)
        }
    }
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
    private var receiveBps = -1L
    private var sendBps = -1L
    private var connectedAt = 0L
    private var switching = false
    private var directionEpoch = 0
    private var lockdown = AlwaysOnVpn.State.UNKNOWN
    private var changingImportFrom = Page.PROFILES
    private val sourceErrors = mutableSetOf<Long>()
    private val directions = mutableMapOf<LiquidDirection, DirectionReading>()
    private var regionSheet: (() -> Unit)? = null
    private var settingsLoading = true
    private var preferences = Preferences()
    private var serverFilter = ServerFilter.AUTO
    private var serverQuery = ""
    private var protocolQuery = ""
    private var appQuery = ""
    private var routingBack = Page.SETTINGS
    private var profileSelectionBack = Page.TUNNEL
    private var diagnosticsBack = Page.SETTINGS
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
    private lateinit var tabs: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private lateinit var banner: TextView
    private var dashboard: LiquidDashboard? = null
    private var input: EditText? = null

    private data class DirectionReading(val health: DirectionHealth, val at: Long = 0L, val latency: Long = 0L,
                                        val checking: Boolean = false)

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
        profileSelectionBack = if (savedInstanceState?.getBoolean("selectionFromProfiles") == true) Page.PROFILES else Page.TUNNEL
        diagnosticsBack = if (savedInstanceState?.getBoolean("diagnosticsFromHome") == true) Page.TUNNEL else Page.SETTINGS
        protocolBack = if (savedInstanceState?.getBoolean("protocolFromHome") == true) Page.TUNNEL else Page.ROUTES
        changingImportFrom = if (savedInstanceState?.getBoolean("importFromSubscriptions") == true) Page.SUBSCRIPTIONS else Page.PROFILES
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
                            switching = selector.selectedId > 0
                            resetDirections()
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
                        if (it.error) {
                            sourceErrors.add(it.gid)
                            showMessage(R.string.alink_source_failed)
                        } else sourceErrors.remove(it.gid)
                        if (!it.reload) refreshLibrary()
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                TestSessionClient.state.collect { next ->
                    probe = next
                    if (page == Page.ROUTES || page == Page.PROFILES) {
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
                        switching = false
                        updateTunnel()
                    }
                    for (tick in 0 until 30) {
                        if (generation != healthGeneration) break
                        delay(500)
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    if (page == Page.TUNNEL && state.connected) {
                        updateTunnel()
                        for (side in LiquidDirection.entries) {
                            val reading = directions[side]
                            if (reading == null || (!reading.checking &&
                                    System.currentTimeMillis() - reading.at >= 60_000)) {
                                launch { checkDirection(side) }
                            }
                        }
                    }
                    delay(1000)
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
        outState.putBoolean("selectionFromProfiles", profileSelectionBack == Page.PROFILES)
        outState.putBoolean("diagnosticsFromHome", diagnosticsBack == Page.TUNNEL)
        outState.putBoolean("protocolFromHome", protocolBack == Page.TUNNEL)
        outState.putBoolean("requestingConsent", requestingConsent)
        outState.putBoolean("importFromSubscriptions", changingImportFrom == Page.SUBSCRIPTIONS)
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

    override fun onResume() {
        super.onResume()
        lockdown = AlwaysOnVpn.state()
        motion.start()
        updateTunnel()
    }

    override fun onPause() {
        healthGeneration++
        motion.stop()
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
        root = column().apply { background = backdrop }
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
            background = glass(LiquidShape.TRACK, AlinkPalette.amber)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        root.add(banner)
        val footer = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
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
        if (target == Page.ROUTES && page in setOf(Page.PROFILES, Page.TUNNEL)) profileSelectionBack = page
        if (target == Page.DIAGNOSTICS && page != Page.DIAGNOSTICS) {
            diagnosticsBack = if (page == Page.TUNNEL) Page.TUNNEL else Page.SETTINGS
        }
        if (target == Page.IMPORT && page != Page.IMPORT) {
            changingImportFrom = if (page == Page.SUBSCRIPTIONS) Page.SUBSCRIPTIONS else Page.PROFILES
        }
        val animate = target != page && liquidSettings.ornaments && ValueAnimator.areAnimatorsEnabled() &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        page = target
        message = null
        updateMessage()
        scroll.scrollTo(0, 0)
        drawPage()
        body.animate().cancel()
        body.alpha = if (animate) .65f else 1f
        body.translationY = if (animate) ui.dp(8).toFloat() else 0f
        if (animate) body.animate().translationY(0f).alpha(1f).setDuration(195L).start()
        if (page == Page.APP_RULES || page == Page.SMART_APPS) loadApps()
    }

    private fun goBack() {
        when (page) {
            Page.WELCOME, Page.TUNNEL -> finish()
            Page.PERMISSIONS -> showPage(Page.WELCOME)
            Page.PROFILES, Page.SUBSCRIPTIONS, Page.SETTINGS -> showPage(Page.TUNNEL)
            Page.ROUTES -> showPage(profileSelectionBack)
            Page.PROTOCOLS -> showPage(protocolBack)
            Page.ROUTING -> showPage(routingBack)
            Page.APP_RULES, Page.SMART_APPS -> showPage(Page.ROUTING)
            Page.DIAGNOSTICS -> showPage(diagnosticsBack)
            Page.EXPERT, Page.ABOUT -> showPage(Page.SETTINGS)
            Page.IMPORT -> showPage(changingImportFrom)
        }
    }

    private fun drawPage(): Unit = with(ui) {
        body.removeAllViews()
        val inset = if (page == Page.TUNNEL) dp(7) else dp(18)
        body.setPadding(inset, 0, inset, if (page == Page.TUNNEL) 0 else dp(18))
        dashboard = null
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
            Page.SUBSCRIPTIONS -> drawSubscriptions()
            Page.ABOUT -> drawAbout()
            Page.SETTINGS -> drawSettings()
            Page.DIAGNOSTICS -> drawDiagnostics()
            Page.EXPERT -> drawExpert()
            Page.IMPORT -> drawImport()
        }
    }

    private fun drawNavigation(): Unit = with(ui) {
        toolbar.removeAllViews()
        toolbar.setPadding(dp(16), dp(4), dp(13), dp(if (page == Page.TUNNEL) 1 else 12))
        val title = when (page) {
            Page.WELCOME -> null
            Page.TUNNEL -> R.string.app_name
            Page.ROUTES -> R.string.alink_tab_routes
            Page.PROFILES -> R.string.alink_ref_profiles
            Page.SUBSCRIPTIONS -> R.string.liquid_subscriptions
            Page.ABOUT -> R.string.liquid_about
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
            val home = page == Page.TUNNEL
            val side = if (home) icon(AlinkIcon.BRAND, AlinkPalette.titanium)
                else iconButton(AlinkIcon.BACK, getString(R.string.alink_ref_back), ::goBack)
            toolbar.addView(side, LinearLayout.LayoutParams(dp(if (home) 50 else 48), dp(48)))
            val header = if (home) android.text.SpannableString(getString(R.string.app_name)).apply {
                val mark = indexOf("VPN")
                if (mark >= 0) setSpan(android.text.style.ForegroundColorSpan(AlinkPalette.copper), mark, length, 0)
            } else getString(title)
            toolbar.addView(text(header, if (home) 22 else 19, strong = true).apply {
                gravity = if (home) Gravity.START or Gravity.CENTER_VERTICAL else Gravity.CENTER
                if (home) setPadding(dp(12), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            val action = when (page) {
                Page.TUNNEL -> iconButton(AlinkIcon.TUNE, getString(R.string.alink_ref_settings)) { showPage(Page.SETTINGS) }
                Page.ROUTES -> iconButton(AlinkIcon.SEARCH, getString(R.string.alink_ref_search)) { search(R.string.alink_ref_search_servers, serverQuery) { serverQuery = it } }
                Page.PROTOCOLS -> iconButton(AlinkIcon.INFO, getString(R.string.alink_ref_protocols)) {
                    liquidDialog().setTitle(R.string.alink_ref_protocols)
                        .setMessage(R.string.alink_ref_protocol_hint).setPositiveButton(android.R.string.ok, null).show()
                }
                Page.PROFILES, Page.SUBSCRIPTIONS -> iconButton(AlinkIcon.PLUS, getString(R.string.alink_action_add)) { showPage(Page.IMPORT) }
                Page.DIAGNOSTICS -> iconButton(AlinkIcon.COPY, getString(R.string.alink_ref_diagnostics_copy), ::copyDiagnostics)
                else -> View(this@AlinkActivity)
            }
            toolbar.addView(action, LinearLayout.LayoutParams(dp(48), dp(48)))
        }

        tabs.removeAllViews()
        val tab = page.tab
        tabs.visibility = if (tab == null) View.GONE else View.VISIBLE
        tabs.setPadding(dp(15), dp(7), dp(15), dp(8))
        if (tab != null) destinations.forEachIndexed { index, (destination, label, glyph) ->
            val active = tab == destination
            val shapes = listOf(LiquidShape.LEFT_DROP, LiquidShape.DROP, LiquidShape.RIGHT_DROP)
            val tint = if (index == 0) AlinkPalette.copper else AlinkPalette.titanium
            val item = column().apply {
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(10), dp(4), dp(9))
                minimumHeight = dp(86)
                isSelected = active
                isFocusable = true
                contentDescription = getString(label)
                background = glass(shapes[index], if (active) AlinkPalette.cyan else tint,
                    strong = active, press = true).apply { intensity = if (active) .61f else .21f }
                addView(icon(glyph, if (active) AlinkPalette.cyan else AlinkPalette.ink), LinearLayout.LayoutParams(dp(24), dp(24)))
                add(text(getString(label), 11, AlinkPalette.ink, active).apply {
                    gravity = Gravity.CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, 5)
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (page != destination) showPage(destination)
                }
            }
            tabs.addView(item, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(4); marginEnd = dp(4) })
        }
    }

    private fun liquidDialog() = MaterialAlertDialogBuilder(this)
        .setBackground(ui.glass(strong = true))

    private fun search(title: Int, current: String, save: (String) -> Unit) {
        editValue(title, current, InputType.TYPE_CLASS_TEXT) { value ->
            save(value)
            scroll.scrollTo(0, 0)
            drawPage()
            true
        }
    }

    private fun drawTunnel() {
        dashboard = LiquidDashboard(this, ui, body,
            toggle = {
                if (state.connected && linkScene() == LinkScene.ERROR) SagerNet.reloadService() else toggleVpn()
            }, profiles = { showPage(Page.ROUTES) }, protocols = { protocolBack = Page.TUNNEL; showPage(Page.PROTOCOLS) },
            diagnostics = { showPage(Page.DIAGNOSTICS) }, lockdown = { openSystem(Settings.ACTION_VPN_SETTINGS) },
            direction = ::showDirection,
        )
        updateTunnel()
    }

    private fun linkScene(): LinkScene {
        val readings = directions.values
        return LinkScene.resolve(
            stopping = state == State.Stopping, waiting = state.started || waiting,
            serviceUp = state.connected, verified = healthy || readings.any { it.health == DirectionHealth.AVAILABLE },
            switching = switching, exhausted = state.connected && selector.active && selector.exhaustedSinceMs > 0,
            recovering = automatic && preferences.recover,
            failed = hasCheckedHealth && !healthy || message == R.string.alink_tunnel_error,
            directionFailed = readings.any { it.health == DirectionHealth.UNAVAILABLE },
        )
    }

    private fun updateTunnel() {
        val view = dashboard ?: return
        val scene = linkScene()
        val running = state.connected
        backdrop.connected = scene == LinkScene.ACTIVE || scene == LinkScene.DEGRADED
        val active = if (running) profiles.firstOrNull { it.id == if (automatic) selector.selectedId else selectedId } else null
        val chosen = if (automatic) null else profiles.firstOrNull { it.id == selectedId }
        val activeName = active?.displayName() ?: selector.selectedName.ifBlank { runningName.orEmpty() }
        val detail = when {
            running && activeName.isNotBlank() -> activeName
            chosen != null -> getString(R.string.liquid_chosen_profile, chosen.displayName())
            else -> getString(R.string.liquid_profile_optimization)
        }
        val duration = if (running && connectedAt > 0L) ((SystemClock.elapsedRealtime() - connectedAt) / 1000).coerceAtLeast(0) else 0L
        view.render(LinkDashboardState(
            scene = scene,
            subtitle = getString(when (scene) {
                LinkScene.OFF -> R.string.liquid_tap_connect
                LinkScene.ACTIVE -> R.string.liquid_access_active
                LinkScene.DEGRADED -> R.string.liquid_degraded_hint
                LinkScene.CONNECTING -> if (automatic) R.string.alink_searching else R.string.alink_verifying
                LinkScene.SWITCHING, LinkScene.RECOVERING -> R.string.liquid_recheck
                LinkScene.ERROR -> R.string.liquid_retry_hint
                LinkScene.STOPPING -> R.string.liquid_ending
            }),
            buttonText = getString(when {
                scene == LinkScene.ERROR -> R.string.alink_ref_orb_retry
                scene == LinkScene.CONNECTING -> R.string.alink_ref_orb_cancel
                state.canStop -> R.string.alink_disconnect
                else -> R.string.alink_connect
            }),
            actionEnabled = state != State.Stopping && (!loading || state.canStop),
            profileTitle = getString(if (automatic) R.string.liquid_auto_profile else R.string.liquid_manual_profile),
            profileDetail = detail,
            protocol = active?.displayType() ?: getString(if (running) R.string.alink_verifying else R.string.liquid_protocol_off),
            profileCount = profiles.size,
            receiving = if (running) receiveBps else 0L,
            sending = if (running) sendBps else 0L,
            ping = if (running) healthLatency else 0,
            seconds = duration,
            leakText = getString(when {
                !running -> R.string.liquid_ready
                preferences.traffic != AlinkTrafficMode.FULL -> R.string.liquid_protected_apps
                else -> R.string.liquid_enabled
            }),
            leakActive = running,
            lockdownText = getString(when (lockdown) {
                AlwaysOnVpn.State.LOCKDOWN -> R.string.liquid_enabled
                AlwaysOnVpn.State.UNKNOWN -> R.string.liquid_system_unknown
                else -> R.string.liquid_disabled
            }),
            lockdownActive = lockdown == AlwaysOnVpn.State.LOCKDOWN,
            ru = directions[LiquidDirection.RU]?.health ?: DirectionHealth.UNKNOWN,
            global = directions[LiquidDirection.GLOBAL]?.health ?: DirectionHealth.UNKNOWN,
        ))
        if (!liquidFrame.animated) view.light(liquidFrame)
        regionSheet?.invoke()
    }

    private fun resetDirections() {
        directionEpoch++
        directions.clear()
    }

    private suspend fun checkDirection(side: LiquidDirection) {
        val previous = directions[side]
        if (!state.connected || previous?.checking == true) return
        val epoch = directionEpoch
        directions[side] = previous?.copy(checking = true) ?: DirectionReading(DirectionHealth.CHECKING, checking = true)
        updateTunnel()
        try {
            val result = AlinkHealth.checkDirection(side == LiquidDirection.GLOBAL)
            if (epoch == directionEpoch && state.connected) {
                directions[side] = DirectionReading(if (result.ok) DirectionHealth.AVAILABLE else DirectionHealth.UNAVAILABLE,
                    System.currentTimeMillis(), result.millis)
            }
        } catch (e: CancellationException) {
            if (epoch == directionEpoch) {
                if (previous == null) directions.remove(side) else directions[side] = previous
            }
            throw e
        } catch (_: Exception) {
            if (epoch == directionEpoch) directions[side] = DirectionReading(DirectionHealth.UNAVAILABLE, System.currentTimeMillis())
        } finally {
            updateTunnel()
        }
    }

    private fun showDirection(side: LiquidDirection) = with(ui) {
        val dialog = BottomSheetDialog(this@AlinkActivity)
        val status = text("", 16, strong = true)
        val result = text("", 12, AlinkPalette.muted)
        val check = button(getString(R.string.alink_ref_diagnostics_run), primary = true) {
            lifecycleScope.launch { checkDirection(side) }
        }
        regionSheet = {
            val reading = directions[side]
            status.setText(if (reading?.checking == true) R.string.alink_probe_wait else when (reading?.health) {
                DirectionHealth.CHECKING -> R.string.alink_probe_wait
                DirectionHealth.AVAILABLE -> R.string.liquid_direction_available
                DirectionHealth.UNAVAILABLE -> R.string.liquid_direction_failed
                else -> if (state.connected) R.string.liquid_direction_unknown else R.string.liquid_direction_off
            })
            result.text = if (reading != null && reading.at > 0L) {
                val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(reading.at))
                if (reading.health == DirectionHealth.AVAILABLE) getString(R.string.liquid_last_probe_ok, time, reading.latency)
                else getString(R.string.liquid_last_probe_failed, time)
            } else getString(R.string.liquid_probe_description)
            check.isEnabled = state.connected && reading?.checking != true
            check.alpha = if (check.isEnabled) 1f else .55f
        }
        dialog.setContentView(column().apply {
            background = glass(tint = if (side == LiquidDirection.RU) AlinkPalette.copper else AlinkPalette.cyan, strong = true)
            setPadding(dp(25), dp(24), dp(25), dp(23))
            add(text(side.name, 24, strong = true))
            add(status, 12)
            add(result, 7)
            add(check, 19)
        })
        dialog.setOnDismissListener { regionSheet = null }
        dialog.show()
        dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.setBackgroundColor(Color.TRANSPARENT)
        regionSheet?.invoke()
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
                val item = text(getString(title), 12, if (active) AlinkPalette.cyan else AlinkPalette.ink, active).apply {
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    background = glass(LiquidShape.CHIP, if (active) AlinkPalette.cyan else AlinkPalette.titanium,
                        strong = active, press = true).apply { intensity = if (active) .6f else .1f }
                    isSelected = active
                    isFocusable = true
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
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
        liquidDialog().setTitle(profile.displayName())
            .setItems(actions.map { it.first }.toTypedArray()) { _, index -> actions[index].second() }.show()
    }

    private fun chooseServer(profile: ProxyEntity) {
        if (selectionLocked()) return
        if (!automatic) {
            setRoute(profile.id)
            return
        }
        liquidDialog().setTitle(profile.displayName())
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
        body.add(card(getString(R.string.alink_tab_routes), getString(R.string.alink_ref_servers_hint), AlinkIcon.LAYERS,
            highlighted = true) { showPage(Page.ROUTES) }, 7)
        body.add(label(getString(R.string.alink_ref_connections)), 13)
        if (profiles.isEmpty() && !loading) {
            body.add(text(getString(R.string.alink_routes_empty), 13, AlinkPalette.muted), 8)
        }
        val activeId = if (state.connected) (if (automatic) selector.selectedId else selectedId) else -1L
        for ((groupId, items) in profiles.groupBy { it.groupId }) {
            sources.firstOrNull { it.id == groupId }?.let { body.add(label(it.displayName(), AlinkPalette.muted), 11) }
            for (profile in items) {
                val active = profile.id == activeId
                val details = probeDetail(profile)
                body.add(card(profile.displayName(), details, AlinkIcon.SHIELD,
                    selected = active || !automatic && selectedId == profile.id, highlighted = active,
                    accent = if (active) AlinkPalette.mint else AlinkPalette.titanium,
                ) { showProfile(profile) }, 8)
            }
        }
        drawImportActions()
    }

    private fun drawSubscriptions(): Unit = with(ui) {
        if (sources.isEmpty() && !loading) body.add(card(getString(R.string.liquid_sources_empty),
            getString(R.string.alink_add_help), AlinkIcon.SPARK, highlighted = true) { showPage(Page.IMPORT) }, 12)
        for (source in sources) {
            val busy = source.id in subscriptionStates
            val info = source.subInfo
            val count = profiles.count { it.groupId == source.id }
            val subtitle = buildList {
                add(resources.getQuantityString(R.plurals.liquid_profiles, count, count))
                if (busy) add(getString(R.string.alink_source_updating))
                else if (source.id in sourceErrors) add(getString(R.string.alink_source_failed))
                if (source.subLastUpdate > 0L) add(getString(R.string.grp_last_update, SubscriptionInfoCard.displayTime(source.subLastUpdate)))
            }.joinToString("\n")
            body.add(card(source.displayName(), subtitle, AlinkIcon.SPARK, highlighted = busy, enabled = !busy,
                accent = if (source.id in sourceErrors) AlinkPalette.error else AlinkPalette.titanium,
            ) { showSource(source) }, 8)
            if (info.valid) {
                val metadata = column().apply {
                    background = glass(LiquidShape.PANEL)
                    setPadding(dp(19), dp(11), dp(19), dp(11))
                    if (info.hasQuota) add(text(SubscriptionInfoCard.quotaText(this@AlinkActivity, info), 13, strong = true))
                    if (info.hasQuota && info.total > 0L) {
                        add(com.google.android.material.progressindicator.LinearProgressIndicator(this@AlinkActivity).apply {
                            max = 1000
                            setIndicatorColor(AlinkPalette.cyan)
                            trackColor = AlinkPalette.raised
                            trackCornerRadius = dp(3)
                            setProgressCompat((info.percentUsed.coerceIn(0.0, 100.0) * 10).toInt(), liquidSettings.ornaments)
                        }, 7, 5)
                    }
                    if (info.expire > 0L) add(text(SubscriptionInfoCard.expiryText(this@AlinkActivity, info.expire),
                        11, AlinkPalette.muted), 6)
                }
                if (metadata.childCount > 0) body.add(metadata, 3)
            }
        }
        drawImportActions()
    }

    private fun drawImportActions(): Unit = with(ui) {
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
        liquidDialog().setTitle(profile.displayName()).setItems(
            arrayOf(getString(R.string.alink_choose_server), getString(R.string.alink_action_remove)),
        ) { _, index ->
            if (index == 0) chooseServer(profile) else removeProfile(profile)
        }.show()
    }

    private fun showSource(source: ProxyGroup) {
        val locked = selectionLocked()
        val actions = listOf(R.string.alink_action_refresh, R.string.alink_action_remove)
            .filter { !locked || it != R.string.alink_action_remove }
        liquidDialog().setTitle(source.displayName())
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
        body.add(card(getString(R.string.alink_ref_appearance), getString(qualityLabel(liquidSettings.quality)), AlinkIcon.SUN) {
            selectLiquidQuality()
        }, 10)
        body.add(card(getString(R.string.liquid_spatial), getString(R.string.liquid_spatial_hint), AlinkIcon.SMARTPHONE,
            toggle = liquidSettings.tilt) {
            liquidSettings.tilt = !liquidSettings.tilt
            motion.refresh()
            redrawInPlace()
        }, 8)
        body.add(card(getString(R.string.liquid_ornaments), getString(R.string.liquid_ornaments_hint), AlinkIcon.SPARK,
            toggle = liquidSettings.ornaments) {
            liquidSettings.ornaments = !liquidSettings.ornaments
            motion.refresh()
            redrawInPlace()
        }, 8)
        body.add(notificationsCard(), 8)
        body.add(label(getString(R.string.alink_ref_tools)), 25)
        body.add(card(getString(R.string.alink_ref_diagnostics), getString(R.string.alink_ref_diagnostics_hint), AlinkIcon.ACTIVITY) {
            showPage(Page.DIAGNOSTICS)
        }, 10)
        body.add(card(getString(R.string.alink_ref_expert), getString(R.string.alink_ref_expert_hint), AlinkIcon.TERMINAL) {
            showPage(Page.EXPERT)
        }, 8)
        body.add(card(getString(R.string.liquid_about), getString(R.string.app_name), AlinkIcon.INFO) {
            showPage(Page.ABOUT)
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

    private fun qualityLabel(quality: LiquidQuality) = when (quality) {
        LiquidQuality.AUTO -> R.string.liquid_quality_auto
        LiquidQuality.ULTRA -> R.string.liquid_quality_ultra
        LiquidQuality.BALANCED -> R.string.liquid_quality_balanced
        LiquidQuality.ECO -> R.string.liquid_quality_eco
    }

    private fun selectLiquidQuality() {
        val levels = LiquidQuality.entries
        liquidDialog().setTitle(R.string.liquid_quality_title)
            .setSingleChoiceItems(levels.map { getString(qualityLabel(it)) }.toTypedArray(), liquidSettings.quality.ordinal) { dialog, index ->
                liquidSettings.quality = levels[index]
                motion.refresh()
                dialog.dismiss()
                redrawInPlace()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun drawAbout(): Unit = with(ui) {
        body.add(centered(AlinkIcon.BRAND, AlinkPalette.titanium, 94), 34)
        body.add(centeredText(R.string.app_name, 24), 10)
        body.add(card(getString(R.string.liquid_version, BuildConfig.VERSION_NAME),
            getString(R.string.liquid_about_design), AlinkIcon.INFO, highlighted = true), 20)
        body.add(card(getString(R.string.alink_ref_updates), getString(R.string.alink_ref_update_check_version, BuildConfig.VERSION_NAME),
            AlinkIcon.REFRESH) { showPage(Page.SETTINGS) }, 8)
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
        for ((name, detail) in diagnosticRows()) body.add(card(name, "", AlinkIcon.INFO).apply {
            minimumHeight = dp(60)
            isBaselineAligned = false
            addView(text(detail, 10, AlinkPalette.titanium).apply {
                typeface = android.graphics.Typeface.MONOSPACE
                gravity = Gravity.END
            }, LinearLayout.LayoutParams(0, -2, 1f))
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
            *LiquidDirection.entries.map { side -> side.name to result(when (directions[side]?.health) {
                DirectionHealth.AVAILABLE -> R.string.liquid_direction_available
                DirectionHealth.UNAVAILABLE -> R.string.liquid_direction_failed
                DirectionHealth.CHECKING -> R.string.alink_probe_wait
                else -> R.string.liquid_direction_unknown
            }) }.toTypedArray(),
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
            background = glass(LiquidShape.TRACK)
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
        val dialog = liquidDialog().setTitle(title).setView(field)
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
        val builder = liquidDialog().setTitle(R.string.alink_github_channel)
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
        val dialog = liquidDialog().setTitle(R.string.alink_custom_channel)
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
            background = glass(LiquidShape.TRACK)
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
            if (result != R.string.alink_import_failed && page == Page.IMPORT) showPage(changingImportFrom)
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
        liquidDialog()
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
            receiveBps = -1
            sendBps = -1
            diagnosticsLatency = null
            healthGeneration++
            connectedAt = 0L
            switching = false
            resetDirections()
        }
        this.state = state
        runningName = profileName
        if (changed && state.connected) lifecycleScope.launch {
            val at = withContext(Dispatchers.IO) { DataStore.alinkConnectedSince }
            if (this@AlinkActivity.state.connected) { connectedAt = at; updateTunnel() }
        }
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
                } else {
                    DataStore.serviceState = initial.first
                    stateChanged(initial.first, initial.second, null)
                }
            }
        }
    }

    override fun cbSpeedUpdate(stats: SpeedDisplayData) {
        receiveBps = stats.rxRateProxy
        sendBps = stats.txRateProxy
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
