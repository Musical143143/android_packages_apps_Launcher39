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
package com.android.launcher3.settings.compose

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.android.axion.compose.preferences.ListPreference
import com.android.axion.compose.preferences.PreferenceGroup
import com.android.launcher3.LauncherPrefsExt
import com.android.launcher3.R

@Composable
internal fun PageTransitionScreen() {
    PreferenceGroup(title = stringResource(R.string.ax_page_transition_title)) {
        item {
            BooleanPreference(
                item = LauncherPrefsExt.WORKSPACE_PAGE_TRANSITION_ENABLED,
                titleRes = R.string.ax_page_transition_enable_title,
                summaryOnRes = R.string.ax_page_transition_enable_summary_on,
                summaryOffRes = R.string.ax_page_transition_enable_summary_off,
            )
        }
        item {
            PageTransitionStyleItem()
        }
    }
}

@Composable
private fun PageTransitionStyleItem() {
    val preference = rememberLauncherPreference(LauncherPrefsExt.WORKSPACE_PAGE_TRANSITION)
    ListPreference(
        title = stringResource(R.string.ax_page_transition_title),
        options = listOf(
            "default" to stringResource(R.string.ax_page_transition_default),
            "roll" to stringResource(R.string.ax_page_transition_roll),
            "cube" to stringResource(R.string.ax_page_transition_cube),
            "flip" to stringResource(R.string.ax_page_transition_flip),
            "card" to stringResource(R.string.ax_page_transition_card),
            "tilt" to stringResource(R.string.ax_page_transition_tilt),
            "zoom" to stringResource(R.string.ax_page_transition_zoom),
            "fold" to stringResource(R.string.ax_page_transition_fold),
            "spin" to stringResource(R.string.ax_page_transition_spin),
            "stack" to stringResource(R.string.ax_page_transition_stack),
            "parallax" to stringResource(R.string.ax_page_transition_parallax),
        ),
        value = preference.value,
        onValueChange = { preference.onChange(it) },
    )
}

@Composable
internal fun DynamicIslandScreen() {
    val context = LocalContext.current
    PreferenceGroup(title = stringResource(R.string.dynamic_island_settings_title)) {
        item {
            BooleanPreference(
                item = LauncherPrefsExt.DYNAMIC_ISLAND_ENABLED,
                titleRes = R.string.dynamic_island_enable_title,
                summaryOnRes = R.string.dynamic_island_enable_summary_on,
                summaryOffRes = R.string.dynamic_island_enable_summary_off,
            )
        }
        item {
            CategoryPreference(
                titleRes = R.string.dynamic_island_access_title,
                summaryRes = R.string.dynamic_island_access_summary,
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                },
            )
        }
        item {
            CategoryPreference(
                titleRes = R.string.dynamic_island_phone_access_title,
                summaryRes = R.string.dynamic_island_phone_access_summary,
                onClick = {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + context.packageName),
                        ),
                    )
                },
            )
        }
        item {
            IntSliderPreference(
                item = LauncherPrefsExt.DYNAMIC_ISLAND_OFFSET_X,
                titleRes = R.string.dynamic_island_offset_x_title,
                min = 0,
                max = 400,
                defaultValue = 200,
                valueLabel = { "${it - 200} dp" },
            )
        }
        item {
            IntSliderPreference(
                item = LauncherPrefsExt.DYNAMIC_ISLAND_OFFSET_Y,
                titleRes = R.string.dynamic_island_offset_y_title,
                min = 0,
                max = 180,
                defaultValue = 60,
                valueLabel = { "${it - 60} dp" },
            )
        }
    }
}
