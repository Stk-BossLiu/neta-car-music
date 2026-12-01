package io.neta.music.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.neta.music.data.AutoPlayContent
import io.neta.music.data.AutoPlayKind
import io.neta.music.data.ProviderInfo
import io.neta.music.ui.MusicActions
import io.neta.music.ui.MusicChip
import io.neta.music.ui.MusicUiState
import io.neta.music.ui.MusicViewModel
import io.neta.music.ui.adaptive.DialogAvoidsFold
import io.neta.music.ui.components.AdaptiveSheet
import io.neta.music.ui.components.ListRow
import io.neta.music.ui.components.SectionLabel
import io.neta.music.ui.components.SegmentGap
import io.neta.music.ui.providerName
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay

/** 一级面板里的分组，顺序就是显示顺序。 */
private enum class AutoPlayGroup(val label: String, val kinds: List<AutoPlayKind>) {
    Continue("接续", listOf(AutoPlayKind.Resume)),
    Charts("榜单", listOf(AutoPlayKind.HotChart, AutoPlayKind.NewChart, AutoPlayKind.Chart)),
    Mine("我的", listOf(AutoPlayKind.Favorites, AutoPlayKind.History, AutoPlayKind.Playlist, AutoPlayKind.LocalMusic)),
    Recommend("推荐", listOf(AutoPlayKind.QuickListen, AutoPlayKind.Mode)),
    Request("点歌", listOf(AutoPlayKind.Artist, AutoPlayKind.Genre)),
    Cloud("云端", listOf(AutoPlayKind.CloudPlaylist, AutoPlayKind.Album)),
}

/** 要再选一次的选项：进二级列表，或填关键词。 */
private val AutoPlayKind.needsPick: Boolean
    get() = when (this) {
        AutoPlayKind.Chart, AutoPlayKind.Playlist, AutoPlayKind.Mode, AutoPlayKind.Artist,
        AutoPlayKind.Genre, AutoPlayKind.CloudPlaylist, AutoPlayKind.Album -> true
        else -> false
    }

/** 要看过设备上有什么才能选的选项；「继续播放」和两个关键词随时能选。 */
private val AutoPlayKind.needsOptions: Boolean
    get() = when (this) {
        AutoPlayKind.Resume, AutoPlayKind.Artist, AutoPlayKind.Genre -> false
        else -> true
    }

/** 设置页那一行的说明：现在选的是什么。 */
internal fun autoPlaySummary(content: AutoPlayContent, providers: List<ProviderInfo>): String = when (content.kind) {
    AutoPlayKind.Resume -> "接着上次的歌曲和进度播放"
    AutoPlayKind.HotChart -> "启动时放最新的热歌榜"
    AutoPlayKind.NewChart -> "启动时放最新的新歌榜"
    AutoPlayKind.Chart -> "启动时放榜单「${content.name}」"
    AutoPlayKind.Favorites -> "启动时放收藏的全部歌曲"
    AutoPlayKind.History -> "启动时放最近听过的歌"
    AutoPlayKind.Playlist -> "启动时放歌单「${content.name}」"
    AutoPlayKind.LocalMusic -> "启动时放这台设备里的音乐，不用联网"
    AutoPlayKind.QuickListen -> "启动时按听歌模式推荐，不用自己挑"
    AutoPlayKind.Mode -> "启动时开启「${content.mode?.name.orEmpty()}」"
    AutoPlayKind.Artist -> "启动时放「${content.keyword}」的热门歌曲"
    AutoPlayKind.Genre -> "启动时放「${content.keyword}」相关的歌"
    AutoPlayKind.CloudPlaylist -> "启动时放${providerName(providers, content.provider)}的歌单「${content.name}」"
    AutoPlayKind.Album -> "启动时放专辑《${content.name}》"
}

/** 选项现在不能选的原因；能选返回 null。 */
private fun autoPlayBlocked(kind: AutoPlayKind, options: MusicViewModel.AutoPlayOptions): String? = when (kind) {
    AutoPlayKind.HotChart, AutoPlayKind.NewChart, AutoPlayKind.Chart ->
        "没有支持榜单的平台".takeIf { options.chartProviders.isEmpty() }
    AutoPlayKind.Favorites -> "还没有收藏的歌曲".takeIf { options.favoriteCount == 0 }
    AutoPlayKind.History -> "还没有播放记录".takeIf { options.historyCount == 0 }
    AutoPlayKind.Playlist -> "还没有自建歌单".takeIf { options.playlists.isEmpty() }
    AutoPlayKind.LocalMusic -> "这台设备上还没有本地音乐".takeIf { !options.localSongs }
    AutoPlayKind.QuickListen, AutoPlayKind.Mode -> "没有支持听歌模式的平台".takeIf { options.modeProviders.isEmpty() }
    AutoPlayKind.CloudPlaylist -> "没有已登录且支持歌单的平台".takeIf { options.cloudProviders.isEmpty() }
    AutoPlayKind.Album -> "没有支持专辑的平台".takeIf { options.albumProviders.isEmpty() }
    else -> null
}

