# Báo cáo Bàn giao Task 5.5 — Cart Isolation & Session Race Fixes

- **Dự án:** `UILoveFoodApp` (`com.example.foodapp`)
- **Phạm vi:** Sửa triệt để **1 P1, 1 P2 và 1 P3** được Codex phát hiện sau independent code review Task 5.4, bổ sung regression test chính thức (JVM + Room SQLite thật + Android `SharedPreferences` thật), chạy đầy đủ bộ kiểm thử Codex và kiểm thử hồi quy trên 2 AVD.
- **Trạng thái Git:**
  - Giữ nguyên `HEAD = a6f02e0` (không commit, không push, không reset, không thay đổi lịch sử Git).
  - Bảo toàn toàn bộ thay đổi chưa commit của Task 5.4 và bổ sung thay đổi Task 5.5 trong working tree để Codex review độc lập.
- **Công cụ & Android Skills đã sử dụng thực tế:**
  - **CodeGraph:** `codegraph explore "UserSessionManager CartIsolationLockStore CartRepositoryImpl discardPendingGuestCart signOut"`, `codegraph explore "CartIsolationState SessionStateProvider"`, `codegraph sync` (exit `0`), `codegraph cycles` (exit `0`, `[OK] No circular imports found`).
  - **Android CLI (`1.1.17205650`):** `android --version`, `android info`, `android skills list`, `android analyze --analysis=basic,optimization` cho `app-debug.apk` (exit `0`) và `app-release-unsigned.apk` (exit `0`), `android screen capture` cho toàn bộ 12 ảnh Live E2E trên 2 AVD.
  - **Android Skills đã đọc & áp dụng:** `android-cli` (kiểm tra môi trường SDK/AVD, phân tích APK, chụp màn hình Live E2E và duyệt trực quan toàn bộ PNG) và `testing-setup` (tách biệt bộ test chuẩn với test Codex, kiểm thử Room SQLite & SharedPreferences thật, không dùng sleep che race condition).
  - **Firebase CLI & Local Emulator Suite:** Auth Emulator (`127.0.0.1:9099`) và RTDB Emulator (`127.0.0.1:9000`); tuyệt đối không chạm Firebase Production.

---

## 1. Phân tích Root Cause, Giải pháp & File thay đổi

### 1.1. P1-01 — Lộ giỏ khi process bị gián đoạn trong lúc đăng xuất (`UserSessionManager.kt`)

- **Root Cause:**
  1. Trong `UserSessionManager.signOut()` (Task 5.4), `authRepository.signOut()` được gọi **trước** `rotateGuestOnLeavingSessionLocked(previousState)`. Đồng thời, nhánh ghi khóa phục hồi trước `authRepository.signOut()` bỏ qua ghi lại khóa khi `_cartIsolationState.value` đang là `RecoveryRequired`.
  2. Khi cả Room và `SharedPreferences` từng cùng lỗi lúc `signIn(A)` (khóa `RecoveryRequired(A)` chỉ tồn tại trên RAM), rồi Room phục hồi trước lúc `signOut()`, nếu tiến trình bị ngắt ngay sau khi `authRepository.signOut()` xóa phiên Firebase Auth nhưng trước khi `rotateGuestOnLeavingSessionLocked()` kịp chạy, giỏ `ACTIVE` chứa `PRIVATE_A` vẫn còn nguyên trong Room trong khi Auth đã chuyển sang `null` (Guest) và đĩa không có khóa phục hồi. Khi khởi động lại, Guest/B nhìn thấy khóa `Clear` và đọc được `PRIVATE_A`.
  3. Cửa sổ tương tự tồn tại ở các nhánh hết hạn phiên (`handleSessionExpiredInternal`, `reconcileStaleAuthCompletionLocked`, `verifyAndActivateUserLocked` khi `reloadCurrentUser` báo `SessionExpired`).
