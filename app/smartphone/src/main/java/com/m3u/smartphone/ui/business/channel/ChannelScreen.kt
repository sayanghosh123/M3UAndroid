package com.m3u.smartphone.ui.business.channel

import android.Manifest
import android.graphics.Rect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.alpha
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.takeOrElse
import androidx.compose.ui.util.fastRoundToInt
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.viewinterop.AndroidView
import androidx.mediarouter.app.MediaRouteButton
import androidx.mediarouter.media.MediaRouteSelector
import androidx.paging.compose.collectAsLazyPagingItems
import com.google.android.gms.cast.framework.CastButtonFactory
import com.google.accompanist.permissions.rememberPermissionState
import com.m3u.business.channel.ChannelViewModel
import com.m3u.business.channel.PlayerState
import com.m3u.core.foundation.architecture.preferences.PreferencesKeys
import com.m3u.core.foundation.architecture.preferences.preferenceOf
import com.m3u.core.foundation.util.basic.isNotEmpty
import com.m3u.core.foundation.util.basic.title
import com.m3u.data.database.model.AdjacentChannels
import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.Playlist
import com.m3u.data.service.MediaCommand
import com.m3u.i18n.R.string
import com.m3u.smartphone.ui.business.channel.components.DlnaDevicesBottomSheet
import com.m3u.smartphone.ui.business.channel.components.FormatsBottomSheet
import com.m3u.smartphone.ui.business.channel.components.Paddings
import com.m3u.smartphone.ui.business.channel.components.MaskGestureValuePanel
import com.m3u.smartphone.ui.business.channel.components.PlayerPanel
import com.m3u.smartphone.ui.business.channel.components.VerticalGestureArea
import com.m3u.smartphone.ui.common.helper.LocalHelper
import com.m3u.smartphone.ui.common.helper.OnPipModeChanged
import com.m3u.smartphone.ui.material.components.Player
import com.m3u.smartphone.ui.material.components.PullPanelLayout
import com.m3u.smartphone.ui.material.components.PullPanelLayoutDefaults
import com.m3u.smartphone.ui.material.components.isExpanded
import com.m3u.smartphone.ui.material.components.mask.MaskInterceptor
import com.m3u.smartphone.ui.material.components.mask.MaskState
import com.m3u.smartphone.ui.material.components.mask.rememberMaskState
import com.m3u.smartphone.ui.material.components.mask.toggle
import com.m3u.smartphone.ui.material.components.rememberPlayerState
import com.m3u.smartphone.ui.material.components.rememberPullPanelLayoutState
import com.m3u.smartphone.ui.material.ktx.checkPermissionOrRationale
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

