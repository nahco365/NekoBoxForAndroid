package io.nekohasekai.sagernet.ui.compose

import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.SagerDatabase
import kotlinx.coroutines.*
import io.nekohasekai.sagernet.ui.MainActivity
import io.nekohasekai.sagernet.widget.UndoSnackbarManager

internal fun View.composePage(content: @Composable () -> Unit) {
    findViewById<ComposeView>(R.id.page_content).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent { NekoTheme { Surface(Modifier.fillMaxSize()) { content() } } }
    }
}

internal class EditableRows<T>(
    activity: MainActivity,
    val id: (T) -> Long,
    val movable: (T) -> Boolean,
    val persistOrder: (List<T>) -> Unit,
    private val delete: (List<T>) -> Unit
) : UndoSnackbarManager.Interface<T> {
    val items = mutableStateListOf<T>()
    private val pending = mutableSetOf<Long>()
    private val snackbar = UndoSnackbarManager(activity, this)
    private var moved = false

    fun replace(rows: List<T>) {
        items.clear()
        items.addAll(rows.filterNot { id(it) in pending })
    }

    fun remove(item: T) {
        val index = items.indexOfFirst { id(it) == id(item) }
        if (index < 0 || !movable(item)) return
        pending.add(id(item))
        snackbar.remove(index to items.removeAt(index))
    }

    fun move(from: Int, to: Int): Boolean {
        if (from !in items.indices || to !in items.indices || from == to ||
            !movable(items[from]) || !movable(items[to])
        ) return false
        items.add(to, items.removeAt(from))
        moved = true
        return true
    }

    fun save() {
        if (moved) persistOrder(items.toList())
        moved = false
    }

    fun close() {
        save()
        snackbar.flush()
    }

    override fun undo(actions: List<Pair<Int, T>>) {
        actions.forEach { (index, item) ->
            pending.remove(id(item))
            items.add(index.coerceAtMost(items.size), item)
        }
    }

    override fun commit(actions: List<Pair<Int, T>>) {
        delete(actions.map { it.second })
    }
}

@Composable
internal fun <T> ManagedList(rows: EditableRows<T>, draw: @Composable (T) -> Unit) {
    val list = rememberLazyListState()
    val drag = remember(list) { RowDrag(list) }
    Box(Modifier.fillMaxSize().navigationBarsPadding()) {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize().then(
            drag.gesture(true, rows::move, rows::save) { i ->
                rows.items.getOrNull(i)?.takeIf(rows.movable)?.let(rows.id)
            }),
            contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 164.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(rows.items, key = { rows.id(it) }) { item ->
                val state = rememberSwipeToDismissBoxState()
                val enabled = rows.movable(item) && drag.key == null
                SwipeToDismissBox(
                    state, modifier = drag.item(rows.id(item)),
                    gesturesEnabled = enabled,
                    enableDismissFromStartToEnd = false,
                    enableDismissFromEndToStart = enabled,
                    onDismiss = { if (it == SwipeToDismissBoxValue.EndToStart) rows.remove(item) },
                    backgroundContent = {
                        Box(Modifier.fillMaxSize().padding(end = 16.dp), contentAlignment = Alignment.CenterEnd) {
                            Icon(painterResource(R.drawable.ic_action_delete), stringResource(R.string.delete),
                                tint = MaterialTheme.colorScheme.error)
                        }
                    }
                ) {
                    Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow) { draw(item) }
                }
            }
        }
        FastScroll(list, rows.items.size)
    }
}

// Only update the order column. A subscription or traffic update may have changed other fields.
private val writes = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

internal fun savePositions(ids: List<Long>, update: (Long, Long) -> Unit) {
    writes.launch {
        SagerDatabase.instance.runInTransaction {
            ids.forEachIndexed { index, id -> update(id, index + 1L) }
        }
    }
}

// Preserve the exchanged positions even when the visible list is sorted by delay or name.
internal fun saveProxyPositions(positions: Map<Long, Long>) {
    writes.launch {
        SagerDatabase.instance.runInTransaction {
            positions.forEach { (id, order) -> SagerDatabase.proxyDao.setPosition(id, order) }
        }
    }
}

internal fun setRuleEnabled(id: Long, enabled: Boolean) = writes.launch {
    SagerDatabase.rulesDao.setEnabled(id, enabled)
}
