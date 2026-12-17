# Báo cáo Bàn giao Task 5.3 — Pending Cart Recovery & Test Stability

**Dự án:** `UILoveFoodApp` (`com.example.foodapp`)  
**Ngày hoàn thành:** 2026-12-17  
**Baseline Git (`HEAD`):** `20c1e18` *(working tree chưa commit/push, giữ nguyên để Codex independent review)*  
**Phạm vi:** Khắc phục triệt để **1 P1, 1 P2 và 2 P3** từ review độc lập Task 5.2 của Codex; bổ sung regression tests cố định trên JVM, Room SQLite thật và Firebase Auth/RTDB Emulator thật; chạy xác minh nguyên bản `CodexRoom52` (`3/3 PASS` trên cả API 35 và API 36), stress test 10 lượt liên tiếp cho từng test P3 trên cả 2 AVD và Live E2E. Không triển khai Task 6 (Checkout/Orders), không thay đổi Firebase Production.

---

## 1. Đối chiếu trạng thái từng phát hiện (P1, P2, P3)

| Mã | Mức độ | Tóm tắt phát hiện | Trạng thái | Bằng chứng xác minh chính |
|---|---|---|---|---|
| **P1-01** | **P1 (High)** | Khi `parkActiveGuestSessionForAccount()` gặp `StorageError` ở lúc merge conflict và lúc logout, giỏ Guest cũ vẫn ở trạng thái `ACTIVE`, khiến Guest sau logout hoặc tài khoản B sau khi mở lại DB nhận nhầm `PRIVATE_A` | **FIXED & VERIFIED** | `CartRepositoryImpl.claimAndMergeGuestCartToAccount` (commit `PENDING_MERGE` nguyên tử ngay trong transaction merge khi conflict), `CartIsolationLockStore` (journal bền vững bằng `SharedPreferences.edit(commit = true)`), `CartIsolationState.RecoveryRequired` khóa truy cập giỏ trên `ObserveActiveGuestCartUseCase`, `CodexRoom52#failedParkAndLogout` **PASS** trên API 35 & 36, `Task53PendingCartRecoveryRegressionTest` & `AuthSessionAndCartMergeInstrumentedTest#task53_p101_and_p201...` **PASS** |
| **P2-01** | **P2 (Medium)** | Hủy xung đột giỏ cũ `G1` (`discardPendingGuestCart`) xóa toàn bộ pending và đặt `mergeStatus = None` trong khi `G2` (`SECOND_GUEST`) chưa được park, rồi `startNewGuestSession(false)` lúc logout đánh dấu `G2` thành `ENDED` làm mất khả năng truy cập | **FIXED & VERIFIED** | Park `activeGuest` vào `PENDING_MERGE` trước khi trả conflict khi đã có pending cũ; `discardPendingGuestCart(guestSessionId)` chỉ hủy đúng 1 phiên mục tiêu rồi tiếp tục xử lý hàng đợi còn lại; `rotateGuestOnLeavingSessionLocked` cho `Customer` luôn gọi `parkActiveGuestSessionForAccount(..., startFreshGuest = true)`; `CodexRoom52#secondGuestAfterDiscard` **PASS** trên API 35 & 36, regression test nhiều pending (G1 price conflict + G2 bình thường + G3 overflow 99) **PASS** |
| **P3-01** | **P3 (Low)** | `FirebaseSdkEmulatorIntegrationTest.kt:270` kiểm tra `canAddCurrentFoodToCart()` khi mới chờ menu mà chưa chờ `isDraftSessionReady` (và `storeSettingsState`) | **FIXED & VERIFIED** | Bổ sung chờ `storeSettingsState` (`Success`) và `isDraftSessionReady.first { it }` tại các điểm `canAddCurrentFoodToCart()` ở dòng 270, 574 và 732; lặp **10/10 PASS** liên tiếp trên `Pixel_7a` API 35 và **10/10 PASS** trên `Pixel_8_Pro` API 36 |
| **P3-02** | **P3 (Low)** | `CartScreenAndNavigationComposeTest.kt:297` (`tc03_04`) timeout 5 giây khi chờ món đầu tiên ghi vào Room trên API 36 | **FIXED & VERIFIED** | Đồng bộ đầy đủ `detailVm.isDraftSessionReady && detailVm.canAddCurrentFoodToCart()`, cuộn tới `detail_note_input`, kiểm tra `assertIsEnabled()`, chờ `detailVm.note.value` khớp, gọi `dismissImeAndWaitHidden()` trước khi click nút Thêm (`FooterSection` có `Modifier.imePadding()`), xác nhận `assertIsEnabled()`; lặp **10/10 PASS** liên tiếp trên `Pixel_7a` API 35 và **10/10 PASS** trên `Pixel_8_Pro` API 36 |

