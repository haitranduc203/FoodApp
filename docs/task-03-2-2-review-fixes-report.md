# Báo Cáo Task 3.2.2 — Sửa Cleanup Của Firebase Harness Và Cảnh Báo StoreSettings Khi Collector Đăng Ký Lại

- **Dự án:** `UILoveFoodApp` (`C:\BACKUP\IdeaProjects\UILoveFoodApp`)
- **Ngày hoàn thành:** 14/12/2026
- **Git HEAD:** `0fc547ff8dbd4750ad060224cbd7d36773a8521c` (không tạo commit, không push, không sửa đổi lịch sử Git)
- **Phạm vi:** Xử lý trọn vẹn 2 phát hiện từ vòng review độc lập Task 3.2.1 (`P2-01` và `P3-01`), bổ sung regression test tự động, format code đúng phạm vi, kiểm chứng lại toàn bộ bộ test Node/Firebase/JVM/Instrumented/Lint và kiểm thử trực tiếp trên hai AVD (`Pixel_7a` API 35 và `Pixel_8_Pro` API 36). Chưa triển khai Task 4.

---

## 1. Tóm Tắt Kết Quả Nghiệm Thu

| Mã phát hiện | Mức độ | Trạng thái | Tóm tắt bằng chứng sau format |
|---|---|---|---|
| **P2-01** | Medium (P2) | **PASS** | Ghép cặp `{ spawn, killProcessTree }` qua `DEFAULT_PROCESS_ADAPTER` + `resolveProcessAdapter()` fail-closed (`HARNESS_CLEANUP_CONFIG_ERROR`). Toàn bộ test giả dùng `createFakeProcessAdapter()` spy và chạy trong `withOsKillBoundaryGuard()` xác nhận **0 lần gọi lệnh dừng tiến trình OS thật** trên cả nhánh Windows (`taskkill`) và POSIX (`process.kill`), có tripwire tự phát hiện nếu nối lại cleanup thật (`P2-01-03`). Vòng đời Emulator thật với adapter mặc định (`P2-01-04` và `verify-review-findings.mjs`) chứng minh chỉ dừng đúng tiến trình sở hữu, giải phóng `tmpDir` và cổng `dbPort`/`hubPort`. |
| **P3-01** | Low (P3) | **PASS** | `toStoreSettingsUiState()` đọc động `lastKnownAcceptingOrdersProvider` tại mỗi lần subscribe và mỗi `DataStreamState.Error`, bỏ chụp tĩnh giá trị lúc tạo `HomeViewModel` / `FoodDetailViewModel`, giữ nguyên `SharingStarted.WhileSubscribed(5_000L)`. Đã xác minh trên cả 2 ViewModel (5 JVM tests mới), 1 Compose/navigation test thật chờ `> 5s` chạy PASS trên cả 2 AVD, và toàn bộ kịch bản 5 bước + trường hợp ngược + đưa xuống nền 8 giây giữ nguyên PID trên cả `Pixel_7a` (API 35) và `Pixel_8_Pro` (API 36). |

> **Lưu ý minh bạch về giới hạn môi trường kiểm chứng (xem Mục 9):**
> - Đường POSIX (`process.kill(pid, "SIGTERM")`) của `killProcessTree` được kiểm chứng trên host Windows thông qua `killProcessTree(pid, { platform: "linux" })` và `withOsKillBoundaryGuard()` (**PASS ở tầng unit/tripwire**, **NOT RUN** trên kernel Linux/macOS thật).
> - Khi ứng dụng ở nền vượt ngưỡng chính sách `APP_BACKGROUND` của Android 15/16 (khoảng > 8–10 giây tùy chu kỳ thiết bị), hệ điều hành tự hủy TCP socket nền tới `10.0.2.2:9000` và Firebase RTDB SDK `23.0.0` không tự mở lại socket trong cửa sổ timeout 10 giây; phần này đã được tách bạch rõ khỏi hành vi `WhileSubscribed(5_000L)` (xem Mục 5.4 và Mục 10).

---

## 2. Công Cụ, Android Skills Và CodeGraph Đã Sử Dụng

### 2.1. CodeGraph (tuân thủ `AGENTS.md`)

- Trước khi đọc và sửa mã nguồn, đã chạy CodeGraph với đường dẫn tuyệt đối `C:\BACKUP\IdeaProjects\UILoveFoodApp`:
  - `codegraph explore -p "C:\BACKUP\IdeaProjects\UILoveFoodApp" "startOwnedIsolatedEmulator killProcessTree spawnImpl harness-lifecycle harness-isolation verify-review-findings"` (`exit=0`) — xác định toàn bộ caller của `startOwnedIsolatedEmulator`, `killProcessTree` và `spawnImpl` gồm `scripts/firebase/harness-lifecycle.mjs`, `scripts/firebase/verify-review-findings.mjs` và `scripts/firebase/tests/harness-isolation.test.mjs`.
  - `codegraph explore -p "C:\BACKUP\IdeaProjects\UILoveFoodApp" "toStoreSettingsUiState lastKnownStoreSettings StoreSettingsUiState HomeViewModel FoodDetailViewModel FoodRepositoryImpl"` (`exit=0`) — xác định đầy đủ call graph giữa `FoodRepository.lastKnownStoreSettings`, `FoodRepositoryImpl`, `StoreSettingsUiState.kt`, `HomeViewModel`, `FoodDetailViewModel` và các test liên quan.
- Sau khi hoàn tất chỉnh sửa và format, đã đồng bộ lại chỉ mục và kiểm tra dependency vòng:
  - `codegraph sync -p "C:\BACKUP\IdeaProjects\UILoveFoodApp"` (`exit=0`)
  - `codegraph cycles -p "C:\BACKUP\IdeaProjects\UILoveFoodApp"` (`exit=0`, kết quả: `[OK] No circular imports found`).

### 2.2. Android CLI (`1.1.17123800`, launcher `1.0.16625370`)

