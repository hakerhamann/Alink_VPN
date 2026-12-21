package io.nekohasekai.sagernet.alink

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.RemoteException
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.VpnService
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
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
import io.nekohasekai.sagernet.route.AlinkTrafficPlan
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
import io.nekohasekai.sagernet.outbound.config.DnsServers
import io.nekohasekai.sagernet.ui.AlinkHealth
import io.nekohasekai.sagernet.ui.ServerGroup
import io.nekohasekai.sagernet.ui.ServerGroups
import io.nekohasekai.sagernet.ui.AlinkProfiles
import io.nekohasekai.sagernet.ui.AlinkAutoPolicy
import io.nekohasekai.sagernet.ui.ScannerActivity
import io.nekohasekai.sagernet.ui.SubscribeFlows
import io.nekohasekai.sagernet.ui.VpnAuthActivity
import io.nekohasekai.sagernet.update.UpdateChecker
import io.nekohasekai.sagernet.update.UpdateActivity
import io.nekohasekai.sagernet.update.UpdateDownload
import io.nekohasekai.sagernet.update.UpdateNotifications
import io.nekohasekai.sagernet.update.UpdateScheduler
import io.nekohasekai.sagernet.utils.PlatformNotifications
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.Inet4Address

/** The entire ALink screen flow. The VPN and subscription engines live in the background process. */
class AlinkActivity : AppCompatActivity(), SagerConnection.Callback {
    private enum class Page {
        WELCOME, TUNNEL, ROUTES, ROUTING, APP_RULES, SMART_APPS, SUBSCRIPTIONS,
        PRIVACY, STATS, SUPPORT, NOTIFICATIONS, SETTINGS, UPDATES, AUTO_PICK, JOURNAL, EXPERT, IMPORT;

        val tab: Page? get() = when (this) {
            WELCOME, IMPORT -> null
            TUNNEL, ROUTES, SUBSCRIPTIONS -> this
            else -> SETTINGS
        }
    }

    private enum class ServerFilter { AUTO, FAVORITES, ALL }

    private val zen by lazy { ZenSurface(this) }
    private val zenMenu by lazy { ZenMenu(this, zen) }
    private val sessionTraffic = ZenSessionTraffic()
    private val routingIcons by lazy { ZenRoutingIcons(packageManager) }
    private val connection = SagerConnection(
        SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND,
        listenForDeath = true,
        asyncRegistration = true,
    )
    private var page = Page.TUNNEL
    private var fromSettings = false
    private var settingsScrollY = 0
    private var statsPanel: ZenStatsPanel? = null
    private var state = State.Idle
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
    private var tunnelLatency: Int? = null
    private var latencyIncludesSetup = false
    private var receiveBps = -1L
    private var sendBps = -1L
    private var connectedAt = 0L
    private var animateConnection = false
    private var switching = false
    private var directionEpoch = 0
    private val sourceErrors = mutableSetOf<Long>()
    private val directions = mutableMapOf<LiquidDirection, DirectionReading>()
    private var regionSheet: (() -> Unit)? = null
    private var settingsLoading = true
    private var preferences = Preferences()
    private var homeTraffic = AlinkTrafficPlan(AlinkTrafficMode.FULL)
    private var homeAppIcons = emptyList<ZenRoutingIcon>()
    private var localIp: String? = null
    private var serverFilter = ServerFilter.AUTO
    private var appQuery = ""
    private var apps = emptyList<Pair<String, String>>()
    private var browsers = emptySet<String>()
    private var appsLoading = false
    private var notificationRequested = false
    private val journal by lazy { AlinkJournal(this) }
    private val journalVisible = MutableStateFlow(false)
    private var healthGeneration = 0
    private val liveLatencyTarget = MutableStateFlow<Int?>(null)
    private var probe = TestSessionClient.state.value
    private val probeOwner = Any()
    // Keep touch targets attached between ACTION_DOWN and ACTION_UP, even during a probe burst.
    private val probeViews = mutableListOf<() -> Unit>()
    private data class Poll(val ids: List<Long>, val seconds: Int)
    private val polling = MutableStateFlow(Poll(emptyList(), 0))
    private val summary = ProbeSummary()
    private val collapsed = ServerGroup.entries.drop(1).toMutableSet()
    private var categories = ServerGroups("", emptyList(), emptyList())
    private var waiting = false
    private var requestingConsent = false
    private var startTimeout: Job? = null
    private var pendingStart: Job? = null
    private var libraryLoad: Job? = null
    private var message: Int? = null
    private var drawnTab: Page? = null
    private var drawGeneration = 0
    private var pendingRedraw: Runnable? = null

    private lateinit var root: LinearLayout
    private lateinit var shell: FrameLayout
    private lateinit var artwork: View
    private lateinit var footer: LinearLayout
    private lateinit var tabs: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private lateinit var banner: TextView
    private lateinit var readyUpdate: TextView
    private var dashboard: ZenDashboard? = null
    private var input: EditText? = null

    private data class DirectionReading(
        val health: DirectionHealth,
        val at: Long = 0L,
        val latency: Long = 0L,
        val checking: Boolean = false,
        val country: String? = null,
        val exitIp: String? = null,
    )

    private data class AutoOptions(
        val balance: String = "",
        val pool: Int = 6,
        val ready: Int = 2,
        val interval: Int = 0,
        val tolerance: Int = 0,
        val maxRtt: Int = 0,
        val interrupt: Boolean = true,
    )

    private data class Preferences(
        val group: ServerGroup? = null,
        val pollSeconds: Int = 10,
        val introduced: Boolean = false,
        val boot: Boolean = false,
        val recover: Boolean = true,
        val autoPolicy: AlinkAutoPolicy = AlinkAutoPolicy.BALANCED,
        val passive: Boolean = true,
        val auto: AutoOptions = AutoOptions(),
        val adblock: Boolean = false,
        val preferredSource: Long = 0L,
        val favorites: Set<String> = emptySet(),
        val traffic: AlinkTrafficMode = AlinkTrafficMode.FULL,
        val manual: Set<String> = emptySet(),
        val smartOverrides: List<String> = emptyList(),
        val updateAlerts: Boolean = true,
        val autoUpdate: Boolean = false,
        val prefetchUpdate: Boolean = false,
        val customUpdate: Boolean = false,
        val ipv6: Boolean = true,
        val mtu: Int = 1399,
        val dns: String = "",
    )

    private data class Library(
        val profiles: List<ProxyEntity>,
        val categories: ServerGroups,
        val sources: List<ProxyGroup>,
        val automatic: Boolean,
        val selectedId: Long,
        val trafficPlan: AlinkTrafficPlan,
        val appIcons: List<ZenRoutingIcon>,
        val preferences: Preferences,
    )

