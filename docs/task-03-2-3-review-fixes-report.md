# Báo cáo Triển khai & Kiểm chứng Task 3.2.3 — Khôi phục Kết nối Firebase Realtime, Bảo vệ Giỏ hàng và Dọn Emulator khi có Lỗi

- **Dự án:** UILoveFoodApp (`C:\BACKUP\IdeaProjects\UILoveFoodApp`)
- **Phạm vi:** Sửa triệt để 3 phát hiện vòng independent code review Task 3.2.2 (`P2-01`, `P3-01`, `P3-02`), bổ sung automated regression tests (JVM, Compose, Firebase Android SDK thật, Node/Firebase Harness), format code sau chỉnh sửa, chạy toàn bộ kiểm thử sau format, kiểm chứng trực tiếp trên `Pixel_7a` (API 35) và `Pixel_8_Pro` (API 36), khôi phục seed chuẩn và dọn sạch tài nguyên phiên.
- **Mốc Git (`HEAD`):** `0fc547ff8dbd4750ad060224cbd7d36773a8521c` (không commit, không push, không reset/clean/restore; bảo toàn 100% thay đổi có sẵn từ Task 1 → 3.2.2).
- **Trạng thái tổng thể:** **3/3 phát hiện (`P2-01`, `P3-01`, `P3-02`) ĐÃ KHẮC PHỤC & XÁC MINH ĐẦY ĐỦ** (chưa triển khai Task 4; sẵn sàng cho Codex independent code review).

---

## 1. Kết quả từng phát hiện, nguyên nhân gốc, thay đổi sau format và ảnh hưởng qua CodeGraph

### 1.1. Bảng tổng hợp kết quả 3 phát hiện

| Mã lỗi | Mức độ | Trạng thái | Nguyên nhân gốc đã xác minh | Tóm tắt giải pháp |
|---|---|---|---|---|
| **P2-01** | Medium/High (P2) | **PASS** | (1) **Lỗi tổ hợp SDK + RTDB Emulator:** Khi `conn_0` bắt tay thành công qua `10.0.2.2:9000`, RTDB Emulator (`v4.11.2`, bind `127.0.0.1:9000`) trả về khung handshake `{"t":"c","d":{"t":"h","d":{...,"h":"127.0.0.1:9000",...}}}`. `Connection.onHandshake()` gọi `PersistentConnectionImpl.onCacheHost("127.0.0.1:9000")` và bytecode `firebase-database-23.0.0` (`javap`) xác nhận `cachedHost` **không bao giờ được xóa khi disconnect**. Sau ~5 giây nền trên Android 15/16 (`APP_BACKGROUND`), OS đóng TCP socket `ws_0`; mọi lần reconnect sau đó (`conn_1..conn_13`, kể cả khi quay lại foreground và bấm Thử lại) đều gọi nhầm `ws://127.0.0.1:9000/.ws` (loopback của chính AVD) → `ECONNREFUSED` vĩnh viễn.<br>(2) **Lỗi ứng dụng:** `FoodRepositoryImpl` không theo dõi `.info/connected` hay độ tươi dữ liệu; `foodsState` giữ mãi `DataStreamState.Success(staleFoods)` dù socket đã chết, và `FoodDetailViewModel.currentOrderableFood()` tin vào `Success` cũ nên cho ghi `food_001` hết hàng vào `CartList_v2`. | Tách rõ 3 trạng thái: **kết nối RTDB** (`.info/connected`), **trạng thái đồng bộ thực đơn** (`MenuSyncState`: `Syncing` / `Verified(generation)` / `Unverified(reason)`), và **lỗi cấu hình cửa hàng** (`storeSettingsState` độc lập).<br>• Theo dõi vòng đời nền↔foreground thực qua `FoodApplication` (`ActivityLifecycleCallbacks`, bỏ qua xoay màn hình/recomposition).<br>• Khi quay lại foreground / người dùng bấm Thử lại / xác minh trước khi ghi giỏ (`verifyOrderableFoodForCart`): hủy và gắn lại listener để đẩy `SyncPoint` khỏi bộ nhớ (`NoopPersistenceManager`), buộc RTDB gửi truy vấn `{a:"q", p:"Foods", h:""}` qua mạng — phân biệt chắc chắn dữ liệu mới từ máy chủ với cache.<br>• Giới hạn watchdog: probe 3s → 1 lần reconnect có kiểm soát (`FirebaseConnectionController`) → timeout 10s (không vòng lặp vô hạn).<br>• Variant `debug`: `DebugEmulatorFirebaseConnectionController` gọi `goOffline()` → xóa `cachedHost` bị nhiễm (`onCacheHost(null)` trên `RunLoop` FIFO của `Repo`) khi `FIREBASE_EMULATOR_HOST` khác loopback → `goOnline()`. Variant `release`: `DefaultFirebaseConnectionController` chỉ dùng API công khai `goOffline()`/`goOnline()`, **0** reflection/emulator.<br>• Chặn thêm giỏ ở cả UI (`FooterSection`) lẫn `FoodDetailViewModel.requestAddToCart()` (chống nhấn nhanh trùng lặp, kiểm tra đổi giá trước khi lưu, không auto-replay cú nhấn đã bị chặn). |
| **P3-01** | Low (P3) | **PASS** | `P2-01-04` trong `harness-isolation.test.mjs` gọi `startOwnedIsolatedEmulator()` rồi chạy `assertStillOwned()` và các assertion **bên ngoài `try/finally`** trước khi gọi `stop()`. Khi `assertStillOwned()` ném lỗi sau startup, `stop()` có `0` lần gọi và rò rỉ tiến trình Emulator thật + cổng + thư mục tạm. | Bổ sung `withOwnedIsolatedEmulator(options, fn)` trong `harness-lifecycle.mjs` đăng ký `try/finally` ngay khi nhận handle, đảm bảo mọi lỗi assertion/Hub/ownership đều chạy `handle.stop()` và giữ nguyên lỗi gốc (`primaryError`, gắn thêm `cleanupError` nếu cleanup cũng lỗi). Áp dụng trực tiếp cho `P2-01-04` và bổ sung `P3-01-01` (mock) + `P3-01-02` (Firebase Emulator thật chủ động làm fail assertion sau startup). |
| **P3-02** | Low (P3) | **PASS** | (1) `killProcessTree` bỏ qua `res.error`, `res.status`, `res.signal`; không kiểm tra tiến trình thực sự thoát.<br>(2) `cleanupAttempt` chỉ `sleep(350ms)`, vẫn đánh dấu `stopped = true` và xóa `tmpDir` ngay cả khi `taskkill` trả `status=1`/`EACCES` và dịch vụ giả còn lắng nghe.<br>(3) `resolveProcessAdapter` chỉ kiểm tra một chiều (fake spawn + real kill), chưa chặn cấu hình thiếu/sai kiểu/mâu thuẫn hoặc default spawn + fake kill. | (1) `killProcessTree` kiểm tra `error`/`status`/`signal`, phân biệt rõ tiến trình đã thoát trước đó (Windows `status=128` + thông báo not-found + `!stillAlive`; POSIX `ESRCH`) với lỗi thật (`EACCES`/`EPERM`/`status=1`/signal).<br>(2) `cleanupAttempt` gộp đồng thời `stop()` qua `activeStopPromise`, xác minh tiến trình sở hữu thực sự thoát trong hạn `cleanupTimeoutMs` (bỏ `sleep(350)` cố định), kiểm tra định danh PID (`captureProcessIdentity`/`isProcessIdentityMatch`) trước khi dừng `verifiedDbPid` (chống PID reuse), giữ `stopped=false` và bảo toàn `tmpDir` kèm metadata khi thất bại để retry an toàn.<br>(3) `resolveProcessAdapter` kiểm tra đầy đủ kiểu, chặn mâu thuẫn (`processAdapter` + `spawnImpl`/`killProcessTreeImpl`) và cặp bất đối xứng cả hai chiều trước khi tạo tài nguyên.<br>(4) Khóa ranh giới OS ở đầu `harness-isolation.test.mjs` **trước khi dynamic-import** `harness-lifecycle.mjs`; mọi test giả chạy với **0** lần gọi OS thật. |

