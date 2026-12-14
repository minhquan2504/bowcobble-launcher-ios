package com.movtery.zalithlauncher.bow

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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

private const val HOST = "play.bowcobble.io.vn"
private const val PREFS = "bow-sync"

private fun configure(context: Context, profile: String, controls: File, id: String) {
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
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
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
fun BowCobbleEntry(vm: ModpackImportViewModel, launcher: LaunchGameViewModel) {
    val context = LocalContext.current.applicationContext
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf(prefs.getString("player", "") ?: "") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Lần đầu cần Wi-Fi để tải game và bộ phím.") }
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
            advanced = true
        } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            vm.bowReady = null
            status = "Chưa mở được hồ sơ. Thử lại hoặc chọn tài khoản trong Nâng cao."
        } finally { busy = false }
    }
    if (advanced || vm.importOperation != ModpackImportOperation.None) return
    val valid = Regex("[A-Za-z0-9_]{3,16}").matches(name.trim())
    AlertDialog(
        onDismissRequest = { if (!busy) advanced = true },
        title = { Text("BowCobble") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text("Tên trong game") }, enabled = !busy, isError = name.isNotEmpty() && !valid)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(if (!valid && name.isNotEmpty()) "Dùng 3–16 chữ cái không dấu, số hoặc dấu _." else status)
                Text("Bản sửa đổi không chính thức của Zalith Launcher 2.", style = MaterialTheme.typography.bodySmall)
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { advanced = true }) { Text("Nâng cao") } },
        confirmButton = {
            Button(enabled = valid && !busy, onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    try {
                        status = "Đang kiểm tra bản cập nhật…"
                        GamePathManager.waitForRefresh()
                        val release = runInterruptible(Dispatchers.IO) { BowSync.check() }
                        val last = prefs.getString("profile", null)
                        val layout = prefs.getString("layout", null)
                        if (last != null && layout != null && release.id() == prefs.getString("release", null)
                            && VersionsManager.isVersionExists(last, true)
                            && File(PathManager.DIR_CONTROL_LAYOUTS, layout).isFile) {
                            VersionsManager.refresh("BowCobble", last)
                            vm.bowReady = last
                        } else {
                            val profile = "BowCobble-" + UUID.randomUUID().toString().take(12)
                            check(!VersionsManager.isVersionExists(profile))
                            val pack = File(context.cacheDir, "$profile.mrpack")
                            val buttons = File(PathManager.DIR_CONTROL_LAYOUTS, "$profile.json")
                            status = "Đang tải gói Nhẹ và bộ phím…"
                            try {
                                runInterruptible(Dispatchers.IO) {
                                    release.pack.download(pack)
                                    release.controls.download(buttons)
                                }
                                check(vm.importOperation == ModpackImportOperation.None)
                                vm.import(context, Uri.fromFile(pack), bowProfile = profile,
                                    onInstalled = { version -> configure(context, version, buttons, release.id()) },
                                    onStop = {
                                        pack.delete()
                                        if (prefs.getString("profile", null) != profile) buttons.delete()
                                    })
                                status = "Sẵn sàng tải lại khi bạn bấm Chơi."
                            } catch (e: Exception) {
                                pack.delete()
                                buttons.delete()
                                throw e
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        status = "Chưa đồng bộ được. Kiểm tra mạng và dung lượng, rồi bấm Chơi lại. Bản cũ vẫn còn."
                    } finally { busy = false }
                }
            }) { Text("Chơi") }
        }
    )
}