---

## 2. Công cụ, Android CLI, Android Skills & CodeGraph đã sử dụng

- **CodeGraph (tuân thủ `AGENTS.md`):**
  - Khảo sát trước khi sửa: `codegraph explore "UserSessionManager CartRepositoryImpl CartDao GuestSessionEntity FirebaseSdkEmulatorIntegrationTest CartScreenAndNavigationComposeTest"`.
  - Xác minh sau sửa: `codegraph sync` (exit `0`), `codegraph cycles` (exit `0`, `[OK] No circular imports found`).
- **Android CLI (`1.1.17205650`):**
  - `android --version` → `1.1.17205650`, `android info`, `android skills list`.
  - `android emulator start Pixel_7a` & `android emulator start Pixel_8_Pro` (chạy tuần tự, dọn sạch sau kiểm thử).
  - `android analyze --analysis=basic,optimization app\build\outputs\apk\debug\app-debug.apk` → exit `0` (`logs/android-analyze-debug.log`).
  - `android analyze --analysis=basic,optimization app\build\outputs\apk\release\app-release-unsigned.apk` → exit `0` (`logs/android-analyze-release.log`).
- **Android Skills đã đọc và áp dụng:**
  - `android-cli`: quản lý AVD, phân tích APK, xác minh trực quan từng ảnh chụp E2E.
  - `testing-setup`: phân tách tầng unit test (JVM fakes), database test (Room SQLite thật trên tệp) và Compose UI synchronization theo trạng thái thực tế không dùng sleep tùy ý.

---

## 3. Root Cause, Thiết kế phục hồi StorageError & Xử lý nhiều Pending Cart

### 3.1. P1-01 — Cơ chế bảo vệ 2 tầng (Atomic Claim-and-Merge + Durable Recovery Lock)

- **Root cause:**
  1. Ở Task 5.2, `UserSessionManager` gọi `mergeGuestCartToAccount` (tạo transaction 1, rollback giữ `ACTIVE` khi gặp conflict) rồi mới gọi riêng `parkActiveGuestSessionForAccount` (transaction 2) và bỏ qua kết quả `StorageError` tại `UserSessionManager.kt:819–825` và `1035–1046`.
  2. Khi `parkActiveGuestSessionForAccount` thất bại ở cả lúc conflict lẫn lúc logout, phiên `g` vẫn mang `state = 'ACTIVE'`, nên `repo.getActiveGuestOwner()` trả lại `g` sau logout và B đăng nhập sau khi mở lại DB gộp luôn `PRIVATE_A`.
