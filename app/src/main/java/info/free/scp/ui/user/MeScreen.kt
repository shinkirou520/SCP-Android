package info.free.scp.ui.user

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.free.scp.R
import info.free.scp.data.reading.UserLibrary
import info.free.scp.ui.LocalSnackbar
import info.free.scp.ui.common.GroupCard
import info.free.scp.ui.common.ListScreen
import info.free.scp.ui.common.OutlinedPanel
import info.free.scp.ui.common.RowDivider
import info.free.scp.ui.common.ScpInputDialog
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.Route
import info.free.scp.ui.theme.MonoStyle
import info.free.scp.util.PreferenceUtil
import info.free.scp.util.copyFileFromUri
import info.free.scp.util.privatePictureDir
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

data class Profile(val nickname: String, val job: String, val code: Int, val points: Int)

private fun loadProfile() = Profile(
    PreferenceUtil.getNickname(), PreferenceUtil.getJob(), PreferenceUtil.getUserCode(), PreferenceUtil.getPoint())

@Composable
fun MeScreen() {
    var profile by remember { mutableStateOf(loadProfile()) }
    LifecycleResumeEffect(Unit) {
        profile = loadProfile()
        onPauseOrDispose { }
    }
    val read by UserLibrary.readLinks.collectAsStateWithLifecycle()
    val liked by UserLibrary.likedLinks.collectAsStateWithLifecycle()
    LaunchedEffect(read.size, liked.size) { profile = loadProfile() }

    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val avatarFile = remember { privatePictureDir(context, "user_head.jpg") }
    var avatarVersion by remember { mutableIntStateOf(0) }
    val avatar by produceState<ImageBitmap?>(null, avatarVersion) { value = withContext(Dispatchers.IO) { decodeAvatar(avatarFile) } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val saved = withContext(Dispatchers.IO) {
                try {
                    copyFileFromUri(context, uri, avatarFile)
                } catch (_: IOException) {
                    false
                }
            }
            if (saved) avatarVersion++ else snackbar.showSnackbar("无法读取这张图片")
        }
    }
    MeContent(
        profile, avatar, read.size, liked.size,
        onAvatar = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onNickname = {
            PreferenceUtil.saveNickname(it)
            profile = loadProfile()
        },
        onJob = {
            PreferenceUtil.setJob(it)
            profile = loadProfile()
        }
    )
}

/** 按显示大小解码，相册原图可能有几千万像素。 */
private fun decodeAvatar(file: File): ImageBitmap? {
    if (!file.exists()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val sample = (minOf(bounds.outWidth, bounds.outHeight) / 256).coerceAtLeast(1)
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}

@Composable
internal fun MeContent(
    profile: Profile,
    avatar: ImageBitmap?,
    readCount: Int,
    likedCount: Int,
    onAvatar: () -> Unit,
    onNickname: (String) -> Unit,
    onJob: (String) -> Unit
) {
    val navigator = LocalNavigator.current
    var editingName by remember { mutableStateOf(false) }
    var editingJob by remember { mutableStateOf(false) }
    ListScreen("我的", root = true) {
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                ProfilePanel(profile, avatar, readCount, likedCount, onAvatar, { editingName = true }, { editingJob = true })
                GroupCard {
                    EntryRow(Icons.Outlined.Settings, "设置", "主题、排版、AI、登录") { navigator.push(Route.Settings) }
                    RowDivider()
                    EntryRow(Icons.Outlined.Storage, "本地数据", "目录更新、离线正文、备份") { navigator.push(Route.Data) }
                    RowDivider()
                    EntryRow(Icons.Outlined.EditNote, "草稿箱", "本地写作草稿") { navigator.push(Route.Drafts) }
                    RowDivider()
                    EntryRow(Icons.Outlined.Explore, "发现", "SCP 游戏和传送门") { navigator.push(Route.Discover) }
                    RowDivider()
                    EntryRow(Icons.Outlined.Info, "关于", "版权说明、诊断信息") { navigator.push(Route.About) }
                }
            }
        }
    }
    if (editingName) {
        ScpInputDialog("修改代号", "代号", profile.nickname, "保存", "取消", onConfirm = {
            onNickname(it.trim())
            editingName = false
        }, onDismiss = { editingName = false })
    }
    if (editingJob) JobDialog(profile.job, { editingJob = false }) {
        onJob(it)
        editingJob = false
    }
}

