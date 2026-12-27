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
    TILT("tilt"),
    ZOOM("zoom"),
    FOLD("fold"),
    SPIN("spin"),
    STACK("stack"),
    PARALLAX("parallax");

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
        // Smoothstep eases rotation and scale: they start and finish with zero velocity, so
        // the effect settles gently instead of snapping. Translation stays linear so pages
        // track the finger exactly.
        final float e = ap * ap * (3f - 2f * ap);
        final float ep = p < 0f ? -e : e;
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
        page.setAlpha(1f);
        page.setTranslationZ(0f);
        page.setPivotX(w / 2f);
        page.setPivotY(h / 2f);

        if (this == DEFAULT || p == 0f) {
            return;
        }

        // Effects are deliberately strong and distinct. Pivots sit on the edge a page leaves
        // from, so the motion reads as a real turn. Scroll already moves the page, so effects
        // avoid adding large sideways travel of their own.
        switch (this) {
            case ROLL:
                // Drum roll: the page rolls over its bottom corner on the side it leaves.
                page.setPivotX(p > 0 ? w : 0f);
                page.setPivotY(h);
                page.setRotation(ep * -18f);
                page.setAlpha(1f - 0.35f * e);
                break;

            case CUBE:
                // Faces of a cube turning around the shared edge.
                page.setPivotX(p > 0 ? w : 0f);
                page.setRotationY(ep * 90f);
                break;

            case FLIP:
                // Card flip about the vertical centre axis.
                page.setRotationY(ep * -100f);
                page.setAlpha(1f - 0.6f * e);
                break;

            case CARD:
                // The page shrinks, tilts back and fades, like a card being dealt away.
                page.setScaleX(1f - 0.22f * e);
                page.setScaleY(1f - 0.22f * e);
                page.setRotationX(ep * 8f);
                page.setAlpha(1f - 0.45f * e);
                break;

            case TILT:
                // Lean into the direction of travel on the far edge.
                page.setPivotX(p > 0 ? w : 0f);
                page.setRotationY(ep * 40f);
                page.setRotationX(-6f * e);
                page.setScaleX(1f - 0.08f * e);
                page.setScaleY(1f - 0.08f * e);
                break;

            case ZOOM:
                // Pages zoom away into depth and fade out.
                page.setScaleX(1f - 0.5f * e);
                page.setScaleY(1f - 0.5f * e);
                page.setAlpha(1f - 0.7f * e);
                break;

            case FOLD:
                // Accordion: the page folds flat onto the edge it leaves.
                page.setPivotX(p > 0 ? w : 0f);
                page.setScaleX(1f - 0.8f * e);
                page.setAlpha(1f - 0.3f * e);
                break;

            case SPIN:
                // The page spins flat around its centre as it leaves.
                page.setRotation(ep * 120f);
                page.setScaleX(1f - 0.3f * e);
                page.setScaleY(1f - 0.3f * e);
                page.setAlpha(1f - 0.5f * e);
                break;

            case STACK:
                // Pages turn in depth on the far edge, like a deck being shuffled.
                page.setPivotX(p > 0 ? w : 0f);
                page.setRotationY(ep * -28f);
                page.setTranslationZ(-e * density * 30f);
                page.setScaleX(1f - 0.1f * e);
                page.setScaleY(1f - 0.1f * e);
                break;

            case PARALLAX:
                // Pages lag the finger, so the neighbour and the current page move at
                // different speeds.
                page.setTranslationX(p * w * 0.35f);
                page.setScaleX(1f - 0.08f * e);
                page.setScaleY(1f - 0.08f * e);
                page.setAlpha(1f - 0.3f * e);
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