/** 已选的那一个现在还在不在：歌单被删、平台被停用或没登录时说明原因；没问题返回 null。 */
private fun autoPlayGone(kind: AutoPlayKind, current: AutoPlayContent, options: MusicViewModel.AutoPlayOptions): String? {
    if (current.kind != kind) return null
    val modeProvider = current.mode?.source.orEmpty().ifBlank { current.provider }
    return when (kind) {
        AutoPlayKind.Playlist -> "这张歌单已经不在了".takeIf { options.playlists.none { it.id == current.id } }
        AutoPlayKind.Chart -> "这个平台已经停用".takeIf { options.chartProviders.none { it.id == current.provider } }
        AutoPlayKind.Mode -> "这个平台已经停用".takeIf { options.modeProviders.none { it.id == modeProvider } }
        AutoPlayKind.CloudPlaylist -> "这个平台没登录或已停用".takeIf { options.cloudProviders.none { it.id == current.provider } }
        AutoPlayKind.Album -> "这个平台已经停用".takeIf { options.albumProviders.none { it.id == current.provider } }
        else -> null
    }
}

/** 一级面板里每个选项下面的一句话。 */
private fun autoPlayDescription(kind: AutoPlayKind, current: AutoPlayContent): String {
    val chosen = current.kind == kind
    return when (kind) {
        AutoPlayKind.Resume -> "从上次的歌曲和进度接着放"
        AutoPlayKind.HotChart -> "平台官方热歌榜，每次启动都是最新的"
        AutoPlayKind.NewChart -> "平台官方新歌榜，找不到时改放热歌榜"
        AutoPlayKind.Chart -> if (chosen) "已选「${current.name}」" else "从榜单里挑一张，每次启动放最新的"
        AutoPlayKind.Favorites -> "收藏的全部歌曲，从第一首放"
        AutoPlayKind.History -> "最近听过的歌，从第一首放"
        AutoPlayKind.Playlist -> if (chosen) "已选「${current.name}」" else "从自建歌单里挑一张"
        AutoPlayKind.LocalMusic -> "这台设备里的音乐，不用联网"
        AutoPlayKind.QuickListen -> "按听歌模式推荐，队列尾部自动续歌"
        AutoPlayKind.Mode -> if (chosen) "已选「${current.mode?.name.orEmpty()}」" else "从听歌模式里挑一个"
        AutoPlayKind.Artist -> if (chosen) "「${current.keyword}」" else "填一位歌手的名字，放他的热门歌曲"
        AutoPlayKind.Genre -> if (chosen) "「${current.keyword}」" else "填一种风格、心情或场景，比如摇滚、适合开车"
        AutoPlayKind.CloudPlaylist -> if (chosen) "已选「${current.name}」" else "平台上自己的歌单，要先登录"
        AutoPlayKind.Album -> if (chosen) "已选《${current.name}》" else "搜一张专辑，从第一首放"
    }
}

/** 「启动后播放」：设置页的一行入口，点开选启动后自动播放放什么。 */
@Composable
internal fun AutoPlayContentRow(state: MusicUiState, actions: MusicActions) {
    var open by rememberSaveable { mutableStateOf(false) }
    // 正在二级选择或填关键词的选项，存枚举名，重建后还能恢复
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    var options by remember { mutableStateOf<MusicViewModel.AutoPlayOptions?>(null) }
    // 面板打开时才查各选项现在能不能选，每次打开都重查一遍
    LaunchedEffect(open) {
        if (open) options = loadAutoPlayOptions(actions)
    }
    // 重建后直接回到二级列表时手上还没有数据，补查一次
    LaunchedEffect(picking) {
        if (picking != null && options == null) options = loadAutoPlayOptions(actions)
    }
    ListRow(
        title = "启动后播放",
        index = 0,
        count = 1,
        onClick = { open = true },
        summary = autoPlaySummary(state.autoPlayContent, state.providers),
    )
    if (open) {
        AutoPlayContentSheet(
            current = state.autoPlayContent,
            options = options,
            actions = actions,
            onDismiss = { open = false },
            onPick = { kind ->
                picking = kind.name
                open = false
            },
        )
    }
    picking?.let { name ->
        AutoPlayKind.entries.firstOrNull { it.name == name }?.let { kind ->
            val content = state.autoPlayContent
            when (kind) {
                AutoPlayKind.Artist, AutoPlayKind.Genre -> AutoPlayKeywordDialog(
                    kind = kind,
                    initial = content.keyword.takeIf { content.kind == kind }.orEmpty(),
                    onSave = { keyword ->
                        actions.setAutoPlayContent(AutoPlayContent(kind, keyword = keyword))
                        picking = null
                    },
                    onDismiss = { picking = null },
                )
                else -> options?.let { loaded ->
                    AutoPlayPickSheet(kind, content, loaded, actions, onDismiss = { picking = null })
                }
            }
        }
    }
}

