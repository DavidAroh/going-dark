package com.goingdark.app.ui

import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.goingdark.app.domain.OfflineDuration
import com.goingdark.app.domain.StatusKind
import com.goingdark.app.domain.UpdateUiState
import com.goingdark.app.domain.statusHeadline
import com.goingdark.app.ui.theme.LocalMono
import java.util.Locale

val SpecEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** True when the system animator scale is off (reduced motion). */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    fun reduced() = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f) == 0f
    var value by remember(context) { mutableStateOf(reduced()) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        value = reduced()
    }
    return value
}

// ----------------------------------------------------------------------
// Type + surfaces
// ----------------------------------------------------------------------

@Composable
fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalMono.current.muted,
) {
    Text(
        text.uppercase(Locale.US),
        modifier = modifier,
        style = MaterialTheme.typography.labelMedium,
        color = color,
    )
}

@Composable
fun MonoCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(24.dp),
    borderWidth: Dp = 1.dp,
    containerColor: Color? = null,
    borderColor: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalMono.current
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(containerColor ?: palette.surface, shape)
            .then(if (borderWidth > 0.dp) Modifier.border(borderWidth, borderColor ?: palette.border, shape) else Modifier)
            .padding(contentPadding),
        content = content,
    )
}

@Composable
fun MonoDivider(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(LocalMono.current.border),
    )
}

@Composable
fun PrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = LocalMono.current
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 56.dp),
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = palette.text,
            contentColor = palette.inverse,
            disabledContainerColor = palette.border,
            disabledContentColor = palette.muted,
        ),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
            focusedElevation = 0.dp,
            hoveredElevation = 0.dp,
            disabledElevation = 0.dp,
        ),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

@Composable
fun SecondaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = LocalMono.current
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 56.dp),
        enabled = enabled,
        shape = CircleShape,
        border = androidx.compose.foundation.BorderStroke(
            2.dp,
            if (enabled) palette.text else palette.border,
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = palette.text,
            containerColor = Color.Transparent,
            disabledContentColor = palette.muted,
        ),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

@Composable
fun MonoTextButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = LocalMono.current.text,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.widthIn(min = 48.dp).heightIn(min = 48.dp),
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(
            contentColor = color,
            disabledContentColor = LocalMono.current.muted,
        ),
        contentPadding = contentPadding,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

// ----------------------------------------------------------------------
// Status
// ----------------------------------------------------------------------

@Composable
fun StatusHeadline(kind: StatusKind, subline: String?) {
    val palette = LocalMono.current
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            heading()
            liveRegion = LiveRegionMode.Polite
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(statusHeadline(kind), style = MaterialTheme.typography.displayLarge,
            textAlign = TextAlign.Center, color = palette.text)
        if (subline != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                subline,
                style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                textAlign = TextAlign.Center,
                color = palette.muted,
            )
        }
    }
}

// ----------------------------------------------------------------------
// DarkSwitch: 120 x 232 capsule, 2 dp border, solid 104 dp thumb
// ----------------------------------------------------------------------

