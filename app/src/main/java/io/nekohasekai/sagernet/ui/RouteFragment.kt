package io.nekohasekai.sagernet.ui

import android.os.Bundle
import android.view.MenuItem
import android.view.View
import androidx.appcompat.widget.Toolbar
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.*
import io.nekohasekai.sagernet.ui.compose.*
import kotlinx.coroutines.*
import android.content.Intent
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.database.*

class RouteFragment : ToolbarFragment(R.layout.layout_compose_page),
    Toolbar.OnMenuItemClickListener, ProfileManager.RuleListener {

    private lateinit var scope: CoroutineScope
    private lateinit var rows: EditableRows<RuleEntity>
    private var targets by mutableStateOf(emptyMap<Long, String>())
    private var refreshing = false
    private var queued = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        scope = viewLifecycleOwner.lifecycleScope
        toolbar.setTitle(R.string.menu_route)
        toolbar.inflateMenu(R.menu.add_route_menu)
        toolbar.setOnMenuItemClickListener(this)
        rows = EditableRows(requireActivity() as MainActivity, { it.id }, { true }, { rules ->
            savePositions(rules.map { it.id }, SagerDatabase.rulesDao::setPosition)
            needReload()
        }, { rules -> runOnIoDispatcher { ProfileManager.deleteRules(rules) } })
        view.composePage {
            Column {
                TextButton(onClick = {
                    requireContext().launchCustomTab("https://matsuridayo.github.io/nb4a-route/")
                }) { Text(stringResource(R.string.route_warn)) }
                ManagedList(rows) { rule ->
                    fun toggle() {
                        val index = rows.items.indexOfFirst { it.id == rule.id }
                        if (index < 0) return
                        val updated = rows.items[index].copy(enabled = !rows.items[index].enabled)
                        rows.items[index] = updated
                        val write = setRuleEnabled(updated.id, updated.enabled)
                        scope.launch { write.join(); needReload() }
                    }
                    Surface(onClick = { toggle() }, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(rule.displayName(), style = MaterialTheme.typography.titleMedium)
                                Text(rule.mkSummary(), style = MaterialTheme.typography.bodySmall)
                                Text(targets[rule.id].orEmpty(), color = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = {
                                startActivity(Intent(requireContext(), RouteSettingsActivity::class.java)
                                    .putExtra(RouteSettingsActivity.EXTRA_ROUTE_ID, rule.id))
                            }) {
                                Icon(painterResource(R.drawable.ic_image_edit), stringResource(R.string.edit))
                            }
                            Switch(rule.enabled, onCheckedChange = { toggle() })
                        }
                    }
                }
            }
        }
        refreshing = false
        ProfileManager.addListener(this)
        reload()
    }

    // Default rule creation also emits onAdd callbacks. Coalesce them into one follow-up read.
    private fun reload(changed: Boolean = false) {
        scope.launch {
            if (changed) needReload()
            if (refreshing) {
                queued = true
                return@launch
            }
            refreshing = true
            try {
                do {
                    queued = false
                    val (rules, labels) = withContext(Dispatchers.IO) {
                        val rules = ProfileManager.getRules()
                        rules to rules.associate { it.id to it.displayOutbound() }
                    }
                    targets = labels
                    rows.replace(rules)
                } while (queued)
            } finally {
                refreshing = false
            }
        }
    }

    override suspend fun onAdd(rule: RuleEntity) = reload(true)
    override suspend fun onUpdated(rule: RuleEntity) = reload(true)
    override suspend fun onRemoved(ruleId: Long) = reload(true)
    override suspend fun onCleared() = reload(true)

    override fun onDestroyView() {
        ProfileManager.removeListener(this)
        rows.close()
        super.onDestroyView()
    }

    override fun onMenuItemClick(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_new_route -> {
                startActivity(Intent(context, RouteSettingsActivity::class.java))
            }
            R.id.action_reset_route -> {
                MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.confirm)
                    .setMessage(R.string.clear_profiles_message)
                    .setPositiveButton(R.string.yes) { _, _ ->
                        runOnDefaultDispatcher {
                            SagerDatabase.rulesDao.reset()
                            DataStore.rulesFirstCreate = false
                            reload(true)
                        }
                    }
                    .setNegativeButton(R.string.no, null)
                    .show()
            }
            R.id.action_manage_assets -> {
                startActivity(Intent(requireContext(), AssetsActivity::class.java))
            }
        }
        return true
    }
}
