package com.m3u.smartphone.ui.business.playlist.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.m3u.core.foundation.architecture.preferences.VodPlaylistViewMode
import com.m3u.i18n.R.string
import com.m3u.smartphone.ui.material.model.LocalSpacing

@Composable
internal fun PlaylistViewModeToggle(
    selectedMode: VodPlaylistViewMode,
    onSelectMode: (VodPlaylistViewMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    val groupDescription = stringResource(string.feat_playlist_view_mode_description)
    val postersLabel = stringResource(string.feat_playlist_view_mode_posters)
    val listLabel = stringResource(string.feat_playlist_view_mode_list)
    val postersDescription = stringResource(string.feat_playlist_view_mode_posters_description)
    val listDescription = stringResource(string.feat_playlist_view_mode_list_description)

    val options = VodPlaylistViewMode.entries

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = spacing.medium, vertical = spacing.extraSmall),
    ) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = groupDescription
                },
        ) {
            options.forEachIndexed { index, mode ->
                val selected = mode == selectedMode
                val label = when (mode) {
                    VodPlaylistViewMode.POSTERS -> postersLabel
                    VodPlaylistViewMode.LIST -> listLabel
                }
                val description = when (mode) {
                    VodPlaylistViewMode.POSTERS -> postersDescription
                    VodPlaylistViewMode.LIST -> listDescription
                }
                val icon = when (mode) {
                    VodPlaylistViewMode.POSTERS -> Icons.Rounded.GridView
                    VodPlaylistViewMode.LIST -> Icons.AutoMirrored.Rounded.ViewList
                }
                SegmentedButton(
                    selected = selected,
                    onClick = { onSelectMode(mode) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = options.size,
                    ),
                    icon = {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                        )
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .semantics {
                            contentDescription = description
                        },
                    label = {
                        Text(
                            text = label,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
    }
}
