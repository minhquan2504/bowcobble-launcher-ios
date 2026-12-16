package com.movtery.zalithlauncher.bow

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.sp
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.components.InstallableItem
import com.movtery.zalithlauncher.coroutine.TaskStage
import com.movtery.zalithlauncher.coroutine.TitledTask
import com.movtery.zalithlauncher.ui.screens.content.elements.LaunchGameOperation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.game.account.*
import com.movtery.zalithlauncher.game.control.ControlManager
import com.movtery.zalithlauncher.game.path.GamePathManager
import com.movtery.zalithlauncher.game.path.getVersionsHome
import com.movtery.zalithlauncher.game.version.installed.SettingState
import com.movtery.zalithlauncher.game.version.installed.VersionConfig
import com.movtery.zalithlauncher.game.version.installed.VersionsManager
import com.movtery.zalithlauncher.path.PathManager
import com.movtery.zalithlauncher.viewmodel.LaunchGameViewModel
import com.movtery.zalithlauncher.viewmodel.ModpackImportOperation
import com.movtery.zalithlauncher.viewmodel.ModpackImportViewModel
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

private const val HOST = "play.bowcobble.io.vn:25568"
private const val PREFS = "bow-sync"

private fun configure(context: Context, profile: String, controls: File, id: String, mode: BowSync.Mode) {
    val dir = File(getVersionsHome(), profile)
    check(File(dir, "$profile.json").isFile && controls.isFile)
    val memory = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java)!!.getMemoryInfo(memory)
    VersionConfig.parseConfig(dir).apply {
        control = controls.name
        isolationType = SettingState.ENABLE
        serverIp = HOST
        ramAllocation = if (memory.totalMem >= 5500L * 1024 * 1024) 3072 else 2048
        saveWithThrowable()
    }
    ControlManager.refresh()
    context.getSharedPreferences(mode.key, Context.MODE_PRIVATE).edit()
        .putString("release", id).putString("profile", profile).putString("layout", controls.name).apply()
}

private suspend fun selectPlayer(name: String) {
    val selected = AccountsManager.currentAccountFlow.value
    val matching = AccountsManager.accountsFlow.value.filter { it.username.equals(name, true) }
    val account = when {
        selected != null && selected.username.equals(name, true) -> selected
        matching.size == 1 -> matching.single()
        matching.isNotEmpty() -> error("Ambiguous account")
        else -> null
    }
    if (account != null) {
        AccountsManager.setCurrentAccount(account)
    } else {
        withContext(Dispatchers.IO) {
            AccountsManager.suspendSaveAccount(Account(username = name, accountType = AccountType.LOCAL.tag))
        }
    }
    check(AccountsManager.currentAccountFlow.value?.username.equals(name, true))
}

