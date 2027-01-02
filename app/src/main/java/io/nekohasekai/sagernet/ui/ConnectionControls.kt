package io.nekohasekai.sagernet.ui

import android.text.format.Formatter
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.BaseService.State
import io.nekohasekai.sagernet.ktx.readableMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ConnectionState {
    var service by mutableStateOf(State.Idle)
        private set
    var visible by mutableStateOf(true)
    var expanded by mutableStateOf(true)
    var tx by mutableLongStateOf(0)
    var rx by mutableLongStateOf(0)
    var latency by mutableStateOf<Int?>(null)
        private set
    var testing by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var probe: Job? = null

    fun update(next: State) {
        if (next == service) return
        service = next
        probe?.cancel()
        testing = false
        failed = false
        latency = null
        expanded = true
        tx = 0
        rx = 0
    }

    fun test(activity: MainActivity) {
        if (!service.connected || testing) return
        testing = true
        failed = false
        latency = null
        probe = activity.lifecycleScope.launch {
            try {
                latency = withContext(Dispatchers.IO) { activity.urlTest() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                latency = null
                failed = true
                activity.snackbar(activity.getString(R.string.connection_test_error, e.readableMessage)).show()
            } finally {
                if (probe == coroutineContext[Job]) testing = false
            }
        }
    }
}

private fun Float.phase(start: Float, end: Float): Float {
    val t = ((this - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ConnectionControls(state: ConnectionState, toggle: () -> Unit, test: () -> Unit) {
    if (!state.visible) return
    val service = state.service
    val enabled = service.canStop || service == State.Stopped
    val prefix = LocalContext.current.packageName + ":id/"
    val description = stringResource(if (service.canStop) R.string.stop else R.string.connect)
    val connected = state.service.connected
    val open = connected && state.expanded
    val progress by animateFloatAsState(
        if (open) 1f else 0f,
        tween(if (open) 600 else 440, easing = LinearEasing), label = "connectionDock"
    )
    val spread = progress.phase(.04f, .60f)
    val drop = progress.phase(.42f, .94f)
    val buttonRadius = 28.dp + 1.dp * spread
    val gap = 4.dp * spread
    val colors = MaterialTheme.colorScheme
    val panel = colors.primary
    val icon = colors.onPrimary
    // Paint through the system bar inset. Only the controls have a width limit.
    Box(
        Modifier.fillMaxWidth().semantics { testTagsAsResourceId = true }
            .drawBehind {
                if (spread == 0f) return@drawBehind
                val radius = 28.dp.toPx()
                val half = radius + (size.width / 2 - radius) * spread
                val top = 10.dp.toPx()
                val bottom = top + 2 * radius
                val edge = bottom + (size.height - bottom) * drop
                val corner = CornerRadius(radius)
                val base = CornerRadius(radius * (1 - drop))
                val outline = Path().apply {
                    addRoundRect(RoundRect(
                        size.width / 2 - half, top, size.width / 2 + half, edge,
                        corner, corner, base, base
                    ))
                }
                // Cut the panel itself so the list stays visible through the ring.
                val hole = Path().apply {
                    addOval(Rect(Offset(size.width / 2, top + radius), (buttonRadius + gap).toPx()))
                }
                drawPath(Path.combine(PathOperation.Difference, outline, hole), panel)
            },
        contentAlignment = Alignment.TopCenter
    ) {
        // One ripple for both rows, including the latency badge and tablet margins.
        // Only the airplane above this layer handles its own taps.
        if (progress > .42f) {
            val testLabel = stringResource(R.string.connection_test)
            Spacer(
                Modifier.matchParentSize()
                    .padding(top = 10.dp)
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .semantics { contentDescription = testLabel }
                    .clickable(enabled = open && !state.testing, role = Role.Button, onClick = test)
            )
        }
        Column(
            Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                .widthIn(max = 360.dp).fillMaxWidth()
                .height(76.dp + 48.dp * progress.phase(.03f, .65f)),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.fillMaxWidth().height(76.dp), contentAlignment = Alignment.Center) {
                if (progress > .42f) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 6.dp)
                            .graphicsLayer { alpha = progress.phase(.42f, .68f) }
                            .testTag(prefix + "stats"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DockSpeed(state.tx, true, Modifier.weight(1f).testTag(prefix + "tx"))
                        Spacer(Modifier.width(72.dp))
                        DockSpeed(state.rx, false, Modifier.weight(1f).testTag(prefix + "rx"))
                    }
                }
                Surface(
                    onClick = toggle, enabled = enabled, shape = CircleShape,
                    color = panel, contentColor = icon,
                    shadowElevation = 5.dp * (1 - spread),
                    modifier = Modifier.size(buttonRadius * 2f).testTag(prefix + "fab")
                        .semantics { contentDescription = description; role = Role.Button }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Crossfade(connected, label = "connection") { active ->
                            Icon(painterResource(if (active) R.drawable.ic_service_busy else R.drawable.ic_service_idle),
                                null, Modifier.size(26.dp))
                        }
                        if (state.service == State.Connecting || state.service == State.Stopping) {
                            CircularProgressIndicator(Modifier.size(48.dp), color = icon, strokeWidth = 3.dp)
                        }
                    }
                }
            }
            if (progress > .68f) {
                DockStatus(state, prefix, Modifier.graphicsLayer {
                    alpha = progress.phase(.68f, 1f)
                    translationY = -12.dp.toPx() * (1 - alpha)
                })
            }
        }
    }
}

@Composable
private fun DockSpeed(rate: Long, upload: Boolean, modifier: Modifier) {
    val foreground = MaterialTheme.colorScheme.onPrimary
    val speed = stringResource(R.string.speed, Formatter.formatFileSize(LocalContext.current, rate))
    Row(modifier, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Text(if (upload) "↑" else "↓", color = foreground)
        Spacer(Modifier.width(5.dp))
        Text(speed, color = foreground, style = MaterialTheme.typography.labelLarge,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DockStatus(state: ConnectionState, prefix: String, modifier: Modifier) {
    val foreground = MaterialTheme.colorScheme.onPrimary
    val latency = state.latency
    val status = when {
        state.testing -> stringResource(R.string.connection_test_testing)
        state.failed -> stringResource(R.string.connection_test_fail)
        latency != null -> stringResource(R.string.dock_success)
        else -> stringResource(R.string.vpn_connected)
    }
    Row(
        modifier.fillMaxWidth().height(48.dp).testTag(prefix + "status")
            .padding(ButtonDefaults.TextButtonContentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val labelStyle = MaterialTheme.typography.labelLarge
        Text(status, color = foreground, style = labelStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false))
        if (latency != null && !state.testing && !state.failed) {
            Spacer(Modifier.width(24.dp))
            Text("$latency ms", Modifier.background(foreground.copy(alpha = .12f), CircleShape)
                .padding(horizontal = 14.dp, vertical = 3.dp),
                color = foreground, style = labelStyle, maxLines = 1)
        }
    }
}
