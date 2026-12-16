"""Run on a prepared, temporary checkout of the pinned launcher."""
from pathlib import Path
import sys
p = Path(sys.argv[1]) / 'ZalithLauncher'
src = p / 'src/main/java/com/movtery/zalithlauncher'
vm = (src / 'viewmodel/ModpackImportViewModel.kt').read_text()
assert 'BowCobbleEntry(' in (src / 'ui/activities/MainActivity.kt').read_text()
assert 'bowProfile ?: waitForVersionName' in vm
assert vm.index('onInstalled?.invoke(version)') < vm.index('VersionsManager.refresh("[Modpack]')
assert 'applicationId = "vn.bowcobble.launcher"' in (p / 'build.gradle.kts').read_text()
assert 'launcher_app_name=BowCobble' in (p / 'gradle.properties').read_text()
assert 'Bản sửa đổi không chính thức' in (src / 'bow/BowCobbleEntry.kt').read_text()
assert (p / 'src/main/res/drawable-nodpi/bow_icon.png').stat().st_size > 0
print("PASS overlay")
entry = (src / 'bow/BowCobbleEntry.kt').read_text()
assert 'quickPlayServer(' in entry and 'suspendSaveAccount(' in entry
assert 'Cài bản mới' not in entry
assert 'Tên trong game' in entry and 'Chơi' in entry
assert 'bowProfile == null' in vm and 'ModpackImportOperation.Finished' in vm
assert 'launchGameViewModel' in (src / 'ui/activities/MainActivity.kt').read_text().split('BowCobbleEntry(')[1].split(')')[0]
assert 'Chơi ngay' in entry and 'Bản nhẹ' in entry
assert 'BowSync.Mode.STANDARD' in entry and 'BowSync.Mode.LITE' in entry
assert 'mode.key' in entry and 'BowSync.check(mode)' in entry
assert 'bow_island' in entry and (p / 'src/main/res/drawable-nodpi/bow_island.jpg').stat().st_size > 0
assert 'AlertDialog(' not in entry
assert 'if (bowAdvanced) ModpackImportOperation(' in (src / 'ui/activities/MainActivity.kt').read_text()
props = (p / 'gradle.properties').read_text().splitlines()
assert 'launcher_version_name=1.0.1' in props
assert 'launcher_version_code=200054' in props
assert 'HOST = "play.bowcobble.io.vn:25568"' in entry