@Composable
fun BowCobbleEntry(vm: ModpackImportViewModel, launcher: LaunchGameViewModel, onAdvanced: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var name by rememberSaveable { mutableStateOf(prefs.getString("player", "") ?: "") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var fps by rememberSaveable { mutableStateOf(60) }
    val scope = rememberCoroutineScope()
    val ready = vm.bowReady
    LaunchedEffect(ready) {
        if (ready == null) return@LaunchedEffect
        busy = true
        status = "Đang vào BowCobble…"
        try {
            val version = withTimeout(30000L) {
                VersionsManager.currentVersion.first { it?.getVersionName() == ready }
            }
            selectPlayer(name.trim())
            prefs.edit().putString("player", name.trim()).apply()
            vm.bowReady = null
            launcher.quickPlayServer(checkNotNull(version), HOST)
            status = null
        } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            vm.bowReady = null
            status = "Chưa mở được hồ sơ. Thử lại hoặc chọn tài khoản trong Nâng cao."
        } finally { busy = false }
    }
    val focus = LocalFocusManager.current
    val valid = Regex("[A-Za-z0-9_]{3,16}").matches(name.trim())
    val flow by launcher.launchFlow.collectAsState()
    val operation by launcher.launchGameOperation.collectAsState()
    val importing = vm.importOperation == ModpackImportOperation.Import
    val locked = busy || ready != null || importing || flow != null || operation != LaunchGameOperation.None
    val tasks = vm.importer?.taskFlow?.collectAsState()?.value ?: flow?.tasksFlow?.collectAsState()?.value.orEmpty()
    val error = vm.importOperation
    LaunchedEffect(error) {
        if (error is ModpackImportOperation.Error || error is ModpackImportOperation.NotSupport) {
            status = "Cài đặt chưa xong. Kiểm tra mạng và dung lượng rồi thử lại."
            vm.importOperation = ModpackImportOperation.None
        }
    }
    fun play(mode: BowSync.Mode) {
        if (locked || !valid) return
        focus.clearFocus()
        fps = mode.fps
        busy = true
        scope.launch {
            try {
                status = "Đang kiểm tra bản cập nhật…"
                GamePathManager.waitForRefresh()
                val release = runInterruptible(Dispatchers.IO) { BowSync.check(mode) }
                val cache = context.getSharedPreferences(mode.key, Context.MODE_PRIVATE)
                val last = cache.getString("profile", null)
                val layout = cache.getString("layout", null)
                if (last != null && layout != null && release.id() == cache.getString("release", null)
                    && VersionsManager.isVersionExists(last, true)
                    && File(PathManager.DIR_CONTROL_LAYOUTS, layout).isFile) {
                    status = null
                    VersionsManager.refresh("BowCobble", last)
                    vm.bowReady = last
                } else {
                    val profile = "BowCobble-" + UUID.randomUUID().toString().take(12)
                    check(!VersionsManager.isVersionExists(profile))
                    val pack = File(context.cacheDir, "$profile.mrpack")
                    val buttons = File(PathManager.DIR_CONTROL_LAYOUTS, "$profile.json")
                    status = "Đang tải bản ${mode.fps} FPS và bộ phím…"
                    try {
                        runInterruptible(Dispatchers.IO) {
                            release.pack.download(pack)
                            release.controls.download(buttons)
                        }
                        check(vm.importOperation == ModpackImportOperation.None)
                        vm.import(context, Uri.fromFile(pack), bowProfile = profile,
                            onInstalled = { version -> configure(context, version, buttons, release.id(), mode) },
                            onStop = {
                                pack.delete()
                                if (cache.getString("profile", null) != profile) buttons.delete()
                            })
                        status = null
                    } catch (e: Exception) {
                        pack.delete()
                        buttons.delete()
                        throw e
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "Không tải được. Kiểm tra Wi-Fi và dung lượng rồi thử lại."
            } finally { busy = false }
        }
    }

    Island {
        Row(Modifier.align(Alignment.TopStart).padding(12.dp).height(46.dp)
            .clip(Pill).background(Foam).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Icon(painterResource(R.drawable.ic_person_filled), null, Modifier.size(19.dp), tint = Ink)
            BasicTextField(value = name, onValueChange = { name = it }, enabled = !locked,
                modifier = Modifier.width(138.dp), singleLine = true, cursorBrush = SolidColor(Ink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                textStyle = TextStyle(color = Ink, fontWeight = FontWeight.Bold, fontSize = 14.sp),
                decorationBox = { input ->
                    Box {
                        if (name.isEmpty()) Text("Tên trong game", color = Ink, fontSize = 14.sp)
                        input()
                    }
                })
        }
        IconButton(enabled = !locked, onClick = onAdvanced,
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).background(Foam, Pill)) {
            Icon(painterResource(R.drawable.ic_settings_filled), "Nâng cao", tint = Ink)
        }
        Column(Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (locked) {
                val message = when {
                    importing -> "Đang cài bản $fps FPS"
                    busy -> status ?: "Đang chuẩn bị"
                    else -> "Đang mở game · $fps FPS"
                }
                Loading(message, tasks) {
                    when {
                        importing -> vm.cancel()
                        flow != null -> launcher.cancel()
                    }
                }
            } else {
                val hint = when {
                    name.isEmpty() -> "Nhập tên ở góc trái để chơi"
                    !valid -> "Tên gồm 3–16 chữ cái không dấu, số hoặc dấu _"
                    else -> status
                }
                if (hint != null) Text(hint, Modifier.background(Ink.copy(alpha = .92f), Pill)
                    .padding(horizontal = 14.dp, vertical = 4.dp), color = Color.White, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    PlayButton("Chơi ngay", BowSync.Mode.STANDARD, valid, ::play)
                    PlayButton("Bản nhẹ", BowSync.Mode.LITE, valid, ::play)
                }
            }
            Text("Bản sửa đổi không chính thức của Zalith Launcher 2", color = Color.White,
                fontSize = 10.sp, lineHeight = 13.sp)
        }
    }
}

private val Ink = Color(0xff073756)
private val Foam = Color(0xfff8fdff)
private val Gold = Color(0xffffce38)
private val Pill = RoundedCornerShape(50)

@Composable
private fun Island(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Ink)) {
        Image(painterResource(R.drawable.bow_island), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.56f to Color.Transparent,
            1f to Color(0xd000315c))))
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val size = ((maxWidth.value - 432f) / 6.2f).coerceIn(24f, 54f).sp
            Row(Modifier.align(Alignment.TopCenter).padding(top = if (maxWidth < 720.dp) 61.dp else 10.dp)
                .rotate(-3f)) {
                for ((label, fill) in listOf("Bow" to Gold, "Cobble" to Color.White)) {
                    Box {
                        val font = TextStyle(fontSize = size, fontWeight = FontWeight.Black,
                            letterSpacing = (-1).sp, lineHeight = size * 1.25f)
                        Text(label, color = Ink, style = font.copy(drawStyle = Stroke(width = 9f, join = StrokeJoin.Round)))
                        Text(label, color = fill, style = font)
                    }
                }
            }
            content()
        }
    }
}

