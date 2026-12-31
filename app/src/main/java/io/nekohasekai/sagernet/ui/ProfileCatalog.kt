package io.nekohasekai.sagernet.ui

import androidx.compose.runtime.*
import androidx.preference.PreferenceDataStore
import io.nekohasekai.sagernet.GroupOrder
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.TrafficData
import io.nekohasekai.sagernet.database.*
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.ktx.runOnIoDispatcher
import io.nekohasekai.sagernet.ui.compose.saveProxyPositions
import io.nekohasekai.sagernet.widget.UndoSnackbarManager
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// Precompute the searchable text while loading a group, outside composition.
internal class ProfileRow(val entity: ProxyEntity) {
    val id = entity.id
    val name = entity.displayName().orEmpty()
    val type = entity.displayType()
    val address = entity.displayAddress()
    val showAddress = entity.requireBean().name.isNotBlank()

    fun matches(query: String) = name.contains(query, true) || type.contains(query, true) ||
        address.contains(query, true)
}

internal class ProfilePage {
    val rows = mutableStateListOf<ProfileRow>()
    val moved = mutableMapOf<Long, Long>()
    var loading by mutableStateOf(true)
    var load: Job? = null
    var firstIndex = 0
}

internal class ProfileCatalog(
    private val scope: CoroutineScope,
    private val picker: Boolean,
    private val picked: ProxyEntity?,
    private val onGroup: (ProxyGroup) -> Unit,
) : GroupManager.Listener, ProfileManager.Listener, OnPreferenceDataStoreChangeListener,
    UndoSnackbarManager.Interface<ProxyEntity> {

    var groups by mutableStateOf(listOf<ProxyGroup>())
        private set
    val pages = mutableStateMapOf<Long, ProfilePage>()
    val traffic = mutableStateMapOf<Long, TrafficData>()
    var selectedId by mutableLongStateOf(0)
        private set
    var activeId by mutableLongStateOf(0)
        private set
    var showAddress by mutableStateOf(false)
        private set
    var currentId by mutableLongStateOf(0)
        private set
    var query by mutableStateOf("")
    var jump by mutableIntStateOf(0)
    private var groupLoad: Job? = null
    private val pending = mutableSetOf<Long>()
    private val selectionLock = Mutex()
    private val groupWrites = Dispatchers.IO.limitedParallelism(1)

    fun start() {
        ProfileManager.addListener(this)
        GroupManager.addListener(this)
        DataStore.configurationStore.registerChangeListener(this)
        DataStore.profileCacheStore.registerChangeListener(this)
        refreshSelection()
        reload()
    }

    fun close() {
        ProfileManager.removeListener(this)
        GroupManager.removeListener(this)
        DataStore.configurationStore.unregisterChangeListener(this)
        DataStore.profileCacheStore.unregisterChangeListener(this)
    }

    private var selectionRead: Job? = null
    private fun refreshSelection() {
        selectionRead?.cancel()
        selectionRead = scope.launch {
            val values = withContext(Dispatchers.IO) {
                Triple(picked?.id ?: DataStore.selectedProxy, DataStore.currentProfile, DataStore.alwaysShowAddress)
            }
            selectedId = values.first
            activeId = values.second
            showAddress = values.third
        }
    }

    override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
        scope.launch {
            if (store === DataStore.profileCacheStore && key == Key.PROFILE_GROUP) {
                val target = withContext(Dispatchers.IO) { DataStore.editingGroup }
                if (!picker && target > 0 && currentId != target) reload(target)
            } else if (key == Key.PROFILE_ID || key == Key.PROFILE_CURRENT || key == Key.ALWAYS_SHOW_ADDRESS) {
                refreshSelection()
            }
        }
    }

    private fun reload(target: Long? = null) {
        groupLoad?.cancel()
        groupLoad = scope.launch {
            val (list, saved) = withContext(Dispatchers.IO) {
                val saved = DataStore.currentGroupId()
                val list = SagerDatabase.groupDao.allGroups().ifEmpty {
                    val group = ProxyGroup(ungrouped = true)
                    listOf(group.copy(id = SagerDatabase.groupDao.createGroup(group)))
                }
                list.filterNot { it.ungrouped && list.size > 1 &&
                    SagerDatabase.proxyDao.countByGroup(it.id) == 0L } to saved
            }
            if (list.isEmpty()) return@launch
            val desired = target ?: currentId.takeIf { it > 0 } ?: picked?.groupId ?: saved
            val group = list.find { it.id == desired } ?: list.first()
            pages.keys.toList().filter { id -> list.none { it.id == id } }.forEach {
                pages.remove(it)?.load?.cancel()
            }
            groups = list
            selectGroup(group, saved)
        }
    }

    fun selectGroup(group: ProxyGroup, saved: Long? = null) {
        if (currentId != group.id) {
            currentId = group.id
            if (!picker && saved != group.id) {
                val id = group.id
                // Serialize writes so a fast A -> B -> C gesture cannot save B last.
                scope.launch(groupWrites) {
                    if (DataStore.configurationStore.getLong(Key.PROFILE_GROUP) != id) {
                        DataStore.selectedGroup = id
                    }
                }
            }
        }
        onGroup(group)
        load(group)
        val index = groups.indexOfFirst { it.id == group.id }
        val keep = groups.slice((index - 2).coerceAtLeast(0)..(index + 2).coerceAtMost(groups.lastIndex))
        pages.keys.toList().filter { id -> keep.none { it.id == id } }.forEach {
            pages.remove(it)?.load?.cancel()
        }
    }

    fun load(group: ProxyGroup, force: Boolean = false) {
        val page = pages.getOrPut(group.id) { ProfilePage() }
        if (!force && page.load != null) return
        page.load?.cancel()
        page.load = scope.launch {
            val rows = withContext(Dispatchers.IO) {
                val all = SagerDatabase.proxyDao.getByGroup(group.id).map(::ProfileRow)
                when (group.order) {
                    GroupOrder.BY_NAME -> all.sortedBy { it.name }
                    GroupOrder.BY_DELAY -> all.sortedBy { if (it.entity.status == 1) it.entity.ping else Int.MAX_VALUE }
                    else -> all
                }
            }
            page.rows.clear()
            page.rows.addAll(rows.filterNot { it.id in pending })
            page.firstIndex = page.rows.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
            page.loading = false
        }
    }

    fun pick(id: Long) {
        scope.launch(Dispatchers.IO) {
            selectionLock.withLock {
                val previous = DataStore.selectedProxy
                if (id != previous) {
                    DataStore.selectedProxy = id
                    ProfileManager.postUpdate(previous)
                    if (DataStore.serviceState.canStop) SagerNet.reloadService()
                } else if (SagerNet.isTv) {
                    if (DataStore.serviceState.started) SagerNet.stopService() else SagerNet.startService()
                }
            }
        }
    }

    fun sort(order: Int) {
        val group = groups.find { it.id == currentId } ?: return
        if (group.order != order) scope.launch(Dispatchers.IO) {
            GroupManager.updateGroup(group.copy(order = order))
        }
    }

    fun remove(profile: ProxyEntity, undo: UndoSnackbarManager<ProxyEntity>) {
        val rows = pages[profile.groupId]?.rows ?: return
        val index = rows.indexOfFirst { it.id == profile.id }
        if (index < 0) return
        pending.add(profile.id)
        rows.removeAt(index)
        undo.remove(index to profile)
    }

    override fun undo(actions: List<Pair<Int, ProxyEntity>>) {
        for ((index, profile) in actions) {
            pending.remove(profile.id)
            val rows = pages[profile.groupId]?.rows ?: continue
            if (rows.none { it.id == profile.id }) rows.add(index.coerceAtMost(rows.size), ProfileRow(profile))
        }
    }

    override fun commit(actions: List<Pair<Int, ProxyEntity>>) {
        val profiles = actions.map { it.second }
        runOnIoDispatcher {
            profiles.forEach { ProfileManager.deleteProfile(it.groupId, it.id) }
        }
    }

    fun saveOrder(page: ProfilePage) {
        if (page.moved.isEmpty()) return
        saveProxyPositions(page.moved.toMap())
        page.moved.clear()
    }

    fun move(page: ProfilePage, from: Int, to: Int): Boolean {
        if (from !in page.rows.indices || to !in page.rows.indices || from == to) return false
        val first = page.rows[from].entity
        var previousOrder = first.userOrder
        val step = if (from < to) 1 else -1
        val range = if (from < to) from until to else from downTo to + 1
        for (index in range) {
            val next = page.rows[index + step].entity
            val order = next.userOrder
            next.userOrder = previousOrder
            page.moved[next.id] = next.userOrder
            previousOrder = order
        }
        first.userOrder = previousOrder
        page.moved[first.id] = first.userOrder
        page.rows.add(to, page.rows.removeAt(from))
        return true
    }

    override suspend fun groupAdd(group: ProxyGroup) { scope.launch { reload(group.id) } }
    override suspend fun groupRemoved(groupId: Long) { scope.launch { reload() } }
    override suspend fun groupUpdated(group: ProxyGroup) {
        scope.launch {
            groups = groups.map { if (it.id == group.id) group else it }
            if (currentId == group.id) onGroup(group)
            if (group.id in pages) load(group, true)
        }
    }

    override suspend fun groupUpdated(groupId: Long) {
        val group = withContext(Dispatchers.IO) { SagerDatabase.groupDao.getById(groupId) }
        if (group != null) groupUpdated(group)
    }

    override suspend fun onAdd(profile: ProxyEntity) {
        scope.launch {
            val group = groups.find { it.id == profile.groupId }
            if (group == null) reload(profile.groupId)
            else if (group.id in pages) load(group, true)
        }
    }

    override suspend fun onUpdated(profile: ProxyEntity, noTraffic: Boolean) {
        scope.launch {
            val rows = pages[profile.groupId]?.rows ?: return@launch
            val index = rows.indexOfFirst { it.id == profile.id }
            if (index >= 0) rows[index] = ProfileRow(profile)
            if (!noTraffic) traffic.remove(profile.id)
        }
    }

    override suspend fun onUpdated(data: TrafficData) {
        scope.launch { traffic[data.id] = data }
    }

    override suspend fun onRemoved(groupId: Long, profileId: Long) {
        scope.launch {
            pending.remove(profileId)
            traffic.remove(profileId)
            val rows = pages[groupId]?.rows
            rows?.removeAll { it.id == profileId }
            if (rows.isNullOrEmpty() && groups.any { it.id == groupId && it.ungrouped }) reload()
        }
    }
}