- **Giải pháp 2 tầng:**
  - **Tầng 1 — Ràng buộc ownership nguyên tử ngay trong transaction merge (`CartRepository.claimAndMergeGuestCartToAccount` & `CartRepositoryImpl`):**
    - Tách logic nội bộ `mergeGuestCartToAccountInternal(..., parkActiveSessionOnConflict: Boolean)`. Hàm `mergeGuestCartToAccount` giữ nguyên chữ ký 3 tham số và hành vi thuần (tương thích 100% với `RoomCartInstrumentedTest`, `CodexSession51`, `CodexSession52`).
    - `UserSessionManager` gọi `claimAndMergeGuestCartToAccount` (`parkActiveSessionOnConflict = true`). Bên trong **một Room transaction duy nhất**, toàn bộ `guestItems` được kiểm tra hợp lệ (`isValidLineQuantity`, `rejectOnPriceConflict`, giới hạn `1..99`) **trước** khi ghi bất kỳ dòng `cart_items` nào.
    - Nếu phát hiện xung đột khi phiên còn `ACTIVE`, transaction **commit trực tiếp `markGuestSessionPendingMerge(sessionId, targetOwnerKey)`** (`state = 'PENDING_MERGE'`, `active_slot = NULL`, `pending_target_owner_key = 'user:<uid>'`) mà **không sửa bất kỳ dòng `cart_items` và không ghi `guest_cart_merges` receipt nào**. Nhờ đó không còn khoảng hở 2 transaction giữa phát hiện xung đột và khóa chủ sở hữu.
  - **Tầng 2 — Khóa cô lập bền vững ngoài SQLite (`CartIsolationLockStore` + `CartIsolationState.RecoveryRequired`) cho lỗi Room kéo dài hoặc crash giữa Auth sign-out và Room:**
    - Bổ sung `app/src/main/java/com/example/foodapp/domain/session/CartIsolationLockStore.kt` (`SharedPrefsCartIsolationLockStore` inject qua `DatabaseModule`, ghi đồng bộ `prefs.edit(commit = true)` để sống sót qua process death/crash ngay cả khi SQLite đang lỗi không ghi được).
    - Trước `authRepository.signOut()` (trong `signOut()` và `handleSessionExpiredInternal()`), nếu chưa có khóa phục hồi từ tài khoản trước đó, lưu đồng bộ `ownerKey` của tài khoản đang rời phiên vào `CartIsolationLockStore`. **Bất biến quan trọng:** không bao giờ ghi đè `ownerToIsolate` đang tồn tại khi một tài khoản khác (như B) đăng xuất trong lúc DB vẫn đang lỗi.
    - Khi `parkActiveGuestSessionForAccount` trả `StorageError` lúc logout và trong Room vẫn còn phiên `ACTIVE` (hoặc không đọc được): Auth sign-out vẫn hoàn tất (`UserSessionState.Guest`), đồng thời `_cartIsolationState` giữ `CartIsolationState.RecoveryRequired(ownerToIsolate = A)`.
    - `ObserveActiveGuestCartUseCase` kết hợp `combine(sessionState, cartIsolationState)`: khi ở `Guest + RecoveryRequired`, phát ngay `ActiveGuestCartState.ReadError` (`activeOwner = null`, `badge = 0`, `isOwnerCurrentlyAllowed = false`, `resolveCurrentLiveCartOwner = Unavailable`) — khóa hoàn toàn Guest UI khỏi giỏ chưa cô lập, và khi bấm Retry (`retry()`) sẽ gọi `attemptCartIsolationRecovery()` trước khi làm mới giỏ.
    - Mọi lượt khởi động (`AuthState.Unauthenticated`), `onAppForegrounded()`, hoặc `mergeOwnedPendingAndActiveGuestCartsLocked` đều chạy `recoverCartIsolationLocked()` trước khi đụng vào giỏ Guest: nếu DB đã phục hồi thì park bền vững giỏ của A sang `PENDING_MERGE` + mở Guest mới sạch + xóa khóa; nếu DB vẫn lỗi thì tuyệt đối chặn tài khoản khác (B) không được đọc/gộp/hủy giỏ của A.
- **Room schema & migration:** Giữ nguyên **Room schema v3** (`guest_sessions` đã có đủ `state`, `active_slot` unique index và `pending_target_owner_key` index từ Task 5.2, không cần nâng version mới; giữ nguyên `MIGRATION_1_2` và `MIGRATION_2_3` non-destructive).

### 3.2. P2-01 — Xử lý hàng đợi nhiều Pending Cart theo đúng `(UID, guestSessionId)`

- **Root cause:**
  1. Khi tài khoản A đã có `G1` (`PENDING_MERGE`) và đăng nhập lại với giỏ Guest mới `G2` (`ACTIVE`), `mergeOwnedPendingAndActiveGuestCartsLocked` gặp xung đột ở `G1` và return sớm, bỏ mặc `G2` ở trạng thái `ACTIVE`.
  2. `discardPendingGuestCart()` duyệt xóa toàn bộ `ownedPending` rồi gán cứng `mergeStatus = GuestCartMergeStatus.None`, không tiếp tục xử lý `G2`.
  3. Khi A đăng xuất với `mergeStatus = None`, `rotateGuestOnLeavingSessionLocked` gọi `startNewGuestSession(clearPreviousItems = false)` đánh dấu `G2` thành `ENDED`, làm mất hoàn toàn quyền truy cập vào `SECOND_GUEST`.
