package ink.qingwu.changting.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import coil.compose.AsyncImage
import ui.feice.mochi.basic.MochiAvatar
import ink.qingwu.changting.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import ui.feice.mochi.basic.MochiBrowserDefaults
import ui.feice.mochi.basic.MochiBrowserExternalPolicy
import ui.feice.mochi.basic.MochiBrowserSheet
import ui.feice.mochi.basic.MochiTextField
import ui.feice.mochi.basic.rememberMochiBrowserState

internal class ReadingState(context: Context) {
    private val prefs = context.getSharedPreferences("reading", Context.MODE_PRIVATE)
    var sources by mutableStateOf(prefs.getStringSet("feeds", emptySet()).orEmpty().sorted())
        private set
    val feeds = mutableStateMapOf<String, Subscription>()
    val failed = mutableStateMapOf<String, Boolean>()
    val pending = mutableStateMapOf<String, Boolean>()
    private val permits = Semaphore(4)

    fun change(address: String, add: Boolean) {
        sources = if (add) sources + address else sources - address
        prefs.edit().putStringSet("feeds", sources.toSet()).apply()
        feeds.remove(address)
        failed.remove(address)
    }

    suspend fun refresh(addresses: List<String>) = coroutineScope {
        for (address in addresses) {
            if (address in pending) continue
            pending[address] = true
            launch {
                try {
                    val feed = permits.withPermit { readSubscription(address) }
                    if (address in sources) {
                        feeds[address] = feed
                        failed.remove(address)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (address in sources) failed[address] = true
                } finally {
                    pending.remove(address)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReadingTab(padding: PaddingValues, state: ReadingState) {
    val browser = rememberMochiBrowserState()
    val scope = rememberCoroutineScope()
    val grid = rememberLazyStaggeredGridState()
    var managing by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val sources = state.sources
    val context = LocalContext.current.applicationContext
    val covers = remember(sources) {
        ImageLoader.Builder(context).okHttpClient(coverClient(sources))
            .diskCachePolicy(coil.request.CachePolicy.DISABLED).build()
    }
    DisposableEffect(covers) { onDispose { covers.shutdown() } }
    val feeds = state.feeds.toMap()
    val articles = remember(feeds) {
        feeds.values.flatMap { feed -> feed.stories.map { feed.name to it } }
            .sortedByDescending { it.second.published }.distinctBy { it.second.url }
    }
    val busy = state.pending.isNotEmpty()
    fun refresh(addresses: List<String>) { scope.launch { state.refresh(addresses) } }
    fun add() {
        val url = webAddress(input)?.toString()
        error = when {
            url == null -> "请输入完整的 http 或 https 地址"
            url in sources -> "已订阅这个地址"
            else -> {
                state.change(url, true)
                refresh(listOf(url))
                adding = false
                managing = false
                input = ""
                null
            }
        }
    }
    LaunchedEffect(Unit) { state.refresh(sources.filterNot { it in feeds }) }
    Column(Modifier.fillMaxSize().background(WeColors.BarBg)) {
        WeTopBar("发现") {
            if (sources.isNotEmpty()) AppIconButton({ managing = true }) {
                Icon(Icons.Outlined.Tune, "管理订阅")
            }
            AppIconButton({ adding = true }) { Icon(Icons.Outlined.Add, "添加订阅") }
        }
        if (sources.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())
                .verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Outlined.RssFeed, null, Modifier.size(80.dp).background(WeColors.Action.copy(alpha = .1f),
                    CircleShape).padding(18.dp), tint = WeColors.Action)
                Spacer(Modifier.height(20.dp))
                Text("订阅喜欢的博客", fontWeight = FontWeight.Bold, fontSize = 22.sp, color = WeColors.TextPrimary)
                Spacer(Modifier.height(8.dp))
                Text("添加 RSS 或 Atom 地址，在这里阅读新文章", color = WeColors.TextSecondary, fontSize = 14.sp)
                Spacer(Modifier.height(24.dp))
                AppButton({ adding = true }) { Text("添加 RSS 订阅") }
            }
        } else {
            PullToRefreshBox(isRefreshing = busy, onRefresh = { refresh(sources) }, modifier = Modifier.fillMaxSize()) {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(2), state = grid,
                    modifier = Modifier.fillMaxSize(), verticalItemSpacing = 12.dp,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(12.dp, 10.dp, 12.dp, padding.calculateBottomPadding() + 16.dp)
                ) {
                    if (state.failed.isNotEmpty() || (articles.isEmpty() && !busy)) {
                        item(span = StaggeredGridItemSpan.FullLine) {
                            Row(Modifier.fillMaxWidth().background(WeColors.ListBg, RoundedCornerShape(16.dp))
                                .padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (state.failed.isEmpty()) "暂无文章" else "${state.failed.size} 个订阅加载失败",
                                    Modifier.weight(1f), color = WeColors.TextSecondary, fontSize = 14.sp)
                                AppTextButton({ refresh(state.failed.keys.toList().ifEmpty { sources }) }, enabled = !busy) {
                                    Text("重试", color = WeColors.Action)
                                }
                            }
                        }
                    }
                    items(articles, key = { it.second.url }) { (name, story) ->
                        StoryCard(name, story, covers) { browser.open(story.url) }
                    }
                }
            }
        }
    }
    if (managing && !adding) AppDialog(
        onDismissRequest = { managing = false }, title = { Text("管理订阅") },
        text = {
            Column {
                sources.forEach { address ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(feeds[address]?.name ?: webAddress(address)?.host.orEmpty(), fontWeight = FontWeight.SemiBold)
                            Text(address, fontSize = 12.sp, color = WeColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (address in state.failed) Text("加载失败", color = WeColors.ErrorText, fontSize = 12.sp)
                        }
                        AppIconButton({
                            state.change(address, false)
                            if (state.sources.isEmpty()) managing = false
                        }) { Icon(Icons.Outlined.DeleteOutline, "删除订阅", tint = WeColors.ErrorText) }
                    }
                }
            }
        },
        confirmButton = { AppTextButton({ adding = true }) { Text("添加订阅") } },
        dismissButton = { AppTextButton({ managing = false }) { Text("完成") } }
    )
    if (adding) AppDialog(
        onDismissRequest = { adding = false; error = null }, title = { Text("添加 RSS 订阅") },
        text = {
            Column {
                val options = KeyboardOptions(keyboardType = KeyboardType.Uri)
                if (useMochi) MochiTextField(input, { input = it; error = null }, Modifier.fillMaxWidth(),
                    placeholder = "RSS 或 Atom 地址", keyboardOptions = options)
                else OutlinedTextField(input, { input = it; error = null }, Modifier.fillMaxWidth(),
                    placeholder = { Text("RSS 或 Atom 地址") }, singleLine = true, keyboardOptions = options)
                error?.let { Text(it, color = WeColors.ErrorText, fontSize = 13.sp) }
            }
        },
        confirmButton = { AppTextButton(::add, enabled = input.isNotBlank()) { Text("订阅") } },
        dismissButton = { AppTextButton({ adding = false; error = null }) { Text("取消") } }
    )
    MochiBrowserSheet(browser, behavior = MochiBrowserDefaults.behavior(
        javaScriptEnabled = false, domStorageEnabled = false, externalPolicy = MochiBrowserExternalPolicy.Block))
}