- **Giải pháp:**
  - Đảo thứ tự trong `signOut()`, `handleSessionExpiredInternal()`, `reconcileStaleAuthCompletionLocked()` và nhánh reload hết hạn của `verifyAndActivateUserLocked()`: luôn gọi `rotateGuestOnLeavingSessionLocked(...)` **trước** `authRepository.signOut()`.
  - Trong `rotateGuestOnLeavingSessionLocked()`, kiểm tra `_cartIsolationState.value !is CartIsolationState.Clear` ngay đầu hàm và gọi `recoverCartIsolationLocked()`.
  - Trong `recoverCartIsolationLocked()` (nhánh `RecoveryRequired(owner)`): luôn gọi `persistCartIsolationLockLocked(owner)` rồi gọi ngay `cartRepository.parkActiveGuestSessionForAccount(targetOwner = owner, startFreshGuest = true)`. Nhờ vậy:
    - Nếu Room đã phục hồi (dù `lockStore` vẫn trả `false`): giỏ `PRIVATE_A` được chuyển nguyên tử sang `PENDING_MERGE` gắn `user:<uid>` và tạo giỏ Guest mới rỗng **trước khi** Auth bị xóa.
    - Nếu `lockStore` đã phục hồi (dù Room vẫn lỗi): khóa `user:<uid>` được commit bền vững xuống đĩa **trước khi** Auth bị xóa, đồng thời `authRepository.signOut()` vẫn hoàn tất an toàn để không kẹt đăng nhập.
    - Sau restart hoặc reopen Room SQLite, Guest và tài khoản `B` không thể truy cập giỏ của `A`, còn `A` đăng nhập lại vẫn phục hồi và gộp đúng một lần.

### 1.2. P2-01 — Discard vẫn xóa giỏ sau khi chuyển tài khoản (`UserSessionManager.kt`, `CartRepository.kt`, `CartRepositoryImpl.kt`)

- **Root Cause:**
  1. Trong `discardPendingGuestCart()`, UID và `transitionGeneration` chỉ được kiểm tra một lần đầu trước khi gọi `cartRepository.getPendingGuestOwnersForAccount(...)`.
  2. Vì `signIn()`/`signOut()` tăng `transitionGeneration` và cập nhật trạng thái FirebaseAuth SDK trước khi chờ `transitionMutex`, nếu `discardPendingGuestCart()` tạm dừng tại bất kỳ suspend point nào (`getPendingGuestOwnersForAccount`, `lookupActiveGuestOwnerSafely`, `parkActiveGuestSessionForAccount`, v.v.) trong lúc `signIn(B)` hoặc `signOut()` chạy đồng thời, thao tác cũ tiếp tục gọi `discardPendingGuestSessionForAccount(...)` rồi xóa mất giỏ chờ của `A` và trả `Success(Unit)`.
  3. `CartRepositoryImpl.discardPendingGuestSessionForAccount(...)` chưa có predicate kiểm tra hợp lệ phiên trước khi commit giao dịch SQLite.
- **Giải pháp:**
  - Thêm hàm kiểm tra đồng bộ `isCustomerSessionStillValid(expectedUid, expectedGen)` trong `UserSessionManager` kiểm tra đồng thời 3 điều kiện: `transitionGeneration.get() == expectedGen`, `_sessionState.value` vẫn là `Customer` đúng `expectedUid`, và `authRepository.currentUser()?.uid == expectedUid`.
  - Trong `discardPendingGuestCart()`, kiểm tra lại `isDiscardStillValid()` tại **mọi suspend point** (ngay khi vào lock, sau `getPendingGuestOwnersForAccount`, sau `lookupActiveGuestOwnerSafely`, sau `parkActiveGuestSessionForAccount`, sau lần đọc lại pending, ngay trước khi gọi xóa và trước khi nối tiếp hàng đợi) — trả ngay `CartOperationResult.WriteAborted` nếu phiên đã đổi.
  - Bổ sung overload tương thích ngược `discardPendingGuestSessionForAccount(guestSessionId, targetOwner, isWriteStillValid: () -> Boolean)` trên `CartRepository` (có default implementation giữ nguyên tương thích 100% với các fake/probe 2 tham số) và triển khai trong `CartRepositoryImpl`: kiểm tra `isWriteStillValid()` trước khi mở transaction, đầu transaction, sau khi xác minh ownership và **ngay trước khi SQLite commit** — nếu phiên đổi sẽ ném `AbortOperationTransactionException(CartOperationResult.WriteAborted)` để Room rollback toàn bộ giao dịch nguyên tử (0 hàng bị xóa).
  - Truyền `isSessionStillValid` vào `mergeOwnedPendingAndActiveGuestCartsLocked` (từ `discardPendingGuestCart`, `retryGuestCartMerge`, `verifyAndActivateUserLocked`) để dừng ngay trước mỗi lượt gộp nếu phiên vừa thay đổi.

