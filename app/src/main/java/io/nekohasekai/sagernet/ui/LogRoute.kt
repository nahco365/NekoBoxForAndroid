package io.nekohasekai.sagernet.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.*
import kotlinx.coroutines.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import libcore.Libcore
import moe.matsuri.nb4a.utils.SendLog

@Composable
internal fun LogRoute(activity: MainActivity, navigation: MainNavigation) {
    var lines by remember { mutableStateOf(emptyList<String>()) }
    var loading by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    fun read(clear: Boolean = false) {
        loading?.cancel()
        loading = scope.launch {
            try {
                lines = withContext(Dispatchers.IO) {
                    if (clear) {
                        Libcore.nekoLogClear()
                        Runtime.getRuntime().exec("/system/bin/logcat -c")
                        emptyList()
                    } else String(SendLog.getNekoLog(50 * 1024)).lines().asReversed()
                }
            } catch (e: Exception) {
                ensureActive()
                activity.snackbar(e.readableMessage).show()
            }
        }
    }

    LaunchedEffect(Unit) { read() }
    MainPageLayout(MainPage.Logs, navigation, actions = {
        IconButton(onClick = { read() }) {
            Icon(painterResource(R.drawable.ic_baseline_refresh_24), stringResource(R.string.group_update))
        }
        IconButton(onClick = { scope.launch(Dispatchers.IO) { SendLog.sendLog(activity, "NB4A") } }) {
            Icon(painterResource(R.drawable.baseline_send_24), stringResource(R.string.logcat))
        }
        IconButton(onClick = { read(clear = true) }) {
            Icon(painterResource(R.drawable.baseline_delete_sweep_24), stringResource(R.string.clear_logcat))
        }
    }) {
        val state = rememberLazyListState()
        LaunchedEffect(lines) { state.scrollToItem(0) }
        val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        SelectionContainer {
            LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), state,
                reverseLayout = true, contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 154.dp)) {
                items(lines) { line ->
                    val color = when {
                        "INFO[" in line || " [Info]" in line -> if (dark) Color(0xff86c166) else Color(0xff25632c)
                        "ERROR[" in line || " [Error]" in line -> MaterialTheme.colorScheme.error
                        "WARN[" in line || " [Warning]" in line -> if (dark) Color(0xffffbc75) else Color(0xff884900)
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    Text(line, color = color, fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
