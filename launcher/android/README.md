# BowCobble Android thử nghiệm

Bản sửa đổi không chính thức dựa trên [Zalith Launcher 2 phiên bản 2.9.3](https://github.com/ZalithLauncher/ZalithLauncher2/tree/a82ffd63b77cac3803132b953c574f49bc32d793). Đây là mã chuẩn bị bản thử ARM64. Chưa phát hành APK.

## Luồng chơi

Khi mở ứng dụng, BowCobble kiểm tra gói Nhẹ và bộ nút cảm ứng tại `https://bowcobble.io.vn/api/downloads`. Người chơi bấm **Cài bản mới** để tải. Chỉ hai tệp `mobile-lite` và `mobile-controls-zl2` được chấp nhận qua HTTPS từ đúng đường dẫn của máy chủ. Cả hai phải đúng dung lượng và SHA-256 trước khi nhập. Mã kiểm tra lấy cùng nguồn với tệp nên không thay thế chữ ký phát hành.

Launcher nhập gói bằng trình cài Modrinth có sẵn, tạo hồ sơ riêng, gắn nút cảm ứng và địa chỉ vào game. Khi hoàn tất, người chơi chọn tài khoản và bấm ▶. Đăng nhập máy chủ vẫn thực hiện trong game. Ứng dụng không cần quyền quản trị hay dữ liệu riêng của server.

Mỗi bản cập nhật tạo hồ sơ riêng để giữ lại bản cũ và tuỳ chỉnh của người chơi. Máy cần đủ chỗ cho cả hai. Bản thử chưa chuyển tuỳ chỉnh giữa các hồ sơ. Nếu không kiểm tra được phiên bản, người chơi có thể mở hồ sơ hiện có. Mức RAM 2 hoặc 3 GiB trong mã là giả thuyết để thử nghiệm, chưa được xác nhận trên điện thoại.

## Dựng bản thử

Dùng Python 3.11 trở lên, JDK 21, Android SDK theo mô-đun gốc (API 37.2), NDK 25.2.9519653, Rust stable và cargo-ndk. Mô-đun PetLib yêu cầu các target Rust Android cho cả bốn ABI. Tham khảo [cấu hình build gốc](https://github.com/ZalithLauncher/ZalithLauncher2/blob/a82ffd63b77cac3803132b953c574f49bc32d793/.github/workflows/build.yml).

Chạy từ gốc dự án trong thư mục tạm mới.

```sh
work=$(mktemp -d)
python3 launcher/android/prepare.py "$work" --build
find "$work" -name '*.apk'
```

Bỏ `--build` nếu chỉ kiểm tra nguồn. Script đối chiếu mã băm kho lưu trữ trước khi giải nén, áp dụng phần thay đổi và chạy kiểm tra tích hợp mã nguồn. Nếu đã chuẩn bị nguồn, vào thư mục được in ra và chạy `./gradlew :ZalithLauncher:assembleDebug -Darch=arm64`. Package thử là `vn.bowcobble.launcher.v2.debug`, ký bằng khoá debug cục bộ, cài riêng với Zalith. Không công bố bản debug.

## Kiểm thử

Chạy `test/SyncTest.java` cùng `BowSync.java` bằng JDK 21 và Gson. Đối số thứ nhất là thư mục tạm chứa `live.json`, `mobile-lite.mrpack` và `controls.json` lấy từ cùng lần phát hành qua API. Kiểm tra gói thiếu, sai URL, sai mã, thừa hoặc thiếu byte và bảo toàn tệp cũ.

Trước khi phát hành, cần thử cài mới trên điện thoại ARM64 và BlueStacks, ngắt mạng giữa chừng, mở lại khi đã cài đủ, cập nhật gói, kiểm tra thiết lập điều khiển và thử đăng nhập, `/menu`, `/lenh`, đấu hạng, chuyển khu vực và kết nối lại. Kiểm tra cả bản cũ khi bản mới lỗi. Giữ nguyên thông báo bản quyền, cung cấp nguồn tương ứng theo [giấy phép dự án gốc](https://github.com/ZalithLauncher/ZalithLauncher2/blob/a82ffd63b77cac3803132b953c574f49bc32d793/LICENSE) và rà soát các điều khoản riêng trước khi phân phối.