### 1.3. P3-01 — Lỗi đọc khóa phục hồi bị hiểu thành không tồn tại khóa (`CartIsolationLockStore.kt`, `UserSessionManager.kt`, `ObserveActiveGuestCartUseCase.kt`, `SessionViewModel.kt`)

- **Root Cause:**
  1. `SharedPrefsCartIsolationLockStore.getPendingOwnerKey()` bắt mọi `Exception` (bao gồm `ClassCastException` khi dữ liệu bị sai kiểu như `Int = 42`) và trả `null`, không phân biệt với trường hợp khóa thực sự không tồn tại.
  2. `UserSessionManager.restorePersistedCartIsolationState()` xem `null` là `CartIsolationState.Clear`, đồng thời tự xóa khóa không parse được rồi trả về `Clear`, làm mở khóa giỏ `ACTIVE` chưa xác minh quyền sở hữu.
- **Giải pháp:**
  - Bổ sung `sealed interface CartIsolationLockReadResult` gồm 3 trạng thái tường minh: `Missing`, `Present(val ownerKey: String)`, và `ReadError(val cause: Throwable)`.
  - Thêm method `readPendingOwnerKey(): CartIsolationLockReadResult` (có default implementation giữ nguyên tương thích nguồn/nhị phân với các implementation `CartIsolationLockStore` hiện có của test/Codex). `SharedPrefsCartIsolationLockStore.readPendingOwnerKey()` kiểm tra `prefs.contains(KEY_PENDING_OWNER)` trước:
    - Không có key -> `Missing`.
    - Có key nhưng sai kiểu (`ClassCastException`), giá trị blank/null hoặc ném ngoại lệ I/O -> `ReadError(cause)`.
    - Có chuỗi hợp lệ -> `Present(raw)`.
  - Bổ sung trạng thái `CartIsolationState.JournalReadError(val cause: Throwable)` và cập nhật `restorePersistedCartIsolationState()`:
    - `Missing` -> `Clear`.
    - `ReadError` hoặc `Present` nhưng không parse được thành `CartOwner.Account` (malformed owner key) -> **`JournalReadError`** (fail-closed, **không xóa bằng chứng khóa** và **không chuyển sang `Clear`**).
  - Cập nhật `ObserveActiveGuestCartUseCase` (`toCartScope` và `retry`) và `UserSessionManager` (`mergeOwnedPendingAndActiveGuestCartsLocked`, `discardPendingGuestCart`, `rotateGuestOnLeavingSessionLocked`, `onAppForegrounded`) để chặn hoàn toàn giỏ chưa xác minh khi ở trạng thái `JournalReadError` (Guest nhận `ReadError` với `badgeQuantity = 0`, tài khoản khác không gộp/xóa được giỏ `ACTIVE`).
  - Cung cấp cơ chế phục hồi an toàn tránh khóa vĩnh viễn:
    - `attemptCartIsolationRecovery()` đọc lại journal trước (tự phục hồi không mất dữ liệu nếu lỗi đọc là tạm thời), chỉ tự xóa khóa hỏng nếu Room chứng minh không có món nào trong giỏ `ACTIVE`, còn nếu giỏ `ACTIVE` có dữ liệu thì giữ nguyên fail-closed.
    - Bổ sung `resetUnreadableCartIsolationLock()` (trên `SessionStateProvider`, `UserSessionManager` và `SessionViewModel`) cho kịch bản khóa hỏng vĩnh viễn: ưu tiên thử `recoverCartIsolationLocked()` trước; nếu vẫn `JournalReadError` thì cách ly/kết thúc duy nhất giỏ `ACTIVE` chưa xác minh để tạo giỏ Guest mới sạch (`startNewGuestSession(clearPreviousItems = true)`) rồi mới xóa khóa hỏng (kiểm tra `commit() == true`), đồng thời bảo toàn tuyệt đối mọi giỏ `PENDING_MERGE` và giỏ `Account`.

### 1.4. Danh sách file thay đổi trong Task 5.5

