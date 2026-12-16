# Task 4.1.4 — Bằng chứng kiểm chứng & Nhật ký thực thi

Tài liệu này lưu đầy đủ nhật ký lệnh, mã thoát, danh mục XML đã lọc thông tin máy cá nhân, bằng chứng trung gian và kết quả cuối cùng sau lượt format cuối (`ktfmt 0.54`) cho **Task 4.1.4**.

- **Mốc Git HEAD:** `d7fa55f939b163c3d87953b2dee49a4fd277b8a4` (giữ nguyên toàn bộ thay đổi chưa commit tới Task 4.1.3).
- **Gói Codex 4.1.3 đã xác minh SHA-256:** `docs/asset-review/task-04-1-3-codex-review.zip` = `6BFC4863BEDD2DCFE501AFA15DFEF672F7F7266FB6599C2155B7A96130A18F9A` (`MATCH`, không sửa ZIP, không áp `task-04-1-3-relative.patch`).
- **Patch tương đối Task 4.1.4:** [task-04-1-4-diff.patch](task-04-1-4-diff.patch) (`5 files changed, 1128 insertions(+), 124 deletions(-)`, `git apply --reverse --check` = `exit=0`).
- **Kiểm toán SHA-256:** [task-04-1-4-sha256-audit.md](task-04-1-4-sha256-audit.md) (`626` file baseline: `621` khớp tuyệt đối, `5/5` file sửa đúng phạm vi, `0` drift ngoài dự kiến).

---

## 1. Phiên bản công cụ & Môi trường

| Công cụ | Phiên bản / Kết quả thực tế |
|---|---|
| Android CLI (`android`) | `1.1.17123800` (launcher `1.0.16625370`) |
| Android Skills đã đọc & áp dụng | `android-cli`, `testing-setup` |
| CodeGraph CLI (`codegraph`) | `1.6.7` (`status`: 187 files / 3,267 nodes / 9,103 edges; final `sync`: `exit=0`; `cycles`: `exit=0`, 0 circular imports) |
| JDK (Android Studio JBR) | OpenJDK `25.0.3` (`2026-04-21`) |
| Gradle / AGP / Kotlin / Room / Hilt | Gradle `9.6.0` / AGP `9.4.1` / Kotlin `2.2.10` / Room `2.8.5` / Hilt `2.59.2` / KSP `2.3.15` |
| Node.js / Firebase CLI | Node `v24.22.2` / Firebase CLI `15.39.0` |
| ktfmt | `0.54` (`--kotlinlang-style`, `--dry-run --set-exit-if-changed` `exit=0` trên cả 5 file `.kt`) |
| AVD đã kiểm thử | `Pixel_7a` (API 35) và `Pixel_8_Pro` (API 36) — luôn chạy riêng từng máy ảo |

---

## 2. Tái hiện lỗi TRƯỚC khi sửa (Before-Fix Evidence)

| Lượt chạy | Môi trường | Exit | Pass/Total | Kết quả & Bằng chứng XML |
|---|---|---|---|---|
| `CodexGuest413` | JVM (`probe.gradle`) | `1` | `0/2` | Cả 2 test FAIL tại assertion: `rows=[(B, 1), (PRIVATE_A_LIVE, 2)]` và `rows=[(B, 1), (PRIVATE_A_ERROR, 2)]` ([before/TEST-com.example.foodapp.feature.cart.CodexGuest413.xml](xml/before/TEST-com.example.foodapp.feature.cart.CodexGuest413.xml)) |
| `CodexRoom413` | `Pixel_7a` API 35 (`room.gradle`, Room SQLite + Compose) | `1` | `0/2` | Cả 2 test FAIL tại assertion dòng 271: `B badge=1 before tap, qty=2, note=PRIVATE_A_LIVE, rows=[(B, 1), (PRIVATE_A_LIVE, 2)]` và `note=PRIVATE_A_ERROR, rows=[(B, 1), (PRIVATE_A_ERROR, 2)]` ([before/CodexRoom413_api35_before.xml](xml/before/CodexRoom413_api35_before.xml)) |
| `CodexRoom413` | `Pixel_8_Pro` API 36 (`room.gradle`, Room SQLite + Compose) | `1` | `0/2` | Tái hiện giống hệt API 35 (`0/2`, rò rỉ cả `PRIVATE_A_LIVE` và `PRIVATE_A_ERROR` vào Room của B) ([before/CodexRoom413_api36_before.xml](xml/before/CodexRoom413_api36_before.xml)) |