@Composable
private fun ProfilePanel(
    profile: Profile,
    avatar: ImageBitmap?,
    readCount: Int,
    likedCount: Int,
    onAvatar: () -> Unit,
    onName: () -> Unit,
    onJob: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    OutlinedPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(
                    Modifier.size(76.dp).clip(CircleShape).background(scheme.primaryContainer)
                        .clickable(role = Role.Button, onClickLabel = "更换头像", onClick = onAvatar),
                    contentAlignment = Alignment.Center
                ) {
                    if (avatar != null) Image(avatar, "头像", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Icon(Icons.Outlined.Person, "头像", Modifier.size(38.dp), tint = scheme.onPrimaryContainer)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        profile.nickname.ifEmpty { "设置代号" },
                        Modifier.clip(MaterialTheme.shapes.small).clickable(role = Role.Button, onClickLabel = "修改代号", onClick = onName)
                            .heightIn(min = 40.dp).padding(vertical = 5.dp),
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        PreferenceUtil.rankTitle(profile.job, profile.points).ifEmpty { "选择职业" },
                        Modifier.clip(MaterialTheme.shapes.small).clickable(role = Role.Button, onClickLabel = "选择职业", onClick = onJob)
                            .heightIn(min = 32.dp).padding(vertical = 5.dp),
                        color = scheme.primary
                    )
                    Text("编号 ${profile.code}", style = MonoStyle, fontSize = 12.sp, color = scheme.onSurfaceVariant)
                }
            }
            RankProgress(profile.points)
            Row(Modifier.fillMaxWidth()) {
                Stat(readCount, "已读", Modifier.weight(1f))
                Stat(likedCount, "收藏", Modifier.weight(1f))
                Stat(profile.points, "积分", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun RankProgress(points: Int) {
    val next = PreferenceUtil.rankThresholds.firstOrNull { points < it }
    val previous = PreferenceUtil.rankThresholds.lastOrNull { points >= it } ?: 0
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LinearProgressIndicator(
            { if (next == null) 1f else (points - previous).toFloat() / (next - previous) },
            Modifier.fillMaxWidth(), drawStopIndicator = {}
        )
        Text(
            if (next == null) "已是最高职级" else "再得 ${next - points} 积分晋升",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun Stat(value: Int, label: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value.toString(), style = MonoStyle, fontSize = 22.sp, lineHeight = 28.sp)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun EntryRow(icon: ImageVector?, title: String, summary: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(title)
            if (summary != null) {
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val jobDescriptions = mapOf(
    "收容专家" to R.string.job_desc_1, "研究员" to R.string.job_desc_2, "安全人员" to R.string.job_desc_3,
    "战术反应人员" to R.string.job_desc_4, "外勤特工" to R.string.job_desc_5, "机动特遣队作业员" to R.string.job_desc_6
)

@Composable
private fun JobDialog(current: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var selected by remember { mutableStateOf(current.takeIf { it in jobDescriptions } ?: PreferenceUtil.jobChoices.first()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择职业") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PreferenceUtil.jobChoices.forEach { job ->
                    Row(
                        Modifier.fillMaxWidth().selectable(job == selected, role = Role.RadioButton) { selected = job }.padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        RadioButton(job == selected, onClick = null)
                        Column {
                            Text(job, color = MaterialTheme.colorScheme.onSurface)
                            // 资源里的换行后带缩进空格
                            if (job == selected) Text(
                                stringResource(jobDescriptions.getValue(job)).replace(Regex("\\s+"), ""),
                                Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(selected) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
