package io.nekohasekai.sagernet.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable
import android.provider.OpenableColumns
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jakewharton.processphoenix.ProcessPhoenix
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.Executable
import io.nekohasekai.sagernet.database.*
import io.nekohasekai.sagernet.database.preference.KeyValuePair
import io.nekohasekai.sagernet.database.preference.PublicDatabase
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import io.nekohasekai.sagernet.ui.compose.composePage
import kotlinx.coroutines.*
import io.nekohasekai.sagernet.databinding.LayoutImportBinding
import io.nekohasekai.sagernet.databinding.LayoutProgressBinding
import io.nekohasekai.sagernet.ktx.*
import kotlinx.coroutines.delay
import moe.matsuri.nb4a.utils.Util
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.*

private val backupFileNameFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")

private fun backupFileName() =
    "nekobox_backup_${LocalDateTime.now().format(backupFileNameFormatter)}.json"

class ToolsFragment : ToolbarFragment(R.layout.layout_compose_page) {
    private var exportFlags = 7

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("exportFlags", exportFlags)
        super.onSaveInstanceState(outState)
    }

    private val exportSettings =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) exportBackup(exportFlags, uri)
        }

    private fun exportBackup(flags: Int, uri: Uri?) {
        val resolver = requireContext().contentResolver
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val json = doBackup(flags and 1 != 0, flags and 2 != 0, flags and 4 != 0)
                    if (uri != null) {
                        checkNotNull(resolver.openOutputStream(uri)).bufferedWriter().use { it.write(json) }
                        null
                    } else File(app.cacheDir, backupFileName()).apply { writeText(json) }
                }
                if (file == null) snackbar(R.string.action_export_msg).show()
                else {
                    val send = Intent(Intent.ACTION_SEND).setType("application/json")
                        .setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        .putExtra(Intent.EXTRA_STREAM,
                            FileProvider.getUriForFile(app, BuildConfig.APPLICATION_ID + ".cache", file))
                    startActivity(Intent.createChooser(send, getString(R.string.share)))
                }
            } catch (e: Exception) {
                ensureActive()
                snackbar(e.readableMessage).show()
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        toolbar.setTitle(R.string.menu_tools)
        exportFlags = savedInstanceState?.getInt("exportFlags", 7) ?: exportFlags
        view.composePage {
            var warp by rememberSaveable { mutableStateOf(false) }
            if (warp) {
                androidx.activity.compose.BackHandler { warp = false }
                WarpConfiguration { warp = false }
                return@composePage
            }
            val pager = rememberPagerState { 2 }
            val scope = rememberCoroutineScope()
            Column {
                PrimaryTabRow(pager.currentPage) {
                    listOf(R.string.tools_network, R.string.backup).forEachIndexed { index, title ->
                        Tab(pager.currentPage == index,
                            onClick = { scope.launch { pager.animateScrollToPage(index) } },
                            text = { Text(stringResource(title)) })
                    }
                }
                HorizontalPager(pager, Modifier.weight(1f), verticalAlignment = Alignment.Top) { page ->
                    Column(Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState())
                        .padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (page == 0) {
                            WarpTool { warp = true }
                            HorizontalDivider()
                            Text(stringResource(R.string.stun_test), style = MaterialTheme.typography.titleLarge)
                            Text(stringResource(R.string.stun_test_summary))
                            Button(onClick = { startActivity(Intent(requireContext(), StunActivity::class.java)) }) {
                                Text(stringResource(R.string.start))
                            }
                        } else BackupOptions()
                        Spacer(Modifier.height(150.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun BackupOptions() {
        var flags by rememberSaveable { mutableIntStateOf(exportFlags) }
        Text(stringResource(R.string.backup), style = MaterialTheme.typography.titleLarge)
        listOf(R.string.backup_groups_and_configurations, R.string.backup_rules, R.string.backup_settings)
            .forEachIndexed { index, title ->
                val bit = 1 shl index
                val checked = flags and bit != 0
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(checked, role = Role.Checkbox) { flags = flags xor bit },
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked, null)
                    Text(stringResource(title), Modifier.padding(start = 12.dp))
                }
            }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(enabled = flags != 0, onClick = {
                exportFlags = flags
                startFilesForResult(exportSettings, backupFileName())
            }) { Text(stringResource(R.string.action_export)) }
            OutlinedButton(enabled = flags != 0, onClick = { exportBackup(flags, null) }) {
                Text(stringResource(R.string.share))
            }
        }
        Text(stringResource(R.string.backup_summary), style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        OutlinedButton(onClick = { startFilesForResult(importFile, "*/*") }) {
            Text(stringResource(R.string.action_import_file))
        }
        TextButton(onClick = ::confirmReset) {
            Text(stringResource(R.string.reset_settings), color = MaterialTheme.colorScheme.error)
        }
    }

    private fun confirmReset() {
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.confirm)
            .setMessage(R.string.reset_settings_message)
            .setNegativeButton(R.string.no, null)
            .setPositiveButton(R.string.yes) { _, _ ->
                DataStore.configurationStore.reset()
                triggerFullRestart(requireContext())
            }
            .show()
    }

    fun Parcelable.toBase64Str(): String {
        val parcel = Parcel.obtain()
        writeToParcel(parcel, 0)
        try {
            return Util.b64EncodeUrlSafe(parcel.marshall())
        } finally {
            parcel.recycle()
        }
    }

    fun doBackup(profile: Boolean, rule: Boolean, setting: Boolean): String {
        val out = JSONObject().apply {
            put("version", 1)
            if (profile) {
                put("profiles", JSONArray().apply {
                    SagerDatabase.proxyDao.getAll().forEach {
                        put(it.toBase64Str())
                    }
                })

                put("groups", JSONArray().apply {
                    SagerDatabase.groupDao.allGroups().forEach {
                        put(it.toBase64Str())
                    }
                })
            }
            if (rule) {
                put("rules", JSONArray().apply {
                    SagerDatabase.rulesDao.allRules().forEach {
                        put(it.toBase64Str())
                    }
                })
            }
            if (setting) {
                put("settings", JSONArray().apply {
                    PublicDatabase.kvPairDao.all().forEach {
                        put(it.toBase64Str())
                    }
                })
            }
        }
        return out.toStringPretty()
    }

    val importFile = registerForActivityResult(ActivityResultContracts.GetContent()) { file ->
        if (file != null) {
            runOnDefaultDispatcher {
                startImport(file)
            }
        }
    }

    suspend fun startImport(file: Uri) {
        val fileName = requireContext().contentResolver.query(file, null, null, null, null)
            ?.use { cursor ->
                cursor.moveToFirst()
                cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME).let(cursor::getString)
            }
            ?.takeIf { it.isNotBlank() } ?: file.pathSegments.last()
            .substringAfterLast('/')
            .substringAfter(':')

        if (!fileName.endsWith(".json")) {
            onMainDispatcher {
                snackbar(getString(R.string.backup_not_file, fileName)).show()
            }
            return
        }

        suspend fun invalid() = onMainDispatcher {
            onMainDispatcher {
                snackbar(getString(R.string.invalid_backup_file)).show()
            }
        }

        val content = try {
            JSONObject((requireContext().contentResolver.openInputStream(file) ?: return).use {
                it.bufferedReader().readText()
            })
        } catch (e: Exception) {
            Logs.w(e)
            invalid()
            return
        }
        val version = content.optInt("version", 0)
        if (version < 1 || version > 1) {
            invalid()
            return
        }

        onMainDispatcher {
            val import = LayoutImportBinding.inflate(layoutInflater)
            if (!content.has("profiles")) {
                import.backupConfigurations.isVisible = false
            }
            if (!content.has("rules")) {
                import.backupRules.isVisible = false
            }
            if (!content.has("settings")) {
                import.backupSettings.isVisible = false
            }
            MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.backup_import)
                .setView(import.root)
                .setPositiveButton(R.string.backup_import) { _, _ ->
                    SagerNet.stopService()

                    val binding = LayoutProgressBinding.inflate(layoutInflater)
                    binding.content.text = getString(R.string.backup_importing)
                    val dialog = AlertDialog.Builder(requireContext())
                        .setView(binding.root)
                        .setCancelable(false)
                        .show()
                    runOnDefaultDispatcher {
                        runCatching {
                            finishImport(
                                content,
                                import.backupConfigurations.isChecked,
                                import.backupRules.isChecked,
                                import.backupSettings.isChecked
                            )
                            triggerFullRestart(requireContext())
                        }.onFailure {
                            Logs.w(it)
                            onMainDispatcher {
                                alert(it.readableMessage).tryToShow()
                            }
                        }

                        onMainDispatcher {
                            dialog.dismiss()
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    fun finishImport(
        content: JSONObject, profile: Boolean, rule: Boolean, setting: Boolean
    ) {
        if (profile && content.has("profiles")) {
            val profiles = mutableListOf<ProxyEntity>()
            val jsonProfiles = content.getJSONArray("profiles")
            for (i in 0 until jsonProfiles.length()) {
                val data = Util.b64Decode(jsonProfiles[i] as String)
                val parcel = Parcel.obtain()
                parcel.unmarshall(data, 0, data.size)
                parcel.setDataPosition(0)
                profiles.add(ProxyEntity.CREATOR.createFromParcel(parcel))
                parcel.recycle()
            }
            SagerDatabase.proxyDao.reset()
            SagerDatabase.proxyDao.insert(profiles)

            val groups = mutableListOf<ProxyGroup>()
            val jsonGroups = content.getJSONArray("groups")
            for (i in 0 until jsonGroups.length()) {
                val data = Util.b64Decode(jsonGroups[i] as String)
                val parcel = Parcel.obtain()
                parcel.unmarshall(data, 0, data.size)
                parcel.setDataPosition(0)
                groups.add(ProxyGroup.CREATOR.createFromParcel(parcel))
                parcel.recycle()
            }
            SagerDatabase.groupDao.reset()
            SagerDatabase.groupDao.insert(groups)
        }
        if (rule && content.has("rules")) {
            val rules = mutableListOf<RuleEntity>()
            val jsonRules = content.getJSONArray("rules")
            for (i in 0 until jsonRules.length()) {
                val data = Util.b64Decode(jsonRules[i] as String)
                val parcel = Parcel.obtain()
                parcel.unmarshall(data, 0, data.size)
                parcel.setDataPosition(0)
                rules.add(ParcelizeBridge.create(parcel, RuleEntity.CREATOR))
                parcel.recycle()
            }
            SagerDatabase.rulesDao.reset()
            SagerDatabase.rulesDao.insert(rules)
        }
        if (setting && content.has("settings")) {
            val settings = mutableListOf<KeyValuePair>()
            val jsonSettings = content.getJSONArray("settings")
            for (i in 0 until jsonSettings.length()) {
                val data = Util.b64Decode(jsonSettings[i] as String)
                val parcel = Parcel.obtain()
                parcel.unmarshall(data, 0, data.size)
                parcel.setDataPosition(0)
                settings.add(KeyValuePair.CREATOR.createFromParcel(parcel))
                parcel.recycle()
            }
            PublicDatabase.kvPairDao.reset()
            PublicDatabase.kvPairDao.insert(settings)
        }
    }

}