---

### 1.2. Phân tích nguyên nhân gốc P2-01 (Bằng chứng trước sửa + Ảnh hưởng lên các listener khác)

1. **Tái hiện lỗi trước khi sửa (cả 2 AVD):**
   - `Pixel_7a` (API 35, `emulator-5554`, `PID=4436`) và `Pixel_8_Pro` (API 36, `emulator-5556`, `PID=4090`) đều tái hiện chính xác kịch bản reviewer: sau 8,3s ở nền (`KEYCODE_HOME`), quay lại foreground trên cùng PID thì bấm `Thử lại` ở `/StoreSettings` bị timeout sau `10000 ms`, mutation `Foods/food_001/isAvailable=false` không bao giờ cập nhật UI, và bấm `"Thêm vào giỏ"` vẫn ghi `[{"foodId":"food_001","unitPriceVnd":89000,"quantity":2}]` vào `CartList_v2` đang trống.
   - Bật log mức `DEBUG` của Firebase SDK (`PID=4894`) và kiểm tra bytecode `firebase-database-23.0.0` bằng `javap`:
     - Trên `conn_0`, Emulator trả `{"t":"c","d":{"t":"h","d":{...,"h":"127.0.0.1:9000",...}}}`.
     - `Connection.onHandshake()` gọi `PersistentConnectionImpl.onCacheHost("127.0.0.1:9000")`, ghi `this.cachedHost = "127.0.0.1:9000"`.
     - Tại +5.015s nền, `NetworkPolicyManager` chuyển UID sang `APP_BACKGROUND` và hủy socket `ws_0`.
     - `PersistentConnectionImpl.onDisconnect()` giữ nguyên `cachedHost`, khiến `conn_1..conn_13` nối mãi vào `ws://127.0.0.1:9000/.ws` (chính loopback của Android Emulator) và nhận `java.net.ConnectException: ECONNREFUSED`.
2. **Cách phân biệt chắc chắn dữ liệu cache với dữ liệu mới từ máy chủ (kiểm chứng qua bytecode `Repo$9` & `SyncTree$14`):**
   - `Query.get()` trong `firebase-database-23.0.0` trả trực tiếp `SyncTree.getServerValue()` trong bộ nhớ mà **không gửi truy vấn mạng** khi đã có listener đang gắn trên `/Foods`. Do đó, `.info/connected == true`, `StateFlow.Success` cũ, hay `Query.get()` đều **không đủ** làm bằng chứng món còn bán.
   - Vì app tắt disk persistence (`NoopPersistenceManager`), khi gỡ listener duy nhất của `/Categories` và `/Foods` trong `observeNode`, `SyncTree$14.removeEventRegistration` xóa `SyncPoint` khỏi `syncPointTree` và gửi `unlisten`. Khi gắn listener thế hệ mới (`syncGeneration = nextGen`), SDK buộc phải gửi truy vấn `{a:"q", p:"Foods", h:""}` qua WebSocket tới RTDB; `onDataChange` chỉ kích hoạt sau khi nhận phản hồi thật từ máy chủ — kể cả khi dữ liệu trên máy chủ **không hề thay đổi** so với trước lúc mất mạng.
   - Mọi callback đến muộn từ thế hệ cũ (`request.syncGeneration < syncGenerationCounter.get()`) đều bị bỏ qua (`FoodRepositoryImpl.kt:707-716`), chống ghi đè trạng thái mới.
3. **Ảnh hưởng khi can thiệp kết nối Firebase dùng chung (`goOffline()` / `goOnline()`) lên các listener khác:**
   - `FirebaseDatabase` là singleton dùng chung cho `/Category`, `/Foods`, `/StoreSettings`, và `.info/connected`.
   - Khi `performCoalescedReconnect` gọi `goOffline()` → (debug: xóa `cachedHost` trên FIFO `RunLoop`) → `goOnline()`:
     - Các listener `/Category` và `/Foods` đang giữ `preserveLastSuccessOnReload = true` để người dùng vẫn xem được thông tin món trong khi `menuSyncState` chuyển sang `Syncing` (chặn ghi giỏ), sau đó đồng bộ xác minh thế hệ mới.
     - Listener `/StoreSettings` được tự động gắn lại bởi SDK sau `goOnline()` mà **không xóa** `lastKnownStoreSettings` (bảo toàn cảnh báo quán tạm ngừng gần nhất khi `StoreSettings` đang lỗi schema, và không ảnh hưởng foodId, số lượng hay back stack của `FoodDetailViewModel`).
     - Cơ chế cooldown (`reconnectCooldownMillis = 2_000L` tại `FoodRepositoryImpl.kt:587-603`) và watchdog một lần (`3s` probe → 1 lần reconnect → `10s` tổng timeout) ngăn chặn bão reconnect khi nhiều màn hình cùng quan sát hoặc người dùng nhấn Thử lại liên tiếp.

---

### 1.3. Thay đổi so với mốc đầu phiên & Danh sách file/hàm/dòng sau format

- **Mốc đầu phiên Task 3.2.3:** `HEAD = 0fc547ff8dbd4750ad060224cbd7d36773a8521c`, `git status --short -uall` có **180** mục (lưu hash baseline tại `scratch/baseline-323-hashes.txt`).
- **Trạng thái cuối Task 3.2.3:** `git status --short -uall` có **195** mục (+15 file mới: 2 file Kotlin mới + 12 ảnh PNG tại `docs/asset-review/task-03-2-3/` + báo cáo này). Tổng cộng Task 3.2.3 tạo mới **2** file mã nguồn và chỉnh sửa **22** file mã nguồn/tài nguyên (0 file Java bị sửa, 0 file bảo vệ bị thay đổi).