| Lệnh thực tế | Exit code | Kết quả chính |
|---|---:|---|
| `android info` | 0 | Android CLI `1.1.17123800`, launcher `1.0.16625370`, SDK tại `C:\Users\hai.tran3\AppData\Local\Android\Sdk` |
| `android skills list` | 0 | Liệt kê danh sách Android skills đã cài, gồm `android-cli`, `testing-setup`, ... |
| `android skills find testing` | 0 | Tìm thấy `appfunctions`, `testing-setup` |
| `android skills find firebase` | 0 | `No skills found matching 'firebase'` (không có skill chuyên biệt cho Firebase Emulator/Node) |
| `android sdk list` | 0 | Xác nhận đầy đủ `platforms;android-35`, `platforms;android-36`, `build-tools`, `emulator`, `platform-tools` |
| `android emulator list` | 0 | 2 AVD sẵn sàng: `Pixel_7a` (API 35), `Pixel_8_Pro` (API 36) |
| `android emulator start --cold --headless Pixel_7a` | 0 | Khởi động sạch `Pixel_7a` thành `emulator-5554` (tránh kẹt animation QuickBoot) |
| `android emulator start --cold --headless Pixel_8_Pro` | 0 | Khởi động sạch `Pixel_8_Pro` thành `emulator-5556` (khôi phục `AndroidWifi` `NOT_METERED`) |
| `android layout --device=<serial> --flat --output=<json>` | 0 | Đọc cây giao diện Compose thực tế để xác minh văn bản/trạng thái từng bước |
| `android screen capture --device=<serial> --output=<png>` | 0 | Chụp 13 ảnh PNG lưu tại `docs/asset-review/task-03-2-2/` và mở xem trực tiếp từng ảnh |
| `android analyze --analysis=basic,optimization app\build\outputs\apk\debug\app-debug.apk` | 0 | Package `com.example.foodapp`, AGP `9.4.1`, DEX `40,017,996 bytes (38.16 MB)`, D8 enabled |
| `android analyze --analysis=basic,optimization app\build\outputs\apk\release\app-release-unsigned.apk` | 0 | Package `com.example.foodapp`, AGP `9.4.1`, DEX `6,350,460 bytes (6.06 MB)`, Heuristic Obfuscation `64.46%` |

### 2.3. Android Skills Đã Đọc Và Áp Dụng

1. **`android-cli`** (`C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md`):
   - Áp dụng đúng cú pháp lệnh `android info`, `android skills list/find`, `android sdk list`, `android emulator list`, `android emulator start --cold --headless`, `android layout --device=... --flat --output=...`, `android screen capture --device=... --output=...` và `android analyze`.
2. **`testing-setup`** (`C:\Users\hai.tran3\.gemini\config\skills\testing-setup\SKILL.md`):
   - Áp dụng cấu trúc tách lớp kiểm thử: kiểm thử đơn vị JVM với `kotlinx-coroutines-test` (`runTest`, `advanceTimeBy(5_001L)`, `UnconfinedTestDispatcher`) trên `FakeFoodRepository` và `MockK` cho `FoodRepositoryImpl`; kiểm thử Compose instrumented (`createAndroidComposeRule<ComponentActivity>()`) cho luồng điều hướng `HomeRoute` ↔ `FoodDetailRoute`.
3. **Firebase / Node.js testing:** Không có Android Skill chuyên biệt (`android skills find firebase` trả về không có kết quả); đã áp dụng tài liệu chính thức của Firebase Local Emulator Suite và Node.js built-in test runner (`node:test`, `node:module` `syncBuiltinESMExports`).

---

## 3. Mốc Git, Bảo Toàn Tài Nguyên Và Danh Sách File Thay Đổi Trong Task 3.2.2

### 3.1. Trạng thái working tree và file được bảo vệ

- **Git HEAD trước & sau Task 3.2.2:** `0fc547ff8dbd4750ad060224cbd7d36773a8521c`
- **Số mục `git status --short -uall`:** `165` mục ở mốc đầu phiên Task 3.2.2 → `179` mục sau khi hoàn tất (`+13` ảnh PNG trong `docs/asset-review/task-03-2-2/` và `+1` báo cáo này). Toàn bộ thay đổi từ Task 1, 2, 2.1, 3.1, 3.1.1, 3.1.2, 3.2 và 3.2.1 được bảo toàn nguyên vẹn.
- **Đối chiếu hash SHA-256 so với mốc đầu phiên (`baseline-3-2-2`) xác nhận đúng 9 file mã nguồn/test thay đổi, 0 file nguồn thêm mới, 0 file bị xóa, 0 file Java thay đổi.**
- **Các file nhạy cảm / ngoài phạm vi được giữ nguyên 100% (kiểm chứng SHA-256):**
  - `app/google-services.json`: `1949BE0E3FC0AF0559248FBEB4EC229ACA642627DE207A7018D66979EAD12C2C`
  - `firebase.json`: `477AD94730497B2135B2B04FF471351D7F6243058DE2A12B4527C59738E10266`
  - `database.rules.json`: `F43D1B5F42A8C89557D1CD45E94BB325C992B7FAA25FB2F2498C80118636A568`
  - `docs/seed/firebase-seed.json`: `259B43E8111E30C835EF65CB7C17CB65AA9B79C0525295016073B767FA8F12C3`
  - Backup Firebase production (`C:\BACKUP\FoodAppFirebaseBackups\foodapp-rtdb-backup-20261214-091357.json`): `9FDB17A6829332D2BF9F345E12796A40DAEB1076712299C2EE4E4B8C44864804`
- **Môi trường sau phiên:** Đã dừng sạch 2 AVD (`adb devices` trống), dừng sạch cả 2 RTDB Emulator cục bộ (cổng `9000`, `4000`, `4400`, `9110` đều `FREE`), xóa các file log tạm của Emulator (`database-debug.log`, `firebase-debug.log`, `ui-debug.log`).

### 3.2. Danh sách 9 file thay đổi (kèm hàm và dòng sau format)

