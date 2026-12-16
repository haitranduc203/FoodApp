# Task 4.1 — Bằng chứng kiểm chứng đã lọc dữ liệu nhạy cảm

Tài liệu này tổng hợp bằng chứng chạy thực tế cho Task 4.1 (sau khi hoàn tất sửa mã và format bằng `ktfmt 0.54`). Toàn bộ dữ liệu nhạy cảm (token, credential, DB cá nhân, APK nhị phân) đã được loại bỏ.

## 1. Android CLI & Môi trường

- `android info` (`exit=0`):
  - `version: 1.1.17123800`, `launcher_version: 1.0.16625370`
  - Android SDK: `C:\Users\hai.tran3\AppData\Local\Android\Sdk`
- `android emulator list` (`exit=0`): `Pixel_7a` (API 35), `Pixel_8_Pro` (API 36)
- `android skills list` (`exit=0`) & `android skills find testing/room/compose/firebase`:
  - Đã đọc và áp dụng thực tế các skill: `android-cli`, `testing-setup`, `edge-to-edge`, `jetpack-compose-performance`, `verification-before-completion`.
  - `android skills find firebase`: không có skill cài sẵn -> đối chiếu tài liệu chính thức và `docs/firebase-emulator-setup.md`.
- `android analyze --analysis=basic,optimization` (`exit=0`):
  - Debug APK (`app-debug.apk`): `40,413,284` bytes, `exit=0`.
  - Release APK (`app-release-unsigned.apk`): `6,808,724` bytes, heuristic obfuscation `66.47%`, `exit=0`.

## 2. Kết quả kiểm thử Firebase & Node.js (Loopback Emulator cô lập)

| Lệnh | Kết quả | Exit Code |
|---|---|---|
| `node scripts/firebase/validate-seed.mjs --self-test` | **23/23 PASS** | `0` |
| `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9120` | **18/18 PASS** | `0` |
| `node --test scripts/firebase/tests/*.test.mjs` (Lượt 1) | **57/57 PASS** | `0` |
| `node --test scripts/firebase/tests/*.test.mjs` (Lượt 2) | **57/57 PASS** | `0` |
| `node scripts/firebase/verify-review-findings.mjs` | **8/8 PASS** | `0` |
| `node scripts/firebase/import-seed-emulator.mjs --emulator-url http://127.0.0.1:9000` (khôi phục cuối) | `SEED_DEEP_EQUAL={"equal":true}` | `0` |

## 3. Gradle Build, JVM Unit Tests (92/92) & Lint (0 errors, 36 warnings)

