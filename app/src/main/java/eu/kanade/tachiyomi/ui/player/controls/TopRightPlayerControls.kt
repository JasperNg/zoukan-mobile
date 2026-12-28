/*
 * Copyright 2024 Abdallah Mehiz
 * https://github.com/abdallahmehiz/mpvKt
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

package eu.kanade.tachiyomi.ui.player.controls

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.player.controls.components.AutoPlaySwitch
import eu.kanade.tachiyomi.ui.player.controls.components.ControlsButton
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun TopRightPlayerControls(
    // auto-play
    autoPlayEnabled: Boolean,
    onToggleAutoPlay: (Boolean) -> Unit,

    // subtitles
    onSubtitlesClick: () -> Unit,
    onSubtitlesLongClick: () -> Unit,

    // audio
    onAudioClick: () -> Unit,
    onAudioLongClick: () -> Unit,

    // video
    onQualityClick: () -> Unit,
    isEpisodeOnline: Boolean,
    showEpisodeList: Boolean,
    onEpisodesClick: () -> Unit,
    onSpeedClick: () -> Unit,
    playbackSpeed: Float,

    // more
    onMoreClick: () -> Unit,
    onMoreLongClick: () -> Unit,

    modifier: Modifier = Modifier,
) {
    Row(
        modifier.horizontalScroll(rememberScrollState(), reverseScrolling = true),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Absolute.SpaceEvenly,
    ) {
        if (showEpisodeList) {
            AutoPlaySwitch(
                isChecked = autoPlayEnabled,
                onToggleAutoPlay = onToggleAutoPlay,
                modifier = Modifier
                    .padding(vertical = MaterialTheme.padding.medium, horizontal = 4.dp)
                    .size(width = 48.dp, height = 24.dp),
            )
            ControlsButton(
                icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                onClick = onEpisodesClick,
                title = stringResource(AYMR.strings.episodes),
                horizontalSpacing = 10.dp,
            )
        }
        ControlsButton(
            text = stringResource(AYMR.strings.player_speed, playbackSpeed),
            onClick = onSpeedClick,
        )
        ControlsButton(
            icon = Icons.Default.Subtitles,
            title = stringResource(AYMR.strings.pref_player_subtitle),
            onClick = onSubtitlesClick,
            onLongClick = onSubtitlesLongClick,
            horizontalSpacing = 10.dp,
        )
        ControlsButton(
            icon = Icons.Default.Audiotrack,
            title = stringResource(AYMR.strings.pref_player_audio),
            onClick = onAudioClick,
            onLongClick = onAudioLongClick,
            horizontalSpacing = 10.dp,
        )
        if (isEpisodeOnline) {
            ControlsButton(
                icon = Icons.Default.HighQuality,
                title = stringResource(AYMR.strings.player_sheets_qualities_title),
                onClick = onQualityClick,
                onLongClick = onQualityClick,
                horizontalSpacing = 10.dp,
            )
        }
        ControlsButton(
            icon = Icons.Default.MoreVert,
            title = stringResource(AYMR.strings.label_player_settings),
            onClick = onMoreClick,
            onLongClick = onMoreLongClick,
            horizontalSpacing = 10.dp,
        )
    }
}
