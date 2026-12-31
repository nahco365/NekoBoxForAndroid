package io.nekohasekai.sagernet.ui.protocol

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.Menu
import androidx.preference.PreferenceGroup
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.ProxyEntity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.nekohasekai.sagernet.ui.profile.*
import moe.matsuri.nb4a.proxy.anytls.AnyTLSSettingsActivity
import moe.matsuri.nb4a.proxy.config.ConfigSettingActivity
import moe.matsuri.nb4a.proxy.shadowtls.ShadowTLSSettingsActivity

internal object ProtocolEditors {
    const val EXTRA_NATIVE = "native_protocol"
    const val EXTRA_TEMPLATE = "outbound_template"

    // Only compiled adapters can launch activities. JSON never names a class.
    private data class Adapter(val databaseType: Int, val activity: Class<out Activity>)

    private val adapters = mapOf(
        "socks" to Adapter(ProxyEntity.TYPE_SOCKS, SocksSettingsActivity::class.java),
        "http" to Adapter(ProxyEntity.TYPE_HTTP, HttpSettingsActivity::class.java),
        "shadowsocks" to Adapter(ProxyEntity.TYPE_SS, ShadowsocksSettingsActivity::class.java),
        "vmess" to Adapter(ProxyEntity.TYPE_VMESS, VMessSettingsActivity::class.java),
        "trojan" to Adapter(ProxyEntity.TYPE_TROJAN, TrojanSettingsActivity::class.java),
        "trojan-go" to Adapter(ProxyEntity.TYPE_TROJAN_GO, TrojanGoSettingsActivity::class.java),
        "mieru" to Adapter(ProxyEntity.TYPE_MIERU, MieruSettingsActivity::class.java),
        "naive" to Adapter(ProxyEntity.TYPE_NAIVE, NaiveSettingsActivity::class.java),
        "hysteria" to Adapter(ProxyEntity.TYPE_HYSTERIA, HysteriaSettingsActivity::class.java),
        "tuic" to Adapter(ProxyEntity.TYPE_TUIC, TuicSettingsActivity::class.java),
        "shadowtls" to Adapter(ProxyEntity.TYPE_SHADOWTLS, ShadowTLSSettingsActivity::class.java),
        "anytls" to Adapter(ProxyEntity.TYPE_ANYTLS, AnyTLSSettingsActivity::class.java),
        "ssh" to Adapter(ProxyEntity.TYPE_SSH, SSHSettingsActivity::class.java),
        "wireguard" to Adapter(ProxyEntity.TYPE_WG, WireGuardSettingsActivity::class.java),
        "config" to Adapter(ProxyEntity.TYPE_CONFIG, ConfigSettingActivity::class.java),
        "chain" to Adapter(ProxyEntity.TYPE_CHAIN, ChainSettingsActivity::class.java)
    )

    val templates get() = ProtocolCatalog.snapshot().templates

    fun title(context: Context, spec: ProtocolSpec): String = when (spec.title) {
        "@string/custom_config" -> context.getString(R.string.custom_config)
        "@string/proxy_chain" -> context.getString(R.string.proxy_chain)
        else -> spec.title
    }

    fun attach(context: Context, parent: Menu, owner: androidx.lifecycle.LifecycleOwner) {
        val menu = parent.addSubMenu(R.string.add_profile_methods_manual_settings)
        parent.add(R.string.protocol_templates).setOnMenuItemClickListener {
            context.startActivity(Intent(context, ProtocolTemplatesActivity::class.java))
            true
        }
        owner.lifecycleScope.launch {
            ProtocolCatalog.changes.collect {
                val entries = withContext(Dispatchers.IO) { ProtocolCatalog.snapshot().entries }
                menu.clear()
                for (spec in entries) {
                    if (spec.type == "usque") continue // Must choose a local account in Tools first.
                    val activity = adapters.getValue(spec.editor ?: "config").activity
                    menu.add(title(context, spec)).setOnMenuItemClickListener {
                        context.startActivity(Intent(context, activity).apply {
                            putExtra(EXTRA_NATIVE, if (spec.template != null) "config.json" else spec.filename)
                            if (spec.variant == "vless") putExtra("vless", true)
                            if (spec.template != null) putExtra(EXTRA_TEMPLATE, spec.type)
                        })
                        true
                    }
                }
            }
        }
    }

    fun edit(context: Context, profile: ProxyEntity, subscription: Boolean): Intent {
        val adapter = adapters.entries.first { it.value.databaseType == profile.type }
        val variant = if (profile.vmessBean?.isVLESS == true) "vless" else null
        val spec = ProtocolCatalog.snapshot().entries.first { it.editor == adapter.key && it.variant == variant }
        return Intent(context, adapter.value.activity)
            .putExtra(EXTRA_NATIVE, spec.filename)
            .putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, profile.id)
            .putExtra(ProfileSettingsActivity.EXTRA_IS_SUBSCRIPTION, subscription)
    }

    // Reorder inside existing preference groups without moving controls across categories,
    // replacing validators, or hiding fields introduced by a newer APK.
    fun applyFieldOrder(intent: Intent, screen: PreferenceGroup) {
        val filename = intent.getStringExtra(EXTRA_NATIVE) ?: return
        val spec = ProtocolCatalog.snapshot().entries.firstOrNull { it.filename == filename } ?: return
        if (spec.fieldOrder.isEmpty()) return
        fun reorder(group: PreferenceGroup) {
            val children = List(group.preferenceCount) { group.getPreference(it) }
            children.filterIsInstance<PreferenceGroup>().forEach(::reorder)
            val fields = children.filter { it !is PreferenceGroup && it.key in spec.fieldOrder }
            val slots = fields.map { it.order }.sorted()
            fields.sortedBy { spec.fieldOrder.indexOf(it.key) }.forEachIndexed { i, field ->
                field.order = slots[i]
            }
        }
        reorder(screen)
    }
}