| File | Loại | Nội dung chính |
|---|---|---|
| `app/src/main/java/com/example/foodapp/domain/session/CartIsolationLockStore.kt` | Sửa | Thêm `CartIsolationState.JournalReadError`, `CartIsolationLockReadResult` (`Missing`/`Present`/`ReadError`), `readPendingOwnerKey()` phân biệt rõ thiếu khóa với sai kiểu/blank/exception |
| `app/src/main/java/com/example/foodapp/domain/repository/CartRepository.kt` | Sửa | Thêm overload 3 tham số tương thích ngược `discardPendingGuestSessionForAccount(..., isWriteStillValid)` |
| `app/src/main/java/com/example/foodapp/data/repository/CartRepositoryImpl.kt` | Sửa | Kiểm tra `isWriteStillValid()` trước và ngay trong giao dịch SQLite trước khi commit (rollback nguyên tử với `WriteAborted`) |
| `app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt` | Sửa | Cô lập/park trước `authRepository.signOut()` (P1-01); re-check UID/generation/Auth SDK qua mọi suspend point + truyền guard vào Room & merge loop (P2-01); xử lý `JournalReadError`, recovery tạm thời và `resetUnreadableCartIsolationLock()` (P3-01) |
| `app/src/main/java/com/example/foodapp/domain/usecase/ObserveActiveGuestCartUseCase.kt` | Sửa | Fail-closed `JournalReadError` giống `RecoveryRequired` (`ReadError`, `badge = 0`, `retry()` kích hoạt recovery) |
| `app/src/main/java/com/example/foodapp/core/navigation/SessionViewModel.kt` | Sửa | Expose `cartIsolationState` và `resetUnreadableCartIsolationLock()` |
| `app/src/test/java/com/example/foodapp/domain/session/Task55CartIsolationAndSessionRaceRegressionTest.kt` | Mới | 6 JVM regression tests bao phủ đầy đủ P1-01 (Room/lockStore phục hồi trước signOut + crash), P2-01 (concurrent `signIn`/`signOut`, double-click, pre-commit guard), P3-01 (`Missing`/`Present`/`ReadError`, malformed key, transient recovery, explicit quarantine reset) |
| `app/src/androidTest/java/com/example/foodapp/feature/AuthSessionAndCartMergeInstrumentedTest.kt` | Sửa | Thêm 1 instrumented test chạy Room SQLite file thật + Android `SharedPreferences` thật (`putInt(key, 42)`) + Auth Emulator cho cả 3 lỗi Task 5.5 |

---

## 2. Kết quả kiểm thử Trước & Sau sửa

### 2.1. Bộ 5 test mới của Codex (Task 5.4 Review) — Nguyên bản không chỉnh sửa

| Bộ test | Trước khi sửa | Sau khi sửa | Trạng thái | Bằng chứng XML |
|---|---:|---:|---|---|
| `CodexSession54` (JVM, 2 tests: `discardWhileUidChanges`, `authClearedBeforeRecoveryIsDurable`) | **0/2 PASS (2 FAIL)** | **2/2 PASS (0 FAIL)** | **PASS** | `baseline/TEST-CodexSession54-before.xml` → `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession54.xml` |
| `CodexRoom54Findings` (Pixel_7a API 35, 3 tests: `unreadableJournalIsNotMissing`, `discardWhileUidChanges`, `authClearedBeforeRecoveryIsDurable`) | **0/3 PASS (3 FAIL)** (Codex baseline) | **3/3 PASS (0 FAIL)** | **PASS** | `xml/codex/TEST-CodexRoom54-api35.xml` (nằm trong suite `CodexRoom54` 8/8) |
| `CodexRoom54Findings` (Pixel_8_Pro API 36, 3 tests) | **0/3 PASS (3 FAIL)** (Codex baseline) | **3/3 PASS (0 FAIL)** | **PASS** | `xml/codex/TEST-CodexRoom54-api36.xml` (nằm trong suite `CodexRoom54` 8/8) |

> Toàn bộ **5 kịch bản Codex mới** (`CodexSession54` 2/2 trên JVM + `CodexRoom54Findings` 3/3 trên cả API 35 và API 36) chạy hoàn toàn nguyên bản không sửa assertion, không thay đổi điểm đồng bộ và đạt **100% PASS** không timeout.