| Trạng thái | Đường dẫn file | Mục đích & Hàm/dòng chính sau format (`ktfmt 0.54` / `Prettier 3.6.2`) |
|---|---|---|
| **NEW** | `app/src/main/java/com/example/foodapp/domain/model/MenuSyncState.kt` | `MenuSyncState` (L3), `UnverifiedReason` (L11), `FoodVerificationResult` (L17) — tách trạng thái xác minh thực đơn khỏi lỗi `StoreSettings`. |
| **NEW** | `app/src/main/java/com/example/foodapp/data/repository/FirebaseConnectionController.kt` | `FirebaseConnectionController` (L13), `DefaultFirebaseConnectionController` (L17) — trừu tượng hóa reconnect cho `debug` và `release`. |
| **MOD** | `app/src/debug/java/com/example/foodapp/di/FirebaseModule.kt` | `provideFirebaseDatabase` (L27), `provideFirebaseConnectionController` (L52), `DebugEmulatorFirebaseConnectionController` (L55), `clearPoisonedEmulatorCachedHostIfNeeded` (L78). |
| **MOD** | `app/src/release/java/com/example/foodapp/di/FirebaseModule.kt` | `provideFirebaseDatabase` (L19), `provideFirebaseConnectionController` (L27) → `DefaultFirebaseConnectionController` (0 emulator/reflection). |
| **MOD** | `app/src/main/java/com/example/foodapp/FoodApplication.kt` | `FoodApplication.onCreate` (L18), `onActivityStarted` (L25), `onActivityStopped` (L38) — phát hiện chuyển nền↔foreground thật, bỏ qua xoay màn hình (`isChangingConfigurations`). |
| **MOD** | `app/src/main/java/com/example/foodapp/domain/repository/FoodRepository.kt` | `menuSyncState` (L18), `retryMenuSync` (L30), `onAppBackgrounded` (L35), `onAppForegrounded` (L37), `verifyOrderableFoodForCart` (L39). |
| **MOD** | `app/src/main/java/com/example/foodapp/data/repository/FoodRepositoryImpl.kt` | `menuSyncState` (L169), `retryMenuSync` (L306), `onAppBackgrounded` (L315), `onAppForegrounded` (L320), `verifyOrderableFoodForCart` (L342), `startBoundedMenuResync` (L486), `performCoalescedReconnect` (L587), `onCategoriesNodeResult`/`onFoodsNodeResult` (L605/L627), `observeNode` (L670), `NODE_INFO_CONNECTED` (L892). |
| **MOD** | `app/src/main/java/com/example/foodapp/core/ui/components/StateComponents.kt` | `MenuSyncBanner` (L172) — banner tiếng Việt cho trạng thái `Syncing` / `Unverified` kèm nút `Thử lại`. |
| **MOD** | `app/src/main/res/values/strings.xml` | 9 chuỗi tiếng Việt mới cho trạng thái đồng bộ & chặn ghi giỏ (L8–L18). |
| **MOD** | `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt` | `menuSyncState` (L65), `currentOrderableFood` (L196), `requestAddToCart` (L215), `retryMenuSync` (L282). |
| **MOD** | `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailScreen.kt` | `FoodDetailRoute` (L57), `FoodDetailScreen` (L103), `MenuSyncBanner` (L226 — 1 vị trí duy nhất sau khi xóa bản trùng ở price `Row`). |
| **MOD** | `app/src/main/java/com/example/foodapp/feature/fooddetail/FooterSection.kt` | `FooterSection` (L32) — hiển thị `Thêm vào giỏ` / `Đang đồng bộ…` / `Đang xác minh…` / `Chưa thể thêm vào giỏ` / `Tạm hết hàng`. |
| **MOD** | `app/src/main/java/com/example/foodapp/feature/home/HomeViewModel.kt` | `menuSyncState` (L35), `retryMenuSync` (L111). |
| **MOD** | `app/src/main/java/com/example/foodapp/feature/home/HomeScreen.kt` | `HomeRoute` (L42), `HomeScreen` (L67), `MenuSyncBanner` (L106). |
| **MOD** | `app/src/main/java/com/example/foodapp/feature/itemlist/ItemListViewModel.kt` | `menuSyncState` (L31), `retryMenuSync` (L110). |
| **MOD** | `app/src/main/java/com/example/foodapp/feature/itemlist/ItemListScreen.kt` | `ItemListRoute` (L37), `ItemListScreen` (L59), `MenuSyncBanner` (L101). |
| **MOD** | `app/src/test/java/com/example/foodapp/testutil/FakeFoodRepository.kt` | Bổ sung `menuSyncState`, `retryMenuSync`, `verifyOrderableFoodForCart` cho unit tests. |
| **MOD** | `app/src/test/java/com/example/foodapp/data/repository/FoodRepositoryImplTest.kt` | +3 JVM tests P2-01: L829, L991, L1100 (tổng 12 test). |
| **MOD** | `app/src/test/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModelTest.kt` | +3 JVM tests P2-01: L575, L650, L741 (tổng 11 test). |
| **MOD** | `app/src/androidTest/java/com/example/foodapp/feature/ReviewFixesComposeTest.kt` | +2 Compose tests P2-01: L753, L873 (tổng 9 test). |
| **MOD** | `app/src/androidTest/java/com/example/foodapp/data/FirebaseSdkEmulatorIntegrationTest.kt` | +1 Real Firebase Android SDK test P2-01: L487 (tổng 6 test). |
| **MOD** | `scripts/firebase/harness-lifecycle.mjs` | `captureProcessIdentity` (L115), `isProcessIdentityMatch` (L145), `isOwnedProcessAlive` (L159), `killProcessTree` (L183), `resolveProcessAdapter` (L475), `startOwnedIsolatedEmulator` (L588), `cleanupAttempt` (L706), `withOwnedIsolatedEmulator` (L1024). |
| **MOD** | `scripts/firebase/verify-review-findings.mjs` | Bảo toàn `primaryError` + `cleanupErrors` tại `finally` (L520–L548), exit code khác 0 khi cleanup lỗi (L554–L557). |
| **MOD** | `scripts/firebase/tests/harness-isolation.test.mjs` | Khóa OS boundary trước dynamic import (L15, `withRealOsKillAllowedForRealEmulator` L119), cập nhật `P2-01-04` (L1013), bổ sung `P3-01-01` (L1060), `P3-01-02` (L1169), `P3-02-01` (L1222), `P3-02-02` (L1354), `P3-02-03` (L1560). |

### 1.4. Phân tích ảnh hưởng qua CodeGraph

- Trước khi đọc/sửa mã nguồn, đã chạy `codegraph explore -p "C:/BACKUP/IdeaProjects/UILoveFoodApp"` trên toàn bộ chuỗi Android (`FoodRepositoryImpl`, `FoodRepository`, `FirebaseModule`, `FoodApplication`, `MainActivity`, `HomeViewModel`, `FoodDetailViewModel`, `currentOrderableFood`, `FoodDetailRoute`, `ManagmentCart`) và chuỗi Node harness (`killProcessTree`, `resolveProcessAdapter`, `cleanupAttempt`, `startOwnedIsolatedEmulator`, `assertStillOwned`, `harness-lifecycle`, `harness-isolation`, `verify-review-findings`).
- Sau khi hoàn tất chỉnh sửa & format, đã chạy lại `codegraph sync "C:/BACKUP/IdeaProjects/UILoveFoodApp"` (`exit=0`), `codegraph cycles "C:/BACKUP/IdeaProjects/UILoveFoodApp"` (`[OK] No circular imports found`, `exit=0`), và `codegraph explore` xác nhận blast radius của các symbol mới:
  - `MenuSyncState` (`domain/model/MenuSyncState.kt:3`): **23 callers** trải đều qua `FoodRepository`, `FoodRepositoryImpl`, `HomeViewModel`/`HomeScreen`, `ItemListViewModel`/`ItemListScreen`, `FoodDetailViewModel`/`FoodDetailScreen`, `StateComponents`, và 5 bộ test.
  - `FirebaseConnectionController` (`data/repository/FirebaseConnectionController.kt:13`): **4 callers** tại `debug/FirebaseModule`, `release/FirebaseModule`, `FoodRepositoryImpl`, `FoodRepositoryImplTest` — hoàn toàn cách ly debug khỏi release.
  - `verifyOrderableFoodForCart` (`domain/repository/FoodRepository.kt:39`): **3 callers** tại `FoodDetailViewModel`, `FoodRepositoryImplTest`, `FirebaseSdkEmulatorIntegrationTest`.
  - `withOwnedIsolatedEmulator` (`scripts/firebase/harness-lifecycle.mjs:1024`) và `captureProcessIdentity` (`L115`): kiểm chứng không tạo vòng phụ thuộc giữa các script Firebase.

