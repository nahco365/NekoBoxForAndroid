package io.nekohasekai.sagernet.ui

import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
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

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ConnectionControls(state: ConnectionState, toggle: () -> Unit, test: () -> Unit,
    compact: Boolean = false) {
    if (!state.visible) return
    val service = state.service
    val enabled = service.canStop || service == State.Stopped
    val prefix = LocalContext.current.packageName + ":id/"
    val description = stringResource(if (service.canStop) R.string.stop else R.string.connect)
    if (compact) {
        val expanded = service.connected && state.expanded || state.testing || state.failed
        val status = when {
            state.testing -> "正在测试"
            state.failed -> "连接失败"
            state.latency != null -> "${state.latency} ms"
            service.connected -> "↑ ${Formatter.formatFileSize(LocalContext.current, state.tx)}  ↓ ${Formatter.formatFileSize(LocalContext.current, state.rx)}"
            else -> ""
        }
        Surface(
            onClick = toggle,
            enabled = enabled,
            shape = if (expanded) MaterialTheme.shapes.extraLarge else CircleShape,
            color = when {
                state.failed -> Color(0xFFD9434E)
                service.connected -> Color(0xFF1F9D57)
                else -> Color(0xFF4D4D52)
            },
            contentColor = Color.White,
            shadowElevation = 8.dp,
            modifier = Modifier.padding(bottom = 14.dp).width(if (expanded) 242.dp else 56.dp).height(56.dp)
                .testTag(prefix + "fab").semantics { contentDescription = description; role = Role.Button }
        ) {
            Row(Modifier.fillMaxSize().padding(horizontal = if (expanded) 8.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (expanded) Arrangement.SpaceBetween else Arrangement.Center) {
                if (expanded) {
                    Row(Modifier.weight(1f).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (state.testing) CircularProgressIndicator(Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
                        Text(status, Modifier.padding(start = if (state.testing) 8.dp else 0.dp),
                            style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Crossfade(service.connected, label = "connection") { active ->
                    Icon(painterResource(if (active) R.drawable.ic_service_active else R.drawable.ic_service_idle),
                        null, Modifier.size(26.dp))
                }
            }
        }
    } else {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().semantics { testTagsAsResourceId = true },
            horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(onClick = toggle, enabled = enabled,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                contentColor = Color.White,
                shadowElevation = 5.dp,
                modifier = Modifier.padding(vertical = 10.dp).size(56.dp).testTag(prefix + "fab")
                    .semantics { contentDescription = description; role = Role.Button }) {
                Box(contentAlignment = Alignment.Center) {
                    Crossfade(service.connected, label = "connection") { active ->
                        Icon(painterResource(if (active) R.drawable.ic_service_active else R.drawable.ic_service_idle),
                            null, Modifier.size(26.dp))
                    }
                    if (service == State.Connecting || service == State.Stopping) {
                        CircularProgressIndicator(Modifier.size(48.dp), color = LocalContentColor.current, strokeWidth = 3.dp)
                    }
                }
            }
            AnimatedVisibility(service.connected && state.expanded) {
                TrafficPanel(state, prefix, test)
            }
        }
    }
}

@Composable
private fun TrafficPanel(state: ConnectionState, prefix: String, test: () -> Unit) {
    val context = LocalContext.current
    val status = when {
        state.testing -> stringResource(R.string.connection_test_testing)
        state.latency != null -> stringResource(R.string.connection_test_probe_result, state.latency!!)
        else -> stringResource(R.string.vpn_connected)
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().testTag(prefix + "stats").semantics {
            if (state.testing) disabled()
        }) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                Text("\u25b2 " + stringResource(R.string.speed, Formatter.formatFileSize(context, state.tx)),
                    Modifier.testTag(prefix + "tx"), style = MaterialTheme.typography.labelLarge)
                Text("\u25bc " + stringResource(R.string.speed, Formatter.formatFileSize(context, state.rx)),
                    Modifier.testTag(prefix + "rx"), style = MaterialTheme.typography.labelLarge)
            }
            TextButton(onClick = test, enabled = !state.testing,
                modifier = Modifier.fillMaxWidth().testTag(prefix + "status")) {
                Text(status, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
