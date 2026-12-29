package run.w10m.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.io.File

/**
 * Settings and Menu hub, opened either from the launcher icon's long-press shortcut
 * (`res/xml/shortcuts.xml`, patterned after `tiann/iDroid`) or from the in-app Menu button.
 *
 * Hosts: App version & self-update controls, GitHub download mirror selector, Windows image
 * & APK overlay info, live log viewer, GPU toggle, and shutdown.
 */
class SettingsActivity : Activity() {
    private enum class Page { MAIN, LOGS }
    private enum class LogSource { KERNEL, UNPACK, PREVIOUS }

    private lateinit var session: Session
    private lateinit var updater: AppUpdater
    private val mainHandler = Handler(Looper.getMainLooper())

    private var page = Page.MAIN
    private var logSource = LogSource.KERNEL

    private lateinit var root: LinearLayout
    private lateinit var headerTitle: TextView
    private lateinit var headerAction: TextView
    private lateinit var mainScroll: ScrollView
    private lateinit var logsContainer: LinearLayout

    // Update card views
    private lateinit var updateStatusText: TextView
    private lateinit var updateSubText: TextView
    private lateinit var updateProgress: ProgressBar
    private lateinit var updateNotesView: TextView
    private lateinit var updatePrimaryBtn: Button
    private lateinit var updateSecondaryBtn: Button

    // Mirror card views
    private lateinit var mirrorValueView: TextView

    // Image card views
    private lateinit var imageTargetView: TextView
    private lateinit var imageInstalledView: TextView
    private lateinit var imageShaRow: LinearLayout
    private lateinit var imageShaView: TextView
    private lateinit var imageStatusView: TextView
    private lateinit var imageOverlayView: TextView
    private lateinit var imageActionBtn: Button

    // Tools card views
    private lateinit var logsSummaryView: TextView
    private lateinit var gpuRow: LinearLayout
    private lateinit var gpuSwitch: Switch
    private lateinit var turnOffRow: LinearLayout

    // Logs subpage views
    private lateinit var tabKernel: TextView
    private lateinit var tabUnpack: TextView
    private lateinit var tabPrev: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var logTextView: TextView

    private val updateListener: (AppUpdater.State) -> Unit = { state ->
        if (!isDestroyed) renderUpdateState(state)
    }

    private val logRefresher = object : Runnable {
        override fun run() {
            if (isDestroyed || page != Page.LOGS) return
            updateLogContent()
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        session = Session.get(this)
        updater = AppUpdater.get(this)
        updater.onAppStart()

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG_DARK)
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }

        root.addView(buildHeader())
        mainScroll = buildMainPage()
        logsContainer = buildLogsPage()
        root.addView(mainScroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(logsContainer, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, ::handleBack)
        }

