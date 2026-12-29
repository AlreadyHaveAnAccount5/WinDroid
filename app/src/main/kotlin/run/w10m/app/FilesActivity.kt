package run.w10m.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.io.File

/**
 * Simple two-way Android <-> Windows file transfer hub.
 *
 * Lets users browse Windows Public folders (`Downloads`, `Documents`, `Pictures`, `Videos`, `Music`)
 * and `C:\`, import single/multiple files or whole folders from Android into Windows, export files
 * to Android Downloads (`Downloads/WinDroid/`) or any Android app, launch the on-demand LAN Web Portal,
 * and one-tap install `.appx` / `.appxbundle` / `.msix` / `.xap` / `.cer` / `.zip` packages.
 */
class FilesActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var portal: WebPortal

    private var rootDir: File? = null
    private var currentDir: File? = null
    private var activeTab: String = "Downloads"
    private var pendingExportFile: File? = null

    private lateinit var pathView: TextView
    private lateinit var tabRow: LinearLayout
    private lateinit var listContainer: LinearLayout
    private lateinit var emptyView: TextView
    private lateinit var portalSwitch: Switch
    private lateinit var portalUrlView: TextView

    private val portalListener: () -> Unit = {
        main.post { if (!isDestroyed) renderPortalBar() }
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        portal = WebPortal.get(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG_DARK)
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }

        root.addView(buildHeader())
        root.addView(buildFolderTabs())
        root.addView(buildActionBar())
        root.addView(buildPortalBar())

        pathView = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(TEXT_SECONDARY)
            setPadding(dp(16), dp(8), dp(16), dp(6))
        }
        root.addView(pathView)

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(2), dp(12), dp(24))
        }
        emptyView = TextView(this).apply {
            textSize = 14f
            setTextColor(TEXT_SECONDARY)
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(40), dp(24), dp(40))
            visibility = View.GONE
        }
        val scrollBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(listContainer)
            addView(emptyView)
        }
        root.addView(ScrollView(this).apply { addView(scrollBody) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, ::handleBack)
        }

        openTab("Downloads")
    }

    override fun onResume() {
        super.onResume()
        portal.addListener(portalListener)
        renderPortalBar()
        refreshList()
    }

    override fun onPause() {
        portal.removeListener(portalListener)
        super.onPause()
    }

    private fun handleBack() {
        val cur = currentDir
        val base = rootDir
        if (cur != null && base != null && cur.canonicalFile != base.canonicalFile) {
            cur.parentFile?.let { parent ->
                if (WindowsFiles.isInside(base, parent)) {
                    currentDir = parent
                    refreshList()
                    return
                }
            }
        }
        finish()
    }

    @Deprecated("Only called before Android 13")
    override fun onBackPressed() = handleBack()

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
        val title = TextView(this).apply {
            setText(R.string.files_title)
            textSize = 19f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
        }
        val newDirBtn = TextView(this).apply {
            setText(R.string.files_new_folder)
            textSize = 13f
            setTextColor(ACCENT)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { showNewFolderDialog() }
        }
        val sysFilesBtn = TextView(this).apply {
            setText(R.string.files_system_app)
            textSize = 13f
            setTextColor(TEXT_SECONDARY)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setOnClickListener {
                runCatching { startActivity(WindowsFiles.openSystemFilesIntent(this@FilesActivity)) }
                    .onFailure { Toast.makeText(this@FilesActivity, R.string.files_system_app_missing, Toast.LENGTH_SHORT).show() }
            }
        }
        bar.addView(backBtn)
        bar.addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        bar.addView(newDirBtn)
        bar.addView(sysFilesBtn)
        return bar
    }

    private fun buildFolderTabs(): View {
        tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(10), dp(12), dp(6))
        }
        val tabs = WindowsFiles.PUBLIC_FOLDERS + listOf("C:\\")
        for (name in tabs) {
            val tv = TextView(this).apply {
                text = name
                textSize = 13f
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener { openTab(name) }
            }
            tabRow.addView(tv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(8) })
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(0xFF101010.toInt())
            addView(tabRow)
        }
    }

    private fun buildActionBar(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(6))
        }
        fun btn(res: Int, onClick: () -> Unit) = Button(this).apply {
            isAllCaps = false
            textSize = 12f
            setText(res)
            setOnClickListener { onClick() }
        }
        val importFilesBtn = btn(R.string.files_import_files) {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            runCatching { startActivityForResult(i, REQ_IMPORT_FILES) }
        }
        val importFolderBtn = btn(R.string.files_import_folder) {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            runCatching { startActivityForResult(i, REQ_IMPORT_FOLDER) }
        }
        val installAppBtn = btn(R.string.files_install_app) {
            startActivity(Intent(this, InstallActivity::class.java))
        }
        row.addView(importFilesBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(importFolderBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        row.addView(installAppBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        return row
    }

    private fun buildPortalBar(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(CARD_BG)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), CARD_STROKE)
            }
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(this).apply {
            setText(R.string.portal_title)
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
        }
        portalUrlView = TextView(this).apply {
            textSize = 12f
            setTextColor(TEXT_SECONDARY)
            setOnClickListener {
                if (!portal.running) return@setOnClickListener
                val url = portal.primaryUrl()
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Web Portal", url))
                Toast.makeText(this@FilesActivity, R.string.copied, Toast.LENGTH_SHORT).show()
            }
        }
        col.addView(title)
        col.addView(portalUrlView)

        portalSwitch = Switch(this).apply {
            setOnCheckedChangeListener { _, on ->
                if (on) {
                    if (!portal.start()) {
                        isChecked = false
                        Toast.makeText(this@FilesActivity, R.string.portal_start_failed, Toast.LENGTH_SHORT).show()
                    }
                } else {
                    portal.stop()
                }
                renderPortalBar()
            }
        }
        box.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        box.addView(portalSwitch, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        return LinearLayout(this).apply {
            setPadding(dp(12), dp(2), dp(12), dp(4))
            addView(box, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun renderPortalBar() {
        portalSwitch.isChecked = portal.running
        if (portal.running) {
            portalUrlView.text = getString(R.string.portal_running_url, portal.urls().joinToString("  ·  "))
            portalUrlView.setTextColor(ACCENT)
        } else {
            portalUrlView.setText(R.string.portal_stopped_hint)
            portalUrlView.setTextColor(TEXT_SECONDARY)
        }
    }

    private fun openTab(name: String) {
        activeTab = name
        for (i in 0 until tabRow.childCount) {
            val tv = tabRow.getChildAt(i) as TextView
            val active = tv.text.toString() == name
            tv.setTextColor(if (active) Color.WHITE else TEXT_SECONDARY)
            tv.background = GradientDrawable().apply {
                setColor(if (active) ACCENT else CARD_BG)
                cornerRadius = dp(8).toFloat()
            }
        }
        if (name == "C:\\") {
            rootDir = WindowsFiles.driveRoot(this)
            currentDir = rootDir
        } else {
            rootDir = WindowsFiles.publicFolder(this, name)
            currentDir = rootDir
        }
        refreshList()
    }

    private fun refreshList() {
        listContainer.removeAllViews()
        val cur = currentDir
        val drive = WindowsFiles.driveRoot(this)
        if (cur == null || drive == null || !cur.isDirectory) {
            pathView.text = ""
            emptyView.setText(R.string.installer_drive_not_ready)
            emptyView.visibility = View.VISIBLE
            return
        }
        pathView.text = WindowsFiles.toWindowsPath(drive, cur)

        val base = rootDir
        if (base != null && cur.canonicalFile != base.canonicalFile) {
            listContainer.addView(buildParentRow())
        }

        val entries = cur.listFiles()
            ?.filterNot { it.name.equals("desktop.ini", ignoreCase = true) || it.name.startsWith('.') }
            ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            .orEmpty()

        if (entries.isEmpty()) {
            emptyView.setText(R.string.files_empty)
            emptyView.visibility = View.VISIBLE
        } else {
            emptyView.visibility = View.GONE
            for (f in entries) listContainer.addView(buildFileRow(f))
        }
    }

    private fun buildParentRow(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(12), dp(12), dp(12))
        background = rowBackground()
        val tv = TextView(this@FilesActivity).apply {
            text = "↩  .. (${getString(R.string.files_parent)})"
            textSize = 14f
            setTextColor(TEXT_PRIMARY)
        }
        addView(tv)
        setOnClickListener { handleBack() }
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) }
    }

    private fun buildFileRow(file: File): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rowBackground()
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) }
        }
        val icon = TextView(this).apply {
            text = iconFor(file)
            textSize = 20f
            setPadding(0, 0, dp(12), 0)
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val nameTv = TextView(this).apply {
            text = file.name
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
        }
        val metaTv = TextView(this).apply {
            val time = DateUtils.getRelativeTimeSpanString(file.lastModified(), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            text = if (file.isDirectory) {
                "${file.list()?.size ?: 0} items · $time"
            } else {
                "${Formatter.formatShortFileSize(this@FilesActivity, file.length())} · $time"
            }
            textSize = 12f
            setTextColor(TEXT_SECONDARY)
        }
        col.addView(nameTv)
        col.addView(metaTv)
        row.addView(icon)
        row.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        if (!file.isDirectory && WindowsFiles.isInstallableCandidate(file.name)) {
            val badge = TextView(this).apply {
                setText(R.string.files_install_badge)
                textSize = 11f
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(ACCENT)
                    cornerRadius = dp(6).toFloat()
                }
                setPadding(dp(8), dp(4), dp(8), dp(4))
                setOnClickListener { openInstallerFor(file) }
            }
            row.addView(badge, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        }

        row.setOnClickListener {
            if (file.isDirectory) {
                currentDir = file
                refreshList()
            } else {
                showFileActions(file)
            }
        }
        row.setOnLongClickListener {
            showFileActions(file)
            true
        }
        return row
    }

    private fun iconFor(file: File): String {
        if (file.isDirectory) return "📁"
        val ext = file.name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "appx", "appxbundle", "msix", "msixbundle", "xap" -> "📦"
            "cer", "crt" -> "🔐"
            "zip", "rar", "7z" -> "🗜️"
            "jpg", "jpeg", "png", "gif", "webp", "bmp" -> "🖼️"
            "mp4", "mkv", "mov", "avi", "webm" -> "🎬"
            "mp3", "wav", "flac", "m4a", "ogg" -> "🎵"
            "pdf", "doc", "docx", "txt", "md" -> "📄"
            else -> "📄"
        }
    }

    private fun rowBackground() = GradientDrawable().apply {
        setColor(CARD_BG)
        cornerRadius = dp(10).toFloat()
        setStroke(dp(1), CARD_STROKE)
    }

    private fun showFileActions(file: File) {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (!file.isDirectory && WindowsFiles.isInstallableCandidate(file.name)) {
            actions += getString(R.string.files_action_install) to { openInstallerFor(file) }
        }
        if (!file.isDirectory) {
            actions += getString(R.string.files_action_export_downloads) to { exportToDownloads(file) }
            actions += getString(R.string.files_action_save_as) to { startSaveAs(file) }
            actions += getString(R.string.files_action_share) to { shareFile(file) }
            actions += getString(R.string.files_action_open_android) to { openInAndroid(file) }
        }
        val canModify = activeTab != "C:\\" || !WindowsFiles.PUBLIC_FOLDERS.any { it.equals(file.name, ignoreCase = true) }
        if (canModify) {
            actions += getString(R.string.files_action_rename) to { showRenameDialog(file) }
            actions += getString(R.string.files_action_delete) to { confirmDelete(file) }
        }

        AlertDialog.Builder(this)
            .setTitle(file.name)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openInstallerFor(file: File) {
        startActivity(
            Intent(this, InstallActivity::class.java)
                .putExtra(InstallActivity.EXTRA_LOCAL_FILE, file.absolutePath),
        )
    }

    private fun exportToDownloads(file: File) {
        Thread({
            try {
                WindowsFiles.exportToAndroidDownloads(this, file)
                main.post {
                    Toast.makeText(this, getString(R.string.files_exported_downloads, file.name), Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                main.post { Toast.makeText(this, e.message ?: "$e", Toast.LENGTH_LONG).show() }
            }
        }, "export-dl").start()
    }

    private fun startSaveAs(file: File) {
        pendingExportFile = file
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = WindowsFiles.mimeTypeFor(file.name)
            putExtra(Intent.EXTRA_TITLE, file.name)
        }
        runCatching { startActivityForResult(i, REQ_EXPORT_FILE) }
    }

    private fun shareFile(file: File) {
        val uri = WindowsFileProvider.uriFor(this, file)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = WindowsFiles.mimeTypeFor(file.name)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(i, file.name))
    }

    private fun openInAndroid(file: File) {
        val uri = WindowsFileProvider.uriFor(this, file)
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, WindowsFiles.mimeTypeFor(file.name))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(i, file.name)) }
            .onFailure { Toast.makeText(this, it.message ?: "$it", Toast.LENGTH_LONG).show() }
    }

    private fun showNewFolderDialog() {
        val cur = currentDir ?: return
        val input = EditText(this).apply { setHint(R.string.files_new_folder_hint) }
        val box = LinearLayout(this).apply {
            setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.files_new_folder)
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val name = SharedFiles.named(input.text.toString().trim())
                if (name.isNotBlank() && name != "_") {
                    File(cur, name).mkdirs()
                    refreshList()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showRenameDialog(file: File) {
        val input = EditText(this).apply {
            setText(file.name)
            setSelection(text.length)
        }
        val box = LinearLayout(this).apply {
            setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.files_action_rename)
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val name = SharedFiles.named(input.text.toString().trim())
                val dst = File(file.parentFile, name)
                if (file.renameTo(dst)) refreshList()
                else Toast.makeText(this, R.string.files_rename_failed, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmDelete(file: File) {
        AlertDialog.Builder(this)
            .setTitle(R.string.files_action_delete)
            .setMessage(getString(R.string.files_delete_confirm, file.name))
            .setPositiveButton(R.string.files_action_delete) { _, _ ->
                WindowsFiles.deleteRecursivelySafe(file)
                refreshList()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    @Deprecated("Uses standard Activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        val cur = currentDir ?: return

        when (requestCode) {
            REQ_IMPORT_FILES -> {
                val uris = mutableListOf<Uri>()
                data.clipData?.let { clip ->
                    for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris += it }
                }
                if (uris.isEmpty()) data.data?.let { uris += it }
                if (uris.isEmpty()) return
                Toast.makeText(this, R.string.files_importing, Toast.LENGTH_SHORT).show()
                Thread({
                    try {
                        var imported = 0
                        for (u in uris) {
                            WindowsFiles.importUri(this, u, cur)
                            imported++
                        }
                        main.post {
                            Toast.makeText(this, getString(R.string.files_imported_count, imported), Toast.LENGTH_SHORT).show()
                            refreshList()
                        }
                    } catch (e: Exception) {
                        main.post { Toast.makeText(this, e.message ?: "$e", Toast.LENGTH_LONG).show() }
                    }
                }, "import-files").start()
            }
            REQ_IMPORT_FOLDER -> {
                val tree = data.data ?: return
                Toast.makeText(this, R.string.files_importing, Toast.LENGTH_SHORT).show()
                Thread({
                    try {
                        val n = WindowsFiles.importTree(this, tree, cur)
                        main.post {
                            Toast.makeText(this, getString(R.string.files_imported_count, n), Toast.LENGTH_LONG).show()
                            refreshList()
                        }
                    } catch (e: Exception) {
                        main.post { Toast.makeText(this, e.message ?: "$e", Toast.LENGTH_LONG).show() }
                    }
                }, "import-folder").start()
            }
            REQ_EXPORT_FILE -> {
                val src = pendingExportFile ?: return
                val dst = data.data ?: return
                Thread({
                    try {
                        WindowsFiles.exportToUri(this, src, dst)
                        main.post { Toast.makeText(this, R.string.files_saved, Toast.LENGTH_SHORT).show() }
                    } catch (e: Exception) {
                        main.post { Toast.makeText(this, e.message ?: "$e", Toast.LENGTH_LONG).show() }
                    }
                }, "export-uri").start()
            }
        }
    }

    companion object {
        private const val REQ_IMPORT_FILES = 201
        private const val REQ_IMPORT_FOLDER = 202
        private const val REQ_EXPORT_FILE = 203

        private const val BG_DARK = 0xFF000000.toInt()
        private const val CARD_BG = 0xFF181818.toInt()
        private const val CARD_STROKE = 0xFF2C2C2C.toInt()
        private const val ACCENT = 0xFF0078D7.toInt()
        private const val TEXT_PRIMARY = 0xFFE5E5E5.toInt()
        private const val TEXT_SECONDARY = 0xFF9E9E9E.toInt()
    }
}