@Composable
private fun StoryCard(name: String, story: Story, covers: ImageLoader, open: () -> Unit) {
    var hasImage by remember(story.cover) { mutableStateOf(story.cover != null) }
    var ratio by remember(story.cover) { mutableFloatStateOf(1.45f) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(WeColors.ListBg).clickable(onClick = open)) {
        if (hasImage) AsyncImage(
            model = story.cover, imageLoader = covers, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().aspectRatio(ratio).background(WeColors.InputBg),
            onSuccess = {
                val size = it.painter.intrinsicSize
                if (size.width > 0 && size.height > 0) ratio = (size.width / size.height).coerceIn(.7f, 2f)
            },
            onError = { hasImage = false }
        )
        Column(Modifier.padding(13.dp)) {
            Text(story.title, fontSize = if (hasImage) 16.sp else 18.sp, lineHeight = 24.sp,
                fontWeight = FontWeight.SemiBold, color = WeColors.TextPrimary, maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (!hasImage && story.excerpt.isNotBlank() && !story.title.startsWith(story.excerpt)) {
                Text(story.excerpt, Modifier.padding(top = 8.dp), fontSize = 14.sp, lineHeight = 21.sp,
                    color = WeColors.TextSecondary, maxLines = 5, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                MochiAvatar(initials = name.substring(0, name.offsetByCodePoints(0, 1)).uppercase(), size = 26.dp)
                Column(Modifier.padding(start = 7.dp)) {
                    Text(name, fontSize = 12.sp, lineHeight = 17.sp, color = WeColors.TextPrimary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (story.published > 0) Text(DateUtils.getRelativeTimeSpanString(story.published).toString(),
                        fontSize = 11.sp, lineHeight = 15.sp, color = WeColors.TextSecondary)
                }
            }
        }
    }
}
