package moe.matsuri.nb4a.proxy.config

import android.os.Bundle
import android.widget.Toast
import androidx.preference.Preference
import io.nekohasekai.sagernet.ui.protocol.OutboundTemplate
import io.nekohasekai.sagernet.ui.protocol.ProtocolEditors
import io.nekohasekai.sagernet.ui.protocol.TemplateDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.preference.PreferenceDataStore
import androidx.preference.PreferenceFragmentCompat
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.ui.profile.ProfileSettingsActivity
import moe.matsuri.nb4a.ui.EditConfigPreference

class ConfigSettingActivity :
    ProfileSettingsActivity<ConfigBean>(),
    OnPreferenceDataStoreChangeListener {

    private val isOutboundOnlyKey = "isOutboundOnly"

    private val requested by lazy {
        intent.getStringExtra(ProtocolEditors.EXTRA_TEMPLATE)?.let { ProtocolEditors.templates[it] }
    }

    override fun createEntity() = ConfigBean().apply {
        requested?.let {
            type = 1
            config = it.initialJson()
        }
    }

    private fun currentTemplate(): OutboundTemplate? {
        if (!DataStore.profileCacheStore.getBoolean(isOutboundOnlyKey, false)) return null
        val type = OutboundTemplate.typeOf(DataStore.serverConfig) ?: return null
        return ProtocolEditors.templates[type]
    }

    @Volatile private var invalidDraft: String? = null

    internal fun replaceDraft(json: String) {
        invalidDraft = null
        DataStore.serverConfig = json
        DataStore.dirty = true
    }

    internal fun updateDraft(template: OutboundTemplate, input: Map<String, String>) {
        DataStore.dirty = true
        invalidDraft = template.fields.firstOrNull { it.visible(input) && !it.valid(input.getValue(it.path)) }?.label
        if (template.type == "usque") {
            invalidDraft = io.nekohasekai.sagernet.ui.WarpSettings.invalid(template, input)?.label
        }
        if (invalidDraft == null) DataStore.serverConfig = template.apply(DataStore.serverConfig, input)
    }

    override suspend fun saveAndExit() {
        invalidDraft?.let {
            withContext(Dispatchers.Main) { Toast.makeText(this@ConfigSettingActivity, it, Toast.LENGTH_SHORT).show() }
            return
        }
        // A locally installed form must never block saving an existing raw outbound.
        val template = requested?.takeIf { it.type == currentTemplate()?.type }
        if (template != null) {
            val values = runCatching { template.values(DataStore.serverConfig) }.getOrNull()
            val invalid = template.fields.firstOrNull { values == null || (it.visible(values) && !it.valid(values.getValue(it.path))) }
            if (invalid != null) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@ConfigSettingActivity, invalid.label, Toast.LENGTH_SHORT).show()
                }
                return
            }
        }
        super.saveAndExit()
    }

    override fun ConfigBean.init() {
        // CustomBean to input
        DataStore.profileCacheStore.putBoolean(isOutboundOnlyKey, type == 1)
        DataStore.profileName = name
        DataStore.serverConfig = config
    }

    override fun ConfigBean.serialize() {
        // CustomBean from input
        type = if (DataStore.profileCacheStore.getBoolean(isOutboundOnlyKey, false)) 1 else 0
        name = DataStore.profileName
        config = DataStore.serverConfig
    }

    override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
        if (key != Key.PROFILE_DIRTY) {
            DataStore.dirty = true
            if (key == isOutboundOnlyKey || key == Key.SERVER_CONFIG) runOnUiThread { refreshForm() }
        }
    }

    private var form: Preference? = null

    private fun refreshForm() {
        val item = form ?: return
        val template = currentTemplate()
        item.isVisible = template != null
        item.title = template?.title
    }

    private lateinit var editConfigPreference: EditConfigPreference

    override fun PreferenceFragmentCompat.createPreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        addPreferencesFromResource(R.xml.config_preferences)

        editConfigPreference = findPreference(Key.SERVER_CONFIG)!!
        if (ProtocolEditors.templates.isEmpty()) return
        form = Preference(requireContext()).apply {
            order = editConfigPreference.order
            setOnPreferenceClickListener {
                TemplateDialog().show(parentFragmentManager, "protocolFields")
                true
            }
        }
        preferenceScreen.addPreference(checkNotNull(form))
        parentFragmentManager.setFragmentResultListener("templateApplied", this) { _, _ ->
            editConfigPreference.notifyChanged()
        }
        refreshForm()
    }

    override fun onResume() {
        super.onResume()

        refreshForm()
        if (::editConfigPreference.isInitialized) {
            editConfigPreference.notifyChanged()
        }
    }

}
