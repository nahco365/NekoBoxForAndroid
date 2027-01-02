package io.nekohasekai.sagernet.ui

import android.text.format.Formatter
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.compose.ui.zIndex
import io.nekohasekai.sagernet.GroupOrder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.BaseService.State
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupManager
import io.nekohasekai.sagernet.GroupType
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.ui.compose.FastScroll
import io.nekohasekai.sagernet.ui.compose.RowDrag
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import moe.matsuri.nb4a.Protocols
import moe.matsuri.nb4a.Protocols.getProtocolColor

internal class ProfileActions(
    val choose: (ProxyEntity) -> Unit,
    val edit: (ProxyEntity, ProxyGroup) -> Unit,
    val remove: (ProxyEntity) -> Unit,
    val share: (ProxyEntity, Int) -> Unit,
    val error: (String) -> Unit
)

@Composable
internal fun CompactProfilesScreen(
    model: ProfileCatalog,
    controls: ConnectionState?,
    actions: ProfileActions,
    toggle: () -> Unit,
    test: () -> Unit,
    onScrollChanged: (Boolean) -> Unit,
    exitCompact: () -> Unit
) {
    var drawerOpen by remember { mutableStateOf(false) }
    var settingsMenu by remember { mutableStateOf(false) }
    var importDialog by remember { mutableStateOf(false) }
    var importName by remember { mutableStateOf("") }
    var importUrl by remember { mutableStateOf("") }
    var importWebsite by remember { mutableStateOf("") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentGroup = model.groups.firstOrNull { it.id == model.currentId }
    val pager = rememberPagerState(initialPage = model.groups.indexOfFirst { it.id == model.currentId }.coerceAtLeast(0)) {
        model.groups.size
    }
    val motion = remember(pager) { GroupMotion(pager) }
    val currentSubscription = currentGroup?.subscription
    val currentDelay = currentSubscription?.autoUpdateDelay ?: 1440
    val updateChoices = listOf(0 to "\u5173\u95ed", 360 to "6 \u5c0f\u65f6", 720 to "12 \u5c0f\u65f6", 1440 to "24 \u5c0f\u65f6", 4320 to "3 \u5929", 10080 to "7 \u5929")
    val websiteKey = currentGroup?.let { Key.SUBSCRIPTION_WEBSITE_PREFIX + it.id }
    var website by remember(websiteKey) {
        mutableStateOf(websiteKey?.let { DataStore.configurationStore.getString(it) }.orEmpty())
    }
    val domain = remember(website) { subscriptionWebsite(website)?.host.orEmpty() }
    var websiteDialog by remember(websiteKey) { mutableStateOf(false) }
    var websiteText by remember(websiteKey) { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    val textPrimary = colors.onSurface
    val textSecondary = colors.onSurfaceVariant
    var listScrolled by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = colors.surfaceContainerLow,
        contentColor = textPrimary
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().heightIn(min = 72.dp).zIndex(2f)) {
                    Row(
                        Modifier.fillMaxWidth().background(if (listScrolled) colors.surface else colors.surfaceContainerLow)
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(Modifier.weight(1f).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Surface(
                                onClick = { drawerOpen = true; settingsMenu = false },
                                modifier = Modifier.size(48.dp).shadow(2.dp, CircleShape),
                                shape = CircleShape,
                                color = colors.primary,
                                contentColor = colors.onPrimary
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(painterResource(R.drawable.ic_navigation_menu), "\u6253\u5f00\u8ba2\u9605\u5206\u7ec4", Modifier.size(22.dp))
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    currentGroup?.displayName().orEmpty(),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    domain,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Surface(
                            onClick = { settingsMenu = !settingsMenu; drawerOpen = false },
                            modifier = Modifier.size(48.dp).shadow(2.dp, CircleShape),
                            shape = CircleShape,
                            color = colors.primary,
                            contentColor = colors.onPrimary
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(painterResource(R.drawable.ic_action_settings), "\u8ba2\u9605\u8bbe\u7f6e", Modifier.size(21.dp))
                            }
                        }
                    }
                }
                Box(Modifier.weight(1f)) {
                    ProfilesScreen(model, controls, actions, compactMotion = motion, compactScrolled = {
                        listScrolled = it
                        onScrollChanged(it)
                    })
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).zIndex(5f)) {
                controls?.let { ConnectionControls(it, toggle, test) }
            }

            if (settingsMenu) {
                Box(Modifier.fillMaxSize().zIndex(10f).clickable { settingsMenu = false })
                Surface(
                    Modifier.align(Alignment.TopEnd).offset(x = (-10).dp, y = 72.dp).width(272.dp)
                        .zIndex(11f).shadow(18.dp, RoundedCornerShape(18.dp)),
                    shape = RoundedCornerShape(18.dp),
                    color = colors.surface,
                    border = BorderStroke(1.dp, colors.outlineVariant)
                ) {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        Text("\u5f53\u524d\u8ba2\u9605\u81ea\u52a8\u66f4\u65b0", Modifier.padding(start = 16.dp, top = 6.dp, bottom = 6.dp),
                            style = MaterialTheme.typography.labelSmall, color = textSecondary)
                        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            updateChoices.take(3).forEach { (minutes, label) ->
                                FilterChip(
                                    selected = (currentDelay == minutes && currentSubscription?.autoUpdate == true) ||
                                        (minutes == 0 && currentSubscription?.autoUpdate != true),
                                    onClick = {
                                        currentGroup?.subscription?.let { subscription ->
                                            subscription.autoUpdate = minutes != 0
                                            if (minutes != 0) subscription.autoUpdateDelay = minutes
                                            scope.launch { GroupManager.updateGroup(currentGroup) }
                                        }
                                    },
                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            updateChoices.drop(3).forEach { (minutes, label) ->
                                FilterChip(
                                    selected = currentDelay == minutes && currentSubscription?.autoUpdate == true,
                                    onClick = {
                                        currentGroup?.subscription?.let { subscription ->
                                            subscription.autoUpdate = true
                                            subscription.autoUpdateDelay = minutes
                                            scope.launch { GroupManager.updateGroup(currentGroup) }
                                        }
                                    },
                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        HorizontalDivider(Modifier.padding(vertical = 6.dp), color = colors.outlineVariant)
                        TextButton(onClick = {
                            settingsMenu = false
                            importName = ""
                            importUrl = ""
                            importWebsite = ""
                            importDialog = true
                        }, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                            Text("\u5bfc\u5165\u65b0\u8ba2\u9605", Modifier.fillMaxWidth(), color = textPrimary)
                        }
                        TextButton(onClick = {
                            settingsMenu = false
                            websiteText = website
                            websiteDialog = true
                        }, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                            Text("\u524d\u5f80\u8ba2\u9605\u673a\u573a\u5b98\u7f51", Modifier.fillMaxWidth(), color = textPrimary)
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = drawerOpen,
                modifier = Modifier.fillMaxSize().zIndex(20f),
                enter = fadeIn(), exit = fadeOut()
            ) {
                Box(Modifier.fillMaxSize().background(colors.scrim.copy(alpha = 0.4f)).clickable { drawerOpen = false })
            }
            AnimatedVisibility(
                visible = drawerOpen,
                modifier = Modifier.align(Alignment.CenterStart).fillMaxHeight().widthIn(max = 310.dp)
                    .fillMaxWidth(0.82f).zIndex(21f),
                enter = slideInHorizontally(initialOffsetX = { -it }),
                exit = slideOutHorizontally(targetOffsetX = { -it })
            ) {
                Surface(
                    Modifier.fillMaxSize().shadow(20.dp),
                    color = colors.surface,
                    contentColor = textPrimary,
                    border = BorderStroke(1.dp, colors.outlineVariant)
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 42.dp, bottom = 16.dp)) {
                            Text("\u8ba2\u9605\u5206\u7ec4", style = MaterialTheme.typography.headlineSmall, color = textPrimary)
                            Text("\u9009\u62e9\u8981\u5207\u6362\u7684\u673a\u573a", style = MaterialTheme.typography.bodySmall, color = textSecondary)
                        }
                        HorizontalDivider(color = colors.outlineVariant)
                        LazyColumn(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            itemsIndexed(model.groups, key = { _, group -> group.id }) { index, group ->
                                val active = group.id == model.currentId
                                val count = model.pages[group.id]?.rows?.size ?: 0
                                Surface(
                                    onClick = {
                                        drawerOpen = false
                                        scope.launch { motion.select(index, model) }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (active) colors.primaryContainer else Color.Transparent,
                                    contentColor = if (active) colors.onPrimaryContainer else textPrimary
                                ) {
                                    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(painterResource(R.drawable.ic_baseline_view_list_24), null, Modifier.size(20.dp))
                                        Spacer(Modifier.width(12.dp))
                                        Text(group.displayName(), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(count.toString(), style = MaterialTheme.typography.labelSmall, color = if (active) colors.onPrimaryContainer else textSecondary)
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = colors.outlineVariant)
                        Column(Modifier.padding(12.dp)) {
                            TextButton(onClick = {
                                drawerOpen = false
                                importName = ""
                                importUrl = ""
                                importWebsite = ""
                                importDialog = true
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text("\uff0b  \u5bfc\u5165\u65b0\u8ba2\u9605", Modifier.fillMaxWidth(), color = textPrimary)
                            }
                            TextButton(onClick = {
                                drawerOpen = false
                                exitCompact()
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.exit_compact_mode), Modifier.fillMaxWidth(), color = colors.primary)
                            }
                        }
                    }
                }
            }
        }
    }
    if (importDialog) AlertDialog(
        onDismissRequest = { importDialog = false },
        title = { Text("\u5bfc\u5165\u65b0\u8ba2\u9605") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(importName, { importName = it }, label = { Text("\u8ba2\u9605\u540d\u79f0") }, singleLine = true)
                OutlinedTextField(importUrl, { importUrl = it }, label = { Text("\u8ba2\u9605\u94fe\u63a5") }, singleLine = true)
                OutlinedTextField(importWebsite, { importWebsite = it }, label = { Text("\u673a\u573a\u5b98\u7f51\uff08\u53ef\u9009\uff09") }, singleLine = true)
            }
        },
        confirmButton = { TextButton(onClick = {
            if (importUrl.isNotBlank()) {
                val uri = Uri.Builder().scheme("sn").authority("subscription")
                    .appendQueryParameter("url", importUrl)
                    .appendQueryParameter("name", importName)
                    .appendQueryParameter("website", importWebsite)
                    .build()
                context.startActivity(Intent(Intent.ACTION_VIEW, uri))
            }
            importDialog = false
        }) { Text("\u5bfc\u5165") } },
        dismissButton = { TextButton(onClick = { importDialog = false }) { Text("\u53d6\u6d88") } }
    )
    val websiteUrl = remember(websiteText) { subscriptionWebsite(websiteText) }
    if (websiteDialog && websiteKey != null) AlertDialog(
        onDismissRequest = { websiteDialog = false },
        title = { Text("\u8ba2\u9605\u673a\u573a\u5b98\u7f51") },
        text = {
            OutlinedTextField(websiteText, { websiteText = it },
                label = { Text("\u673a\u573a\u5b98\u7f51\uff08\u53ef\u9009\uff09") },
                isError = websiteText.isNotBlank() && websiteUrl == null, singleLine = true)
        },
        confirmButton = {
            TextButton(enabled = websiteText.isBlank() || websiteUrl != null, onClick = {
                website = websiteText.trim()
                DataStore.configurationStore.putString(websiteKey, website.ifBlank { null })
                websiteDialog = false
                if (websiteUrl != null) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(websiteUrl.toString())))
                }
            }) { Text(if (websiteText.isBlank()) stringResource(android.R.string.ok) else "\u4fdd\u5b58\u5e76\u6253\u5f00") }
        },
        dismissButton = { TextButton(onClick = { websiteDialog = false }) { Text("\u53d6\u6d88") } }
    )
}

// Only taps use a short crossfade. A touch drag takes over the pager's scroll
// mutation and the original full-width gesture immediately resumes.
internal class GroupMotion(val pager: PagerState) {
    private class Slide(val from: Int, val to: Int, val start: Float, val initialBlend: Float) {
        var fraction by mutableFloatStateOf(0f)
        val blend get() = initialBlend + (1f - initialBlend) * fraction
    }

    private var slide by mutableStateOf<Slide?>(null)

    val position: Float
        get() = slide?.let { it.start + (it.to - it.start) * it.fraction }
            ?: (pager.currentPage + pager.currentPageOffsetFraction)

    suspend fun select(index: Int, model: ProfileCatalog) {
        val group = model.groups.getOrNull(index) ?: return
        if (index == slide?.to || (index == pager.currentPage && !pager.isScrollInProgress)) return
        val previous = slide
        val reverse = if (previous?.from == index) 1f - previous.blend else 0f
        val next = Slide(pager.currentPage, index, position, reverse)
        model.load(group)
        pager.scroll {
            if (model.groups.getOrNull(index)?.id != group.id) return@scroll
            slide = next
            try {
                with(pager) {
                    this@scroll.updateTargetPage(index)
                    this@scroll.updateCurrentPage(index)
                }
                animate(0f, 1f, animationSpec = spring(dampingRatio = 1f, stiffness = 1650f)) { value, _ ->
                    next.fraction = value
                }
            } finally {
                slide = null
            }
        }
    }

    // Use the page spring for centering too. An independent animateScrollTo
    // consumes the next tap just to stop the tab strip's own animation.
    suspend fun followTabs(scroll: ScrollState, widths: List<Int>) {
        var previous: Slide? = null
        var origin = 0
        snapshotFlow {
            val active = slide
            val (left, width) = widths.tabBounds(active?.to?.toFloat() ?: position)
            val center = (left + (width - scroll.viewportSize) / 2).coerceIn(0, scroll.maxValue)
            Triple(active, active?.fraction ?: 1f, center)
        }.collect { (active, fraction, center) ->
            if (active !== previous) origin = scroll.value
            previous = active
            if (!scroll.isScrollInProgress) {
                val x = origin + (center - origin) * fraction
                scroll.dispatchRawDelta(x.roundToInt().toFloat() - scroll.value)
            }
        }
    }

    fun layer(index: Int, direction: LayoutDirection) = Modifier.graphicsLayer {
        val active = slide
        if (active == null || active.to == active.from) {
            alpha = 1f
            translationX = 0f
        } else {
            val progress = active.blend
            val sign = if (direction == LayoutDirection.Rtl) -1f else 1f
            val travel = minOf(48.dp.toPx(), size.width * .132f) *
                (if (active.to > active.from) sign else -sign)
            when (index) {
                active.to -> {
                    // A distant source is already outside the pager's retained window.
                    val base = if (kotlin.math.abs(active.to - active.from) > 2) .55f else 0f
                    alpha = base + (1f - base) * progress
                    translationX = travel * (1f - progress)
                }
                active.from -> {
                    alpha = 1f - progress
                    translationX = sign * (active.to - index) * size.width - travel * progress
                }
                else -> {
                    alpha = 0f
                    translationX = 0f
                }
            }
        }
    }
}

private fun List<Int>.tabBounds(page: Float): Pair<Int, Int> {
    val position = page.coerceIn(0f, lastIndex.toFloat())
    val i = position.toInt()
    val fraction = position - i
    var left = 0
    for (j in 0 until i) left += this[j]
    val width = this[i]
    val next = this[(i + 1).coerceAtMost(lastIndex)]
    return left + (width * fraction).roundToInt() to width + ((next - width) * fraction).roundToInt()
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
internal fun ProfilesScreen(model: ProfileCatalog, controls: ConnectionState?, actions: ProfileActions,
    compactMotion: GroupMotion? = null, compactScrolled: (Boolean) -> Unit = {}) {
    val groups = model.groups
    LaunchedEffect(controls?.service) { model.refreshSelection() }
    val prefix = LocalContext.current.packageName + ":id/"
    val colors = MaterialTheme.colorScheme
    val listBackground = colors.surfaceContainerLow
    Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
        color = listBackground) {
        if (groups.isEmpty()) {
            Box(contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Surface
        }
        val current = groups.indexOfFirst { it.id == model.currentId }.coerceAtLeast(0)
        val pager = compactMotion?.pager ?: rememberPagerState(initialPage = current) { groups.size }
        val motion = compactMotion ?: remember(pager) { GroupMotion(pager) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(groups, model.currentId) {
            if (pager.currentPage != current) pager.scrollToPage(current)
            snapshotFlow { pager.settledPage }.collect { index ->
                val group = groups.getOrNull(index) ?: return@collect
                if (group.id != model.currentId) {
                    model.selectGroup(group)
                    controls?.expanded = true
                }
            }
        }
        Column {
            if (groups.size > 1 && compactMotion == null) {
                val scroll = rememberScrollState()
                val widths = remember(groups) { List(groups.size) { 0 }.toMutableStateList() }
                val selectedIndex by remember(motion, groups) {
                    derivedStateOf { motion.position.roundToInt().coerceIn(groups.indices) }
                }
                val shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
                LaunchedEffect(motion, scroll, groups) { motion.followTabs(scroll, widths) }
                Box(Modifier.fillMaxWidth().background(colors.primary)
                    .testTag(prefix + "group_tab").horizontalScroll(scroll)) {
                    Spacer(Modifier.matchParentSize().layout { measurable, constraints ->
                        val (x, width) = widths.tabBounds(motion.position)
                        val child = measurable.measure(Constraints.fixed(width, constraints.maxHeight))
                        layout(constraints.maxWidth, child.height) { child.placeRelative(x, 0) }
                    }.groupTabCorners(listBackground).background(listBackground, shape))
                    Row(Modifier.selectableGroup()) {
                        groups.forEachIndexed { index, group ->
                            Tab(selected = selectedIndex == index,
                                modifier = Modifier.widthIn(min = 90.dp).onSizeChanged { widths[index] = it.width }
                                    .clip(shape),
                                selectedContentColor = colors.onSurface,
                                unselectedContentColor = colors.onPrimary,
                                onClick = { scope.launch { motion.select(index, model) } },
                                text = { Text(group.displayName(), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                        }
                    }
                }
            }
            HorizontalPager(state = pager, beyondViewportPageCount = minOf(2, groups.lastIndex), key = { groups[it].id },
                modifier = Modifier.weight(1f).fillMaxWidth().testTag(prefix + "group_pager")) { index ->
                val group = groups[index]
                // Keep an adjacent list ready without building distant cards during a fling.
                var ready by remember(group.id) { mutableStateOf(index == current) }
                val target by remember(pager, index) { derivedStateOf { pager.targetPage == index } }
                LaunchedEffect(group.id, current, target) {
                    if (!ready && !target && index != current) {
                        // A second offscreen slot keeps the previous neighbor alive on a round trip.
                        if (kotlin.math.abs(index - current) > 1) return@LaunchedEffect
                        kotlinx.coroutines.delay(if (index > current) 350L else 650L)
                        snapshotFlow { pager.isScrollInProgress }.first { !it }
                    }
                    ready = true
                    model.load(group)
                }
                val page by remember(group.id) { derivedStateOf { model.pages[group.id] } }
                val loaded = page
                Box(Modifier.fillMaxSize().then(motion.layer(index, LocalLayoutDirection.current))) {
                    if (!ready && !target) {
                        Spacer(Modifier.fillMaxSize())
                    } else if (loaded == null || loaded.loading) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    } else {
                        ProfileList(model, group, loaded, controls, actions, prefix, compactScrolled)
                    }
                }
            }
        }
    }
}

// Extend the selected tab into the list with two concave corners outside its hit area.
private fun Modifier.groupTabCorners(background: Color) = drawWithCache {
    val r = 12.dp.toPx()
    val w = size.width
    val h = size.height
    val corners = Path().apply {
        moveTo(0f, h - r)
        arcTo(Rect(-2 * r, h - 2 * r, 0f, h), 0f, 90f, false)
        lineTo(0f, h)
        close()
        moveTo(w, h - r)
        arcTo(Rect(w, h - 2 * r, w + 2 * r, h), 180f, -90f, false)
        lineTo(w, h)
        close()
    }
    onDrawBehind { drawPath(corners, background) }
}

@Composable
private fun ProfileList(
    model: ProfileCatalog, group: ProxyGroup, page: ProfilePage, controls: ConnectionState?,
    actions: ProfileActions, prefix: String, compactScrolled: (Boolean) -> Unit
) {
    val query = model.query
    val rows by remember(page, query) {
        derivedStateOf {
            if (query.isBlank()) page.rows.toList() else page.rows.filter { it.matches(query) }
        }
    }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = page.firstIndex)
    val drag = remember(list, page) { RowDrag(list) }
    // Stage only offscreen rows. The active page never waits for the prefetch budget.
    val active = group.id == model.currentId
    var prepared by remember(page) { mutableIntStateOf(if (active) Int.MAX_VALUE else 0) }
    LaunchedEffect(active, page) {
        if (!active && prepared != Int.MAX_VALUE) {
            repeat(12) {
                withFrameNanos { }
                prepared++
            }
        }
        prepared = Int.MAX_VALUE
    }
    val service = controls?.service ?: State.Stopped
    val editable = controls != null && (service.canStop || service == State.Stopped)
    val reorder = editable && query.isBlank()
    var lastJump by remember { mutableIntStateOf(model.jump) }
    LaunchedEffect(model.jump, query) {
        if (query.isNotBlank()) list.scrollToItem(0)
        if (lastJump != model.jump && group.id == model.currentId) {
            val pos = rows.indexOfFirst { it.id == model.selectedId }
            val visible = list.layoutInfo.visibleItemsInfo.any { it.index == pos }
            list.scrollToItem(if (pos < 0 || visible) 0 else pos)
        }
        lastJump = model.jump
    }
    LaunchedEffect(list, model.currentId) {
        if (controls == null || group.id != model.currentId) return@LaunchedEffect
        snapshotFlow { list.isScrollInProgress to list.lastScrolledForward }.collect { (moving, forward) ->
            if (moving) controls.expanded = !forward
        }
    }
    LaunchedEffect(list, active) {
        if (!active) return@LaunchedEffect
        snapshotFlow { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 24 }
            .collect { compactScrolled(it) }
    }
    Box(Modifier.fillMaxSize().navigationBarsPadding()) {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize().testTag(prefix + "configuration_list")
            .then(drag.gesture(reorder, { from, to -> model.move(page, from, to) },
                { model.saveOrder(page) }) { page.rows.getOrNull(it)?.id }),
            contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp,
                bottom = if (controls == null) 12.dp else 162.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                val materialized by remember(page, index) {
                    derivedStateOf {
                        prepared == Int.MAX_VALUE || kotlin.math.abs(index - list.firstVisibleItemIndex) < prepared
                    }
                }
                if (!materialized) {
                    Spacer(Modifier.fillMaxWidth().height(84.dp))
                    return@itemsIndexed
                }
                val selected = model.selectedId == row.id
                ProfileCard(row, group, actions, model, selected,
                    service.started && (selected || model.activeId == row.id), controls == null, drag.item(row.id))
            }
        }
        FastScroll(list, rows.size)
    }
}

@Composable
private fun ProfileCard(
    row: ProfileRow, group: ProxyGroup, actions: ProfileActions, model: ProfileCatalog,
    selected: Boolean, running: Boolean, picker: Boolean, modifier: Modifier
) {
    val entity = row.entity
    val context = LocalContext.current
    val traffic = model.traffic[row.id]
    val tx = traffic?.tx ?: entity.tx
    val rx = traffic?.rx ?: entity.rx
    val address = if (model.showAddress && row.showAddress) row.address else ""
    val primary = MaterialTheme.colorScheme.primary
    val normal = MaterialTheme.colorScheme.onSurfaceVariant
    val status = when (entity.status) {
        1 -> stringResource(R.string.available, entity.ping)
        2 -> entity.error.orEmpty()
        3 -> {
            val error = entity.error ?: "<?>"
            Protocols.genFriendlyMsg(error).takeIf { it != error } ?: stringResource(R.string.unavailable)
        }
        else -> ""
    }
    Surface(modifier = modifier.fillMaxWidth().semantics { this.selected = selected },
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            else MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = if (selected) androidx.compose.foundation.BorderStroke(1.dp, primary) else null) {
        Column(Modifier.clickable { actions.choose(entity) }.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 44.dp)) {
                Text(row.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!picker) {
                    CardAction(!running, { actions.edit(entity, group) }) {
                        Icon(painterResource(R.drawable.ic_image_edit), stringResource(R.string.edit), tint = normal)
                    }
                    if (entity.type != ProxyEntity.TYPE_CHAIN && entity.nekoBean == null) {
                        ShareMenu(entity, actions)
                    }
                    CardAction(!running, { actions.remove(entity) }) {
                        Icon(painterResource(R.drawable.ic_action_delete), stringResource(R.string.delete), tint = normal)
                    }
                }
            }
            if (address.isNotEmpty()) {
                Text(address, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = normal)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(row.type, style = MaterialTheme.typography.labelMedium, color = Color(context.getProtocolColor(entity.type)))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    if (tx != 0L || rx != 0L) Text(stringResource(R.string.traffic,
                        Formatter.formatFileSize(context, tx), Formatter.formatFileSize(context, rx)),
                        color = normal, style = MaterialTheme.typography.bodySmall)
                }
                if (status.isNotBlank()) {
                    Text(status, modifier = Modifier.widthIn(max = 150.dp).then(
                        if (entity.status == 3) Modifier.clickable { actions.error(entity.error.orEmpty()) } else Modifier),
                        color = if (entity.status == 1) colorResource(R.color.material_green_500)
                            else MaterialTheme.colorScheme.error, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun CardAction(enabled: Boolean, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Box(Modifier.size(48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) { icon() }
}

@Composable
private fun ShareMenu(entity: ProxyEntity, actions: ProfileActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        CardAction(true, { open = true }) {
            Icon(painterResource(R.drawable.ic_social_share), stringResource(R.string.share),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (open) DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            @Composable fun entry(title: Int, variant: String, action: Int) {
                DropdownMenuItem(text = { Text(stringResource(title) + " / " + variant) },
                    onClick = { open = false; actions.share(entity, action) })
            }
            if (entity.haveStandardLink()) {
                entry(R.string.share_qr_nfc, stringResource(R.string.standard), R.id.action_standard_qr)
                entry(R.string.action_export_clipboard, stringResource(R.string.standard), R.id.action_standard_clipboard)
            }
            if (entity.haveLink()) {
                entry(R.string.share_qr_nfc, "SN Link", R.id.action_universal_qr)
                entry(R.string.action_export_clipboard, "SN Link", R.id.action_universal_clipboard)
            }
            entry(R.string.menu_configuration, stringResource(R.string.action_export_clipboard),
                R.id.action_config_export_clipboard)
            entry(R.string.menu_configuration, stringResource(R.string.action_export_file), R.id.action_config_export_file)
        }
    }
}
