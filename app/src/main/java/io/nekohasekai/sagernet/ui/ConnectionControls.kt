package io.nekohasekai.sagernet.ui

import android.text.format.Formatter
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import io.nekohasekai.sagernet.ui.compose.LocalDynamicColors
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
    val dynamic = LocalDynamicColors.current
    val colors = MaterialTheme.colorScheme
    val button = if (dynamic) colors.primary else Color(0xFFFA7098)
    val icon = if (dynamic) colors.onPrimary else Color.White
    val panel = if (dynamic) colors.surfaceContainerHighest else Color(0xFF312B42)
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
                drawPath(outline, lerp(button, panel, progress.phase(.10f, .53f)))
            }
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            Modifier.widthIn(max = 360.dp).fillMaxWidth()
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
                    color = button, contentColor = icon,
                    shadowElevation = 5.dp * (1 - spread),
                    border = if (spread > 0f) BorderStroke(4.dp * spread, icon) else null,
                    modifier = Modifier.size(56.dp + 10.dp * spread).testTag(prefix + "fab")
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
                DockStatus(state, prefix, open, test, Modifier.graphicsLayer {
                    alpha = progress.phase(.68f, 1f)
                    translationY = -12.dp.toPx() * (1 - alpha)
                })
            }
        }
    }
}

@Composable
private fun DockSpeed(rate: Long, upload: Boolean, modifier: Modifier) {
    val dynamic = LocalDynamicColors.current
    val colors = MaterialTheme.colorScheme
    val arrow = when {
        dynamic -> if (upload) colors.primary else colors.tertiary
        upload -> Color(0xFFFF94B4)
        else -> Color(0xFF90E6D0)
    }
    val speed = stringResource(R.string.speed, Formatter.formatFileSize(LocalContext.current, rate))
    Row(modifier, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Text(if (upload) "↑" else "↓", color = arrow)
        Spacer(Modifier.width(5.dp))
        Text(speed, color = if (dynamic) colors.onSurface else Color.White, style = MaterialTheme.typography.labelLarge,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DockStatus(state: ConnectionState, prefix: String, open: Boolean, test: () -> Unit, modifier: Modifier) {
    val dynamic = LocalDynamicColors.current
    val colors = MaterialTheme.colorScheme
    val foreground = if (dynamic) colors.onSurface else Color.White
    val latency = state.latency
    val status = when {
        state.testing -> stringResource(R.string.connection_test_testing)
        state.failed -> stringResource(R.string.connection_test_fail)
        latency != null -> stringResource(R.string.dock_success)
        else -> stringResource(R.string.vpn_connected)
    }
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        HorizontalDivider(Modifier.width(222.dp), color = foreground.copy(alpha = .15f))
        TextButton(onClick = test, enabled = open && !state.testing,
            modifier = Modifier.fillMaxWidth().testTag(prefix + "status")) {
            Text(status, color = foreground, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            if (latency != null && !state.testing && !state.failed) {
                Spacer(Modifier.width(24.dp))
                Surface(shape = CircleShape, color = if (dynamic) colors.primaryContainer else Color(0xFF4B445C)) {
                    Text("$latency ms", Modifier.padding(horizontal = 14.dp, vertical = 3.dp),
                        color = if (dynamic) colors.onPrimaryContainer else Color(0xFFFFB3CB), maxLines = 1)
                }
            }
        }
    }
}
