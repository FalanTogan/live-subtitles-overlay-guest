package com.falan.liveoverlay

import android.Manifest
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.edit
import com.falan.liveoverlay.databinding.ActivityMainBinding
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException

/**
 * Guest settings screen: only receives the public subtitle stream.
 * There is intentionally no way to start or stop PC translation here.
 * Also offers in-app updates from the project's GitHub releases.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val prefs by lazy { getSharedPreferences(AppConfig.PREFS_NAME, MODE_PRIVATE) }
    private val modeValues by lazy { resources.getStringArray(R.array.lang_mode_values) }

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id != prefs.getLong(AppConfig.KEY_PENDING_UPDATE_ID, -1L)) return
            handleDownloadFinished(id)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        requestNotificationPermission()
        populateFields()
        setupListeners()
        checkForUpdates()
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            downloadReceiver,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    override fun onStop() {
        super.onStop()
        unregisterReceiver(downloadReceiver)
    }

    override fun onResume() {
        super.onResume()
        clearStaleUpdateState()
        resumePendingUpdate()
        refreshUpdateBanner()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
    }

    private fun populateFields() {
        binding.urlInput.setText(prefs.getString(AppConfig.KEY_SERVER_URL, AppConfig.DEFAULT_SERVER_URL))
        binding.pinyinCheck.isChecked = prefs.getBoolean(AppConfig.KEY_SHOW_PINYIN, true)

        binding.modeSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            resources.getStringArray(R.array.lang_mode_names)
        )
        val savedMode = prefs.getString(AppConfig.KEY_LANG_MODE, AppConfig.DEFAULT_LANG_MODE)
        binding.modeSpinner.setSelection(modeValues.indexOf(savedMode).coerceAtLeast(0))

        binding.fontSeek.max = FONT_SIZE_MAX - FONT_SIZE_MIN
        binding.fontSeek.progress = (prefs.getInt(AppConfig.KEY_FONT_SIZE, AppConfig.DEFAULT_FONT_SIZE) - FONT_SIZE_MIN)
            .coerceIn(0, FONT_SIZE_MAX - FONT_SIZE_MIN)
        updateFontLabel(binding.fontSeek.progress)

        binding.alphaSeek.max = ALPHA_MAX
        binding.alphaSeek.progress = prefs.getInt(AppConfig.KEY_BG_ALPHA, AppConfig.DEFAULT_BG_ALPHA).coerceIn(0, ALPHA_MAX)
        updateAlphaLabel(binding.alphaSeek.progress)
    }

    private fun setupListeners() {
        binding.fontSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateFontLabel(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = saveVisualSettings()
        })
        binding.alphaSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateAlphaLabel(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = saveVisualSettings()
        })
        binding.modeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                saveVisualSettings()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        binding.pinyinCheck.setOnCheckedChangeListener { _, _ -> saveVisualSettings() }

        binding.btnStart.setOnClickListener {
            saveAll()
            launchOverlay()
        }
        binding.btnSave.setOnClickListener {
            saveAll()
            toast(getString(R.string.toast_settings_saved))
        }
        binding.btnStop.setOnClickListener {
            stopService(Intent(this, OverlayService::class.java))
        }
        binding.updateBanner.setOnClickListener { onUpdateBannerClick() }
    }

    private fun updateFontLabel(progress: Int) {
        binding.fontLabel.text = getString(R.string.label_font_size, progress + FONT_SIZE_MIN)
    }

    private fun updateAlphaLabel(progress: Int) {
        binding.alphaLabel.text = getString(R.string.label_bg_opacity, progress * 100 / ALPHA_MAX)
    }

    /** Persists language/appearance settings immediately so the running overlay updates live. */
    private fun saveVisualSettings() {
        val mode = modeValues[binding.modeSpinner.selectedItemPosition.coerceIn(0, modeValues.lastIndex)]
        prefs.edit {
            putString(AppConfig.KEY_LANG_MODE, mode)
            putBoolean(AppConfig.KEY_SHOW_PINYIN, binding.pinyinCheck.isChecked)
            putInt(AppConfig.KEY_FONT_SIZE, binding.fontSeek.progress + FONT_SIZE_MIN)
            putInt(AppConfig.KEY_BG_ALPHA, binding.alphaSeek.progress)
        }
    }

    private fun saveAll() {
        saveVisualSettings()
        prefs.edit {
            putString(AppConfig.KEY_SERVER_URL, AppConfig.normalizeBaseUrl(binding.urlInput.text.toString()))
        }
    }

    /**
     * Starts the overlay service, or hot-reloads settings if it is already
     * running, instead of stopping and restarting it.
     */
    private fun launchOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val serviceIntent = Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_RELOAD)
        ContextCompat.startForegroundService(this, serviceIntent)
        moveTaskToBack(true)
    }

    // -------------------------------------------------------------- self-update

    private fun currentVersionName(): String {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
        }
        return info.versionName.orEmpty()
    }

    /** Drops saved update state once the installed version is no longer older. */
    private fun clearStaleUpdateState() {
        val version = prefs.getString(AppConfig.KEY_UPDATE_VERSION, null) ?: return
        if (UpdateChecker.isNewer(version, currentVersionName())) return
        prefs.edit {
            remove(AppConfig.KEY_UPDATE_VERSION)
            remove(AppConfig.KEY_UPDATE_URL)
            remove(AppConfig.KEY_PENDING_UPDATE_ID)
            remove(AppConfig.KEY_PENDING_UPDATE_PATH)
        }
        downloadedUpdateFile()?.delete()
    }

    private fun checkForUpdates() {
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(AppConfig.KEY_LAST_UPDATE_CHECK, 0L) < UPDATE_CHECK_INTERVAL_MS) return
        prefs.edit { putLong(AppConfig.KEY_LAST_UPDATE_CHECK, now) }

        val request = Request.Builder()
            .url(AppConfig.UPDATE_API_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "LiveSubtitlesOverlayGuest")
            .build()
        HttpClient.base.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = Unit

            override fun onResponse(call: Call, response: Response) {
                val body = response.use { if (it.isSuccessful) it.body?.string() else null }
                val info = body?.let(UpdateChecker::parseRelease) ?: return
                if (!UpdateChecker.isNewer(info.versionName, currentVersionName())) return
                prefs.edit {
                    putString(AppConfig.KEY_UPDATE_VERSION, info.versionName)
                    putString(AppConfig.KEY_UPDATE_URL, info.apkUrl)
                }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) refreshUpdateBanner()
                }
            }
        })
    }

    private fun refreshUpdateBanner() {
        val version = prefs.getString(AppConfig.KEY_UPDATE_VERSION, null)
        if (version == null || !UpdateChecker.isNewer(version, currentVersionName())) {
            binding.updateBanner.visibility = View.GONE
            return
        }
        val pendingId = prefs.getLong(AppConfig.KEY_PENDING_UPDATE_ID, -1L)
        val ready = pendingUpdateFile()?.exists() == true
        val downloading = !ready && pendingId != -1L && isDownloadActive(pendingId)
        binding.updateBanner.text = when {
            ready -> getString(R.string.update_banner_ready, version)
            downloading -> getString(R.string.update_banner_downloading, version)
            else -> getString(R.string.update_banner, version)
        }
        binding.updateBanner.visibility = View.VISIBLE
    }

    private fun onUpdateBannerClick() {
        val version = prefs.getString(AppConfig.KEY_UPDATE_VERSION, null) ?: return
        val apkUrl = prefs.getString(AppConfig.KEY_UPDATE_URL, null) ?: return

        val readyFile = pendingUpdateFile()
        if (readyFile != null && readyFile.exists()) {
            installUpdate(readyFile, fromUser = true)
            return
        }
        val pendingId = prefs.getLong(AppConfig.KEY_PENDING_UPDATE_ID, -1L)
        if (pendingId != -1L && isDownloadActive(pendingId)) {
            toast(getString(R.string.toast_update_downloading))
            return
        }
        if (!canInstallPackages()) {
            toast(getString(R.string.toast_update_allow_install))
            openInstallPermissionSettings()
            return
        }
        startUpdateDownload(apkUrl, version)
    }

    private fun startUpdateDownload(apkUrl: String, version: String) {
        getExternalFilesDir(null)?.mkdirs()
        val request = DownloadManager.Request(Uri.parse(apkUrl))
            .setTitle(getString(R.string.update_download_title))
            .setDescription(getString(R.string.update_download_description, version))
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(this, null, UPDATE_FILE_NAME)
            .setMimeType(APK_MIME_TYPE)
        val id = (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
        prefs.edit {
            putLong(AppConfig.KEY_PENDING_UPDATE_ID, id)
            putString(AppConfig.KEY_PENDING_UPDATE_PATH, File(getExternalFilesDir(null), UPDATE_FILE_NAME).absolutePath)
        }
        toast(getString(R.string.toast_update_downloading))
        refreshUpdateBanner()
    }

    /** Checks the pending download on resume; installs only on an explicit tap. */
    private fun resumePendingUpdate() {
        val pendingId = prefs.getLong(AppConfig.KEY_PENDING_UPDATE_ID, -1L)
        if (pendingId == -1L) return
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        var status = -1
        dm.query(DownloadManager.Query().setFilterById(pendingId))?.use { cursor ->
            if (cursor.moveToFirst()) {
                status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            }
        }
        when (status) {
            DownloadManager.STATUS_SUCCESSFUL -> {
                if (pendingUpdateFile()?.exists() != true) clearPendingDownload()
            }

            DownloadManager.STATUS_FAILED, -1 -> {
                clearPendingDownload()
                toast(getString(R.string.toast_update_download_failed))
            }
        }
    }

    private fun handleDownloadFinished(id: Long) {
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        var successful = false
        dm.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
            if (cursor.moveToFirst()) {
                successful = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) ==
                    DownloadManager.STATUS_SUCCESSFUL
            }
        }
        val file = pendingUpdateFile()
        if (!successful || file == null || !file.exists()) {
            clearPendingDownload()
            toast(getString(R.string.toast_update_download_failed))
            refreshUpdateBanner()
            return
        }
        installUpdate(file, fromUser = true)
    }

    private fun installUpdate(file: File, fromUser: Boolean) {
        if (!canInstallPackages()) {
            toast(getString(R.string.toast_update_allow_install))
            if (fromUser) openInstallPermissionSettings()
            return
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(intent)
    }

    private fun openInstallPermissionSettings() {
        startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
        )
    }

    private fun canInstallPackages(): Boolean = packageManager.canRequestPackageInstalls()

    private fun isDownloadActive(id: Long): Boolean {
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        dm.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
            if (cursor.moveToFirst()) {
                val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                return status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING
            }
        }
        return false
    }

    private fun pendingUpdateFile(): File? =
        prefs.getString(AppConfig.KEY_PENDING_UPDATE_PATH, null)?.let(::File)

    private fun downloadedUpdateFile(): File? =
        getExternalFilesDir(null)?.let { File(it, UPDATE_FILE_NAME) }

    private fun clearPendingDownload() {
        prefs.edit {
            remove(AppConfig.KEY_PENDING_UPDATE_ID)
            remove(AppConfig.KEY_PENDING_UPDATE_PATH)
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val REQUEST_NOTIFICATIONS = 101
        private const val FONT_SIZE_MIN = 10
        private const val FONT_SIZE_MAX = 34
        private const val ALPHA_MAX = 255
        private const val UPDATE_CHECK_INTERVAL_MS = 60 * 60 * 1000L
        private const val UPDATE_FILE_NAME = "update.apk"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    }
}
