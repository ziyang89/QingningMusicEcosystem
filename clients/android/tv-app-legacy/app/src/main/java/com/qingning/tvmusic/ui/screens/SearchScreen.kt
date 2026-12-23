package com.qingning.tvmusic.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingning.tvmusic.data.OnlineAssets
import com.qingning.tvmusic.data.PinyinSearch
import com.qingning.tvmusic.data.model.Track
import com.qingning.tvmusic.ui.TvTrackRow
import com.qingning.tvmusic.ui.TvViewModel
import com.qingning.tvmusic.ui.components.AlbumArt
import com.qingning.tvmusic.ui.components.Glass
import com.qingning.tvmusic.ui.theme.FnColor
import com.qingning.tvmusic.ui.theme.FnShape
import com.qingning.tvmusic.ui.tvInteractive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 电视搜索：**不使用系统输入法**，改用内置九宫格键盘（遥控器方向键选键 + 确认键输入）。
 * - 九宫格 T9：数字键直接输入（955 → zjl → 周杰伦）；点数字键（2–9）弹出圆形字母选择盘
 *   （如 2 → 2 / A / B / C：左 A、上 B、右 C，7/9 四个字母多一个下），方向键挑选、确认键输入
 * - 键盘打开时左侧九宫格 + 右侧实时结果；按「搜索」键收起键盘并把焦点交给首条结果，按返回键先收键盘/关选择盘
 * - 键盘收起后整条搜索条可聚焦，确认键再次打开键盘，↓ 直接进入结果 / 歌手列表
 * - 后台线程建立「原文 + 分段全拼 + 首字母」索引；结果显示相关度排序
 */