| # | File | Phát hiện | Hàm / Thành phần chính & dòng sau format | Tóm tắt thay đổi |
|---|---|---|---|---|
| 1 | `scripts/firebase/harness-lifecycle.mjs` | P2-01 | `killProcessTree` (L97–113), `DEFAULT_PROCESS_ADAPTER` (L237–240), `resolveProcessAdapter` (L247–291), `startOwnedIsolatedEmulator` (L293–616), `cleanupAttempt` (L398–417) | Thêm adapter ghép cặp `{ spawn, killProcessTree }` và cơ chế fail-closed `HARNESS_CLEANUP_CONFIG_ERROR` nếu fake spawn thiếu fake cleanup; nhánh POSIX chỉ bỏ qua `ESRCH` (không nuốt lỗi OS-boundary); `cleanupAttempt` gọi `activeKillProcessTree(emuProc.pid, emuProc)`, luôn xóa `tmpDir` trong `finally` và không nuốt lỗi spy. |
| 2 | `scripts/firebase/tests/harness-isolation.test.mjs` | P2-01 | `createFakeProcessAdapter` (L39–53), `withOsKillBoundaryGuard` (L60–99), `isRealOsProcessRunning` (L101–117), `assertPortBindable` (L119–129), tests cũ bọc guard (L211–806), `P2-01-01` (L808–851), `P2-01-02` (L853–920), `P2-01-03` (L922–966), `P2-01-04` (L968–1007) | Chuyển toàn bộ test giả sang `createFakeProcessAdapter` spy + `withOsKillBoundaryGuard()`; kiểm tra đúng PID, đối tượng `proc`, số lần gọi dừng, dọn `tmpDir`; bổ sung 4 regression test mới gồm guard fail-closed, ngoại lệ giữa phiên/spy error, tripwire Windows+POSIX và vòng đời Emulator thật. |
| 3 | `app/src/main/java/com/example/foodapp/core/ui/StoreSettingsUiState.kt` | P3-01 | `toStoreSettingsUiState` (L32–67) | Thay tham số tĩnh `initialLastKnownAcceptingOrders: Boolean?` + `runningFold` bằng `lastKnownAcceptingOrdersProvider: (() -> Boolean?)? = null` đọc động trong `flow { ... }` tại mỗi lần subscribe và mỗi `DataStreamState.Error`. |
| 4 | `app/src/main/java/com/example/foodapp/feature/home/HomeViewModel.kt` | P3-01 | `storeSettingsState` (L25–32) | Truyền lambda `{ foodRepository.lastKnownStoreSettings?.isAcceptingOrders }` vào `toStoreSettingsUiState`, giữ nguyên `SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS)`. |
| 5 | `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt` | P3-01 | `storeSettingsState` (L56–63) | Truyền lambda `{ foodRepository.lastKnownStoreSettings?.isAcceptingOrders }` vào `toStoreSettingsUiState`, giữ nguyên `SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS)`. |
| 6 | `app/src/test/java/com/example/foodapp/data/repository/FoodRepositoryImplTest.kt` | P3-01 | `p301_storeSettingsRepository_stopsListenerAfter5sPreservesLastKnownPausedAndReattachesSingleListener` (L544–640) | Xác minh `FoodRepositoryImpl` gỡ đúng 1 `ValueEventListener` sau `> 5000ms`, giữ `lastKnownStoreSettings.isAcceptingOrders == false`, gắn đúng 1 listener mới khi đăng ký lại, cập nhật về `true` khi mở lại và `null` khi node thiếu. |
| 7 | `app/src/test/java/com/example/foodapp/feature/home/HomeViewModelTest.kt` | P3-01 | `p301_sameHomeViewModel_resubscribeAfter5sTimeout_reflectsPausedWarningFromStoppedAndPreExistingErrors` (L298–371), `p301_sameHomeViewModel_resubscribeAfter5sTimeout_clearsStalePausedWhenReopenedOrEmptiedWhileStopped` (L373–448) | Kiểm chứng trên **cùng 1 instance** `HomeViewModel` sau `advanceTimeBy(5_001L)` cho cả lỗi phát sinh khi vắng mặt, lỗi có sẵn trước khi dừng, và trường hợp ngược `false -> true -> error` / `Empty -> error`. |
| 8 | `app/src/test/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModelTest.kt` | P3-01 | `p301_sameFoodDetailViewModel_resubscribeAfter5sTimeout_preservesPausedWarningQuantityAndFood` (L403–490), `p301_sameFoodDetailViewModel_resubscribeAfter5sTimeout_clearsStalePausedWhenReopenedOrEmptied` (L492–568) | Kiểm chứng trên **cùng 1 instance** `FoodDetailViewModel` sau `advanceTimeBy(5_001L)`: bảo toàn cảnh báo tạm ngừng cũ, `food_001`, `quantity = 2`, cho chuẩn bị giỏ, retry độc lập, và xóa cảnh báo cũ khi mở lại/`Empty`. |
| 9 | `app/src/androidTest/java/com/example/foodapp/feature/ReviewFixesComposeTest.kt` | P3-01 | `p301_navigationBackToHomeAfterWhileSubscribedStop_preservesStalePausedAndClearsWhenReopened` (L593–705) | Kiểm thử Compose chuyển qua lại giữa `HomeRoute` và `FoodDetailRoute` trên cùng `HomeViewModel` với `Thread.sleep(5_300L)` (> 5s): kiểm chứng cả chiều `true -> false -> error` quay lại Home giữ cảnh báo tạm ngừng lẫn chiều ngược `false -> true -> error` quay lại Home không còn cảnh báo tạm ngừng cũ. |

> **Xác minh caller khác của `spawnImpl`:** Đã kiểm tra `scripts/firebase/verify-review-findings.mjs` — chỉ gọi `startOwnedIsolatedEmulator` với cấu hình mặc định (không truyền `spawnImpl`), nên không cần sửa file này.

---

## 4. Chi Tiết Sửa Lỗi P2-01 — Ngăn Test Giả Dừng Tiến Trình Thật

### 4.1. Nguyên nhân gốc và tái hiện an toàn trước khi sửa

- **Nguyên nhân gốc:** `startOwnedIsolatedEmulator()` trong `scripts/firebase/harness-lifecycle.mjs` cho phép test truyền `spawnImpl` giả (tạo `EventEmitter` với PID giả `55501`–`55604`), nhưng hàm `cleanupAttempt()` bên trong luôn gọi thẳng hàm `killProcessTree(emuProc.pid)` thật (`spawnSync("taskkill", ["/PID", ..., "/T", "/F"])` trên Windows hoặc `process.kill(pid, "SIGTERM")` trên POSIX).
- **Tái hiện an toàn trước sửa (0 lệnh dừng tiến trình thật được thực thi):** Chạy script tạm trong thư mục scratch chèn chặn `child_process.spawnSync` (kèm `syncBuiltinESMExports()`) và `process.kill` **trước** khi nạp `harness-lifecycle.mjs`, sau đó mô phỏng ca timeout với PID giả `55503`:
  - **Kết quả trước sửa:** `BEFORE_P2_01_BLOCKED_OS_KILLS=[{"boundary":"child_process.spawnSync","command":"taskkill","args":["/PID","55503","/T","/F"]}]` — xác nhận đúng lỗi reviewer báo cáo mà không hề gọi lệnh `taskkill` thật lên OS.

### 4.2. Giải pháp đã triển khai

1. **Ghép cặp `{ spawn, killProcessTree }` và fail-closed trước khi spawn (`harness-lifecycle.mjs` L237–291):**
   - Xuất `DEFAULT_PROCESS_ADAPTER = Object.freeze({ spawn: defaultSpawnEmulator, killProcessTree })`.
   - `resolveProcessAdapter()` ném `ImportError("HARNESS_CLEANUP_CONFIG_ERROR")` **trước khi gọi `spawn()` hay tạo `tmpDir`** nếu:
     - Truyền `spawnImpl` tùy chỉnh mà không truyền `killProcessTreeImpl` tùy chỉnh (hoặc ghép với `killProcessTree` thật).
     - Truyền `processAdapter` thiếu `spawn`/`killProcessTree` hoặc ghép `spawn` tùy chỉnh với `killProcessTree` thật.
2. **An toàn nhánh POSIX và không nuốt lỗi cleanup (`harness-lifecycle.mjs` L97–113, L398–417):**
   - Nhánh POSIX trong `killProcessTree` chỉ bỏ qua `err?.code === "ESRCH"` (tiến trình đã thoát), ném lại mọi lỗi khác (nhờ vậy `OS_KILL_BOUNDARY_VIOLATION` không bao giờ bị nuốt).
   - `cleanupAttempt()` gọi `await activeKillProcessTree(emuProc.pid, emuProc)`, luôn dọn `tmpDir` trong `finally`, chỉ chờ 350ms khi dùng `killProcessTree` thật, và ném lại `killError` nếu cleanup spy phát sinh lỗi.
