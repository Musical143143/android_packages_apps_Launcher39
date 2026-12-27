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
package com.android.launcher3.settings;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;

import com.android.launcher3.WorkspacePageTransition;

/**
 * Looping, live preview of a {@link WorkspacePageTransition}. Two miniature home pages slide
 * through the transition so the user can see the effect before choosing it.
 *
 * <p>The animation ping-pongs (0 → 1 → 0) rather than restarting, so there is never a visible
 * jump. It only runs while attached to a window, so off-screen previews cost nothing.
 */
public class TransitionPreviewView extends FrameLayout {

    private static final long LOOP_DURATION_MS = 2200L;

    private final PreviewPageView mPageA;
    private final PreviewPageView mPageB;
    private final ValueAnimator mAnimator;
    private WorkspacePageTransition mTransition = WorkspacePageTransition.DEFAULT;

    public TransitionPreviewView(Context context) {
        this(context, null);
    }

    public TransitionPreviewView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setClipChildren(true);
        setClipToPadding(true);
        setLayerType(LAYER_TYPE_HARDWARE, null);

        int accent = resolveAccent(context);
        mPageA = new PreviewPageView(context, accent);
        mPageB = new PreviewPageView(context, Color.argb(255, 90, 90, 110));
        addView(mPageB, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(mPageA, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        mAnimator = ValueAnimator.ofFloat(0f, 1f);
        mAnimator.setDuration(LOOP_DURATION_MS);
        mAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mAnimator.setRepeatMode(ValueAnimator.REVERSE);
        mAnimator.setInterpolator(new PathInterpolator(0.45f, 0f, 0.55f, 1f));
        mAnimator.addUpdateListener(a -> applyFrame((float) a.getAnimatedValue()));
    }

    public void setTransition(WorkspacePageTransition transition) {
        mTransition = transition;
        applyFrame((float) mAnimator.getAnimatedValue());
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!mAnimator.isRunning()) {
            mAnimator.start();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        mAnimator.cancel();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        applyFrame((float) mAnimator.getAnimatedValue());
    }

    private void applyFrame(float progress) {
        if (getWidth() == 0) {
            return;
        }
        // Page A leaves to the left (progress 0 → +1) while page B arrives from the right
        // (progress -1 → 0), mirroring how the real workspace scroll reports progress.
        mTransition.apply(mPageA, progress);
        mTransition.apply(mPageB, progress - 1f);
    }

    private static int resolveAccent(Context context) {
        TypedValue tv = new TypedValue();
        if (context.getTheme().resolveAttribute(android.R.attr.colorAccent, tv, true)) {
            return tv.data;
        }
        return Color.argb(255, 120, 160, 255);
    }

    /** A miniature home page: rounded tile with a 3×3 grid of "icons". */
    private static final class PreviewPageView extends View {
        private final Paint mFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mIcon = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF mRect = new RectF();
        private final float mRadius;

        PreviewPageView(Context context, int color) {
            super(context);
            float density = context.getResources().getDisplayMetrics().density;
            mRadius = 12f * density;
            mFill.setColor(color);
            mIcon.setColor(Color.argb(200, 255, 255, 255));
            setLayerType(LAYER_TYPE_HARDWARE, null);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w == 0 || h == 0) {
                return;
            }
            mRect.set(0, 0, w, h);
            canvas.drawRoundRect(mRect, mRadius, mRadius, mFill);

            float cell = Math.min(w, h) / 4f;
            float r = cell * 0.22f;
            float startX = (w - cell * 3) / 2f + cell / 2f;
            float startY = (h - cell * 3) / 2f + cell / 2f;
            for (int row = 0; row < 3; row++) {
                for (int col = 0; col < 3; col++) {
                    canvas.drawCircle(startX + col * cell, startY + row * cell, r, mIcon);
                }
            }
        }
    }
}
