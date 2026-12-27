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

import static com.android.launcher3.LauncherPrefsExt.WORKSPACE_PAGE_TRANSITION;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.preference.Preference;
import androidx.preference.PreferenceViewHolder;

import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.R;
import com.android.launcher3.WorkspacePageTransition;

import java.util.ArrayList;
import java.util.List;

/**
 * Row of live transition previews. Each tile loops its transition so the effect can be seen
 * before it is chosen; tapping a tile applies it. Greys out when the transition toggle is off.
 */
public class WorkspaceTransitionPreference extends Preference {

    private static final int TILE_WIDTH_DP = 104;
    private static final int PREVIEW_HEIGHT_DP = 168;
    private static final int TILE_CORNER_DP = 16;

    private LinearLayout mOptions;
    private final List<TileHolder> mTiles = new ArrayList<>();

    public WorkspaceTransitionPreference(@NonNull Context context, AttributeSet attrs) {
        super(context, attrs);
        setLayoutResource(R.layout.preference_workspace_transition);
        setSelectable(false);
    }

    @Override
    public void onBindViewHolder(@NonNull PreferenceViewHolder holder) {
        super.onBindViewHolder(holder);
        LinearLayout options = (LinearLayout) holder.findViewById(R.id.transition_options);
        if (options != null && options != mOptions) {
            // RecyclerView handed us a different row view: rebuild tiles inside it.
            mOptions = options;
            mTiles.clear();
            mOptions.removeAllViews();
            buildTiles();
        }
        refreshState();
    }

    private void buildTiles() {
        Context context = getContext();
        for (WorkspacePageTransition transition : WorkspacePageTransition.values()) {
            LinearLayout tile = new LinearLayout(context);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER_HORIZONTAL);
            tile.setPadding(dp(4), dp(4), dp(4), dp(8));

            TransitionPreviewView preview = new TransitionPreviewView(context);
            preview.setTransition(transition);
            LinearLayout.LayoutParams previewParams =
                    new LinearLayout.LayoutParams(dp(TILE_WIDTH_DP - 8), dp(PREVIEW_HEIGHT_DP));
            tile.addView(preview, previewParams);

            TextView label = new TextView(context);
            label.setText(labelFor(context, transition));
            label.setGravity(Gravity.CENTER);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            labelParams.topMargin = dp(8);
            tile.addView(label, labelParams);

            LinearLayout.LayoutParams tileParams = new LinearLayout.LayoutParams(
                    dp(TILE_WIDTH_DP), LinearLayout.LayoutParams.WRAP_CONTENT);
            tileParams.setMarginEnd(dp(8));
            tile.setOnClickListener(v -> select(transition));
            mOptions.addView(tile, tileParams);

            mTiles.add(new TileHolder(transition, tile, preview, label));
        }
    }

    private void select(WorkspacePageTransition transition) {
        if (!isEnabled()) {
            return;
        }
        LauncherPrefs.get(getContext()).put(WORKSPACE_PAGE_TRANSITION, transition.getKey());
        refreshState();
    }

    private void refreshState() {
        if (mTiles.isEmpty()) {
            return;
        }
        WorkspacePageTransition selected = WorkspacePageTransition.fromKey(
                LauncherPrefs.get(getContext()).get(WORKSPACE_PAGE_TRANSITION));
        int accent = resolveAccent(getContext());
        boolean enabled = isEnabled();
        for (TileHolder t : mTiles) {
            boolean isSelected = t.transition == selected;
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(TILE_CORNER_DP));
            if (isSelected) {
                bg.setStroke(dp(2), accent);
            }
            t.tile.setBackground(bg);
            t.tile.setAlpha(enabled ? 1f : 0.4f);
            t.label.setAlpha(isSelected ? 1f : 0.8f);
        }
        if (mOptions != null) {
            mOptions.setEnabled(enabled);
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getContext().getResources().getDisplayMetrics()));
    }

    private static int resolveAccent(Context context) {
        TypedValue tv = new TypedValue();
        if (context.getTheme().resolveAttribute(android.R.attr.colorAccent, tv, true)) {
            return tv.data;
        }
        return 0xFF78A0FF;
    }

    private static String labelFor(Context context, WorkspacePageTransition transition) {
        switch (transition) {
            case ROLL: return context.getString(R.string.ax_page_transition_roll);
            case CUBE: return context.getString(R.string.ax_page_transition_cube);
            case FLIP: return context.getString(R.string.ax_page_transition_flip);
            case CARD: return context.getString(R.string.ax_page_transition_card);
            case TILT: return context.getString(R.string.ax_page_transition_tilt);
            default: return context.getString(R.string.ax_page_transition_default);
        }
    }

    private static final class TileHolder {
        final WorkspacePageTransition transition;
        final LinearLayout tile;
        final TransitionPreviewView preview;
        final TextView label;

        TileHolder(WorkspacePageTransition transition, LinearLayout tile,
                TransitionPreviewView preview, TextView label) {
            this.transition = transition;
            this.tile = tile;
            this.preview = preview;
            this.label = label;
        }
    }
}