@Composable
fun ChannelRoute(
    modifier: Modifier = Modifier,
    viewModel: ChannelViewModel = hiltViewModel(),
) {
    val googleCastViewModel: ChromecastViewModel = hiltViewModel()

    val helper = LocalHelper.current
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val windowInfo = LocalWindowInfo.current

    val isPanelEnabled by preferenceOf(PreferencesKeys.PLAYER_PANEL)
    val zappingMode by preferenceOf(PreferencesKeys.ZAPPING_MODE)

    val requestIgnoreBatteryOptimizations =
        rememberPermissionState(Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)

    val playerState: PlayerState by viewModel.playerState.collectAsStateWithLifecycle()
    val channel by viewModel.channel.collectAsStateWithLifecycle()
    val adjacentChannels by viewModel.adjacentChannels.collectAsStateWithLifecycle()
    val playlist by viewModel.playlist.collectAsStateWithLifecycle()
    val devices by viewModel.devices.collectAsStateWithLifecycle()
    val isDevicesVisible by viewModel.isDevicesVisible.collectAsStateWithLifecycle()
    val searching by viewModel.searching.collectAsStateWithLifecycle()
    val castState by googleCastViewModel.castState.collectAsStateWithLifecycle()

    val tracks by viewModel.tracks.collectAsStateWithLifecycle(emptyMap())
    val selectedFormats by viewModel.currentTracks.collectAsStateWithLifecycle(emptyMap())

    val volume by viewModel.volume.collectAsStateWithLifecycle()
    val isSeriesPlaylist by viewModel.isSeriesPlaylist.collectAsStateWithLifecycle(false)
    val isProgrammeSupported by viewModel.isProgrammeSupported.collectAsStateWithLifecycle(
        initialValue = false
    )
    val supportsDirectSharing = channel?.url?.let { url -> url != Channel.URL_DYNAMIC } == true

    val channels = viewModel.pagingChannels.collectAsLazyPagingItems()
    val programmes = viewModel.programmes.collectAsLazyPagingItems()
    val programmeRange by viewModel.programmeRange.collectAsStateWithLifecycle()

    val programmeReminderIds by viewModel.programmeReminderIds.collectAsStateWithLifecycle()

    var brightness by remember { mutableFloatStateOf(helper.brightness) }
    val isSupportBrightnessGesture by remember { derivedStateOf { brightness != -1f } }
    var speed by remember { mutableFloatStateOf(1f) }
    var isPipMode by remember { mutableStateOf(false) }
    var isAutoZappingMode by remember { mutableStateOf(true) }
    var choosing by remember { mutableStateOf(false) }
    var openGoogleCastDialog by remember { mutableStateOf<(() -> Unit)?>(null) }

    val brightnessGesture by preferenceOf(PreferencesKeys.BRIGHTNESS_GESTURE)
    val volumeGesture by preferenceOf(PreferencesKeys.VOLUME_GESTURE)

    val brightnessGestureEnabled by remember { derivedStateOf { isSupportBrightnessGesture && brightnessGesture } }
    val volumeGestureEnabled by remember { derivedStateOf { volumeGesture } }

    val useVertical = PullPanelLayoutDefaults.UseVertical

    val maskState = rememberMaskState()
    val pullPanelLayoutState = rememberPullPanelLayoutState()

    val isPanelExpanded = pullPanelLayoutState.isExpanded
    val fraction = pullPanelLayoutState.fraction

    val createRecordFileLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            viewModel.recordVideo(uri)
        }

    DisposableEffect(helper) {
        helper.onPipModeChanged = OnPipModeChanged { info ->
            isPipMode = info.isInPictureInPictureMode
            if (!isPipMode) {
                maskState.wake()
                isAutoZappingMode = false
            }
        }
        onDispose {
            helper.onPipModeChanged = null
        }
    }

    LifecycleResumeEffect(Unit) {
        helper.isSystemBarUseDarkMode = true
        onPauseOrDispose {
            viewModel.closeDlnaDevices()
        }
    }

    LaunchedEffect(zappingMode, playerState.videoSize) {
        val videoSize = playerState.videoSize
        if (isAutoZappingMode && zappingMode && !isPipMode) {
            maskState.sleep()
            val rect = if (videoSize.isNotEmpty) videoSize
            else Rect(0, 0, 1920, 1080)
            helper.enterPipMode(rect)
        }
    }

    val isBarVisible by remember {
        derivedStateOf {
            if (pullPanelLayoutState.isExpanded) true
            else maskState.visible
        }
    }

    LaunchedEffect(Unit) {
        if (isSupportBrightnessGesture) {
            snapshotFlow { brightness }
                .drop(1)
                .onEach { helper.brightness = it }
                .launchIn(this)
        }

        snapshotFlow { isBarVisible }
            .onEach { isBarVisible ->
                helper.statusBarVisibility = isBarVisible
                helper.navigationBarVisibility = isBarVisible
            }
            .launchIn(this)

        snapshotFlow { maskState.visible }
            .onEach { viewModel.onMaskStateChanged(it) }
            .launchIn(this)

        snapshotFlow { pullPanelLayoutState.fraction }
            .drop(1)
            .onEach { maskState.sleep() }
            .launchIn(this)
    }

    if (brightnessGestureEnabled) {
        DisposableEffect(Unit) {
            val prev = helper.brightness
            onDispose {
                helper.brightness = prev
            }
        }
    }

    LaunchedEffect(isPipMode) {
        val interceptor: MaskInterceptor? = if (isPipMode) { _ -> false } else null
        maskState.intercept(interceptor)
    }

    var currentPaddings: Paddings by remember { mutableStateOf(Paddings()) }
    val onPaddingsChanged = { paddings: Paddings -> currentPaddings = paddings }
    val topPadding by animateDpAsState(
        currentPaddings.top.takeOrElse { 0.dp }.takeIf { isPanelExpanded } ?: 0.dp
    )
    val bottomPadding by animateDpAsState(
        currentPaddings.bottom.takeOrElse { 0.dp }.takeIf { isPanelExpanded } ?: 0.dp
    )

    val aspectRatio = with(density) {
        val source = playerState.videoSize
        val scaledSourceWidth = source.width()
        val scaledSourceHeight = source.height()
        val sourceAspectRatio = (scaledSourceWidth * 1f / scaledSourceHeight)
        if (sourceAspectRatio.isNaN()) {
            PullPanelLayoutDefaults.AspectRatio
        } else {
            val destWidth = windowInfo.containerSize.width.toDp()
            val destHeight = destWidth / sourceAspectRatio
            (destWidth * 1f / (destHeight + topPadding + bottomPadding))
        }
    }
    val onAlignment = { size: IntSize, space: IntSize ->
        val centerX = (space.width - size.width).toFloat() / 2f
        val centerY = (space.height - size.height).toFloat() / 2f
        val x = centerX
        val y = centerY - (centerY - with(density) { topPadding.toPx() }) * fraction
        IntOffset(x.fastRoundToInt(), y.fastRoundToInt())
    }

    PullPanelLayout(
        state = pullPanelLayoutState,
        enabled = isPanelEnabled,
        aspectRatio = aspectRatio,
        useVertical = useVertical,
        panel = {
            PlayerPanel(
                title = channel?.title.orEmpty(),
                playlistTitle = playlist?.title.orEmpty(),
                channelId = channel?.id ?: -1,
                isPanelExpanded = isPanelExpanded,
                isChannelsSupported = !isSeriesPlaylist,
                isProgrammeSupported = isProgrammeSupported,
                useVertical = useVertical,
                channels = channels,
                programmes = programmes,
                programmeRange = programmeRange,
                programmeReminderIds = programmeReminderIds,
                onRemindProgramme = {
                    requestIgnoreBatteryOptimizations.checkPermissionOrRationale {
                        viewModel.onRemindProgramme(it)
                    }
                },
                onCancelRemindProgramme = viewModel::onCancelRemindProgramme,
                onRequestClosed = { pullPanelLayoutState.collapse() }
            )
        },
        content = {
            ChannelPlayer(
                isSeriesPlaylist = isSeriesPlaylist,
                openDlnaDevices = {
                    viewModel.openDlnaDevices()
                    pullPanelLayoutState.collapse()
                },
                openInExternalPlayer = {
                    val activeChannel = channel ?: return@ChannelPlayer
                    pullPanelLayoutState.collapse()
                    coroutineScope.launch {
                        helper.openInExternalPlayer(MediaCommand.Common(activeChannel.id))
                    }
                },
                openChooseFormat = {
                    choosing = true
                    pullPanelLayoutState.collapse()
                },
                openOrClosePanel = {
                    if (isPanelExpanded) {
                        pullPanelLayoutState.collapse()
                    } else {
                        pullPanelLayoutState.expand()
                    }
                },
                onFavorite = viewModel::onFavorite,
                maskState = maskState,
                playerState = playerState,
                playlist = playlist,
                adjacentChannels = adjacentChannels,
                channel = channel,
                supportsDirectSharing = supportsDirectSharing,
                hasTrack = tracks.isNotEmpty(),
                isPanelExpanded = isPanelExpanded,
                brightness = brightness,
                onBrightness = { brightness = it },
                volume = volume,
                onVolume = viewModel::onVolume,
                brightnessGestureEnabled = brightnessGestureEnabled,
                volumeGestureEnabled = volumeGestureEnabled,
                speed = speed,
                onSpeedUpdated = {
                    viewModel.onSpeedUpdated(it)
                    speed = it
                },
                cwPosition = viewModel.cwPosition,
                onResetPlayback = viewModel::onResetPlayback,
                onPreviousChannelClick = viewModel::getPreviousChannel,
                onNextChannelClick = viewModel::getNextChannel,
                onEnterPipMode = {
                    helper.enterPipMode(playerState.videoSize)
                    maskState.unlockAll()
                    pullPanelLayoutState.collapse()
                },
                onPaddingsChanged = onPaddingsChanged,
                onAlignment = onAlignment
            )
        },
        modifier = modifier
    )

    if (castState.isAvailable) {
        GoogleCastRoutePickerBridge(
            onReady = { openGoogleCastDialog = it },
            onRelease = { openGoogleCastDialog = null },
            modifier = Modifier
                .size(1.dp)
                .alpha(0f)
        )
    }

    DlnaDevicesBottomSheet(
        maskState = maskState,
        searching = searching,
        isDevicesVisible = isDevicesVisible && supportsDirectSharing,
        devices = devices,
        isGoogleCastAvailable = castState.isAvailable,
        connectedGoogleCastDeviceName = castState.deviceName.takeIf { castState.isConnected },
        connectDlnaDevice = { viewModel.connectDlnaDevice(it) },
        openGoogleCastDevices = {
            val launcher = openGoogleCastDialog ?: return@DlnaDevicesBottomSheet
            viewModel.closeDlnaDevices()
            googleCastViewModel.openGoogleCastDevices(launcher)
        },
        openInExternalPlayer = {
            val activeChannel = channel ?: return@DlnaDevicesBottomSheet
            viewModel.closeDlnaDevices()
            coroutineScope.launch {
                helper.openInExternalPlayer(MediaCommand.Common(activeChannel.id))
            }
        },
        onDismiss = { viewModel.closeDlnaDevices() }
    )

    FormatsBottomSheet(
        visible = choosing,
        tracks = tracks,
        selectedTracks = selectedFormats,
        maskState = maskState,
        onDismiss = { choosing = false },
        onChooseTrack = { track ->
            viewModel.chooseTrack(track)
        },
        onClearTrack = { type ->
            viewModel.clearTrack(type)
        }
    )
}