### 2.2. Toàn bộ các bộ regression Codex trước đây

| Bộ test | Kết quả | Ghi chú | Bằng chứng XML |
|---|---:|---|---|
| `CodexSession53` (JVM) | **4/4 PASS** | Nguyên bản | `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession53.xml` |
| `CodexRoom53` (API 35 & API 36) | **5/5 PASS** mỗi AVD | Chạy trong suite `CodexRoom54` (8/8) | `xml/codex/TEST-CodexRoom54-api35.xml`, `xml/codex/TEST-CodexRoom54-api36.xml` |
| `CodexSession52` (JVM) | **1/1 PASS** | Nguyên bản | `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession52.xml` |
| `CodexRoom52` (API 35 & API 36) | **3/3 PASS** mỗi AVD | Nguyên bản | `xml/codex/TEST-CodexRoom52-api35.xml`, `xml/codex/TEST-CodexRoom52-api36.xml` |
| `CodexSession5` (JVM) | **6/6 PASS** | Nguyên bản | `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession5.xml` |
| `CodexGuest41` (JVM) | **3/3 PASS** | Nguyên bản | `xml/codex/TEST-com.example.foodapp.feature.cart.CodexGuest41.xml` |
| `CodexGuest412` (JVM) | **4/4 PASS** | Nguyên bản | `xml/codex/TEST-com.example.foodapp.feature.cart.CodexGuest412.xml` |
| `CodexSession51` (JVM) | **4/5 PASS** | 1 test fail do precondition cũ lỗi thời ở dòng 126 (từ Task 5.2 tài khoản B không thấy conflict banner của A); hành vi tương đương được xác minh **PASS** ở `CodexRoom52#discardAsBRevised` trên cả 2 AVD | `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession51.xml` |

### 2.3. Build, Lint, Format, Static Checks & Tách biệt Test APK (sau lần format cuối)

| Hạng mục | Kết quả | Chi tiết |
|---|---|---|
| `ktfmt 0.54 --kotlinlang-style --dry-run --set-exit-if-changed` | **PASS** (exit `0`) | Đạt 8/8 file Kotlin của Task 5.5 |
| `git diff --check` | **PASS** (exit `0`) | 0 lỗi whitespace / conflict marker |
| `codegraph sync` & `codegraph cycles` | **PASS** (exit `0`) | `[OK] No circular imports found` |
| `:app:assembleDebug` & `:app:assembleRelease` | **PASS** (exit `0`) | Build thành công cả 2 variant |
| `:app:lintDebug` | **PASS** (`0 errors, 41 warnings`) | **0 cảnh báo mới** so với baseline Task 5.4 (`0 errors, 41 warnings`) |
| `:app:testDebugUnitTest --rerun` (bộ chuẩn sạch) | **163/163 PASS** (`0 FAIL`) | 26 suites XML (+6 tests mới trong `Task55CartIsolationAndSessionRaceRegressionTest`), tách biệt hoàn toàn khỏi test Codex (`xml/jvm/`) |
| Release Emulator Audit | **PASS** | `buildConfigForbiddenHits=0`, `manifestForbiddenHits=0` |
| `android analyze --analysis=basic,optimization` | **PASS** | `debugExit=0`, `releaseExit=0` (`android-analyze-debug.log`, `android-analyze-release.log`) |
| Khôi phục Test APK chuẩn (`:app:assembleDebugAndroidTest`) | **PASS** (exit `0`) | Đã xóa sạch cache trung gian của init-script Codex và build lại APK test chuẩn (`codexResidue=0`) |

### 2.4. Kiểm thử Firebase Auth + RTDB Emulator & Node Regression

| Hạng mục | Kết quả | Log bằng chứng |
|---|---|---|
| `node scripts/firebase/validate-seed.mjs --self-test` | **23/23 PASS** (exit `0`) | `firebase-validator.log` |
| `node scripts/firebase/verify-review-findings.mjs` (solo harness) | **8/8 PASS** (exit `0`) | `firebase-harness.log` |
| `node scripts/firebase/verify-emulator-acceptance.mjs` | **18/18 PASS** (exit `0`) | `firebase-acceptance.log` |
| `node --test scripts/firebase/tests/*.test.mjs` — Lượt 1 | **58/58 PASS** (exit `0`) | `firebase-node-run1.log` |
| `node --test scripts/firebase/tests/*.test.mjs` — Lượt 2 | **58/58 PASS** (exit `0`) | `firebase-node-run2.log` |
| Codex `newAddress.mjs` (RTDB Security Rules) | **PASS** (exit `0`) | `firebase-codex-newAddress.log` |

