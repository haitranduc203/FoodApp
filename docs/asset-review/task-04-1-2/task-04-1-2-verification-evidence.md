# Task 4.1.2 — Bằng chứng kiểm chứng chi tiết (đã lọc thông tin nhạy cảm)

> Ghi chú bảo mật: `hostname` trong các file XML đã được thay bằng `redacted`, không chứa token, credential, dữ liệu production hay đường dẫn nhạy cảm. Đường dẫn tuyệt đối trong log nội bộ được rút gọn sang đường dẫn tương đối của repo.

## 1. Kết quả hai gói probe Codex trước và sau khi sửa

| Gói probe | SHA-256 ZIP | Trước sửa (mốc 4.1.1) | Sau sửa (mốc 4.1.2 cuối) | File XML |
|---|---|---|---|---|
| `docs/asset-review/task-04-1-codex-review.zip` (`CodexGuest41`) | `66EC3308AB96F2E4710982702CFDD2FCAC273AA14592B7D03112D7EE8D73AF9B` | **3/3 PASS** (`exit=0`) | **3/3 PASS** (`exit=0`) | [before_CodexGuest41.xml](xml/before_CodexGuest41.xml), [after_CodexGuest41.xml](xml/after_CodexGuest41.xml) |
| `docs/asset-review/task-04-1-1-codex-review.zip` (`CodexGuest411Extra`) | `5C443857C89B5A8E279CAC9027FE9CE87562F92033BD2A15EA0E0964CF89348A` | **0/4 PASS, 4/4 FAIL tại assertion** (`exit=1`) | **3/4 PASS, 1/4 dừng ở hook cũ `check(afterRead.isCompleted)`** (`exit=1`) | [before_CodexGuest411Extra.xml](xml/before_CodexGuest411Extra.xml), [after_CodexGuest411Extra.xml](xml/after_CodexGuest411Extra.xml) |

### Trích `system-out` của `CodexGuest411Extra` trước và sau sửa

- **Trước sửa (`before_CodexGuest411Extra.xml`):**
  ```text
  After full reconnect, gen=4 verifyCount=3 rows=[(, 2, 97000), (prior_request, 1, 89000)]
  Detail switched badge=1 text=PRIVATE_A
  After B taps add: [(B, 1), (PRIVATE_A, 2)]
  Guest appeared during getOrCreate: [(OTHER, 2), (ORIGINAL_REQUEST, 1)]
  Before timeout: active=Guest(sessionId=b) first=EditNote(ownerKey=guest:a, cartItemId=1, foodName=Pizza phô mai Margherita, draftNote=PRIVATE_A) firstBadge=2 settled=1
  ```
- **Sau sửa (`after_CodexGuest411Extra.xml`):**
  ```text
  After full reconnect, gen=4 verifyCount=3 rows=[(, 1, 89000)]
  Detail switched badge=1 text=
  After B taps add: [(B, 1), (, 1)]
  Before timeout: active=Guest(sessionId=b) first=None firstBadge=0 settled=0
  ```
- **Giải thích 1/4 `guestAppearsWhileQueuedForFirstOwner` trên probe gốc:**
  - `FoodDetailViewModel.requestAddToCart()` đã loại bỏ hoàn toàn bước gọi rời rạc `getOrCreateActiveGuestOwner()` + `addItem()` khi `ownerBeforeVerify == null`, thay bằng thao tác nguyên tử duy nhất trong Room transaction `CartRepository.addItemToNewFirstGuestIfNone(...)`.
  - Vì `CodexGuest411Extra` chỉ override `getOrCreateActiveGuestOwner()`, `afterRead.complete(Unit)` không còn được gọi -> probe dừng tại precondition `check(afterRead.isCompleted)` (`CodexGuest411Extra.kt:100`).
  - Test hồi quy cố định tương đương chặn chính `addItemToNewFirstGuestIfNone(...)` bằng `CompletableDeferred` trong `FoodDetailViewModelTest.task412_p201_guestAppearsWhileQueuedForFirstOwner_rejectsStaleAddAndPreservesGuestB` (JVM) và chạy đồng thời trên SQLite thật trong `RoomCartInstrumentedTest.task412_p201_realRoom_atomicFirstGuestCreation_rejectsConcurrentOwnerAndHandlesReopen` (Room thật trên cả hai AVD) đều **PASS**.

## 2. Codex Stress Test (`com.example.foodapp.data.Review411Stress` — 30 cập nhật giá realtime)

Chạy độc lập qua `--init-script "<unpacked>/new/review-411/stress.gradle"`, sau đó build lại APK test chuẩn không dùng init script (`CLEAN_TEST_APK_EXIT=0`).

