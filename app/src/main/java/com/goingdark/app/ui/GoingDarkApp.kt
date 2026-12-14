package com.goingdark.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.goingdark.app.BuildConfig
import com.goingdark.app.MainActivity
import com.goingdark.app.data.PersistedState
import com.goingdark.app.domain.ActualState
import com.goingdark.app.domain.OfflineDuration
import com.goingdark.app.domain.OpResult
import com.goingdark.app.domain.StatusKind
import com.goingdark.app.domain.UpdateUiState
import com.goingdark.app.domain.deriveStatus
import com.goingdark.app.domain.formatClockTime
import com.goingdark.app.domain.formatRemainingDuration
import com.goingdark.app.domain.partialExplanation
import com.goingdark.app.ui.theme.LocalMono
import com.goingdark.app.ui.theme.MonochromeTheme
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.max
import kotlinx.coroutines.delay

private const val SCREEN_SETUP = "setup"
private const val SCREEN_HOME = "home"
private const val SCREEN_DEBUG = "debug"

@Composable
fun GoingDarkApp(viewModel: GoingDarkViewModel) {
    val persisted by viewModel.persisted.collectAsState()
    val shizuku by viewModel.shizuku.collectAsState()
    val reading by viewModel.actual.collectAsState()
    val actual = reading?.withExpectedSims(persisted.snapshot?.radio?.keys.orEmpty())
    val busy by viewModel.busy.collectAsState()
    val busyStep by viewModel.busyStep.collectAsState()
    val lastResult by viewModel.lastResult.collectAsState()
    val notificationBlocked by viewModel.notificationBlocked.collectAsState()
    val updateState by viewModel.updateState.collectAsState()
    val canInstallPackages by viewModel.canInstallPackages.collectAsState()
    val manualUpdateMessage by viewModel.manualUpdateMessage.collectAsState()

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> viewModel.onNotificationPermissionResult(granted) }

    // "Go Online" action on the fixed offline notice lands here, and
    // first-time Quick Settings tile taps can open the Go Offline sheet.
    val activity = LocalActivity.current as? MainActivity
    var openConfirmFromTile by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(activity?.goOnlineRequested) {
        if (activity?.goOnlineRequested == true) {
            viewModel.goOnline()
            activity.goOnlineRequested = false
        }
    }
    LaunchedEffect(activity?.promptOfflineRequested) {
        if (activity?.promptOfflineRequested == true) {
            openConfirmFromTile = true
            activity.promptOfflineRequested = false
        }
    }

    // Stronger haptic when a change is confirmed.
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(lastResult) {
        if (lastResult?.success == true) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    var screen by rememberSaveable { mutableStateOf(SCREEN_SETUP) }
    LaunchedEffect(shizuku.ready, screen) {
        if (screen != SCREEN_DEBUG) screen = if (shizuku.ready) SCREEN_HOME else SCREEN_SETUP
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshShizuku()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = screen == SCREEN_DEBUG) {
        screen = if (shizuku.ready) SCREEN_HOME else SCREEN_SETUP
    }

    val status = deriveStatus(actual)
    val themeOffline = status == StatusKind.OFFLINE
    val reducedMotion = rememberReducedMotion()

    // Freeze the current thumb position for the duration of each reveal.
    val reveal = remember { Animatable(1f) }
    var revealActive by remember { mutableStateOf(false) }
    var revealCenter by remember { mutableStateOf(Offset.Zero) }
    var hasInitialReading by remember { mutableStateOf(actual != null) }
    var previousTheme by remember { mutableStateOf(themeOffline) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var switchThumbCenter by remember { mutableStateOf<Offset?>(null) }

    LaunchedEffect(actual != null, themeOffline, screen) {
        if (!hasInitialReading) {
            previousTheme = themeOffline
            if (actual != null) hasInitialReading = true
            return@LaunchedEffect
        }
        if (previousTheme == themeOffline) return@LaunchedEffect
        revealCenter = (if (screen == SCREEN_HOME) switchThumbCenter else null)
            ?: Offset(canvasSize.width / 2f, canvasSize.height / 2f)
        if (reducedMotion) {
            previousTheme = themeOffline
            return@LaunchedEffect
        }
        reveal.snapTo(0f)
        revealActive = true
        // Record the transition immediately so an interrupted animation
        // can never leave the screen clipped to a half-grown circle.
        previousTheme = themeOffline
        try {
            reveal.animateTo(1f, tween(600, easing = SpecEasing))
        } finally {
            revealActive = false
        }
    }

    val revealPending = hasInitialReading && !reducedMotion && previousTheme != themeOffline
    val showRevealMask = revealActive || revealPending

    MonochromeTheme(offline = themeOffline, reducedMotion = reducedMotion) {
        val palette = LocalMono.current
        SystemBarAppearance(lightIcons = themeOffline)

        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { canvasSize = it }
                .graphicsLayer {
                    compositingStrategy = if (showRevealMask) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                }
                .drawWithContent {
                    drawContent()
                    val progress = if (revealPending) 0f else reveal.value
                    if (showRevealMask && progress < 1f) {
                        val centre = if (revealPending) {
                            (if (screen == SCREEN_HOME) switchThumbCenter else null)
                                ?: Offset(size.width / 2f, size.height / 2f)
                        } else {
                            revealCenter
                        }
                        val maxRadius = hypot(
                            max(centre.x, size.width - centre.x),
                            max(centre.y, size.height - centre.y),
                        )
                        val path = Path().apply {
                            addOval(Rect(centre, maxRadius * progress))
                        }
                        // Keep the whole interface visible on both sides of the reveal.
                        clipPath(path, ClipOp.Difference) {
                            drawRect(Color.White, blendMode = BlendMode.Difference)
                        }
                    }
                }
                .background(palette.background),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                when (screen) {
                    SCREEN_DEBUG -> DebugScreen(
                        persisted = persisted,
                        actual = actual,
                        shizuku = shizuku,
                        busy = busy,
                        result = lastResult,
                        onDismissResult = viewModel::dismissResult,
                        updateMessage = manualUpdateMessage,
                        updateChecking = updateState is UpdateUiState.Checking,
                        onCheckForUpdates = { viewModel.checkForUpdatesManually() },
                        onRadioOn = { viewModel.debugSetRadio(true) },
                        onRadioOff = { viewModel.debugSetRadio(false) },
                        onDiscardSaved = { viewModel.discardSavedState() },
                        onClearLog = { viewModel.clearLog() },
                        onBack = { screen = if (shizuku.ready) SCREEN_HOME else SCREEN_SETUP },
                    )
                    SCREEN_HOME -> HomeScreen(
                        persisted = persisted,
                        actual = actual,
                        shizuku = shizuku,
                        busy = busy,
                        busyStep = busyStep,
                        lastResult = lastResult,
                        notificationBlocked = notificationBlocked,
                        openConfirmSignal = openConfirmFromTile,
                        onConsumeConfirmSignal = { openConfirmFromTile = false },
                        onGoOfflineConfirmed = { duration ->
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                viewModel.needsNotificationPermission()
                            ) {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            viewModel.goOffline(duration)
                        },
                        onCancelTimer = { viewModel.cancelOfflineTimer() },
                        onAllowNotifications = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onGoOnline = { viewModel.goOnline() },
                        onRefresh = { viewModel.refreshActual() },
                        onDismissResult = { viewModel.dismissResult() },
                        onOpenDebug = { screen = SCREEN_DEBUG },
                        onThumbCenter = { switchThumbCenter = it },
                    )
                    else -> SetupScreen(
                        persisted = persisted,
                        shizuku = shizuku,
                        onRequestPermission = { viewModel.requestPermission() },
                        onOpenShizuku = { viewModel.openShizukuApp() },
                        onGetShizukuPlay = { viewModel.openShizukuDownload(playStore = true) },
                        onGetShizukuGithub = { viewModel.openShizukuDownload(playStore = false) },
                        onRecheck = { viewModel.refreshShizuku() },
                        onOpenDebug = { screen = SCREEN_DEBUG },
                    )
                }
                UpdateSheet(
                    state = updateState,
                    canInstall = canInstallPackages,
                    reducedMotion = reducedMotion,
                    onUpdate = { viewModel.startUpdateDownload() },
                    onInstall = { viewModel.installUpdate() },
                    onCancelDownload = { viewModel.cancelUpdateDownload() },
                    onDismiss = { viewModel.dismissUpdate() },
                    onRetry = { viewModel.retryUpdate() },
                )
            }
        }
    }
}

