/*
 * Copyright 2025-2026 AxionOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.launcher3.dynamicisland

import android.Manifest
import android.animation.ValueAnimator
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Notification
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.text.TextUtils
import android.text.format.DateFormat
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import com.android.launcher3.LauncherPrefChangeListener
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.LauncherPrefsExt.DYNAMIC_ISLAND_ANIMATION
import com.android.launcher3.LauncherPrefsExt.DYNAMIC_ISLAND_ENABLED
import com.android.launcher3.LauncherPrefsExt.DYNAMIC_ISLAND_SIZE
import com.android.launcher3.LauncherPrefsExt.DYNAMIC_ISLAND_SPEED
import com.android.launcher3.LauncherPrefsExt.DYNAMIC_ISLAND_OFFSET_X
import com.android.launcher3.LauncherPrefsExt.DYNAMIC_ISLAND_OFFSET_Y
import com.android.launcher3.R
import com.android.launcher3.notification.NotificationListener
import com.android.launcher3.notification.NotificationListener.NotificationObserver
import java.util.Date

/**
 * Dynamic Island pill for the home screen. Every source is real system state:
 *
 * - Torch: [CameraManager] torch callback. Tap "Turn off" in the card to switch it off.
 * - Now playing: the active media session, once Launcher has notification access. Transport
 *   buttons call the real session.
 * - Notifications: new posted notifications, shown for a few seconds (needs notification access).
 * - Charging: battery state from system broadcasts, with the percent.
 * - Next alarm: [AlarmManager] next alarm within 12 hours.
 *
 * Each kind has its own glow colour and pulse, drawn as an elevation shadow tinted to the kind.
 * The pill sits on the display cutout when the device reports one. The position sliders in
 * settings move it by a signed dp offset.
 */
