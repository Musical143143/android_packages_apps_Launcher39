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
package com.android.launcher3.graphics;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.View;

import androidx.annotation.ColorRes;
import androidx.core.graphics.ColorUtils;

import com.android.axion.blur.AxBlurColors;
import com.android.launcher3.R;

import java.util.Arrays;

/**
 * Frosted "glass" surface used by the universal search rows, pills and search bar.
 *
 * <p>When backdrop blur is supported and enabled, the content behind the view is blurred,
 * tinted with the Axion blur surface colour, and given a thin edge highlight. When blur is
 * unavailable or disabled, the drawable paints the solid colour it replaces, so the appearance
 * is unchanged on devices without blur. Colours are resolved at draw time, so they follow the
 * light and dark theme even for views that are already on screen.
 */
public final class AxGlassSurfaceDrawable extends Drawable {

    private final Context mContext;
    private final AxBackdropBlurSurface mBlur;
    @ColorRes private final int mSolidFallbackRes;
    private final float mStrokeWidth;

    private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mPressedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mPath = new Path();
    private final Path mStrokePath = new Path();
    private final RectF mRect = new RectF();
    private final RectF mStrokeRect = new RectF();
    private final float[] mRadii = new float[8];
    private final float[] mResolvedRadii = new float[8];
    private final float[] mStrokeRadii = new float[8];

    private boolean mPressed;
    private boolean mCapsule;
    private int mAlpha = 255;

    private AxGlassSurfaceDrawable(View host, @ColorRes int solidFallbackRes) {
        mContext = host.getContext();
        mBlur = new AxBackdropBlurSurface(host, null);
        mSolidFallbackRes = solidFallbackRes;
        mStrokeWidth = Math.max(1f, host.getResources().getDisplayMetrics().density);
        mStrokePaint.setStyle(Paint.Style.STROKE);
        mStrokePaint.setStrokeWidth(mStrokeWidth);
        mPressedPaint.setStyle(Paint.Style.FILL);
    }

    /**
     * Gives {@code view} a glass background with the given corner radii. Reuses the view's
     * existing glass drawable when present, so repeated binds never create new blur engines.
     *
     * @param view the view to style; it is also the blur host
     * @param radii 8 floats in Path order: TL.x, TL.y, TR.x, TR.y, BR.x, BR.y, BL.x, BL.y
     * @param solidFallbackRes colour resource painted when blur is not active
     */
    public static void apply(View view, float[] radii, @ColorRes int solidFallbackRes) {
        if (view.getBackground() instanceof AxGlassSurfaceDrawable glass) {
            glass.setRadii(radii);
            glass.setCapsule(false);
            return;
        }
        AxGlassSurfaceDrawable glass = new AxGlassSurfaceDrawable(view, solidFallbackRes);
        glass.setRadii(radii);
        view.setBackground(glass);
    }

    /** Gives {@code view} a fully rounded (capsule) glass background. */
    public static void applyCapsule(View view, @ColorRes int solidFallbackRes) {
        apply(view, uniformRadii(0f), solidFallbackRes);
        if (view.getBackground() instanceof AxGlassSurfaceDrawable glass) {
            glass.setCapsule(true);
        }
    }

    /** Returns true when {@code view} is currently styled with a glass surface. */
    public static boolean isGlassSurface(View view) {
        return view.getBackground() instanceof AxGlassSurfaceDrawable;
    }

    /** Builds 8 Path-ordered radii in which every corner uses {@code radiusPx}. */
    public static float[] uniformRadii(float radiusPx) {
        float[] radii = new float[8];
        Arrays.fill(radii, radiusPx);
        return radii;
    }

    /**
     * Returns the colour resource behind a theme colour attribute, so the glass can resolve it
     * live at draw time. Falls back to the standard surface colour when the attribute is not a
     * resource reference.
     */
    @ColorRes
    public static int resolveThemeColorRes(View view, int attr) {
        TypedValue value = new TypedValue();
        view.getContext().getTheme().resolveAttribute(attr, value, true);
        return value.resourceId != 0 ? value.resourceId : R.color.materialColorSurfaceContainerHigh;
    }