- **Giải pháp (`UserSessionManager.kt`):**
  1. Trong `mergeOwnedPendingAndActiveGuestCartsLocked`: nếu `pendingForAccount.isNotEmpty() && activeGuest != null`, gọi `parkActiveGuestSessionForAccount(targetAccount, startFreshGuest = false)` **ngay trước** vòng lặp merge để ràng buộc bền vững `G2` vào hàng đợi `PENDING_MERGE` của A trước khi có bất kỳ xung đột nào từ `G1` được trả về (nếu park lỗi thì bật khóa `RecoveryRequired`).
  2. `discardPendingGuestCart(guestSessionId: String? = null)` xác định **duy nhất 1 phiên mục tiêu** (ưu tiên tham số truyền vào → `guestSessionId` đang hiển thị trong `Conflict`/`Failed` → phần tử đầu hàng đợi), chỉ gọi `discardPendingGuestSessionForAccount` cho đúng phiên đó, sau đó **gọi tiếp `mergeOwnedPendingAndActiveGuestCartsLocked`** để tự động gộp giỏ hợp lệ tiếp theo (`G2`) hoặc chuyển thẳng sang xung đột kế tiếp (`G3`) — không bao giờ đặt `None` khi còn giỏ chờ.
  3. `retryGuestCartMerge(acceptPriceChanges = true)` truyền `acceptPriceChangesOnlyForSessionId = currentConflictSessionId` để chỉ chấp nhận đổi giá cho đúng phiên người dùng vừa xác nhận; các giỏ kế tiếp vẫn được kiểm tra giá nghiêm ngặt (`rejectOnPriceConflict = true`).
  4. `rotateGuestOnLeavingSessionLocked` đối với `UserSessionState.Customer` **luôn** dùng `parkActiveGuestSessionForAccount(previousState.cartOwner, startFreshGuest = true)` (nếu giỏ active trống thì đánh dấu `ENDED` và tạo Guest mới sạch; nếu có món thì luôn park `PENDING_MERGE` cho đúng UID, không bao giờ âm thầm đánh dấu `ENDED`).

### 3.3. P3-01 & P3-02 — Đồng bộ kiểm thử Android ổn định

- **P3-01 (`FirebaseSdkEmulatorIntegrationTest.kt`):** Bổ sung chờ `detailVm.storeSettingsState.filterIsInstance<StoreSettingsUiState.Success>().first()` và `detailVm.isDraftSessionReady.first { it }` trước các khẳng định `canAddCurrentFoodToCart()` tại dòng 270 (`p201_realFirebaseSdk_rejectsFractionalFoodPriceAndStoreSettingsFeeBlocksCartAndRecovers`), dòng 574 (`p201_realFirebaseSdk_controlledDisconnect...`) và dòng 732 (`p301_realFirebaseSdk_dualCategoryAndFoodsError...`).
- **P3-02 (`CartScreenAndNavigationComposeTest.kt`):** Trong `tc03_04_homeToDetailToCart_noteMergeLiveBadgeSingleTopAndBackStack`, chờ `detailVm.isDraftSessionReady.value && detailVm.canAddCurrentFoodToCart()` sau khi điều hướng tới Detail; với mỗi thao tác nhập ghi chú, cuộn tới `detail_note_input`, xác nhận `assertIsEnabled()`, chờ `detailVm.note.value` cập nhật đúng chuỗi, gọi `dismissImeAndWaitHidden()` để kết thúc hoạt ảnh `imePadding()` trên `FooterSection`, xác nhận nút Thêm `assertIsEnabled()` rồi mới click. Không tăng timeout, không dùng `delay`/`sleep` tùy ý.

---

## 4. Kết quả kiểm thử thực tế (Trước / Sau, Stress 10 lượt & Lỗi trung gian)

### 4.1. Bằng chứng trước khi sửa (Baseline Codex review-task-05-2)
- `CodexRoom52` trước sửa: **`1/3 PASS`** trên cả `Pixel_7a` API 35 và `Pixel_8_Pro` API 36:
  - `failedParkAndLogout`: **FAIL** (`StorageError during park: loggedOut=[PRIVATE_A] B=[PRIVATE_A]`)
  - `secondGuestAfterDiscard`: **FAIL** (`After discard: status=None activeG2=true account=[PRIVATE_A] after relogin=[PRIVATE_A] pending=0`)
  - `discardAsBRevised`: **PASS**