3. **Bọc toàn bộ mock tests bằng spy + OS-boundary guard (`harness-isolation.test.mjs` L39–99, L211–966):**
   - Toàn bộ 7 test cũ (`A1-01..06`, `P3-03-01..04`) và 3 test mock mới (`P2-01-01..03`) đều dùng `createFakeProcessAdapter()` và chạy trong `withOsKillBoundaryGuard()`, kiểm tra chặt: `osKillAttempts.length === 0`, đúng `pid`, đúng đối tượng `proc`, đúng số lần gọi (`0` khi child đã exit, `1` khi child còn sống hoặc gọi `stop()` 2 lần), và `fs.existsSync(tmpDir) === false`.
4. **Kiểm chứng vòng đời Emulator thật (`P2-01-04`, L968–1007):**
   - Dùng `DEFAULT_PROCESS_ADAPTER` khởi động Firebase RTDB Emulator thật trên các cổng loopback động, xác nhận `ownerPid > 0`, `dbPid > 0`, `isRealOsProcessRunning(dbPid) === true`, `assertStillOwned()`, gọi `stop()` hai lần, xác nhận `isRealOsProcessRunning(dbPid) === false`, `fs.existsSync(tmpDir) === false`, cả `dbPort` và `hubPort` bind lại được ngay, và Emulator test ngoài (`FOODAPP_TEST_EMULATOR_URL`) không bị ảnh hưởng.

### 4.3. Bảng đối chiếu cleanup giả và cleanup thật

| Kịch bản kiểm thử | Loại tiến trình | Adapter sử dụng | Spy `killedCalls` | Số lần gọi OS kill thật (`taskkill` / `process.kill`) | Dọn `tmpDir` | Kết quả |
|---|---|---|---:|---:|---|---|
| `A1-01 & A1-02`: Startup lỗi / xung đột cổng (child đã exit) | Giả (`55501`) | `createFakeProcessAdapter` | 0 | **0** | Đã xóa | PASS |
| `A1-03`: Mất quyền sở hữu Hub PID | Giả (`55502`) | `createFakeProcessAdapter` | 1 (`55502`) | **0** | Đã xóa | PASS |
| `A1-04`: Startup timeout | Giả (`55503`) | `createFakeProcessAdapter` | 1 (`55503`) | **0** | Đã xóa | PASS |
| `A1-05 & A1-06`: Child tự exit giữa phiên & retry port race | Giả (`55504`, `55511`, `55512`) | `createFakeProcessAdapter` | 0 | **0** | Đã xóa | PASS |
| `P3-03-01`: Mất quyền sở hữu sau startup + gọi `stop()` 2 lần | Giả (`55601`) | `createFakeProcessAdapter` | 1 (`55601`, idempotent) | **0** | Đã xóa | PASS |
| `P3-03-02`: Đổi DB PID trước `PUT /` | Giả (`55602`) | `createFakeProcessAdapter` | 1 (`55602`) | **0** | Đã xóa | PASS |
| `P3-03-03`: Mất ancestry trước `PUT /.settings/rules` | Giả (`55603`) | `createFakeProcessAdapter` | 1 (`55603`) | **0** | Đã xóa | PASS |
| `P3-03-04`: Hub ngắt / mất database entry (2 chế độ) | Giả (`55604` × 2) | `createFakeProcessAdapter` | 1/chế độ (`55604`) | **0** | Đã xóa | PASS |
| `P2-01-01`: Fake spawn thiếu fake cleanup (4 cấu hình sai) | Không spawn (`spawnCount=0`) | Guard fail-closed | 0 | **0** | Không tạo | PASS |
| `P2-01-02`: Ngoại lệ giữa phiên + double `stop()` + spy throw error | Giả (`55702`, `55703`) | Fake spy / throwing spy | 1 (`55702`); throw lỗi (`55703`, không nuốt) | **0** | Đã xóa cả 2 | PASS |
| `P2-01-03`: Tripwire Windows + POSIX & mock timeout | Giả (`55801`–`55805`) | Tripwire + fake adapter | Tripwire bắt 2/2 (`taskkill` + `process.kill`); mock gọi spy 1 (`55805`) | **0** (chặn 100% tại boundary) | Đã xóa | PASS |
| `P2-01-04`: Vòng đời Firebase RTDB Emulator thật | Thật (động, owned `dbPid`) | `DEFAULT_PROCESS_ADAPTER` | N/A (cleanup thật) | Dừng duy nhất process tree sở hữu (`dbPid` thoát sạch, cổng bind lại được, Emulator ngoài còn sống) | Đã xóa | PASS |
| `verify-review-findings.mjs` (8/8 checks) | Thật (`dbPort=59004`, `hubPort=59005`, `dbPid=18248`) | `DEFAULT_PROCESS_ADAPTER` | N/A (cleanup thật) | Dừng duy nhất process tree sở hữu | Đã xóa | PASS |

---

## 5. Chi Tiết Sửa Lỗi P3-01 — Giữ Cảnh Báo Tạm Ngừng Khi Collector Đăng Ký Lại

### 5.1. Nguyên nhân gốc và tái hiện trước khi sửa

- **Nguyên nhân gốc:** `HomeViewModel` và `FoodDetailViewModel` gọi `toStoreSettingsUiState(initialLastKnownAcceptingOrders = foodRepository.lastKnownStoreSettings?.isAcceptingOrders)` — biểu thức tham số mặc định/đối số được **đánh giá đúng một lần lúc khởi tạo ViewModel**. Bên trong `toStoreSettingsUiState`, toán tử `runningFold(initial = ...)` khởi tạo lại accumulator bằng chính giá trị chụp tĩnh đó mỗi khi `SharingStarted.WhileSubscribed(5_000L)` dừng upstream (> 5 giây) rồi đăng ký lại.
  - Ví dụ: Mở Home khi quán mở (`true`) → vào Detail hơn 5 giây (`HomeViewModel` ngừng collect) → quán tạm ngừng (`false`) → cấu hình lỗi (`shippingFeeVnd = "oops"`) → Back hai lần về Home → `HomeViewModel` khởi chạy lại `runningFold` với giá trị chụp tĩnh ban đầu `true`, trả về `StoreSettingsUiState.Error(lastKnownAcceptingOrders = true)` nên mất cảnh báo `"Trạng thái trước đó: Quán tạm ngừng nhận đơn (có thể đã cũ)"`.
