package io.nekohasekai.sagernet.ui.profile

import android.annotation.SuppressLint
import android.content.DialogInterface
import android.content.Intent
import android.os.Build
import android.os.Bundle
import io.nekohasekai.sagernet.ui.protocol.ProtocolEditors
import android.os.Parcel
import android.os.Parcelable
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.component1
import androidx.activity.result.component2
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.LayoutRes
import androidx.appcompat.app.AlertDialog
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceDataStore
import androidx.preference.PreferenceFragmentCompat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.github.shadowsocks.plugin.Empty
import com.github.shadowsocks.plugin.fragment.AlertDialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.*
import io.nekohasekai.sagernet.R as AppR
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupManager
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.databinding.LayoutGroupItemBinding
import io.nekohasekai.sagernet.fmt.AbstractBean
import io.nekohasekai.sagernet.ktx.*
import io.nekohasekai.sagernet.ui.ThemedActivity
import io.nekohasekai.sagernet.ui.compose.NekoTheme
import io.nekohasekai.sagernet.ui.protocol.ProtocolCatalog
import io.nekohasekai.sagernet.ui.protocol.OutboundFields
import io.nekohasekai.sagernet.ui.protocol.OpenVpnPicker
import moe.matsuri.nb4a.proxy.config.ConfigSettingActivity
import io.nekohasekai.sagernet.ui.protocol.OutboundTemplate
import io.nekohasekai.sagernet.widget.ListListener
import kotlin.properties.Delegates