- **Pixel_7a (API 35 — `emulator-5554`):**
  - Exit code: `0` | XML: [Pixel_7a_stress_final.xml](xml/Pixel_7a_stress_final.xml)
  - Logcat (`Review411:I`):
    ```text
    12-16 09:41:53.325  6635  6648 I Review411: TOTAL missed=0 / 30
    ```
  - Số lần `Rejected`: `0` | Số lần bỏ sót: **`0 / 30`**.
- **Pixel_8_Pro (API 36 — `emulator-5554`):**
  - Exit code: `0` | XML: [Pixel_8_Pro_stress_final.xml](xml/Pixel_8_Pro_stress_final.xml)
  - Logcat (`Review411:I`):
    ```text
    12-16 09:46:26.979  2999  3375 I Review411: TOTAL missed=0 / 30
    ```
  - Số lần `Rejected`: `0` | Số lần bỏ sót: **`0 / 30`**.

## 3. Kết quả `:app:connectedDebugAndroidTest` trên hai AVD (chạy tuần tự)

| AVD | API | Lượt chạy | Kết quả | Exit code | XML lưu trữ |
|---|---|---|---|---|---|
| `Pixel_7a` | 35 | Lượt 2 (trung gian trước sửa race generation trong `FoodRepositoryImpl`) | 42/44 PASS, 2 FAIL (`p201_realFirebaseSdk_controlledDisconnect...` timeout 15s + selector nút test mới) | `1` | [Pixel_7a_connected_run2_intermediate.xml](xml/Pixel_7a_connected_run2_intermediate.xml) |
| `Pixel_7a` | 35 | Lượt cuối (sau sửa race generation trong `FoodRepositoryImpl` + format `ktfmt`) | **44/44 PASS**, 0 fail, 0 error, 0 skip | `0` | [Pixel_7a_connected_final.xml](xml/Pixel_7a_connected_final.xml) |
| `Pixel_8_Pro` | 36 | Lượt cuối | **44/44 PASS**, 0 fail, 0 error, 0 skip | `0` | [Pixel_8_Pro_connected_final.xml](xml/Pixel_8_Pro_connected_final.xml) |

### Logcat chẩn đoán lỗi trung gian `p201_realFirebaseSdk_controlledDisconnect...` trên Pixel_7a

```text
12-16 09:38:50.358  5892  5892 I FoodRepositoryImpl: Menu sync verified gen=3
12-16 09:38:50.382  5892  5892 W FoodRepositoryImpl: RTDB .info/connected dropped to false (inForeground=false)
12-16 09:38:50.384  5892  5906 I FoodRepositoryImpl: App returned to foreground (rtdbConnected=false); starting fresh menu verification
12-16 09:38:50.384  5892  5906 I FoodRepositoryImpl: Menu resync gen=5 reason=foreground_resume preserveCategories=true preserveFoods=true
12-16 09:38:50.386  5892  5892 I FoodRepositoryImpl: Menu resync gen=4 reason=foreground_connection_drop preserveCategories=true preserveFoods=true
```

Nguyên nhân gốc xác nhận từ logcat: sau khi bỏ độ trễ `combine(...).stateIn(...)` ở `menuSyncState`, luồng test nhận `Unverified(DISCONNECTED)` lập tức và gọi `onAppForegrounded()` (tạo `gen=5`) trước khi luồng callback `.info/connected` đọc `isAppInForegroundFlag` (tạo nhầm `gen=4` ghi đè `categoriesRequest`/`foodsRequest` của `gen=5` và hủy watchdog). Sau khi chụp `inForegroundAtDrop` trước `markMenuUnverified` và chặn `nextGen < current.syncGeneration` ghi đè trong `FoodRepositoryImpl`, cả `Pixel_7a` và `Pixel_8_Pro` đều đạt **44/44 PASS** và `Review411Stress` đạt **0/30 missed**.

## 4. Kết quả Live E2E, Room SQLite, PID TC18 và TC28 HTTPS trên hai AVD

### 4.1. Pixel_7a (API 35)
- `P301_PRICE_DIFF_VERIFIED=178000_vs_194000` (2 × 89.000 ₫ lưu Room vs 2 × 97.000 ₫ giá live, miễn phí giao từ 150.000 ₫)
- Landscape font 1.5×:
  - Sau bấm `Cập nhật giá`: `unit_price_vnd=97000, quantity=2`
  - Sau bấm `+` rồi `-`: `quantity: 2 -> 3 -> 2`
  - Sau nhập ghi chú `It cay` + bấm `Lưu ghi chú`: `normalized_note="It cay"`