- **Tái hiện trước sửa (JVM coroutine test tạm trên code gốc, đã xóa sau khi ghi nhận):**
  - `BEFORE_P3_01: repo.lastKnownStoreSettings.isAcceptingOrders=false, homeError.lastKnownAcceptingOrders=true` — tái hiện chính xác 100% lỗi mất cảnh báo tạm ngừng sau khi `HomeViewModel` dừng collect `> 5000ms` và đăng ký lại.

### 5.2. Giải pháp đã triển khai

- `StoreSettingsUiState.kt` (L32–67): Đổi `toStoreSettingsUiState` sang nhận hàm cung cấp động `lastKnownAcceptingOrdersProvider: (() -> Boolean?)? = null`, đọc `lastKnownAcceptingOrdersProvider?.invoke()` trong `flow { ... }` mỗi lần collector mới đăng ký và tại mỗi nhánh `DataStreamState.Error`.
- `HomeViewModel.kt` (L25–32) và `FoodDetailViewModel.kt` (L56–63): Truyền `{ foodRepository.lastKnownStoreSettings?.isAcceptingOrders }` và **giữ nguyên hoàn toàn** `SharingStarted.WhileSubscribed(5_000L)` (không chuyển sang `Eagerly` hay `Lazily`).
- Chính sách nghiệp vụ được giữ nguyên đầy đủ:
  - Khi lỗi và trạng thái tốt gần nhất là `false` → hiển thị cảnh báo `"Trạng thái trước đó: Quán tạm ngừng nhận đơn (có thể đã cũ)"`, thông báo `"Không thể tải cấu hình cửa hàng"` và nút `"Thử lại"`.
  - Khi quán mở lại (`true`) hoặc node thiếu hợp lệ (`Empty` → `lastKnownStoreSettings = null`) rồi lỗi → không hiển thị cảnh báo tạm ngừng cũ, cũng không suy diễn `"Đang nhận đơn"` hay phí giao chưa xác minh.
  - Nhấn `"Thử lại"` chỉ gọi `retryStoreSettings()`, không tự retry khi recompose, không nhân đôi listener, không reset món/số lượng/back stack, và giữ chính sách cho khách chuẩn bị giỏ khi quán tạm đóng.

### 5.3. Bằng chứng nguồn đếm retry và listener (tách rõ mock vs SDK thật vs UI)

| Hạng mục kiểm chứng | Nguồn bằng chứng | Loại kiểm chứng | Kết quả |
|---|---|---|---|
| Gỡ đúng 1 `ValueEventListener` sau `> 5000ms`, giữ `lastKnownStoreSettings=false`, gắn đúng 1 listener mới khi resubscribe (không nhân đôi) | `FoodRepositoryImplTest.p301_storeSettingsRepository_stopsListenerAfter5sPreservesLastKnownPausedAndReattachesSingleListener` (L544–640) — đếm trực tiếp `addValueEventListener` / `removeEventListener` trên `MockK` `DatabaseReference` | Mock JVM unit test | PASS (`registered: 1 -> 2`, `removed: 0 -> 1 -> 2`, `assertSame` từng instance) |
| Cùng 1 instance `HomeViewModel` & `FoodDetailViewModel` dừng collect `> 5000ms` (cả lỗi phát sinh khi vắng mặt, lỗi có sẵn trước khi dừng, và chiều ngược `false -> true -> error` / `Empty -> error`) + retry độc lập | `HomeViewModelTest` (L298–448), `FoodDetailViewModelTest` (L403–568) — đếm `storeSettingsRetryCount == 1`, `categoriesRetryCount == 0`, `foodsRetryCount == 0` trên `FakeFoodRepository` | Fake JVM unit test | PASS (4 tests mới, 100% PASS) |
| Chuyển màn hình `HomeRoute` ↔ `FoodDetailRoute` thật trên cùng `HomeViewModel` với thời gian thực `Thread.sleep(5_300L)` (> 5s) + retry độc lập | `ReviewFixesComposeTest.p301_navigationBackToHomeAfterWhileSubscribedStop_preservesStalePausedAndClearsWhenReopened` (L593–705) — đếm `AtomicInteger` trên `FakeComposeFoodRepository` | Instrumented Compose UI test (chạy trên cả `Pixel_7a` & `Pixel_8_Pro`) | PASS trên cả 2 AVD (`storeSettingsRetries=1`, `categoriesRetries=0`, `foodsRetries=0`) |
| Toàn bộ 5 bước `P3-01` + chiều ngược + đưa xuống nền 8 giây giữ nguyên PID + các ca hồi quy kết nối RTDB Emulator thật (`127.0.0.1:9000`) | Script thực thi thực tế `run-live-avd-checks-322.mjs` + `android layout` + `android screen capture` + `adb logcat` + `/proc/net/tcp6` | Firebase RTDB SDK thật + Emulator thật + UI thật trên cả 2 AVD | PASS 100% trên cả 2 AVD (xem Mục 5.4 & 5.5) |

### 5.4. Trạng thái UI từng bước trên cả `Pixel_7a` (API 35) và `Pixel_8_Pro` (API 36)

Tất cả các bước dưới đây được kiểm chứng trực tiếp bằng `android layout` và `android screen capture` trên cả hai thiết bị nối với Firebase RTDB Emulator (`http://127.0.0.1:9000`, namespace `demo-uilovefoodapp-default-rtdb`), `logcat` ghi nhận `ClassMapper=0`, `FATAL_EXCEPTION=0`, `foodapp-6ac14=0` trên cả hai AVD.

