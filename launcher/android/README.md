# BowCobble Android 1.0.1 · ARM64

Bản sửa đổi không chính thức dựa trên [Zalith Launcher 2 phiên bản 2.9.3](https://github.com/ZalithLauncher/ZalithLauncher2/tree/a82ffd63b77cac3803132b953c574f49bc32d793). Bản sửa đổi ngày 16/12/2026 do BowCobble thực hiện. Mã launcher theo GPL-3.0-or-later. Giữ nguyên các thông báo bản quyền của MovTery và các tác giả gốc.

## Luồng chơi

Nhập tên 3–16 ký tự. Chọn **Chơi ngay** để tải `mobile-mrpack` (60 FPS, 6 chunk) hoặc **Bản nhẹ** để tải `mobile-lite` (30 FPS, 4 chunk). Đây là giới hạn mặc định, tốc độ thực tế tùy thiết bị. Ứng dụng lấy gói đã chọn và `mobile-controls-zl2` từ API HTTPS của BowCobble, kiểm tra dung lượng và SHA-256, rồi tự nhập gói bằng trình cài Modrinth. Máy tự chọn hồ sơ, gắn bộ phím và mở máy chủ `play.bowcobble.io.vn:25568`. Mỗi chế độ dùng lại hồ sơ riêng khi mã băm không đổi. Khi đổi bản, ứng dụng tạo hồ sơ riêng, giữ lại bản cũ và chưa chuyển tuỳ chỉnh giữa hai bản.

Ứng dụng chọn tài khoản có tên tương ứng hoặc tạo tài khoản cục bộ. Chọn **Nâng cao** nếu cần đăng nhập Microsoft hay chọn giữa hai tài khoản trùng tên. Đăng nhập vào máy chủ vẫn thực hiện trong game. Không lưu mật khẩu máy chủ. Việc đọc và đồng ý điều khoản, cấp quyền hoặc xác nhận sử dụng dữ liệu di động do người chơi thực hiện.

## Dựng bản thử

Dùng Python 3.11 trở lên, JDK 21, Android SDK theo mô-đun gốc (API 37.2), NDK 25.2.9519653, Rust stable và cargo-ndk. Mô-đun PetLib yêu cầu các target Rust Android cho cả bốn ABI. Tham khảo [cấu hình build gốc](https://github.com/ZalithLauncher/ZalithLauncher2/blob/a82ffd63b77cac3803132b953c574f49bc32d793/.github/workflows/build.yml).

Chạy từ gốc dự án trong thư mục tạm mới.

```sh
work=$(mktemp -d)
python3 launcher/android/prepare.py "$work" --build
find "$work" -name '*.apk'
```

Bỏ `--build` nếu chỉ kiểm tra nguồn. Script đối chiếu mã băm kho lưu trữ trước khi giải nén, áp dụng phần thay đổi và chạy kiểm tra tích hợp mã nguồn. Nếu đã chuẩn bị nguồn, vào thư mục được in ra và chạy `./gradlew :ZalithLauncher:assembleRelease -Darch=arm64`. Package phát hành là `vn.bowcobble.launcher.v2`. APK chưa ký, cài riêng với Zalith và bản debug sau khi ký bằng apksigner.

## Kiểm thử

Chạy `test/SyncTest.java` cùng `BowSync.java` bằng JDK 21 và Gson. Đối số thứ nhất là thư mục tạm chứa `live.json`, `mobile-mrpack.mrpack`, `mobile-lite.mrpack` và `controls.json` lấy từ cùng lần phát hành qua API. Kiểm tra gói thiếu, sai URL, sai mã, thừa hoặc thiếu byte và bảo toàn tệp cũ.

Trước khi phát hành, cần thử cài mới trên điện thoại ARM64 và BlueStacks, ngắt mạng giữa chừng, mở lại khi đã cài đủ, cập nhật gói, kiểm tra thiết lập điều khiển và thử đăng nhập, `/menu`, `/lenh`, đấu hạng, chuyển khu vực và kết nối lại. Kiểm tra cả bản cũ khi bản mới lỗi. Giữ nguyên thông báo bản quyền, cung cấp nguồn tương ứng theo [giấy phép dự án gốc](https://github.com/ZalithLauncher/ZalithLauncher2/blob/a82ffd63b77cac3803132b953c574f49bc32d793/LICENSE) và rà soát các điều khoản riêng trước khi phân phối.


## Phát hành

Quy trình `.github/workflows/bow-mobile-test.yml` tạo APK release ARM64 chưa ký bằng GitHub Actions. Kho thử chỉ chứa phần launcher cần thiết. Chỉ ký trên máy phát hành, không đẩy khóa lên CI. Không phân phối bản debug cho người chơi.

Chỉ dùng tên `BowCobble-Android-X.Y.Z-arm64.apk` cho APK phát hành đã ký và kiểm tra. Cần quản lý khóa ký riêng, giữ nguyên khóa giữa các bản, tạo tệp SHA-256 đi kèm và cung cấp mã nguồn tương ứng. Trang tải vẫn dùng hướng dẫn Zalith nếu thiếu APK phát hành, mã băm, gói thường, gói Nhẹ hoặc bộ nút.