---

## 2. Kết quả kiểm chứng trực tiếp trên từng AVD (`Pixel_7a` API 35 & `Pixel_8_Pro` API 36)

Toàn bộ kiểm thử trực tiếp chạy tuần tự từng thiết bị với Firebase RTDB Emulator thật trên `http://127.0.0.1:9000` (tách biệt hoàn toàn khỏi Emulator tạm cổng `9110` của bộ Node test), khôi phục seed trong `finally` và bật `log.tag.FoodAppFirebase=DEBUG` để đo chính xác kết nối WebSocket & số lần reconnect (đã đặt lại `INFO` khi kết thúc).

### 2.1. Đối chiếu Trước sửa vs Sau sửa cho P2-01 (Kịch bản reviewer)

| Tiêu chí | `Pixel_7a` (API 35) — Trước sửa | `Pixel_7a` (API 35) — Sau sửa | `Pixel_8_Pro` (API 36) — Trước sửa | `Pixel_8_Pro` (API 36) — Sau sửa |
|---|---|---|---|---|
| **PID xuyên suốt kịch bản A** | `4436` → `4436` (cùng PID) | **`10701` → `10701` → `10701` (cùng PID)** | `4090` → `4090` (cùng PID) | **`6473` → `6473` → `6473` (cùng PID)** |
| **Thời gian nền (`KEYCODE_HOME`)** | ~8,3 giây | **8.391 ms** | ~8,3 giây | **8.392 ms** |
| **Trạng thái kết nối sau resume** | Kẹt vĩnh viễn `ws://127.0.0.1:9000` (`ECONNREFUSED`), `conn_1..conn_13` thất bại | Xóa `cachedHost` trên `RunLoop`, `conn_5` nối lại `10.0.2.2:9000`, `.info/connected` `false→true` trong **740 ms** | Kẹt vĩnh viễn `ws://127.0.0.1:9000` (`ECONNREFUSED`) | Xóa `cachedHost` trên `RunLoop`, `conn_3` nối lại `10.0.2.2:9000`, `.info/connected` `false→true` trong **811 ms** |
| **Khôi phục `StoreSettings` (`shippingFeeVnd=15000`, `isAcceptingOrders=true`)** | Timeout `/StoreSettings` sau `10000 ms` | Khôi phục sạch sau **3.463 ms** (không timeout) | Timeout `/StoreSettings` sau `10000 ms` | Khôi phục sạch sau **2.621 ms** (không timeout) |
| **RTDB trực tiếp `/Foods/food_001/isAvailable`** | `false` | **`false`** (đọc trực tiếp trước khi kiểm tra UI) | `false` | **`false`** (đọc trực tiếp trước khi kiểm tra UI) |
| **UI sau khi đặt `isAvailable=false` (cùng PID)** | Vẫn hiển thị `Thêm vào giỏ` (dữ liệu cũ) | Cập nhật realtime sau **1.182 ms**: huy hiệu `Hết hàng`, banner `Món ăn hiện tạm hết hàng.`, nút `Tạm hết hàng` (vô hiệu hóa) | Vẫn hiển thị `Thêm vào giỏ` (dữ liệu cũ) | Cập nhật realtime sau **3.262 ms**: huy hiệu `Hết hàng`, banner `Món ăn hiện tạm hết hàng.`, nút `Tạm hết hàng` (vô hiệu hóa) |
| **`CartList_v2` trước → sau khi thử thêm lúc hết hàng** | `null` → **BỊ GHI SAI** `food_001 (89000, qty=2)` | **`null` → `null` (100% nguyên vẹn, chặn ghi)** | `null` → **BỊ GHI SAI** `food_001 (89000, qty=2)` | **`null` → `null` (100% nguyên vẹn, chặn ghi)** |
| **`CartList_v2` sau khôi phục `isAvailable=true` & bấm 1 lần** | N/A | **Đúng 1 bản ghi:** `food_001`, `unitPriceVnd=89000`, `quantity=2` | N/A | **Đúng 1 bản ghi:** `food_001`, `unitPriceVnd=89000`, `quantity=2` |

### 2.2. Bảng chi tiết toàn bộ kịch bản thực thi trên `Pixel_7a` (API 35) và `Pixel_8_Pro` (API 36)