| Bước | Hành động & Trạng thái RTDB | Kết quả UI thực tế trên `Pixel_7a` (API 35) | Kết quả UI thực tế trên `Pixel_8_Pro` (API 36) | Ảnh chụp đã mở xem trực tiếp |
|---|---|---|---|---|
| **Bước 1** | Mở Home (`isAcceptingOrders=true`, `15000`), vào `Pizza` → `Pizza phô mai Margherita`, tăng SL `1 → 2`, giữ foreground **6.5s** (> 5s để Home ngừng collect) | Home hiện `"Đang nhận đơn • 08:00 - 22:00"`, Detail hiện `qty=2`, `"Miễn phí giao hàng cho đơn từ 150.000 ₫"` | Tương tự (`qty=2`, hiện banner freeship) | — |
| **Bước 2a** | Đặt `isAcceptingOrders=false` | Detail hiện `"Cửa hàng đang tạm ngừng nhận đơn mới."`, `qty=2`, `178.000 ₫`, nút `"Thêm vào giỏ"` | Tương tự | [01-pixel7a-p301-detail-paused.png](asset-review/task-03-2-2/01-pixel7a-p301-detail-paused.png) |
| **Bước 2b** | Đặt `shippingFeeVnd="oops"` | Detail hiện `"Trạng thái trước đó: Quán tạm ngừng nhận đơn (có thể đã cũ)"`, `"Không thể tải cấu hình cửa hàng"`, `"Thử lại"`, `qty=2`, ẩn ngưỡng freeship | Tương tự | [02-pixel7a-p301-detail-stale-paused-error.png](asset-review/task-03-2-2/02-pixel7a-p301-detail-stale-paused-error.png), [03-pixel8pro-p301-detail-stale-paused-error.png](asset-review/task-03-2-2/03-pixel8pro-p301-detail-stale-paused-error.png) |
| **Bước 3** | Nhấn Back 2 lần về Home khi `shippingFeeVnd="oops"` vẫn đang lỗi + bấm `"Thử lại"` | Home giữ **đủ** `"Trạng thái trước đó: Quán tạm ngừng nhận đơn (có thể đã cũ)"`, `"Không thể tải cấu hình cửa hàng"`, `"Thử lại"`, 9 danh mục + món nổi bật; không hiện `"Đang nhận đơn"` / `"15.000 ₫"` | Tương tự (đầy đủ cảnh báo tạm ngừng cũ, lỗi, Thử lại và thực đơn) | [04-pixel7a-p301-home-back-stale-paused.png](asset-review/task-03-2-2/04-pixel7a-p301-home-back-stale-paused.png), [05-pixel8pro-p301-home-back-stale-paused.png](asset-review/task-03-2-2/05-pixel8pro-p301-home-back-stale-paused.png) |
| **Bước 5a** | Khôi phục `shippingFeeVnd=15000` (vẫn `false`), rồi `isAcceptingOrders=true` | Home tự hồi phục live → `"Quán tạm ngừng nhận đơn"` → `"Đang nhận đơn • 08:00 - 22:00"` & `"Phí giao 15.000 ₫ • Miễn phí từ 150.000 ₫"` | Tương tự | — |
| **Bước 5b (Ngược)** | Home thấy `false` → vào Detail chờ **6.5s** (Home ngừng collect) → mở lại `true` → đặt `"oops"` → Back về Home | Home hiện `"Không thể tải cấu hình cửa hàng"` + `"Thử lại"`, **KHÔNG** còn banner vàng tạm ngừng cũ, không suy diễn mở/phí | Tương tự | [06-pixel7a-p301-home-reverse-cleared-paused.png](asset-review/task-03-2-2/06-pixel7a-p301-home-reverse-cleared-paused.png), [07-pixel8pro-p301-home-reverse-cleared-paused.png](asset-review/task-03-2-2/07-pixel8pro-p301-home-reverse-cleared-paused.png) |
| **Bước 4a (Nền 8s — Home)** | Home đang lỗi sau `false` → `KEYCODE_HOME` chờ **8.0s** → mở lại qua Recents đồng bộ | **PID `5938 → 5938`** (giữ nguyên); giữ cảnh báo tạm ngừng cũ, lỗi cấu hình, `"Thử lại"`, toàn bộ 9 danh mục & món nổi bật (socket `:2328` `true → false` sau khi `APP_BACKGROUND` kích hoạt) | **PID `8917 → 8917`** (giữ nguyên); giữ đầy đủ cảnh báo tạm ngừng cũ, lỗi, `"Thử lại"` và menu (socket `:2328` `true → false`) | [08-pixel7a-p301-home-bg8s-same-pid.png](asset-review/task-03-2-2/08-pixel7a-p301-home-bg8s-same-pid.png), [09-pixel8pro-p301-home-bg8s-same-pid.png](asset-review/task-03-2-2/09-pixel8pro-p301-home-bg8s-same-pid.png) |
| **Bước 4b (Nền 8s — Detail)** | Detail Margherita (`qty=2`) đang lỗi sau `false` → `KEYCODE_HOME` chờ **8.0s** → mở lại qua Recents đồng bộ | **PID `6246 → 6246`** (giữ nguyên, **socket `:2328` `true → true` vẫn sống!**); giữ nguyên món, `qty=2`, `178.000 ₫`, cảnh báo tạm ngừng cũ, lỗi, `"Thử lại"`, `"Thêm vào giỏ"` | **PID `9290 → 9290`** (giữ nguyên, socket `:2328` `true → false`); giữ nguyên món, `qty=2`, `178.000 ₫`, cảnh báo tạm ngừng cũ, lỗi, `"Thử lại"`, `"Thêm vào giỏ"` | [10-pixel7a-p301-detail-bg8s-same-pid.png](asset-review/task-03-2-2/10-pixel7a-p301-detail-bg8s-same-pid.png), [11-pixel8pro-p301-detail-bg8s-same-pid.png](asset-review/task-03-2-2/11-pixel8pro-p301-detail-bg8s-same-pid.png) |

#### Ghi nhận minh bạch các lần chạy thất bại trước đó do môi trường / mạng AVD và cách khắc phục

1. **Lần chạy đầu tiên:** `connectedDebugAndroidTest` tự gỡ `com.example.foodapp` sau khi hoàn tất; thêm vào đó `Pixel_7a` khởi động từ QuickBoot snapshot cũ bị kẹt animation leash của SystemUI (`Surface: shown=false`). **Khắc phục:** cài lại `app-debug.apk` sau format lên cả 2 AVD và khởi động lại `Pixel_7a` bằng `android emulator start --cold --headless Pixel_7a`.
2. **Lần chạy thứ 2–3 (lỗi mạng nền trên Android 16 / `Pixel_8_Pro`):** QuickBoot snapshot của `Pixel_8_Pro` mất kết nối ảo `AndroidWifi` (chỉ còn `MOBILE[NR]` metered), đồng thời script cũ gọi `resumeFromRecents` tuần tự từng máy khiến `Pixel_8_Pro` nằm nền tổng cộng `8.5s + 5.3s + 1.8s = 15.6s`. Ở mốc đó, chính sách `NetworkPolicyManager` (`blocked=APP_BACKGROUND, effective=APP_BACKGROUND`) của Android 16 hủy TCP socket nền tới `10.0.2.2:9000`, dẫn tới timeout 10 giây ở cả `/Category`, `/Foods`, `/StoreSettings` (dù cảnh báo tạm ngừng cũ vẫn không bị mất). **Khắc phục & tách bạch:** cold-boot `Pixel_8_Pro` (`--cold --headless`) khôi phục `AndroidWifi`, đồng bộ thao tác mở Recents song song ở đúng mốc 8.0s, tách bước kiểm tra hồi phục live foreground (`5a`, `5b`) khỏi bước nền 8 giây (`4a`, `4b`), và ghi log rõ trạng thái socket TCP `:2328` trước/sau ở từng bước. Lần chạy cuối đạt **PASS 100%** trên cả hai AVD.

### 5.5. Kiểm tra hồi quy trực tiếp (Mục 4 yêu cầu)

