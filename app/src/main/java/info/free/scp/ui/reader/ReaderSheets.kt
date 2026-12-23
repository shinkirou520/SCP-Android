package info.free.scp.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import info.free.scp.data.reading.ReadingListRepository.Companion.DEFAULT_BOX_ID
import info.free.scp.data.reading.UserLibrary
import info.free.scp.data.settings.AppSettings
import info.free.scp.data.settings.ThemeMode
import info.free.scp.data.settings.UiSettings
import info.free.scp.ui.common.MessageState
import info.free.scp.ui.common.ScpInputDialog
import info.free.scp.ui.common.SwitchRow
import info.free.scp.ui.theme.MonoStyle
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContentsSheet(
    items: List<TocItem>,
    scroll: ReaderScrollState,
    onGo: (Int) -> Unit,
    onTop: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState()) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("目录", style = MaterialTheme.typography.titleLarge)
            Text(
                "已读 ${ReadingScroll.percent(scroll.progress)}%", style = MonoStyle, fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp).weight(1f)
            )
            TextButton(onClick = {
                onTop()
                onDismiss()
            }) {
                Icon(Icons.Outlined.VerticalAlignTop, contentDescription = null)
                Text("回到顶部", Modifier.padding(start = 6.dp))
            }
        }
        if (items.isEmpty()) {
            MessageState("这篇没有小节标题", Modifier.navigationBarsPadding(), "可以拖动右侧滑块快速定位")
        } else {
            val current = items.indexOfFirst { it.current }
            LazyColumn(
                Modifier.navigationBarsPadding(),
                state = rememberLazyListState((current - 2).coerceAtLeast(0))
            ) {
                itemsIndexed(items) { index, item ->
                    val active = index == current
                    Text(
                        item.text,
                        modifier = Modifier.fillMaxWidth()
                            .background(if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                            .clickable(role = Role.Button) {
                                onGo(item.index)
                                onDismiss()
                            }
                            .heightIn(min = 48.dp)
                            .padding(start = (24 + (item.level - 1) * 16).dp, end = 24.dp, top = 12.dp, bottom = 12.dp),
                        fontWeight = if (item.level == 1 || active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StyleSheet(settings: UiSettings, showWidth: Boolean, original: Boolean, onOriginal: (Boolean) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
        scrimColor = Color.Black.copy(alpha = 0.12f) // 调整时要能看到正文的变化
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp)) {
            Text("排版", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge)
            ChoiceRow(listOf(false to "统一样式", true to "原版样式"), original, onOriginal)
            ReaderStyleControls(settings, showWidth)
        }
    }
}

/** 阅读页面板和设置页共用。 */
@Composable
internal fun ReaderStyleControls(settings: UiSettings, showWidth: Boolean) {
    val context = LocalContext.current
    val style = settings.reader
    ThemeSelector(settings.theme) { AppSettings.setTheme(context, it) }
    StyleSlider("字号", "${style.fontSize}", style.fontSize.toFloat(),
        AppSettings.FONT_SIZES.first.toFloat()..AppSettings.FONT_SIZES.last.toFloat(),
        steps = AppSettings.FONT_SIZES.count() - 2) { AppSettings.updateReader { copy(fontSize = it.roundToInt()) } }
    StyleSlider("行距", "%.1f".format(style.lineHeight), style.lineHeight, AppSettings.LINE_HEIGHTS, steps = 9) {
        AppSettings.updateReader { copy(lineHeight = (it * 10).roundToInt() / 10f) }
    }
    if (showWidth) {
        StyleSlider("正文宽度", "${style.maxWidth}", style.maxWidth.toFloat(),
            AppSettings.WIDTHS.first.toFloat()..AppSettings.WIDTHS.last.toFloat(), steps = 15) {
            AppSettings.updateReader { copy(maxWidth = (it / 40).roundToInt() * 40) }
        }
    }
    SwitchRow("衬线字体", "使用系统的宋体", style.serif) { AppSettings.updateReader { copy(serif = it) } }
    SwitchRow("保留作者的主题", "作者设计过外观的文章，默认用原版样式打开", style.authorTheme) { AppSettings.updateReader { copy(authorTheme = it) } }
    SwitchRow("默认转为繁体", "对之后打开的文档生效", style.traditional) { AppSettings.updateReader { copy(traditional = it) } }
}

@Composable
internal fun ThemeSelector(current: ThemeMode, onSelect: (ThemeMode) -> Unit) =
    ChoiceRow(ThemeMode.entries.map { it to it.label }, current, onSelect)

@Composable
internal fun <T> ChoiceRow(choices: List<Pair<T, String>>, current: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        choices.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = current == value,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index, choices.size)
            ) { Text(label) }
        }
    }
}

@Composable
private fun StyleSlider(
    label: String,
    value: String,
    position: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.padding(end = 12.dp).heightIn(min = 24.dp))
        Slider(position, onChange, Modifier.weight(1f), valueRange = range, steps = steps)
        Text(value, Modifier.padding(start = 12.dp), style = MonoStyle, fontSize = 14.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BoxSheet(currentBox: Int, onDismiss: () -> Unit, onChoose: (Int) -> Unit) {
    val boxes by remember { UserLibrary.boxes() }.collectAsStateWithLifecycle(emptyList())
    var naming by remember { mutableStateOf(false) }
    if (naming) {
        ScpInputDialog("新建收藏夹", "名称", "", "创建", "取消", allowBlank = false,
            onConfirm = {
                UserLibrary.createBox(it)
                naming = false
            }, onDismiss = { naming = false })
        return
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("放进收藏夹", Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            // 还没收藏过任何东西时库里没有收藏夹，默认收藏夹会在第一次收藏时创建
            val rows = boxes.map { it.id to it.name }.ifEmpty { listOf(DEFAULT_BOX_ID to "默认收藏夹") }
            rows.forEach { (id, name) ->
                BoxRow(Icons.Outlined.Folder, name, selected = id == currentBox) {
                    onChoose(id)
                    onDismiss()
                }
            }
            BoxRow(Icons.Outlined.Add, "新建收藏夹", selected = false) { naming = true }
        }
    }
}

@Composable
private fun BoxRow(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(name, Modifier.weight(1f))
        if (selected) Icon(Icons.Outlined.Check, contentDescription = "当前", tint = MaterialTheme.colorScheme.primary)
    }
}

/** 全屏看图：双指缩放、双击放大、单击关闭。 */
@Composable
internal fun ImageViewer(url: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        val painter = rememberAsyncImagePainter(url)
        val state by painter.state.collectAsStateWithLifecycle()
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.94f))
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { onDismiss() }, onDoubleTap = {
                        scale = if (scale > 1f) 1f else 2.5f
                        offset = Offset.Zero
                    })
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 8f)
                        offset = if (scale > 1f) offset + pan else Offset.Zero
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            when (state) {
                is AsyncImagePainter.State.Error -> Text("图片加载失败", color = Color.White)
                is AsyncImagePainter.State.Success -> Unit
                else -> CircularProgressIndicator(color = Color.White)
            }
            androidx.compose.foundation.Image(
                painter, contentDescription = "图片", contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
            )
            FilledTonalIconButton(onDismiss, Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp)) {
                Icon(Icons.Outlined.Close, contentDescription = "关闭")
            }
        }
    }
}