private suspend fun loadAutoPlayOptions(actions: MusicActions): MusicViewModel.AutoPlayOptions? = try {
    actions.autoPlayOptions()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

/** 面板内容的滚动列，同「默认浏览来源」面板。 */
@Composable
private fun sheetBody(): Modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)

/** 单选列表里的一行：选中打勾，电视上初始焦点落在选中项；[enabled] 为 false 时整行变淡、点不了。 */
@Composable
private fun AutoPlayOptionRow(
    title: String,
    index: Int,
    count: Int,
    selected: Boolean,
    focus: FocusRequester,
    onClick: (() -> Unit)?,
    summary: String = "",
    /** 点进去还有一层选择（榜单、歌单、关键词）：没选中时行尾画箭头。 */
    leadsTo: Boolean = false,
    enabled: Boolean = true,
) {
    ListRow(
        title = title,
        index = index,
        count = count,
        onClick = if (enabled) onClick else null,
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.5f)
            .then(if (selected) Modifier.focusRequester(focus) else Modifier)
            // 单选列表：每行都读出选中 / 未选中
            .semantics {
                role = Role.RadioButton
                this.selected = selected
            },
        summary = summary,
        selected = selected,
        showChevron = false,
        trailing = when {
            !enabled -> null
            selected -> ({ Icon(Icons.Filled.Check, null) })
            leadsTo -> ({ Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) })
            else -> null
        },
    )
}