| Kịch bản | `Pixel_7a` (API 35, `emulator-5554`) | `Pixel_8_Pro` (API 36, `emulator-5556`) | Kết quả |
|---|---|---|---|
| **A — P2-01 (Giỏ trống, nền 8s)** | PID `10701` (giữ nguyên); nền `8.391 ms`; `StoreSettings` phục hồi `3.463 ms`; `food_001/isAvailable=false` cập nhật UI `1.182 ms`; giỏ `null→null` khi bị chặn; sau khôi phục bấm 1 lần → ghi đúng 1 món `food_001 (89000, qty=2)` | PID `6473` (giữ nguyên); nền `8.392 ms`; `StoreSettings` phục hồi `2.621 ms`; `food_001/isAvailable=false` cập nhật UI `3.262 ms`; giỏ `null→null` khi bị chặn; sau khôi phục bấm 1 lần → ghi đúng 1 món `food_001 (89000, qty=2)` | **PASS** |
| **B1 — Giỏ có sẵn `food_002`, nền >10s (12s) + `isAvailable=false` khi đang nền** | PID `10953` (giữ nguyên); nền `12.365 ms`; bấm ngay lúc vừa foreground (`+250ms`) & sau khi OOS hiện → `CartList_v2` giữ nguyên duy nhất `food_002 (119000, qty=1)` | PID `6746` (giữ nguyên); nền `12.423 ms`; bấm ngay lúc vừa foreground (`+250ms`) & sau khi OOS hiện → `CartList_v2` giữ nguyên duy nhất `food_002 (119000, qty=1)` | **PASS** |
| **B2 — Nền >10s (11s) + Không thay đổi dữ liệu trên máy chủ khi reconnect** | PID `10953` (giữ nguyên); nền `11.155 ms`; 0 mutation trên RTDB → thoát trạng thái `Đang đồng bộ…`, trở về `Verified` (`Thêm vào giỏ` bật lại) | PID `6746` (giữ nguyên); nền `11.157 ms`; 0 mutation trên RTDB → thoát trạng thái `Đang đồng bộ…`, trở về `Verified` (`Thêm vào giỏ` bật lại) | **PASS** |
| **B3 — Đổi giá realtime `89000 → 95000 → 89000`** | PID `10953`: cập nhật trực tiếp `95.000 ₫` / tổng `190.000 ₫` rồi về `89.000 ₫` / `178.000 ₫` | PID `6746`: cập nhật trực tiếp `95.000 ₫` / tổng `190.000 ₫` rồi về `89.000 ₫` / `178.000 ₫` | **PASS** |
| **B4 — Lỗi schema `StoreSettings="oops"` tách biệt khỏi menu `Verified`** | PID `10953`: hiển thị cảnh báo tạm ngừng cũ + lỗi `StoreSettings`, nút `Thêm vào giỏ` vẫn bật; Retry giữ nguyên món/qty=2/cảnh báo; bấm Thêm 1 lần ghi `food_001 (89000, qty=2)` cạnh `food_002` | PID `6746`: hiển thị cảnh báo tạm ngừng cũ + lỗi `StoreSettings`, nút `Thêm vào giỏ` vẫn bật; Retry giữ nguyên món/qty=2/cảnh báo; bấm Thêm 1 lần ghi `food_001 (89000, qty=2)` cạnh `food_002` | **PASS** |
| **C — Mất kết nối có kiểm soát (`FIREWALL_CHAIN_OEM_DENY_3`) → Chặn thêm → Nối lại (không auto-replay)** | PID `11283` (giữ nguyên); khi chặn mạng hiện `Mất kết nối máy chủ thực đơn…` + `Chưa thể thêm vào giỏ`; bấm khi mất mạng `CartList_v2=null`; bật lại mạng & bấm `Thử lại` → hồi phục trên cùng PID, **0 auto-replay** (`CartList_v2=null`); bấm Thêm 1 lần ghi đúng 1 lần `food_001 (89000, qty=2)` | PID `7060` (giữ nguyên); khi chặn mạng hiện `Mất kết nối máy chủ thực đơn…` + `Chưa thể thêm vào giỏ`; bấm khi mất mạng `CartList_v2=null`; bật lại mạng & bấm `Thử lại` → hồi phục trên cùng PID, **0 auto-replay** (`CartList_v2=null`); bấm Thêm 1 lần ghi đúng 1 lần `food_001 (89000, qty=2)` | **PASS** |
| **D1 — Home → Detail → Home sau >5s (cả 2 chiều đóng/mở quán)** | Chiều Mở→Đóng→`"oops"`: Home giữ cảnh báo tạm ngừng cũ. Chiều Đóng→Mở→`"oops"`: Home xóa sạch cảnh báo tạm ngừng cũ. | Chiều Mở→Đóng→`"oops"`: Home giữ cảnh báo tạm ngừng cũ. Chiều Đóng→Mở→`"oops"`: Home xóa sạch cảnh báo tạm ngừng cũ. | **PASS** |
| **D2 — Node scalar (`"invalid schema"`) vs node thiếu (`null`)** | Scalar hiện lỗi `StoreSettings`; xóa node (`null`) xóa banner lỗi, không crash | Scalar hiện lỗi `StoreSettings`; xóa node (`null`) xóa banner lỗi, không crash | **PASS** |
| **D3 — Giá lẻ `81234.75` + TC28 realtime (giá/HTTPS/OOS/ẩn)** | Giá `81234.75` bị từ chối (`Món ăn hiện không còn phục vụ hoặc đã bị ẩn.`), giỏ nguyên vẹn; khôi phục `89000` live; TC28 đổi giá `99.000 ₫`, ảnh HTTPS fallback an toàn, OOS và `isActive=false` đều cập nhật live | Giá `81234.75` bị từ chối (`Món ăn hiện không còn phục vụ hoặc đã bị ẩn.`), giỏ nguyên vẹn; khôi phục `89000` live; TC28 đổi giá `99.000 ₫`, ảnh HTTPS fallback an toàn, OOS và `isActive=false` đều cập nhật live | **PASS** |
| **D4 — TC18 Process Death (`HOME → am kill → Recents`)** | **PID đổi:** `11283` → `null` (đã kill) → **`11818`**; khôi phục `food_006 (Pizza đại tiệc thịt nướng)`, `qty=3`, `477.000 ₫`; Back → `Pizza` → Home | **PID đổi:** `7060` → `null` (đã kill) → **`7586`**; khôi phục `food_006 (Pizza đại tiệc thịt nướng)`, `qty=3`, `477.000 ₫`; Back → `Pizza` → Home | **PASS** |
| **Thống kê logcat & retry/listener** | `ClassMapper=0`, `FATAL EXCEPTION=0`, `foodapp-6ac14=0`; `App returned to foreground=4`, `Reconnecting debug FirebaseDatabase=5`, `Cleared poisoned emulator cachedHost=5`, `.info/connected false->true=4` | `ClassMapper=0`, `FATAL EXCEPTION=0`, `foodapp-6ac14=0`; `App returned to foreground=4`, `Reconnecting debug FirebaseDatabase=5`, `Cleared poisoned emulator cachedHost=5`, `.info/connected false->true=4` | **PASS** |

### 2.3. Bằng chứng ảnh chụp màn hình (`android screen capture`, đã mở kiểm tra trực tiếp 12/12 ảnh)

Tất cả ảnh lưu tại `docs/asset-review/task-03-2-3/` và đã được mở xem trực tiếp bằng công cụ đọc ảnh (xác nhận hiển thị tiếng Việt sắc nét, không trùng banner, không chồng lấn/cắt chữ):

| Kịch bản | `Pixel_7a` (API 35) | `Pixel_8_Pro` (API 36) |
|---|---|---|
| 1. Detail trước khi xuống nền (`89.000 ₫`, qty 2, `178.000 ₫`) | [p7a-01-detail-before-bg.png](asset-review/task-03-2-3/p7a-01-detail-before-bg.png) | [p8p-01-detail-before-bg.png](asset-review/task-03-2-3/p8p-01-detail-before-bg.png) |
| 2. Sau nền 8s trên cùng PID + `food_001` hết hàng realtime (`Tạm hết hàng`) | [p7a-02-bg8s-recovered-oos-blocked.png](asset-review/task-03-2-3/p7a-02-bg8s-recovered-oos-blocked.png) | [p8p-02-bg8s-recovered-oos-blocked.png](asset-review/task-03-2-3/p8p-02-bg8s-recovered-oos-blocked.png) |
| 3. Mất kết nối có kiểm soát (`Mất kết nối…` + `Chưa thể thêm vào giỏ`) | [p7a-03-disconnected-blocked.png](asset-review/task-03-2-3/p7a-03-disconnected-blocked.png) | [p8p-03-disconnected-blocked.png](asset-review/task-03-2-3/p8p-03-disconnected-blocked.png) |
| 4. Lỗi `StoreSettings` + cảnh báo tạm ngừng cũ, `Thêm vào giỏ` vẫn mở | [p7a-04-storesettings-error-add-allowed.png](asset-review/task-03-2-3/p7a-04-storesettings-error-add-allowed.png) | [p8p-04-storesettings-error-add-allowed.png](asset-review/task-03-2-3/p8p-04-storesettings-error-add-allowed.png) |
| 5. Home quay lại sau >5s bảo toàn cảnh báo quán tạm ngừng cũ | [p7a-05-home-stale-paused-after-5s.png](asset-review/task-03-2-3/p7a-05-home-stale-paused-after-5s.png) | [p8p-05-home-stale-paused-after-5s.png](asset-review/task-03-2-3/p8p-05-home-stale-paused-after-5s.png) |
| 6. TC18 Process Death (`am kill` → Recents, PID mới, khôi phục `food_006` qty 3) | [p7a-06-tc18-process-death-restored.png](asset-review/task-03-2-3/p7a-06-tc18-process-death-restored.png) | [p8p-06-tc18-process-death-restored.png](asset-review/task-03-2-3/p8p-06-tc18-process-death-restored.png) |

