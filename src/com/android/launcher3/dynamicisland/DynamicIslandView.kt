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

import android.animation.ValueAnimator
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.text.format.DateFormat
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.AttributeSet
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import com.android.launcher3.LauncherPrefChangeListener
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.LauncherPrefsExt.DYNAMIC_ISLAND_ENABLED
import com.android.launcher3.LauncherPrefsExt.DYNAMIC_ISLAND_OFFSET_X
import com.android.launcher3.LauncherPrefsExt.DYNAMIC_ISLAND_OFFSET_Y
import com.android.launcher3.R
import com.android.launcher3.notification.NotificationListener
import java.util.Date

/**
 * Dynamic Island style pill for the home screen, driven by real system state.
 *
 * - Compact: a black pill at the top centre. When the device reports a display cutout, the pill
 *   takes the cutout's bounds, so it grows out of the camera hole. Otherwise it sits just below
 *   the status bar.
 * - Now playing: album art, title and a progress bar, plus previous, play/pause and next. The
 *   controls call the real media session transport. Shown only after notification access is
 *   granted to Launcher.
 * - Charging: battery percentage while plugged in. It expands briefly when the charger connects.
 * - Next alarm: shown when the next alarm clock is within 12 hours.
 *
 * Tapping the pill toggles the expanded card. Size and corner changes are animated with
 * [AutoTransition] and a corner-radius animator, so the pill morphs into the card.
 *
 * It lives in the launcher window, so it is visible on the home screen only.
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

    private val island = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = pillBackground
        clipChildren = true
        gravity = Gravity.CENTER_HORIZONTAL
    }

    // Compact pill content.
    private val compactRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(12), 0, dp(14), 0)
    }
    private val compactArt = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        visibility = GONE
        layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { setMargins(0, 0, dp(8), 0) }
    }
    private val compactIcon = ImageView(context).apply {
        setColorFilter(Color.WHITE)
        visibility = GONE
        layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { setMargins(0, 0, dp(6), 0) }
    }
    private val compactTitle = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 13f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    // Expanded card content.
    private val expandedPanel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(12))
        visibility = GONE
    }
    private val mediaBlock = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = GONE
    }
    private val expandedArt = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)).apply { setMargins(0, 0, dp(12), 0) }
    }
    private val expandedTitle = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 15f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val expandedArtist = TextView(context).apply {
        setTextColor(Color.argb(180, 255, 255, 255))
        textSize = 12f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        progressTintList = ColorStateList.valueOf(Color.WHITE)
        progressBackgroundTintList = ColorStateList.valueOf(Color.argb(60, 255, 255, 255))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4))
            .apply { topMargin = dp(12) }
    }
    private val prevButton = controlButton(android.R.drawable.ic_media_previous)
    private val playButton = controlButton(android.R.drawable.ic_media_play)
    private val nextButton = controlButton(android.R.drawable.ic_media_next)
    private val detailText = TextView(context).apply {
        setTextColor(Color.argb(200, 255, 255, 255))
        textSize = 13f
        gravity = Gravity.CENTER
        visibility = GONE
    }

    private var media: MediaInfo? = null
    private var charging: ChargingInfo? = null
    private var alarmText: String? = null
    private var expanded = false
    private var flashUntilMs = 0L
    private var controller: MediaController? = null
    private var registered = false

    private val mediaManager: MediaSessionManager? =
        context.getSystemService(MediaSessionManager::class.java)
    private val notificationListener = ComponentName(context, NotificationListener::class.java)
    private val alarmManager: AlarmManager? = context.getSystemService(AlarmManager::class.java)

    // Compact geometry, from the display cutout when available, else the status bar.
    private var compactMinWidth = 0
    private var compactMinHeight = dp(28)

    private val collapseRunnable = Runnable {
        expanded = false
        render(animated = true)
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

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    charging = readCharging(intent)
                    render(animated = true)
                }
                Intent.ACTION_POWER_CONNECTED -> flash()
                AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED -> {
                    alarmText = readAlarm()
                    render(animated = true)
                }
            }
        }
    }

    init {
        addView(island, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
            Gravity.CENTER_HORIZONTAL or Gravity.TOP))
        compactRow.addView(compactArt)
        compactRow.addView(compactIcon)
        compactRow.addView(compactTitle)
        expandedPanel.addView(mediaBlock)
        expandedPanel.addView(detailText)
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
        mediaBlock.addView(progress)
        mediaBlock.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
            addView(prevButton)
            addView(playButton)
            addView(nextButton)
        })
        island.addView(compactRow)
        island.addView(expandedPanel)

        prevButton.setOnClickListener { controller?.transportControls?.skipToPrevious() }
        nextButton.setOnClickListener { controller?.transportControls?.skipToNext() }
        playButton.setOnClickListener {
            val c = controller ?: return@setOnClickListener
            if (media?.playing == true) c.transportControls?.pause() else c.transportControls?.play()
        }
        island.isClickable = true
        island.setOnClickListener {
            expanded = !expanded
            render(animated = true)
        }
        visibility = GONE
    }

    private val prefListener = LauncherPrefChangeListener { applyPrefs() }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        LauncherPrefs.get(context).addListener(
            prefListener, DYNAMIC_ISLAND_ENABLED, DYNAMIC_ISLAND_OFFSET_X, DYNAMIC_ISLAND_OFFSET_Y)
        applyPrefs()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        LauncherPrefs.get(context).removeListener(
            prefListener, DYNAMIC_ISLAND_ENABLED, DYNAMIC_ISLAND_OFFSET_X, DYNAMIC_ISLAND_OFFSET_Y)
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
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        startMediaTracking()
        charging = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.let { readCharging(it) }
        alarmText = readAlarm()
    }

    private fun stopAll() {
        if (registered) {
            registered = false
            context.unregisterReceiver(receiver)
            stopMediaTracking()
        }
        handler.removeCallbacks(collapseRunnable)
        handler.removeCallbacks(progressRunnable)
        media = null
        charging = null
        alarmText = null
    }

    /** Places the compact pill on the display cutout, or just below the status bar. */
    private fun applyCompactGeometry() {
        val cutout = rootWindowInsets?.displayCutout?.boundingRects
            ?.firstOrNull { it.top <= dp(60) && it.height() > 0 }
        val statusBarId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBar = if (statusBarId > 0) resources.getDimensionPixelSize(statusBarId) else dp(24)
        val lp = island.layoutParams as LayoutParams
        if (cutout != null) {
            lp.topMargin = cutout.top
            compactMinWidth = cutout.width()
            compactMinHeight = maxOf(cutout.height(), dp(28))
        } else {
            lp.topMargin = statusBar + dp(6)
            compactMinWidth = 0
            compactMinHeight = dp(28)
        }
        island.layoutParams = lp
        island.translationX = dp(DYNAMIC_ISLAND_OFFSET_X.get(context) - 200).toFloat()
        island.translationY = dp(DYNAMIC_ISLAND_OFFSET_Y.get(context)).toFloat()
        requestLayout()
    }

    private fun flash() {
        expanded = true
        flashUntilMs = System.currentTimeMillis() + FLASH_DURATION_MS
        handler.removeCallbacks(collapseRunnable)
        handler.postDelayed(collapseRunnable, FLASH_DURATION_MS)
        render(animated = true)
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
            // Access was revoked between the check and the call.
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
        val wasPlaying = media?.playing == true
        media = readMedia()
        if (media != null && !wasPlaying && media?.playing == true) {
            flash()
        } else {
            render(animated = true)
        }
        handler.removeCallbacks(progressRunnable)
        if (media?.playing == true) {
            handler.post(progressRunnable)
        }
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
        if (plugged == 0) {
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

    /** Chooses what the island shows: now playing, then charging, then the next alarm. */
    private fun pickContent(): Content? {
        media?.takeIf { it.playing }?.let {
            return Content(Kind.MEDIA, it.title, it.artist, it.art, null)
        }
        charging?.let {
            val label = context.getString(R.string.dynamic_island_charging)
            return Content(Kind.CHARGING, "$label · ${it.percent}%", null, null,
                android.R.drawable.ic_lock_idle_charging)
        }
        alarmText?.let {
            return Content(Kind.ALARM, context.getString(R.string.dynamic_island_alarm, it), null,
                null, android.R.drawable.ic_lock_idle_alarm)
        }
        return null
    }

    private fun render(animated: Boolean) {
        val content = pickContent()
        if (content == null) {
            hide()
            return
        }
        if (visibility != VISIBLE) {
            alpha = 0f
            visibility = VISIBLE
            animate().alpha(1f).setDuration(200).start()
        }
        if (animated) {
            TransitionManager.beginDelayedTransition(island, AutoTransition().setDuration(340))
        }

        // Compact row.
        compactTitle.text = content.title
        compactArt.setImageDrawable(content.art?.let(::roundedArt))
        compactArt.visibility = if (content.art != null) VISIBLE else GONE
        if (content.iconRes != null) {
            compactIcon.setImageResource(content.iconRes)
            compactIcon.visibility = VISIBLE
        } else {
            compactIcon.visibility = GONE
        }

        // Expanded card.
        val isMedia = content.kind == Kind.MEDIA
        mediaBlock.visibility = if (isMedia) VISIBLE else GONE
        detailText.visibility = if (isMedia) GONE else VISIBLE
        detailText.text = when (content.kind) {
            Kind.CHARGING -> context.getString(R.string.dynamic_island_charging)
            Kind.ALARM -> context.getString(R.string.dynamic_island_next_alarm)
            Kind.MEDIA -> null
        }
        expandedTitle.text = content.title
        expandedArtist.text = content.subtitle
        expandedArtist.visibility = if (TextUtils.isEmpty(content.subtitle)) GONE else VISIBLE
        expandedArt.setImageDrawable(content.art?.let(::roundedArt))
        playButton.setImageResource(
            if (media?.playing == true) android.R.drawable.ic_media_pause
            else android.R.drawable.ic_media_play)

        expandedPanel.visibility = if (expanded) VISIBLE else GONE
        compactRow.visibility = if (expanded) GONE else VISIBLE
        island.minimumWidth = if (expanded) dp(EXPANDED_MIN_WIDTH_DP) else compactMinWidth
        island.minimumHeight = if (expanded) 0 else compactMinHeight
        animateCorner(expanded)
        renderMediaProgress()
    }

    private fun renderMediaProgress() {
        val info = media ?: return
        if (info.durationMs > 0) {
            progress.progress = (info.positionMs * 1000 / info.durationMs).toInt()
                .coerceIn(0, 1000)
        }
    }

    private fun hide() {
        if (visibility == GONE) {
            return
        }
        animate().alpha(0f).setDuration(200).withEndAction { visibility = GONE }.start()
    }

    /** Morphs the corner radius between the full pill and the rounded card. */
    private fun animateCorner(toExpanded: Boolean) {
        val from = cornerPx
        val target = if (toExpanded) dp(EXPANDED_CORNER_DP).toFloat() else compactMinHeight / 2f
        ValueAnimator.ofFloat(from, target).apply {
            duration = 340
            addUpdateListener {
                cornerPx = it.animatedValue as Float
                pillBackground.cornerRadius = cornerPx
                island.invalidate()
            }
            start()
        }
    }

    private fun roundedArt(bitmap: Bitmap) =
        RoundedBitmapDrawableFactory.create(resources, bitmap).apply {
            cornerRadius = 8f * density
        }

    private fun controlButton(iconRes: Int) = ImageButton(context).apply {
        setImageResource(iconRes)
        setColorFilter(Color.WHITE)
        background = null
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    private enum class Kind { MEDIA, CHARGING, ALARM }

    private data class Content(
        val kind: Kind,
        val title: String,
        val subtitle: String?,
        val art: Bitmap?,
        val iconRes: Int?,
    )

    private data class MediaInfo(
        val title: String,
        val artist: String?,
        val art: Bitmap?,
        val playing: Boolean,
        val durationMs: Long,
        val positionMs: Long,
    )

    private data class ChargingInfo(val percent: Int)

    private companion object {
        const val FLASH_DURATION_MS = 3500L
        const val TWELVE_HOURS_MS = 12L * 60 * 60 * 1000
        const val PROGRESS_TICK_MS = 1000L
        const val EXPANDED_MIN_WIDTH_DP = 320
        const val EXPANDED_CORNER_DP = 28
    }
}