---

## 3. Lỗi trung gian đã phát hiện & xử lý (Không gộp vào kết quả cuối)

1. **Lỗi đa luồng retry bounce trên `Pixel_7a` API 35 (`48/49`, `1 fail`):**
   - **XML trung gian:** [intermediate/api35_retry_bounce.xml](xml/intermediate/api35_retry_bounce.xml)
   - **Lỗi thực tế:** `CartScreenAndNavigationComposeTest#task414_realRoomCompose_failedFirstObservation_blocksWriteAndRecoversOnDetailRetryWithoutMultiplyingListeners` thất bại với `java.lang.AssertionError: expected:<2> but was:<3>`.
   - **Nguyên nhân:** Trong `ObserveActiveGuestCartUseCase.observeCartStateVerifiedOnStart()`, hàm cũ dùng `retryTrigger.flatMapLatest { flow { ... taggedCartState.collect ... } }`. Khi `retry()` kích hoạt trên đa luồng Room/Compose, hai collector (`init` và `cartBadgeCount`) tạm hủy collector cũ trước khi khởi tạo collector mới làm bộ đếm `activeCollectors` của `ResettingOnUnsubscribeStateFlow` rơi `2 -> 0 -> 1`, kích hoạt thêm một lượt đăng ký `observeActiveGuestOwner()` thừa (`1 -> 2 -> 3`).
   - **Khắc phục:** Chuyển `observeCartStateVerifiedOnStart()` sang `channelFlow` giữ một `bridgeJob` duy nhất gắn liên tục với `taggedCartState` xuyên suốt `retryTrigger.collectLatest`, loại bỏ hoàn toàn nhịp `activeCollectors == 0` khi retry. Sau khi sửa & format lại, test đạt `expected:<2> == actual:<2>` trên cả JVM, `Pixel_7a` API 35 và `Pixel_8_Pro` API 36.

2. **Sự cố mất kết nối tạm thời với ADB daemon tại lượt `run_05` trên `Pixel_8_Pro` API 36 (`tests=0`):**
   - **XML trung gian:** [intermediate/api36_p302_adb_hiccup/](xml/intermediate/api36_p302_adb_hiccup/) (chứa đủ `run_01.xml` .. `run_10.xml`, trong đó `run_05.xml` có `suites=0 tests=0` do `adb.exe: cannot connect to daemon at tcp:5037 (10060)`).
   - **Xử lý minh bạch:** Không tính `run_05` (`tests=0`) là PASS; lưu riêng toàn bộ batch trung gian này và chạy lại trọn vẹn một batch mới 10/10 lượt độc lập trên `Pixel_8_Pro` API 36 sạch (`final_api36/p302/run_01..10.xml`: 10/10 lượt đều `EXIT=0 suites=1 tests=1 fail=0 err=0 skip=0`, timestamp riêng biệt `08:57:06` .. `08:58:57`).

---

## 4. Kết quả kiểm chứng CUỐI CÙNG sau lần format cuối (`ktfmt 0.54`)

### 4.1. Build, JVM, Lint, Release & Android CLI

| Hạng mục | Lệnh thực tế | Exit | Kết quả | Bằng chứng |
|---|---|---|---|---|
| Format check | `java -jar ktfmt-0.54.jar --kotlinlang-style --dry-run --set-exit-if-changed <5 files>` | `0` | 5/5 file đạt chuẩn | `KTFMT_ALL5_DRYRUN_EXIT=0` |
| Build + JVM + Lint | `.\gradlew.bat --max-workers=2 :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue` | `0` | Debug & Release OK; **JVM 116/116 PASS** (`0` fail/err/skip; `+3` vs 4.1.3); **Lint 0 lỗi / 36 cảnh báo** | [xml/final_jvm/jvm_official/](xml/final_jvm/jvm_official/) |
| APK Release & R8 | `android analyze --analysis=basic,optimization app\build\outputs\apk\release\app-release-unsigned.apk` | `0` | `12,625,083` bytes; `mapping.txt` `37,090,567` bytes; DEX `6.58 MB`; heuristic obfuscation `66.46%`; `0` forbidden manifest/cleartext hits | Release build output |
| Clean AndroidTest APK | `.\gradlew.bat --max-workers=2 :app:assembleDebugAndroidTest` (không init-script) | `0` | APK test sạch không dính probe ngoài repo | `CLEAN_ANDROIDTEST_APK_EXIT=0` |
| CodeGraph Sync & Cycles | `codegraph sync "C:/BACKUP/IdeaProjects/UILoveFoodApp"` & `codegraph cycles "C:/BACKUP/IdeaProjects/UILoveFoodApp"` | `0` / `0` | Synced 39 files, `0` circular imports | `CODEGRAPH_SYNC_EXIT=0`, `CODEGRAPH_CYCLES_EXIT=0` |

