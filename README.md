# BowCobble Launcher iOS

Launcher Minecraft: Java Edition (Fabric 1.21.1 · Cobblemon 1.8.4) cấu hình sẵn cho máy chủ **BowCobble VN · Vĩnh Hà** (`play.bowcobble.io.vn`) trên iPhone và iPad.

- **Trang tải & hướng dẫn SideStore:** https://bowcobble.io.vn/download#ios
- **Nguồn SideStore chính thức:** `https://bowcobble.io.vn/ios/source.json`
- **Bundle Identifier:** `vn.bowcobble.launcher.ios`
- **Giấy phép:** GNU General Public License v3.0 ([LICENSE](LICENSE))

## Tính năng chính
- Tự tạo cấu hình **BowCobble VN** (`Minecraft 1.21.1` + `Fabric Loader 0.20.1` + `Java 21 ARM64`).
- Tự động đồng bộ **99 mod Mobile Lite** + các mod độc quyền BowCobble VN + **Resource Pack giao diện 5D/6D tiếng Việt** + `options.txt` & `servers.dat` (`play.bowcobble.io.vn`) qua manifest kiểm tra SHA-1 (`https://bowcobble.io.vn/api/ios/manifest`).
- Tích hợp sẵn bộ nút cảm ứng tiếng Việt tối ưu cho Cobblemon (`coco_controls.json`), MobileGlues, Mở khoá RAM (`cocoram` / `isideload`) và hỗ trợ JIT qua StikDebug + LocalDevVPN.
- Hỗ trợ cả tài khoản Microsoft bản quyền lẫn tài khoản Local (EasyAuth). Theo EULA của Minecraft, lần đầu tải tài nguyên Minecraft gốc từ Mojang yêu cầu xác minh bằng tài khoản Microsoft đã mua Minecraft: Java Edition.

## Ghi công & Mã nguồn gốc (GPL-3.0)
Dự án này là bản dẫn xuất mã nguồn mở theo giấy phép **GNU GPLv3** dựa trên:
- **[CocoLauncher-iOS](https://github.com/Coconubs/CocoLauncher-iOS)** (Coconubs) — GPL-3.0
- **[Angel Aura Amethyst](https://github.com/AngelAuraMC/Amethyst-iOS)** (AngelAuraMC) — GPL-3.0
- **[PojavLauncher](https://github.com/PojavLauncherTeam/PojavLauncher_iOS)** (PojavLauncherTeam) — GPL-3.0

Xem đầy đủ danh sách thư viện bên thứ ba và ghi công tại [THIRD_PARTY.md](THIRD_PARTY.md).

BowCobble VN không liên kết với Mojang AB hay Microsoft. Minecraft là thương hiệu của Mojang AB.