class DynamicIslandView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())
    private val pillBackground = GradientDrawable().apply { setColor(Color.BLACK) }
    private var cornerPx = 0f
    private var animStyle = "pop"
    private var speedMs = 340L
    private var sizeScale = 1f
    private var glowAnimator: ValueAnimator? = null

    private val island = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = pillBackground
        clipChildren = false
        gravity = Gravity.CENTER_HORIZONTAL
        isClickable = true
        setOnClickListener {
            expanded = !expanded
            render(animated = true)
        }
    }

    // Compact row: a coloured dot and one line of text.
    private val compactDot = View(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
        }
        layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { setMargins(0, 0, dp(8), 0) }
    }
    private val compactTitle = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 13f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        textAlignment = View.TEXT_ALIGNMENT_CENTER
    }
    private val compactRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(14), 0, dp(14), 0)
        addView(compactDot)
        addView(compactTitle)
    }

    // Expanded card: one block visible at a time, chosen by kind.
    private val expandedPanel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(12))
        visibility = GONE
    }

    private val mediaBlock = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val expandedArt = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)).apply { setMargins(0, 0, dp(12), 0) }
    }
    private val expandedTitle = text(15f, Color.WHITE, maxLines = 1)
    private val expandedArtist = text(12f, Color.argb(180, 255, 255, 255), maxLines = 1)
    private val mediaProgress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        progressTintList = ColorStateList.valueOf(Color.WHITE)
        progressBackgroundTintList = ColorStateList.valueOf(Color.argb(60, 255, 255, 255))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4))
            .apply { topMargin = dp(12) }
    }
    private val prevButton = controlButton(android.R.drawable.ic_media_previous)
    private val playButton = controlButton(android.R.drawable.ic_media_play)
    private val nextButton = controlButton(android.R.drawable.ic_media_next)

    private val chargingBlock = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val chargingPercent = text(28f, Color.WHITE, maxLines = 1)
    private val chargingLabel = text(12f, Color.argb(180, 255, 255, 255), maxLines = 1)
    private val chargingBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(GLOW_CHARGING)
        progressBackgroundTintList = ColorStateList.valueOf(Color.argb(60, 255, 255, 255))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4))
            .apply { topMargin = dp(10) }
    }

    private val torchBlock = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val torchLabel = text(15f, Color.WHITE, maxLines = 1).apply {
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    private val torchDown = controlChip("-")
    private val torchUp = controlChip("+")
    private val torchLevelText = text(13f, Color.WHITE, maxLines = 1).apply {
        setPadding(dp(8), 0, dp(8), 0)
    }
    private val torchAction = TextView(context).apply {
        setTextColor(Color.BLACK)
        textSize = 13f
        setPadding(dp(14), dp(7), dp(14), dp(7))
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(GLOW_TORCH)
        }
        setOnClickListener { toggleTorch() }
    }

    private val noticeBlock = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val noticeApp = text(11f, Color.argb(160, 255, 255, 255), maxLines = 1)
    private val noticeTitle = text(15f, Color.WHITE, maxLines = 1)
    private val noticeBody = text(12f, Color.argb(200, 255, 255, 255), maxLines = 2)

    private val alarmBlock = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val alarmTitle = text(15f, Color.WHITE, maxLines = 1)

    private val callBlock = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val callTitle = text(15f, Color.WHITE, maxLines = 1)
    private val recordingBlock = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val recordingTitle = text(15f, Color.WHITE, maxLines = 1)
    private val recordingTime = text(12f, Color.argb(180, 255, 255, 255), maxLines = 1)
    private val recordingStopButton = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 13f
        setPadding(dp(14), dp(7), dp(14), dp(7))
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(GLOW_RECORDING)
        }
        setOnClickListener { stopRecording() }
    }

    private var media: MediaInfo? = null
    private var charging: ChargingInfo? = null
    private var alarmText: String? = null
    private var torchOn = false
    private var torchId: String? = null
    private var torchLevel = 1
    private var torchMaxLevel = 1
    private var notice: NoticeInfo? = null
    private var liveNotice: NoticeInfo? = null
    private var liveKey: String? = null
    private var callState = TelephonyManager.CALL_STATE_IDLE
    private var telephonyCallback: TelephonyCallback? = null
    private val telephonyManager: TelephonyManager? by lazy {
        context.getSystemService(TelephonyManager::class.java)
    }
    private var recording = false
    private var recordingStartedAt = 0L
    private var recordingKey: String? = null
    private var recordingStop: PendingIntent? = null
    private var expanded = false
    private var controller: MediaController? = null
    private var registered = false

    private val mediaManager: MediaSessionManager? =
        context.getSystemService(MediaSessionManager::class.java)
    private val notificationListener = ComponentName(context, NotificationListener::class.java)
    private val alarmManager: AlarmManager? = context.getSystemService(AlarmManager::class.java)
    private val cameraManager: CameraManager? = context.getSystemService(CameraManager::class.java)

    private var compactMinWidth = 0
    private var compactMinHeight = dp(28)

    private val collapseRunnable = Runnable {
        expanded = false
        render(animated = true)
    }

    private val noticeExpireRunnable = Runnable {
        notice = null
        render(animated = true)
    }

    private val recordingTickRunnable = object : Runnable {
        override fun run() {
            if (recording) {
                render(animated = false)
                handler.postDelayed(this, 1000L)
            }
        }
    }

    private val progressRunnable = object : Runnable {
        override fun run() {
            val info = readMedia()
            if (info != null) {
                media = info
                renderMediaProgress()
            }
            if (info?.playing == true) {
                handler.postDelayed(this, PROGRESS_TICK_MS)
            }
        }
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            media = readMedia()
            render(animated = true)
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            media = readMedia()
            render(animated = true)
            handler.removeCallbacks(progressRunnable)
            if (media?.playing == true) {
                handler.post(progressRunnable)
            }
        }
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        bindController(list?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list?.firstOrNull())
    }

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchId) {
                torchOn = enabled
                render(animated = true)
            }
        }

        override fun onTorchStrengthLevelChanged(cameraId: String, strengthLevel: Int) {
            if (cameraId == torchId) {
                torchLevel = strengthLevel
                render(animated = false)
            }
        }
    }

    private val notificationObserver = object : NotificationObserver {
        override fun onPosted(sbn: StatusBarNotification) {
            if (sbn.packageName == context.packageName) {
                return
            }
            handler.post {
                when {
                    sbn.isOngoing && isRecordingNotice(sbn) -> showRecording(sbn)
                    sbn.isOngoing -> showLive(sbn)
                    else -> showNotice(sbn)
                }
            }
        }

        override fun onRemoved(sbn: StatusBarNotification) {
            handler.post {
                if (sbn.key == liveKey) {
                    liveKey = null
                    liveNotice = null
                    render(animated = true)
                }
                if (sbn.key == recordingKey) {
                    recordingKey = null
                    recordingStop = null
                    recording = false
                    handler.removeCallbacks(recordingTickRunnable)
                    render(animated = true)
                }
            }
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    charging = readCharging(intent)
                    render(animated = true)
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    expanded = true
                    handler.removeCallbacks(collapseRunnable)
                    handler.postDelayed(collapseRunnable, FLASH_DURATION_MS)
                    render(animated = true)
                }
                ACTION_RECORDING_STATE -> {
                    recording = intent.getBooleanExtra(EXTRA_RECORDING, false)
                    recordingStartedAt = intent.getLongExtra(EXTRA_STARTED_AT, System.currentTimeMillis())
                    handler.removeCallbacks(recordingTickRunnable)
                    if (recording) {
                        handler.post(recordingTickRunnable)
                    }
                    render(animated = true)
                }
                AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED -> {
                    alarmText = readAlarm()
                    render(animated = true)
                }
            }
        }
    }

    private val prefListener = LauncherPrefChangeListener { applyPrefs() }

    init {
        addView(island, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
            Gravity.CENTER_HORIZONTAL or Gravity.TOP))
        clipChildren = false
        expandedPanel.addView(mediaBlock)
        expandedPanel.addView(chargingBlock)
        expandedPanel.addView(torchBlock)
        expandedPanel.addView(noticeBlock)
        expandedPanel.addView(alarmBlock)
        expandedPanel.addView(callBlock)
        expandedPanel.addView(recordingBlock)

        mediaBlock.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(expandedArt)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(expandedTitle)
                addView(expandedArtist)
            })
        })
        mediaBlock.addView(mediaProgress)
        mediaBlock.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
            addView(prevButton)
            addView(playButton)
            addView(nextButton)
        })

        chargingBlock.addView(chargingPercent)
        chargingBlock.addView(chargingLabel)
        chargingBlock.addView(chargingBar)

        torchBlock.addView(torchLabel)
        torchBlock.addView(torchDown)
        torchBlock.addView(torchLevelText)
        torchBlock.addView(torchUp)
        torchBlock.addView(torchAction)
        for (block in listOf(mediaBlock, chargingBlock, noticeBlock, alarmBlock, callBlock,
            recordingBlock)) {
            block.gravity = Gravity.CENTER_HORIZONTAL
        }
        torchBlock.gravity = Gravity.CENTER_VERTICAL
        torchDown.setOnClickListener { adjustTorch(-1) }
        torchUp.setOnClickListener { adjustTorch(1) }
        noticeBlock.setOnClickListener { openNotice() }
        alarmBlock.setOnClickListener { openAlarm() }
        chargingBlock.setOnClickListener { openBatterySettings() }

        noticeBlock.addView(noticeApp)
        noticeBlock.addView(noticeTitle)
        noticeBlock.addView(noticeBody)

        alarmBlock.addView(alarmTitle)
        callBlock.addView(callTitle)
        recordingBlock.addView(recordingTitle)
        recordingBlock.addView(recordingTime)
        recordingBlock.addView(recordingStopButton)

        island.addView(compactRow)
        island.addView(expandedPanel)

        prevButton.setOnClickListener { controller?.transportControls?.skipToPrevious() }
        nextButton.setOnClickListener { controller?.transportControls?.skipToNext() }
        playButton.setOnClickListener {
            val c = controller ?: return@setOnClickListener
            if (media?.playing == true) c.transportControls?.pause() else c.transportControls?.play()
        }
        visibility = GONE
        isClickable = true
        setOnClickListener {
            expanded = !expanded
            render(animated = true)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Let the glow shadow draw outside this view's bounds.
        (parent as? ViewGroup)?.clipChildren = false
        LauncherPrefs.get(context).addListener(
            prefListener, DYNAMIC_ISLAND_ENABLED, DYNAMIC_ISLAND_OFFSET_X, DYNAMIC_ISLAND_OFFSET_Y,
            DYNAMIC_ISLAND_ANIMATION, DYNAMIC_ISLAND_SPEED, DYNAMIC_ISLAND_SIZE)
        applyPrefs()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        LauncherPrefs.get(context).removeListener(
            prefListener, DYNAMIC_ISLAND_ENABLED, DYNAMIC_ISLAND_OFFSET_X, DYNAMIC_ISLAND_OFFSET_Y,
            DYNAMIC_ISLAND_ANIMATION, DYNAMIC_ISLAND_SPEED, DYNAMIC_ISLAND_SIZE)
        stopAll()
    }

    /** Applies the enable toggle and position settings, starting or stopping the island. */
    private fun applyPrefs() {
        if (!DYNAMIC_ISLAND_ENABLED.get(context)) {
            stopAll()
            visibility = GONE
            return
        }
        applyCompactGeometry()
        if (!registered) {
            startAll()
        }
        render(animated = false)
    }

    private fun startAll() {
        registered = true
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
                addAction(ACTION_RECORDING_STATE)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        startMediaTracking()
        startCallTracking()
        torchId = findTorchId()
        torchMaxLevel = torchId?.let { readTorchMaxLevel(it) } ?: 1
        torchLevel = 1
        cameraManager?.registerTorchCallback(torchCallback, handler)
        NotificationListener.setNotificationObserver(notificationObserver)
        charging = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.let { readCharging(it) }
        alarmText = readAlarm()
    }

    private fun stopAll() {
        if (registered) {
            registered = false
            context.unregisterReceiver(receiver)
            stopMediaTracking()
            cameraManager?.unregisterTorchCallback(torchCallback)
            stopCallTracking()
            NotificationListener.setNotificationObserver(null)
        }
        handler.removeCallbacks(collapseRunnable)
        handler.removeCallbacks(progressRunnable)
        handler.removeCallbacks(noticeExpireRunnable)
        glowAnimator?.cancel()
        glowAnimator = null
        media = null
        charging = null
        alarmText = null
        notice = null
        liveNotice = null
        liveKey = null
        recording = false
        handler.removeCallbacks(recordingTickRunnable)
        torchOn = false
    }

    /** Places the compact pill on the display cutout, or just below the status bar, then offsets it. */
    private fun applyCompactGeometry() {
        val cutout = rootWindowInsets?.displayCutout?.boundingRects
            ?.firstOrNull { it.top <= dp(60) && it.height() > 0 }
        val statusBarId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBar = if (statusBarId > 0) resources.getDimensionPixelSize(statusBarId) else dp(24)
        animStyle = DYNAMIC_ISLAND_ANIMATION.get(context)
        speedMs = DYNAMIC_ISLAND_SPEED.get(context).toLong()
        sizeScale = DYNAMIC_ISLAND_SIZE.get(context) / 100f
        island.scaleX = sizeScale
        island.scaleY = sizeScale
        val lp = island.layoutParams as LayoutParams
        // Touches in the status bar row go to the status bar window, not to the launcher. Keep the
        // pill below it so it can be tapped. The position sliders can still move it up to the camera.
        lp.topMargin = statusBar + dp(10)
        compactMinWidth = cutout?.width() ?: 0
        compactMinHeight = dp(28)
        island.layoutParams = lp
        island.translationX = dp(DYNAMIC_ISLAND_OFFSET_X.get(context) - 200).toFloat()
        island.translationY = dp(DYNAMIC_ISLAND_OFFSET_Y.get(context) - 60).toFloat()
        requestLayout()
    }

    private fun startMediaTracking() {
        if (!hasNotificationAccess()) {
            return
        }
        try {
            mediaManager?.addOnActiveSessionsChangedListener(
                sessionsListener, notificationListener, handler)
            val sessions = mediaManager?.getActiveSessions(notificationListener)
            bindController(sessions?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?: sessions?.firstOrNull())
        } catch (e: SecurityException) {
            media = null
        }
    }

    private fun stopMediaTracking() {
        try {
            mediaManager?.removeOnActiveSessionsChangedListener(sessionsListener)
        } catch (e: SecurityException) {
            // Already disabled.
        }
        controller?.unregisterCallback(controllerCallback)
        controller = null
        media = null
    }

    private fun hasNotificationAccess(): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java)
        return nm?.isNotificationListenerAccessGranted(notificationListener) == true
    }

    private fun bindController(c: MediaController?) {
        if (c?.sessionToken == controller?.sessionToken) {
            media = readMedia()
            render(animated = true)
            return
        }
        controller?.unregisterCallback(controllerCallback)
        controller = c
        c?.registerCallback(controllerCallback, handler)
        media = readMedia()
        handler.removeCallbacks(progressRunnable)
        if (media?.playing == true) {
            handler.post(progressRunnable)
        }
        render(animated = true)
    }

    private fun startCallTracking() {
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) !=
            PackageManager.PERMISSION_GRANTED) {
            return
        }
        val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
            override fun onCallStateChanged(state: Int) {
                callState = state
                render(animated = true)
            }
        }
        try {
            telephonyManager?.registerTelephonyCallback(context.mainExecutor, callback)
            telephonyCallback = callback
        } catch (e: SecurityException) {
            telephonyCallback = null
        }
    }

    private fun stopCallTracking() {
        telephonyCallback?.let { telephonyManager?.unregisterTelephonyCallback(it) }
        telephonyCallback = null
        callState = TelephonyManager.CALL_STATE_IDLE
    }

    private fun findTorchId(): String? {
        val cm = cameraManager ?: return null
        return try {
            cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (e: CameraAccessException) {
            null
        }
    }

    private fun readTorchMaxLevel(id: String): Int {
        if (Build.VERSION.SDK_INT < 33) {
            return 1
        }
        return try {
            cameraManager?.getCameraCharacteristics(id)
                ?.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
        } catch (e: CameraAccessException) {
            1
        }
    }

    /** Raises or lowers torch brightness where the camera supports strength levels. */
    private fun adjustTorch(delta: Int) {
        val cm = cameraManager ?: return
        val id = torchId ?: return
        if (torchMaxLevel <= 1) {
            return
        }
        val level = (torchLevel + delta).coerceIn(1, torchMaxLevel)
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                cm.turnOnTorchWithStrengthLevel(id, level)
            }
            torchLevel = level
        } catch (e: CameraAccessException) {
            // Camera busy or unavailable.
        } catch (e: SecurityException) {
            // Not allowed on this build.
        } catch (e: IllegalArgumentException) {
            // Level outside the camera's range.
        }
        render(animated = false)
    }

    private fun openNotice() {
        val intent = if (pickKind() == Kind.LIVE) liveNotice?.intent else notice?.intent
        try {
            intent?.send()
        } catch (e: PendingIntent.CanceledException) {
            // The app already closed the notification.
        }
        notice = null
        render(animated = true)
    }

    private fun openAlarm() {
        try {
            alarmManager?.nextAlarmClock?.showIntent?.send()
        } catch (e: PendingIntent.CanceledException) {
            // Alarm app unavailable.
        }
    }

    private fun openBatterySettings() {
        context.startActivity(
            Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun controlChip(label: String) = TextView(context).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 16f
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(4), dp(12), dp(4))
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(Color.argb(60, 255, 255, 255))
        }
        isClickable = true
    }

    private fun toggleTorch() {
        val cm = cameraManager ?: return
        val id = torchId ?: return
        try {
            cm.setTorchMode(id, !torchOn)
        } catch (e: CameraAccessException) {
            // Camera busy or unavailable. The torch callback keeps the state accurate.
        } catch (e: SecurityException) {
            // The launcher isn't allowed to switch the torch on this build.
        }
    }

    private fun showNotice(sbn: StatusBarNotification) {
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val body = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isEmpty() && body.isEmpty()) {
            return
        }
        notice = NoticeInfo(title, body, appLabel(sbn.packageName), sbn.notification.contentIntent)
        handler.removeCallbacks(noticeExpireRunnable)
        handler.postDelayed(noticeExpireRunnable, NOTICE_DURATION_MS)
        render(animated = true)
    }

    /** The system screen recorder posts an ongoing notification that says recording, with Stop. */
    private fun isRecordingNotice(sbn: StatusBarNotification): Boolean {
        val extras = sbn.notification.extras
        val text = (extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty() + " " +
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()).lowercase()
        val hasStop = sbn.notification.actions?.any {
            it.title?.toString()?.equals("Stop", ignoreCase = true) == true
        } == true
        return text.contains("record") && hasStop
    }

    private fun showRecording(sbn: StatusBarNotification) {
        recordingKey = sbn.key
        recordingStop = sbn.notification.actions
            ?.firstOrNull { it.title?.toString()?.equals("Stop", ignoreCase = true) == true }
            ?.actionIntent
        recording = true
        recordingStartedAt = sbn.postTime
        handler.removeCallbacks(recordingTickRunnable)
        handler.post(recordingTickRunnable)
        render(animated = true)
    }

    /** Runs the recorder's own Stop action from the notification. */
    private fun stopRecording() {
        try {
            recordingStop?.send()
        } catch (e: PendingIntent.CanceledException) {
            // The recorder already stopped.
        }
    }

    private fun showLive(sbn: StatusBarNotification) {
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val body = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isEmpty() && body.isEmpty()) {
            return
        }
        liveKey = sbn.key
        liveNotice = NoticeInfo(title, body, appLabel(sbn.packageName), sbn.notification.contentIntent)
        render(animated = true)
    }

    private fun appLabel(pkg: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, PackageManager.GET_META_DATA)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }

    private fun readMedia(): MediaInfo? {
        val c = controller ?: return null
        val metadata = c.metadata ?: return null
        val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE) ?: return null
        val state = c.playbackState
        val art: Bitmap? = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
        return MediaInfo(
            title = title,
            artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST),
            art = art,
            playing = state?.state == PlaybackState.STATE_PLAYING,
            durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION),
            positionMs = state?.position ?: 0L,
        )
    }

    private fun readCharging(intent: Intent): ChargingInfo? {
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val isCharging = plugged != 0 ||
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        if (!isCharging) {
            return null
        }
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) {
            return null
        }
        return ChargingInfo(level * 100 / scale)
    }

    private fun readAlarm(): String? {
        val next = alarmManager?.nextAlarmClock ?: return null
        val trigger = next.triggerTime
        val now = System.currentTimeMillis()
        if (trigger <= now || trigger - now > TWELVE_HOURS_MS) {
            return null
        }
        return DateFormat.getTimeFormat(context).format(Date(trigger))
    }

    /** Priority: torch on, now playing, a new notification, charging, then the next alarm. */
    private fun pickKind(): Kind? = when {
        torchOn -> Kind.TORCH
        callState != TelephonyManager.CALL_STATE_IDLE -> Kind.CALL
        recording -> Kind.RECORDING
        media?.playing == true -> Kind.MEDIA
        notice != null -> Kind.NOTIFICATION
        liveNotice != null -> Kind.LIVE
        charging != null -> Kind.CHARGING
        alarmText != null -> Kind.ALARM
        else -> null
    }

    private fun render(animated: Boolean) {
        val kind = pickKind()
        if (kind == null) {
            hide()
            return
        }
        if (visibility != VISIBLE) {
            visibility = VISIBLE
            playEnter()
        }
        if (animated) {
            TransitionManager.beginDelayedTransition(island, AutoTransition().setDuration(speedMs))
        }

        compactTitle.text = compactText(kind)
        compactDot.background.setTint(kindColor(kind))

        showBlock(kind)
        when (kind) {
            Kind.MEDIA -> renderMedia()
            Kind.CHARGING -> renderCharging()
            Kind.TORCH -> renderTorch()
            Kind.NOTIFICATION -> renderNotice(notice)
            Kind.LIVE -> renderNotice(liveNotice)
            Kind.ALARM -> alarmTitle.text = context.getString(R.string.dynamic_island_alarm, alarmText)
            Kind.CALL -> callTitle.text = context.getString(callLabelRes())
            Kind.RECORDING -> {
                recordingTitle.text = context.getString(R.string.dynamic_island_recording)
                recordingTime.text = formatElapsed()
                recordingStopButton.text = context.getString(R.string.dynamic_island_recording_stop)
            }
        }

        expandedPanel.visibility = if (expanded) VISIBLE else GONE
        compactRow.visibility = if (expanded) GONE else VISIBLE
        island.minimumWidth = if (expanded) dp(EXPANDED_MIN_WIDTH_DP) else compactMinWidth
        island.minimumHeight = if (expanded) 0 else compactMinHeight
        animateCorner(expanded)
        applyGlow(kind)
    }

    private fun compactText(kind: Kind): String = when (kind) {
        Kind.MEDIA -> media?.title.orEmpty()
        Kind.CHARGING -> "${context.getString(R.string.dynamic_island_charging)} · ${charging?.percent}%"
        Kind.TORCH -> context.getString(R.string.dynamic_island_flashlight_on)
        Kind.NOTIFICATION -> notice?.title?.takeIf { it.isNotEmpty() } ?: notice?.app.orEmpty()
        Kind.LIVE -> liveNotice?.title?.takeIf { it.isNotEmpty() } ?: liveNotice?.app.orEmpty()
        Kind.CALL -> context.getString(callLabelRes())
        Kind.RECORDING -> context.getString(R.string.dynamic_island_recording) + " · " + formatElapsed()
        Kind.ALARM -> context.getString(R.string.dynamic_island_alarm, alarmText)
    }

    private fun showBlock(kind: Kind) {
        mediaBlock.visibility = if (kind == Kind.MEDIA) VISIBLE else GONE
        chargingBlock.visibility = if (kind == Kind.CHARGING) VISIBLE else GONE
        torchBlock.visibility = if (kind == Kind.TORCH) VISIBLE else GONE
        noticeBlock.visibility = if (kind == Kind.NOTIFICATION || kind == Kind.LIVE) VISIBLE else GONE
        alarmBlock.visibility = if (kind == Kind.ALARM) VISIBLE else GONE
        callBlock.visibility = if (kind == Kind.CALL) VISIBLE else GONE
        recordingBlock.visibility = if (kind == Kind.RECORDING) VISIBLE else GONE
    }

    private fun renderMedia() {
        val info = media ?: return
        expandedTitle.text = info.title
        expandedArtist.text = info.artist
        expandedArtist.visibility = if (TextUtils.isEmpty(info.artist)) GONE else VISIBLE
        expandedArt.setImageDrawable(info.art?.let(::roundedArt))
        playButton.setImageResource(
            if (info.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        renderMediaProgress()
    }

    private fun renderMediaProgress() {
        val info = media ?: return
        if (info.durationMs > 0) {
            mediaProgress.progress = (info.positionMs * 1000 / info.durationMs).toInt().coerceIn(0, 1000)
        }
    }

    private fun renderCharging() {
        val info = charging ?: return
        chargingPercent.text = "${info.percent}%"
        chargingLabel.text = context.getString(R.string.dynamic_island_charging_card)
        chargingBar.progress = info.percent
    }

    private fun renderTorch() {
        torchLabel.text = context.getString(R.string.dynamic_island_flashlight_on)
        torchAction.text = context.getString(R.string.dynamic_island_flashlight_turn_off)
        val canAdjust = torchMaxLevel > 1
        torchDown.visibility = if (canAdjust) VISIBLE else GONE
        torchUp.visibility = if (canAdjust) VISIBLE else GONE
        torchLevelText.visibility = if (canAdjust) VISIBLE else GONE
        torchLevelText.text = "$torchLevel/$torchMaxLevel"
    }

    private fun callLabelRes(): Int =
        if (callState == TelephonyManager.CALL_STATE_RINGING) R.string.dynamic_island_call_incoming
        else R.string.dynamic_island_call_active

    private fun formatElapsed(): String {
        val seconds = ((System.currentTimeMillis() - recordingStartedAt) / 1000).coerceAtLeast(0)
        return String.format("%02d:%02d", seconds / 60, seconds % 60)
    }

    private fun renderNotice(nullableInfo: NoticeInfo?) {
        val info = nullableInfo ?: return
        noticeApp.text = info.app
        noticeTitle.text = info.title
        noticeTitle.visibility = if (info.title.isEmpty()) GONE else VISIBLE
        noticeBody.text = info.body
        noticeBody.visibility = if (info.body.isEmpty()) GONE else VISIBLE
    }

    private fun hide() {
        if (visibility == GONE) {
            return
        }
        glowAnimator?.cancel()
        playExit()
    }

    /** Pops out of the centre, slides down, or fades in, as chosen in settings. */
    private fun playEnter() {
        island.post {
            island.pivotX = island.width / 2f
            island.pivotY = 0f
        }
        when (animStyle) {
            "fade" -> {
                alpha = 0f
                animate().alpha(1f).setDuration(speedMs).start()
            }
            "slide" -> {
                alpha = 0f
                translationY = -dp(40).toFloat()
                animate().alpha(1f).translationY(0f).setDuration(speedMs)
                    .setInterpolator(DecelerateInterpolator()).start()
            }
            else -> {
                alpha = 0f
                island.scaleX = sizeScale * 0.6f
                island.scaleY = sizeScale * 0.6f
                animate().alpha(1f).setDuration(speedMs).start()
                island.animate().scaleX(sizeScale).scaleY(sizeScale).setDuration(speedMs)
                    .setInterpolator(OvershootInterpolator(1.1f)).start()
            }
        }
    }

    private fun playExit() {
        when (animStyle) {
            "fade" -> animate().alpha(0f).setDuration(speedMs)
                .withEndAction { visibility = GONE }.start()
            "slide" -> animate().alpha(0f).translationY(-dp(40).toFloat()).setDuration(speedMs)
                .withEndAction { visibility = GONE }.start()
            else -> {
                island.animate().scaleX(sizeScale * 0.6f).scaleY(sizeScale * 0.6f)
                    .setDuration(speedMs).start()
                animate().alpha(0f).setDuration(speedMs)
                    .withEndAction { visibility = GONE }.start()
            }
        }
    }

    /** Morphs the corner radius between the full pill and the rounded card. */
    private fun animateCorner(toExpanded: Boolean) {
        val from = cornerPx
        val target = if (toExpanded) dp(EXPANDED_CORNER_DP).toFloat() else compactMinHeight / 2f
        ValueAnimator.ofFloat(from, target).apply {
            duration = speedMs
            addUpdateListener {
                cornerPx = it.animatedValue as Float
                pillBackground.cornerRadius = cornerPx
                island.invalidate()
            }
            start()
        }
    }

    /**
     * Glow is an elevation shadow tinted to the kind. Kinds with a pulse animate their elevation,
     * the others hold a steady glow.
     */
    private fun applyGlow(kind: Kind) {
        val color = kindColor(kind)
        island.outlineSpotShadowColor = color
        island.outlineAmbientShadowColor = color
        glowAnimator?.cancel()
        glowAnimator = null
        val (low, high, periodMs) = glowSpec(kind)
        if (periodMs <= 0L) {
            island.elevation = dp(high).toFloat()
            return
        }
        glowAnimator = ValueAnimator.ofFloat(dp(low).toFloat(), dp(high).toFloat()).apply {
            duration = periodMs
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener { island.elevation = it.animatedValue as Float }
            start()
        }
    }

    private fun kindColor(kind: Kind): Int = when (kind) {
        Kind.MEDIA -> GLOW_MEDIA
        Kind.CHARGING -> GLOW_CHARGING
        Kind.TORCH -> GLOW_TORCH
        Kind.NOTIFICATION -> GLOW_NOTICE
        Kind.ALARM -> GLOW_ALARM
        Kind.CALL -> GLOW_CALL
        Kind.RECORDING -> GLOW_RECORDING
        Kind.LIVE -> GLOW_LIVE
    }

    /** Returns low dp, high dp and pulse period in ms (0 means a steady glow). */
    private fun glowSpec(kind: Kind): Triple<Int, Int, Long> = when (kind) {
        Kind.MEDIA -> Triple(4, 14, 1400L)
        Kind.CHARGING -> Triple(6, 22, 2200L)
        Kind.TORCH -> Triple(18, 18, 0L)
        Kind.NOTIFICATION -> Triple(6, 20, 900L)
        Kind.ALARM -> Triple(8, 8, 0L)
        Kind.CALL -> Triple(6, 20, 1000L)
        Kind.RECORDING -> Triple(4, 16, 1200L)
        Kind.LIVE -> Triple(6, 16, 1800L)
    }

    private fun roundedArt(bitmap: Bitmap) =
        RoundedBitmapDrawableFactory.create(resources, bitmap).apply {
            cornerRadius = 8f * density
        }

    private fun controlButton(iconRes: Int) = android.widget.ImageButton(context).apply {
        setImageResource(iconRes)
        setColorFilter(Color.WHITE)
        background = null
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
    }

    private fun text(size: Float, color: Int, maxLines: Int) = TextView(context).apply {
        setTextColor(color)
        textSize = size
        this.maxLines = maxLines
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_HORIZONTAL
        textAlignment = View.TEXT_ALIGNMENT_CENTER
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    private enum class Kind { MEDIA, CHARGING, TORCH, CALL, RECORDING, NOTIFICATION, LIVE, ALARM }

    private data class MediaInfo(
        val title: String,
        val artist: String?,
        val art: Bitmap?,
        val playing: Boolean,
        val durationMs: Long,
        val positionMs: Long,
    )

    private data class ChargingInfo(val percent: Int)

    private data class NoticeInfo(
        val title: String,
        val body: String,
        val app: String,
        val intent: PendingIntent? = null,
    )

    private companion object {
        const val FLASH_DURATION_MS = 3500L
        const val ACTION_RECORDING_STATE = "com.android.launcher3.action.SCREEN_RECORDING_STATE"
        const val EXTRA_RECORDING = "recording"
        const val EXTRA_STARTED_AT = "started_at"
        const val NOTICE_DURATION_MS = 4500L
        const val TWELVE_HOURS_MS = 12L * 60 * 60 * 1000
        const val PROGRESS_TICK_MS = 1000L
        const val EXPANDED_MIN_WIDTH_DP = 320
        const val EXPANDED_CORNER_DP = 28

        val GLOW_MEDIA = Color.parseColor("#8B5CF6")
        val GLOW_CHARGING = Color.parseColor("#34D399")
        val GLOW_TORCH = Color.parseColor("#FDE047")
        val GLOW_NOTICE = Color.parseColor("#38BDF8")
        val GLOW_ALARM = Color.parseColor("#FB923C")
        val GLOW_CALL = Color.parseColor("#22C55E")
        val GLOW_RECORDING = Color.parseColor("#EF4444")
        val GLOW_LIVE = Color.parseColor("#F472B6")
    }
}
