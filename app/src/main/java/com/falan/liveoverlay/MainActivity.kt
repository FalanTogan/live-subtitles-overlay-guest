package com.falan.liveoverlay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.falan.liveoverlay.databinding.ActivityMainBinding

/**
 * Guest settings screen: only receives the public subtitle stream.
 * There is intentionally no way to start or stop PC translation here.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val prefs by lazy { getSharedPreferences(AppConfig.PREFS_NAME, MODE_PRIVATE) }
    private val modeValues by lazy { resources.getStringArray(R.array.lang_mode_values) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        requestNotificationPermission()
        populateFields()
        setupListeners()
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
        binding.fontSeek.setOnSeekBarChangeListener(simpleSeekListener(::updateFontLabel))
        binding.alphaSeek.setOnSeekBarChangeListener(simpleSeekListener(::updateAlphaLabel))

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
    }

    private fun updateFontLabel(progress: Int) {
        binding.fontLabel.text = getString(R.string.label_font_size, progress + FONT_SIZE_MIN)
    }

    private fun updateAlphaLabel(progress: Int) {
        binding.alphaLabel.text = getString(R.string.label_bg_opacity, progress * 100 / ALPHA_MAX)
    }

    private fun simpleSeekListener(onProgress: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) = onProgress(progress)
        override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
        override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
    }

    private fun saveAll() {
        prefs.edit {
            putString(AppConfig.KEY_SERVER_URL, AppConfig.normalizeBaseUrl(binding.urlInput.text.toString()))
            putString(AppConfig.KEY_LANG_MODE, modeValues[binding.modeSpinner.selectedItemPosition])
            putBoolean(AppConfig.KEY_SHOW_PINYIN, binding.pinyinCheck.isChecked)
            putInt(AppConfig.KEY_FONT_SIZE, binding.fontSeek.progress + FONT_SIZE_MIN)
            putInt(AppConfig.KEY_BG_ALPHA, binding.alphaSeek.progress)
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

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val REQUEST_NOTIFICATIONS = 101
        private const val FONT_SIZE_MIN = 10
        private const val FONT_SIZE_MAX = 34
        private const val ALPHA_MAX = 255
    }
}