@Composable
fun DarkSwitch(
    offline: Boolean,
    busy: Boolean,
    enabled: Boolean,
    reducedMotion: Boolean,
    status: StatusKind,
    onToggle: (toOffline: Boolean) -> Unit,
    onThumbCenter: (Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMono.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current

    val knob = 104.dp
    val padding = 8.dp
    val travel = 112.dp
    val fraction = remember { Animatable(if (offline) 1f else 0f) }
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    var dragging by remember { mutableStateOf(false) }

    // One place moves the thumb: the resting state of the switch.
    // During a drag the finger owns it; on release it springs back to the
    // current state, and if the state later changes (after confirmation)
    // this effect restarts and carries it to the new end.
    LaunchedEffect(offline, reducedMotion, dragging) {
        if (dragging) return@LaunchedEffect
        val target = if (offline) 1f else 0f
        if (reducedMotion) {
            fraction.snapTo(target)
        } else {
            fraction.animateTo(target, spring(dampingRatio = 0.75f, stiffness = 300f))
        }
    }

    val current = (dragFraction ?: fraction.value).coerceIn(0f, 1f)
    val interactive = enabled && !busy
    var focused by remember { mutableStateOf(false) }
    val toggle by androidx.compose.runtime.rememberUpdatedState(onToggle)
    val travelPx = with(density) { travel.toPx() }
    LaunchedEffect(interactive) {
        if (!interactive) {
            dragging = false
            dragFraction = null
        }
    }

    Box(
        modifier = modifier
            .size(120.dp, 232.dp)
            .graphicsLayer { alpha = if (enabled || busy) 1f else 0.65f }
            .onFocusChanged { focused = it.isFocused }
            .clip(CircleShape)
            .semantics {
                contentDescription = "Offline mode"
                stateDescription = if (busy) "Changing connections" else statusHeadline(status)
                onClick(label = if (offline) "Go online" else "Go offline", action = null)
            }
            .toggleable(value = offline, enabled = interactive, role = Role.Switch) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                toggle(it)
            }
            .pointerInput(interactive, offline, travelPx) {
                if (!interactive) return@pointerInput
                detectVerticalDragGestures(
                    onDragStart = {
                        dragging = true
                        dragFraction = fraction.value
                    },
                    onDragEnd = {
                        val landed = dragFraction ?: fraction.value
                        dragFraction = null
                        dragging = false
                        val toOffline = landed > 0.5f
                        if (toOffline != offline) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            toggle(toOffline)
                        }
                    },
                    onDragCancel = {
                        dragFraction = null
                        dragging = false
                    },
                ) { change, dragAmount ->
                    val start = dragFraction ?: fraction.value
                    dragFraction = (start + dragAmount / travelPx).coerceIn(0f, 1f)
                    change.consume()
                }
            },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(palette.background)
                .border(2.dp, palette.text, CircleShape)
                .then(if (focused) Modifier.padding(4.dp).border(1.dp, palette.text, CircleShape) else Modifier),
        )
        Icon(
            MonoIcons.Down, null, tint = palette.muted,
            modifier = Modifier.align(Alignment.TopCenter)
                .offset(y = 48.dp + travel * (1f - current))
                .rotate(if (offline) 180f else 0f).size(24.dp),
        )
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .offset(y = padding + travel * current)
                .size(knob)
                .onGloballyPositioned { coordinates ->
                    onThumbCenter(coordinates.positionInRoot() +
                        Offset(coordinates.size.width / 2f, coordinates.size.height / 2f))
                }
                .clip(CircleShape)
                .background(palette.text),
            contentAlignment = Alignment.Center,
        ) {
            if (busy && !reducedMotion) {
                CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 2.dp, color = palette.inverse)
            } else {
                Icon(if (offline) MonoIcons.Moon else MonoIcons.Sun, null,
                    tint = palette.inverse, modifier = Modifier.size(36.dp))
            }
        }
    }
}

// ----------------------------------------------------------------------
// Connection chips
// ----------------------------------------------------------------------

@Composable
fun ConnectionChip(
    label: String,
    state: Boolean?,
    icon: ImageVector,
    stacked: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMono.current
    val shape = RoundedCornerShape(16.dp)
    val on = state == true
    val ink = if (on) palette.inverse else palette.text
    val value = when (state) {
        true -> "On"
        false -> "Off"
        null -> "Unknown"
    }
    val base = modifier
        .clearAndSetSemantics { contentDescription = "$label, $value" }
        .background(if (on) palette.text else Color.Transparent, shape)
        .then(if (on) Modifier else Modifier.border(1.dp, palette.text, shape))
        .padding(horizontal = if (stacked) 16.dp else 8.dp, vertical = 16.dp)
    if (stacked) {
        Row(base, verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = ink, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                SectionLabel(label, color = ink)
                Text(value, style = MaterialTheme.typography.labelLarge, color = ink)
            }
        }
    } else {
        Column(base, horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = ink, modifier = Modifier.size(24.dp))
            Spacer(Modifier.height(12.dp))
            SectionLabel(label, color = ink)
            Spacer(Modifier.height(4.dp))
            Text(value, style = MaterialTheme.typography.labelLarge, color = ink)
        }
    }
}

@Composable
fun SetupStep(number: Int, title: String, done: Boolean, active: Boolean) {
    val palette = LocalMono.current
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)
        .semantics(mergeDescendants = true) {
            stateDescription = when {
                done -> "Complete"
                active -> "Current step"
                else -> "Pending"
            }
        }, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp)
            .background(if (done || active) palette.text else palette.surface, CircleShape)
            .border(1.dp, if (done || active) palette.text else palette.border, CircleShape),
            contentAlignment = Alignment.Center) {
            if (done) Icon(MonoIcons.Check, null, tint = palette.inverse)
            else Text(number.toString(), style = MaterialTheme.typography.labelLarge,
                color = if (active) palette.inverse else palette.muted)
        }
        Spacer(Modifier.width(16.dp))
        Text(title, style = MaterialTheme.typography.labelLarge,
            color = if (active || done) palette.text else palette.muted, modifier = Modifier.weight(1f))
    }
}