| Ca hồi quy | Thiết bị | Kết quả quan sát thực tế | Ảnh chụp |
|---|---|---|---|
| **Giá lẻ `81234.75` bị chặn, giỏ không đổi, khôi phục `89000`** | `Pixel_7a` & `Pixel_8_Pro` | Khi đổi `/Foods/food_001/priceVnd = 81234.75`, cả hai AVD chuyển ngay sang `"Món ăn hiện không còn phục vụ hoặc đã bị ẩn."`, không hiển thị `"81.234 ₫"`, ẩn `"Thêm vào giỏ"`, `CartList_v2` trong `SharedPreferences` không thay đổi. Khôi phục `89000` tự hồi phục `"89.000 ₫"` + `"Thêm vào giỏ"`. **PASS** | [12-pixel7a-reg-fractional-price-blocked.png](asset-review/task-03-2-2/12-pixel7a-reg-fractional-price-blocked.png) |
| **Node scalar (`"invalid schema"`) khác node thiếu (`null`)** | `Pixel_7a` & `Pixel_8_Pro` | `/Foods = "invalid schema"` → hiện `"Không thể tải danh sách món ăn"` + `"Thử lại"` (không hiện Empty); xóa `/Foods` (`null`) → hiện `"Hiện chưa có món nổi bật"` (không hiện Error); xóa `/StoreSettings` (`null`) sau `false` → xóa cảnh báo tạm ngừng cũ, không hiện Error. **PASS** | — |
| **TC28 đồng bộ realtime** | `Pixel_7a` & `Pixel_8_Pro` | Trên `food_010` (`Burger bò cay ớt Jalapeño`): đổi giá `75000` + ảnh HTTPS → hiển thị `"75.000 ₫"`; `isAvailable=false` → `"Hết hàng"` + `"Tạm hết hàng"`; `isActive=false` → `"Món ăn hiện không còn phục vụ hoặc đã bị ẩn."`; khôi phục seed → `"65.000 ₫"`. **PASS** | — |
| **TC18 Process Death (`HOME → am kill → Recents`)** | `Pixel_7a` | Mở `Pizza → Pizza đại tiệc thịt nướng` (`food_006`), tăng SL lên `3` (`477.000 ₫`), `PID_BEFORE = 6608` → `HOME` → `am kill` (`PID_AFTER_AM_KILL = ""`) → mở lại qua Recents → **`PID_AFTER_RECENTS = 6743`** (PID mới hoàn toàn); khôi phục nguyên `food_006`, SL `3`, `477.000 ₫`; Back #1 về ItemList `Pizza`, Back #2 về Home (`Món nổi bật`). **PASS** | [13-pixel7a-reg-tc18-restored-after-kill.png](asset-review/task-03-2-2/13-pixel7a-reg-tc18-restored-after-kill.png) |
| **Khôi phục seed trong `finally` & kiểm tra logcat** | Cả 2 AVD & Emulator `:9000` | `import-seed-emulator.mjs` khôi phục 100% `deepEqualNormalized` với `docs/seed/firebase-seed.json`; `logcat` cả 2 AVD: `ClassMapper=0`, `FATAL_EXCEPTION=0`, `prodHits(foodapp-6ac14)=0`. **PASS** | — |

---

## 6. Kết Quả Format Code (Đúng Phạm Vi Thay Đổi)

Không thêm plugin Gradle chỉ để format; toàn bộ 9 file thay đổi đã được format và kiểm tra lại bằng dry-run/check trước khi chạy bộ kiểm thử cuối:

| Công cụ | Cấu hình | Phạm vi file | Lệnh kiểm tra | Exit code |
|---|---|---|---|---:|
| **ktfmt 0.54** (`momentbox-ktfmt-0.54.jar`) | `--kotlinlang-style` | 7 file `.kt` đã sửa (3 main, 3 test, 1 androidTest) | `java -jar ... --kotlinlang-style --dry-run --set-exit-if-changed <7 files>` | **0** |
| **Prettier 3.6.2** | `--print-width 110 --trailing-comma es5` | 2 file `.mjs` đã sửa (`harness-lifecycle.mjs`, `harness-isolation.test.mjs`) | `node ...prettier.cjs --print-width 110 --trailing-comma es5 --check <2 files>` | **0** |
| **google-java-format** | AOSP | 0 file `.java` thay đổi | Không áp dụng (`0` file Java sửa) | N/A |
| **Git whitespace check** | Mặc định | Toàn bộ working tree | `git diff --check` | **0** |

---

## 7. Kết Quả Kiểm Thử Cuối (Sau Format) Và Đối Chiếu Baseline

> Hai Firebase RTDB Emulator được tách biệt hoàn toàn: instance test Node chạy trên cổng riêng `9110` (`http://127.0.0.1:9110`) và đã tắt sau khi xong bộ test Node; instance Android đã seed chạy riêng trên cổng `9000` (`http://127.0.0.1:9000`).

| Lệnh thực tế (chạy sau format) | Exit code | Baseline (Task 3.2.1) | Kết quả thực tế (Task 3.2.2) | Chênh lệch & ghi chú |
|---|---:|---|---|---|
| `node scripts/firebase/validate-seed.mjs --self-test` | **0** | 23/23 | **23/23 PASS** | +0 (giữ nguyên toàn bộ) |
| `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9110` | **0** | 18/18 | **18/18 PASS** | +0 (chạy trên namespace test cô lập) |
| `node --test scripts/firebase/tests/*.test.mjs` (Lượt 1, `FOODAPP_TEST_EMULATOR_URL=http://127.0.0.1:9110`) | **0** | 40/40 | **44/44 PASS** | **+4** (`P2-01-01`..`P2-01-04`, 0 OS kills ở mock) |
| `node --test scripts/firebase/tests/*.test.mjs` (Lượt 2, lặp liên tiếp) | **0** | 40/40 | **44/44 PASS** | **+4** (ổn định lặp lại 100%) |
| `node scripts/firebase/verify-review-findings.mjs` (cô lập động `dbPort=59004`, `hubPort=59005`, `dbPid=18248`) | **0** | 8/8 | **8/8 PASS** | +0 (Emulator sở hữu tự dọn sạch) |
| `.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue` | **0** | 42 JVM, Lint 0 err / 35 warn | **47/47 JVM PASS**, Debug+Release APK OK, Lint **0 errors / 35 warnings** | **+5 JVM** (`+1` Repo, `+2` HomeVM, `+2` DetailVM); Lint không tăng cảnh báo |
| `.\gradlew.bat :app:connectedDebugAndroidTest` (`Pixel_7a` API 35 & `Pixel_8_Pro` API 36) | **0** | 12/AVD (24/24) | **13/13 trên `Pixel_7a` + 13/13 trên `Pixel_8_Pro` = 26/26 PASS** | **+1/AVD** (`p301_navigationBackToHomeAfterWhileSubscribedStop_...`) |
| `git diff --check` | **0** | 0 lỗi | **0 lỗi** (chỉ cảnh báo chuẩn hóa LF/CRLF của Git Windows) | Sạch whitespace |

---

