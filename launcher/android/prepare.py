"""Materialize a separate, pinned BowCobble Android debug build outside the repo."""
from pathlib import Path
import argparse
import hashlib
import shutil
import subprocess
import urllib.request
import zipfile

REV = "a82ffd63b77cac3803132b953c574f49bc32d793"
DIGEST = "a68c1312ee4d1fc042601029b43a286b4fb11b35b64aeec00e75672e52b64ea3"
HERE = Path(__file__).resolve().parent


def change(path, before, after):
    text = path.read_text(encoding="utf-8")
    if text.count(before) != 1:
        raise ValueError(f"Unexpected upstream file {path.name} at {before}")
    path.write_text(text.replace(before, after), encoding="utf-8")


def prepare(dest):
    dest.mkdir(parents=True, exist_ok=True)
    source = dest / "source.zip"
    if not source.is_file():
        url = "https://codeload.github.com/ZalithLauncher/ZalithLauncher2/zip/" + REV
        with urllib.request.urlopen(url, timeout=120) as src, source.with_suffix(".part").open("wb") as out:
            shutil.copyfileobj(src, out)
        source.with_suffix(".part").rename(source)
    with source.open("rb") as fp:
        if hashlib.file_digest(fp, "sha256").hexdigest() != DIGEST:
            raise ValueError("Source checksum mismatch")
    root = dest / ("ZalithLauncher2-" + REV)
    root.mkdir()
    with zipfile.ZipFile(source) as z:
        z.extractall(dest)
    (root / "gradlew").chmod(0o755)
    module = root / "ZalithLauncher"
    main = module / "src/main"
    java = main / "java/com/movtery/zalithlauncher"
    (java / "bow").mkdir()
    for name in ("BowSync.java", "BowCobbleEntry.kt"):
        shutil.copyfile(HERE / name, java / "bow" / name)
    icon = main / "res/drawable-nodpi/bow_icon.png"
    icon.parent.mkdir(exist_ok=True)
    shutil.copyfile(HERE.parent / "assets/icon.png", icon)
    for key in ("ic_launcher", "ic_launcher_round"):
        change(main / "AndroidManifest.xml", f'"@mipmap/{key}"', '"@drawable/bow_icon"')
    build = module / "build.gradle.kts"
    change(build, "applicationId = zalithPackageName", 'applicationId = "vn.bowcobble.launcher"')
    change(build, 'signingConfig = signingConfigs.getByName("debugBuild")',
           'signingConfig = signingConfigs.getByName("debug")')
    for key, orig, new in [
        ("launcher_name", "ZalithLauncher", "BowCobble"),
        ("launcher_app_name", "Zalith Launcher", "BowCobble"),
        ("launcher_short_name", "ZL2", "Bow"),
        ("launcher_version_name", "2.9.3", "2.9.3-bow.1"),
        ("url_home", "https://github.com/ZalithLauncher/ZalithLauncher2", "https://bowcobble.io.vn")
    ]:
        change(module / "gradle.properties", key + "=" + orig, key + "=" + new)
    anchor = "                ModpackImportOperation("
    change(java / "ui/activities/MainActivity.kt", anchor,
           "                com.movtery.zalithlauncher.bow.BowCobbleEntry(modpackImportViewModel, launchGameViewModel)\n" + anchor)
    vm = java / "viewmodel/ModpackImportViewModel.kt"
    change(vm, "        onStop: () -> Unit = {}", """        onStop: () -> Unit = {},
        bowProfile: String? = null,
        onInstalled: ((String) -> Unit)? = null""")
    change(vm, "waitForVersionName = ::waitForVersionName,",
           "waitForVersionName = { suggested -> bowProfile ?: waitForVersionName(suggested) },")
    anchor = '                    VersionsManager.refresh("[Modpack] ModpackImporter.onFinished", version)'
    change(vm, anchor, """                    try {
                        onInstalled?.invoke(version)
                    } catch (e: Exception) {
                        importOperation = ModpackImportOperation.Error(e)
                        onStop()
                        return@startImport
                    }
""" + anchor)
    change(vm, "class ModpackImportViewModel : ViewModel() {", """class ModpackImportViewModel : ViewModel() {
    var bowReady by mutableStateOf<String?>(null)""")
    change(vm, "                    importOperation = ModpackImportOperation.Finished", """                    if (bowProfile == null) {
                        importOperation = ModpackImportOperation.Finished
                    } else {
                        importOperation = ModpackImportOperation.None
                        bowReady = version
                    }""")
    return root


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("--build", action="store_true")
    args = parser.parse_args()
    root = prepare(args.directory.resolve())
    subprocess.run(["python3", HERE / "test/overlay.py", root], check=True)
    print(root, flush=True)
    if args.build:
        subprocess.run(["./gradlew", ":ZalithLauncher:assembleDebug", "-Darch=arm64"], cwd=root, check=True)