@Composable
private fun SystemBarAppearance(lightIcons: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    val window = LocalActivity.current?.window ?: return
    SideEffect {
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !lightIcons
            isAppearanceLightNavigationBars = !lightIcons
        }
    }
}

// ----------------------------------------------------------------------
// Shared bits
// ----------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Masthead(onLongPress: () -> Unit) {
    val palette = LocalMono.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(24.dp)) {
            val r = size.minDimension / 2f
            drawCircle(palette.text, radius = r - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
            drawArc(palette.text, 90f, 180f, useCenter = true)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            "Going Dark",
            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                .combinedClickable(
                    role = Role.Button, onClickLabel = "Open diagnostics",
                    onLongClick = onLongPress, onClick = onLongPress,
                ).padding(vertical = 4.dp),
            style = MaterialTheme.typography.headlineLarge,
            color = palette.text,
        )
        IconButton(onClick = onLongPress, modifier = Modifier.size(48.dp)) {
            Icon(MonoIcons.Diagnostics, contentDescription = "Open diagnostics", tint = palette.text)
        }
    }
    Spacer(Modifier.height(12.dp))
    MonoDivider()
}

@Composable
private fun ScreenColumn(content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val height = maxHeight
        val gutter = if (maxWidth < 360.dp) 16.dp else 24.dp
        Column(
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).heightIn(min = height)
                .padding(horizontal = gutter).padding(top = 16.dp, bottom = 24.dp),
            content = content,
        )
    }
}