### 4.2. Firebase / Node Suite cô lập (Port `9120` tách biệt, không chạm production)

| Bộ kiểm thử | Lệnh | Exit | Kết quả |
|---|---|---|---|
| Seed validator | `node scripts/firebase/validate-seed.mjs --self-test` | `0` | **23/23 PASS** |
| Emulator acceptance | `node scripts/firebase/verify-emulator-acceptance.mjs --port 9120` | `0` | **18/18 PASS** |
| Node test suite (Lượt 1 & Lượt 2) | `node --test scripts/firebase/tests/*.test.mjs` (trên `127.0.0.1:9120`) | `0` / `0` | **57/57 PASS × 2** (`PORTS_9120_LEFT=0`) |
| Review findings harness | `node scripts/firebase/verify-review-findings.mjs` (`dbPort=55848` riêng) | `0` | **8/8 PASS** |

### 4.3. Codex External Probes sau khi sửa (KHÔNG gộp vào số test chính thức)

| Probe | Môi trường | Exit | Kết quả | Giải thích kỹ thuật | XML |
|---|---|---|---|---|---|
| `CodexGuest413` | JVM | `1` | **1/2 PASS** (`editWhileOwnerPendingThenOwnerSwitches` **PASS**; `firstDetailObservationFailsThenOwnerSwitches` FAIL tại precondition `check(vm.cartBadgeCount.value == 2)` L121) | Kiến trúc mới hợp nhất 1 nguồn sự thật qua `ObserveActiveGuestCartUseCase`, xóa listener thứ 2 âm thầm trong Detail. Vì chỉ còn 1 lần đăng ký `observeActiveGuestOwner()`, lỗi trên subscription #1 đưa cả Detail và badge về `ReadError` (`badge=0`, 0 rò rỉ) thay vì giữ badge=2 từ listener thứ 2. Test cố định `task414_failedFirstOwnerObservation_*` kiểm chứng đủ đường từ chối lẫn đường phục hồi sau Retry. | [CodexGuest413.xml](xml/final_jvm/codex_jvm/CodexGuest413_TEST-com.example.foodapp.feature.cart.CodexGuest413.xml) |
| `CodexGuest412` | JVM | `0` | **4/4 PASS** | Toàn bộ 4 test đạt (bao gồm ca thay thế cho `CodexGuest411Extra`). | [CodexGuest412.xml](xml/final_jvm/codex_jvm/CodexGuest412_TEST-com.example.foodapp.feature.cart.CodexGuest412.xml) |
| `CodexGuest41` | JVM | `0` | **3/3 PASS** | Toàn bộ 3 test đạt. | [CodexGuest41.xml](xml/final_jvm/codex_jvm/CodexGuest41_TEST-com.example.foodapp.feature.cart.CodexGuest41.xml) |
| `CodexGuest411Extra` | JVM | `1` | **3/4 PASS** (`guestAppearsWhileQueuedForFirstOwner` FAIL tại precondition `check` hook cũ `getOrCreateActiveGuestOwner`) | Đã thay bằng atomic `addItemToNewFirstGuestIfNone` từ Task 4.1.2 (kiểm chứng PASS trong `CodexGuest412`). | [CodexGuest411Extra.xml](xml/final_jvm/codex_jvm/CodexGuest411Extra_TEST-com.example.foodapp.feature.cart.CodexGuest411Extra.xml) |
| `CodexRoom413` | `Pixel_7a` API 35 & `Pixel_8_Pro` API 36 | `1` / `1` | **0/2 mỗi máy** (cả 2 timeout tại precondition `waitUntil { cartBadgeCount == 2 }` L244 trước bước nhập ghi chú) | Cùng lý do đơn-listener: chặn/ném lỗi ở subscription #1 chính là nguồn duy nhất của `ObserveActiveGuestCartUseCase`, nên badge giữ an toàn ở `0` (không bao giờ hiển thị badge=2 giả tạo của phiên chưa xác minh). Cả 2 kịch bản được kiểm chứng trực tiếp bằng Compose + Room SQLite thật trong `CartScreenAndNavigationComposeTest` (`task414_*`: **2/2 PASS** trên cả API 35 & API 36). | [API 35](xml/final_api35/codex/CodexRoom413.xml) / [API 36](xml/final_api36/codex/CodexRoom413.xml) |
| `CodexRoom412` | API 35 & API 36 | `0` / `0` | **2/2 PASS** mỗi máy | Xác nhận tương thích hoàn toàn. | [API 35](xml/final_api35/codex/CodexRoom412.xml) / [API 36](xml/final_api36/codex/CodexRoom412.xml) |
| `CodexPreVerify412` | API 35 & API 36 | `0` / `0` | **2/2 PASS** mỗi máy | Xác nhận tương thích hoàn toàn. | [API 35](xml/final_api35/codex/CodexPreVerify412.xml) / [API 36](xml/final_api36/codex/CodexPreVerify412.xml) |
| `Review411Stress` | API 35 & API 36 | `0` / `0` | **1/1 PASS** mỗi máy (30/30 cập nhật giá) | Không bỏ sót cập nhật giá. | [API 35](xml/final_api35/codex/Review411Stress.xml) / [API 36](xml/final_api36/codex/Review411Stress.xml) |