- `CodexSession52` trước sửa: **`1/1 PASS`** (`baseline/TEST-CodexSession52-before.xml`).

### 4.2. Các lỗi trung gian đã phát hiện và khắc phục trong quá trình làm việc
1. **Lỗi biên khi B đăng xuất trong lúc khóa phục hồi của A đang hoạt động** (phát hiện bởi `Task53PendingCartRecoveryRegressionTest`): `signOut()` ban đầu ghi đè `lockStore` bằng `user:uid_b`. Đã sửa bất biến không ghi đè khóa `RecoveryRequired` hiện có → toàn bộ **150/150 JVM tests PASS**.
2. **4 cảnh báo Lint mới (`UseKtx` + `ApplySharedPref`)** trên `SharedPrefsCartIsolationLockStore`: đã chuyển sang `androidx.core.content.edit(commit = true)` kèm `@SuppressLint("ApplySharedPref")` có chú thích lý do kỹ thuật → trở về đúng **0 errors, 41 warnings** (0 cảnh báo mới).
3. **`verify-review-findings.mjs` quá thời gian ở `P2-01-04` khi chạy song song cùng Gradle build/R8:** chạy độc lập sau khi Gradle xong đạt **8/8 PASS**.
4. **Gọi `dismissImeAndWaitHidden()` bên trong `AlertDialog` (`cart_edit_note_input`) làm timeout trên API 35** vì `AlertDialog` thuộc cửa sổ riêng khác `activity.window.decorView`: đã gỡ lời gọi thừa trong dialog (chỉ giữ trên `FoodDetailScreen`) → **62/62 PASS** và **10/10 PASS** stress trên cả hai AVD.
5. **Chạm file `SharedPreferences` giữa test độc lập `task53_p101_and_p201` và singleton `globalSessionManager` trên thiết bị dirty API 36:** đã bổ sung tham số `prefsName` mặc định `"foodapp_cart_isolation_lock"` trên `SharedPrefsCartIsolationLockStore` để test dùng file prefs cô lập `"task53_lock_<suffix>"` (và xóa trong `finally`) → dirty-device check **PASS** và clean **62/62 PASS** trên cả hai AVD.

### 4.3. Tổng hợp kết quả cuối cùng (sau khi format toàn bộ mã nguồn)