---

## 3. Bảng kiểm chứng cleanup giả và thật (`P3-01` & `P3-02`)

Ranh giới OS tại `scripts/firebase/tests/harness-isolation.test.mjs:15-130` được kích hoạt **trước khi dynamic-import** `harness-lifecycle.mjs` và `verify-review-findings.mjs` (monkey-patch `child_process.spawnSync` cho `taskkill`/`kill` và `process.kill`). Chỉ hai test chạy Firebase Emulator thật (`P2-01-04`, `P3-01-02`) mới mở khóa tạm thời trong `withRealOsKillAllowedForRealEmulator(...)`.

| Mã test | Loại chạy | Lỗi / Tình huống giả lập | Số lần gọi OS thật | Trạng thái process / cổng / `tmpDir` trước & sau | Kết quả |
|---|---|---|---|---|---|
| `P2-01-01` | Mô phỏng (mock) | `spawnImpl` giả nhưng thiếu `killProcessTreeImpl` giả | **0** | Reject trước khi spawn (0 process, 0 `tmpDir`) | **PASS** |
| `P2-01-02` | Mô phỏng (mock) | Stop thường, stop 2 lần, child đã thoát, exception giữa phiên, lỗi từ spy | **0** | Fake cleanup spy gọi đúng 1 lần; `tmpDir` dọn sạch sau stop thành công; lỗi spy không bị nuốt | **PASS** |
| `P2-01-03` | Mô phỏng (tripwire) | Kiểm tra `killProcessTree` trên cả `win32` và `linux` khi bật OS tripwire | **0** (bị chặn tại ranh giới OS) | Tripwire bắt trúng lời gọi OS giả lập cả Windows & POSIX; vòng đời mock gọi 0 lần OS thật | **PASS** |
| `P2-01-04` | **Firebase Emulator thật** | Vòng đời chuẩn qua `withOwnedIsolatedEmulator`, stop 2 lần an toàn | Chỉ cho PID của chính phiên (1 lần) | Trước: Emulator thật chạy trên cổng động + `tmpDir` tồn tại. Sau: CLI PID & DB PID đã thoát, cổng DB & Hub `FREE`, `tmpDir` đã xóa, Emulator ngoài (`9110`) nguyên vẹn | **PASS** |
| `P3-01-01` | Mô phỏng (mock) | (a) `assertStillOwned()` ném lỗi sau startup; (b) lỗi chính + lỗi cleanup cùng xảy ra | **0** | `stop()` được gọi **1 lần**; (b) lỗi gốc được ném ra nguyên vẹn với `err.cleanupError` gắn kèm | **PASS** |
| `P3-01-02` | **Firebase Emulator thật** | Chủ động ném `AssertionError` **sau startup** ngay bên trong `withOwnedIsolatedEmulator` | Chỉ cho PID của chính phiên (1 lần) | Trước: Emulator thật sống, DB PID & Hub lắng nghe, `tmpDir` tồn tại. Sau khi bắt lỗi: `stop()` chạy tự động 1 lần, CLI PID & DB PID thoát, cổng DB & Hub `FREE`, `tmpDir` bị xóa, Emulator ngoài nguyên vẹn | **PASS** |
| `P3-02-01` | Mô phỏng (mock) | `killProcessTree` trên `win32` & `linux`: `EACCES`, `EPERM`, `status=1`, `signal=SIGKILL`, child đã thoát (`status=128`+not found / `ESRCH`) | **0** | Child đã thoát trả `{ exited: true, alreadyExited: true }`; mọi lỗi thật (`EACCES`/`status=1`/signal) ném lỗi có mã & metadata chi tiết | **PASS** |
| `P3-02-02` | Mô phỏng (mock) | (a) `taskkill` trả `status=1` & `EACCES`; (b) process sống quá `cleanupTimeoutMs`; (c) 2 lời gọi `stop()` đồng thời; (d) retry sau khi lỗi được gỡ; (e) PID reuse | **0** | Khi `EACCES`/timeout: `stop()` **reject**, `stopped` giữ `false`, **`tmpDir` được bảo toàn** (không xóa sớm!), 2 `stop()` đồng thời gộp đúng 1 lần gọi; retry tiếp theo dọn sạch `tmpDir`; khi `isProcessIdentityMatch=false` (PID reuse) → **không dừng nhầm PID mới** | **PASS** |
| `P3-02-03` | Mô phỏng (mock) | Adapter thiếu trường, sai kiểu (`string`/`null`), mâu thuẫn (`processAdapter` + `spawnImpl`), và ghép bất đối xứng cả 2 chiều (fake spawn + default kill **và** default spawn + fake kill) | **0** | Mọi cấu hình lỗi bị từ chối ở `resolveProcessAdapter` với `0` lần spawn và `0` thư mục tạm tạo ra | **PASS** |
| `verify-review-findings.mjs` | **Firebase Emulator thật** | 8 kịch bản độc lập (DB port `49480`, Hub port `49481`, DB PID `2556`) | Chỉ cho PID của chính phiên | Sau hoàn tất 8/8: tiến trình DB PID `2556` thoát sạch, cổng `49480`/`49481` `FREE`, `tmpDir` và `fixtureDir` dọn sạch | **PASS** |

---

## 4. Lệnh thực tế, Android CLI, Android Skills, format, kiểm thử sau format và nhật ký sự cố

### 4.1. Android CLI & Android Skills đã sử dụng

- **Android CLI:** phiên bản `1.1.17123800` (launcher `1.0.16625370`, `C:\Users\hai.tran3\AppData\AndroidCLI\android.exe`, SDK `C:\Users\hai.tran3\AppData\Local\Android\Sdk`).
  - Các lệnh đã chạy thực tế (`exit=0` toàn bộ):
    - `android info`
    - `android skills list`
    - `android skills find testing` (tìm thấy `appfunctions`, `testing-setup`)
    - `android skills find firebase` (`No skills found matching 'firebase'` — đã dùng tài liệu Firebase chính thức và RTDB Emulator cục bộ)
    - `android sdk list`
    - `android emulator list` (`Pixel_7a`, `Pixel_8_Pro`)
    - `android emulator start --cold --headless Pixel_7a` / `Pixel_8_Pro`
    - `android docs search` (tra cứu hạn chế mạng nền Android & `ProcessLifecycleOwner`)
    - `android layout --device=<serial> --flat --full`
    - `android screen capture --device=<serial> --output=<path>`
    - `android analyze --analysis=basic,optimization app\build\outputs\apk\debug\app-debug.apk` (Uncompressed DEX `40,113,812` bytes / `38.26 MB`, `exit=0`)
    - `android analyze --analysis=basic,optimization app\build\outputs\apk\release\app-release-unsigned.apk` (Uncompressed DEX `6,416,356` bytes / `6.12 MB`, Heuristic Obfuscation `64.40%`, `exit=0`)