    /** Sets the four corner radii, given in Path order. */
    public void setRadii(float[] radii) {
        if (radii == null || radii.length < 8) {
            return;
        }
        boolean changed = false;
        for (int i = 0; i < 8; i++) {
            if (mRadii[i] != radii[i]) {
                mRadii[i] = radii[i];
                changed = true;
            }
        }
        if (changed) {
            invalidateSelf();
        }
    }

    /** Releases the blur engine owned by this drawable. */
    public void release() {
        mBlur.release();
    }

    private void setCapsule(boolean capsule) {
        if (mCapsule != capsule) {
            mCapsule = capsule;
            invalidateSelf();
        }
    }

    @Override
    public boolean isStateful() {
        return true;
    }

    @Override
    protected boolean onStateChange(int[] state) {
        boolean pressed = false;
        for (int s : state) {
            if (s == android.R.attr.state_pressed) {
                pressed = true;
                break;
            }
        }
        if (pressed != mPressed) {
            mPressed = pressed;
            invalidateSelf();
            return true;
        }
        return false;
    }

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) {
            return;
        }
        mRect.set(bounds);
        resolveRadii(bounds);
        mPath.reset();
        mPath.addRoundRect(mRect, mResolvedRadii, Path.Direction.CW);

        boolean blurred = mBlur.isActive() && mBlur.drawRegion(canvas, this,
                bounds.left, bounds.top, bounds.right, bounds.bottom,
                mResolvedRadii, mAlpha / 255f);

        if (blurred) {
            int tint = AxBlurColors.surfaceEffect0(mContext);
            mFillPaint.setColor(ColorUtils.setAlphaComponent(tint,
                    Math.round(Color.alpha(tint) * mAlpha / 255f)));
            canvas.drawPath(mPath, mFillPaint);
            drawEdgeHighlight(canvas);
        } else {
            int solid = mContext.getColor(mSolidFallbackRes);
            mFillPaint.setColor(ColorUtils.setAlphaComponent(solid, mAlpha));
            canvas.drawPath(mPath, mFillPaint);
        }

        if (mPressed) {
            int pressedColor = mContext.getColor(R.color.materialColorControlHighlight);
            mPressedPaint.setColor(ColorUtils.setAlphaComponent(pressedColor,
                    Math.round(Color.alpha(pressedColor) * mAlpha / 255f)));
            canvas.drawPath(mPath, mPressedPaint);
        }
    }

    private void drawEdgeHighlight(Canvas canvas) {
        float half = mStrokeWidth * 0.5f;
        mStrokeRect.set(mRect.left + half, mRect.top + half,
                mRect.right - half, mRect.bottom - half);
        for (int i = 0; i < 8; i++) {
            mStrokeRadii[i] = Math.max(0f, mResolvedRadii[i] - half);
        }
        mStrokePath.reset();
        mStrokePath.addRoundRect(mStrokeRect, mStrokeRadii, Path.Direction.CW);
        boolean night = isNightMode();
        int base = night ? Color.WHITE : Color.BLACK;
        int alpha = Math.round((night ? 56 : 32) * (mAlpha / 255f));
        mStrokePaint.setColor(ColorUtils.setAlphaComponent(base, alpha));
        canvas.drawPath(mStrokePath, mStrokePaint);
    }

    /** Fills {@link #mResolvedRadii}, clamping each corner to half of the shorter side. */
    private void resolveRadii(Rect bounds) {
        float maxRadius = Math.min(bounds.width(), bounds.height()) * 0.5f;
        for (int i = 0; i < 8; i++) {
            float value = mCapsule ? maxRadius : mRadii[i];
            mResolvedRadii[i] = Math.min(Math.max(0f, value), maxRadius);
        }
    }

    private boolean isNightMode() {
        return (mContext.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    @Override
    public void setAlpha(int alpha) {
        if (mAlpha != alpha) {
            mAlpha = alpha;
            invalidateSelf();
        }
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        // Colour filters are not applied to glass surfaces.
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
