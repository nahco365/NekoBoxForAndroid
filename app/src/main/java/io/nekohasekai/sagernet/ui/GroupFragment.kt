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
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.GroupType
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.*
import io.nekohasekai.sagernet.fmt.toUniversalLink
import io.nekohasekai.sagernet.group.GroupUpdater
import io.nekohasekai.sagernet.widget.QRCodeDialog
import moe.matsuri.nb4a.utils.Util
import moe.matsuri.nb4a.utils.toBytesString
import java.util.Calendar

class GroupFragment : ToolbarFragment(R.layout.layout_compose_page),
    Toolbar.OnMenuItemClickListener, GroupManager.Listener {

    private lateinit var rows: EditableRows<ProxyGroup>
    private lateinit var scope: CoroutineScope
    private var exportGroupId = 0L
    private var counts by mutableStateOf(emptyMap<Long, Long>())
    private var refreshJob: Job? = null
    private val progress = mutableStateMapOf<Long, Float>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        exportGroupId = savedInstanceState?.getLong("exportGroupId") ?: exportGroupId
        scope = viewLifecycleOwner.lifecycleScope
        toolbar.setTitle(R.string.menu_group)
        toolbar.inflateMenu(R.menu.add_group_menu)
        toolbar.setOnMenuItemClickListener(this)
        rows = EditableRows(requireActivity() as MainActivity, { it.id },
            { !it.ungrouped && it.id !in GroupUpdater.updating },
            { groups -> savePositions(groups.map { it.id }, SagerDatabase.groupDao::setPosition) },
            { groups -> runOnIoDispatcher { GroupManager.deleteGroup(groups) } })
        view.composePage { ManagedList(rows) { GroupCard(it) } }
        GroupManager.addListener(this)
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong("exportGroupId", exportGroupId)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        GroupManager.removeListener(this)
        rows.close()
        super.onDestroyView()
    }

    private fun refresh() {
        scope.launch {
            refreshJob?.cancel()
            refreshJob = launch {
                val (groups, sizes) = withContext(Dispatchers.IO) {
                    val groups = SagerDatabase.groupDao.allGroups()
                    groups to groups.associate { it.id to SagerDatabase.proxyDao.countByGroup(it.id) }
                }
                counts = sizes
                rows.replace(groups.filterNot { it.ungrouped && groups.size > 1 && sizes[it.id] == 0L })
                groups.forEach { syncProgress(it.id) }
            }
        }
    }

    private fun syncProgress(id: Long) {
        if (id !in GroupUpdater.updating) progress.remove(id)
        else progress[id] = GroupUpdater.progress[id]?.let {
            it.progress.toFloat() / it.max.coerceAtLeast(1)
        } ?: -1f
    }

    override suspend fun groupAdd(group: ProxyGroup) {
        refresh()
        if (group.type == GroupType.SUBSCRIPTION) onMainDispatcher { GroupUpdater.startUpdate(group, true) }
    }

    override suspend fun groupRemoved(groupId: Long) = refresh()
    override suspend fun groupUpdated(group: ProxyGroup) = refresh()
    override suspend fun groupUpdated(groupId: Long) {
        scope.launch {
            syncProgress(groupId)
            if (groupId !in progress) refresh()
        }
    }

    @Composable
    private fun GroupCard(group: ProxyGroup) {
        val subscription = group.type == GroupType.SUBSCRIPTION
        val value = progress[group.id]
        val size = counts[group.id] ?: 0L
        val status = when {
            !subscription && size == 0L -> stringResource(R.string.group_status_empty)
            !subscription -> stringResource(R.string.group_status_proxies, size)
            size == 0L -> stringResource(R.string.group_status_empty_subscription)
            else -> {
                val date = Calendar.getInstance().apply {
                    timeInMillis = (group.subscription?.lastUpdated ?: 0) * 1000L
                }
                val label = (date.get(Calendar.MONTH) + 1).toString() + " - " + date.get(Calendar.DAY_OF_MONTH)
                stringResource(R.string.group_status_proxies_subscription, size, label)
            }
        }
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(group.displayName(), style = MaterialTheme.typography.titleMedium)
                    Text(status, style = MaterialTheme.typography.bodySmall)
                }
                if (value == null && subscription) {
                    TextButton(onClick = { GroupUpdater.startUpdate(group, true) }) {
                        Text(stringResource(R.string.group_update))
                    }
                }
                if (value == null && !group.ungrouped) {
                    IconButton(onClick = {
                        startActivity(Intent(requireContext(), GroupSettingsActivity::class.java)
                            .putExtra(GroupSettingsActivity.EXTRA_GROUP_ID, group.id))
                    }) { Icon(painterResource(R.drawable.ic_image_edit), stringResource(R.string.edit)) }
                }
                Box {
                    var open by remember { mutableStateOf(false) }
                    IconButton(onClick = { open = true }) {
                        Icon(painterResource(R.drawable.ic_baseline_more_vert_24), stringResource(R.string.action_export))
                    }
                    DropdownMenu(open, onDismissRequest = { open = false }) {
                        val options = remember(subscription) {
                            buildList {
                                if (subscription) {
                                    add(R.string.share_subscription to R.id.action_universal_clipboard)
                                    add(R.string.share_qr_nfc to R.id.action_universal_qr)
                                }
                                add(R.string.action_export_clipboard to R.id.action_export_clipboard)
                                add(R.string.action_export_file to R.id.action_export_file)
                                add(R.string.clear_profiles to R.id.action_clear)
                            }
                        }
                        options.forEach { (label, id) ->
                            DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
                                open = false
                                action(group, id)
                            })
                        }
                    }
                }
            }
            val info = remember(group) { usage(group) }
            if (info.isNotBlank()) Text(info, style = MaterialTheme.typography.bodyMedium)
            if (value != null) {
                if (value < 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { value }, modifier = Modifier.fillMaxWidth())
            }
        }
    }

    private fun usage(group: ProxyGroup): String {
        val sub = group.subscription ?: return ""
        val fields = Regex("""(\w+)=(\d+)""").findAll(sub.subscriptionUserinfo.orEmpty())
            .associate { it.groupValues[1] to (it.groupValues[2].toLongOrNull() ?: 0L) }
        val used = if (sub.bytesUsed > 0) sub.bytesUsed else
            (fields["upload"] ?: 0L) + (fields["download"] ?: 0L)
        val left = if (sub.bytesUsed > 0) sub.bytesRemaining else (fields["total"] ?: 0L) - used
        return buildList {
            if (!sub.username.isNullOrBlank()) add(sub.username)
            if (left > 0) add(getString(R.string.subscription_traffic, used.toBytesString(), left.toBytesString()))
            else if (used > 0) add(getString(R.string.subscription_used, used.toBytesString()))
            fields["expire"]?.takeIf { it > 0 }?.let {
                add(getString(R.string.subscription_expire, Util.timeStamp2Text(it * 1000)))
            }
        }.joinToString("\n")
    }

    override fun onMenuItemClick(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_new_group -> {
                startActivity(Intent(context, GroupSettingsActivity::class.java))
            }

            R.id.action_update_all -> {
                MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.confirm)
                    .setMessage(R.string.update_all_subscription)
                    .setPositiveButton(R.string.yes) { _, _ ->
                        scope.launch {
                            withContext(Dispatchers.IO) { SagerDatabase.groupDao.allGroups() }
                                .filter { it.type == GroupType.SUBSCRIPTION }
                                .forEach { GroupUpdater.startUpdate(it, true) }
                        }
                    }
                    .setNegativeButton(R.string.no, null)
                    .show()
            }
        }
        return true
    }

    private suspend fun links(id: Long) = withContext(Dispatchers.IO) {
        SagerDatabase.proxyDao.getByGroup(id).joinToString("\n") { it.toStdLink(compact = true) }
    }

    private val exportProfiles =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { data ->
            if (data != null) scope.launch {
                val resolver = requireContext().contentResolver
                try {
                    val contents = links(exportGroupId)
                    withContext(Dispatchers.IO) {
                        checkNotNull(resolver.openOutputStream(data)).bufferedWriter().use { it.write(contents) }
                    }
                    snackbar(R.string.action_export_msg).show()
                } catch (e: Exception) {
                    ensureActive()
                    snackbar(e.readableMessage).show()
                }
            }
        }

    private fun export(text: String) {
        val success = SagerNet.trySetPrimaryClip(text)
        snackbar(if (success) R.string.action_export_msg else R.string.action_export_err).show()
    }

    private fun action(proxyGroup: ProxyGroup, id: Int) {
        when (id) {
            R.id.action_universal_qr -> {
                QRCodeDialog(
                    proxyGroup.toUniversalLink(), proxyGroup.displayName()
                ).showAllowingStateLoss(parentFragmentManager)
            }

            R.id.action_universal_clipboard -> {
                export(proxyGroup.toUniversalLink())
            }

            R.id.action_export_clipboard -> {
                scope.launch { export(links(proxyGroup.id)) }
            }

            R.id.action_export_file -> {
                exportGroupId = proxyGroup.id
                startFilesForResult(exportProfiles, "profiles_${proxyGroup.displayName()}.txt")
            }

            R.id.action_clear -> {
                MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.confirm)
                    .setMessage(R.string.clear_profiles_message)
                    .setPositiveButton(R.string.yes) { _, _ ->
                        runOnDefaultDispatcher {
                            GroupManager.clearGroup(proxyGroup.id)
                        }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }
}