### 4.4. Bộ Instrumented chính thức, Lặp P3-02 & E2E thực tế trên 2 AVD

| Hạng mục | `Pixel_7a` (API 35) | `Pixel_8_Pro` (API 36) |
|---|---|---|
| Full Instrumented Suite (`--rerun`) | `exit=0`, **49/49 PASS** (`6` suites, `0` fail/err/skip, `+2` vs 4.1.3) ([full_api35.xml](xml/final_api35/full/full_api35.xml)) | `exit=0`, **49/49 PASS** (`6` suites, `0` fail/err/skip, `+2` vs 4.1.3) ([full_api36.xml](xml/final_api36/full/full_api36.xml)) |
| P3-02 Repeat (`task412_p202`, `--rerun`) | **5/5 PASS** (`08:51:15`..`08:52:03`, mỗi XML `tests=1 fail=0`) ([final_api35/p302/](xml/final_api35/p302/)) | **10/10 PASS** liên tục (`08:57:06`..`08:58:57`, mỗi XML `tests=1 fail=0`) ([final_api36/p302/](xml/final_api36/p302/)) |
| Live E2E (RTDB Emulator + Room + UI) | `exit=0`, **PASS** — 7 PNG ([screenshots/Pixel_7a/](screenshots/Pixel_7a/)) đã mở xem trực tiếp | `exit=0`, **PASS** — 7 PNG ([screenshots/Pixel_8_Pro/](screenshots/Pixel_8_Pro/)) đã mở xem trực tiếp |
| TC18 (Process kill + Room persistence) | `PID 6301 -> '' -> 6952`; Room khớp 100% (`food_001`, `97000`, `qty=1`, `note="It cay"`) | `PID 7696 -> '' -> 8308`; Room khớp 100% (`food_001`, `97000`, `qty=1`, `note="It cay"`) |
| TC05 + TC28 (Cold start + HTTPS Coil) | `PID 7016`; `FoodAsyncImage`: `dataSource=NETWORK` & `DISK`, `https://www.gstatic.com` | `PID 8370`; `FoodAsyncImage`: `dataSource=NETWORK` & `MEMORY_CACHE`, `https://www.gstatic.com` |

---

## 5. Khôi phục môi trường & Dọn tài nguyên sau kiểm thử

- Khôi phục seed chính thức vào RTDB Emulator `demo-uilovefoodapp-default-rtdb` (`node scripts/firebase/import-seed-emulator.mjs`, `exit=0`, xác minh `9` danh mục / `64` món / `12` trường `StoreSettings`, 100% deep-equal).
- Khôi phục `font_scale=1.0`, hướng màn hình portrait trên cả 2 AVD trong script E2E trước khi tắt AVD.
- Dừng toàn bộ Emulator: `QEMU_LEFT=0`, `PORTS_LEFT=0` (các cổng `9000`, `4000`, `4400`, `9120` đều trống).
- Xóa các thư mục giải nén tạm trong `%TEMP%` và `database-debug.log` do phiên tạo; giữ nguyên 100% 4 file ZIP Codex gốc và working tree tới 4.1.3.
