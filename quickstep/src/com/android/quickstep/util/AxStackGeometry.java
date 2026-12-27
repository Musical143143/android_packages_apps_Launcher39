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
package com.android.quickstep.util;

/**
 * Pure motion curve for the recents stack carousel.
 *
 * <p>Input is each card's signed distance from the focused card, measured in card widths:
 * {@code 0} is the focused card, {@code ±1} is its immediate neighbour, and so on. Output is the
 * card's scale, horizontal offset, alpha and stacking depth. There are no view or Android
 * dependencies, so the curve can be checked directly.
 *
 * <p>Behaviour matches the reference video: the focused card is full size and fully opaque, and
 * neighbours shrink, fade and tuck behind it. The curve eases in and out so motion settles
 * smoothly instead of snapping at the edges. Cards further out keep a small constant step so
 * the stack stays readable.
 */
public final class AxStackGeometry {

    /** Scale of the closest neighbour relative to the focused card. */
    public static final float NEIGHBOUR_SCALE = 0.84f;
    /** Scale floor for cards far from the focus. */
    public static final float MIN_SCALE = 0.72f;
    /** Alpha of the closest neighbour. */
    public static final float NEIGHBOUR_ALPHA = 0.55f;
    /** Alpha floor for cards far from the focus. */
    public static final float MIN_ALPHA = 0.25f;
    /** Horizontal gap between neighbours, as a fraction of card width. */
    public static final float NEIGHBOUR_GAP = 0.18f;
    /** Extra offset per card beyond the first neighbour, as a fraction of card width. */
    public static final float FAR_STEP = 0.06f;

    private AxStackGeometry() {
    }

    /** Smoothstep easing on [0, 1]: zero velocity at both ends. */
    static float ease(float t) {
        float c = Math.max(0f, Math.min(1f, t));
        return c * c * (3f - 2f * c);
    }

    /** Scale for a card at signed {@code distance} from the focus. */
    public static float scale(float distance) {
        float a = Math.abs(distance);
        if (a <= 1f) {
            return 1f + (NEIGHBOUR_SCALE - 1f) * ease(a);
        }
        return NEIGHBOUR_SCALE + (MIN_SCALE - NEIGHBOUR_SCALE) * ease(Math.min(a - 1f, 1f));
    }

    /** Alpha for a card at signed {@code distance} from the focus. */
    public static float alpha(float distance) {
        float a = Math.abs(distance);
        if (a <= 1f) {
            return 1f + (NEIGHBOUR_ALPHA - 1f) * ease(a);
        }
        return NEIGHBOUR_ALPHA + (MIN_ALPHA - NEIGHBOUR_ALPHA) * ease(Math.min(a - 1f, 1f));
    }

    /**
     * Horizontal offset in card widths. Positive distance (card to the right) gives a positive
     * offset, so the stack spreads out symmetrically.
     */
    public static float translationX(float distance) {
        float a = Math.abs(distance);
        float sign = Math.signum(distance);
        float near = Math.min(a, 1f) * NEIGHBOUR_GAP;
        float far = Math.max(a - 1f, 0f) * FAR_STEP;
        return sign * (near + far);
    }

    /** Stacking depth in [0, 1]: 1 for the focused card, lower for cards pushed back. */
    public static float depth(float distance) {
        return 1f - ease(Math.min(Math.abs(distance), 1f));
    }
}