/** 一级面板：按分类分组的单选列表，样式同「默认浏览来源」面板。 */
@Composable
private fun AutoPlayContentSheet(
    current: AutoPlayContent,
    options: MusicViewModel.AutoPlayOptions?,
    actions: MusicActions,
    onDismiss: () -> Unit,
    onPick: (AutoPlayKind) -> Unit,
) {
    val focus = remember { FocusRequester() }
    SettingsTvFocus(focus)
    AdaptiveSheet(onDismiss = onDismiss, title = "启动后播放", subtitle = "打开应用后自动播放时放什么") {
        Column(sheetBody(), verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
            AutoPlayGroup.entries.forEach { group ->
                SectionLabel(group.label)
                group.kinds.forEachIndexed { index, kind ->
                    val selected = kind == current.kind
                    val blocked = when {
                        options == null && kind.needsOptions -> "正在检查…"
                        options != null -> autoPlayBlocked(kind, options)
                        else -> null
                    }
                    // 设置不自动改写：已选的歌单被删、平台被停用时照常显示这一项，只是说明原因
                    val description = autoPlayDescription(kind, current)
                    val gone = options?.let { autoPlayGone(kind, current, it) }
                    AutoPlayOptionRow(
                        title = kind.label,
                        index = index,
                        count = group.kinds.size,
                        selected = selected,
                        focus = focus,
                        summary = blocked ?: if (gone == null) description else "$description，$gone",
                        leadsTo = kind.needsPick,
                        enabled = blocked == null,
                        onClick = if (blocked != null) {
                            null
                        } else {
                            {
                                if (kind.needsPick) {
                                    onPick(kind)
                                } else {
                                    actions.setAutoPlayContent(AutoPlayContent(kind))
                                    onDismiss()
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

/**
 * 二级选择的面板：自建歌单直接列出来；榜单、听歌模式、平台歌单、专辑上面切平台（只有一个平台就不显示），
 * 下面是那个平台的列表。专辑要先输入名字搜索。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AutoPlayPickSheet(
    kind: AutoPlayKind,
    current: AutoPlayContent,
    options: MusicViewModel.AutoPlayOptions,
    actions: MusicActions,
    onDismiss: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    if (kind == AutoPlayKind.Playlist) {
        SettingsTvFocus(focus)
        AdaptiveSheet(onDismiss = onDismiss, title = kind.label, subtitle = "选一张自建歌单，启动时从第一首放") {
            Column(sheetBody(), verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                options.playlists.forEachIndexed { index, playlist ->
                    AutoPlayOptionRow(
                        title = playlist.name,
                        index = index,
                        count = options.playlists.size,
                        selected = current.kind == kind && playlist.id == current.id,
                        focus = focus,
                        onClick = {
                            actions.setAutoPlayContent(AutoPlayContent(kind, id = playlist.id, name = playlist.name))
                            onDismiss()
                        },
                    )
                }
                if (options.playlists.isEmpty()) SettingsNote("还没有自建歌单，先到「我的」里建一张")
            }
        }
        return
    }
    val providers = when (kind) {
        AutoPlayKind.Chart -> options.chartProviders
        AutoPlayKind.Mode -> options.modeProviders
        AutoPlayKind.CloudPlaylist -> options.cloudProviders
        else -> options.albumProviders
    }
    var provider by remember(kind) {
        mutableStateOf(providers.firstOrNull { it.id == current.provider }?.id ?: providers.firstOrNull()?.id.orEmpty())
    }
    var keyword by remember(kind) { mutableStateOf("") }
    var retry by remember(kind) { mutableIntStateOf(0) }
    val search = keyword.trim()
    val result by produceState<Result<List<MusicViewModel.AutoPlayPick>>?>(initialValue = null, provider, search, retry) {
        if (kind == AutoPlayKind.Album) {
            // 输入停一下再搜，别每敲一个字发一次请求
            delay(400)
            value = if (search.isEmpty()) null else actions.autoPlayAlbums(provider, search)
        } else {
            value = when (kind) {
                AutoPlayKind.Chart -> actions.autoPlayCharts(provider)
                AutoPlayKind.CloudPlaylist -> actions.autoPlayCloudPlaylists(provider)
                else -> actions.autoPlayModes(provider)
            }
        }
    }
    val items = result?.getOrNull()
    SettingsTvFocus(focus, items)
    AdaptiveSheet(onDismiss = onDismiss, title = kind.label, subtitle = "启动时从第一首放") {
        Column(sheetBody(), verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
            if (providers.size > 1) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    providers.forEach { platform ->
                        MusicChip(platform.name, selected = platform.id == provider, onClick = { provider = platform.id })
                    }
                }
            }
            if (kind == AutoPlayKind.Album) {
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("专辑或歌手的名字") },
                    singleLine = true,
                )
            }
            val error = result?.exceptionOrNull()?.message
            when {
                result == null && kind == AutoPlayKind.Album -> SettingsNote("输入名字开始搜索")
                result == null -> LoadingIndicator(Modifier.padding(16.dp).size(28.dp))
                error != null -> AutoPlayRetryRow(error) { retry++ }
                items.isNullOrEmpty() -> SettingsNote("这里什么都没有")
                else -> items.forEachIndexed { index, item ->
                    AutoPlayOptionRow(
                        title = item.name,
                        index = index,
                        count = items.size,
                        selected = current.kind == kind && current.provider == provider && item.id == current.id,
                        focus = focus,
                        summary = item.detail,
                        onClick = {
                            actions.setAutoPlayContent(
                                if (kind == AutoPlayKind.Mode) {
                                    AutoPlayContent(kind, provider = provider, id = item.id, name = item.name, mode = item.mode)
                                } else {
                                    AutoPlayContent(kind, provider = provider, id = item.id, name = item.name)
                                },
                            )
                            onDismiss()
                        },
                    )
                }
            }
        }
    }
}

/** 读取失败：说明原因，给一个重试按钮。 */
@Composable
private fun AutoPlayRetryRow(message: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SettingsNote(message.ifBlank { "读取失败" })
        TextButton(onClick = onRetry) { Text("重试") }
    }
}

/** 固定歌手 / 风格的关键词；内容非空才能保存。 */
@Composable
private fun AutoPlayKeywordDialog(kind: AutoPlayKind, initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val artist = kind == AutoPlayKind.Artist
    var value by remember(kind) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            DialogAvoidsFold()
            Text(kind.label)
        },
        text = {
            Column {
                Text(
                    if (artist) "启动时放这位歌手的热门歌曲。" else "启动时放这个风格、心情或场景里的歌。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    placeholder = { Text(if (artist) "歌手名，例如 周杰伦" else "例如 摇滚、适合开车") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(value.trim()) }, enabled = value.isNotBlank()) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