## 8. Phân Biệt Rõ Phạm Vi Kiểm Chứng: Mock vs SDK Thật vs Quan Sát UI

- **Mock / Test Double:**
  - `harness-isolation.test.mjs` (`A1-01..06`, `P3-03-01..04`, `P2-01-01..03`): dùng `EventEmitter` giả + `createFakeProcessAdapter()` + HTTP server loopback giả + `withOsKillBoundaryGuard()` chặn tại ranh giới `child_process.spawnSync` và `process.kill`.
  - `FoodRepositoryImplTest` (9 tests): dùng `MockK` cho `FirebaseDatabase`/`DatabaseReference`/`DataSnapshot` để kiểm chứng chính xác vòng đời `ValueEventListener` và `advanceTimeBy(5_001L)`.
  - `HomeViewModelTest` (6 tests), `FoodDetailViewModelTest` (8 tests), `ReviewFixesComposeTest` (7 tests): dùng `FakeFoodRepository` / `FakeComposeFoodRepository` để đếm chính xác số lần retry độc lập và điều khiển tức thời các nhánh chuyển trạng thái.
- **Firebase SDK Thật & Firebase Emulator Thật:**
  - `P2-01-04`, `verify-review-findings.mjs` (8/8), `verify-emulator-acceptance.mjs` (18/18), `import-safety.test.mjs`, `security-rules.test.mjs`, `atomic-import.test.mjs`: chạy trên tiến trình Firebase RTDB Emulator thật.
  - `FoodRepositoryImpl` trong ứng dụng Android chạy trên `com.google.firebase:firebase-database:23.0.0` thật kết nối tới `10.0.2.2:9000` (qua `FirebaseDatabase.useEmulator`).
- **Quan sát UI Thật (2 AVD):**
  - Toàn bộ Mục 5.4 và 5.5 chạy trên `app-debug.apk` thật trên `Pixel_7a` (API 35) và `Pixel_8_Pro` (API 36), kiểm chứng bằng `android layout`, `android screen capture` (13 ảnh mở xem trực tiếp), `pidof`, `/proc/net/tcp6`, `run-as ... shared_prefs` và `adb logcat`.

---

## 9. Trạng Thái Phần Chưa Xác Minh (PARTIAL / BLOCKED / NOT RUN)

| Hạng mục | Trạng thái | Chi tiết |
|---|---|---|
| Chạy `killProcessTree` nhánh POSIX trên hệ điều hành Linux/macOS thật | **NOT RUN** (đã xác minh ở mức tripwire `platform: "linux"` trên Windows) | Máy thực thi hiện tại là Windows 11; nhánh POSIX đã được kiểm tra logic qua tham số `platform: "linux"` và `process.kill` boundary guard trong `P2-01-03`. |
| Phục hồi tự động kết nối Firebase RTDB sau khi app nằm nền lâu (> 10s) bị Android 15/16 `APP_BACKGROUND` hủy TCP socket | **PARTIAL / NGOÀI PHẠM VI TASK 3.2.2** | Ở bước 4a/4b (nền 8s giữ nguyên PID), UI trên cả 2 AVD giữ đúng cảnh báo tạm ngừng cũ, lỗi, menu và `qty=2`; `Pixel_7a` bước 4b còn giữ sống socket `:2328` (`rtdbSocket=true`). Tuy nhiên, khi Android 15/16 kích hoạt `blocked=APP_BACKGROUND` hủy socket nền tới Emulator `10.0.2.2:9000`, Firebase RTDB SDK `23.0.0` không tự nối lại trong cửa sổ 10 giây của `observeNode` — đây là hành vi mạng nền tách biệt khỏi bug `P3-01`. |

---

## 10. Rủi Ro Còn Lại Và Đánh Giá Mức Độ Sẵn Sàng

### 10.1. Rủi ro còn lại cần theo dõi ở các giai đoạn tiếp theo

1. **Khôi phục kết nối Firebase RTDB sau khi Android 15/16 hủy socket nền (`APP_BACKGROUND`):** Khi người dùng đưa app xuống nền đủ lâu để Android 15/16 kích hoạt `sock_destroy` lên socket WebSocket tới RTDB Emulator (và có thể xảy ra với mạng di động metered trên thiết bị thật), các lời gọi `observeNode` mới có thể chạm timeout 10 giây cho tới khi SDK gọi `goOffline()/goOnline()` hoặc người dùng mở lại tiến trình. Nên cân nhắc xử lý quản lý kết nối foreground/background (ví dụ quan sát `ProcessLifecycleOwner` hoặc `.info/connected`) ở task hạ tầng/ổn định mạng về sau.
2. **Độ trễ `WhileSubscribed(5_000L)` xếp tầng (`5s` ở ViewModel + `5s` ở Repository = `10s`):** Khi app không còn subscriber ở ViewModel, listener ở `FoodRepositoryImpl` thực tế chỉ gỡ hẳn sau tổng cộng `10s` (`5s + 5s`). Hành vi này giúp chuyển màn hình nhanh không bị gắn/gỡ listener liên tục, nhưng cần lưu ý khi thiết kế các ca kiểm thử lifecycle dài hơn 10 giây.
3. **Giỏ hàng tạm thời vẫn dùng `TinyDB` (`CartList_v2`) và chưa có Room / Auth / Rules production:** Đúng theo phạm vi Task 3.2.2 (Task 4 mới chuyển giỏ hàng sang Room).

### 10.2. Đánh giá riêng khả năng chuyển sang Task 4 vs khả năng phát hành production

- **Khả năng chuyển sang Task 4 (Room Cart & Checkout Foundation):** **SẴN SÀNG** *(ngay sau khi Codex independent code review phê duyệt Task 3.2.2)*. Cả 2 phát hiện `P2-01` và `P3-01` đều đã được xử lý triệt để, 0 hồi quy trên toàn bộ 23 validator + 18 acceptance + 44×2 Node + 8 harness + 47 JVM + 26/26 instrumented + 0 lint error, và cả hai bản build debug/release đều sạch.
- **Khả năng phát hành Production:** **CHƯA SẴN SÀNG.** Ứng dụng hiện mới hoàn tất giai đoạn nền tảng kiến trúc MVVM/Hilt và tích hợp đọc thực đơn realtime trên Firebase Emulator; vẫn còn thiếu:
  1. Firebase Authentication, phân quyền `Roles` (`CUSTOMER`/`ADMIN`) và deploy Firebase Security Rules production.
  2. Room Database cho giỏ hàng, luồng Checkout, đơn hàng (`Orders`) và đồng bộ giá/tồn kho phía server.
  3. Cơ chế phục hồi kết nối RTDB sau khi OS đóng socket nền trên Android 15/16.
  4. Cấu hình ký số bản phát hành (`signingConfigs` release), mở rộng và kiểm chứng R8 full mode trên bản release ký số, và kiểm thử end-to-end trên thiết bị vật lý thật.