- **Android Skills đã đọc & áp dụng:**
  - `android-cli` (`C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md`): áp dụng cú pháp chuẩn `--device=`, `--output=`, khởi động AVD headless, kiểm tra layout cây UI, chụp màn hình và phân tích APK.
  - `testing-setup` (`C:\Users\hai.tran3\.gemini\config\skills\testing-setup\SKILL.md`): thiết kế phân tầng kiểm thử JVM (`FoodRepositoryImplTest`, `FoodDetailViewModelTest`), Compose UI (`ReviewFixesComposeTest`) và instrumented Firebase SDK thật (`FirebaseSdkEmulatorIntegrationTest`).
  - `systematic-debugging` & `verification-before-completion`: tái hiện và chứng minh nguyên nhân gốc bằng log + bytecode trước khi sửa; mọi kết luận PASS đều chạy lại sau lần sửa và format cuối cùng.

### 4.2. Kết quả Format & Toàn bộ Bộ Kiểm thử sau Format

| Hạng mục / Lệnh thực tế | Kết quả so với baseline Task 3.2.2 | Exit code | Trạng thái |
|---|---|---|---|
| `java -jar ...\momentbox-ktfmt-0.54.jar --kotlinlang-style --dry-run --set-exit-if-changed <20 .kt files>` (gồm cả 2 file mới untracked) | 20/20 `.kt` đạt chuẩn `ktfmt 0.54` | `0` | **PASS** |
| `npx --yes prettier@3.6.2 --print-width 110 --trailing-comma es5 --check <3 .mjs files>` | 3/3 `.mjs` đạt chuẩn `Prettier 3.6.2` | `0` | **PASS** |
| `codegraph sync "C:/BACKUP/IdeaProjects/UILoveFoodApp"` & `codegraph cycles "C:/BACKUP/IdeaProjects/UILoveFoodApp"` | Up-to-date, `0` circular imports | `0` | **PASS** |
| `node scripts/firebase/validate-seed.mjs --self-test` | **23/23** (baseline 23) | `0` | **PASS** |
| `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9110` | **18/18** (baseline 18) | `0` | **PASS** |
| `node --test scripts/firebase/tests/*.test.mjs` — Lượt 1 (`FOODAPP_TEST_EMULATOR_URL=http://127.0.0.1:9110`) | **49/49** (+5 test mới P3-01/P3-02 so với baseline 44) | `0` | **PASS** |
| `node --test scripts/firebase/tests/*.test.mjs` — Lượt 2 (liên tiếp) | **49/49** | `0` | **PASS** |
| `node scripts/firebase/verify-review-findings.mjs` | **8/8** (baseline 8; Emulator sở hữu cổng `49480`/`49481`, PID `2556`) | `0` | **PASS** |
| `.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue` | Debug & Release APK build thành công; **53/53 JVM unit tests** (+6 test mới P2-01 so với baseline 47); Lint **0 errors, 35 warnings** (đúng baseline) | `0` | **PASS** |
| `$env:ANDROID_SERIAL="emulator-5554"; .\gradlew.bat :app:connectedDebugAndroidTest` (`Pixel_7a` API 35) | **16/16** (+2 Compose, +1 Real Firebase SDK so với baseline 13) | `0` | **PASS** |
| `$env:ANDROID_SERIAL="emulator-5556"; .\gradlew.bat :app:connectedDebugAndroidTest` (`Pixel_8_Pro` API 36) | **16/16** (+2 Compose, +1 Real Firebase SDK so với baseline 13) | `0` | **PASS** |
| Kiểm tra bảo mật APK Debug vs Release (`dexdump` + Merged Manifest) | Debug: dùng `network_security_config` (`10.0.2.2`/`127.0.0.1` only), `usesCleartextTraffic=False`. Release: `network_security_config=False`, `usesCleartextTraffic=False`, **`0` tham chiếu** tới `useEmulator`/`onCacheHost`/`10.0.2.2`/`DebugEmulatorFirebaseConnectionController` trong package `Lcom/example/foodapp/*` | `0` | **PASS** |
| `git diff --check` | 0 lỗi whitespace/conflict marker (chỉ cảnh báo CRLF tiêu chuẩn Windows) | `0` | **PASS** |
| Live dual-AVD E2E (`run-live-avd-checks-323.mjs` trên `Pixel_7a` & `Pixel_8_Pro`) | 100% kịch bản A, B1–B4, C, D1–D4 đạt trên cả 2 AVD; 12/12 ảnh chụp đã kiểm tra | `0` | **PASS** |
| POSIX `killProcessTree` trên kernel Linux/macOS thật | Kiểm chứng qua unit/tripwire `platform: "linux"` trên host Windows, chưa chạy trên máy Linux/macOS thật | N/A | **NOT RUN** |

### 4.3. Nhật ký các lần thất bại trung gian và cách khắc phục

1. **JVM test `FoodRepositoryImplTest.p201_verifyOrderableFoodForCart_...` thất bại lần chạy đầu (`L1182`):** `verifyOrderableFoodForCart` trước đó await trên `menuSyncState` (biến đổi bất đồng bộ qua `combine(...).stateIn(...)`), nên ngay sau khi `startBoundedMenuResync` nâng `syncGenerationCounter`, collector đọc nhầm `Unverified(SYNC_TIMEOUT)` của thế hệ cũ. **Khắc phục:** await trực tiếp trên `_menuSyncState.first { ... }` trong khi coroutine `syncKeeper` giữ `menuSyncState`/`.info/connected` sống → chạy lại đạt **53/53 PASS**.
2. **Compose test `ReviewFixesComposeTest.p201_foodDetailRoute_blocksStaleUnverifiedAndOutOfStockCartWrites_andPreservesExistingCart` thất bại 2 lần liên tiếp (phát hiện 1 lỗi setup test + 1 lỗi UI thật):**
   - *Lần 1:* `ManagmentCart(context).insertItem(...)` gọi `Toast.makeText` trên luồng JUnit worker → `Can't toast on a thread that has not called Looper.prepare()`. **Khắc phục:** bọc bước chuẩn bị giỏ trong `composeTestRule.runOnUiThread { ... }`.
   - *Lần 2:* `Expected at most 1 node but found 2 nodes` cho chuỗi `Mất kết nối máy chủ thực đơn…`! Phát hiện **bug UI thật** trong `FoodDetailScreen.kt`: `MenuSyncBanner` và `NoticeBanner` bị dán trùng bên trong `Row` hiển thị giá tiền (`L209–L222`) bên cạnh bản chính dưới `Row`. **Khắc phục:** xóa bản trùng khỏi `Row`, chạy lại `ktfmt 0.54`, build lại Debug/Release + JVM + Lint + `connectedDebugAndroidTest` trên cả 2 AVD → **16/16 PASS** trên mỗi AVD (**32/32** tổng).