| Hạng mục kiểm thử | Baseline / Mục tiêu | Kết quả thực tế | Exit code | Bằng chứng lưu trữ |
|---|---|---|---|---|
| `:app:assembleDebug` & `:app:assembleRelease` | PASS | **PASS** | `0` | `logs/android-analyze-debug.log`, `logs/android-analyze-release.log` |
| Release Emulator Audit | 0 forbidden hits | **PASS** (`buildConfig=0`, `manifest=0`) | `0` | `verification-summary.log` |
| `:app:testDebugUnitTest --rerun` | ≥ 146/146 | **150/150 PASS** (+4 test Task 5.3) | `0` | `xml/jvm/` |
| `:app:lintDebug` | 0 errors, 41 warnings | **0 errors, 41 warnings** (0 cảnh báo mới) | `0` | `app/build/reports/lint-results-debug.sarif` |
| **`CodexRoom52` (nguyên bản — API 35)** | **3/3 PASS** | **3/3 PASS** (`failedParkAndLogout`, `secondGuestAfterDiscard`, `discardAsBRevised`) | `0` | `xml/codex/TEST-CodexRoom52-api35.xml` |
| **`CodexRoom52` (nguyên bản — API 36)** | **3/3 PASS** | **3/3 PASS** (`failedParkAndLogout`, `secondGuestAfterDiscard`, `discardAsBRevised`) | `0` | `xml/codex/TEST-CodexRoom52-api36.xml` |
| `CodexSession52` (nguyên bản — JVM) | 1/1 PASS | **1/1 PASS** | `0` | `xml/codex/TEST-CodexSession52.xml` |
| `CodexSession5` / `CodexGuest41` / `CodexGuest412` | 6/6, 3/3, 4/4 | **6/6, 3/3, 4/4 PASS** | `0` | `xml/codex/` |
| `CodexSession51` (nguyên bản — JVM) | 4/5 *(precondition cũ dòng 126)* | **4/5 PASS** *(giữ nguyên XML gốc; đã được thay bằng `CodexRoom52#discardAsBRevised` PASS)* | `1` | `xml/codex/TEST-CodexSession51.xml` |
| Firebase Validator (`--self-test`) | 23/23 PASS | **23/23 PASS** | `0` | `logs/validator.log` |
| Verification Harness (`verify-review-findings.mjs`) | 8/8 PASS | **8/8 PASS** | `0` | `logs/harness.log` |
| Emulator Acceptance (`verify-emulator-acceptance.mjs`) | 18/18 PASS | **18/18 PASS** | `0` | `logs/acceptance.log` |
| Node Firebase Suites (Run 1 & Run 2) | 58/58 × 2 | **58/58 PASS × 2** | `0` / `0` | `logs/node-run1.log`, `logs/node-run2.log` |
| Codex `newAddress.mjs` (Auth ID token thật) | PASS | **PASS** | `0` | `logs/newAddress.log` |
| `Pixel_7a` (API 35) Full Clean Suite | ≥ 61/61 | **62/62 PASS** (+1 test Task 5.3) | `0` | `xml/api35/TEST-Pixel_7a(AVD) - 15.xml` |
| `Pixel_7a` (API 35) **Stress 10 lượt P3-01 & P3-02** | 10/10 & 10/10 | **P3-01: 10/10 PASS · P3-02: 10/10 PASS** | `0` | `logs/stress-p3-api35.log` |
| `Pixel_7a` (API 35) Live E2E & Dirty Device | PASS | **PASS** (3 ảnh kiểm tra trực quan + dirty `exit=0`) | `0` | `screenshots/pixel7a_api35/`, `logs/e2e-api35.log` |
| `Pixel_8_Pro` (API 36) Full Clean Suite | ≥ 61/61 | **62/62 PASS** (+1 test Task 5.3) | `0` | `xml/api36/TEST-Pixel_8_Pro(AVD) - 16.xml` |
| `Pixel_8_Pro` (API 36) **Stress 10 lượt P3-01 & P3-02** | 10/10 & 10/10 | **P3-01: 10/10 PASS · P3-02: 10/10 PASS** | `0` | `logs/stress-p3-api36.log` |
| `Pixel_8_Pro` (API 36) Live E2E & Dirty Device | PASS | **PASS** (3 ảnh kiểm tra trực quan + dirty `exit=0`) | `0` | `screenshots/pixel8pro_api36/`, `logs/e2e-api36.log` |
| Format & Static (`ktfmt`, `git diff --check`, `codegraph`) | Exit 0 | **PASS** (`ktfmt=0`, `git diff --check=0`, `codegraph sync=0`, `cycles=0`) | `0` | `verification-summary.log` |

---

## 5. Danh sách file thay đổi, Patch & Kiểm toán SHA-256

Chi tiết SHA-256 trước/sau của đủ 10 file Task 5.3 lưu tại `docs/asset-review/task-05-3/sha256-audit.txt`.  
Patch riêng Task 5.3 lưu tại `docs/asset-review/task-05-3/task-05-3-only.patch` (**10 diff** gồm đủ 8 file sửa + 2 file mới, 100% header tương đối `PATCH_HEADER_ABS_HITS=0`, đã xác minh `git apply --reverse --check` = **`exit 0`**).

### File thêm mới (2 file mã + bộ bằng chứng)
- `app/src/main/java/com/example/foodapp/domain/session/CartIsolationLockStore.kt` *(định nghĩa `CartIsolationState`, `CartIsolationLockStore`, `InMemoryCartIsolationLockStore`, `SharedPrefsCartIsolationLockStore`)*
- `app/src/test/java/com/example/foodapp/domain/session/Task53PendingCartRecoveryRegressionTest.kt` *(4 regression test JVM cho P1-01 & P2-01)*
- `docs/task-05-3-review-fixes-report.md` và thư mục bằng chứng `docs/asset-review/task-05-3/`