// ----------------------------------------------------------------------
// Warnings and errors
// ----------------------------------------------------------------------

@Composable
fun WarningCard(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    val palette = LocalMono.current
    MonoCard(modifier = modifier, borderWidth = 2.dp, borderColor = palette.text, contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = MonoIcons.Warning,
                contentDescription = null,
                tint = palette.text,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "WARNING",
                style = MaterialTheme.typography.labelMedium,
                color = palette.text,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.labelLarge, color = palette.text)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyLarge, color = palette.muted)
        if (action != null) {
            Spacer(Modifier.height(16.dp))
            action()
        }
    }
}

@Composable
fun ErrorCard(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val palette = LocalMono.current
    MonoCard(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Assertive },
        borderWidth = 0.dp,
        containerColor = palette.text,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = MonoIcons.Cross,
                contentDescription = null,
                tint = palette.inverse,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "ERROR",
                style = MaterialTheme.typography.labelMedium,
                color = palette.inverse,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.labelLarge, color = palette.inverse)
        Spacer(Modifier.height(8.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodyLarge,
            color = palette.inverse,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(12.dp))
            MonoTextButton(
                label = actionLabel,
                onClick = onAction,
                color = palette.inverse,
                contentPadding = PaddingValues(vertical = 8.dp),
            )
        }
    }
}

// ----------------------------------------------------------------------
// Sheets
// ----------------------------------------------------------------------