@Composable
fun SearchScreen(vm: TvViewModel, refocusTick: Int = 0) {
    val query = vm.search
    val scope = rememberCoroutineScope()
    val pillFocus = remember { FocusRequester() }
    val firstKeyFocus = remember { FocusRequester() }
    val firstResultFocus = remember { FocusRequester() }
    val firstArtistFocus = remember { FocusRequester() }
    var keyboardOpen by remember { mutableStateOf(true) }
    // 九宫格字母选择盘：当前弹出的数字键 + 选中项（0 = 数字本身，1..4 = 左/上/右/下的字母）
    var popupDigit by remember { mutableStateOf<Char?>(null) }
    var popupIndex by remember { mutableStateOf(0) }

    // 首字母索引在后台线程构建（约 4000 首也就几十毫秒），不卡首帧
    val index by produceState(initialValue = emptyList<PinyinSearch.Entry>(), key1 = vm.tracks) {
        value = if (vm.tracks.isEmpty()) emptyList()
        else withContext(Dispatchers.Default) { PinyinSearch.build(vm.tracks) }
    }
    val indexing = vm.tracks.isNotEmpty() && index.isEmpty() && query.isNotBlank()
    val results = remember(query, index) {
        if (query.isBlank() || index.isEmpty()) emptyList()
        else PinyinSearch.search(index, query).take(300)
    }
    val artists = remember(vm.tracks) { vm.artistGroups().take(14) }

    LaunchedEffect(Unit) {
        delay(200)
        runCatching { (if (keyboardOpen) firstKeyFocus else pillFocus).requestFocus() }
    }
    LaunchedEffect(refocusTick) {
        if (refocusTick > 0) {
            delay(120)
            runCatching { (if (keyboardOpen) firstKeyFocus else pillFocus).requestFocus() }
        }
    }

    // 返回键：字母选择盘打开 → 先关选择盘；键盘打开 → 先收键盘（不离开搜索页）
    BackHandler(enabled = popupDigit != null) {
        popupDigit = null
    }
    BackHandler(enabled = keyboardOpen) {
        popupDigit = null
        keyboardOpen = false
        scope.launch {
            delay(80)
            runCatching { pillFocus.requestFocus() }
        }
    }

    fun openKeyboard() {
        keyboardOpen = true
        scope.launch {
            delay(80)
            runCatching { firstKeyFocus.requestFocus() }
        }
    }

    // 按「搜索」键：收起键盘并进入结果（没有结果时回到搜索条）
    fun submitSearch() {
        popupDigit = null
        keyboardOpen = false
        scope.launch {
            delay(80)
            runCatching { (if (results.isNotEmpty()) firstResultFocus else pillFocus).requestFocus() }
        }
    }

    // 九宫格键帽：1 直接输入数字；2–9 弹出字母选择盘（2 / A / B / C）；0 是空格
    val onKey: (Char) -> Unit = { d ->
        if (d == '1') {
            if (vm.search.length < 18) vm.search += "1"
        } else if (vm.search.length < 18) {
            popupDigit = d
            popupIndex = 0
        }
    }
    // 实体数字/字母键（遥控器数字键、外接键盘）：按 T9 直接输入数字，不弹选择盘
    val onDigitInput: (Char) -> Unit = { d -> if (vm.search.length < 18) vm.search += d }
    val onSpace: () -> Unit = { if (vm.search.isNotEmpty() && !vm.search.endsWith(" ")) vm.search += " " }
    val onDelete: () -> Unit = { if (vm.search.isNotEmpty()) vm.search = vm.search.dropLast(1) }
    val onClear: () -> Unit = { vm.search = "" }

    /** 字母选择盘打开时的按键：方向键切换候选（左/上/右/下 = 第 1/2/3/4 个字母，下或回位 = 数字本身），确认输入，返回关闭；其余键吞掉防止穿透键盘 */
    // 选择盘在 KeyDown 时把 popupDigit 置空后，紧接着的 KeyUp 不能再放行（否则会触发底下的数字键再次弹出选择盘）
    val popupHeld = remember { booleanArrayOf(false) }
    fun popupKey(e: KeyEvent): Boolean {
        if (e.type == KeyEventType.KeyUp) {
            if (popupHeld[0]) {
                popupHeld[0] = false
                return true
            }
            return popupDigit != null
        }
        if (e.type != KeyEventType.KeyDown) return popupDigit != null
        val digit = popupDigit ?: return false
        popupHeld[0] = true
        val letters = t9Letters(digit)
        when (e.key) {
            Key.DirectionLeft -> popupIndex = 1
            Key.DirectionUp -> popupIndex = 2
            Key.DirectionRight -> popupIndex = 3
            Key.DirectionDown -> popupIndex = when {
                popupIndex == 4 -> 0
                letters.size >= 4 -> 4
                else -> 0
            }
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                val idx = popupIndex.coerceIn(0, letters.size)
                if (vm.search.length < 18) {
                    vm.search += if (idx == 0) digit.toString() else letters[idx - 1].lowercaseChar().toString()
                }
                popupDigit = null
            }
            Key.Back, Key.Escape -> popupDigit = null
            else -> Unit
        }
        return true
    }

    if (keyboardOpen) {
        Box(
            Modifier
                .fillMaxSize()
                .onPreviewKeyEvent { e -> popupKey(e) },
        ) {
            Row(Modifier.fillMaxSize()) {
                // 左列：搜索条（只读显示）+ 九宫格键盘
                Column(Modifier.width(380.dp).fillMaxHeight()) {
                    SearchPill(
                        query = query,
                        hint = "按九宫格输入，数字搜首字母",
                        focusable = false,
                    )
                    Spacer(Modifier.height(12.dp))
                    T9Keyboard(
                        onKey = onKey,
                        onDigitInput = onDigitInput,
                        onSpace = onSpace,
                        onDelete = onDelete,
                        onClear = onClear,
                        onSearch = { submitSearch() },
                        firstKeyModifier = Modifier.focusRequester(firstKeyFocus),
                    )
                }
                Spacer(Modifier.width(20.dp))
                // 右列：实时结果 / 按歌手浏览
                if (query.isBlank()) {
                    BrowsePane(
                        vm = vm,
                        artists = artists,
                        firstArtistFocus = null,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                } else {
                    ResultsPane(
                        vm = vm,
                        query = query,
                        results = results,
                        indexing = indexing,
                        firstResultFocus = null,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
            // 字母选择盘：浮在九宫格上方（参考图：圆心在键盘上半区，覆盖 2/5 键附近）
            val pd = popupDigit
            if (pd != null) {
                T9OptionWheel(
                    digit = pd,
                    selected = popupIndex,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 97.dp, y = 62.dp),
                )
            }
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            SearchPill(
                query = query,
                hint = if (query.isEmpty()) "搜歌名 / 歌手 / 首字母 · 按确认键输入" else "按确认键继续输入 · ↓ 进入结果",
                focusable = true,
                focusRequester = pillFocus,
                onClick = { openKeyboard() },
                onKey = { e ->
                    if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) {
                        if (query.isNotBlank() && results.isNotEmpty()) {
                            runCatching { firstResultFocus.requestFocus() }
                            true
                        } else if (artists.isNotEmpty()) {
                            runCatching { firstArtistFocus.requestFocus() }
                            true
                        } else false
                    } else false
                },
            )
            Spacer(Modifier.height(18.dp))
            if (query.isBlank()) {
                BrowsePane(
                    vm = vm,
                    artists = artists,
                    firstArtistFocus = firstArtistFocus,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
                ResultsPane(
                    vm = vm,
                    query = query,
                    results = results,
                    indexing = indexing,
                    firstResultFocus = firstResultFocus,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}

/** 搜索显示条：只读展示当前输入（数字 / 首字母 / 空格），不挂系统输入法 */
@Composable
private fun SearchPill(
    query: String,
    hint: String,
    focusable: Boolean,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit = {},
    onKey: ((KeyEvent) -> Boolean)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    var chain = modifier.fillMaxWidth().height(66.dp)
    if (focusable) {
        if (focusRequester != null) chain = chain.focusRequester(focusRequester)
        if (onKey != null) chain = chain.onPreviewKeyEvent { e -> onKey(e) }
        chain = chain.tvInteractive(interaction, FnShape.Full, focusScale = 1.01f, onClick = onClick)
    }
    Row(
        chain
            .background(Glass.FillStrong, FnShape.Full)
            .background(Glass.TopSheen, FnShape.Full)
            .then(
                if (focused) Modifier.border(2.dp, FnColor.Mint, FnShape.Full)
                else Modifier.border(1.dp, Glass.StrokePill, FnShape.Full),
            )
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Rounded.Search,
            null,
            tint = if (focused) FnColor.Mint else FnColor.Fg3,
            modifier = Modifier.size(26.dp),
        )
        Spacer(Modifier.width(12.dp))
        if (query.isEmpty()) {
            Text(
                hint,
                fontSize = 17.sp,
                color = FnColor.Fg3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Text(
                query,
                fontSize = 22.sp,
                fontWeight = FontWeight.W700,
                color = FnColor.Fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 九宫格 T9 键盘：1–9 + 清空 / 0 空格 / 删除 + 搜索；点 2–9 弹出字母选择盘，实体按键按 T9 直接输入数字 */
@Composable
private fun T9Keyboard(
    onKey: (Char) -> Unit,
    onDigitInput: (Char) -> Unit,
    onSpace: () -> Unit,
    onDelete: () -> Unit,
    onClear: () -> Unit,
    onSearch: () -> Unit,
    firstKeyModifier: Modifier = Modifier,
    modifier: Modifier = Modifier,
) {
    val keyMod = Modifier.width(120.dp).height(52.dp)
    Column(
        modifier
            .fillMaxWidth()
            .onPreviewKeyEvent { e ->
                // 实体遥控器 / 键盘的数字键与字母键也可以直接输入（字母按 T9 映射成数字）
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (e.key == Key.Backspace || e.key == Key.Delete) {
                    onDelete()
                    return@onPreviewKeyEvent true
                }
                val ch = t9OfKey(e.key)
                if (ch != null) {
                    if (ch == ' ') onSpace() else onDigitInput(ch)
                    true
                } else false
            },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            T9Key("1", null, modifier = keyMod) { onKey('1') }
            T9Key("2", "ABC", modifier = keyMod.then(firstKeyModifier)) { onKey('2') }
            T9Key("3", "DEF", modifier = keyMod) { onKey('3') }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            T9Key("4", "GHI", modifier = keyMod) { onKey('4') }
            T9Key("5", "JKL", modifier = keyMod) { onKey('5') }
            T9Key("6", "MNO", modifier = keyMod) { onKey('6') }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            T9Key("7", "PQRS", modifier = keyMod) { onKey('7') }
            T9Key("8", "TUV", modifier = keyMod) { onKey('8') }
            T9Key("9", "WXYZ", modifier = keyMod) { onKey('9') }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            T9Key("清空", null, modifier = keyMod, onClick = onClear)
            T9Key("0", "空格", modifier = keyMod, onClick = onSpace)
            T9Key("⌫", "删除", modifier = keyMod, onClick = onDelete)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            T9Key("搜索", null, accent = true, modifier = Modifier.fillMaxWidth().height(44.dp), onClick = onSearch)
        }
    }
}

/** 九宫格数字键对应的 T9 字母（按顺序：左 / 上 / 右 / 下） */
private fun t9Letters(digit: Char): List<Char> = when (digit) {
    '2' -> listOf('A', 'B', 'C')
    '3' -> listOf('D', 'E', 'F')
    '4' -> listOf('G', 'H', 'I')
    '5' -> listOf('J', 'K', 'L')
    '6' -> listOf('M', 'N', 'O')
    '7' -> listOf('P', 'Q', 'R', 'S')
    '8' -> listOf('T', 'U', 'V')
    '9' -> listOf('W', 'X', 'Y', 'Z')
    else -> emptyList()
}

/**
 * 九宫格字母选择盘（参考图）：圆形盘面，中心是数字本身，左/上/右/下四个扇区是字母
 * （如 2 → 中心 2，左 A、上 B、右 C；7/9 四个字母多一个下方）。
 * 白色/薄荷高亮表示当前选中：确认键输入选中项，方向键切换候选。
 */
@Composable
private fun T9OptionWheel(
    digit: Char,
    selected: Int,
    modifier: Modifier = Modifier,
) {
    val letters = t9Letters(digit)
    val wheelSize = 188.dp
    Box(modifier.size(wheelSize)) {
        Canvas(Modifier.matchParentSize()) {
            val r = size.minDimension / 2f
            val c = center
            val ring = r - 2.dp.toPx()
            val inner = 37.dp.toPx()
            // 盘面底：径向渐变玻璃
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF3A3350), Color(0xFF1B1626), Color(0xFF120E18)),
                    center = c,
                    radius = r,
                ),
                radius = r,
                center = c,
            )
            // 选中扇区高亮（左 135° / 上 225° / 右 315° / 下 45°，各 90°）
            val arcStart = when (selected) {
                1 -> 135f
                2 -> 225f
                3 -> 315f
                4 -> 45f
                else -> -1f
            }
            if (arcStart >= 0f && selected - 1 < letters.size) {
                drawArc(
                    color = FnColor.Mint.copy(alpha = 0.24f),
                    startAngle = arcStart,
                    sweepAngle = 90f,
                    useCenter = true,
                    topLeft = Offset(c.x - ring, c.y - ring),
                    size = Size(ring * 2f, ring * 2f),
                )
            }
            // 四条对角分割线（中心圆边缘 → 外缘）
            listOf(-135.0, -45.0, 45.0, 135.0).forEach { deg ->
                val a = Math.toRadians(deg)
                val cs = kotlin.math.cos(a).toFloat()
                val sn = kotlin.math.sin(a).toFloat()
                drawLine(
                    color = Color.White.copy(alpha = 0.14f),
                    start = Offset(c.x + cs * inner, c.y + sn * inner),
                    end = Offset(c.x + cs * ring, c.y + sn * ring),
                    strokeWidth = 1.5.dp.toPx(),
                )
            }
            // 外圈薄荷描边
            drawCircle(
                color = FnColor.Mint.copy(alpha = 0.62f),
                radius = ring,
                center = c,
                style = Stroke(width = 2.dp.toPx()),
            )
            // 中心圆（数字）
            drawCircle(
                color = if (selected == 0) FnColor.Mint else Color(0xFF2C2638),
                radius = inner,
                center = c,
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.10f),
                radius = inner,
                center = c,
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }
        // 中心数字
        Text(
            digit.toString(),
            modifier = Modifier.align(Alignment.Center),
            fontSize = 22.sp,
            fontWeight = FontWeight.W800,
            color = if (selected == 0) FnColor.OnBrand else FnColor.Fg,
        )
        // 左 / 上 / 右 / 下的字母
        letters.getOrNull(0)?.let { ch ->
            WheelLetter(ch, selected == 1, Modifier.align(Alignment.CenterStart).padding(start = 24.dp))
        }
        letters.getOrNull(1)?.let { ch ->
            WheelLetter(ch, selected == 2, Modifier.align(Alignment.TopCenter).padding(top = 18.dp))
        }
        letters.getOrNull(2)?.let { ch ->
            WheelLetter(ch, selected == 3, Modifier.align(Alignment.CenterEnd).padding(end = 24.dp))
        }
        letters.getOrNull(3)?.let { ch ->
            WheelLetter(ch, selected == 4, Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp))
        }
    }
}

@Composable
private fun WheelLetter(ch: Char, selected: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(if (selected) FnColor.Mint else Color.Transparent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            ch.toString(),
            fontSize = 22.sp,
            fontWeight = FontWeight.W800,
            color = if (selected) FnColor.OnBrand else FnColor.Fg,
        )
    }
}

@Composable
private fun T9Key(
    label: String,
    sub: String?,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .tvInteractive(interaction, FnShape.Md, focusScale = 1.06f, onClick = onClick)
            .background(
                when {
                    focused -> SolidColor(Color.White.copy(alpha = 0.17f))
                    accent -> SolidColor(FnColor.Mint.copy(alpha = 0.16f))
                    else -> Glass.FillSoft
                },
                FnShape.Md,
            )
            .background(Glass.TopSheen, FnShape.Md)
            .then(
                if (accent) Modifier.border(1.dp, FnColor.Mint.copy(alpha = 0.42f), FnShape.Md)
                else Modifier.border(1.dp, Glass.Stroke, FnShape.Md),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (sub != null) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.Center) {
                Text(
                    label,
                    fontSize = if (label.length == 1 && (label[0].isDigit() || label[0].isLetter())) 21.sp else 16.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.W800,
                    color = if (accent) FnColor.Mint else FnColor.Fg,
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    sub,
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.W700,
                    color = FnColor.Fg2,
                    letterSpacing = 1.sp,
                    modifier = Modifier.padding(bottom = 3.dp),
                    maxLines = 1,
                )
            }
        } else {
            Text(
                label,
                fontSize = 15.sp,
                fontWeight = FontWeight.W700,
                color = if (accent) FnColor.Mint else FnColor.Fg,
            )
        }
    }
}

/** 实体键盘 / 遥控器按键 → T9 数字（字母按其所在数字键映射） */
private fun t9OfKey(key: Key): Char? = when (key) {
    Key.Zero -> '0'
    Key.One -> '1'
    Key.Two -> '2'
    Key.Three -> '3'
    Key.Four -> '4'
    Key.Five -> '5'
    Key.Six -> '6'
    Key.Seven -> '7'
    Key.Eight -> '8'
    Key.Nine -> '9'
    Key.A, Key.B, Key.C -> '2'
    Key.D, Key.E, Key.F -> '3'
    Key.G, Key.H, Key.I -> '4'
    Key.J, Key.K, Key.L -> '5'
    Key.M, Key.N, Key.O -> '6'
    Key.P, Key.Q, Key.R, Key.S -> '7'
    Key.T, Key.U, Key.V -> '8'
    Key.W, Key.X, Key.Y, Key.Z -> '9'
    Key.Spacebar -> ' '
    else -> null
}

@Composable
private fun BrowsePane(
    vm: TvViewModel,
    artists: List<Pair<String, List<Track>>>,
    firstArtistFocus: FocusRequester?,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text("按歌手浏览", fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
        Spacer(Modifier.height(12.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(start = 20.dp, end = 24.dp),
        ) {
            itemsIndexed(artists, key = { _, a -> a.first }) { idx, (name, list) ->
                ArtistCard(
                    name = name,
                    count = list.size,
                    palette = list.first().palette,
                    cover = list.first().let { OnlineAssets.coverUrl(it) },
                    modifier = if (idx == 0 && firstArtistFocus != null) Modifier.focusRequester(firstArtistFocus) else Modifier,
                ) { vm.search = name }
            }
        }
        Spacer(Modifier.height(14.dp))
        if (vm.tracks.isEmpty()) {
            Text("正在读取曲库…", fontSize = 15.sp, color = FnColor.Fg3)
        }
    }
}

@Composable
private fun ResultsPane(
    vm: TvViewModel,
    query: String,
    results: List<Track>,
    indexing: Boolean,
    firstResultFocus: FocusRequester?,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("找到 ${results.size} 首", fontSize = 24.sp, fontWeight = FontWeight.W700, color = FnColor.Fg)
            Spacer(Modifier.width(10.dp))
            Text(
                "按歌名 / 歌手 / 首字母匹配",
                fontSize = 13.sp,
                color = FnColor.Fg3,
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        if (results.isEmpty()) {
            Text(
                if (indexing) "正在索引首字母…"
                else "没有匹配「$query」的歌曲 · 试试其它首字母，或按「清空」重输",
                fontSize = 16.sp,
                color = FnColor.Fg3,
            )
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(bottom = 30.dp),
            ) {
                itemsIndexed(results, key = { _, t -> t.id }) { i, track ->
                    TvTrackRow(
                        index = i,
                        track = track,
                        playing = track.id == vm.current.id,
                        favorite = vm.isFavorite(track.id),
                        onClick = { vm.playTrack(track, results) },
                        modifier = if (i == 0 && firstResultFocus != null) Modifier.focusRequester(firstResultFocus) else Modifier,
                    )
                }
            }
        }
    }
}

@Composable
private fun ArtistCard(
    name: String,
    count: Int,
    palette: Int,
    cover: String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier
            .width(132.dp)
            .tvInteractive(interaction, FnShape.Lg, focusScale = 1.10f, onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AlbumArt(palette, Modifier.size(104.dp), FnShape.Full, coverUrl = cover)
        Spacer(Modifier.height(8.dp))
        Text(
            name,
            fontSize = 15.sp,
            lineHeight = 21.sp,
            fontWeight = FontWeight.W600,
            color = FnColor.Fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text("$count 首", fontSize = 12.sp, color = FnColor.Fg3)
    }
}
