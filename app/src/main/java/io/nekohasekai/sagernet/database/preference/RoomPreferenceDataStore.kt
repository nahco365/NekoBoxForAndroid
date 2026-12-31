package io.nekohasekai.sagernet.database.preference

import androidx.preference.PreferenceDataStore

@Suppress("MemberVisibilityCanBePrivate", "unused")
open class RoomPreferenceDataStore(private val kvPairDao: KeyValuePair.Dao) :
    PreferenceDataStore() {

    // Preference inflation reads each key repeatedly on the UI thread.
    private val snapshot = ThreadLocal<MutableMap<String, KeyValuePair>>()

    fun withReadSnapshot(block: () -> Unit) {
        if (snapshot.get() != null) return block()
        snapshot.set(kvPairDao.all().associateByTo(mutableMapOf()) { it.key })
        try {
            block()
        } finally {
            snapshot.remove()
        }
    }

    private fun read(key: String): KeyValuePair? {
        val values = snapshot.get() ?: return kvPairDao[key]
        return values[key]
    }

    fun getBoolean(key: String) = read(key)?.boolean
    fun getFloat(key: String) = read(key)?.float
    fun getInt(key: String) = read(key)?.long?.toInt()
    fun getLong(key: String) = read(key)?.long
    fun getString(key: String) = read(key)?.string
    fun getStringSet(key: String) = read(key)?.stringSet
    fun reset() {
        kvPairDao.reset()
        snapshot.get()?.clear()
    }

    override fun getBoolean(key: String, defValue: Boolean) = getBoolean(key) ?: defValue
    override fun getFloat(key: String, defValue: Float) = getFloat(key) ?: defValue
    override fun getInt(key: String, defValue: Int) = getInt(key) ?: defValue
    override fun getLong(key: String, defValue: Long) = getLong(key) ?: defValue
    override fun getString(key: String, defValue: String?) = getString(key) ?: defValue
    override fun getStringSet(key: String, defValue: MutableSet<String>?) =
        getStringSet(key) ?: defValue

    fun putBoolean(key: String, value: Boolean?) =
        if (value == null) remove(key) else putBoolean(key, value)

    fun putFloat(key: String, value: Float?) =
        if (value == null) remove(key) else putFloat(key, value)

    fun putInt(key: String, value: Int?) =
        if (value == null) remove(key) else putLong(key, value.toLong())

    fun putLong(key: String, value: Long?) = if (value == null) remove(key) else putLong(key, value)
    override fun putBoolean(key: String, value: Boolean) {
        kvPairDao.put(KeyValuePair(key).put(value))
        fireChangeListener(key)
    }

    override fun putFloat(key: String, value: Float) {
        kvPairDao.put(KeyValuePair(key).put(value))
        fireChangeListener(key)
    }

    override fun putInt(key: String, value: Int) {
        kvPairDao.put(KeyValuePair(key).put(value.toLong()))
        fireChangeListener(key)
    }

    override fun putLong(key: String, value: Long) {
        kvPairDao.put(KeyValuePair(key).put(value))
        fireChangeListener(key)
    }

    override fun putString(key: String, value: String?) = if (value == null) remove(key) else {
        kvPairDao.put(KeyValuePair(key).put(value))
        fireChangeListener(key)
    }

    override fun putStringSet(key: String, values: MutableSet<String>?) =
        if (values == null) remove(key) else {
            kvPairDao.put(KeyValuePair(key).put(values))
            fireChangeListener(key)
        }

    fun remove(key: String) {
        kvPairDao.delete(key)
        fireChangeListener(key)
    }

    private val listeners = HashSet<OnPreferenceDataStoreChangeListener>()
    private fun fireChangeListener(key: String) {
        snapshot.get()?.let { values ->
            val updated = kvPairDao[key]
            if (updated == null) values.remove(key) else values[key] = updated
        }
        val listeners = synchronized(listeners) {
            listeners.toList()
        }
        listeners.forEach { it.onPreferenceDataStoreChanged(this, key) }
    }

    fun registerChangeListener(listener: OnPreferenceDataStoreChangeListener) {
        synchronized(listeners) {
            listeners.add(listener)
        }
    }

    fun unregisterChangeListener(listener: OnPreferenceDataStoreChangeListener) {
        synchronized(listeners) {
            listeners.remove(listener)
        }
    }
}