@Composable
private fun PlayButton(label: String, mode: BowSync.Mode, valid: Boolean, play: (BowSync.Mode) -> Unit) {
    val main = mode == BowSync.Mode.STANDARD
    val ink = if (main) Color(0xff502a04) else Ink
    val shape = RoundedCornerShape(19.dp)
    val tint = if (main) listOf(Color(0xffffeb85), Color(0xffffbb18)) else listOf(Color.White, Color(0xffd3f4ff))
    Row(Modifier.background(if (main) Color(0xffba6609) else Ink, shape).padding(bottom = 4.dp)
        .clip(shape).background(Brush.verticalGradient(tint)).border(2.dp, ink, shape)
        .clickable(enabled = valid, role = androidx.compose.ui.semantics.Role.Button) { play(mode) }
        .height(if (main) 58.dp else 52.dp).padding(horizontal = if (main) 22.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (main) Icon(painterResource(R.drawable.ic_play_arrow_filled), null, Modifier.size(24.dp), tint = ink)
        Text(label, fontWeight = FontWeight.Black, fontSize = if (main) 19.sp else 16.sp, color = ink)
        Text("${mode.fps} FPS", Modifier.background(ink.copy(alpha = .10f), Pill)
            .padding(horizontal = 8.dp, vertical = 3.dp), color = ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Loading(message: String, tasks: List<TitledTask>, cancel: () -> Unit) {
    val active = tasks.firstOrNull { it.task.stage.collectAsState().value == TaskStage.RUNNING }
    val part = active?.task?.progress?.collectAsState()?.value ?: -1f
    Column(Modifier.widthIn(max = 440.dp).fillMaxWidth().background(Foam, RoundedCornerShape(20.dp))
        .padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(message, Modifier.weight(1f), color = Ink, fontWeight = FontWeight.Bold)
            if (part >= 0f) Text("${(100 * part).toInt()}%", color = Ink)
            if (tasks.isNotEmpty()) TextButton(onClick = cancel) { Text("Hủy", color = Ink) }
        }
        if (part >= 0f) LinearProgressIndicator(progress = { part }, modifier = Modifier.fillMaxWidth(), color = Ink)
        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), color = Ink)
    }
}

@Composable
fun BowSetup(items: List<InstallableItem>, start: () -> Unit) {
    val states = items.map { it.state.collectAsState().value }
    val running = InstallableItem.State.RUNNING in states
    val failed = InstallableItem.State.FAILED in states
    val done = states.count { it == InstallableItem.State.FINISHED }
    Island {
        Column(Modifier.align(Alignment.BottomCenter).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (running || done == items.size) Loading("Đang chuẩn bị game · $done/${items.size}", emptyList()) {}
            else {
                if (failed) Text("Chưa thể giải nén. Hãy kiểm tra dung lượng.", color = Color.White)
                Button(onClick = start, colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Ink)) {
                    Text(if (failed) "Thử lại" else "Cài đặt BowCobble", fontWeight = FontWeight.Black, fontSize = 18.sp)
                }
            }
        }
    }
}