Lệnh:

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue
```

- Trạng thái: **BUILD SUCCESSFUL**, `exit=0`.
- Lint Debug: **0 errors, 36 warnings** (khớp chính xác baseline Task 4.0.1: `0 errors, 36 warnings`).
- Tổng JVM Unit Tests: **92/92 PASS** (`0` failures, `0` errors, `0` skipped; tăng `+13` so với baseline `79`: xóa `4` test `ManagmentCartTest` di sản TinyDB và bổ sung `17` test mới trên Room/Cart/UseCase/ViewModel).

| Suite XML (`app/build/test-results/testDebugUnitTest/`) | Tests | Failures | Errors | Skipped | Time |
|---|---:|---:|---:|---:|---:|
| `FoodImageDebugLogFormatterTest` | 3 | 0 | 0 | 0 | 0.255s |
| `VndFormatterTest` | 3 | 0 | 0 | 0 | 0.117s |
| `FoodMenuMapperTest` | 8 | 0 | 0 | 0 | 0.163s |
| `StrictSnapshotValueParserTest` | 5 | 0 | 0 | 0 | 0.383s |
| `CartRepositoryImplTest` | 7 | 0 | 0 | 0 | 10.817s |
| `FoodRepositoryImplTest` | 13 | 0 | 0 | 0 | 3.370s |
| `CartRulesAndOwnerTest` | 7 | 0 | 0 | 0 | 0.038s |
| `MenuFiltersTest` | 2 | 0 | 0 | 0 | 0.591s |
| `CalculateCartEstimateUseCaseTest` *(mới)* | 6 | 0 | 0 | 0 | 0.008s |
| `CalculateCartTotalUseCaseTest` | 5 | 0 | 0 | 0 | 0.003s |
| `ExampleUnitTest` | 1 | 0 | 0 | 0 | 0.104s |
| `CartViewModelTest` *(mới)* | 6 | 0 | 0 | 0 | 0.391s |
| `FoodDetailViewModelTest` | 14 | 0 | 0 | 0 | 0.601s |
| `HomeViewModelTest` | 8 | 0 | 0 | 0 | 0.331s |
| `ItemListViewModelTest` | 4 | 0 | 0 | 0 | 0.650s |
| **Tổng** | **92** | **0** | **0** | **0** | — |

## 4. Instrumented Tests trên hai AVD (Targeted + Full Parallel)

### 4.1. Chạy riêng suite mới `CartScreenAndNavigationComposeTest` trên từng AVD

- `Pixel_7a` (API 35, `emulator-5554`): **2/2 PASS** (`0` fail, `0` err, `0` skip) — `TEST-Pixel_7a(AVD) - 15.xml`.
- `Pixel_8_Pro` (API 36, `emulator-5556`): **2/2 PASS** (`0` fail, `0` err, `0` skip) — `TEST-Pixel_8_Pro(AVD) - 16.xml`.

### 4.2. Chạy trọn bộ `.\gradlew.bat :app:connectedDebugAndroidTest` song song trên cả hai AVD

- Trạng thái: **BUILD SUCCESSFUL**, `exit=0`.
- `Pixel_7a` (API 35): **39/39 PASS** (`0` fail, `0` err, `0` skip).
- `Pixel_8_Pro` (API 36): **39/39 PASS** (`0` fail, `0` err, `0` skip).
- So sánh baseline Task 4.0.1 (`35` mỗi AVD): tăng `+4` test (`+1` `RoomCartInstrumentedTest`, `+1` `FirebaseSdkEmulatorIntegrationTest`, `+2` `CartScreenAndNavigationComposeTest`).

| Class Instrumented Test | Pixel 7a (API 35) | Pixel 8 Pro (API 36) |
|---|---:|---:|
| `com.example.foodapp.data.FirebaseSdkEmulatorIntegrationTest` | 8/8 PASS | 8/8 PASS |
| `com.example.foodapp.data.local.RoomCartInstrumentedTest` | 14/14 PASS | 14/14 PASS |
| `com.example.foodapp.data.SnapshotAwaitHelperTest` | 4/4 PASS | 4/4 PASS |
| `com.example.foodapp.ExampleInstrumentedTest` | 1/1 PASS | 1/1 PASS |
| `com.example.foodapp.feature.CartScreenAndNavigationComposeTest` *(mới)* | 2/2 PASS | 2/2 PASS |
| `com.example.foodapp.feature.ReviewFixesComposeTest` | 10/10 PASS | 10/10 PASS |
| **Tổng** | **39/39 PASS** | **39/39 PASS** |

## 5. Kiểm tra vệ sinh Release APK / DEX / Manifest & TinyDB

- Release Manifest cleartext check: `RELEASE_MANIFEST_CLEARTEXT_MATCHES=0` (không có `usesCleartextTraffic="true"` hay `networkSecurityConfig` debug).
- Release DEX scan (`RELEASE_DEX_FILES=1`): `FORBIDDEN_HITS=0` đối với toàn bộ chuỗi cấm:
  - `TinyDB`, `ManagmentCart`, `ChangeNumberItemsListener`
  - `demo-uilovefoodapp`, `10.0.2.2`, `DebugEmulatorFirebaseConnectionController`, `CartFoundationDebugEntryPoint`.
- Quét `app/src` sau xóa: `0` class/import/lời gọi `TinyDB`, `ManagmentCart`, `ChangeNumberItemsListener` trong `app/src/main` và `app/src/test` (chỉ còn tên một hàm test hồi quy lịch sử `...andTinyDbBoundaryIsolation` trong `RoomCartInstrumentedTest.kt` chứng minh hai khóa `CartList` và `CartList_v2` bị bỏ qua hoàn toàn).
- CodeGraph sau triển khai:
  - `codegraph sync "C:/BACKUP/IdeaProjects/UILoveFoodApp"`: `Synced 38 changed files (Added: 10, Modified: 24, Removed: 4 - 1,562 nodes in 2.8s)`, `exit=0`.
  - `codegraph cycles "C:/BACKUP/IdeaProjects/UILoveFoodApp"`: `[OK] No circular imports found`, `exit=0`.

## 6. Bằng chứng E2E thực tế trên hai AVD (Room SQLite, PID, Background OOS & TC28)

Tất cả ảnh chụp màn hình được chụp bằng `android screen capture --output=...` kết hợp `android layout --flat --full` và `android install`.

### 6.1. Pixel 7a (API 35 — `emulator-5554`)

- **Giỏ trống ban đầu (`01_empty_cart.png`):** Room dump `{"sessions":[],"items":[]}` — xác nhận mở giỏ trống không tự tạo phiên.
- **TC03–04 thêm món (`02_detail_added_snackbar.png`, `03_home_badge_3.png`, `04_cart_two_lines.png`):**
  - Thêm `food_001` (`89.000 ₫`) với ghi chú `"  It cay  "`, thêm lần hai `"It cay"`, thêm lần ba `"Khong hanh"`.
  - Room DB: phiên `8867006e-6fd6-4b0b-b5d2-9196abf3189b` (`status=ACTIVE`), 2 dòng:
    - `id=1, food_id="food_001", unit_price_vnd=89000, quantity=2, normalized_note="It cay"`
    - `id=2, food_id="food_001", unit_price_vnd=89000, quantity=1, normalized_note="Khong hanh"`
  - Badge trên Home và Detail: `3`; tạm tính `267.000 ₫`, phí giao dự kiến `Miễn phí` (ngưỡng `150.000 ₫`).
- **TC04 sửa ghi chú để gộp (`05_cart_merged.png`):**
  - Sửa dòng `id=2` thành `"It cay"` -> Room gộp còn 1 dòng: `id=1, quantity=3, unit_price_vnd=89000, normalized_note="It cay"`, giữ nguyên phiên `8867006e-...`, hiển thị banner `"Đã gộp hai dòng có cùng ghi chú."`.
- **TC18 Process Death & Recents Restore (`06_after_tc18_process_death.png`):**
  - `PID_BEFORE=7588` -> đưa ứng dụng ra nền -> `adb shell am kill com.example.foodapp` (`PID=''`) -> mở lại từ Recents -> `PID_AFTER_REOPEN=8310`.
  - Ứng dụng khôi phục đúng màn Giỏ hàng; Room DB nguyên vẹn `id=1, quantity=3, normalized_note="It cay"`, giữ nguyên phiên `8867006e-...` (không tạo phiên mới).
- **TC05 Cold Start (không dùng `pm clear`):**
  - `adb shell am force-stop com.example.foodapp` -> mở lại launcher -> `COLD_START_PID=8390`, Home badge giữ nguyên `3`, Room không đổi.
- **TC06–08 đổi giá realtime -> xác nhận cập nhật giá -> hết hàng & quán tạm ngừng (`07_cart_price_changed.png`, `08_cart_oos_and_paused.png`):**
  - Đổi `/Foods/food_001/priceVnd` từ `89000` -> `95000`: UI hiện `"Giá đã đổi"`, `"Giỏ đã lưu: 89.000 ₫ -> Giá mới: 95.000 ₫"`, `"Tạm tính theo giỏ đã lưu 267.000 ₫"`, `"Dự toán theo giá hiện tại 285.000 ₫"`.
  - Bấm `"Cập nhật giá"`: Room cập nhật tại chỗ `id=1` (`unit_price_vnd=95000`, bảo toàn `id=1`, `quantity=3`, `normalized_note="It cay"`, cùng phiên).
  - Đổi `isAvailable=false` và `/StoreSettings/isAcceptingOrders=false`: UI hiện chip `"Tạm hết hàng"`, banner tạm ngừng nhận đơn, phí giao & tổng dự kiến chuyển sang `"Chưa xác minh"`.
- **Font lớn 1.35x (`09_cart_large_font.png`):** nội dung wrap rõ ràng, không tràn chữ hay che khuất thanh tổng tiền.
- **Hồi quy Task 3.2/4.0.1 — Background OOS trên cùng PID:**
  - Mở `food_002` (`PID_BEFORE=8390`), đưa app ra nền, cập nhật `food_002/isAvailable=false` trên RTDB Emulator, quay lại app và bấm thêm ngay -> `PID_AFTER=8390` (`samePid=True`), UI chuyển `"Tạm hết hàng"`, Room không ghi thêm dòng `food_002` nào.
- **TC28 Ảnh asset Unicode & HTTPS (`10_tc28_jalapeno_asset.png`, `11_tc28_https_recovered.png`):**
  - Asset tiếng Việt/Unicode `Burger bò cay ớt Jalapeño` hiển thị sắc nét.
  - Log `FoodAsyncImage:D` (đã lọc):
    - HTTPS hợp lệ 1: `dataSource=NETWORK size=544x184 host=www.google.com`
    - URL lỗi: `onError UnknownHostException host=invalid.example.invalid` (hiển thị fallback)
    - Phục hồi URL mới: `dataSource=NETWORK size=550x368 host=www.gstatic.com` (ảnh hiển thị trên màn chi tiết).

### 6.2. Pixel 8 Pro (API 36 — `emulator-5556`)

- **Giỏ trống ban đầu (`01_empty_cart.png`):** Room `{"sessions":[],"items":[]}` (0 phiên được tạo).
- **TC03–04 thêm món & gộp (`02_detail_added_snackbar.png`, `03_home_badge_3.png`, `04_cart_two_lines.png`, `05_cart_merged.png`):**
  - Phiên `b26fde99-2a47-4ef2-8b14-a7e180cd7ec9` (`ACTIVE`), 2 dòng (`qty=2` `"It cay"`, `qty=1` `"Khong hanh"`) -> badge `3` -> sửa ghi chú gộp thành 1 dòng `id=1, qty=3, 267.000 ₫, Miễn phí`.
- **TC18 Process Death (`06_after_tc18_process_death.png`):** `PID_BEFORE=4079` -> `am kill` -> Recents reopen `PID_AFTER_REOPEN=4859`, Room & màn Giỏ nguyên vẹn, cùng phiên `b26fde99-...`.
- **TC05 Cold Start:** `am force-stop` (không `pm clear`) -> `COLD_START_PID=4939`, Home badge `3` giữ nguyên.
- **TC06–08 đổi giá -> cập nhật giá tại chỗ -> hết hàng & quán tạm ngừng (`07_cart_price_changed.png`, `08_cart_oos_and_paused.png`):** cập nhật tại chỗ `id=1, unit_price_vnd=95000`, bảo toàn phiên/ghi chú/số lượng; khi OOS + tạm ngừng hiển thị `"Tạm hết hàng"` và `"Chưa xác minh"`.
- **Font lớn 1.35x (`09_cart_large_font.png`):** hiển thị rõ ràng, không cắt chữ.
- **Hồi quy Background OOS cùng PID:** `PID_BEFORE=4939` -> `PID_AFTER=4939` (`samePid=True`), chặn thêm món `food_002`, Room không đổi.
- **TC28 (`10_tc28_jalapeno_asset.png`, `11_tc28_https_recovered.png`):** asset `Jalapeño` mở đúng; log `FoodAsyncImage:D` ghi nhận `dataSource=NETWORK` cho `www.google.com`, `UnknownHostException` cho `invalid.example.invalid`, phục hồi `dataSource=NETWORK` cho `www.gstatic.com`.

## 7. Dọn dẹp môi trường sau kiểm thử

- Tiến trình QEMU còn chạy: `QEMU_PROCESSES=0`.
- Cổng Emulator còn lắng nghe (`9000, 9120, 4000, 4400, 4420`): `PORTS_STILL_LISTENING=0`.
- `adb devices`: danh sách trống (`adb kill-server` đã thực thi).
- Log tạm `database-debug.log`, `firebase-debug.log` tại root repo: đã xóa.
- Toàn bộ 10 file bảo vệ trong [task-04-1-sha256-audit.md](task-04-1-sha256-audit.md): **10/10 MATCH**.
