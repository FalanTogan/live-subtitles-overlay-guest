package com.falan.liveoverlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.falan.liveoverlay.databinding.OverlayViewBinding
import okhttp3.Request
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.util.ArrayDeque

class OverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private lateinit var binding: OverlayViewBinding
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var emptyView: TextView
    private lateinit var settings: OverlaySettings

    private var eventSource: EventSource? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences(AppConfig.PREFS_NAME, Context.MODE_PRIVATE) }
    private val blockViews = ArrayDeque<TextView>()
    private val historyMessages = ArrayDeque<SubtitleMessage>()
    private val backoff = ReconnectBackoff()
    private val reconnectRunnable = Runnable { connectSSE() }
    private val reloadRunnable = Runnable { reloadSettings() }
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key in RELOAD_PREF_KEYS) {
            mainHandler.removeCallbacks(reloadRunnable)
            mainHandler.postDelayed(reloadRunnable, SETTINGS_DEBOUNCE_MS)
        }
    }
    private var connectionGeneration = 0
    private var screenHeight = 0
    private var isLocked = false
    private var isRemoved = false

    private val autoHideRunnable = Runnable {
        if (!isRemoved && ::binding.isInitialized) binding.root.visibility = View.GONE
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_UNLOCK -> unlock()
            ACTION_RELOAD -> if (::settings.isInitialized) reloadSettings()
        }
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())

        settings = readSettings()
        screenHeight = resources.displayMetrics.heightPixels
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * WINDOW_WIDTH_FRACTION).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(WINDOW_Y_DP)
        }

        binding = OverlayViewBinding.inflate(LayoutInflater.from(this))
        emptyView = TextView(this).apply {
            text = getString(R.string.overlay_waiting)
            setTextColor(COLOR_DIM)
            setLineSpacing(dp(2f).toFloat(), 1.15f)
        }
        binding.historyContainer.addView(emptyView)

        setupHeader()
        setupDrag(binding.headerBar)
        applyAppearance()
        updateScrollHeight()

        windowManager.addView(binding.root, params)
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        resetAutoHideTimer()
        connectSSE()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isRemoved || !::binding.isInitialized) return
        val metrics = resources.displayMetrics
        screenHeight = metrics.heightPixels
        params.width = (metrics.widthPixels * WINDOW_WIDTH_FRACTION).toInt()
        params.y = params.y.coerceIn(0, maxOf(0, screenHeight - dp(48f)))
        updateScrollHeight()
        try {
            windowManager.updateViewLayout(binding.root, params)
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- settings

    private fun readSettings(): OverlaySettings {
        return OverlaySettings(
            baseUrl = AppConfig.normalizeBaseUrl(prefs.getString(AppConfig.KEY_SERVER_URL, AppConfig.DEFAULT_SERVER_URL)),
            langMode = prefs.getString(AppConfig.KEY_LANG_MODE, AppConfig.DEFAULT_LANG_MODE) ?: AppConfig.DEFAULT_LANG_MODE,
            showPinyin = prefs.getBoolean(AppConfig.KEY_SHOW_PINYIN, true),
            fontSize = prefs.getInt(AppConfig.KEY_FONT_SIZE, AppConfig.DEFAULT_FONT_SIZE).toFloat(),
            bgAlpha = prefs.getInt(AppConfig.KEY_BG_ALPHA, AppConfig.DEFAULT_BG_ALPHA)
        )
    }

    /** Applies new preferences without restarting the service. */
    private fun reloadSettings() {
        if (isRemoved || !::settings.isInitialized) return
        val updated = readSettings()
        val streamChanged = updated.baseUrl != settings.baseUrl
        val appearanceChanged = updated.fontSize != settings.fontSize || updated.bgAlpha != settings.bgAlpha
        val contentChanged = updated.langMode != settings.langMode || updated.showPinyin != settings.showPinyin
        settings = updated
        if (appearanceChanged) applyAppearance()
        if (contentChanged) rerenderHistory()
        if (streamChanged) connectSSE()
        // Re-show the overlay if it was hidden by the auto-hide timer or by
        // changing settings while it was hidden.
        if (binding.root.visibility != View.VISIBLE) binding.root.visibility = View.VISIBLE
        resetAutoHideTimer()
    }

    private fun applyAppearance() {
        binding.root.background = GradientDrawable().apply {
            setColor(Color.argb(settings.bgAlpha, 15, 17, 23))
            cornerRadius = dp(8f).toFloat()
            setStroke(dp(1f).coerceAtLeast(1), Color.argb(120, 59, 130, 246))
        }
        emptyView.textSize = settings.fontSize
        blockViews.forEach { it.textSize = settings.fontSize }
    }

    // -------------------------------------------------------------------- view

    private fun setupHeader() {
        binding.btnDown.setOnClickListener { binding.scrollView.fullScroll(View.FOCUS_DOWN) }
        binding.btnClear.setOnClickListener { clearHistory() }
        binding.btnLock.setOnClickListener { setTouchLock(true) }
        binding.btnClose.setOnClickListener { closeImmediately() }
    }

    private fun updateScrollHeight() {
        binding.scrollView.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (screenHeight * SCROLL_HEIGHT_FRACTION).toInt()
        )
    }

    private fun setupDrag(view: View) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        view.setOnTouchListener { _, event ->
            if (isLocked || isRemoved) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - touchX).toInt()
                    params.y = initialY + (event.rawY - touchY).toInt()
                    try {
                        windowManager.updateViewLayout(binding.root, params)
                    } catch (_: Exception) {
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    view.performClick()
                    false
                }

                else -> false
            }
        }
    }

    private fun clearHistory() {
        blockViews.clear()
        historyMessages.clear()
        binding.historyContainer.removeAllViews()
        emptyView.text = getString(R.string.overlay_cleared)
        emptyView.textSize = settings.fontSize
        binding.historyContainer.addView(emptyView)
        resetAutoHideTimer()
    }

    private fun setTouchLock(lock: Boolean) {
        if (isRemoved) return
        isLocked = lock
        if (lock) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            binding.headerBar.visibility = View.GONE
        } else {
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            binding.headerBar.visibility = View.VISIBLE
        }
        try {
            windowManager.updateViewLayout(binding.root, params)
        } catch (_: Exception) {
        }
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, buildNotification())
    }

    private fun unlock() {
        if (isRemoved) return
        binding.root.visibility = View.VISIBLE
        setTouchLock(false)
    }

    private fun resetAutoHideTimer() {
        mainHandler.removeCallbacks(autoHideRunnable)
        mainHandler.postDelayed(autoHideRunnable, AUTO_HIDE_DELAY_MS)
    }

    private fun closeImmediately() {
        if (isRemoved) return
        isRemoved = true
        connectionGeneration++
        mainHandler.removeCallbacksAndMessages(null)
        eventSource?.cancel()
        eventSource = null
        try {
            windowManager.removeViewImmediate(binding.root)
        } catch (_: Exception) {
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ------------------------------------------------------------------- SSE

    private fun connectSSE() {
        if (isRemoved) return
        mainHandler.removeCallbacks(reconnectRunnable)
        val generation = ++connectionGeneration
        eventSource?.cancel()

        val current = settings
        val requestBuilder = Request.Builder().url(current.baseUrl + AppConfig.STREAM_PATH)
        showStatus(getString(R.string.overlay_status_connecting), COLOR_YELLOW)

        eventSource = EventSources.createFactory(HttpClient.sse).newEventSource(
            requestBuilder.build(),
            object : EventSourceListener() {
                override fun onOpen(eventSource: EventSource, response: Response) {
                    mainHandler.post {
                        if (isRemoved || generation != connectionGeneration) return@post
                        backoff.reset()
                        showStatus(getString(R.string.overlay_status_live), COLOR_GREEN)
                    }
                }

                override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                    if (isRemoved || generation != connectionGeneration) return
                    val message = SubtitleMessage.fromJson(data) ?: return
                    mainHandler.post {
                        if (!isRemoved && generation == connectionGeneration) renderSubtitle(message)
                    }
                }

                override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                    mainHandler.post {
                        if (isRemoved || generation != connectionGeneration) return@post
                        showStatus(getString(R.string.overlay_status_reconnecting), COLOR_RED)
                        val delay = backoff.nextDelayMs()
                        mainHandler.removeCallbacks(reconnectRunnable)
                        mainHandler.postDelayed(reconnectRunnable, delay)
                    }
                }
            }
        )
    }

    private fun showStatus(text: String, color: Int) {
        binding.statusView.text = text
        binding.statusView.setTextColor(color)
    }

    // ----------------------------------------------------------- subtitles view

    private fun renderSubtitle(message: SubtitleMessage) {
        historyMessages.addLast(message)
        while (historyMessages.size > MAX_HISTORY_BLOCKS) historyMessages.removeFirst()

        val blockView = createBlockView(message) ?: return
        if (binding.root.visibility != View.VISIBLE) binding.root.visibility = View.VISIBLE
        removeEmptyView()

        val wasAtBottom = isScrolledToBottom()
        val trimDelta = addHistoryBlock(blockView)
        binding.scrollView.post {
            if (isRemoved) return@post
            if (wasAtBottom) {
                binding.scrollView.fullScroll(View.FOCUS_DOWN)
            } else if (trimDelta > 0) {
                binding.scrollView.scrollBy(0, -trimDelta)
            }
        }
        resetAutoHideTimer()
    }

    private fun createBlockView(message: SubtitleMessage): TextView? {
        val segments = SubtitleFormatter.buildSegments(message, settings.langMode, settings.showPinyin)
        if (segments.isEmpty()) return null
        return TextView(this).apply {
            textSize = settings.fontSize
            setTextColor(COLOR_TEXT)
            setLineSpacing(dp(2f).toFloat(), 1.15f)
            text = buildSpannable(segments)
        }
    }

    /** Rebuilds every visible block after language or pinyin changes. */
    private fun rerenderHistory() {
        blockViews.clear()
        binding.historyContainer.removeAllViews()
        var rendered = 0
        for (message in historyMessages) {
            val blockView = createBlockView(message) ?: continue
            if (rendered > 0) binding.historyContainer.addView(createDivider())
            binding.historyContainer.addView(blockView)
            blockViews.addLast(blockView)
            rendered++
        }
        if (rendered == 0) {
            emptyView.text = getString(R.string.overlay_waiting)
            emptyView.textSize = settings.fontSize
            binding.historyContainer.addView(emptyView)
        }
        binding.scrollView.post {
            if (!isRemoved) binding.scrollView.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun buildSpannable(segments: List<SubtitleSegment>): SpannableStringBuilder {
        val builder = SpannableStringBuilder()
        segments.forEachIndexed { index, segment ->
            if (index > 0) builder.append('\n')
            val start = builder.length
            builder.append(segment.text)
            builder.setSpan(
                ForegroundColorSpan(segment.color),
                start,
                builder.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            if (segment.scale != 1f) {
                builder.setSpan(
                    RelativeSizeSpan(segment.scale),
                    start,
                    builder.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        return builder
    }

    private fun removeEmptyView() {
        if (emptyView.parent == binding.historyContainer) {
            binding.historyContainer.removeView(emptyView)
        }
    }

    /**
     * Appends a block and trims the oldest one when the limit is exceeded.
     * Returns the height removed above the viewport so scroll position can be
     * compensated without rebuilding the whole text.
     */
    private fun addHistoryBlock(blockView: TextView): Int {
        val container = binding.historyContainer
        if (blockViews.isNotEmpty()) container.addView(createDivider())
        container.addView(blockView)
        blockViews.addLast(blockView)
        if (blockViews.size <= MAX_HISTORY_BLOCKS) return 0

        val removedBlock = blockViews.removeFirst()
        val removedHeight = removedBlock.height
        container.removeView(removedBlock)

        var dividerHeight = 0
        if (blockViews.isNotEmpty() && container.childCount > 0) {
            val divider = container.getChildAt(0)
            dividerHeight = divider.height
            container.removeViewAt(0)
        }
        return removedHeight + dividerHeight
    }

    private fun createDivider(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(1f).coerceAtLeast(1)
        ).apply {
            topMargin = dp(6f)
            bottomMargin = dp(6f)
        }
        setBackgroundColor(COLOR_DIVIDER)
    }

    private fun isScrolledToBottom(): Boolean {
        val diff = binding.historyContainer.bottom - (binding.scrollView.height + binding.scrollView.scrollY)
        return diff <= dp(SCROLL_BOTTOM_THRESHOLD_DP)
    }

    // -------------------------------------------------------------- notification

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
    }

    @SuppressLint("LaunchActivityFromNotification")
    private fun buildNotification(): Notification {
        val pendingIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, OverlayService::class.java).setAction(ACTION_UNLOCK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = if (isLocked) {
            getString(R.string.notification_locked)
        } else {
            getString(R.string.notification_running)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_subtitles)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        isRemoved = true
        connectionGeneration++
        mainHandler.removeCallbacksAndMessages(null)
        try {
            prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        } catch (_: Exception) {
        }
        eventSource?.cancel()
        if (::binding.isInitialized && ::windowManager.isInitialized) {
            try {
                windowManager.removeViewImmediate(binding.root)
            } catch (_: Exception) {
            }
        }
        super.onDestroy()
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val ACTION_RELOAD = "com.falan.liveoverlay.action.RELOAD"
        const val ACTION_UNLOCK = "com.falan.liveoverlay.action.UNLOCK"

        private const val CHANNEL_ID = "overlay_ch"
        private const val NOTIFICATION_ID = 1
        private const val AUTO_HIDE_DELAY_MS = 180_000L
        private const val SETTINGS_DEBOUNCE_MS = 200L
        private const val MAX_HISTORY_BLOCKS = 30
        private const val SCROLL_BOTTOM_THRESHOLD_DP = 24f
        private const val WINDOW_WIDTH_FRACTION = 0.92f
        private const val WINDOW_Y_DP = 60f
        private const val SCROLL_HEIGHT_FRACTION = 0.28f

        private val COLOR_TEXT = 0xFFE6EDF3.toInt()
        private val COLOR_YELLOW = 0xFFFBBF24.toInt()
        private val COLOR_GREEN = 0xFF22C55E.toInt()
        private val COLOR_RED = 0xFFEF4444.toInt()
        private val COLOR_DIM = 0xFF9CA3AF.toInt()
        private val COLOR_DIVIDER = 0x33FFFFFF
        private val RELOAD_PREF_KEYS = setOf(
            AppConfig.KEY_SERVER_URL,
            AppConfig.KEY_LANG_MODE,
            AppConfig.KEY_SHOW_PINYIN,
            AppConfig.KEY_FONT_SIZE,
            AppConfig.KEY_BG_ALPHA
        )
    }
}

private data class OverlaySettings(
    val baseUrl: String,
    val langMode: String,
    val showPinyin: Boolean,
    val fontSize: Float,
    val bgAlpha: Int
)
