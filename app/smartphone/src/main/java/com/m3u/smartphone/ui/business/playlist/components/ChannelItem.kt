package com.m3u.smartphone.ui.business.playlist.components

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.m3u.core.foundation.architecture.preferences.PreferencesKeys
import com.m3u.core.foundation.architecture.preferences.VodPlaylistViewMode
import com.m3u.core.foundation.architecture.preferences.preferenceOf
import com.m3u.core.foundation.components.CircularProgressIndicator
import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.Programme
import com.m3u.i18n.R.string
import com.m3u.smartphone.TimeUtils.formatEOrSh
import com.m3u.smartphone.ui.LanguageBadgeDisplay
import com.m3u.core.foundation.ui.composableOf
import com.m3u.smartphone.ui.material.model.LocalSpacing
import com.m3u.core.foundation.components.AbsoluteSmoothCornerShape
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@Composable
internal fun ChannelItem(
    channel: Channel,
    recently: Boolean,
    zapping: Boolean,
    cover: Any?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    programme: Programme?,
    modifier: Modifier = Modifier,
    isVodOrSeriesPlaylist: Boolean = true,
    viewMode: VodPlaylistViewMode = VodPlaylistViewMode.POSTERS,
    languageBadge: LanguageBadgeDisplay? = null,
) {
    val context = LocalContext.current
    val spacing = LocalSpacing.current

    val favourite = channel.favourite

    val recentlyString = stringResource(string.ui_sort_recently)
    val neverPlayedString = stringResource(string.ui_sort_never_played)
    val favouriteDescription = stringResource(string.ui_title_favourite)

    val noPictureMode by preferenceOf(PreferencesKeys.NO_PICTURE_MODE)
    val presentation = resolveChannelItemPresentation(
        isVodOrSeriesPlaylist = isVodOrSeriesPlaylist,
        viewMode = viewMode,
        noPictureMode = noPictureMode,
    )

    val star = remember(favourite, favouriteDescription) {
        movableContentOf {
            Crossfade(
                targetState = favourite,
                label = "channel-item-favourite"
            ) { favourite ->
                if (favourite) {
                    Icon(
                        imageVector = Icons.Rounded.Star,
                        contentDescription = favouriteDescription,
                        tint = Color(0xffffcd3c)
                    )
                }
            }
        }
    }

    val recentlyText = if (recently) {
        remember(channel.seen, recentlyString, neverPlayedString) {
            val now = Clock.System.now()
            val instant = Instant.fromEpochMilliseconds(channel.seen)
            val duration = now - instant
            duration.toComponents { days, hours, minutes, seconds, _ ->
                when {
                    channel.seen == 0L -> neverPlayedString
                    days > 0 -> days.days.toString()
                    hours > 0 -> hours.hours.toString()
                    minutes > 0 -> minutes.minutes.toString()
                    seconds > 0 -> seconds.seconds.toString()
                    else -> recentlyString
                }
            }
        }
    } else {
        null
    }

    OutlinedCard(
        modifier = Modifier.semantics(mergeDescendants = true) { },
        border = CardDefaults.outlinedCardBorder(zapping),
        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
        shape = AbsoluteSmoothCornerShape(spacing.medium, 65)
    ) {
        when (presentation) {
            ChannelItemPresentation.POSTER -> {
                Box(
                    modifier = Modifier
                        .combinedClickable(
                            onClick = onClick,
                            onLongClick = onLongClick
                        )
                        .then(modifier)
                ) {
                    SubcomposeAsyncImage(
                        model = remember(cover) {
                            ImageRequest.Builder(context)
                                .data(cover)
                                .size(Size.ORIGINAL)
                                .build()
                        },
                        contentDescription = channel.title,
                        contentScale = ContentScale.FillWidth,
                        loading = {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                            ) {
                                CircularProgressIndicator()
                            }
                        },
                        error = {
                            Column(
                                verticalArrangement = Arrangement.SpaceAround,
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(3 / 4f)
                                    .padding(spacing.medium)
                            ) {
                                Text(
                                    text = channel.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    imageVector = Icons.Rounded.BrokenImage,
                                    contentDescription = null
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (languageBadge != null) {
                        LanguageBadgeChip(
                            badge = languageBadge,
                            modifier = Modifier
                                .padding(spacing.small)
                                .align(Alignment.TopStart),
                        )
                    }
                    if (favourite) {
                        Box(
                            modifier = Modifier
                                .padding(spacing.small)
                                .align(Alignment.BottomEnd)
                        ) { star() }
                    }
                }
            }

            ChannelItemPresentation.DESCRIPTIVE_LIST -> {
                val programmeText = programme?.readText()?.text
                val supportingText = resolveDescriptiveListSupportingText(
                    category = channel.category,
                    recentlyText = recentlyText,
                    programmeText = programmeText,
                )
                val showThumbnail = shouldShowDescriptiveListThumbnail(
                    noPictureMode = noPictureMode,
                    cover = cover,
                )
                ListItem(
                    headlineContent = {
                        Text(
                            text = channel.title.trim(),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    },
                    leadingContent = composableOf(showThumbnail) {
                        AsyncImage(
                            model = cover,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(width = 48.dp, height = 68.dp)
                                .clip(AbsoluteSmoothCornerShape(spacing.small, 65))
                        )
                    },
                    supportingContent = composableOf(supportingText != null || languageBadge != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (supportingText != null) {
                                Text(
                                    text = supportingText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalContentColor.current.copy(0.68f),
                                )
                            }
                            if (languageBadge != null) {
                                LanguageBadgeChip(badge = languageBadge)
                            }
                        }
                    },
                    trailingContent = star,
                    colors = ListItemDefaults.colors(Color.Transparent),
                    modifier = Modifier
                        .combinedClickable(
                            onClick = onClick,
                            onLongClick = onLongClick
                        )
                        .then(modifier)
                )
            }

            ChannelItemPresentation.STANDARD_ROW -> {
                ListItem(
                    headlineContent = {
                        Text(
                            text = channel.title.trim(),
                            style = MaterialTheme.typography.titleSmall,
                            overflow = TextOverflow.Ellipsis,
                            maxLines = 1,
                            fontWeight = FontWeight.Bold,
                        )
                    },
                    leadingContent = composableOf(!noPictureMode) {
                        AsyncImage(
                            model = cover,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(56.dp)
                        )
                    },
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            when {
                                recentlyText != null -> {
                                    Text(
                                        text = recentlyText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = LocalContentColor.current.copy(0.56f)
                                    )
                                }

                                programme != null -> {
                                    Text(
                                        text = programme.readText(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = LocalContentColor.current.copy(0.56f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (languageBadge != null) {
                                LanguageBadgeChip(badge = languageBadge)
                            }
                        }
                    },
                    trailingContent = star,
                    colors = ListItemDefaults.colors(Color.Transparent),
                    modifier = Modifier
                        .combinedClickable(
                            onClick = onClick,
                            onLongClick = onLongClick
                        )
                        .then(modifier)
                )
            }
        }
    }
}

@Composable
private fun LanguageBadgeChip(
    badge: LanguageBadgeDisplay,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (badge.verified) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = if (badge.verified) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = AbsoluteSmoothCornerShape(6.dp, 65),
        modifier = modifier,
    ) {
        Text(
            text = badge.label,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
internal fun Programme.readText(
    timeColor: Color = MaterialTheme.colorScheme.secondary
): AnnotatedString = buildAnnotatedString {
    val clockMode by preferenceOf(PreferencesKeys.CLOCK_MODE)
    val formatLocale = LocalConfiguration.current.locales[0]

    val start = Instant.fromEpochMilliseconds(start)
        .toLocalDateTime(TimeZone.currentSystemDefault())
        .formatEOrSh(clockMode, locale = formatLocale)
    withStyle(
        SpanStyle(color = timeColor, fontWeight = FontWeight.SemiBold)
    ) {
        append("[$start] ")
    }
    append(title)
}