private fun onOffWord(v: Boolean?): String = when (v) {
    true -> "on"
    false -> "off"
    null -> "unknown"
}

private fun radioDetailLines(actual: ActualState?): List<Pair<String, String>> {
    if (actual == null || actual.subs.isEmpty()) return listOf("Cellular radio" to "Unknown")
    return actual.subs.sorted().map { sub ->
        "SIM $sub" to onOffWord(actual.radio[sub]).replaceFirstChar { it.titlecase() }
    }
}

private fun radioSummary(actual: ActualState?) =
    radioDetailLines(actual).joinToString(", ") { (label, state) -> "$label $state" }

// ----------------------------------------------------------------------
// Home
// ----------------------------------------------------------------------

@Composable
private fun HomeScreen(
    persisted: PersistedState,
    actual: ActualState?,
    shizuku: ShizukuUiState,
    busy: Boolean,
    busyStep: String?,
    lastResult: OpResult?,
    notificationBlocked: Boolean,
    openConfirmSignal: Boolean = false,
    onConsumeConfirmSignal: () -> Unit = {},
    onGoOfflineConfirmed: (OfflineDuration) -> Unit,
    onCancelTimer: () -> Unit = {},
    onAllowNotifications: () -> Unit,
    onGoOnline: () -> Unit,
    onRefresh: () -> Unit,
    onDismissResult: () -> Unit,
    onOpenDebug: () -> Unit,
    onThumbCenter: (Offset) -> Unit,
) {
    var showConfirm by rememberSaveable { mutableStateOf(false) }
    var selectedDuration by rememberSaveable { mutableStateOf(OfflineDuration.UNTIL_SWITCHED) }
    LaunchedEffect(openConfirmSignal) {
        if (openConfirmSignal) {
            selectedDuration = OfflineDuration.UNTIL_SWITCHED
            showConfirm = true
            onConsumeConfirmSignal()
        }
    }
    val nowMillis by produceState(initialValue = System.currentTimeMillis(), key1 = persisted.offlineUntilMillis) {
        value = System.currentTimeMillis()
        if (persisted.offlineUntilMillis > 0L) {
            while (true) {
                delay(15_000L)
                value = System.currentTimeMillis()
            }
        }
    }
    val activeTimerRemaining = if (persisted.intendedOffline && persisted.offlineUntilMillis > nowMillis) {
        formatRemainingDuration(persisted.offlineUntilMillis, nowMillis)
    } else {
        null
    }
    val offlineTimerSubline = activeTimerRemaining?.let { remaining ->
        "Back online at ${formatClockTime(persisted.offlineUntilMillis)} \u00B7 $remaining"
    }
    val kind = deriveStatus(actual)
    val offlineChecked = persisted.intendedOffline || kind == StatusKind.OFFLINE
    val reducedMotion = rememberReducedMotion()
    val palette = LocalMono.current
    val fontScale = LocalDensity.current.fontScale
    val width = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val stacked = fontScale > 1.25f || width < 360.dp ||
        actual == null || actual.readErrors.isNotEmpty()
    val recover = persisted.recoveryPending && !busy
    val connected = shizuku.serviceConnected
    val caption = when {
        busy -> busyStep ?: "Checking settings…"
        !connected -> "Connecting to Shizuku…"
        offlineChecked -> "Tap to go online"
        recover -> "Tap to retry offline mode"
        else -> "Tap to go offline"
    }

    Box(Modifier.fillMaxSize()) {
        ScreenColumn {
            Masthead(onLongPress = onOpenDebug)
            Spacer(Modifier.height(32.dp))
            Spacer(Modifier.weight(1f))
            StatusHeadline(kind, when (kind) {
                StatusKind.ONLINE -> null
                StatusKind.OFFLINE -> offlineTimerSubline
                StatusKind.PARTIAL -> actual?.let(::partialExplanation)
                StatusKind.UNKNOWN -> "Waiting for a reading from Shizuku."
            })
            if (recover) {
                Spacer(Modifier.height(16.dp))
                PrimaryButton("Restore saved settings", onGoOnline, Modifier.fillMaxWidth(), enabled = connected)
            }
            Spacer(Modifier.height(24.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                DarkSwitch(
                    offline = offlineChecked,
                    busy = busy,
                    enabled = connected,
                    status = kind,
                    reducedMotion = reducedMotion,
                    onToggle = { toOffline ->
                        if (toOffline) {
                            selectedDuration = OfflineDuration.UNTIL_SWITCHED
                            showConfirm = true
                        } else {
                            onGoOnline()
                        }
                    },
                    onThumbCenter = onThumbCenter,
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                caption.uppercase(Locale.US),
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.labelMedium,
                color = palette.muted,
                textAlign = TextAlign.Center,
            )
            if (activeTimerRemaining != null && !busy) {
                Spacer(Modifier.height(4.dp))
                MonoTextButton(
                    label = "Cancel timer",
                    onClick = onCancelTimer,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.height(32.dp))
            ConnectionChips(actual, stacked)

            if (actual?.radio?.values?.any { !it } == true || persisted.intendedOffline) {
                Spacer(Modifier.height(16.dp))
                WarningCard("Emergency calls may not work",
                    if (persisted.snapshot != null) "Restore your settings to reconnect."
                    else "Check the cellular radio in Diagnostics.")
            }
            if (notificationBlocked) {
                Spacer(Modifier.height(16.dp))
                WarningCard(
                    title = "Offline notice hidden",
                    body = "Allow notifications to restore your settings from the notification shade.",
                    action = {
                        PrimaryButton("Allow notifications", onAllowNotifications, Modifier.fillMaxWidth())
                    },
                )
            }
            if (actual == null || actual.readErrors.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                MonoTextButton("Check again", onRefresh, Modifier.align(Alignment.CenterHorizontally), enabled = !busy)
            }
            if (lastResult != null && (!lastResult.success || lastResult.errors.isNotEmpty())) {
                Spacer(Modifier.height(16.dp))
                ResultCard(result = lastResult, onDismiss = onDismissResult)
            }
        }

        ConfirmSheet(
            visible = showConfirm,
            headline = "Go offline?",
            body = "Going Dark will turn off Wi-Fi, mobile data and the cellular radio, and keep Wi-Fi and mobile data off until you go online. Emergency calls may not work while offline.",
            savedText = if (persisted.snapshot != null) {
                "Saved settings: ${persisted.snapshot.describe()}"
            } else {
                "Will save: Wi-Fi ${onOffWord(actual?.wifi)}, mobile data ${onOffWord(actual?.data)}, " +
                    "radio ${radioSummary(actual)}."
            },
            confirmLabel = "Go offline",
            dismissLabel = "Cancel",
            reducedMotion = reducedMotion,
            onConfirm = {
                showConfirm = false
                onGoOfflineConfirmed(selectedDuration)
            },
            onDismiss = { showConfirm = false },
            extraContent = {
                DurationSelector(
                    selected = selectedDuration,
                    onSelect = { selectedDuration = it },
                )
            },
        )
    }
}

@Composable
private fun ConnectionChips(actual: ActualState?, stacked: Boolean) {
    val chips = listOf(
        Triple("Wi-Fi", actual?.wifi, MonoIcons.Wifi),
        Triple("Data", actual?.data, MonoIcons.Data),
        Triple("Calls", actual?.callsOn, MonoIcons.Calls),
    )
    if (stacked) {
        Column {
            chips.forEachIndexed { index, (label, state, icon) ->
                if (index > 0) Spacer(Modifier.height(8.dp))
                ConnectionChip(
                    label = label,
                    state = state,
                    icon = icon,
                    stacked = stacked,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    } else {
        Row(Modifier.fillMaxWidth()) {
            chips.forEachIndexed { index, (label, state, icon) ->
                if (index > 0) Spacer(Modifier.width(8.dp))
                ConnectionChip(
                    label = label,
                    state = state,
                    icon = icon,
                    stacked = stacked,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ResultCard(result: OpResult, onDismiss: () -> Unit) {
    val palette = LocalMono.current
    if (result.success) {
        MonoCard {
            SectionLabel("Done", color = palette.text)
            Spacer(Modifier.height(8.dp))
            Text(result.headline, style = MaterialTheme.typography.labelLarge, color = palette.text)
            result.errors.forEach { error ->
                Spacer(Modifier.height(8.dp))
                Text(error, style = MaterialTheme.typography.bodySmall, color = palette.muted)
            }
            Spacer(Modifier.height(8.dp))
            MonoTextButton("Dismiss", onDismiss, contentPadding = PaddingValues(vertical = 8.dp))
        }
    } else {
        val body = buildString {
            if (result.radioStillOn) {
                append("Callers can still reach you on the cellular radio. ")
            }
            if (result.errors.isNotEmpty()) {
                append(result.errors.joinToString(" "))
            }
            if (isEmpty()) {
                append("The change did not verify. Diagnostics has the full log.")
            }
        }
        ErrorCard(
            title = result.headline,
            body = body,
            actionLabel = "Dismiss",
            onAction = onDismiss,
        )
    }
}

// ----------------------------------------------------------------------
// Setup
// ----------------------------------------------------------------------

@Composable
private fun SetupScreen(
    persisted: PersistedState,
    shizuku: ShizukuUiState,
    onRequestPermission: () -> Unit,
    onOpenShizuku: () -> Unit,
    onGetShizukuPlay: () -> Unit,
    onGetShizukuGithub: () -> Unit,
    onRecheck: () -> Unit,
    onOpenDebug: () -> Unit,
) {
    val palette = LocalMono.current
    val step = when {
        !shizuku.installed -> 1
        !shizuku.running -> 2
        shizuku.permissionGranted != true -> 3
        else -> 4
    }
    val steps = listOf("Install Shizuku", "Start Shizuku", "Grant access")
    ScreenColumn {
        Masthead(onLongPress = onOpenDebug)
        Spacer(Modifier.height(32.dp))
        Text("Set up Shizuku", style = MaterialTheme.typography.displayLarge,
            color = palette.text, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(12.dp))
        Text("Going Dark uses Shizuku to switch Wi-Fi, mobile data and cellular radios on and off.",
            style = MaterialTheme.typography.bodyLarge, color = palette.muted)

        if (persisted.intendedOffline || persisted.snapshot != null) {
            Spacer(Modifier.height(16.dp))
            WarningCard(
                title = "Settings saved",
                body = "Reconnect Shizuku to restore your connections. " +
                    (persisted.snapshot?.describe() ?: "You may still be offline."),
            )
        }
        Spacer(Modifier.height(24.dp))
        MonoCard(contentPadding = PaddingValues(16.dp)) {
            steps.forEachIndexed { index, title ->
                val number = index + 1
                if (number > 1) MonoDivider()
                SetupStep(number, title, done = number < step, active = step == number)
                if (number == step) {
                    val instruction = when (step) {
                        1 -> "Get Shizuku from Google Play or download the APK from GitHub."
                        2 -> "In Developer options, turn on Wireless debugging. Open Shizuku, pair with the code from Settings and tap Start. After a reboot, tap Start again."
                        else -> "Request access, then tap Allow in Shizuku."
                    }
                    Text(instruction, style = MaterialTheme.typography.bodyLarge, color = palette.muted)
                    Spacer(Modifier.height(16.dp))
                    when (step) {
                        1 -> {
                            PrimaryButton("Get on Google Play", onGetShizukuPlay, Modifier.fillMaxWidth())
                            Spacer(Modifier.height(12.dp))
                            SecondaryButton("GitHub releases", onGetShizukuGithub, Modifier.fillMaxWidth())
                        }
                        2 -> PrimaryButton("Open Shizuku", onOpenShizuku, Modifier.fillMaxWidth())
                        else -> PrimaryButton("Request access", onRequestPermission, Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        MonoTextButton("Check again", onRecheck, Modifier.align(Alignment.CenterHorizontally))
    }
}

// ----------------------------------------------------------------------
// Debug (long-press Going Dark in the masthead)
// ----------------------------------------------------------------------

@Composable
private fun DebugScreen(
    persisted: PersistedState,
    actual: ActualState?,
    shizuku: ShizukuUiState,
    busy: Boolean,
    result: OpResult?,
    onDismissResult: () -> Unit,
    updateMessage: String?,
    updateChecking: Boolean,
    onCheckForUpdates: () -> Unit,
    onRadioOn: () -> Unit,
    onRadioOff: () -> Unit,
    onDiscardSaved: () -> Unit,
    onClearLog: () -> Unit,
    onBack: () -> Unit,
) {
    var confirmRadioOff by rememberSaveable { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val palette = LocalMono.current
    val reducedMotion = rememberReducedMotion()

    ConfirmSheet(
        confirmRadioOff, "Turn the radio off?", "Emergency calls may not work. This test changes the cellular radio without saving your settings.",
        "Choose Radio on after the test.", "Turn off radio", "Cancel", reducedMotion,
        onConfirm = { confirmRadioOff = false; onRadioOff() }, onDismiss = { confirmRadioOff = false },
    )
    ConfirmSheet(
        confirmClear, "Clear the log?", "This permanently removes the diagnostic history.",
        "Your saved connections will stay unchanged.", "Clear log", "Cancel", reducedMotion,
        onConfirm = { confirmClear = false; onClearLog() }, onDismiss = { confirmClear = false },
    )
    if (confirmDiscard) {
        ConfirmSheet(
            visible = true,
            headline = "Discard saved settings?",
            body = "This forgets the settings Going Dark saved before going offline. " +
                "The next switch online will then turn everything on instead of restoring your previous state.",
            savedText = "Saved now: ${persisted.snapshot?.describe() ?: "None"}",
            confirmLabel = "Discard settings",
            dismissLabel = "Cancel",
            reducedMotion = reducedMotion,
            onConfirm = {
                confirmDiscard = false
                onDiscardSaved()
            },
            onDismiss = { confirmDiscard = false },
        )
    }

    ScreenColumn {
        MonoTextButton("Back", onBack, contentPadding = PaddingValues(vertical = 8.dp))
        Spacer(Modifier.height(12.dp))
        Text("Diagnostics", style = MaterialTheme.typography.headlineLarge,
            color = palette.text, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(24.dp))
        SectionLabel("Radio test")
        Spacer(Modifier.height(8.dp))
        Text("Test the cellular radio without changing your saved settings. Turn the radio back on after testing.",
            style = MaterialTheme.typography.bodyLarge, color = palette.muted)
        Spacer(Modifier.height(16.dp))
        SecondaryButton("Radio off", { confirmRadioOff = true }, Modifier.fillMaxWidth(), enabled = shizuku.serviceConnected && !busy)
        Spacer(Modifier.height(12.dp))
        PrimaryButton("Radio on", onRadioOn, Modifier.fillMaxWidth(), enabled = shizuku.serviceConnected && !busy)
        if (result != null) {
            Spacer(Modifier.height(16.dp))
            ResultCard(result, onDismissResult)
        }
        if (!shizuku.serviceConnected) {
            Spacer(Modifier.height(12.dp))
            Text(
                "Shizuku service not connected. The radio buttons are disabled.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.muted,
            )
        }
        if (busy) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = palette.text,
                )
                Spacer(Modifier.width(12.dp))
                Text("Working…", style = MaterialTheme.typography.bodyLarge, color = palette.muted)
            }
        }

        Spacer(Modifier.height(24.dp))
        MonoCard {
            SectionLabel("Connections")
            Spacer(Modifier.height(12.dp))
            DetailLine("Wi-Fi", onOffWord(actual?.wifi).replaceFirstChar { it.titlecase() })
            DetailLine("Mobile data", onOffWord(actual?.data).replaceFirstChar { it.titlecase() })
            radioDetailLines(actual).forEach { (label, value) -> DetailLine(label, value) }
            DetailLine(
                "Active SIM IDs",
                actual?.subs?.joinToString(", ")?.ifEmpty { "None" } ?: "No data",
            )
            DetailLine("Verified radio method", persisted.lastRadioSignature ?: "None yet")
            DetailLine(
                "Read errors",
                actual?.readErrors?.joinToString("; ")?.ifEmpty { "None" } ?: "No data",
            )
        }

        Spacer(Modifier.height(16.dp))
        MonoCard {
            SectionLabel("Saved settings")
            Spacer(Modifier.height(12.dp))
            DetailLine(
                "Offline mode requested",
                if (persisted.intendedOffline) "Yes" else "No",
            )
            DetailLine("Saved settings", persisted.snapshot?.describe() ?: "None")
            DetailLine(
                "Auto-restore timer",
                if (persisted.intendedOffline && persisted.offlineUntilMillis > System.currentTimeMillis()) {
                    "Until ${formatClockTime(persisted.offlineUntilMillis)}"
                } else {
                    "Off"
                },
            )
            Spacer(Modifier.height(16.dp))
            SecondaryButton(
                "Discard saved settings",
                { confirmDiscard = true },
                Modifier.fillMaxWidth(),
                enabled = !busy && (persisted.snapshot != null || persisted.intendedOffline),
            )
        }

        Spacer(Modifier.height(16.dp))
        MonoCard {
            SectionLabel("App updates")
            Spacer(Modifier.height(12.dp))
            DetailLine("Installed version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            DetailLine(
                "Last checked",
                if (persisted.lastUpdateCheckAt == 0L) {
                    "Never"
                } else {
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                        .format(Date(persisted.lastUpdateCheckAt))
                },
            )
            Spacer(Modifier.height(16.dp))
            SecondaryButton(
                if (updateChecking) "Checking…" else "Check for updates",
                onCheckForUpdates,
                Modifier.fillMaxWidth(),
                enabled = !updateChecking && !busy,
            )
            if (updateMessage != null) {
                Spacer(Modifier.height(12.dp))
                Text(updateMessage, style = MaterialTheme.typography.bodySmall, color = palette.muted)
            }
        }

        Spacer(Modifier.height(16.dp))
        MonoCard {
            SectionLabel("Activity log")
            Spacer(Modifier.height(4.dp))
            MonoTextButton(
                "Clear log",
                { confirmClear = true },
                enabled = !busy && persisted.logLines.isNotEmpty(),
                contentPadding = PaddingValues(vertical = 8.dp),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Survives reboot and force-close. Last 400 lines. Long-press to select and copy.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.muted,
            )
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 140.dp, max = 420.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.background)
                    .border(1.dp, palette.border, RoundedCornerShape(16.dp))
                    .padding(12.dp),
            ) {
                val logText = persisted.logLines.joinToString("\n").ifBlank { "No activity logged yet." }
                SelectionContainer {
                    Text(
                        text = logText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                        color = palette.text,
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                }
            }
        }
    }
}