@Composable
private fun MonoBottomSheet(
    visible: Boolean,
    reducedMotion: Boolean,
    dismissible: Boolean,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalMono.current
    if (!visible) return
    Dialog(
        onDismissRequest = { if (dismissible) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = dismissible, dismissOnClickOutside = dismissible,
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
        ),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            if (dismissible) {
                Box(Modifier.fillMaxSize().pointerInput(onDismiss) { detectTapGestures { onDismiss() } })
            }
            val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
            var entered by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { entered = true }
            AnimatedVisibility(
                visible = entered,
                enter = if (reducedMotion) fadeIn(tween(150))
                    else slideInVertically(tween(300, easing = SpecEasing)) { it },
            ) {
                Column(
                    Modifier
                        .widthIn(max = 520.dp)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                        .padding(top = 48.dp)
                        .clip(shape)
                        .background(palette.surface)
                        .border(1.dp, palette.border, shape)
                        .pointerInput(Unit) { detectTapGestures {} }
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                        )
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                    content = content,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DurationSelector(
    selected: OfflineDuration,
    onSelect: (OfflineDuration) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMono.current
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.fillMaxWidth()) {
        SectionLabel("Auto-restore")
        Spacer(Modifier.height(8.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OfflineDuration.entries.forEach { option ->
                val active = option == selected
                val ink = if (active) palette.inverse else palette.text
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(shape)
                        .background(if (active) palette.text else Color.Transparent, shape)
                        .then(if (active) Modifier else Modifier.border(1.dp, palette.text, shape))
                        .selectable(
                            selected = active,
                            onClick = { onSelect(option) },
                            role = Role.RadioButton,
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        option.chipLabel,
                        style = if (active) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyLarge,
                        color = ink,
                    )
                }
            }
        }
    }
}

@Composable
fun ConfirmSheet(
    visible: Boolean,
    headline: String,
    body: String,
    savedText: String,
    confirmLabel: String,
    dismissLabel: String,
    reducedMotion: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    extraContent: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val palette = LocalMono.current
    MonoBottomSheet(
        visible = visible,
        reducedMotion = reducedMotion,
        dismissible = true,
        onDismiss = onDismiss,
    ) {
        SectionLabel("Confirm")
        Spacer(Modifier.height(12.dp))
        Text(
            headline,
            style = MaterialTheme.typography.headlineLarge,
            color = palette.text,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(12.dp))
        Text(body, style = MaterialTheme.typography.bodyLarge, color = palette.muted)
        if (extraContent != null) {
            Spacer(Modifier.height(16.dp))
            extraContent()
        }
        Spacer(Modifier.height(16.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .border(1.dp, palette.border, RoundedCornerShape(16.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Text(
                savedText,
                style = MaterialTheme.typography.bodySmall,
                color = palette.text,
            )
        }
        Spacer(Modifier.height(24.dp))
        PrimaryButton(confirmLabel, onConfirm, Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        SecondaryButton(dismissLabel, onDismiss, Modifier.fillMaxWidth())
    }
}

// ----------------------------------------------------------------------
// In-app update sheet
// ----------------------------------------------------------------------

@Composable
fun UpdateSheet(
    state: UpdateUiState,
    canInstall: Boolean,
    reducedMotion: Boolean,
    onUpdate: () -> Unit,
    onInstall: () -> Unit,
    onCancelDownload: () -> Unit,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
) {
    val palette = LocalMono.current
    val visible = state is UpdateUiState.Available ||
        state is UpdateUiState.Downloading ||
        state is UpdateUiState.Downloaded ||
        state is UpdateUiState.Failed
    val mandatory = when (state) {
        is UpdateUiState.Available -> state.info.mandatory
        is UpdateUiState.Downloaded -> state.info.mandatory
        else -> false
    }
    val downloading = state is UpdateUiState.Downloading
    MonoBottomSheet(
        visible = visible,
        reducedMotion = reducedMotion,
        dismissible = !mandatory && !downloading,
        onDismiss = onDismiss,
    ) {
        when (state) {
            is UpdateUiState.Available -> {
                UpdateTag("Update available")
                Spacer(Modifier.height(12.dp))
                Text(
                    "Version ${state.info.versionName} is ready.",
                    style = MaterialTheme.typography.headlineLarge,
                    color = palette.text,
                    modifier = Modifier.semantics { heading() },
                )
                if (state.info.notes.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        state.info.notes,
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.muted,
                    )
                }
                if (state.info.mandatory) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "This update is required to keep using Going Dark.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.text,
                    )
                }
                Spacer(Modifier.height(24.dp))
                PrimaryButton("Update now", onUpdate, Modifier.fillMaxWidth())
                if (!state.info.mandatory) {
                    Spacer(Modifier.height(12.dp))
                    SecondaryButton("Later", onDismiss, Modifier.fillMaxWidth())
                }
            }
            is UpdateUiState.Downloading -> {
                UpdateTag("Downloading update")
                Spacer(Modifier.height(12.dp))
                Text(
                    "Getting version ${state.info.versionName}.",
                    style = MaterialTheme.typography.headlineLarge,
                    color = palette.text,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(24.dp))
                LinearProgressIndicator(
                    progress = { state.percent / 100f },
                    color = palette.text,
                    trackColor = palette.border,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape),
                )
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        "Keep Going Dark open.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "${state.percent}%",
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = palette.text,
                    )
                }
                Spacer(Modifier.height(24.dp))
                SecondaryButton("Cancel download", onCancelDownload, Modifier.fillMaxWidth())
            }
            is UpdateUiState.Downloaded -> {
                UpdateTag("Ready to install")
                Spacer(Modifier.height(12.dp))
                Text(
                    "Version ${state.info.versionName} downloaded.",
                    style = MaterialTheme.typography.headlineLarge,
                    color = palette.text,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    if (canInstall) {
                        "Tap Install and confirm in the system installer. Your saved offline settings are kept."
                    } else {
                        "Android will ask you to allow installs from Going Dark. Enable it in Settings, then tap Install again. Your saved offline settings are kept."
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.muted,
                )
                Spacer(Modifier.height(24.dp))
                PrimaryButton("Install", onInstall, Modifier.fillMaxWidth())
                if (!state.info.mandatory) {
                    Spacer(Modifier.height(12.dp))
                    SecondaryButton("Later", onDismiss, Modifier.fillMaxWidth())
                }
            }
            is UpdateUiState.Failed -> {
                UpdateTag("Update problem")
                Spacer(Modifier.height(12.dp))
                Text(
                    "Couldn’t finish the update.",
                    style = MaterialTheme.typography.headlineLarge,
                    color = palette.text,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(12.dp))
                Text(state.message, style = MaterialTheme.typography.bodyLarge, color = palette.muted)
                Spacer(Modifier.height(24.dp))
                if (state.info != null) {
                    PrimaryButton("Try again", onRetry, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                }
                SecondaryButton("Close", onDismiss, Modifier.fillMaxWidth())
            }
            else -> Unit
        }
    }
}

@Composable
private fun UpdateTag(text: String) {
    Text(
        text.uppercase(Locale.US),
        style = MaterialTheme.typography.labelMedium,
        color = LocalMono.current.text,
    )
}

/** Stack labels and values so long diagnostics can wrap at large text sizes. */
@Composable
fun DetailLine(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMono.current
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = palette.muted)
        Spacer(Modifier.height(4.dp))
        Text(value, style = MaterialTheme.typography.labelLarge, color = palette.text)
    }
}