### 2.5. Kiểm thử Android Instrumented & Live E2E trên 2 AVD

| Hạng mục | `Pixel_7a` (API 35) | `Pixel_8_Pro` (API 36) | Bằng chứng |
|---|---:|---:|---|
| Official Clean Full Suite (`:app:connectedDebugAndroidTest`, sạch cache Codex) | **65/65 PASS** (exit `0`) | **65/65 PASS** (exit `0`) | `xml/api35/TEST-api35-full.xml`, `xml/api36/TEST-api36-full.xml` |
| Official Dirty-device (`AuthSessionAndCartMergeInstrumentedTest`, không `pm clear`) | **13/13 PASS** (exit `0`) | **13/13 PASS** (exit `0`) | `xml/api35/TEST-api35-dirty-auth.xml`, `xml/api36/TEST-api36-dirty-auth.xml` |
| Unmodified `CodexRoom54` (`CodexRoom53` 5/5 + `CodexRoom54Findings` 3/3) | **8/8 PASS** (exit `0`) | **8/8 PASS** (exit `0`) | `xml/codex/TEST-CodexRoom54-api35.xml`, `xml/codex/TEST-CodexRoom54-api36.xml` |
| Unmodified `CodexRoom52` | **3/3 PASS** (exit `0`) | **3/3 PASS** (exit `0`) | `xml/codex/TEST-CodexRoom52-api35.xml`, `xml/codex/TEST-CodexRoom52-api36.xml` |
| Live E2E 6 kịch bản (đăng nhập + gộp giỏ, `am force-stop` process death, đồng bộ địa chỉ 2 client, đăng xuất Guest giỏ sạch, Admin + thu hồi quyền live, tài khoản B giỏ cô lập) | **PASS** (6/6 ảnh đã kiểm tra trực quan) | **PASS** (6/6 ảnh đã kiểm tra trực quan) | `screenshots/pixel7a_api35/*.png`, `screenshots/pixel8pro_api36/*.png` |

- **Dọn dẹp tài nguyên:** Khôi phục seed sạch (`SEED_RESTORE_EXIT=0`), tắt sạch cả 2 AVD và Firebase Emulator (`qemuLeft=0`, `portsLeft=0`).

---

## 3. Patch riêng Task 5.5 & SHA-256 Audit

### 3.1. Patch tương đối riêng Task 5.5 (`docs/asset-review/task-05-5/task-05-5-only.patch`)

- Chỉ chứa đúng phần thay đổi của **Task 5.5** (diff từ baseline working tree Task 5.4 → Task 5.5, bao gồm 7 file sửa + 1 file test mới `Task55CartIsolationAndSessionRaceRegressionTest.kt`), toàn bộ header dùng đường dẫn tương đối `a/` và `b/` (`absHeaderHits=0`).
- Kiểm tra đảo ngược trực tiếp trên working tree hiện tại:
  ```powershell
  git apply --reverse --check docs/asset-review/task-05-5/task-05-5-only.patch
  # Exit code: 0
  ```

### 3.2. SHA-256 Audit (Baseline Task 5.4 → Working Tree Task 5.5)

Lưu tại `docs/asset-review/task-05-5/sha256-audit.txt`:

