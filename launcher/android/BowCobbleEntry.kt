package com.movtery.zalithlauncher.bow

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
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
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

private const val HOST = "play.bowcobble.io.vn:25568"
private const val PREFS = "bow-sync"
private const val FALLBACK_VERSION = "1.0.2"

private fun currentAppVersion(context: Context): String {
    return try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: FALLBACK_VERSION
    } catch (_: Exception) {
        FALLBACK_VERSION
    }
}

private fun formatSizeMb(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    if (bytes < 1024L * 1024L) return "${(bytes / 1024L).coerceAtLeast(1L)} KB"
    return String.format(Locale.US, "%.1f MB", bytes.toDouble() / (1024.0 * 1024.0))
}

private fun configure(context: Context, profile: String, controls: File?, releaseId: String?, controlsHash: String?, mode: BowSync.Mode) {
    val dir = File(getVersionsHome(), profile)
    check(File(dir, "$profile.json").isFile)
    val memory = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java)!!.getMemoryInfo(memory)
    VersionConfig.parseConfig(dir).apply {
        if (controls != null && controls.isFile) control = controls.name
        isolationType = SettingState.ENABLE
        serverIp = HOST
        if (ramAllocation <= 0) {
            ramAllocation = if (memory.totalMem >= 5500L * 1024 * 1024) 3072 else 2048
        }
        saveWithThrowable()
    }
    ControlManager.refresh()
    val editor = context.getSharedPreferences(mode.key, Context.MODE_PRIVATE).edit()
        .putString("profile", profile)
    if (releaseId != null) editor.putString("release", releaseId)
    if (controls != null) editor.putString("layout", controls.name)
    if (controlsHash != null) editor.putString("controlsHash", controlsHash)
    editor.apply()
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
    var deltaProgress by remember { mutableStateOf<Float?>(null) }
    var fps by rememberSaveable { mutableStateOf(60) }
    var pendingStandardBytes by remember { mutableStateOf(0L) }
    var pendingLiteBytes by remember { mutableStateOf(0L) }
    var pendingStandardDeletes by remember { mutableStateOf(0) }
    var pendingLiteDeletes by remember { mutableStateOf(0) }
    var apkUpdateVersion by remember { mutableStateOf<String?>(null) }
    var apkUpdateUrl by remember { mutableStateOf(BowSync.ORIGIN + "/download") }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val appVersion = remember { currentAppVersion(context) }

    LaunchedEffect(Unit) {
        try {
            GamePathManager.waitForRefresh()
            val versionsHome = File(getVersionsHome())
            for (mode in listOf(BowSync.Mode.STANDARD, BowSync.Mode.LITE)) {
                val manifest = withContext(Dispatchers.IO) {
                    try { BowSync.checkManifest(mode) } catch (_: Exception) { null }
                }
                if (manifest != null) {
                    val latestApk = manifest.androidLatestVersion
                    if (!latestApk.isNullOrBlank() && BowSync.compareSemver(latestApk, appVersion) > 0) {
                        apkUpdateVersion = latestApk
                        if (!manifest.apkDownloadUrl.isNullOrBlank()) apkUpdateUrl = manifest.apkDownloadUrl
                    }
                    val profileDir = File(versionsHome, mode.profileName)
                    if (VersionsManager.isVersionExists(mode.profileName, true) && profileDir.isDirectory) {
                        val plan = withContext(Dispatchers.IO) {
                            try { BowSync.diff(profileDir, manifest) } catch (_: Exception) { null }
                        }
                        if (plan != null && !plan.isUpToDate) {
                            if (mode == BowSync.Mode.STANDARD) {
                                pendingStandardBytes = plan.totalBytes
                                pendingStandardDeletes = plan.toDelete.size
                            } else {
                                pendingLiteBytes = plan.totalBytes
                                pendingLiteDeletes = plan.toDelete.size
                            }
                        }
                    }
                } else {
                    val legacy = withContext(Dispatchers.IO) {
                        try { BowSync.check(mode) } catch (_: Exception) { null }
                    }
                    val latestApk = legacy?.apkVersion
                    if (!latestApk.isNullOrBlank() && BowSync.compareSemver(latestApk, appVersion) > 0) {
                        apkUpdateVersion = latestApk
                    }
                }
            }
        } catch (_: Exception) {
            // Silent pre-check failure when offline
        }
    }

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
        deltaProgress = null
        activeJob = scope.launch {
            try {
                status = "Đang kiểm tra bản cập nhật…"
                GamePathManager.waitForRefresh()
                val cache = context.getSharedPreferences(mode.key, Context.MODE_PRIVATE)
                val stableProfile = mode.profileName
                val legacyProfile = cache.getString("profile", null)
                val savedLayout = cache.getString("layout", null)
                val versionsHome = File(getVersionsHome())
                val stableDir = File(versionsHome, stableProfile)
                val hasStable = VersionsManager.isVersionExists(stableProfile, true)

                val manifest = runInterruptible(Dispatchers.IO) {
                    try { BowSync.checkManifest(mode) } catch (_: Exception) { null }
                }

                if (hasStable && manifest != null) {
                    if (legacyProfile != null && legacyProfile != stableProfile) {
                        runInterruptible(Dispatchers.IO) {
                            BowSync.migrateLegacyProfile(versionsHome, legacyProfile, stableProfile)
                        }
                    }
                    val plan = runInterruptible(Dispatchers.IO) { BowSync.diff(stableDir, manifest) }
                    if (!plan.isUpToDate) {
                        status = if (plan.toDownload.isNotEmpty()) {
                            "Đang cập nhật ${plan.toDownload.size} tệp (${formatSizeMb(plan.totalBytes)})…"
                        } else {
                            "Đang dọn ${plan.toDelete.size} tệp cũ…"
                        }
                        deltaProgress = 0.02f
                        runInterruptible(Dispatchers.IO) {
                            BowSync.applyDelta(stableDir, manifest) { done, total, currentFile, _, _ ->
                                val ratio = if (total > 0) done.toFloat() / total.toFloat() else 1f
                                scope.launch {
                                    if (!busy || !isActive) return@launch
                                    deltaProgress = ratio.coerceIn(0.02f, 0.99f)
                                    val baseName = currentFile.substringAfterLast('/')
                                    status = "Đang tải ($done/$total) · $baseName"
                                }
                            }
                        }
                    }
                    if (mode == BowSync.Mode.STANDARD) {
                        pendingStandardBytes = 0L
                        pendingStandardDeletes = 0
                    } else {
                        pendingLiteBytes = 0L
                        pendingLiteDeletes = 0
                    }

                    // Refresh controls layout in place if missing or updated
                    val controlsFile = File(PathManager.DIR_CONTROL_LAYOUTS, savedLayout ?: "$stableProfile.json")
                    var updatedControlsHash = cache.getString("controlsHash", null)
                    val release = runInterruptible(Dispatchers.IO) {
                        try { BowSync.check(mode) } catch (_: Exception) { null }
                    }
                    if (release != null && (!controlsFile.isFile || release.controls.hash != updatedControlsHash)) {
                        status = "Đang cập nhật bộ phím…"
                        runInterruptible(Dispatchers.IO) { release.controls.download(controlsFile) }
                        updatedControlsHash = release.controls.hash
                    }
                    configure(context, stableProfile, if (controlsFile.isFile) controlsFile else null,
                        release?.id() ?: cache.getString("release", null), updatedControlsHash, mode)
                    deltaProgress = null
                    status = null
                    VersionsManager.refresh("BowCobble", stableProfile)
                    vm.bowReady = stableProfile
                } else {
                    val release = runInterruptible(Dispatchers.IO) { BowSync.check(mode) }
                    val activeExisting = when {
                        hasStable -> stableProfile
                        legacyProfile != null && VersionsManager.isVersionExists(legacyProfile, true) -> legacyProfile
                        else -> null
                    }
                    if (activeExisting != null && savedLayout != null
                        && release.id() == cache.getString("release", null)
                        && File(PathManager.DIR_CONTROL_LAYOUTS, savedLayout).isFile) {
                        status = null
                        VersionsManager.refresh("BowCobble", activeExisting)
                        vm.bowReady = activeExisting
                    } else if (hasStable) {
                        // Legacy endpoint without delta manifest while stable profile already exists: launch existing & note update
                        val controlsFile = File(PathManager.DIR_CONTROL_LAYOUTS, savedLayout ?: "$stableProfile.json")
                        if (!controlsFile.isFile) {
                            runInterruptible(Dispatchers.IO) { release.controls.download(controlsFile) }
                        }
                        configure(context, stableProfile, controlsFile, cache.getString("release", null), release.controls.hash, mode)
                        status = "Có bản cập nhật mới — dùng bản hiện tại (mở Nâng cao nếu cần)."
                        VersionsManager.refresh("BowCobble", stableProfile)
                        vm.bowReady = stableProfile
                    } else {
                        val pack = File(context.cacheDir, "$stableProfile.mrpack")
                        val buttons = File(PathManager.DIR_CONTROL_LAYOUTS, "$stableProfile.json")
                        status = "Đang tải bản ${mode.fps} FPS và bộ phím…"
                        try {
                            runInterruptible(Dispatchers.IO) {
                                release.pack.download(pack)
                                release.controls.download(buttons)
                            }
                            check(vm.importOperation == ModpackImportOperation.None)
                            vm.import(context, Uri.fromFile(pack), bowProfile = stableProfile,
                                onInstalled = { version ->
                                    if (legacyProfile != null && legacyProfile != version) {
                                        BowSync.migrateLegacyProfile(versionsHome, legacyProfile, version)
                                    }
                                    configure(context, version, buttons, release.id(), release.controls.hash, mode)
                                    if (manifest != null) {
                                        scope.launch(Dispatchers.IO) {
                                            try { BowSync.applyDelta(File(versionsHome, version), manifest, null) } catch (_: Exception) {}
                                        }
                                    }
                                },
                                onStop = {
                                    pack.delete()
                                    if (cache.getString("profile", null) != stableProfile) buttons.delete()
                                })
                            status = null
                        } catch (e: Exception) {
                            pack.delete()
                            buttons.delete()
                            throw e
                        }
                    }
                }
            } catch (e: CancellationException) {
                status = "Đã hủy cập nhật."
                throw e
            } catch (e: Exception) {
                status = "Không tải được. Kiểm tra Wi-Fi và dung lượng rồi thử lại."
            } finally {
                deltaProgress = null
                activeJob = null
                busy = false
            }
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
            val newApk = apkUpdateVersion
            if (newApk != null && !locked) {
                Row(
                    Modifier.clip(Pill).background(Color(0xfff0fdf4)).border(1.5.dp, Color(0xff10b981), Pill)
                        .clickable {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(apkUpdateUrl))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                            } catch (_: Exception) {}
                        }
                        .padding(horizontal = 14.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Đã có APK v$newApk", color = Color(0xff065f46), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    Text("Tải ngay", Modifier.background(Color(0xff10b981), Pill).padding(horizontal = 9.dp, vertical = 2.dp),
                        color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (locked) {
                val message = when {
                    importing -> "Đang cài bản $fps FPS"
                    busy -> status ?: "Đang chuẩn bị"
                    else -> "Đang mở game · $fps FPS"
                }
                Loading(message, tasks, deltaProgress, canCancel = tasks.isNotEmpty() || activeJob != null) {
                    when {
                        importing -> vm.cancel()
                        activeJob != null -> activeJob?.cancel()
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
                    val stdHasUpdate = pendingStandardBytes > 0L || pendingStandardDeletes > 0
                    val liteHasUpdate = pendingLiteBytes > 0L || pendingLiteDeletes > 0
                    val stdLabel = when {
                        pendingStandardBytes > 0L -> "Cập nhật (${formatSizeMb(pendingStandardBytes)})"
                        pendingStandardDeletes > 0 -> "Cập nhật"
                        else -> "Chơi ngay"
                    }
                    val liteLabel = when {
                        pendingLiteBytes > 0L -> "Cập nhật (${formatSizeMb(pendingLiteBytes)})"
                        pendingLiteDeletes > 0 -> "Cập nhật"
                        else -> "Bản nhẹ"
                    }
                    PlayButton(stdLabel, BowSync.Mode.STANDARD, valid, stdHasUpdate, ::play)
                    PlayButton(liteLabel, BowSync.Mode.LITE, valid, liteHasUpdate, ::play)
                }
            }
            Text("BowCobble v$appVersion · Bản sửa đổi không chính thức của Zalith Launcher 2", color = Color.White,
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
private fun PlayButton(label: String, mode: BowSync.Mode, valid: Boolean, hasUpdate: Boolean, play: (BowSync.Mode) -> Unit) {
    val main = mode == BowSync.Mode.STANDARD
    val ink = when {
        hasUpdate -> Color(0xff064e3b)
        main -> Color(0xff502a04)
        else -> Ink
    }
    val shape = RoundedCornerShape(19.dp)
    val tint = when {
        hasUpdate -> listOf(Color(0xffd1fae5), Color(0xff34d399))
        main -> listOf(Color(0xffffeb85), Color(0xffffbb18))
        else -> listOf(Color.White, Color(0xffd3f4ff))
    }
    val borderBottom = when {
        hasUpdate -> Color(0xff047857)
        main -> Color(0xffba6609)
        else -> Ink
    }
    Row(Modifier.background(borderBottom, shape).padding(bottom = 4.dp)
        .clip(shape).background(Brush.verticalGradient(tint)).border(2.dp, ink, shape)
        .clickable(enabled = valid, role = androidx.compose.ui.semantics.Role.Button) { play(mode) }
        .height(if (main) 58.dp else 52.dp).padding(horizontal = if (main) 22.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (main && !hasUpdate) Icon(painterResource(R.drawable.ic_play_arrow_filled), null, Modifier.size(24.dp), tint = ink)
        Text(label, fontWeight = FontWeight.Black, fontSize = if (main) 18.sp else 15.sp, color = ink)
        Text("${mode.fps} FPS", Modifier.background(ink.copy(alpha = .10f), Pill)
            .padding(horizontal = 8.dp, vertical = 3.dp), color = ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Loading(message: String, tasks: List<TitledTask>, overrideProgress: Float? = null, canCancel: Boolean = tasks.isNotEmpty(), cancel: () -> Unit) {
    val active = tasks.firstOrNull { it.task.stage.collectAsState().value == TaskStage.RUNNING }
    val part = overrideProgress ?: active?.task?.progress?.collectAsState()?.value ?: -1f
    Column(Modifier.widthIn(max = 440.dp).fillMaxWidth().background(Foam, RoundedCornerShape(20.dp))
        .padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(message, Modifier.weight(1f), color = Ink, fontWeight = FontWeight.Bold, maxLines = 1)
            if (part >= 0f) Text("${(100 * part).toInt()}%", color = Ink)
            if (canCancel) TextButton(onClick = cancel) { Text("Hủy", color = Ink) }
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
