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

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.android.launcher3.R
import com.android.launcher3.notification.NotificationListener
import java.util.Date

/**
 * A Dynamic Island style pill drawn at the top of the launcher. Everything it shows comes from
 * real system state:
 *
 * - Now playing: the active media session, when notification access is granted to Launcher.
 * - Charging: battery state. It briefly expands when the charger is plugged in.
 * - Next alarm: the next alarm clock set on the device.
 *
 * Priority is now playing, then charging, then the next alarm. The island is hidden when there
 * is nothing to show. Tapping it toggles an expanded second line, animated with
 * [AutoTransition].
 *
 * It lives in the launcher window, so it is visible on the home screen and not over other apps.
 */
class DynamicIslandView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())

    private val pill = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            setColor(Color.BLACK)
            cornerRadius = 999f * density
        }
        setPadding((16 * density).toInt(), (8 * density).toInt(),
            (16 * density).toInt(), (8 * density).toInt())
    }
    private val title = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 13f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
    }
    private val subtitle = TextView(context).apply {
        setTextColor(Color.argb(180, 255, 255, 255))
        textSize = 11f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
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
    private val notificationListener =
        ComponentName(context, NotificationListener::class.java)
    private val alarmManager: AlarmManager? = context.getSystemService(AlarmManager::class.java)

    private val collapseRunnable = Runnable {
        flashUntilMs = 0L
        render(animated = true)
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            media = readMedia()
            render(animated = true)
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            media = readMedia()
            render(animated = true)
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
                Intent.ACTION_POWER_CONNECTED -> {
                    // Expand briefly when the charger is plugged in, like a charging alert.
                    flashUntilMs = System.currentTimeMillis() + FLASH_DURATION_MS
                    handler.removeCallbacks(collapseRunnable)
                    handler.postDelayed(collapseRunnable, FLASH_DURATION_MS)
                    render(animated = true)
                }
                AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED -> {
                    alarmText = readAlarm()
                    render(animated = true)
                }
            }
        }
    }

    init {
        addView(pill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
            Gravity.CENTER_HORIZONTAL or Gravity.TOP))
        pill.addView(title)
        pill.addView(subtitle)
        isClickable = true
        setOnClickListener {
            expanded = !expanded
            render(animated = true)
        }
        visibility = GONE
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Sit just below the status bar.
        val statusBarId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBar = if (statusBarId > 0) resources.getDimensionPixelSize(statusBarId) else 0
        (pill.layoutParams as LayoutParams).topMargin = statusBar + (6 * density).toInt()
        requestLayout()

        if (!registered) {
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
        }
        // Battery and alarm read immediately; media is refreshed by the session listener.
        charging = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.let { readCharging(it) }
        alarmText = readAlarm()
        render(animated = false)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (registered) {
            registered = false
            context.unregisterReceiver(receiver)
            stopMediaTracking()
        }
        handler.removeCallbacks(collapseRunnable)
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
            // Notification access was revoked between the check and the call.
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
        render(animated = true)
    }

    private fun readMedia(): MediaInfo? {
        val c = controller ?: return null
        val metadata = c.metadata ?: return null
        val name = metadata.getString(MediaMetadata.METADATA_KEY_TITLE) ?: return null
        val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
        val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
        return MediaInfo(name, artist, playing)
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
        // Only show an alarm that is coming up within the next 12 hours.
        if (trigger <= now || trigger - now > TWELVE_HOURS_MS) {
            return null
        }
        return DateFormat.getTimeFormat(context).format(Date(trigger))
    }

    private fun pickContent(): Pair<String, String?>? {
        media?.takeIf { it.playing }?.let {
            return it.title to it.artist
        }
        charging?.let {
            val showDetail = expanded || System.currentTimeMillis() < flashUntilMs
            val label = context.getString(R.string.dynamic_island_charging)
            return "$label · ${it.percent}%" to
                (if (showDetail) label else null)
        }
        alarmText?.let {
            return context.getString(R.string.dynamic_island_alarm, it) to
                if (expanded) context.getString(R.string.dynamic_island_next_alarm) else null
        }
        return null
    }

    private fun render(animated: Boolean) {
        val content = pickContent()
        if (animated) {
            TransitionManager.beginDelayedTransition(this, AutoTransition().setDuration(260))
        }
        if (content == null) {
            visibility = GONE
            return
        }
        visibility = VISIBLE
        title.text = content.first
        val detail = content.second
        subtitle.text = detail
        subtitle.visibility = if (expanded && !TextUtils.isEmpty(detail)) VISIBLE else GONE
    }

    private data class MediaInfo(val title: String, val artist: String?, val playing: Boolean)
    private data class ChargingInfo(val percent: Int)

    private companion object {
        const val FLASH_DURATION_MS = 3000L
        const val TWELVE_HOURS_MS = 12L * 60 * 60 * 1000
    }
}