| File | SHA-256 Trước (Task 5.4) | SHA-256 Sau (Task 5.5) |
|---|---|---|
| `app/src/main/java/com/example/foodapp/domain/session/CartIsolationLockStore.kt` | `fd05899ac385140f0e536ceb7a1fcf4b6d2c4926bd3defe49343a163e9c982f9` | `8c671123131fbff561fd2db604ad0ff0f84f4f246373ecadfe03651f34c06b76` |
| `app/src/main/java/com/example/foodapp/domain/repository/CartRepository.kt` | `5750500456deab163bba871adfc1dda6646ff25d5e5f4934e71f0d1f8eab0a61` | `211aa6f894a24061c767dd5b5c525edddce8b8efbdd3a9b961ea55ddf0e27088` |
| `app/src/main/java/com/example/foodapp/data/repository/CartRepositoryImpl.kt` | `f53d8848e9a8320bf6921ca5a29b0f2e792f474c0c78206128eb0cf6ad20344e` | `dcfd879eb1ea985ddc830c795daf532c41e17d3914877a2aa8348832a9a6a2a8` |
| `app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt` | `7de8514fb3b277d0b026f7ef85ea5f9b5b66d47f1b1ec9f560a9a6ee706b0a33` | `848e6d82de7ce216f063ea00ae2cab321a28be0b4734b6636f645454604900d4` |
| `app/src/main/java/com/example/foodapp/domain/usecase/ObserveActiveGuestCartUseCase.kt` | `ddd1bbdb98d7f5c74bd6571a8c81d61e1bc6a3375e1554d7090d13bcc100aee3` | `47fdf14ea88df061be99451521c26701f3c4db1ece35e9d7131420807f3f0d0c` |
| `app/src/main/java/com/example/foodapp/core/navigation/SessionViewModel.kt` | `d828b433cda23d0972410e8b5591e1f92e844ba06d9cfc010010c6987a150069` | `bffb84951eaeb6183231bdb20a3827e457203fa57748c29f25b6e6e89b791a49` |
| `app/src/androidTest/java/com/example/foodapp/feature/AuthSessionAndCartMergeInstrumentedTest.kt` | `9188995f8cdbfb5a797b2037541b36462a23e7508ffb9322f429c640a1293162` | `00d868be517b340e148de5a8d68d853d91fe564797a4b16c32633d10a2bbc65b` |
| `app/src/test/java/com/example/foodapp/domain/session/Task55CartIsolationAndSessionRaceRegressionTest.kt` | `(NEW FILE)` | `92a2b36fa33312cde083f60fb68521b1d91766a710d76a0e086fbcfe22ae93f3` |

---

## 4. Giới hạn, Rủi ro còn lại & Đánh giá sẵn sàng chuyển sang Task 6

- **Giới hạn vật lý đã biết:** Nếu **cả Room SQLite lẫn `SharedPreferences` cùng đồng thời không thể ghi xuống đĩa** xuyên suốt cả lúc đăng nhập lẫn lúc đăng xuất và hệ điều hành kill tiến trình ngay sau khi Firebase Auth đã đăng xuất, không còn kho lưu trữ cục bộ nào ghi nhận được dấu phục hồi trước khi process kết thúc. Ngay khi một trong hai kho (Room hoặc `SharedPreferences`) ghi được trước lúc `authRepository.signOut()` chạy, khoảng trống rò rỉ đã được loại bỏ hoàn toàn.
- **Precondition lỗi thời duy nhất của bộ test cũ:** `CodexSession51` giữ kết quả `4/5` ở dòng 126 do kỳ vọng cũ rằng tài khoản `B` thấy banner xung đột của `A`; hành vi cô lập mới đã được chứng minh PASS hoàn toàn qua `CodexRoom52#discardAsBRevised` trên cả API 35 và API 36.
- **Đánh giá sẵn sàng chuyển sang Task 6 (Checkout & Orders):**
  - Cả 3 phát hiện của Codex (P1-01, P2-01, P3-01) đã được giải quyết tận gốc với bằng chứng thực tế trên JVM, Room SQLite file thật, Android `SharedPreferences` thật, Firebase Emulator thật và Live E2E (gồm process death thật) trên cả `Pixel_7a` (API 35) và `Pixel_8_Pro` (API 36).
  - 5/5 kịch bản Codex mới (`CodexSession54` 2/2 + `CodexRoom54Findings` 3/3 mỗi AVD), `CodexSession53` 4/4, `CodexRoom53` 5/5 mỗi AVD, `CodexRoom52` 3/3 mỗi AVD, 163/163 JVM unit tests và 65/65 Android instrumented tests mỗi AVD đều **PASS**, 0 lỗi/cảnh báo Lint mới.
  - **Kết luận:** Sẵn sàng gửi Codex thực hiện independent code review và chuyển sang **Task 6** sau khi được phê duyệt.