### File chỉnh sửa (8 file)
- `app/src/main/java/com/example/foodapp/di/DatabaseModule.kt` *(cung cấp `@Singleton CartIsolationLockStore`)*
- `app/src/main/java/com/example/foodapp/domain/repository/CartRepository.kt` *(thêm `claimAndMergeGuestCartToAccount` với default tương thích ngược)*
- `app/src/main/java/com/example/foodapp/data/repository/CartRepositoryImpl.kt` *(triển khai `mergeGuestCartToAccountInternal` pre-validate và commit `PENDING_MERGE` nguyên tử khi conflict)*
- `app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt` *(tích hợp `CartIsolationLockStore`, `cartIsolationState`, `attemptCartIsolationRecovery`, park `activeGuest` trước conflict khi có hàng đợi cũ, `discardPendingGuestCart` theo từng phiên rồi tiếp tục hàng đợi, `retryGuestCartMerge` theo từng phiên, `rotateGuestOnLeavingSessionLocked` không đánh dấu `ENDED` giỏ có dữ liệu)*
- `app/src/main/java/com/example/foodapp/domain/usecase/ObserveActiveGuestCartUseCase.kt` *(khóa giỏ Guest khi `CartIsolationState.RecoveryRequired`, kích hoạt phục hồi khi bấm `retry()`)*
- `app/src/androidTest/java/com/example/foodapp/data/FirebaseSdkEmulatorIntegrationTest.kt` *(P3-01: chờ đầy đủ `storeSettingsState` và `isDraftSessionReady`)*
- `app/src/androidTest/java/com/example/foodapp/feature/CartScreenAndNavigationComposeTest.kt` *(P3-02: đồng bộ `isDraftSessionReady`, `canAddCurrentFoodToCart()`, `note`, `dismissImeAndWaitHidden()` trước khi click Thêm)*
- `app/src/androidTest/java/com/example/foodapp/feature/AuthSessionAndCartMergeInstrumentedTest.kt` *(bổ sung `task53_p101_and_p201_realRoomSqlite_storageErrorRecoveryCrashJournalAndMultiPendingQueue` trên Room SQLite + SharedPreferences + Auth Emulator thật)*

---

## 6. Ảnh bằng chứng Live E2E (đã kiểm tra trực quan)

- **`Pixel_7a` (API 35):**
  - `docs/asset-review/task-05-3/screenshots/pixel7a_api35/01_two_client_address_single_default.png`
  - `docs/asset-review/task-05-3/screenshots/pixel7a_api35/02_admin_dashboard_active.png`
  - `docs/asset-review/task-05-3/screenshots/pixel7a_api35/03_admin_revoked_live_to_home.png`
- **`Pixel_8_Pro` (API 36):**
  - `docs/asset-review/task-05-3/screenshots/pixel8pro_api36/01_two_client_address_single_default.png`
  - `docs/asset-review/task-05-3/screenshots/pixel8pro_api36/02_admin_dashboard_active.png`
  - `docs/asset-review/task-05-3/screenshots/pixel8pro_api36/03_admin_revoked_live_to_home.png`

---

## 7. Dọn dẹp tài nguyên, Rủi ro còn lại & Đánh giá sẵn sàng cho Task 6

- **Dọn dẹp tài nguyên:** Đã dừng sạch toàn bộ AVD (`qemuLeft=0`) và Firebase Emulator (`portsLeft=0` trên các port `9000`, `9099`, `4000`, `4400`, `4500`). Không có mật khẩu, token hay đường dẫn cá nhân trong báo cáo, log, XML và patch (`SECRET_OR_PERSONAL_PATH_LEAKS=0`, `PATCH_HEADER_ABS_HITS=0`).
- **Rủi ro còn lại:**
  - Bộ test Node `P2-01-04` có ngưỡng cleanup 5000ms nên khi chạy đồng thời với build Gradle/R8 nặng CPU có thể chậm quá ngưỡng; khi chạy tuần tự/độc lập đạt ổn định 58/58 × 2 và Harness 8/8.
  - 41 cảnh báo Lint đều là cảnh báo kế thừa từ các giai đoạn trước, không phát sinh lỗi hay cảnh báo mới.
- **Đánh giá sẵn sàng:** Toàn bộ 1 P1, 1 P2 và 2 P3 của Task 5.3 đã được xử lý triệt để ở nguyên nhân gốc, `CodexRoom52` đạt **3/3 PASS** trên cả API 35 và API 36, stress test P3 đạt **10/10** trên cả hai AVD, toàn bộ JVM (150/150), Instrumented (62/62 × 2), Lint (0 errors, 41 warnings) và Firebase suites đều PASS. **Đủ điều kiện chuyển sang independent code review của Codex để chốt giai đoạn Authentication trước khi triển khai Task 6 (Checkout & Orders).**