    private val onboardVpn: ActivityResultLauncher<Intent> = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (page == Page.WELCOME) drawPage()
    }

    private val notificationPermission: ActivityResultLauncher<String> = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (page == Page.WELCOME || page == Page.NOTIFICATIONS) drawPage()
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
        fromSettings = savedInstanceState?.getBoolean("fromSettings") == true
        savedInstanceState?.getStringArrayList("collapsed")?.let { names ->
            collapsed.clear()
            names.mapNotNullTo(collapsed) { ServerGroup.from(it) }
        }
        settingsScrollY = savedInstanceState?.getInt("settingsScrollY") ?: 0
        requestingConsent = savedInstanceState?.getBoolean("requestingConsent") ?: false
        waiting = requestingConsent
        makeShell()
        // The first library read decides between welcome and home. Never flash an empty dashboard.
        if (page == Page.TUNNEL && savedInstanceState == null) {
            with(zen) { body.add(centeredText(R.string.app_name, 28), 18) }
        } else showPage(page)
        if (BuildConfig.IN_APP_UPDATER) lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    val offer = withContext(Dispatchers.IO) { UpdateDownload.ready(this@AlinkActivity) }
                    readyUpdate.visibility = if (offer == null) View.GONE else View.VISIBLE
                    if (offer != null) {
                        readyUpdate.text = getString(R.string.update_ready_title, offer.versionName)
                        readyUpdate.setOnClickListener {
                            startActivity(UpdateActivity.readyIntent(this@AlinkActivity, offer.versionCode))
                        }
                    }
                    delay(60_000)
                }
            }
        }

        onBackPressedDispatcher.addCallback(this) { goBack() }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    AutoSelectorClient.status.collect {
                        if (state.connected && it.selectedId > 0 && selector.selectedId > 0 &&
                            it.selectedId != selector.selectedId) {
                            healthy = false
                            hasCheckedHealth = false
                            tunnelLatency = null
                            healthGeneration++
                            switching = selector.selectedId > 0
                            resetDirections()
                        }
                        if (page == Page.ROUTES && selector.selectedId != it.selectedId) redrawInPlace()
                        selector = it
                        updateTunnel()
                    }
                }
                launch {
                    SubscriptionClient.states.collect {
                        if (subscriptionStates != it) {
                            subscriptionStates = it
                            refreshLibrary()
                        }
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
                    summary.accept(next)
                    probe = next
                    if (page == Page.ROUTES) probeViews.forEach { it() }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                polling.collectLatest { (ids, seconds) ->
                    if (ids.isEmpty()) return@collectLatest
                    if (seconds <= 0) return@collectLatest
                    try {
                        while (isActive) {
                            if (!TestSessionClient.state.value.running) checkServers(ids)
                            delay(seconds * 1000L)
                        }
                    } finally {
                        TestSessionClient.stop(probeOwner)
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                liveLatencyTarget.collectLatest { generation ->
                    if (generation == null) return@collectLatest
                    var failures = 0
                    TunnelHealthProbe.sample { reading ->
                        if (generation != healthGeneration || page != Page.TUNNEL || !state.connected) return@sample
                        if (reading.reachable) {
                            if (reading.millis != null) {
                                tunnelLatency = reading.millis
                                latencyIncludesSetup = reading.includesSetup
                            }
                            failures = 0
                            hasCheckedHealth = true
                            healthy = true
                            switching = false
                        } else if (++failures >= 3) {
                            tunnelLatency = null
                            hasCheckedHealth = true
                            healthy = false
                            switching = false
                        }
                        updateTunnel()
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    if (page == Page.TUNNEL || page == Page.STATS) {
                        updateSessionReadings()
                    }
                    if (page == Page.TUNNEL && state.connected) {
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
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                journalVisible.collectLatest { visible ->
                    if (visible) journal.follow(zen) { connection.service }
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
        outState.putBoolean("fromSettings", fromSettings)
        outState.putStringArrayList("collapsed", ArrayList(collapsed.map { it.name }))
        outState.putInt("settingsScrollY", if (page == Page.SETTINGS) scroll.scrollY else settingsScrollY)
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

    override fun onResume() {
        super.onResume()
        artwork.invalidate()
        if (page == Page.NOTIFICATIONS) redrawInPlace()
        updateTunnel()
    }

    override fun onPause() {
        TestSessionClient.stop(probeOwner)
        animateConnection = false
        dashboard?.settleConnectionAnimation()
        healthGeneration++
        liveLatencyTarget.value = null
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

    private fun makeShell() = with(zen) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = false
        }
        root = column()
        scroll = ScrollView(this@AlinkActivity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }
        body = object : LinearLayout(this@AlinkActivity) {
            init { orientation = VERTICAL }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = minOf(MeasureSpec.getSize(widthMeasureSpec), dp(560))
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.getMode(widthMeasureSpec)), heightMeasureSpec)
            }
        }
        val content = FrameLayout(this@AlinkActivity).apply {
            addView(body, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        banner = text("", 13, ZenPalette.warning).apply {
            setPadding(dp(22), dp(7), dp(22), dp(7))
            background = box(ZenPalette.warningSoft, 8, ZenTone.WARNING.outline)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        root.add(banner)
        readyUpdate = text("", 13, ZenPalette.accent, true).apply {
            setPadding(dp(16), dp(10), dp(16), dp(10))
            minimumHeight = dp(48)
            gravity = Gravity.CENTER
            background = ripple(cardBackground())
            visibility = View.GONE
        }
        root.add(readyUpdate)
        footer = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = navigationSurface()
        }
        tabs = row().apply { visibility = View.GONE }
        footer.add(tabs)
        root.add(footer)
        shell = FrameLayout(this@AlinkActivity).apply {
            background = paper()
            artwork = zen.artwork { page == Page.TUNNEL }
            addView(artwork, FrameLayout.LayoutParams(-1, zen.dp(180), Gravity.TOP))
            addView(root, FrameLayout.LayoutParams(-1, -1))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottom = maxOf(bars.bottom, keyboard.bottom)
            val hasTabs = page.tab != null
            view.setPadding(bars.left, 0, bars.right, if (hasTabs) 0 else bottom)
            scroll.setPadding(0, bars.top, 0, 0)
            val artworkTop = if (page == Page.TUNNEL) bars.top + zen.dp(54) else 0
            val artworkLayout = artwork.layoutParams as FrameLayout.LayoutParams
            if (artworkLayout.topMargin != artworkTop) {
                artworkLayout.topMargin = artworkTop
                artwork.layoutParams = artworkLayout
            }
            footer.setPadding(0, 0, 0, if (hasTabs) bottom else 0)
            insets
        }
        setContentView(shell)
    }

    private fun showPage(target: Page) {
        pendingRedraw?.let(body::removeCallbacks)
        pendingRedraw = null
        if (page == Page.IMPORT && target != Page.IMPORT) {
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(root.windowToken, 0)
        }
        if (page != target) {
            currentFocus?.clearFocus()
            body.isFocusableInTouchMode = false
        }
        if (page == Page.TUNNEL && target != Page.TUNNEL) {
            healthGeneration++
            tunnelLatency = null
            liveLatencyTarget.value = null
        }
        if (page == Page.JOURNAL && target != Page.JOURNAL) journal.detach()
        if (page == Page.SETTINGS && target.tab == Page.SETTINGS && target != Page.SETTINGS) {
            settingsScrollY = scroll.scrollY
            fromSettings = true
        }
        page = target
        artwork.invalidate()
        updateVisibleServerIds()
        if (page == Page.TUNNEL) fromSettings = false
        journalVisible.value = page == Page.JOURNAL
        message = null
        updateMessage()
        scroll.scrollTo(0, 0)
        drawPage()
        if (page == Page.SETTINGS && settingsScrollY != 0) restoreScroll(settingsScrollY)
        if (page == Page.APP_RULES || page == Page.SMART_APPS) loadApps()
    }

    private fun goBack() {
        when (page) {
            Page.WELCOME, Page.TUNNEL -> finish()
            Page.SUBSCRIPTIONS, Page.SETTINGS -> showPage(Page.TUNNEL)
            Page.ROUTES -> showPage(Page.TUNNEL)
            Page.STATS, Page.ROUTING -> showPage(if (fromSettings) Page.SETTINGS else Page.TUNNEL)
            Page.PRIVACY, Page.SUPPORT, Page.NOTIFICATIONS -> showPage(Page.SETTINGS)
            Page.APP_RULES, Page.SMART_APPS -> showPage(Page.ROUTING)
            Page.JOURNAL -> showPage(Page.SETTINGS)
            Page.EXPERT -> showPage(Page.PRIVACY)
            Page.AUTO_PICK, Page.UPDATES -> showPage(Page.SETTINGS)
            Page.IMPORT -> showPage(Page.SUBSCRIPTIONS)
        }
    }

    private fun drawPage(): Unit = with(zen) {
        drawGeneration++
        probeViews.clear()
        body.removeAllViews()
        scroll.clipToPadding = page != Page.TUNNEL
        ViewCompat.requestApplyInsets(root)
        val inset = dp(if (resources.configuration.screenWidthDp < 350) 12 else 16)
        body.setPadding(inset, 0, inset, dp(16))
        dashboard = null
        statsPanel = null
        input = null
        drawNavigation()
        when (page) {
            Page.WELCOME -> drawWelcome()
            Page.TUNNEL -> drawTunnel()
            Page.ROUTES -> drawRoutes()
            Page.ROUTING -> drawRouting()
            Page.APP_RULES -> drawAppRules(smart = false)
            Page.SMART_APPS -> drawAppRules(smart = true)
            Page.SUBSCRIPTIONS -> drawSubscriptions()
            Page.PRIVACY -> drawPrivacy()
            Page.STATS -> drawStats()
            Page.SUPPORT -> drawSupport()
            Page.NOTIFICATIONS -> drawNotifications()
            Page.SETTINGS -> drawSettings()
            Page.UPDATES -> drawUpdates()
            Page.AUTO_PICK -> drawAutoPick()
            Page.JOURNAL -> journal.attach(zen, body, ::copyJournal)
            Page.EXPERT -> drawExpert()
            Page.IMPORT -> drawImport()
        }
    }

    private fun drawNavigation(): Unit = with(zen) {
        drawZenTabs()
        val title = when (page) {
            Page.WELCOME, Page.TUNNEL -> null
            Page.ROUTES -> R.string.zen_servers_title
            Page.SUBSCRIPTIONS -> R.string.zen_profiles_title
            Page.PRIVACY -> R.string.zen_menu_privacy
            Page.STATS -> R.string.zen_menu_stats
            Page.SUPPORT -> R.string.zen_menu_support
            Page.NOTIFICATIONS -> R.string.alink_ref_notifications
            Page.SETTINGS -> R.string.alink_ref_settings
            Page.UPDATES -> R.string.alink_ref_updates
            Page.AUTO_PICK -> R.string.liquid_auto_profile
            Page.ROUTING -> R.string.alink_ref_routing
            Page.APP_RULES -> R.string.alink_ref_apps
            Page.SMART_APPS -> R.string.alink_smart_apps
            Page.JOURNAL -> R.string.alink_journal
            Page.EXPERT -> R.string.alink_ref_expert
            Page.IMPORT -> R.string.alink_action_add
        }
        if (title == null) return@with
        zenMenu.header(body, getString(title), back = ::goBack)
    }

    private fun drawZenTabs(): Unit = with(zen) {
        val selected = page.tab
        if (selected == drawnTab) return@with
        drawnTab = selected
        tabs.removeAllViews()
        tabs.visibility = if (selected == null) View.GONE else View.VISIBLE
        if (selected == null) return@with
        tabs.setPadding(dp(8), dp(6), dp(8), dp(6))
        val destinations = listOf(
            Triple(Page.TUNNEL, R.string.zen_stage_home, AlinkIcon.HOME),
            Triple(Page.ROUTES, R.string.zen_stage_servers, AlinkIcon.GLOBE),
            Triple(Page.SUBSCRIPTIONS, R.string.zen_stage_profiles, AlinkIcon.LAYERS),
            Triple(Page.SETTINGS, R.string.alink_ref_settings, AlinkIcon.SETTINGS),
        )
        destinations.forEach { (destination, label, image) ->
            tabs.addView(navItem(getString(label), image, destination == selected) {
                if (page != destination) {
                    fromSettings = false
                    settingsScrollY = 0
                    showPage(destination)
                } else scroll.smoothScrollTo(0, 0)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            })
        }
    }

    private fun drawPrivacy(): Unit = with(zen) {
        body.add(card(getString(R.string.liquid_system_vpn), getString(R.string.liquid_system_vpn_hint), AlinkIcon.SHIELD) {
            openSystem(Settings.ACTION_VPN_SETTINGS)
        }, 18)
        body.add(card(getString(R.string.alink_ref_expert), getString(R.string.zen_menu_network_hint), AlinkIcon.TUNE) {
            showPage(Page.EXPERT)
        }, 10)
    }

    private fun drawStats() {
        statsPanel = ZenStatsPanel(this, zen, body, sessionTraffic)
        updateStatsPanel()
    }

    private fun drawSupport(): Unit = with(zen) {
        body.add(button(getString(R.string.zen_support_contact), primary = true) {
            val chat = Uri.parse("tg://openmessage?user_id=394926357")
            try {
                startActivity(Intent(Intent.ACTION_VIEW, chat))
            } catch (_: ActivityNotFoundException) {
                showMessage(R.string.zen_support_telegram_required)
            }
        }, 18)
    }

    private fun drawNotifications(): Unit = with(zen) {
        body.add(notificationsCard(), 18)
        val activity = this@AlinkActivity
        val manager = activity.getSystemService(android.app.NotificationManager::class.java) ?: return@with
        val allowed = manager.areNotificationsEnabled()
        fun channel(id: String, title: Int, hint: Int = R.string.notice_channel_hint) {
            val current = manager.getNotificationChannel(id) ?: return
            body.add(card(getString(title), getString(hint), AlinkIcon.BELL,
                toggle = allowed && current.importance != android.app.NotificationManager.IMPORTANCE_NONE,
                enabled = allowed,
            ) {
                runCatching {
                    startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, id))
                }.onFailure { openSystem(Settings.ACTION_APP_NOTIFICATION_SETTINGS) }
            }, 10)
        }
        channel("service-vpn", R.string.notice_status, R.string.notice_status_hint)
        channel(PlatformNotifications.CHANNEL_WARNINGS, R.string.channel_warnings)
        channel("service-subscription", R.string.service_subscription)
        channel("connection-test", R.string.connection_test)
        if (BuildConfig.IN_APP_UPDATER) {
            UpdateNotifications.ensureChannel(activity)
            val blocked = !allowed || manager.getNotificationChannel(UpdateNotifications.CHANNEL)?.importance ==
                android.app.NotificationManager.IMPORTANCE_NONE
            body.add(card(getString(R.string.release_alerts), getString(when {
                blocked -> R.string.release_alerts_blocked
                !preferences.autoUpdate -> R.string.release_alerts_paused
                else -> R.string.release_alerts_hint
            }), AlinkIcon.BELL, toggle = preferences.updateAlerts, enabled = !settingsLoading && !changing) {
                savePreference {
                    val enabled = !DataStore.updateAlerts
                    DataStore.updateAlerts = enabled
                    DataStore.lastUpdateNotice = ""
                    if (!enabled) UpdateNotifications.cancelAvailable(activity)
                    else if (DataStore.updateCheckAuto) UpdateScheduler.schedule(restart = true)
                }
            }, 10)
            channel(UpdateNotifications.CHANNEL, R.string.release_channel_settings)
        }
    }

    private fun journalLink() = zen.card(
        getString(R.string.alink_journal), getString(R.string.alink_journal_hint), AlinkIcon.PROFILE,
    ) {
        showPage(Page.JOURNAL)
    }

    private fun zenDialog() = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Alink_Zen_Dialog)
        .setBackground(zen.dialogBackground())

    private fun updateStatsPanel() {
        val duration = if (state.connected && connectedAt > 0L) {
            (SystemClock.elapsedRealtime() - connectedAt).coerceAtLeast(0L) / 1000
        } else 0L
        statsPanel?.render(state.connected, duration)
    }

    private fun drawTunnel() {
        with(zen) {
            body.add(row().apply {
                minimumHeight = dp(54)
                addView(icon(AlinkIcon.BRAND), LinearLayout.LayoutParams(dp(36), dp(36)))
                addView(display(getString(R.string.app_name), 20), LinearLayout.LayoutParams(0, -2, 1f).apply {
                    marginStart = dp(8)
                })
            })
        }
        dashboard = ZenDashboard(this, zen, body,
            toggle = {
                if (state.connected && linkScene() == LinkScene.ERROR) SagerNet.reloadService() else toggleVpn()
            },
            servers = { showPage(Page.ROUTES) },
            direction = ::showDirection,
            routing = { showPage(Page.ROUTING) },
            analytics = { showPage(Page.STATS) },
            traffic = sessionTraffic,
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
        updateStatsPanel()
        val view = dashboard ?: run {
            regionSheet?.invoke()
            return
        }
        val scene = linkScene()
        val running = state.connected
        liveLatencyTarget.value = healthGeneration.takeIf { running && connection.service != null }
        val activeId = if (automatic) selector.selectedId.takeIf { running && selector.active } else selectedId
        val activeProfile = profiles.firstOrNull { it.id == activeId }
        val protocol = activeProfile?.let { profile ->
            val type = profile.displayType()
            when (profile.outbound.security().label) {
                "Reality" -> "$type / REALITY"
                "TLS" -> "$type / TLS"
                else -> type
            }
        }
        val duration = if (running && connectedAt > 0L) ((SystemClock.elapsedRealtime() - connectedAt) / 1000).coerceAtLeast(0) else 0L
        view.render(LinkDashboardState(
            scene = scene,
            subtitle = getString(when (scene) {
                LinkScene.OFF -> R.string.liquid_tap_connect
                LinkScene.ACTIVE -> R.string.liquid_access_active
                LinkScene.VERIFYING -> R.string.alink_verifying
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
            automaticServer = automatic,
            protocol = protocol,
            serverName = activeProfile?.displayName()
                ?: selector.selectedName.takeIf { automatic && running && selector.active && it.isNotBlank() },
            serverGroup = (activeProfile?.let { categories[it] } ?: preferences.group?.takeIf { automatic })
                ?.let { getString(it.title) },
            traffic = homeTraffic,
            appIcons = homeAppIcons,
            animateActive = scene == LinkScene.ACTIVE && animateConnection,
            localIp = localIp,
            receiving = if (running) receiveBps else 0L,
            sending = if (running) sendBps else 0L,
            ping = tunnelLatency.takeIf { running },
            pingIncludesSetup = running && tunnelLatency != null && latencyIncludesSetup,
            seconds = duration,
            ru = directions[LiquidDirection.RU]?.health ?: DirectionHealth.UNKNOWN,
            global = directions[LiquidDirection.GLOBAL]?.health ?: DirectionHealth.UNKNOWN,
            ruExit = directions[LiquidDirection.RU]?.exitIp,
            globalExit = directions[LiquidDirection.GLOBAL]?.exitIp,
            globalCountry = directions[LiquidDirection.GLOBAL]?.country,
            sessionActive = running,
        ))
        if (scene == LinkScene.ACTIVE) animateConnection = false
        regionSheet?.invoke()
    }

    private suspend fun updateSessionReadings() {
        val startedAt = connectedAt
        val service = connection.service.takeIf { state.connected && startedAt > 0 }
        val sourceSession = sessionTraffic.sourceSession
        val serial = sessionTraffic.serial
        val panel = statsPanel
        val statsService = connection.service
        val (ip, batch, usage) = withContext(Dispatchers.IO) {
            val local = try {
                readLocalIp()
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalStateException) {
                null
            }
            val samples = try {
                service?.liveStats(sourceSession, serial)
            } catch (_: RemoteException) {
                null
            }
            val history = if (panel != null) runCatching {
                statsService?.protocolUsage()?.takeIf { it.isNotEmpty() }?.let {
                    val rows = io.nekohasekai.sagernet.bg.ProtocolTotals.decode(it)
                    panel.resolveLabels(rows.keys)
                    rows
                }
            }.getOrNull() else null
            Triple(local, samples, history)
        }
        if (panel != null && panel === statsPanel && usage != null) panel.renderHistory(usage)
        if (page != Page.TUNNEL && page != Page.STATS) return
        localIp = ip
        if (batch != null && state.connected && connection.service === service && connectedAt == startedAt) {
            sessionTraffic.merge(batch, startedAt)
        }
        updateTunnel()
    }

    @Suppress("DEPRECATION") // API 26 needs allNetworks when Android reports the VPN as the default.
    private fun readLocalIp(): String? {
        val connectivity = getSystemService(ConnectivityManager::class.java) ?: return null
        fun isPhysical(network: Network): Boolean =
            connectivity.getNetworkCapabilities(network)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) == true

        val physical = connectivity.activeNetwork?.takeIf(::isPhysical)
            ?: SagerNet.underlyingNetwork?.takeIf(::isPhysical)
            ?: connectivity.allNetworks.filter { network ->
                val caps = connectivity.getNetworkCapabilities(network)
                caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) == true &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }.singleOrNull()
            ?: return null
        val addresses = connectivity.getLinkProperties(physical)?.linkAddresses.orEmpty()
            .map { it.address }
            .filterNot { it.isAnyLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress || it.isMulticastAddress }
        return (addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull())?.hostAddress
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
                directions[side] = DirectionReading(
                    if (result.ok) DirectionHealth.AVAILABLE else DirectionHealth.UNAVAILABLE,
                    System.currentTimeMillis(), result.millis, country = result.country,
                    exitIp = result.exitIp,
                )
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

    private fun showDirection(side: LiquidDirection) = with(zen) {
        val status = text("", 16, strong = true)
        val result = text("", 12, ZenPalette.secondary)
        val sites = text("", 12, ZenPalette.secondary)
        val check = button(getString(R.string.alink_ref_diagnostics_run), primary = true) {
            lifecycleScope.launch {
                val epoch = directionEpoch
                sites.text = ""
                checkDirection(side)
                if (state.connected && epoch == directionEpoch) {
                    val report = BrowserDiagnostics.check(side == LiquidDirection.GLOBAL)
                    if (state.connected && epoch == directionEpoch) sites.text = report
                }
            }
        }
        val content = column().apply {
            setPadding(dp(24), dp(10), dp(24), dp(20))
            add(status, 12)
            add(result, 7)
            add(sites, 7)
            add(check, 19)
        }
        var title = side.label(directions[side]?.country)
        val dialog = zenDialog().setTitle(title).setView(content).create()
        regionSheet = {
            val reading = directions[side]
            val newTitle = side.label(reading?.country)
            if (newTitle != title) {
                title = newTitle
                dialog.setTitle(title)
            }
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
            val id = if (automatic && selector.active) selector.selectedId else selectedId
            val active = profiles.firstOrNull { it.id == id }
            result.append("\n" + listOfNotNull(reading?.exitIp, reading?.country,
                active?.displayName(), active?.displayType()).joinToString(" · "))
            if (reading?.exitIp != null && reading.health == DirectionHealth.UNAVAILABLE)
                result.append("\n" + getString(R.string.unexpected_exit))
            check.isEnabled = state.connected && reading?.checking != true
            check.alpha = if (check.isEnabled) 1f else .55f
        }
        dialog.setOnDismissListener { regionSheet = null }
        dialog.show()
        regionSheet?.invoke()
    }

    private fun drawWelcome(): Unit = with(zen) {
        body.add(centered(AlinkIcon.BRAND, ZenPalette.accent, 72), 24)
        body.add(centeredText(R.string.app_name, 28), 4)
        body.add(centeredText(R.string.alink_ref_welcome_subtitle, 14, ZenPalette.secondary), 4)
        body.add(cardContainer().apply {
            add(text(getString(R.string.alink_ref_servers_auto), 15, strong = true))
            add(text(getString(R.string.alink_start_auto), 13, ZenPalette.secondary), 4)
            add(View(context).apply { setBackgroundColor(ZenPalette.edge) }, 12, 1)
            add(text(getString(R.string.alink_ref_smart), 15, strong = true), 12)
            add(text(getString(R.string.alink_ref_smart_info), 13, ZenPalette.secondary), 4)
        }, 20)
        body.add(text(getString(R.string.alink_start_permissions), 13, ZenPalette.secondary), 18)
        val granted = VpnService.prepare(this@AlinkActivity) == null
        body.add(card(
            getString(R.string.alink_ref_permission_vpn), getString(R.string.alink_ref_permission_vpn_hint), AlinkIcon.SHIELD,
            toggle = granted,
        ) {
            VpnService.prepare(this@AlinkActivity)?.let { onboardVpn.launch(it) }
                ?: openSystem(Settings.ACTION_VPN_SETTINGS)
        }, 9)
        body.add(notificationsCard(), 8)
        body.add(button(getString(R.string.alink_start_subscribe), primary = true) {
            savePreference { DataStore.alinkIntroDone = true }
            showPage(Page.SUBSCRIPTIONS)
        }, 18)
    }

    private fun centered(glyph: AlinkIcon, color: Int, size: Int) = with(zen) {
        FrameLayout(this@AlinkActivity).apply {
            minimumHeight = dp(size)
            val badge = FrameLayout(this@AlinkActivity).apply {
                background = box(ZenPalette.raised, size / 2, ZenPalette.edge)
                val iconSize = dp(if (glyph == AlinkIcon.BRAND) size else size / 2)
                addView(icon(glyph, color), FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
            }
            if (glyph == AlinkIcon.BRAND) badge.background = null
            addView(badge, FrameLayout.LayoutParams(dp(size), dp(size), Gravity.CENTER))
        }
    }

    private fun centeredText(string: Int, size: Int, color: Int = ZenPalette.ink) =
        (if (size >= 17) zen.display(getString(string), size, color) else zen.text(getString(string), size, color))
            .apply { gravity = Gravity.CENTER }

    private fun drawRoutes(): Unit = with(zen) {
        val locked = selectionLocked()
        val filters = row()
        ServerFilter.entries.zip(listOf(R.string.alink_auto_route, R.string.alink_ref_favorites, R.string.alink_ref_servers_all))
            .forEachIndexed { index, (filter, title) ->
                val active = serverFilter == filter
                val item = text(getString(title), 12, if (active) ZenPalette.onAccent else ZenPalette.ink, active).apply {
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    background = ripple(if (active) box(ZenPalette.accent, 12) else cardBackground())
                    isSelected = active
                    isFocusable = true
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        serverFilter = filter
                        drawPage()
                    }
                }
                filters.addView(item, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = dp(8) })
            }
        body.add(filters, 10)
        if (profiles.isNotEmpty()) {
            val check = button(getString(R.string.alink_probe_start)) { checkServers(polling.value.ids) }
            fun updateButton() {
                check.isEnabled = !probe.running
                check.setText(if (probe.running) R.string.alink_probe_wait else R.string.alink_probe_start)
            }
            updateButton()
            probeViews.add(::updateButton)
            body.add(check, 8)
            val intervals = listOf(0, 10, 30, 60, 120, 300)
            val labels = intervals.map {
                if (it == 0) getString(R.string.poll_off) else getString(R.string.poll_every, it)
            }.toTypedArray()
            val index = intervals.indexOf(preferences.pollSeconds).coerceAtLeast(0)
            body.add(card(getString(R.string.poll_title), labels[index], AlinkIcon.CLOCK) {
                zenDialog().setTitle(R.string.poll_title).setSingleChoiceItems(labels, index) { dialog, choice ->
                    dialog.dismiss()
                    if (index != choice) savePreference { DataStore.alinkProbeSeconds = intervals[choice] }
                }.setNegativeButton(android.R.string.cancel, null).show()
            }, 8)
            body.add(card(getString(R.string.alink_choose_protocol), "", AlinkIcon.FILTER,
                enabled = !locked) { showProtocols() }, 8)
        }
        if (serverFilter == ServerFilter.AUTO) {
            body.add(label(getString(R.string.alink_ref_recommended)), 13)
            body.add(card(
                getString(R.string.alink_auto_route), getString(R.string.alink_auto_description), AlinkIcon.BOLT,
                selected = automatic && preferences.group == null, enabled = !locked,
            ) { setRoute(null) }, 8)
        }
        body.add(label(getString(R.string.alink_ref_servers_title)), 17)
        fun ranking() = compareBy<ProxyEntity> { probeStatus(probe.rows[it.id]).ordinal }
            .thenBy { probe.rows[it.id]?.latency?.takeIf { ms -> ms > 0 } ?: Int.MAX_VALUE }
            .thenBy { it.id }
        val visible = profiles.filter { serverFilter != ServerFilter.FAVORITES || it.id.toString() in preferences.favorites }
        val byGroup = visible.groupBy { categories[it] }
        for (group in ServerGroup.entries) {
            val members = byGroup[group].orEmpty()
            if (members.isEmpty() && (serverFilter == ServerFilter.FAVORITES || profiles.isEmpty())) continue
            val expanded = group !in collapsed
            val current = automatic && preferences.group == group
            val ids = members.map { it.id }
            fun groupDetail(): String {
                val replies = summary.count(ids)
                val detail = when {
                    members.isEmpty() -> getString(R.string.server_empty)
                    replies != null -> getString(R.string.server_replies, replies, members.size)
                    else -> getString(R.string.server_pending, members.size)
                }
                return if (current) getString(R.string.alink_auto_route) + " · " + detail else detail
            }
            val header = card(getString(group.title), groupDetail(),
                AlinkIcon.LAYERS, expanded = expanded, highlighted = true, accent = if (current) ZenPalette.accent else ZenPalette.secondary,
                bindSubtitle = { label -> probeViews.add { if (!probe.running) label.text = groupDetail() } },
            ) {
                if (!collapsed.add(group)) collapsed.remove(group)
                redrawInPlace()
            }
            ViewCompat.setStateDescription(header, getString(if (expanded) R.string.server_open else R.string.server_closed))
            body.add(header, 12)
            if (!expanded || members.isEmpty()) continue
            if (serverFilter != ServerFilter.FAVORITES) {
                body.add(card(getString(R.string.server_auto), getString(group.title), AlinkIcon.BOLT,
                    selected = current, enabled = !locked) { setRoute(null, group) }, 8)
            }
            val list = column()
            val cards = members.sortedWith(ranking()).associate { profile ->
                val selected = if (automatic) selector.selectedId == profile.id else selectedId == profile.id
                val favorite = profile.id.toString() in preferences.favorites
                val item = card(
                    profile.displayName(), probeDetail(profile), if (favorite) AlinkIcon.STAR else AlinkIcon.SERVER,
                    selected = if (selected) true else null, accent = if (favorite) ZenPalette.accent else ZenPalette.secondary,
                    bindSubtitle = { label ->
                        probeViews.add {
                            val value = probeDetail(profile)
                            if (value != label.text) label.text = value
                        }
                    },
                    click = { showServer(profile) },
                )
                item.setOnLongClickListener { toggleFavorite(profile); true }
                list.add(item, 8)
                profile.id to item
            }
            body.add(list)
            probeViews.add {
                if (!probe.running) members.sortedWith(ranking()).forEach { list.bringChildToFront(cards.getValue(it.id)) }
            }
        }
        if (visible.isEmpty() && !loading) {
            val help = when {
                serverFilter == ServerFilter.FAVORITES -> R.string.alink_ref_favorites_empty
                else -> R.string.alink_routes_empty
            }
            body.add(text(getString(help), 13, ZenPalette.secondary), 10)
        }
        if (profiles.isEmpty() && !loading) body.add(button(getString(R.string.liquid_subscriptions)) {
            showPage(Page.SUBSCRIPTIONS)
        }, 12)
    }

    private fun showServer(profile: ProxyEntity) {
        val favorite = profile.id.toString() in preferences.favorites
        val canChoose = !selectionLocked()
        val actions = buildList {
            if (canChoose) {
                add(getString(R.string.alink_choose_server) to { chooseServer(profile) })
                if (state == State.Stopped) {
                    add(getString(R.string.server_assign) to { assignGroup(profile) })
                }
                if (state == State.Stopped && sources.none { it.id == profile.groupId }) {
                    add(getString(R.string.alink_action_remove) to { removeProfile(profile) })
                }
            }
            add(getString(if (favorite) R.string.alink_ref_unfavorite else R.string.alink_ref_favorite) to { toggleFavorite(profile) })
        }
        zenDialog().setTitle(profile.displayName())
            .setItems(actions.map { it.first }.toTypedArray()) { _, index -> actions[index].second() }.show()
    }

    private fun assignGroup(profile: ProxyEntity) {
        val choices = listOf(getString(R.string.server_detect)) + ServerGroup.entries.map { getString(it.title) }
        zenDialog().setTitle(R.string.server_assign).setItems(choices.toTypedArray()) { _, index ->
            if (state != State.Stopped || selectionLocked()) return@setItems
            savePreference {
                val prefix = "${profile.id}:"
                val saved = DataStore.alinkGroupOverrides.filterNot { it.startsWith(prefix) }
                DataStore.alinkGroupOverrides = if (index == 0) saved else saved + (prefix + ServerGroup.entries[index - 1].name)
            }
        }.show()
    }

    private fun chooseServer(profile: ProxyEntity) {
        if (selectionLocked()) return
        if (!automatic) {
            setRoute(profile.id)
            return
        }
        zenDialog().setTitle(profile.displayName())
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

    private fun showProtocols() {
        val groups = profiles.groupBy { it.displayType() }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
        val protocols = groups.keys.toList()
        zenDialog().setTitle(R.string.alink_choose_protocol)
            .setItems(protocols.toTypedArray()) { _, index ->
                val candidates = groups.getValue(protocols[index]).sortedWith(
                    compareBy<ProxyEntity> { probeStatus(probe.rows[it.id]).ordinal }
                        .thenBy { probe.rows[it.id]?.latency?.takeIf { ms -> ms > 0 } ?: Int.MAX_VALUE },
                )
                if (candidates.size == 1) chooseServer(candidates.single())
                else zenDialog().setTitle(protocols[index])
                    .setItems(candidates.map { "${it.displayName()} · ${probeDetail(it)}" }.toTypedArray()) { _, server ->
                        chooseServer(candidates[server])
                    }.show()
            }.show()
    }

    private fun selectionLocked() = (state != State.Stopped && !state.connected) || waiting || changing || loading

    private fun updateVisibleServerIds() {
        if (page != Page.ROUTES) TestSessionClient.stop(probeOwner)
        polling.value = Poll(if (page == Page.ROUTES) profiles.map { it.id } else emptyList(), preferences.pollSeconds)
    }

    private fun checkServers(ids: List<Long>) {
        if (ids.isEmpty()) return
        TestSessionClient.start(TestSpec(
            TestSpec.KIND_URL, ids.toLongArray(),
            url = AlinkProfiles.PROBE_URL, timeoutMs = 6500, concurrency = 3,
        ), groupId = 0L, owner = probeOwner)
    }

    private fun drawRouting(): Unit = with(zen) {
        val mode = preferences.traffic
        val enabled = !settingsLoading && !changing && !waiting && state != State.Connecting && state != State.Stopping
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
        body.add(text(getString(R.string.alink_ref_routing_inherit), 11, ZenPalette.secondary), 14)
        body.add(card(getString(R.string.alink_adblock), getString(R.string.alink_adblock_hint),
            AlinkIcon.SHIELD, toggle = preferences.adblock, enabled = enabled) {
            savePreference(reload = true) { DataStore.adblockEnable = !DataStore.adblockEnable }
        }, 8)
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
                        .sortedWith(compareBy({ it.second.lowercase() }, { it.first })) to AlinkRouting.installedBrowsers(installed)
                }
                apps = installedApps
                browsers = installedBrowsers
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (page == Page.APP_RULES || page == Page.SMART_APPS) {
                    showMessage(R.string.alink_ref_diagnostics_unavailable)
                }
            } finally {
                appsLoading = false
                if (page == Page.APP_RULES || page == Page.SMART_APPS) redrawInPlace()
            }
        }
    }

    private fun drawAppRules(smart: Boolean): Unit = with(zen) {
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
                val status = getString(when {
                    smart && vpn && id in browsers -> R.string.alink_browser_split
                    vpn -> R.string.alink_ref_via_vpn
                    else -> R.string.alink_ref_direct
                })
                results.add(card(name, "$status · $detail", AlinkIcon.SMARTPHONE, enabled = enabled,
                    toggle = vpn, accent = if (vpn) ZenPalette.accent else ZenPalette.secondary,
                ) {
                    if (smart) saveTraffic(AlinkTrafficMode.AUTO, smartChange = id to !vpn)
                    else saveTraffic(AlinkTrafficMode.MANUAL, manual = (if (vpn) selected - id else selected + id).toList())
                }.apply { minimumHeight = dp(63) }, 8)
            }
            if (members.isEmpty() && !appsLoading) results.add(text(getString(R.string.alink_ref_search_empty), 13, ZenPalette.secondary), 12)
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

    private fun drawSubscriptions(): Unit = with(zen) {
        drawImportActions()
        body.add(label(getString(R.string.liquid_subscriptions)), 20)
        if (sources.isEmpty() && !loading) body.add(card(getString(R.string.liquid_sources_empty),
            getString(R.string.alink_add_help), AlinkIcon.SPARK, highlighted = true) { showPage(Page.IMPORT) }, 12)
        val members = profiles.groupBy { it.groupId }
        for (source in sources) {
            val rows = members[source.id].orEmpty()
            body.add(subscriptionCard(source, rows, source.id in subscriptionStates, source.id in sourceErrors,
                refresh = { SubscriptionClient.refreshGroup(source.id, showDiff = false) },
                manage = { showSource(source) },
                details = {
                    val names = rows.sortedBy { it.displayType() }.map { "${it.displayType()}  ·  ${it.displayName()}" }
                    zenDialog().setTitle(R.string.alink_source_contents).setItems(names.toTypedArray(), null)
                        .setPositiveButton(android.R.string.ok, null).show()
                },
            ), 10)
        }
    }

    private fun drawImportActions(): Unit = with(zen) {
        body.add(label(getString(R.string.alink_action_add)), 18)
        body.add(paired(
            button(getString(R.string.alink_ref_import_text)) { showPage(Page.IMPORT) },
            button(getString(R.string.alink_ref_import_qr)) {
                scan.launch(Intent(this@AlinkActivity, ScannerActivity::class.java).putExtra(ScannerActivity.EXTRA_RETURN_SCAN, true))
            },
        ), 10)
        body.add(paired(
            button(getString(R.string.alink_ref_import_file)) {
                showPage(Page.IMPORT)
                openProfileFile()
            },
            button(getString(R.string.alink_ref_import_paste)) { importClipboard() },
        ), 8)
    }

    private fun importClipboard() {
        val clipboard = getSystemService(android.content.ClipboardManager::class.java)
        val preset = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)
        if (preset.isNullOrBlank()) showMessage(R.string.alink_import_failed)
        else openImport(preset.toString())
    }

    private fun showSource(source: ProxyGroup) {
        val locked = state != State.Stopped || selectionLocked()
        val actions = listOf(R.string.alink_action_refresh, R.string.alink_action_remove)
            .filter { !locked || it != R.string.alink_action_remove }
        zenDialog().setTitle(source.displayName())
            .setItems(actions.map { getString(it) }.toTypedArray()) { _, which ->
                if (actions[which] == R.string.alink_action_remove) removeSource(source)
                else SubscriptionClient.refreshGroup(source.id, showDiff = false)
            }.show()
    }

    private fun autoPolicyTitle(policy: AlinkAutoPolicy): Int = when (policy) {
        AlinkAutoPolicy.BALANCED -> R.string.liquid_auto_balanced
        AlinkAutoPolicy.FAST -> R.string.liquid_auto_fast
        AlinkAutoPolicy.ECONOMY -> R.string.liquid_auto_economy
    }

    private fun autoSettingsReady() = !settingsLoading && !changing && !waiting &&
        state != State.Connecting && state != State.Stopping

    private fun saveAutoPreference(save: () -> Unit) {
        if (!autoSettingsReady()) return
        savePreference(reload = automatic && state.connected) {
            save()
        }
    }

    private fun drawAutoPick(): Unit = with(zen) {
        val ready = autoSettingsReady()
        body.add(label(getString(R.string.liquid_auto_policy)), 10)
        for (policy in AlinkAutoPolicy.entries) {
            val selected = policy == preferences.autoPolicy
            body.add(card(getString(autoPolicyTitle(policy)),
                getString(R.string.liquid_auto_policy_detail, policy.intervalSec, policy.toleranceMs),
                AlinkIcon.SIGNAL, selected = selected, enabled = ready) {
                if (!selected || preferences.auto.interval != 0 || preferences.auto.tolerance != 0) saveAutoPreference {
                    DataStore.alinkAutoPolicy = policy.name
                    DataStore.alinkAutoInterval = 0
                    DataStore.alinkAutoTolerance = 0
                }
            }, 8)
        }
        body.add(text(getString(R.string.liquid_auto_threshold_hint), 12, ZenPalette.secondary), 10)
        body.add(card(getString(R.string.liquid_auto_passive), getString(R.string.liquid_auto_passive_hint), AlinkIcon.ACTIVITY,
            toggle = preferences.passive, enabled = ready) {
            saveAutoPreference { DataStore.alinkAutoPassive = !DataStore.alinkAutoPassive }
        }, 17)
        body.add(card(getString(R.string.alink_ref_recovery), getString(R.string.alink_ref_recovery_hint), AlinkIcon.REFRESH,
            toggle = preferences.recover, enabled = ready) {
            saveAutoPreference { DataStore.alinkRecover = !DataStore.alinkRecover }
        }, 8)
        val priority = sources.firstOrNull { it.id == preferences.preferredSource }
        body.add(card(getString(R.string.liquid_auto_priority),
            priority?.displayName() ?: getString(R.string.liquid_auto_no_priority), AlinkIcon.STAR,
            enabled = ready && sources.isNotEmpty()) {
            val options = listOf(0L to getString(R.string.liquid_auto_no_priority)) + sources.map { it.id to it.displayName() }
            val current = options.indexOfFirst { it.first == priority?.id }.coerceAtLeast(0)
            zenDialog().setTitle(R.string.liquid_auto_priority)
                .setSingleChoiceItems(options.map { it.second }.toTypedArray(), current) { dialog, index ->
                    dialog.dismiss()
                    if (current != index) saveAutoPreference { DataStore.alinkAutoPreferredGroup = options[index].first }
                }.setNegativeButton(android.R.string.cancel, null).show()
        }, 8)
        body.add(text(getString(R.string.liquid_auto_priority_hint), 12, ZenPalette.secondary), 8)
        drawAutoOptions(ready)
    }

    private fun drawAutoOptions(ready: Boolean): Unit = with(zen) {
        val options = preferences.auto
        val modes = listOf("" to R.string.alink_balance_off, "rotate" to R.string.alink_balance_rotate,
            "connection" to R.string.alink_balance_connection)
        val mode = modes.indexOfFirst { it.first == options.balance }.coerceAtLeast(0)
        body.add(card(getString(R.string.alink_balance), getString(modes[mode].second) + "\n" + getString(R.string.balance_help),
            AlinkIcon.ROUTE, enabled = ready && preferences.recover) {
            zenDialog().setTitle(R.string.alink_balance)
                .setSingleChoiceItems(modes.map { getString(it.second) }.toTypedArray(), mode) { dialog, index ->
                    dialog.dismiss()
                    if (index != mode) saveAutoPreference { DataStore.alinkAutoBalance = modes[index].first }
                }.setNegativeButton(android.R.string.cancel, null).show()
        }, 12)
        body.add(card(getString(R.string.alink_auto_interrupt), getString(R.string.alink_auto_interrupt_hint),
            AlinkIcon.REFRESH, enabled = ready, toggle = options.interrupt) {
            saveAutoPreference { DataStore.alinkAutoInterrupt = !DataStore.alinkAutoInterrupt }
        }, 8)
        autoNumber(R.string.alink_auto_pool, options.pool, 2..32, ready && preferences.recover) {
            DataStore.alinkAutoReadySize = DataStore.alinkAutoReadySize.coerceAtMost(it)
            DataStore.alinkAutoPoolSize = it
        }
        autoNumber(R.string.alink_auto_ready, options.ready, 1..options.pool.coerceIn(2, 32), ready && preferences.recover) {
            DataStore.alinkAutoReadySize = it
        }
        autoNumber(R.string.alink_auto_interval, options.interval, 10..3600, ready, allowZero = true) {
            DataStore.alinkAutoInterval = it
        }
        autoNumber(R.string.alink_auto_tolerance, options.tolerance, 10..5000, ready, allowZero = true) {
            DataStore.alinkAutoTolerance = it
        }
        autoNumber(R.string.alink_auto_max_rtt, options.maxRtt, 10..10000, ready, allowZero = true) {
            DataStore.alinkAutoMaxRtt = it
        }
    }

    private fun autoNumber(title: Int, current: Int, range: IntRange, ready: Boolean, allowZero: Boolean = false,
                           save: (Int) -> Unit): Unit = with(zen) {
        val detail = if (allowZero) getString(R.string.alink_auto_range_reset, range.first, range.last)
            else getString(R.string.alink_auto_range, range.first, range.last)
        val hint = when (title) {
            R.string.alink_auto_pool -> R.string.pool_help
            R.string.alink_auto_ready -> R.string.ready_help
            R.string.alink_auto_interval -> R.string.interval_help
            R.string.alink_auto_tolerance -> R.string.tolerance_help
            else -> R.string.max_rtt_help
        }
        body.add(card(getString(title), "$current · $detail\n" + getString(hint), AlinkIcon.SIGNAL, enabled = ready) {
            editValue(title, current.toString(), InputType.TYPE_CLASS_NUMBER) { value ->
                val number = value.toIntOrNull()
                if (number == null || (number !in range && !(allowZero && number == 0))) false
                else { if (number != current) saveAutoPreference { save(number) }; true }
            }
        }, 8)
    }

    private fun drawSettings(): Unit = with(zen) {
        val ready = !settingsLoading && !changing
        body.add(card(getString(R.string.alink_ref_boot), getString(R.string.alink_ref_boot_hint), AlinkIcon.BOLT,
            toggle = preferences.boot, enabled = ready) {
            savePreference {
                val enabled = !DataStore.rememberEnable
                DataStore.rememberEnable = enabled
                BootReceiver.enabled = enabled
                if (enabled && DataStore.alinkAutomatic) AlinkProfiles.prepareSelection()
            }
        }, 10)
        body.add(card(getString(R.string.alink_ref_routing), "", AlinkIcon.ROUTE) { showPage(Page.ROUTING) }, 8)
        body.add(card(getString(R.string.liquid_auto_profile), getString(autoPolicyTitle(preferences.autoPolicy)), AlinkIcon.BOLT) {
            showPage(Page.AUTO_PICK)
        }, 8)
        body.add(card(getString(R.string.alink_ref_notifications), getString(R.string.zen_menu_events), AlinkIcon.BELL) {
            showPage(Page.NOTIFICATIONS)
        }, 10)
        body.add(card(getString(R.string.zen_menu_privacy), getString(R.string.zen_home_privacy_hint), AlinkIcon.SHIELD) {
            showPage(Page.PRIVACY)
        }, 8)
        body.add(card(getString(R.string.zen_menu_stats), "", AlinkIcon.SIGNAL) {
            showPage(Page.STATS)
        }, 8)
        body.add(journalLink(), 8)
        body.add(card(getString(R.string.zen_menu_support), "", AlinkIcon.HELP) {
            showPage(Page.SUPPORT)
        }, 8)
        if (!BuildConfig.IN_APP_UPDATER) return@with
        body.add(card(
            getString(R.string.alink_ref_updates), getString(R.string.alink_ref_update_check_version, BuildConfig.VERSION_NAME),
            AlinkIcon.REFRESH,
        ) { showPage(Page.UPDATES) }, 13)
    }

    private fun drawUpdates(): Unit = with(zen) {
        val ready = !settingsLoading && !changing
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
            getString(R.string.update_check), getString(R.string.alink_ref_update_check_version, BuildConfig.VERSION_NAME), AlinkIcon.SEARCH,
            enabled = ready,
        ) { UpdateActivity.start(this@AlinkActivity) }, 8)
        if (preferences.customUpdate) body.add(card(
            getString(R.string.alink_custom_channel), getString(R.string.alink_ref_update_channel_ready),
            AlinkIcon.SERVER, enabled = ready,
        ) { editUpdateChannel() }, 8)
        ZenUpdateHistory.draw(zen, body)
    }

    private fun notificationsCard(): LinearLayout = zen.card(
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

    private fun copyJournal() {
        val periods = intArrayOf(1, 5, 15, 30, 60)
        zenDialog().setTitle(R.string.alink_journal_copy_period)
            .setItems(periods.map { getString(R.string.alink_journal_minutes, it) }.toTypedArray()) { _, index ->
                lifecycleScope.launch {
                    val result = journal.copy(periods[index])
                    if (page == Page.JOURNAL) showMessage(result)
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun drawExpert(): Unit = with(zen) {
        val ready = autoSettingsReady()
        body.add(card(getString(R.string.alink_ref_expert_hint), getString(R.string.alink_ref_expert_warning), AlinkIcon.SHIELD_ALERT,
            highlighted = true, accent = ZenPalette.warning), 12)
        body.add(card("IPv6", getString(R.string.alink_ref_expert_ipv6), AlinkIcon.ROUTE, toggle = preferences.ipv6, enabled = ready) {
            savePreference(reload = true) { DataStore.alinkIpv6 = !DataStore.alinkIpv6 }
        }, 8)
        body.add(card("DNS", getString(R.string.alink_ref_expert_dns) + "\n" + preferences.dns.ifBlank { getString(R.string.alink_auto_default) }, AlinkIcon.GLOBE, enabled = ready) {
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
    }

    private fun searchField(hint: Int, value: String, search: (String) -> Unit) = with(zen) {
        row().apply {
            background = box(ZenPalette.input, 11, ZenPalette.edge)
            setPadding(dp(12), 0, dp(12), 0)
            addView(icon(AlinkIcon.SEARCH), LinearLayout.LayoutParams(dp(18), dp(18)))
            addView(EditText(this@AlinkActivity).apply {
                background = null
                setTextColor(ZenPalette.ink)
                setHintTextColor(ZenPalette.secondary)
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
        val field = zen.column().apply {
            setPadding(zen.dp(22), 0, zen.dp(22), 0)
            addView(input)
        }
        val dialog = zenDialog().setTitle(title).setView(field)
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
        if (pendingRedraw != null || isFinishing || isDestroyed) return
        pendingRedraw = Runnable {
            pendingRedraw = null
            if (isFinishing || isDestroyed) return@Runnable
            val offset = scroll.scrollY
            drawPage()
            restoreScroll(offset)
        }.also(body::postOnAnimation)
    }

    private fun restoreScroll(offset: Int) {
        val generation = drawGeneration
        scroll.post {
            if (generation == drawGeneration && !isDestroyed) scroll.scrollTo(0, offset)
        }
    }

    private fun probeDetail(profile: ProxyEntity): CharSequence {
        val row = probe.rows[profile.id] ?: return profile.displayType()
        val result = when (probeStatus(row)) {
            ProbeStatus.MEASURED -> getString(R.string.alink_probe_ms, row.latency)
            ProbeStatus.TIMEOUT -> getString(R.string.alink_probe_timeout)
            ProbeStatus.UNAVAILABLE -> getString(R.string.alink_probe_unavailable)
            ProbeStatus.PENDING -> getString(if (probe.running) R.string.alink_probe_wait else R.string.alink_probe_missing)
        }
        val prefix = "${profile.displayType()} · "
        if (probeStatus(row) != ProbeStatus.MEASURED) return prefix + result
        val color = when {
            row.latency <= 100 -> ZenPalette.success
            row.latency <= 200 -> ZenPalette.warning
            else -> ZenPalette.accent
        }
        return android.text.SpannableString(prefix + result).apply {
            setSpan(android.text.style.ForegroundColorSpan(color), prefix.length, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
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
        val dialog = zenDialog().setTitle(R.string.alink_custom_channel)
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

    private fun setRoute(id: Long?, group: ServerGroup? = null) {
        if (selectionLocked() || (id == null && automatic && group == preferences.group) || (!automatic && id == selectedId)) return
        val wasConnected = state.connected
        changing = true
        lifecycleScope.launch {
            try {
                val target = withContext(Dispatchers.IO) {
                    AlinkProfiles.selectRoute(id, group)
                }
                if (target == null) {
                    showMessage(R.string.alink_routes_empty)
                    return@launch
                }
                selectedId = target
                automatic = id == null
                if (wasConnected && state.connected) SagerNet.reloadService()
                updateTunnel()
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

    private fun drawImport(): Unit = with(zen) {
        body.add(text(getString(R.string.alink_add_help), 13, ZenPalette.secondary), 12)
        val editor = EditText(this@AlinkActivity).apply {
            setTextColor(ZenPalette.ink)
            setHintTextColor(ZenPalette.secondary)
            setHint(R.string.alink_add_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled = false
            gravity = Gravity.TOP or Gravity.START
            minLines = 4
            maxLines = 7
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = box(ZenPalette.input, 11, ZenPalette.edge)
        }
        input = editor
        body.isFocusableInTouchMode = true
        body.requestFocus()
        body.add(editor, 16)
        val name = EditText(this@AlinkActivity).apply {
            setTextColor(ZenPalette.ink)
            setHintTextColor(ZenPalette.secondary)
            setHint(R.string.alink_source_default)
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            filters = arrayOf(android.text.InputFilter.LengthFilter(80))
            id = View.generateViewId()
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = box(ZenPalette.input, 11, ZenPalette.edge)
        }
        body.add(text(getString(R.string.alink_source_name), 13, strong = true).apply { labelFor = name.id }, 16)
        body.add(name, 6)
        body.add(button(getString(R.string.alink_import), primary = true) {
            val payload = editor.text.toString()
            if (payload.isBlank()) editor.error = getString(R.string.alink_add_hint) else importPayload(payload, name.text.toString().trim())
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

    private fun importPayload(raw: String, customName: String) {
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
                            if (customName.isNotEmpty() && customName != existing.name) {
                                existing.name = customName
                                GroupRepo.save(existing)
                            }
                            SubscriptionClient.refreshGroup(existing.id, showDiff = false)
                            R.string.alink_source_added
                        } else if (SubscriptionClient.subscribeUrl(http.toString(), customName.ifEmpty { http.host }, autoUpdate = true) > 0) {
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
            if (result != R.string.alink_import_failed && page == Page.IMPORT) showPage(Page.SUBSCRIPTIONS)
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
        zenDialog()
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
                    val trafficPlan = AlinkRouting.trafficPlan()
                    val candidates = AlinkProfiles.candidates()
                    Library(
                        candidates, AlinkProfiles.categories(candidates),
                        GroupRepo.all().filter { it.isSubscription && !it.archive },
                        DataStore.alinkAutomatic,
                        DataStore.selectedProxy,
                        trafficPlan,
                        if (trafficPlan.mode == AlinkTrafficMode.AUTO) routingIcons.load(trafficPlan.packages - trafficPlan.browsers) else emptyList(),
                        Preferences(
                            group = ServerGroup.from(DataStore.alinkServerGroup),
                            pollSeconds = DataStore.alinkProbeSeconds,
                            introduced = DataStore.alinkIntroDone,
                            boot = DataStore.rememberEnable,
                            recover = DataStore.alinkRecover,
                            autoPolicy = AlinkAutoPolicy.fromStored(DataStore.alinkAutoPolicy),
                            passive = DataStore.alinkAutoPassive,
                            auto = AutoOptions(
                                DataStore.alinkAutoBalance, DataStore.alinkAutoPoolSize, DataStore.alinkAutoReadySize,
                                DataStore.alinkAutoInterval, DataStore.alinkAutoTolerance, DataStore.alinkAutoMaxRtt,
                                DataStore.alinkAutoInterrupt,
                            ),
                            adblock = DataStore.adblockEnable,
                            preferredSource = DataStore.alinkAutoPreferredGroup,
                            favorites = DataStore.alinkFavoriteIds.toSet(),
                            traffic = trafficPlan.mode,
                            manual = DataStore.alinkManualPackages.toSet(),
                            smartOverrides = DataStore.alinkSmartOverrides,
                            updateAlerts = DataStore.updateAlerts,
                            autoUpdate = DataStore.updateCheckAuto,
                            prefetchUpdate = DataStore.alinkUpdatePrefetch,
                            customUpdate = UpdateChecker.manifestEndpoint(DataStore.alinkUpdateUrl) != UpdateChecker.RELEASE_MANIFEST_URL,
                            ipv6 = DataStore.alinkIpv6,
                            mtu = DataStore.vpnMtu,
                            dns = DataStore.alinkRemoteDns,
                        ),
                    )
                }
                profiles = library.profiles
                categories = library.categories
                sources = library.sources
                automatic = library.automatic
                selectedId = library.selectedId
                val firstLoad = settingsLoading
                preferences = library.preferences
                if (!preferences.autoUpdate || !preferences.prefetchUpdate) readyUpdate.visibility = View.GONE
                updateVisibleServerIds()
                homeTraffic = library.trafficPlan
                homeAppIcons = library.appIcons
                loading = false
                settingsLoading = false
                if (firstLoad && !preferences.introduced && profiles.isEmpty() && sources.isEmpty() && page == Page.TUNNEL) {
                    showPage(Page.WELCOME)
                } else when (page) {
                    Page.TUNNEL -> if (dashboard == null) drawPage() else updateTunnel()
                    Page.WELCOME, Page.IMPORT, Page.STATS, Page.SUPPORT, Page.PRIVACY -> Unit
                    else -> redrawInPlace()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (page == Page.TUNNEL && dashboard == null) drawPage()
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
            showPage(Page.SUBSCRIPTIONS)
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
        animateConnection = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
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
            sessionTraffic.clear()
            healthy = false
            hasCheckedHealth = false
            tunnelLatency = null
            receiveBps = -1
            sendBps = -1
            healthGeneration++
            connectedAt = 0L
            switching = false
            resetDirections()
        }
        this.state = state
        if (state == State.Idle || state == State.Stopped || state == State.Stopping) animateConnection = false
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
        if (changed && page in listOf(Page.ROUTES, Page.AUTO_PICK, Page.EXPERT)) redrawInPlace()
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
        if (state.connected) sessionTraffic.setTotals(stats)
        receiveBps = stats.rxRateProxy
        sendBps = stats.txRateProxy
        if (page == Page.TUNNEL && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) updateTunnel()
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