@Suppress("UNCHECKED_CAST")
abstract class ProfileSettingsActivity<T : AbstractBean>(
    @LayoutRes resId: Int = AppR.layout.layout_config_settings,
) : ThemedActivity(resId), OnPreferenceDataStoreChangeListener {

    class UnsavedChangesDialogFragment : AlertDialogFragment<Empty, Empty>() {
        override fun AlertDialog.Builder.prepare(listener: DialogInterface.OnClickListener) {
            setTitle(AppR.string.unsaved_changes_prompt)
            setPositiveButton(AppR.string.yes) { _, _ ->
                runOnDefaultDispatcher {
                    (requireActivity() as ProfileSettingsActivity<*>).saveAndExit()
                }
            }
            setNegativeButton(AppR.string.no) { _, _ ->
                requireActivity().finish()
            }
            setNeutralButton(android.R.string.cancel, null)
        }
    }

    data class ProfileIdArg(val profileId: Long, val groupId: Long) : Parcelable {
        override fun describeContents() = 0

        override fun writeToParcel(dest: Parcel, flags: Int) {
            dest.writeLong(profileId)
            dest.writeLong(groupId)
        }

        companion object CREATOR : Parcelable.Creator<ProfileIdArg> {
            override fun createFromParcel(source: Parcel) = ProfileIdArg(
                source.readLong(),
                source.readLong(),
            )

            override fun newArray(size: Int) = arrayOfNulls<ProfileIdArg>(size)
        }
    }
    class DeleteConfirmationDialogFragment : AlertDialogFragment<ProfileIdArg, Empty>() {
        override fun AlertDialog.Builder.prepare(listener: DialogInterface.OnClickListener) {
            setTitle(AppR.string.delete_confirm_prompt)
            setPositiveButton(AppR.string.yes) { _, _ ->
                runOnDefaultDispatcher {
                    ProfileManager.deleteProfile(arg.groupId, arg.profileId)
                }
                requireActivity().finish()
            }
            setNegativeButton(AppR.string.no, null)
        }
    }

    companion object {
        const val EXTRA_PROFILE_ID = "id"
        const val EXTRA_IS_SUBSCRIPTION = "sub"
    }

    abstract fun createEntity(): T
    abstract fun T.init()
    abstract fun T.serialize()

    val proxyEntity by lazy { SagerDatabase.proxyDao.getById(DataStore.editingId) }
    protected var isSubscription by Delegates.notNull<Boolean>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setSupportActionBar(findViewById(AppR.id.toolbar))
        supportActionBar?.apply {
            setTitle(AppR.string.profile_config)
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(AppR.drawable.ic_navigation_close)
        }

        if (savedInstanceState == null) {
            val editingId = intent.getLongExtra(EXTRA_PROFILE_ID, 0L)
            isSubscription = intent.getBooleanExtra(EXTRA_IS_SUBSCRIPTION, false)
            DataStore.editingId = editingId
            runOnDefaultDispatcher {
                if (editingId == 0L) {
                    DataStore.editingGroup = DataStore.selectedGroupForImport()
                    createEntity().applyDefaultValues().init()
                } else {
                    if (proxyEntity == null) {
                        onMainDispatcher {
                            finish()
                        }
                        return@runOnDefaultDispatcher
                    }
                    DataStore.editingGroup = proxyEntity!!.groupId
                    (proxyEntity!!.requireBean() as T).init()
                }

                onMainDispatcher {
                    supportFragmentManager.beginTransaction()
                        .replace(AppR.id.settings, MyPreferenceFragmentCompat())
                        .commit()
                }
            }


        }

        onBackPressedDispatcher.addCallback(this) {
            if (DataStore.dirty) {
                UnsavedChangesDialogFragment().apply { key() }
                    .show(supportFragmentManager, null)
            } else {
                finish()
            }
        }

    }

    open suspend fun saveAndExit() {

        val editingId = DataStore.editingId
        if (editingId == 0L) {
            val editingGroup = DataStore.editingGroup
            ProfileManager.createProfile(editingGroup, createEntity().apply { serialize() })
        } else {
            if (proxyEntity == null) {
                finish()
                return
            }
            if (proxyEntity!!.id == DataStore.selectedProxy) {
                SagerNet.stopService()
            }
            ProfileManager.updateProfile(proxyEntity!!.apply { (requireBean() as T).serialize() })
        }
        finish()

    }

    val child by lazy { supportFragmentManager.findFragmentById(AppR.id.settings) as MyPreferenceFragmentCompat }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(AppR.menu.profile_config_menu, menu)
        menu.findItem(AppR.id.action_move)?.apply {
            if (DataStore.editingId != 0L // not new profile
                && SagerDatabase.groupDao.getById(DataStore.editingGroup)?.type == GroupType.BASIC // not in subscription group
                && SagerDatabase.groupDao.allGroups()
                    .filter { it.type == GroupType.BASIC }.size > 1 // have other basic group
            ) isVisible = true
        }
        menu.findItem(AppR.id.action_create_shortcut)?.apply {
            if (Build.VERSION.SDK_INT >= 26 && DataStore.editingId != 0L) {
                isVisible = true // not new profile
            }
        }
        // shared menu item
        menu.findItem(AppR.id.action_custom_outbound_json)?.isVisible = true
        menu.findItem(AppR.id.action_custom_config_json)?.isVisible = true
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem) = child.onOptionsItemSelected(item)

    override fun onSupportNavigateUp(): Boolean {
        if (!super.onSupportNavigateUp()) finish()
        return true
    }

    override fun onDestroy() {
        DataStore.profileCacheStore.unregisterChangeListener(this)
        super.onDestroy()
    }

    override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
        if (key != Key.PROFILE_DIRTY) {
            DataStore.dirty = true
        }
    }

    abstract fun PreferenceFragmentCompat.createPreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    )

    open fun PreferenceFragmentCompat.viewCreated(view: View, savedInstanceState: Bundle?) {
    }

    open fun PreferenceFragmentCompat.displayPreferenceDialog(preference: Preference): Boolean {
        return false
    }

    class MyPreferenceFragmentCompat : PreferenceFragmentCompat() {

        var activity: ProfileSettingsActivity<*>? = null

        private val booleanKeys = setOf("allowInsecure", "sUoT", "enableMux", "muxPadding", "enableECH",
            "serverAllowInsecure", "serverDisableMtuDiscovery", "serverDisableSNI", "serverReduceRTT",
            "isOutboundOnly")
        private val integerKeys = setOf("serverPort", "serverPorts", "alterId", "packetEncoding", "wsMaxEarlyData",
            "muxType", "muxConcurrency", "version", "serverProtocolInt", "serverUploadSpeed",
            "serverDownloadSpeed", "serverStreamReceiveWindow", "serverConnectionReceiveWindow",
            "serverHopInterval", "serverInsecureConcurrency", "serverMTU", "mtu")

        private fun choiceOptions(type: String?, key: String): List<Pair<String, String>> = when (key) {
            "serverProtocolInt" -> if (type == "socks") listOf("SOCKS4" to "0", "SOCKS4A" to "1", "SOCKS5" to "2") else emptyList()
            "method" -> listOf("2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm", "2022-blake3-chacha20-poly1305",
                "none", "aes-128-gcm", "aes-192-gcm", "aes-256-gcm", "chacha20-ietf-poly1305",
                "xchacha20-ietf-poly1305").map { it to it }
            "type" -> listOf("tcp", "ws", "http", "quic", "grpc", "httpupgrade").map { it to it }
            "encryption" -> listOf("chacha20-poly1305", "aes-128-gcm", "auto", "none", "zero").map { it to it }
            "security" -> listOf("none", "tls").map { it to it }
            "serverNetwork" -> if (type == "trojan-go") listOf("none" to "none", "WebSocket" to "ws") else emptyList()
            "serverEncryption" -> if (type == "trojan-go") listOf("none" to "none", "Shadowsocks" to "ss") else emptyList()
            "serverProtocol" -> when (type) {
                "naive" -> listOf("HTTPS" to "https", "QUIC" to "quic")
                "mieru" -> listOf("TCP" to "TCP", "UDP" to "UDP")
                "hysteria" -> listOf("UDP" to "0", "FakeTCP" to "1", "WeChat Video" to "2")
                else -> emptyList()
            }
            "serverAuthType" -> when (type) {
                "ssh" -> listOf("None" to "0", "Password" to "1", "Public key" to "2")
                "hysteria" -> listOf("None" to "0", "String" to "1", "Base64" to "2")
                else -> emptyList()
            }
            "protocolVersion" -> if (type == "hysteria") listOf("1" to "1", "2" to "2") else emptyList()
            "version" -> if (type == "shadowtls") listOf("1" to "1", "2" to "2") else emptyList()
            "udpRelayMode" -> listOf("native" to "native", "quic" to "quic", "none" to "none")
            "congestionController" -> listOf("cubic", "bbr", "reno").map { it to it }
            "utlsFingerprint" -> listOf("unsafe", "chrome", "firefox", "safari", "ios", "android", "edge", "random").map { it to it }
            "packetEncoding" -> listOf("none" to "0", "packet" to "1", "xudp" to "2")
            else -> emptyList()
        }

        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
            val owner = this
            activity = requireActivity() as ProfileSettingsActivity<*>
            val root = super.onCreateView(inflater, container, state) as ViewGroup
            root.findViewById<View>(androidx.preference.R.id.recycler_view)?.isVisible = false
            val compose = ComposeView(requireContext()).apply {
                setContent {
                    NekoTheme { DynamicProtocolForm(owner) }
                }
            }
            root.addView(compose, ViewGroup.LayoutParams(-1, -1))
            return root
        }

        @Composable
        private fun DynamicProtocolForm(owner: MyPreferenceFragmentCompat) {
            val current = owner.activity ?: return
            val filename = current.intent.getStringExtra(ProtocolEditors.EXTRA_NATIVE)
            val spec = filename?.let { ProtocolCatalog.snapshot().entries.firstOrNull { s -> s.filename == it } }
            val keys = spec?.fieldOrder.orEmpty().ifEmpty { listOf("profileName", "serverAddress", "serverPort") }
            val values = remember { mutableStateMapOf<String, String>().apply {
                keys.forEach { key ->
                    put(key, if (key in booleanKeys) DataStore.profileCacheStore.getBoolean(key, false).toString()
                    else if (key in integerKeys) DataStore.profileCacheStore.getInt(key, 0).toString()
                    else DataStore.profileCacheStore.getString(key) ?: "")
                }
            } }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val json = values["serverConfig"].orEmpty()
                var importRevision by remember { mutableIntStateOf(0) }
                val form = if (spec?.type == "config" && values["isOutboundOnly"] == "true")
                    OutboundTemplate.typeOf(json)?.let { ProtocolEditors.templates[it] } else null
                val initial = form?.let { runCatching { it.values(json) }.getOrNull() }
                Text(form?.title ?: spec?.title?.removePrefix("@string/")?.replace('_', ' ') ?: "Protocol",
                    style = MaterialTheme.typography.titleLarge)
                if (form?.type == "openvpn-client" && current is ConfigSettingActivity) {
                    OpenVpnPicker { imported ->
                        current.replaceDraft(imported)
                        values["serverConfig"] = imported
                        importRevision++
                    }
                }
                keys.forEach { key ->
                    if (!visible(spec?.type, key, values)) return@forEach
                    if (form != null && initial != null && key == "isOutboundOnly") return@forEach
                    if (form != null && initial != null && key == "serverConfig") {
                        androidx.compose.runtime.key(json, importRevision) {
                            val update: (Map<String, String>) -> Unit = { changed ->
                                (current as ConfigSettingActivity).updateDraft(form, changed)
                            }
                            if (form.type == "usque") {
                                io.nekohasekai.sagernet.ui.WarpNodeEditor(form, initial, update)
                            } else OutboundFields(form, initial, onCancel = null, onApply = update)
                        }
                        return@forEach
                    }
                    val value = values[key] ?: ""
                    if (key in booleanKeys) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(key.humanLabel(), Modifier.padding(top = 12.dp))
                            Switch(value == "true", { val v = it.toString(); values[key] = v; DataStore.profileCacheStore.putBoolean(key, it); DataStore.dirty = true })
                        }
                    } else if (choiceOptions(spec?.type, key).isNotEmpty()) {
                        val options = choiceOptions(spec?.type, key)
                        var expanded by remember(key) { mutableStateOf(false) }
                        Box(Modifier.fillMaxWidth()) {
                            OutlinedTextField(options.firstOrNull { it.second == value }?.first ?: value,
                                {}, Modifier.fillMaxWidth(), label = { Text(key.humanLabel()) }, readOnly = true,
                                trailingIcon = { Text("▾") })
                            DropdownMenu(expanded, { expanded = false }) {
                                options.forEach { (label, selected) ->
                                    DropdownMenuItem(text = { Text(label) }, onClick = {
                                        values[key] = selected
                                        if (key in integerKeys) DataStore.profileCacheStore.putInt(key, selected.toIntOrNull() ?: 0)
                                        else DataStore.profileCacheStore.putString(key, selected)
                                        DataStore.dirty = true
                                        expanded = false
                                    })
                                }
                            }
                            Spacer(Modifier.matchParentSize().clickable { expanded = true })
                        }
                    } else {
                        OutlinedTextField(value, { v ->
                            values[key] = v
                            if (key in integerKeys) DataStore.profileCacheStore.putInt(key, v.toIntOrNull() ?: 0)
                            else DataStore.profileCacheStore.putString(key, v)
                            DataStore.dirty = true
                        }, Modifier.fillMaxWidth(), label = { Text(key.humanLabel()) },
                            singleLine = key !in setOf("serverCertificates", "certificates", "serverHeaders", "serverPrivateKey", "serverConfig", "echConfig"),
                            visualTransformation = if (key.contains("password", true) || key == "privateKey") PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                            keyboardOptions = KeyboardOptions(keyboardType = if (key in integerKeys) KeyboardType.Number else KeyboardType.Text))
                    }
                }
            }
        }

        private fun String.humanLabel() = replace(Regex("([a-z])([A-Z])"), "$1 $2").replaceFirstChar { it.uppercase() }

        private fun visible(type: String?, key: String, values: Map<String, String>): Boolean {
            if (type in setOf("vmess", "vless", "trojan", "http")) {
                val network = values["type"]
                if (key in setOf("host", "path", "wsMaxEarlyData", "earlyDataHeaderName"))
                    return network in setOf("ws", "http", "grpc", "httpupgrade")
                if (key in setOf("security", "sni", "alpn", "certificates", "allowInsecure", "utlsFingerprint",
                        "realityPubKey", "realityShortId", "enableECH"))
                    return values["security"] == "tls"
                if (key in setOf("muxType", "muxConcurrency", "muxPadding")) return values["enableMux"] == "true"
                if (key == "echConfig") return values["security"] == "tls" && values["enableECH"] == "true"
                if (key in setOf("alterId")) return type == "vmess"
                if (key in setOf("username") && type != "http") return false
                if (key in setOf("uuid") && type == "http") return false
            }
            if (type == "ssh") {
                val auth = values["serverAuthType"]
                if (key == "serverPassword") return auth == "1"
                if (key == "serverPrivateKey" || key == "serverPassword1") return auth == "2"
            }
            if (type == "hysteria" && key == "serverPassword" && values["serverAuthType"] == "0") return false
            if (type == "hysteria" && values["protocolVersion"] == "2" &&
                key in setOf("serverAuthType", "serverProtocol", "serverALPN", "serverStreamReceiveWindow",
                    "serverConnectionReceiveWindow", "serverDisableMtuDiscovery")) return false
            if (type == "mieru" && key == "serverMTU") return values["serverProtocol"] == "UDP"
            if (type == "naive" && key == "serverMTU") return false
            if (type == "trojan-go") {
                if (key in setOf("serverHost", "serverPath") && values["serverNetwork"] != "ws") return false
                if (key in setOf("serverMethod", "serverPassword1") && values["serverEncryption"] != "ss") return false
            }
            if (type == "tuic" && key == "serverSNI") return values["serverDisableSNI"] != "true"
            if (type == "socks" && key == "serverPassword") return values["serverProtocolInt"] == "2"
            return true
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            preferenceManager.preferenceDataStore = DataStore.profileCacheStore
            try {
                activity = (requireActivity() as ProfileSettingsActivity<*>).apply {
                    createPreferences(savedInstanceState, rootKey)
                    ProtocolEditors.applyFieldOrder(intent, preferenceScreen)
                }
            } catch (e: Exception) {
                Toast.makeText(
                    SagerNet.application,
                    "Error on createPreferences, please try again.",
                    Toast.LENGTH_SHORT
                ).show()
                Logs.e(e)
            }
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            activity?.apply {
                viewCreated(view, savedInstanceState)
                DataStore.dirty = false
                DataStore.profileCacheStore.registerChangeListener(this)
            }
        }

        override fun onDestroyView() {
            activity?.let { DataStore.profileCacheStore.unregisterChangeListener(it) }
            super.onDestroyView()
        }

        var callbackCustom: ((String) -> Unit)? = null
        var callbackCustomOutbound: ((String) -> Unit)? = null

        val resultCallbackCustom = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { (_, _) ->
            callbackCustom?.let { it(DataStore.serverCustom) }
        }

        val resultCallbackCustomOutbound = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { (_, _) ->
            callbackCustomOutbound?.let { it(DataStore.serverCustomOutbound) }
        }

        @SuppressLint("CheckResult")
        override fun onOptionsItemSelected(item: MenuItem) = when (item.itemId) {
            AppR.id.action_delete -> {
                if (DataStore.editingId == 0L) {
                    requireActivity().finish()
                } else {
                    DeleteConfirmationDialogFragment().apply {
                        arg(
                            ProfileIdArg(
                                DataStore.editingId, DataStore.editingGroup
                            )
                        )
                        key()
                    }.show(parentFragmentManager, null)
                }
                true
            }

            AppR.id.action_apply -> {
                runOnDefaultDispatcher {
                    activity?.saveAndExit()
                }
                true
            }

            AppR.id.action_custom_outbound_json -> {
                activity?.proxyEntity?.apply {
                    val bean = requireBean()
                    DataStore.serverCustomOutbound = bean.customOutboundJson
                    callbackCustomOutbound = { bean.customOutboundJson = it }
                    resultCallbackCustomOutbound.launch(
                        Intent(
                            requireContext(),
                            ConfigEditActivity::class.java
                        ).apply {
                            putExtra("key", Key.SERVER_CUSTOM_OUTBOUND)
                        })
                }
                true
            }

            AppR.id.action_custom_config_json -> {
                activity?.proxyEntity?.apply {
                    val bean = requireBean()
                    DataStore.serverCustom = bean.customConfigJson
                    callbackCustom = { bean.customConfigJson = it }
                    resultCallbackCustom.launch(
                        Intent(
                            requireContext(),
                            ConfigEditActivity::class.java
                        ).apply {
                            putExtra("key", Key.SERVER_CUSTOM)
                        })
                }
                true
            }

            AppR.id.action_create_shortcut -> {
                val activity = requireActivity() as ProfileSettingsActivity<*>
                val ent = activity.proxyEntity!!
                val shortcut = ShortcutInfoCompat.Builder(activity, "shortcut-profile-${ent.id}")
                    .setShortLabel(ent.displayName())
                    .setLongLabel(ent.displayName())
                    .setIcon(
                        IconCompat.createWithResource(
                            activity, AppR.drawable.ic_qu_shadowsocks_launcher
                        )
                    ).setIntent(Intent(
                        context, QuickToggleShortcut::class.java
                    ).apply {
                        action = Intent.ACTION_MAIN
                        putExtra("profile", ent.id)
                    }).build()
                ShortcutManagerCompat.requestPinShortcut(activity, shortcut, null)
            }

            AppR.id.action_move -> {
                val activity = requireActivity() as ProfileSettingsActivity<*>
                val view = LinearLayout(context).apply {
                    val ent = activity.proxyEntity!!
                    orientation = LinearLayout.VERTICAL

                    SagerDatabase.groupDao.allGroups()
                        .filter { it.type == GroupType.BASIC && it.id != ent.groupId }
                        .forEach { group ->
                            LayoutGroupItemBinding.inflate(layoutInflater, this, true).apply {
                                edit.isVisible = false
                                options.isVisible = false
                                groupName.text = group.displayName()
                                groupUpdate.text = getString(AppR.string.move)
                                groupUpdate.setOnClickListener {
                                    runOnDefaultDispatcher {
                                        val oldGroupId = ent.groupId
                                        val newGroupId = group.id
                                        ent.groupId = newGroupId
                                        ProfileManager.updateProfile(ent)
                                        GroupManager.postUpdate(oldGroupId) // reload
                                        GroupManager.postUpdate(newGroupId)
                                        DataStore.editingGroup = newGroupId // post switch animation
                                        runOnMainDispatcher {
                                            activity.finish()
                                        }
                                    }
                                }
                            }
                        }
                }
                val scrollView = ScrollView(context).apply {
                    addView(view)
                }
                MaterialAlertDialogBuilder(activity).setView(scrollView).show()
                true
            }

            else -> false
        }

        override fun onDisplayPreferenceDialog(preference: Preference) {
            activity?.apply {
                if (displayPreferenceDialog(preference)) return
            }
            super.onDisplayPreferenceDialog(preference)
        }

    }

    object PasswordSummaryProvider : Preference.SummaryProvider<EditTextPreference> {

        override fun provideSummary(preference: EditTextPreference): CharSequence {
            val text = preference.text
            return if (text.isNullOrBlank()) {
                preference.context.getString(androidx.preference.R.string.not_set)
            } else {
                "\u2022".repeat(text.length)
            }
        }

    }

}