@Composable
private fun GoogleCastRoutePickerBridge(
    onReady: (() -> Unit) -> Unit,
    onRelease: () -> Unit,
    modifier: Modifier = Modifier
) {
    AndroidView(
        factory = { context ->
            MediaRouteButton(context).apply {
                CastButtonFactory.setUpMediaRouteButton(context.applicationContext, this)
                onReady { performClick() }
            }
        },
        onRelease = { button ->
            button.routeSelector = MediaRouteSelector.EMPTY
            onRelease()
        },
        modifier = modifier
    )
}

@Composable
private fun ChannelPlayer(
    maskState: MaskState,
    playerState: PlayerState,
    playlist: Playlist?,
    channel: Channel?,
    supportsDirectSharing: Boolean,
    adjacentChannels: AdjacentChannels?,
    isSeriesPlaylist: Boolean,
    hasTrack: Boolean,
    isPanelExpanded: Boolean,
    brightness: Float,
    volume: Float,
    brightnessGestureEnabled: Boolean,
    volumeGestureEnabled: Boolean,
    speed: Float,
    cwPosition: Long,
    onResetPlayback: () -> Unit,
    onFavorite: () -> Unit,
    openDlnaDevices: () -> Unit,
    openInExternalPlayer: () -> Unit,
    openChooseFormat: () -> Unit,
    openOrClosePanel: () -> Unit,
    onVolume: (Float) -> Unit,
    onBrightness: (Float) -> Unit,
    onPreviousChannelClick: () -> Unit,
    onNextChannelClick: () -> Unit,
    onEnterPipMode: () -> Unit,
    onSpeedUpdated: (Float) -> Unit,
    onPaddingsChanged: (Paddings) -> Unit,
    onAlignment: (size: IntSize, space: IntSize) -> IntOffset,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val windowInfo = LocalWindowInfo.current

    val title = channel?.title ?: "--"
    val cover = channel?.cover.orEmpty()
    val playlistTitle = playlist?.title ?: "--"
    val favourite = channel?.favourite ?: false
    var gesture: MaskGesture? by remember { mutableStateOf(null) }
    val currentBrightness by rememberUpdatedState(brightness)
    val currentVolume by rememberUpdatedState(volume)
    val currentSpeed by rememberUpdatedState(speed)

    val clipMode by preferenceOf(PreferencesKeys.CLIP_MODE)

    val useVertical = with(windowInfo.containerSize) { width < height }

    LaunchedEffect(cwPosition) {
        if (cwPosition != -1L) {
            maskState.wake(6.seconds)
        }
    }
    Box(modifier) {
        val state = rememberPlayerState(
            player = playerState.player,
            clipMode = clipMode
        )
        Player(
            state = state,
            modifier = Modifier
                .fillMaxWidth()
                .align { size: IntSize, space: IntSize, _ ->
                    onAlignment(size, space)
                }
        )
        VerticalGestureArea(
            percent = currentBrightness,
            time = 0.65f,
            onDragStart = {
                gesture = MaskGesture.BRIGHTNESS
                maskState.sleep()
            },
            onDragEnd = { gesture = null },
            onDrag = onBrightness,
            onClick = maskState::toggle,
            modifier = Modifier
                .fillMaxHeight(0.7f)
                .fillMaxWidth(0.18f)
                .align(Alignment.CenterStart),
            enabled = brightnessGestureEnabled
        )

        VerticalGestureArea(
            percent = currentVolume,
            time = 0.35f,
            onDragStart = {
                gesture = MaskGesture.VOLUME
                maskState.sleep()
            },
            onDragEnd = { gesture = null },
            onDrag = onVolume,
            onClick = maskState::toggle,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight(0.7f)
                .fillMaxWidth(0.18f),
            enabled = volumeGestureEnabled
        )

        ChannelMask(
            adjacentChannels = adjacentChannels,
            title = title,
            playlistTitle = playlistTitle,
            playerState = playerState,
            volume = volume,
            brightness = brightness,
            maskState = maskState,
            favourite = favourite,
            isSeriesPlaylist = isSeriesPlaylist,
            supportsDirectSharing = supportsDirectSharing,
            useVertical = useVertical,
            hasTrack = hasTrack,
            cwPosition = cwPosition,
            onResetPlayback = onResetPlayback,
            isPanelExpanded = isPanelExpanded,
            onFavorite = onFavorite,
            openDlnaDevices = openDlnaDevices,
            openInExternalPlayer = openInExternalPlayer,
            openChooseFormat = openChooseFormat,
            openOrClosePanel = openOrClosePanel,
            onVolume = onVolume,
            onEnterPipMode = onEnterPipMode,
            onPreviousChannelClick = onPreviousChannelClick,
            onNextChannelClick = onNextChannelClick,
            onSpeedUpdated = onSpeedUpdated,
            onSpeedStart = { gesture = MaskGesture.SPEED },
            onSpeedEnd = { gesture = null },
            gesture = gesture,
            onPaddingsChanged = onPaddingsChanged
        )

        if (gesture != null) {
            MaskGestureValuePanel(
                value = when (gesture) {
                    MaskGesture.BRIGHTNESS -> "${currentBrightness.times(100).toInt()}%"
                    MaskGesture.VOLUME -> "${currentVolume.times(100).toInt()}"
                    MaskGesture.SPEED -> "${"%.1f".format(currentSpeed)}x"
                    else -> ""
                },
                icon = when (gesture) {
                    MaskGesture.BRIGHTNESS -> when {
                        brightness < 0.5f -> Icons.Rounded.DarkMode
                        else -> Icons.Rounded.LightMode
                    }

                    MaskGesture.VOLUME -> when {
                        volume == 0f -> Icons.AutoMirrored.Rounded.VolumeOff
                        volume < 0.5f -> Icons.AutoMirrored.Rounded.VolumeDown
                        else -> Icons.AutoMirrored.Rounded.VolumeUp
                    }

                    else -> Icons.Rounded.Speed
                },
                modifier = Modifier.align(Alignment.Center)
            )
        }

        LaunchedEffect(playerState.playerError) {
            if (playerState.playerError != null) {
                maskState.wake()
            }
        }
    }
}
