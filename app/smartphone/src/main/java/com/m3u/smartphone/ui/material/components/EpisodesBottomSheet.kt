package com.m3u.smartphone.ui.material.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.m3u.core.foundation.components.AbsoluteSmoothCornerShape
import com.m3u.core.foundation.components.CircularProgressIndicator
import com.m3u.core.foundation.wrapper.Resource
import com.m3u.data.database.model.Channel
import com.m3u.data.parser.xtream.XtreamEpisodeInfo
import com.m3u.i18n.R.string
import com.m3u.smartphone.ui.material.model.LocalSpacing

@Composable
fun EpisodesBottomSheet(
    series: Channel?,
    episodes: Resource<List<XtreamEpisodeInfo>>,
    onRefresh: () -> Unit,
    onEpisodeClick: (XtreamEpisodeInfo) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = LocalSpacing.current
    val sheetState = rememberModalBottomSheetState()
    val listState = rememberLazyListState()
    val currentOnRefresh by rememberUpdatedState(onRefresh)

    val visible = series != null
    val loading = episodes == Resource.Loading

    val seasonGroups = remember(episodes) {
        when (episodes) {
            is Resource.Success -> groupEpisodesBySeason(episodes.data)
            else -> emptyList()
        }
    }
    var selectedSeasonKey by remember(series?.id) { mutableStateOf<String?>(null) }
    val activeSeasonKey = remember(seasonGroups, selectedSeasonKey) {
        resolveSelectedSeasonKey(seasonGroups, selectedSeasonKey)
    }
    val displayedEpisodes = remember(episodes, seasonGroups, activeSeasonKey) {
        when (episodes) {
            is Resource.Success -> {
                if (seasonGroups.size >= 2) {
                    seasonGroups.firstOrNull { it.key == activeSeasonKey }?.episodes
                        ?: episodes.data
                } else {
                    episodes.data
                }
            }

            else -> emptyList()
        }
    }

    LaunchedEffect(series) { currentOnRefresh() }

    LaunchedEffect(episodes is Resource.Success) {
        if (loading) sheetState.partialExpand()
        else sheetState.expand()
    }

    LaunchedEffect(series?.id, activeSeasonKey) {
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
            listState.scrollToItem(0)
        }
    }

    BottomSheet(
        sheetState = sheetState,
        visible = visible,
        blurBody = true,
        header = {
            series?.let {
                Text(
                    text = it.title,
                    style = MaterialTheme.typography.titleLarge
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                when (episodes) {
                    Resource.Loading -> {
                        CircularProgressIndicator()
                    }

                    else -> {
                        IconButton(
                            onClick = onRefresh
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(string.ui_action_refresh),
                            )
                        }
                    }
                }
            }
        },
        body = {
            HorizontalDivider()
            if (seasonGroups.size >= 2) {
                val seasonFilterDescription = stringResource(string.ui_episodes_season_filter_description)
                LazyRow(
                    contentPadding = PaddingValues(
                        horizontal = spacing.medium,
                        vertical = spacing.small,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(spacing.small),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            contentDescription = seasonFilterDescription
                        }
                ) {
                    items(
                        items = seasonGroups,
                        key = { it.key },
                    ) { group ->
                        val label = episodeSeasonLabelText(group.label)
                        FilterChip(
                            selected = group.key == activeSeasonKey,
                            onClick = { selectedSeasonKey = group.key },
                            label = {
                                Text(
                                    text = label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }
            when (episodes) {
                is Resource.Failure -> {
                    Text(
                        text = episodes.message.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    )
                }

                else -> {}
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(spacing.small)
            ) {
                if (loading) {
                    stickyHeader {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                item { Spacer(modifier = Modifier.height(spacing.small)) }
                if (episodes is Resource.Success) {
                    items(displayedEpisodes) { episode ->
                        XtreamEpisodeItem(
                            episode = episode,
                            onClick = { onEpisodeClick(episode) },
                            modifier = Modifier.padding(horizontal = spacing.medium)
                        )
                    }
                }
            }
        },
        onDismissRequest = onDismissRequest,
        modifier = modifier
    )
}

@Composable
private fun episodeSeasonLabelText(label: EpisodeSeasonLabel): String = when (label) {
    is EpisodeSeasonLabel.Numbered -> stringResource(string.ui_episodes_season_number, label.seasonNumber)
    EpisodeSeasonLabel.Specials -> stringResource(string.ui_episodes_season_specials)
    is EpisodeSeasonLabel.Custom -> label.label
    EpisodeSeasonLabel.Other -> stringResource(string.ui_episodes_season_other)
}

@Composable
private fun XtreamEpisodeItem(
    episode: XtreamEpisodeInfo,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = LocalSpacing.current
    OutlinedCard(
        shape = AbsoluteSmoothCornerShape(spacing.medium, 65),
        modifier = modifier
    ) {
        ListItem(
            trailingContent = {
                Box(
                    modifier = Modifier
                        .clip(AbsoluteSmoothCornerShape(spacing.medium, 65))
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        color = MaterialTheme.colorScheme.onPrimary,
                        text = episode.episodeNum.toString(),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            start = spacing.small,
                            end = spacing.small,
                            bottom = 2.dp,
                        ),
                        softWrap = false,
                        textAlign = TextAlign.Center
                    )
                }
            },
            headlineContent = {
                Text(
                    text = episode.title.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            modifier = Modifier.clickable { onClick() }
        )
    }
}