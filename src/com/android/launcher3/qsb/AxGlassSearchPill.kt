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
package com.android.launcher3.qsb

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.graphics.AxBackdropBlurSurface
import com.android.launcher3.views.ActivityContext

/**
 * Frosted "Search" capsule shown in the dock search slot. Glass fill and edge highlight follow
 * the system light/dark mode, and the backdrop blur is used when available, matching the dock
 * and folder glass surfaces.
 */
class AxGlassSearchPill @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val blurSurface =
        AxBackdropBlurSurface(this, ActivityContext.lookupContextNoThrow<Launcher>(context))
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val bounds = RectF()
    private val icon: ImageView
    private val label: TextView
    private var appliedDark: Boolean? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        setWillNotDraw(false)
        setPadding((18 * density).toInt(), 0, (22 * density).toInt(), 0)
        minimumHeight = (44 * density).toInt()

        icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_allapps_search)
            layoutParams = LayoutParams((18 * density).toInt(), (18 * density).toInt())
        }
        label = TextView(context).apply {
            text = context.getString(R.string.abandoned_search)
            textSize = 15f
            setPadding((8 * density).toInt(), 0, 0, 0)
        }
        addView(icon)
        addView(label)
        applyColors(isDarkMode())
    }

    private fun isDarkMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun applyColors(dark: Boolean) {
        appliedDark = dark
        val content = if (dark) Color.argb(235, 255, 255, 255) else Color.rgb(28, 28, 30)
        icon.setColorFilter(content)
        label.setTextColor(content)
        fillPaint.color =
            if (dark) Color.argb(36, 255, 255, 255) else Color.argb(160, 255, 255, 255)
        strokePaint.color =
            if (dark) Color.argb(72, 255, 255, 255) else Color.argb(26, 0, 0, 0)
    }

    override fun onDraw(canvas: Canvas) {
        val dark = isDarkMode()
        if (appliedDark != dark) {
            applyColors(dark)
        }
        val w = width.toFloat()
        val h = height.toFloat()
        if (w > 0f && h > 0f) {
            val radius = h / 2f
            bounds.set(0f, 0f, w, h)
            // Real backdrop blur when the engine is available; the translucent fill below
            // still gives the glass look on devices without it.
            blurSurface.drawRect(canvas, 0, 0, width, height, radius)
            canvas.drawRoundRect(bounds, radius, radius, fillPaint)
            val inset = strokePaint.strokeWidth / 2f
            bounds.inset(inset, inset)
            canvas.drawRoundRect(bounds, radius, radius, strokePaint)
        }
        super.onDraw(canvas)
    }
}
