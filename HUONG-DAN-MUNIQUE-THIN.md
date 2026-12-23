# Gói build APK mỏng cho MUnique / OpenMU (Tiếng Việt)

Gói này nâng cấp từ `mu-android.zip` theo đúng cơ chế tải dữ liệu của LostWorld:
- **APK nhẹ (không nhúng ~436 MB `Data/` + `fonts/` vào APK).**
- **Lần mở đầu:** `DataBootstrapActivity` tự tải `MuMain-data-4d84c87220b2efe3.tar.gz` và `.tar.gz.sha256` từ GitHub Releases (có hỗ trợ nối lại khi rớt mạng), xác minh **SHA-256** trước khi giải nén an toàn (chặn path traversal), rồi lưu vào `filesDir/game_data/`.
- **Các lần mở sau:** Nếu `data_version.txt` khớp tag và có đủ `Data/Local`, app **vào thẳng game (không gọi mạng kiểm tra tải lại)**.
- **Khi cần cập nhật data:** Chỉ cần đổi `data_tag` / `data_url` / `sha256_url` khi build bản mới.

## Lưu ý quan trọng (cần nhớ)
- `MUnique/OpenMU` là **server chạy ngoài (Docker trên PC/Linux/VPS)**. Điện thoại cần kết nối cùng Wi-Fi LAN (hoặc IP/domain server OpenMU) để đăng nhập và chơi — bản này **không** tự nhúng server C++ vào điện thoại như LostWorld.
- **Trạng thái kiểm thử:** Đã kiểm tra cú pháp bash và Python trong sandbox. **Chưa** chạy thử với Android SDK/Gradle thực tế; nếu lần chạy đầu trên GitHub Actions có bước báo lỗi (đặc biệt do cấu trúc `OPEN-MU-transform` ở `AndroidManifest.xml` hoặc cách Activity gốc đọc đường dẫn `game_data_dir`), gửi lại log bước lỗi để vá đúng dòng.

## Cách build trên GitHub Actions
1. Tạo repo trên GitHub, giải nén và đưa toàn bộ thư mục này lên (giữ nguyên `.github/`).
2. Vào **Actions → Build Thin APK (MUnique OpenMU) → Run workflow**.
3. Điền `server_ip` (IP LAN/domain server OpenMU). Các trường `data_tag`, `data_url`, `sha256_url` đã điền sẵn release `data-4d84c87220b2efe3` của `sven-n/MuMain`.
4. Build xong tải `MU-OpenMU-thin-vi.apk` từ **Artifacts** hoặc **Releases**.