- Hết hàng (OOS): bấm `+` giữ nguyên `quantity=2`; bấm `-` giảm được `2 -> 1`
- TC18 Process Death: `TC18_PID_BEFORE=2687`, `PID_DEAD=''`, `PID_AFTER=4288`; bản ghi Room trước/sau khớp 100% (`session_id=e2630c0c-5fc4-40b9-89fe-8e8fb19e958b`, `unit_price_vnd=97000`, `quantity=1`, `normalized_note="It cay"`)
- TC05 Cold Start: `TC05_COLD_START_PID=4351`
- TC28 HTTPS Image: `FoodAsyncImage: onSuccess dataSource=NETWORK size=481x322 source=network scheme=https host=www.gstatic.com`
- 7 ảnh chụp: `screenshots/Pixel_7a/01..07_*.png` (đã mở và kiểm tra trực quan 7/7)

### 4.2. Pixel_8_Pro (API 36)
- `P301_PRICE_DIFF_VERIFIED=178000_vs_194000`
- Landscape font 1.5×:
  - Sau bấm `Cập nhật giá`: `unit_price_vnd=97000, quantity=2`
  - Sau bấm `+` rồi `-`: `quantity: 2 -> 3 -> 2`
  - Sau nhập ghi chú `It cay` + bấm `Lưu ghi chú`: `normalized_note="It cay"`
- Hết hàng (OOS): bấm `+` giữ nguyên `quantity=2`; bấm `-` giảm được `2 -> 1`
- TC18 Process Death: `TC18_PID_BEFORE=4764`, `PID_DEAD=''`, `PID_AFTER=5408`; bản ghi Room trước/sau khớp 100% (`session_id=bc6c3740-edb5-48d8-9217-0e73846a6506`, `unit_price_vnd=97000`, `quantity=1`, `normalized_note="It cay"`)
- TC05 Cold Start: `TC05_COLD_START_PID=5470`
- TC28 HTTPS Image: `FoodAsyncImage: onSuccess dataSource=NETWORK size=550x368 source=network scheme=https host=www.gstatic.com`
- 7 ảnh chụp: `screenshots/Pixel_8_Pro/01..07_*.png` (đã mở và kiểm tra trực quan 7/7)

## 5. Kết quả Firebase/Node, Build, JVM, Lint, Release APK và Dọn tài nguyên

- `node scripts/firebase/validate-seed.mjs --self-test`: **23/23 PASS** (`exit=0`)
- `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9120`: **18/18 PASS** (`exit=0`)
- `node --test scripts/firebase/tests/*.test.mjs` (lượt 1 & lượt 2 trên cùng instance `127.0.0.1:9120`): **57/57 PASS** mỗi lượt (`exit=0`)
- `node scripts/firebase/verify-review-findings.mjs` (harness tự quản lý port riêng `dbPort=49274`): **8/8 PASS** (`exit=0`)
- `.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue`: **`exit=0`**, **107/107 JVM PASS** (0 fail, 0 error, 0 skip), **Lint 0 lỗi / 36 cảnh báo** (bằng đúng mốc 4.1.1)
- Release `BuildConfig`: chỉ chứa `DEBUG=false`, `FIREBASE_DATABASE_URL="https://foodapp-6ac14-default-rtdb.asia-southeast1.firebasedatabase.app"`; không có `USE_FIREBASE_EMULATOR`, `FIREBASE_EMULATOR_HOST`, `FIREBASE_EMULATOR_PORT`; merged manifest không có `usesCleartextTraffic`, `networkSecurityConfig`, `debuggable`; DEX không chứa `10.0.2.2`, `demo-uilovefoodapp`, `FIREBASE_EMULATOR_HOST`, `usesCleartextTraffic` (chuỗi `useEmulator` duy nhất là symbol chuẩn của Firebase SDK).
- `android analyze --analysis=basic,optimization app/build/outputs/apk/release/app-release-unsigned.apk`: `exit=0`, Uncompressed Dex `6,875,528` bytes (`6.56 MB`), Heuristic Obfuscation `66.45%`, `mapping.txt` = `37,094,707` bytes.
- Khôi phục seed chuẩn sau E2E: `Categories=9, Foods=64, StoreSettings=12 fields`, read-back deep-equal 100% (`exit=0`).
- Dọn tài nguyên cuối phiên: `PORTS_STILL_LISTENING=0`, `QEMU_PROCESSES=0`, đã xóa `database-debug.log` & `firebase-debug.log` do phiên sinh ra, `codegraph sync` `exit=0`, `codegraph cycles` `exit=0` (`0` vòng phụ thuộc), `git diff --check` `exit=0`.
