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
package com.android.launcher3;

import android.view.View;

/**
 * Visual transitions applied to workspace pages while they are scrolled.
 *
 * <p>Each effect maps a scroll progress to view transforms. The progress is the
 * same value {@link PagedView} computes via {@code getScrollProgress}:
 * <ul>
 *   <li>{@code 0} – page is centred on screen</li>
 *   <li>{@code > 0} – page is moving off to the left (its neighbour is coming in from the right)</li>
 *   <li>{@code < 0} – page is moving off to the right</li>
 * </ul>
 * Progress is clamped to [-1, 1]. Transforms are reset to identity at progress 0 so that the
 * resting state is always pixel-identical to the default workspace.
 */
public enum WorkspacePageTransition {

    DEFAULT("default"),
    ROLL("roll"),
    CUBE("cube"),
    FLIP("flip"),
    CARD("card"),
    TILT("tilt");

    /** Stored value in preferences. Stable across releases, do not rename. */
    private final String mKey;

    private static final float CAMERA_DISTANCE_DP = 8000f;

    WorkspacePageTransition(String key) {
        mKey = key;
    }

    public String getKey() {
        return mKey;
    }

    /** Parses a stored preference value. Unknown values fall back to {@link #DEFAULT}. */
    public static WorkspacePageTransition fromKey(String key) {
        if (key != null) {
            for (WorkspacePageTransition t : values()) {
                if (t.mKey.equals(key)) {
                    return t;
                }
            }
        }
        return DEFAULT;
    }

    /**
     * Applies this transition to {@code page} for the given scroll {@code progress}.
     * Cheap enough to call on every scroll frame: no allocations.
     */
    public void apply(View page, float progress) {
        final float p = Math.max(-1f, Math.min(1f, progress));
        final float ap = Math.abs(p);
        final int w = page.getWidth();
        final int h = page.getHeight();
        if (w == 0) {
            return;
        }
        final float density = page.getResources().getDisplayMetrics().density;
        page.setCameraDistance(CAMERA_DISTANCE_DP * density);

        // Start from identity every frame, then add this effect's offsets.
        page.setTranslationX(0f);
        page.setTranslationY(0f);
        page.setRotation(0f);
        page.setRotationX(0f);
        page.setRotationY(0f);
        page.setScaleX(1f);
        page.setScaleY(1f);
        page.setPivotX(w / 2f);
        page.setPivotY(h / 2f);

        if (this == DEFAULT || p == 0f) {
            return;
        }

        switch (this) {
            case ROLL:
                // Page slides as a rolling drum: horizontal travel plus a small roll tilt
                // around the bottom edge, which reads as a cylinder rotating underneath.
                page.setPivotY(h);
                page.setTranslationX(-p * w * 0.92f);
                page.setRotation(p * -6f);
                page.setScaleY(1f - 0.04f * ap);
                break;

            case CUBE:
                // Pages rotate around the edge that touches their neighbour, so the
                // workspace looks like the faces of a cube turning.
                page.setPivotX(p > 0 ? w : 0f);
                page.setRotationY(p * 90f);
                break;

            case FLIP:
                // Page turns about its vertical centre axis, like flipping a card over.
                page.setRotationY(p * -80f);
                page.setScaleX(1f - 0.10f * ap);
                break;

            case CARD:
                // Current page stays in front; neighbours shrink and tuck behind it.
                page.setScaleX(1f - 0.12f * ap);
                page.setScaleY(1f - 0.12f * ap);
                page.setTranslationX(-p * w * 0.10f);
                break;

            case TILT:
                // Subtle 3D lean toward the direction of travel, anchored on the far edge.
                page.setPivotX(p > 0 ? w : 0f);
                page.setRotationY(p * 22f);
                page.setTranslationX(-p * w * 0.06f);
                page.setScaleX(1f - 0.05f * ap);
                page.setScaleY(1f - 0.05f * ap);
                break;

            default:
                break;
        }
    }

    /** Resets a page to its untransformed state. */
    public static void reset(View page) {
        DEFAULT.apply(page, 0f);
    }
}