3. **Script kiểm thử live AVD thất bại sớm 2 lần do tham số CLI/chuỗi tiếng Việt:** (a) dùng nhầm `--serial` thay vì `--device=` / `--output=` cho `android.exe`; (b) chuỗi tìm kiếm tiếng Việt khác với `strings.xml` (`không còn phục vụ` và `Pizza đại tiệc thịt nướng`). **Khắc phục:** đối chiếu `--help` và `firebase-seed.json`, chạy lại hoàn chỉnh **100% PASS** trên cả 2 AVD.

---

## 5. Hướng dẫn chạy lại, xác nhận khôi phục/dọn dẹp, rủi ro còn lại và đánh giá sẵn sàng

### 5.1. Hướng dẫn chạy lại nhanh (Windows PowerShell)

1. **Chạy bộ Node & Firebase trên Emulator riêng (ví dụ cổng `9110`, tránh đụng cổng `9000`):**
   ```powershell
   $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
   $env:Path = "$env:JAVA_HOME\bin;$env:Path"
   $env:FOODAPP_TEST_EMULATOR_URL = "http://127.0.0.1:9110"
   # Khởi động RTDB Emulator tạm trên 127.0.0.1:9110 ở terminal riêng, sau đó:
   node scripts/firebase/validate-seed.mjs --self-test
   node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url $env:FOODAPP_TEST_EMULATOR_URL
   node --test scripts/firebase/tests/*.test.mjs
   node --test scripts/firebase/tests/*.test.mjs
   node scripts/firebase/verify-review-findings.mjs
   ```
2. **Chạy Gradle build, JVM test, lint và instrumented tests (seed riêng cổng `9000`):**
   ```powershell
   # Khởi động RTDB Emulator mặc định 127.0.0.1:9000 và seed:
   node scripts/firebase/import-seed-emulator.mjs --emulator-url http://127.0.0.1:9000
   .\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue
   # Chạy tuần tự từng AVD để tránh xung đột fixture trên cùng cổng 9000:
   $env:ANDROID_SERIAL = "emulator-5554"; .\gradlew.bat :app:connectedDebugAndroidTest
   node scripts/firebase/import-seed-emulator.mjs --emulator-url http://127.0.0.1:9000
   $env:ANDROID_SERIAL = "emulator-5556"; .\gradlew.bat :app:connectedDebugAndroidTest
   git diff --check
   ```

### 5.2. Xác nhận khôi phục seed, dọn tài nguyên và toàn vẹn file bảo vệ

- **Seed chuẩn trên Emulator `127.0.0.1:9000`:** Đã chạy `import-seed-emulator.mjs` trước khi dừng Emulator — `[PASS]` 100% `deepEqualNormalized` với `docs/seed/firebase-seed.json` (9 danh mục, 64 món ăn, 12 trường `StoreSettings`).
- **Tài nguyên phiên đã dọn sạch:**
  - `adb devices` trống (0 emulator đang chạy — đã tắt cả `Pixel_7a` và `Pixel_8_Pro`).
  - Toàn bộ cổng `9000`, `4000`, `4400`, `9110`, `4410` ở trạng thái **`FREE`**.
  - Đã xóa các file log tạm do Emulator sinh tại repo root (`database-debug.log`, `firebase-debug.log`).
  - Đã đặt lại `log.tag.FoodAppFirebase` về `INFO` và mở lại `FIREWALL_CHAIN_OEM_DENY_3` trước khi tắt AVD.
- **Toàn vẹn 5 file bảo vệ (SHA-256 trùng khớp 100% mốc đầu phiên):**
  - `app/google-services.json`: `1949BE0E3FC0AF0559248FBEB4EC229ACA642627DE207A7018D66979EAD12C2C`
  - `firebase.json`: `477AD94730497B2135B2B04FF471351D7F6243058DE2A12B4527C59738E10266`
  - `database.rules.json`: `F43D1B5F42A8C89557D1CD45E94BB325C992B7FAA25FB2F2498C80118636A568`
  - `docs/seed/firebase-seed.json`: `259B43E8111E30C835EF65CB7C17CB65AA9B79C0525295016073B767FA8F12C3`
  - `C:\BACKUP\FoodAppFirebaseBackups\foodapp-rtdb-backup-20261214-091357.json`: `9FDB17A6829332D2BF9F345E12796A40DAEB1076712299C2EE4E4B8C44864804`

### 5.3. Rủi ro còn lại

1. **Reflection nội bộ chỉ nằm trong `debug` (`DebugEmulatorFirebaseConnectionController`):** Nếu nâng phiên bản `firebase-database` làm đổi tên field `repo`/`connection` hoặc method `onCacheHost`, bước xóa `cachedHost` trong `debug` sẽ ghi cảnh báo log và rơi về `goOffline()`/`goOnline()` thuần (chưa có tác động tới `release`, nơi không chứa bất kỳ mã reflection hay emulator nào).
2. **Mạng yếu nhưng chưa rơi hẳn TCP trên mạng di động thật:** Khi chuyển vùng Wi-Fi ↔ 4G/5G với gói tin treo nhưng `.info/connected` chưa hạ ngay, người dùng bấm `Thêm vào giỏ` vẫn được bảo vệ bởi `verifyOrderableFoodForCart` (buộc round-trip máy chủ trong hạn 10s), tuy nhiên trải nghiệm chờ 3s–10s chỉ mới kiểm chứng trên Emulator và firewall AVD, chưa chạy trên thiết bị vật lý có SIM/Wi-Fi thật.
3. **POSIX `killProcessTree` trên Linux/macOS thật:** Chưa chạy thực tế trên kernel Linux/macOS (`NOT RUN` trên host Windows; mới xác minh logic qua mock `platform: "linux"`).
4. **Giỏ hàng tạm `CartList_v2` (SharedPreferences/TinyDB):** Vẫn giữ theo đúng phạm vi Task 3.2.x; chưa có tính năng đồng bộ giỏ hàng với Room Database và kiểm tra lại tồn kho/giá ở bước Checkout (thuộc phạm vi Task 4+).

### 5.4. Đánh giá riêng biệt: Sẵn sàng bắt đầu Task 4 vs Phát hành Production

- **Khả năng bắt đầu Task 4 (Room Cart / Auth / Checkout / Admin):** **SẴN SÀNG** (sau khi Codex xác nhận duyệt báo cáo này). Kiến trúc MVVM + Hilt, hợp đồng `FoodRepository`, phân tách `MenuSyncState` vs `StoreSettings`, bảo vệ ghi giỏ từ dữ liệu cũ, toàn bộ 53 JVM + 32 instrumented + 49 Node + 8 harness tests và bộ tài liệu kiểm chứng đều đã đạt chuẩn và sạch sẽ.
- **Khả năng phát hành Production:** **CHƯA SẴN SÀNG**. Dự án mới hoàn thành tầng đọc thực đơn và giỏ hàng tạm trên Emulator cục bộ; còn thiếu toàn bộ nghiệp vụ cốt lõi (Room Database cho giỏ hàng, Firebase Authentication & phân quyền `Roles`, luồng Checkout/đặt hàng/COD, kiểm thử thiết bị vật lý thật trên mạng thực tế, cấu hình ký số release signing, và triển khai Security Rules/dữ liệu lên Firebase production có kiểm soát).