        showPage(Page.MAIN)
    }

    override fun onResume() {
        super.onResume()
        updater.settingsInFront = true
        updater.onActivityResumed(this)
        updater.addListener(updateListener)
        refreshDynamicInfo()
        if (page == Page.LOGS) startLogRefresh()
    }

    override fun onPause() {
        updater.removeListener(updateListener)
        updater.settingsInFront = false
        updater.onActivityPaused(this)
        stopLogRefresh()
        super.onPause()
    }

    override fun onDestroy() {
        updater.onActivityDestroyed(this)
        stopLogRefresh()
        super.onDestroy()
    }

    private fun handleBack() {
        if (page == Page.LOGS) {
            showPage(Page.MAIN)
        } else {
            finish()
        }
    }

    @Deprecated("Only called before Android 13")
    override fun onBackPressed() = handleBack()

    private fun showPage(target: Page) {
        page = target
        mainScroll.visibility = if (target == Page.MAIN) View.VISIBLE else View.GONE
        logsContainer.visibility = if (target == Page.LOGS) View.VISIBLE else View.GONE
        if (target == Page.MAIN) {
            headerTitle.setText(R.string.settings_title)
            headerAction.visibility = View.GONE
            stopLogRefresh()
            refreshDynamicInfo()
        } else {
            headerTitle.setText(R.string.log)
            headerAction.setText(R.string.copy)
            headerAction.visibility = View.VISIBLE
            selectDefaultLogSource()
            startLogRefresh()
        }
    }

    private fun buildHeader(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(CARD_BG)
            setPadding(dp(8), dp(10), dp(12), dp(10))
        }
        val backBtn = TextView(this).apply {
            text = "←"
            textSize = 22f
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(4), dp(16), dp(4))
            setOnClickListener { handleBack() }
        }
        headerTitle = TextView(this).apply {
            textSize = 19f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
        }
        headerAction = TextView(this).apply {
            textSize = 14f
            setTextColor(ACCENT)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            visibility = View.GONE
            setOnClickListener { copyCurrentLog() }
        }
        bar.addView(backBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        bar.addView(headerTitle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        bar.addView(headerAction, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        return bar
    }

    private fun buildMainPage(): ScrollView {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(28))
        }

        // 1. App Version & Self-Update card
        body.addView(sectionHeader(R.string.settings_section_update))
        body.addView(buildUpdateCard())

        // 2. Download Mirror card
        body.addView(sectionHeader(R.string.settings_section_mirror))
        body.addView(buildMirrorCard())

        // 3. Windows Image Info card
        body.addView(sectionHeader(R.string.settings_section_image))
        body.addView(buildImageCard())

        // 4. Logs & System card
        body.addView(sectionHeader(R.string.settings_section_tools))
        body.addView(buildToolsCard())

        return ScrollView(this).apply { addView(body) }
    }

    private fun sectionHeader(resId: Int): TextView = TextView(this).apply {
        setText(resId)
        textSize = 13f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(ACCENT)
        setPadding(dp(4), dp(16), dp(4), dp(6))
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(CARD_BG)
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), CARD_STROKE)
        }
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(CARD_STROKE)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply {
            topMargin = dp(10)
            bottomMargin = dp(10)
        }
    }

    private fun buildUpdateCard(): View {
        val c = card()
        val versionLine = TextView(this).apply {
            val base = getString(R.string.settings_version_format, updater.installedVersionName, updater.installedVersionCode)
            text = if (BuildConfig.DEBUG) "$base · debug" else base
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
        }
        updateStatusText = TextView(this).apply {
            textSize = 14f
            setTextColor(TEXT_PRIMARY)
            setPadding(0, dp(6), 0, 0)
        }
        updateSubText = TextView(this).apply {
            textSize = 12f
            setTextColor(TEXT_SECONDARY)
            setPadding(0, dp(3), 0, 0)
        }
        updateProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        updateNotesView = TextView(this).apply {
            textSize = 12f
            setTextColor(TEXT_PRIMARY)
            background = GradientDrawable().apply {
                setColor(0xFF101010.toInt())
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), CARD_STROKE)
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            visibility = View.GONE
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        updatePrimaryBtn = Button(this).apply {
            isAllCaps = false
            setText(R.string.update_action_check)
        }
        updateSecondaryBtn = Button(this).apply {
            isAllCaps = false
            setText(R.string.update_action_check)
            visibility = View.GONE
        }
        btnRow.addView(updatePrimaryBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        btnRow.addView(
            updateSecondaryBtn,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) },
        )

        val autoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val autoLabel = TextView(this).apply {
            setText(R.string.settings_auto_update)
            textSize = 14f
            setTextColor(TEXT_PRIMARY)
        }
        val autoSwitch = Switch(this).apply {
            isChecked = updater.autoUpdateEnabled
            setOnCheckedChangeListener { _, checked ->
                updater.autoUpdateEnabled = checked
                if (checked) updater.checkIfDue()
            }
        }
        autoRow.addView(autoLabel, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        autoRow.addView(autoSwitch, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        c.addView(versionLine)
        c.addView(updateStatusText)
        c.addView(updateSubText)
        c.addView(updateProgress, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        c.addView(updateNotesView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        c.addView(btnRow)
        c.addView(divider())
        c.addView(autoRow)
        return c
    }

    private fun buildMirrorCard(): View {
        val c = card()
        mirrorValueView = TextView(this).apply {
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
        }
        val hintView = TextView(this).apply {
            setText(R.string.mirror_summary_hint)
            textSize = 12f
            setTextColor(TEXT_SECONDARY)
            setPadding(0, dp(4), 0, 0)
        }
        c.addView(mirrorValueView)
        c.addView(hintView)
        c.setOnClickListener { showMirrorDialog() }
        return c
    }

    private fun buildImageCard(): View {
        val c = card()
        val (targetRow, targetVal) = keyValueRow(R.string.image_target_label)
        val (installedRow, installedVal) = keyValueRow(R.string.image_installed_label)
        val (shaRow, shaVal) = keyValueRow(R.string.image_sha_label)
        val (statusRow, statusVal) = keyValueRow(R.string.image_status_label)
        val (overlayRow, overlayVal) = keyValueRow(R.string.image_overlay_label)

        imageTargetView = targetVal
        imageInstalledView = installedVal
        imageShaRow = shaRow
        imageShaView = shaVal
        imageStatusView = statusVal
        imageOverlayView = overlayVal

        imageShaRow.setOnClickListener {
            val fullSha = session.windows.installedImageSha256() ?: return@setOnClickListener
            getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("SHA-256", fullSha))
            Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
        }

        imageActionBtn = Button(this).apply {
            isAllCaps = false
            setText(R.string.other_pack)
            setOnClickListener {
                session.choose()
                startActivity(
                    Intent(this@SettingsActivity, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                )
                finish()
            }
        }

        c.addView(targetRow)
        c.addView(installedRow)
        c.addView(imageShaRow)
        c.addView(statusRow)
        c.addView(overlayRow)
        c.addView(imageActionBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        return c
    }

    private fun keyValueRow(labelRes: Int): Pair<LinearLayout, TextView> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val label = TextView(this).apply {
            setText(labelRes)
            textSize = 13f
            setTextColor(TEXT_SECONDARY)
        }
        val value = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.END
        }
        row.addView(label, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        row.addView(value, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        return row to value
    }

    private fun buildToolsCard(): View {
        val c = card()

        // View Logs entry
        val logsRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(4))
            setOnClickListener { showPage(Page.LOGS) }
        }
        val logsTitle = TextView(this).apply {
            setText(R.string.settings_view_logs)
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
        }
        logsSummaryView = TextView(this).apply {
            textSize = 12f
            setTextColor(TEXT_SECONDARY)
            setPadding(0, dp(2), 0, 0)
        }
        logsRow.addView(logsTitle)
        logsRow.addView(logsSummaryView)
        c.addView(logsRow)

        // GPU switch row (visible when pntd3d.dll is on the drive)
        gpuRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        gpuRow.addView(divider())
        val gpuInner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val gpuLabel = TextView(this).apply {
            setText(R.string.gpu)
            textSize = 14f
            setTextColor(TEXT_PRIMARY)
        }
        gpuSwitch = Switch(this).apply {
            isChecked = session.windows.gpu
            setOnCheckedChangeListener { _, on -> session.windows.gpu = on }
        }
        gpuInner.addView(gpuLabel, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        gpuInner.addView(gpuSwitch, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        gpuRow.addView(gpuInner)
        c.addView(gpuRow)

        // Turn off Windows row (visible when Windows is running)
        turnOffRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        turnOffRow.addView(divider())
        val turnOffBtn = TextView(this).apply {
            setText(R.string.turn_off)
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(DANGER)
            setPadding(0, dp(4), 0, dp(4))
            setOnClickListener { confirmTurnOff() }
        }
        turnOffRow.addView(turnOffBtn)
        c.addView(turnOffRow)

        return c
    }

    private fun buildLogsPage(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF121212.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        fun makeTab(resId: Int, src: LogSource): TextView = TextView(this).apply {
            setText(resId)
            textSize = 13f
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                logSource = src
                updateTabStyles()
                updateLogContent(forceScroll = true)
            }
        }
        tabKernel = makeTab(R.string.settings_logs_kernel, LogSource.KERNEL)
        tabUnpack = makeTab(R.string.settings_logs_unpack, LogSource.UNPACK)
        tabPrev = makeTab(R.string.settings_logs_previous, LogSource.PREVIOUS)
        tabs.addView(tabKernel)
        tabs.addView(tabUnpack, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        tabs.addView(tabPrev, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })

        logTextView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10f
            setTextColor(0xFF4ADE80.toInt())
            setTextIsSelectable(true)
            setPadding(dp(10), dp(10), dp(10), dp(16))
        }
        logScroll = ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(logTextView)
        }

        box.addView(tabs, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        box.addView(logScroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        return box
    }

    private fun refreshDynamicInfo() {
        renderUpdateState(updater.state)
        renderMirrorInfo()
        renderImageInfo()
        renderToolsInfo()
    }

    private fun renderUpdateState(state: AppUpdater.State) {
        fun fmtSize(bytes: Long) = Formatter.formatShortFileSize(this, bytes)
        fun showNotes(update: UpdateManifest?) {
            if (update == null || update.notes.isEmpty()) {
                updateNotesView.visibility = View.GONE
            } else {
                val w = session.windows
                val installedImg = w.installedImageTag()?.removePrefix("local:")
                val extra = if (!w.packed && update.imageTag.isNotEmpty() && installedImg != null && installedImg != update.imageTag) {
                    "\n\n" + getString(R.string.update_prompt_image_note, update.imageTag)
                } else {
                    ""
                }
                updateNotesView.text = update.notes + extra
                updateNotesView.visibility = View.VISIBLE
            }
        }

        updateSecondaryBtn.visibility = View.GONE
        updatePrimaryBtn.isEnabled = true

        when (state) {
            AppUpdater.State.Idle -> {
                val pending = updater.pendingUpdate
                updateProgress.visibility = View.GONE
                if (pending != null) {
                    updateStatusText.text = getString(R.string.update_status_available, pending.versionName, fmtSize(pending.size))
                    updateSubText.text = lastCheckedSummary() ?: ""
                    showNotes(pending)
                    updatePrimaryBtn.setText(R.string.update_action_download)
                    updatePrimaryBtn.setOnClickListener { updater.checkNow() }
                } else if (updater.lastCheckedAt > 0L) {
                    updateStatusText.setText(R.string.update_status_up_to_date)
                    updateSubText.text = lastCheckedSummary() ?: ""
                    showNotes(null)
                    updatePrimaryBtn.setText(R.string.update_action_check)
                    updatePrimaryBtn.setOnClickListener { updater.checkNow() }
                } else {
                    updateStatusText.setText(R.string.update_status_never_checked)
                    updateSubText.text = ""
                    showNotes(null)
                    updatePrimaryBtn.setText(R.string.update_action_check)
                    updatePrimaryBtn.setOnClickListener { updater.checkNow() }
                }
            }
            AppUpdater.State.Checking -> {
                updateStatusText.setText(R.string.update_status_checking)
                updateSubText.text = lastCheckedSummary() ?: ""
                updateProgress.visibility = View.VISIBLE
                updateProgress.isIndeterminate = true
                showNotes(null)
                updatePrimaryBtn.setText(R.string.update_action_checking)
                updatePrimaryBtn.isEnabled = false
            }
            AppUpdater.State.UpToDate -> {
                updateStatusText.setText(R.string.update_status_up_to_date)
                updateSubText.text = lastCheckedSummary() ?: ""
                updateProgress.visibility = View.GONE
                showNotes(null)
                updatePrimaryBtn.setText(R.string.update_action_check)
                updatePrimaryBtn.setOnClickListener { updater.checkNow() }
            }
            is AppUpdater.State.Downloading -> {
                val total = state.update.size
                val pct = if (total > 0L) ((state.bytes * 100L) / total).toInt().coerceIn(0, 100) else 0
                updateStatusText.text = if (state.host.isNullOrEmpty()) {
                    getString(R.string.update_status_downloading, state.update.versionName, fmtSize(state.bytes), fmtSize(total), pct)
                } else {
                    getString(R.string.update_status_downloading_host, state.update.versionName, fmtSize(state.bytes), fmtSize(total), pct, state.host)
                }
                updateSubText.text = ""
                updateProgress.visibility = View.VISIBLE
                updateProgress.isIndeterminate = false
                updateProgress.progress = pct
                showNotes(state.update)
                updatePrimaryBtn.setText(R.string.update_action_downloading)
                updatePrimaryBtn.isEnabled = false
            }
            is AppUpdater.State.Ready -> {
                updateStatusText.text = getString(R.string.update_status_ready, state.update.versionName, fmtSize(state.update.size))
                updateSubText.text = lastCheckedSummary() ?: ""
                updateProgress.visibility = View.GONE
                showNotes(state.update)
                updatePrimaryBtn.setText(R.string.update_action_install)
                updatePrimaryBtn.setOnClickListener { updater.install(this) }
                updateSecondaryBtn.visibility = View.VISIBLE
                updateSecondaryBtn.setText(R.string.update_action_check)
                updateSecondaryBtn.setOnClickListener { updater.checkNow() }
            }
            is AppUpdater.State.Installing -> {
                updateStatusText.setText(R.string.update_status_installing)
                updateSubText.text = ""
                updateProgress.visibility = View.VISIBLE
                updateProgress.isIndeterminate = true
                showNotes(state.update)
                updatePrimaryBtn.setText(R.string.update_action_installing)
                updatePrimaryBtn.isEnabled = false
            }
            is AppUpdater.State.Failed -> {
                updateStatusText.text = getString(R.string.update_status_failed, AppUpdater.describe(this, state.reason))
                updateSubText.text = state.detail
                updateProgress.visibility = View.GONE
                showNotes(null)
                updatePrimaryBtn.setText(R.string.update_action_retry)
                updatePrimaryBtn.setOnClickListener { updater.checkNow() }
            }
        }
        updateSubText.visibility = if (updateSubText.text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    private fun lastCheckedSummary(): String? {
        val at = updater.lastCheckedAt.takeIf { it > 0L } ?: return null
        val now = System.currentTimeMillis()
        val ago = if (now - at in 0 until DateUtils.MINUTE_IN_MILLIS) {
            getString(R.string.update_just_now)
        } else {
            DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString()
        }
        return getString(R.string.update_last_checked, ago)
    }

    private fun renderMirrorInfo() {
        val m = session.windows.mirrors
        mirrorValueView.text = when (m.mode()) {
            GitHubMirrors.Mode.AUTO -> {
                val cached = m.cachedAutoHost()
                if (cached != null) getString(R.string.mirror_auto_with_host, cached)
                else getString(R.string.mirror_auto)
            }
            GitHubMirrors.Mode.OFFICIAL -> getString(R.string.mirror_official)
            GitHubMirrors.Mode.PROXY -> m.selectedProxyPrefix()?.let(GitHubMirrors::hostOf) ?: getString(R.string.mirror_auto)
        }
    }

    private fun showMirrorDialog() {
        val m = session.windows.mirrors
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        var checked = 0

        labels += getString(R.string.mirror_auto)
        actions += { m.setAuto(); renderMirrorInfo() }
        if (m.mode() == GitHubMirrors.Mode.AUTO) checked = 0

        labels += getString(R.string.mirror_official)
        actions += { m.setOfficial(); renderMirrorInfo() }
        if (m.mode() == GitHubMirrors.Mode.OFFICIAL) checked = 1

        val currentProxy = m.selectedProxyPrefix()
        for (prefix in GitHubMirrors.GITHUB_PROXIES) {
            val idx = labels.size
            labels += GitHubMirrors.hostOf(prefix)
            actions += { m.setProxy(prefix); renderMirrorInfo() }
            if (m.mode() == GitHubMirrors.Mode.PROXY && currentProxy == prefix) checked = idx
        }

        val isCustom = m.mode() == GitHubMirrors.Mode.PROXY && currentProxy != null && currentProxy !in GitHubMirrors.GITHUB_PROXIES
        val customIdx = labels.size
        labels += if (isCustom) "${getString(R.string.mirror_custom)} (${GitHubMirrors.hostOf(currentProxy!!)})" else getString(R.string.mirror_custom)
        actions += { showCustomMirrorDialog(currentProxy) }
        if (isCustom) checked = customIdx

        AlertDialog.Builder(this)
            .setTitle(R.string.mirror_dialog_title)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { d, which ->
                d.dismiss()
                actions[which]()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showCustomMirrorDialog(current: String?) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setHint(R.string.mirror_custom_hint)
            if (current != null && current !in GitHubMirrors.GITHUB_PROXIES) setText(current)
            setSelection(text.length)
        }
        val box = LinearLayout(this).apply {
            setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.mirror_custom_title)
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (session.windows.mirrors.setProxy(input.text.toString())) {
                    renderMirrorInfo()
                } else {
                    Toast.makeText(this, R.string.mirror_custom_invalid, Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun renderImageInfo() {
        val w = session.windows
        imageTargetView.text = "${w.imageTag} (${w.imageAsset})"

        val installedTag = w.installedImageTag()
        imageInstalledView.text = when {
            w.packed -> getString(R.string.image_installed_builtin)
            !w.isImageInstalled() -> getString(R.string.image_installed_none)
            installedTag == null -> getString(R.string.image_installed_unknown)
            installedTag.startsWith("local:") -> getString(R.string.image_installed_local, installedTag.removePrefix("local:"))
            else -> installedTag
        }

        val sha = w.installedImageSha256()
        if (sha != null) {
            imageShaRow.visibility = View.VISIBLE
            imageShaView.text = "${sha.take(16)}…"
        } else {
            imageShaRow.visibility = View.GONE
        }

        imageStatusView.text = when {
            w.packed -> getString(R.string.image_installed_builtin)
            !w.isImageInstalled() -> getString(R.string.image_status_missing)
            w.hasImageUpdate() -> getString(R.string.image_status_update, w.imageTag)
            else -> getString(R.string.image_status_ok)
        }

        val overlay = w.overlayInfo
        imageOverlayView.text = if (overlay.fileCount > 0) {
            getString(R.string.image_overlay_summary, overlay.fileCount, Formatter.formatShortFileSize(this, overlay.totalBytes))
        } else {
            getString(R.string.image_overlay_none)
        }

        val busy = session.state is Session.State.Unpacking
        imageActionBtn.visibility = if (!w.packed && w.unfit() == null) View.VISIBLE else View.GONE
        imageActionBtn.isEnabled = !busy
    }

    private fun renderToolsInfo() {
        val w = session.windows
        val parts = mutableListOf<String>()
        if (w.kernelLog.isFile && w.kernelLog.length() > 0L) {
            parts += "${getString(R.string.settings_logs_kernel)}: ${Formatter.formatShortFileSize(this, w.kernelLog.length())}"
        }
        if (w.unpackLog.isFile && w.unpackLog.length() > 0L) {
            parts += "${getString(R.string.settings_logs_unpack)}: ${Formatter.formatShortFileSize(this, w.unpackLog.length())}"
        }
        logsSummaryView.text = if (parts.isEmpty()) getString(R.string.settings_logs_empty) else parts.joinToString(" · ")

        gpuRow.visibility = if (w.gpuDriver()) View.VISIBLE else View.GONE
        gpuSwitch.isChecked = w.gpu

        turnOffRow.visibility = if (session.state == Session.State.Running) View.VISIBLE else View.GONE
    }

    private fun confirmTurnOff() {
        AlertDialog.Builder(this)
            .setTitle(R.string.turn_off)
            .setMessage(R.string.settings_turn_off_confirm)
            .setPositiveButton(R.string.turn_off) { _, _ ->
                session.turnOff()
                finish()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ── Logs subpage ────────────────────────────────────────────────────────

    private fun previousKernelLog(): File = File(filesDir, "kernel.last.log")

    private fun selectDefaultLogSource() {
        val w = session.windows
        logSource = if (session.state is Session.State.Unpacking || !w.kernelLog.isFile || w.kernelLog.length() == 0L) {
            if (w.unpackLog.isFile && w.unpackLog.length() > 0L) LogSource.UNPACK else LogSource.KERNEL
        } else {
            LogSource.KERNEL
        }
        tabPrev.visibility = if (previousKernelLog().isFile && previousKernelLog().length() > 0L) View.VISIBLE else View.GONE
        updateTabStyles()
        updateLogContent(forceScroll = true)
    }

    private fun updateTabStyles() {
        fun style(v: TextView, active: Boolean) {
            v.setTextColor(if (active) Color.WHITE else TEXT_SECONDARY)
            v.background = GradientDrawable().apply {
                setColor(if (active) ACCENT else CARD_BG)
                cornerRadius = dp(6).toFloat()
            }
        }
        style(tabKernel, logSource == LogSource.KERNEL)
        style(tabUnpack, logSource == LogSource.UNPACK)
        style(tabPrev, logSource == LogSource.PREVIOUS)
    }

    private fun activeLogFile(): File = when (logSource) {
        LogSource.KERNEL -> session.windows.kernelLog
        LogSource.UNPACK -> session.windows.unpackLog
        LogSource.PREVIOUS -> previousKernelLog()
    }

    private fun updateLogContent(forceScroll: Boolean = false) {
        val text = Windows.tail(activeLogFile(), 32_000).ifEmpty { getString(R.string.settings_logs_empty) }
        if (text != logTextView.text.toString()) {
            logTextView.text = text
            if (forceScroll) logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun copyCurrentLog() {
        val content = Windows.tail(activeLogFile(), 200_000)
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText(getString(R.string.log), content))
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private fun startLogRefresh() {
        stopLogRefresh()
        mainHandler.post(logRefresher)
    }

    private fun stopLogRefresh() {
        mainHandler.removeCallbacks(logRefresher)
    }

    companion object {
        private const val BG_DARK = 0xFF000000.toInt()
        private const val CARD_BG = 0xFF181818.toInt()
        private const val CARD_STROKE = 0xFF2C2C2C.toInt()
        private const val ACCENT = 0xFF0078D7.toInt()
        private const val DANGER = 0xFFFF5C5C.toInt()
        private const val TEXT_PRIMARY = 0xFFE5E5E5.toInt()
        private const val TEXT_SECONDARY = 0xFF9E9E9E.toInt()
    }
}
