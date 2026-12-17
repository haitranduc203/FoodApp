# Báo cáo Bàn giao Task 5.2 — Session Isolation & Data Integrity (Sửa lỗi sau Review Task 5.1)

**Dự án:** `UILoveFoodApp` (`com.example.foodapp`)  
**Ngày hoàn thành:** 2026-12-17  
**Baseline Git (`HEAD`):** `20c1e18` *(giữ nguyên working tree chưa commit/push để Codex independent review)*  
**Phạm vi:** Xử lý triệt để **1 P1, 3 P2, 1 P3** được Codex phát hiện trong review độc lập Task 5.1, bổ sung regression tests cố định trên JVM, Room SQLite thật, Firebase Auth/RTDB Emulator thật và cả hai AVD (`Pixel_7a` API 35, `Pixel_8_Pro` API 36). Không triển khai Task 6 (Checkout/Orders), không tác động Firebase Production.

---

## 1. Tóm tắt trạng thái 5 vấn đề

| Mã | Mức độ | Tóm tắt vấn đề | Trạng thái | Bằng chứng kiểm chứng chính |
|---|---|---|---|---|
| **P1-01** | **P1 (High)** | Giỏ chờ gộp (`pending guest cart`) bị lộ sang Guest sau logout, bị gộp nhầm hoặc xóa bởi tài khoản khác khi đóng/mở DB hoặc tạo lại manager | **FIXED & VERIFIED** | Room v2 → v3 non-destructive migration (`MIGRATION_2_3`, `3.json`), `Task52SessionAndDataIntegrityRegressionTest`, `RoomCartInstrumentedTest#migration2To3And1To3...`, `AuthSessionAndCartMergeInstrumentedTest#task52_p101...`, `CodexSession51` & `CodexRoom51` |
| **P2-01** | **P2 (Medium)** | Hủy coroutine gọi `signIn`/`register` trong lúc đang `VerifyingRole` làm kẹt trạng thái phiên vô thời hạn hoặc lệch với FirebaseAuth SDK | **FIXED & VERIFIED** | `UserSessionManager.launchAndAwaitVerification` chạy trên `applicationScope`, phân biệt hủy caller với bị thay thế (`ensureActive`), phục hồi tại `onAppForegrounded()`, `CodexSession51#cancelDuringRoleVerification` PASS, `Task52SessionAndDataIntegrityRegressionTest` PASS |
| **P2-02** | **P2 (Medium)** | Thu hồi quyền `ADMIN → CUSTOMER` bị trì hoãn bởi thao tác đọc/đồng bộ hồ sơ chậm hoặc lỗi | **FIXED & VERIFIED** | `applyLiveRoleUpdateLocked` hạ xuống `UserSessionState.Customer` và phát `SessionEvent.AdminRoleRevoked` NGAY LẬP TỨC trước khi đồng bộ hồ sơ bất đồng bộ có kiểm tra `(uid, generation)`, `CodexSession51#revokedBeforeSlowProfileRead` PASS, Live E2E API 35 & 36 |
| **P2-03** | **P2 (Medium)** | Security Rules chưa bảo đảm tính nhất quán `Addresses/{uid}` ở cấp server (cho phép đồng thời `isDefault=true` ở nhiều node, xóa địa chỉ mặc định để lại con trỏ rỗng hoặc xóa riêng `defaultAddressId`) | **FIXED & VERIFIED** | `database.rules.json` (`.validate` cấp `Addresses/$uid`, loại bỏ `isDefault` khỏi RTDB), `FirebaseUserRepositoryImpl.kt`, `security-rules.test.mjs` (`RULE-29..36`), `address.mjs` (toàn bộ ghi sai bị HTTP 401), `address-canonical-proof.log` (8/8 PASS) |
| **P3-01** | **P3 (Low)** | Patch Task 5.1 có đường dẫn tuyệt đối Windows, thiếu file mới `Task51SessionAndConsistencyRegressionTest.kt` và `git apply --reverse --check` trả exit 128 | **FIXED & VERIFIED** | Xây dựng lại `docs/asset-review/task-05-1/task-05-1-only.patch` (17/17 diff tương đối, `absPathHits=0`, reverse check exit 0 trên mốc Task 5.1), đính chính `docs/task-05-1-review-fixes-report.md`, tạo patch Task 5.2 tương đối (`20` diff gồm 2 file mới, reverse check exit 0) |

---

## 2. Công cụ, Android CLI, Android Skills & CodeGraph đã sử dụng

- **CodeGraph (tuân thủ `AGENTS.md`):**
  - `codegraph explore "AppDatabase GuestSessionEntity CartDao CartRepositoryImpl UserSessionManager"` trước khi phân tích và sửa mã nguồn.
  - Sau hoàn tất: `codegraph sync` (exit `0`) và `codegraph cycles` (exit `0`, `[OK] No circular imports found`).
- **Android CLI (`1.1.17205650`):**
  - `android --version` → `1.1.17205650` (exit `0`).
  - `android emulator start Pixel_7a` & `android emulator start Pixel_8_Pro` để chạy kiểm thử thực tế trên 2 AVD tuần tự.
  - `android analyze --analysis=basic,optimization app\build\outputs\apk\debug\app-debug.apk` → exit `0` (`logs/android-analyze-debug.log`).
  - `android analyze --analysis=basic,optimization app\build\outputs\apk\release\app-release-unsigned.apk` → exit `0` (`logs/android-analyze-release.log`).
- **Android Skills đã áp dụng:**
  - `android-cli`: sử dụng lệnh `android emulator start`, `android analyze` đúng cú pháp phiên bản cài đặt.
  - `testing-setup` & `verification-before-completion`: tái hiện lỗi trước khi sửa, thêm regression test cố định ở cả JVM và Room SQLite thật + Firebase Emulator thật, không làm yếu assertion, kiểm tra trực quan từng ảnh chụp màn hình.
- **Format & Lint:**
  - `ktfmt 0.54 --kotlinlang-style` và kiểm tra lại `--dry-run --set-exit-if-changed` → exit `0`.
  - `prettier@3.5.3 --check database.rules.json scripts/firebase/tests/security-rules.test.mjs` → exit `0`.
  - `git diff --check` → exit `0`.

---

## 3. Phân tích Root Cause & Chi tiết giải pháp

### 3.1. P1-01 — Cô lập bền vững giỏ Guest chờ gộp (`PENDING_MERGE`) theo UID trong Room

- **Root cause:** Ở Task 5.1, `UserSessionManager` giữ quyền sở hữu giỏ Guest chưa gộp bằng `AtomicReference` trong bộ nhớ (`pendingUnmergedGuestRef`) và giữ nguyên phiên Guest đó ở trạng thái `ACTIVE` trong Room khi đăng xuất. Khi A gặp lỗi đọc Room hoặc `PRICE_CONFLICT` rồi đăng xuất: (1) Guest vẫn trỏ vào đúng phiên có `PRIVATE_A × 2`; (2) khi đóng/mở DB hoặc tạo lại `UserSessionManager`, `pendingUnmergedGuestRef` mất dữ liệu nên B đăng nhập sẽ gộp nhầm hoặc xóa giỏ của A.
- **Giải pháp (Room v2 → v3 non-destructive):**
  1. **`GuestSessionEntity.kt`:** Thêm trạng thái `STATE_PENDING_MERGE = "PENDING_MERGE"`, cột `pending_target_owner_key: String? = null`, và index `idx_guest_sessions_pending_owner(pending_target_owner_key)`. Unique index `idx_guest_sessions_single_active(active_slot)` đảm bảo phiên `PENDING_MERGE` có `active_slot = NULL`, tách biệt tuyệt đối khỏi phiên Guest `ACTIVE`.
  2. **`AppDatabase.kt` & `DatabaseModule.kt`:** Nâng `version = 3` (`exportSchema = true`, KSP xuất `app/schemas/com.example.foodapp.data.local.AppDatabase/3.json`), bổ sung `MIGRATION_2_3` non-destructive (`ALTER TABLE guest_sessions ADD COLUMN pending_target_owner_key TEXT DEFAULT NULL` + `CREATE INDEX IF NOT EXISTS idx_guest_sessions_pending_owner ...`) và đăng ký trong `DatabaseModule`. Không dùng destructive migration.
  3. **`CartDao.kt`, `CartRepository.kt`, `CartRepositoryImpl.kt`:**
     - `observeActiveGuestItems` chỉ quan sát `state = 'ACTIVE'`; `getActiveOrPendingGuestItems` dùng nội bộ trong transaction gộp/xử lý.
     - Thêm `getPendingGuestOwnersForAccount(targetOwner)`, `parkActiveGuestSessionForAccount(targetOwner, startFreshGuest)`, và `discardPendingGuestSessionForAccount(guestSessionId, targetOwner)`.
     - Trong `mergeGuestCartToAccount(...)` (chạy trong cùng `db.withTransaction`): kiểm tra nghiêm ngặt `session.state == STATE_PENDING_MERGE && session.pendingTargetOwnerKey == targetOwner.storageKey` (hoặc `STATE_ACTIVE`), ghi nhận `GuestCartMergeReceiptEntity` để đảm bảo idempotent đúng một lần, giữ nguyên atomicity cho price conflict và giới hạn số lượng 1–99.
  4. **`UserSessionManager.kt`:**
     - Loại bỏ hoàn toàn `pendingUnmergedGuestRef` trong RAM.
     - Khi đăng xuất hoặc chuyển phiên (`rotateGuestOnLeavingSessionLocked`): nếu tài khoản Customer hiện tại có giỏ Guest đang chờ hoặc lỗi đọc trước đó, gọi `parkActiveGuestSessionForAccount(previousState.cartOwner, startFreshGuest = true)` để tách sang `PENDING_MERGE` gắn cứng với `user:<uid>` và luôn tạo phiên Guest `ACTIVE` mới trống sạch.
     - `mergeOwnedPendingAndActiveGuestCartsLocked`, `retryGuestCartMerge`, `discardPendingGuestCart` chỉ truy vấn và thao tác trên các phiên `PENDING_MERGE` có `pending_target_owner_key == current.cartOwner.storageKey`. Tài khoản B không thể xem (`GuestCartMergeStatus.None`), không thể gộp, và gọi `discardPendingGuestCart()` là no-op tuyệt đối lên giỏ chờ của A. Không bao giờ gộp giỏ Guest vào `ADMIN`.

### 3.2. P2-01 — Không kẹt `VerifyingRole` khi hủy coroutine đăng nhập/đăng ký

- **Root cause:** `signIn()`/`register()` thực hiện xác minh role trên coroutine của caller. Khi caller bị hủy sau khi FirebaseAuth SDK đã ký vào phiên, bước xác minh bị ngắt giữa chừng khiến `sessionState` kẹt ở `UserSessionState.VerifyingRole` trong khi SDK đã có `currentUser`.
- **Giải pháp (`UserSessionManager.kt`):**
  - Tách bước xác minh role/profile/merge sang `launchAndAwaitVerification(...)` chạy trên `applicationScope.async` (lưu tại `activeVerificationJob`) với bộ đếm `explicitAuthCallDepth` cân bằng theo từng pha.
  - Trong `deferred.await()`, khi bắt `CancellationException`: gọi `currentCoroutineContext().ensureActive()` — nếu chính caller bị hủy thì ném lại `CancellationException` ngay (không nuốt exception), đồng thời job xác minh trên `applicationScope` tiếp tục hoàn tất nhất quán giữa SDK và `sessionState`; nếu caller vẫn còn sống mà `deferred` bị hủy do `signOut()` hoặc lệnh `signIn()`/`register()` mới hơn thay thế generation thì trả `AuthResult.Error(AuthError.SessionExpired)`.
  - Nếu caller bị hủy ngay trong pha `authRepository.signInWithEmail`/`registerWithEmail`, `handleCancelledPreVerificationAuth(requestGen)` chạy trong `withContext(NonCancellable)` để đồng bộ lại trạng thái SDK và phiên.
  - `onAppForegrounded()` kiểm tra và tự động phục hồi nếu gặp bất kỳ trạng thái `VerifyingRole` mồ côi nào.

### 3.3. P2-02 — Thu hồi quyền `ADMIN` tức thì, không bị chặn bởi đọc/đồng bộ hồ sơ

- **Root cause:** Trong `applyLiveRoleUpdateLocked`, khi role đổi từ `ADMIN` sang `CUSTOMER`, manager chờ `syncProfileForSessionLocked` hoàn tất trước khi cập nhật `_sessionState.value` và phát `SessionEvent.AdminRoleRevoked`. Nếu đọc hồ sơ chậm hoặc lỗi mạng, người dùng vẫn giữ màn hình quản trị.
- **Giải pháp (`UserSessionManager.kt`):**
  - Khi đang ở `UserSessionState.Admin` và nhận role `CUSTOMER`: chuyển ngay `_sessionState.value` sang `UserSessionState.Customer(..., isProfileSyncPending = true)` và phát ngay `SessionEvent.AdminRoleRevoked` (kích hoạt xóa sạch back stack quản trị trên UI).
  - Sau đó mới khởi chạy `postDemotionProfileSyncJob` bất đồng bộ trên `applicationScope`, kiểm tra chặt `(uid, transitionGeneration)` trước khi cập nhật hồ sơ, hủy job cũ khi đổi phiên/tài khoản để callback cũ không bao giờ khôi phục quyền Admin.

### 3.4. P2-03 — Bảo đảm địa chỉ mặc định nhất quán ở cấp Security Rules (`defaultAddressId` làm nguồn duy nhất)

- **Root cause:** Dù client có transaction, `database.rules.json` trước đây vẫn cho phép ghi `isDefault` trong từng node địa chỉ và không kiểm tra ràng buộc cấp danh sách tại `Addresses/$uid`, nên client trực tiếp qua REST có thể tạo 2 địa chỉ `isDefault=true`, xóa địa chỉ đang là mặc định để lại con trỏ treo (`dangling pointer`), hoặc xóa riêng `defaultAddressId`.
- **Giải pháp:**
  - **`database.rules.json`:**
    - Tại `Addresses/$uid/.validate`: bắt buộc `newData.hasChild('defaultAddressId')`, chuỗi khác rỗng, khác `'defaultAddressId'`, và **`newData.hasChild(newData.child('defaultAddressId').val())`** (mọi ghi/sửa/xóa từng phần còn lại ít nhất 1 địa chỉ phải có `defaultAddressId` trỏ tới đúng một node địa chỉ hợp lệ; xóa toàn bộ node `Addresses/$uid` khi xóa địa chỉ cuối vẫn hợp lệ vì `.validate` không chạy trên `null`).
    - Tại `Addresses/$uid/$addressId`: loại bỏ hoàn toàn trường `isDefault` khỏi danh sách cho phép (`$other: { ".validate": false }` chặn HTTP 401 mọi payload có `isDefault`).
  - **`FirebaseUserRepositoryImpl.kt`:** `buildNormalizedAddressNodeMap` chỉ ghi `defaultAddressId` ở cấp cha và không ghi trường `isDefault` trùng lặp vào node con; khi đọc (`parseAddresses`), suy ra `isDefault = (id == effectiveDefaultId)` và vẫn hỗ trợ đọc tương thích ngược dữ liệu legacy cũ nếu còn tồn tại.
  - **`docs/firebase-data-schema.md` & `scripts/firebase/tests/security-rules.test.mjs`:** Cập nhật Mục 8.3 schema chuẩn hóa và mở rộng `RULE-29..RULE-36` kiểm chứng đầy đủ các tình huống từ chối ở cấp server.

### 3.5. P3-01 — Chuẩn hóa Patch Task 5.1 & Patch Task 5.2

- **Hiệu chỉnh Task 5.1:**
  - Tạo lại `docs/asset-review/task-05-1/task-05-1-only.patch` chứa đầy đủ **17/17** diff bằng đường dẫn tương đối `a/...` / `b/...` (bao gồm file mới `Task51SessionAndConsistencyRegressionTest.kt` dạng `/dev/null → b/...`), `absPathHits = 0`, đã xác minh `git apply --reverse --check` trả exit `0` trực tiếp trên working tree mốc Task 5.1 trước khi bắt đầu sửa Task 5.2.
  - Bổ sung ghi chú đính chính P3-01 vào `docs/task-05-1-review-fixes-report.md`.
- **Patch Task 5.2:**
  - Tạo `docs/asset-review/task-05-2/task-05-2-only.patch` chứa đầy đủ **20** diff (18 file sửa + 2 file mới: `app/schemas/com.example.foodapp.data.local.AppDatabase/3.json` và `app/src/test/java/com/example/foodapp/domain/session/Task52SessionAndDataIntegrityRegressionTest.kt`), 100% header đường dẫn tương đối (`PATCH_HEADER_ABS_HITS=0`), không lộ đường dẫn cá nhân hay token, và đã xác minh `git apply --reverse --check docs/asset-review/task-05-2/task-05-2-only.patch` trả exit **`0`**.

---

## 4. Kết quả kiểm thử thực tế (Baseline vs Sau sửa)

### 4.1. Tái hiện lỗi trước khi sửa (Baseline)

- `CodexSession51` (nguyên bản trước sửa): **`0/5 PASS` (5 FAIL)** — lưu tại `docs/asset-review/task-05-2/baseline/TEST-CodexSession51-before.xml`.
- SHA-256 baseline trước khi sửa: lưu tại `docs/asset-review/task-05-2/baseline/sha256-before.txt`.

### 4.2. Các lỗi trung gian gặp trong quá trình triển khai và cách xử lý

1. **KSP race trên `3.json` khi build song song debug + release:** Chạy `:app:assembleDebug :app:assembleRelease` với `--max-workers=2` làm `:app:kspDebugKotlin` và `:app:kspReleaseKotlin` cùng ghi `3.json` gây `JsonDecodingException` EOF ở lần đầu. Khắc phục: chạy `--max-workers=1` sau khi schema được xuất sạch, build debug + release đều PASS `0`.
2. **`RoomCartInstrumentedTest` cũ chỉ đăng ký `MIGRATION_1_2`:** Khi nâng DB lên v3, các builder mở lại DB v2 cần đăng ký cả `MIGRATION_1_2, MIGRATION_2_3`. Đã bổ sung và thêm assertion xác minh asset `3.json`.
3. **`UserSessionManagerTest#concurrentSignOutWhileRoleVerificationInFlight` ban đầu ném `JobCancellationException`:** Do `signOut()` hủy `activeVerificationJob` và `deferred.await()` ném lại hủy cho caller vẫn còn sống. Đã xử lý đúng bằng `currentCoroutineContext().ensureActive()` để phân biệt hủy caller vs bị phiên mới thay thế; toàn bộ 146/146 JVM tests PASS.
4. **Timeout lần đầu sau cold-boot trên `Pixel_7a` API 35:** Lần chạy đầu tiên ngay sau khi `Pixel_7a` vừa boot xong bị timeout 5s ở 1 test cũ (`task415_realRoomCompose_oneTimeInitialOwnerReadDelayAndError_neverSplitsBadgeAndDraft`, không nằm trong vùng code sửa của Task 5.2). Chạy lại test đơn lẻ PASS trong 16s và chạy lại toàn bộ 61/61 test trên `Pixel_7a` (clean) đạt **61/61 PASS**; trên `Pixel_8_Pro` API 36 đạt **61/61 PASS** ngay lượt đầu.

### 4.3. Tổng hợp kết quả sau khi sửa & sau format cuối

| Hạng mục kiểm thử | Mục tiêu / Baseline | Kết quả thực tế | Exit code | Bằng chứng |
|---|---|---|---|---|
| `:app:assembleDebug` | PASS | **PASS** | `0` | APK build & `logs/android-analyze-debug.log` |
| `:app:assembleRelease` | PASS | **PASS** | `0` | APK build & `logs/android-analyze-release.log` |
| Release Emulator Audit | 0 forbidden hits | **PASS** (`buildConfig=0`, `manifest=0`) | `0` | `verification-summary.log` |
| `:app:testDebugUnitTest --rerun` | ≥ 142/142 | **146/146 PASS** (+4 test Task 5.2) | `0` | `xml/jvm/` |
| `:app:lintDebug` | 0 errors, ≤ 41 warnings | **0 errors, 41 warnings** (0 cảnh báo mới) | `0` | `app/build/reports/lint-results-debug.sarif` |
| `CodexSession51` (JVM, nguyên bản) | Xem giải thích bên dưới | **4/5 PASS** *(1 FAIL ở precondition cũ dòng 126)* | `1` | `xml/codex/TEST-CodexSession51-after.xml` |
| `CodexSession5` (JVM, nguyên bản) | 6/6 PASS | **6/6 PASS** | `0` | `xml/codex/TEST-CodexSession5.xml` |
| `CodexGuest41` (JVM, nguyên bản) | 3/3 PASS | **3/3 PASS** | `0` | `xml/codex/TEST-com.example.foodapp.feature.cart.CodexGuest41.xml` |
| `CodexGuest412` (JVM, nguyên bản) | 4/4 PASS | **4/4 PASS** | `0` | `xml/codex/TEST-com.example.foodapp.feature.cart.CodexGuest412.xml` |
| Firebase Validator (`--self-test`) | 23/23 PASS | **23/23 PASS** | `0` | `logs/validator.log` |
| Verification Harness (`verify-review-findings.mjs`) | 8/8 PASS | **8/8 PASS** | `0` | `logs/harness.log` |
| Emulator Acceptance (`verify-emulator-acceptance.mjs`) | 18/18 PASS | **18/18 PASS** | `0` | `logs/acceptance.log` |
| Node Firebase Suites (Run 1 & Run 2 liên tiếp) | 58/58 × 2 | **58/58 PASS × 2** | `0` / `0` | `logs/node-run1.log`, `logs/node-run2.log` |
| Codex `address.mjs` (nguyên bản) | Chặn ghi sai | **PASS** (toàn bộ ghi sai chứa `isDefault` bị HTTP `401`) | `0` | `logs/address-after.log` |
| Canonical RTDB Address Security Rules Proof (ID token thật) | 8/8 PASS | **8/8 PASS** (`PUT 200`, `PATCH B 200`, `isDefault 401`, `DELETE default 401`, `DELETE pointer 401`, `dangling 401`, `atomic delete+promote 200`, `delete last 200`) | `0` | `logs/address-canonical-proof.log` |
| `Pixel_7a` (API 35) Full Instrumented (Clean) | ≥ 59/59 | **61/61 PASS** (+2 test Task 5.2) | `0` | `xml/api35/TEST-Pixel_7a(AVD) - 15.xml` |
| `Pixel_7a` (API 35) `CodexRoom51` (nguyên bản) | Xem giải thích bên dưới | **2/3 PASS** *(1 FAIL ở precondition cũ dòng 55)* | `1` | `xml/codex/TEST-CodexRoom51-api35.xml` |
| `Pixel_7a` (API 35) Live E2E + Dirty Device | PASS | **PASS** (3 ảnh đã kiểm tra trực quan + dirty exit `0`) | `0` | `screenshots/pixel7a_api35/`, `logs/e2e-api35.log` |
| `Pixel_8_Pro` (API 36) Full Instrumented (Clean) | ≥ 59/59 | **61/61 PASS** (+2 test Task 5.2) | `0` | `xml/api36/TEST-Pixel_8_Pro(AVD) - 16.xml` |
| `Pixel_8_Pro` (API 36) `CodexRoom51` (nguyên bản) | Xem giải thích bên dưới | **2/3 PASS** *(1 FAIL ở precondition cũ dòng 55)* | `1` | `xml/codex/TEST-CodexRoom51-api36.xml` |
| `Pixel_8_Pro` (API 36) Live E2E + Dirty Device | PASS | **PASS** (3 ảnh đã kiểm tra trực quan + dirty exit `0`) | `0` | `screenshots/pixel8pro_api36/`, `logs/e2e-api36.log` |

### 4.4. Giải thích minh bạch về 1 precondition cũ trong `CodexSession51` & `CodexRoom51`

Theo đúng nguyên tắc giữ nguyên file test gốc của Codex (không chỉnh sửa test Codex, giữ nguyên kết quả XML gốc và cung cấp test tương đương):

- Trong `CodexSession51#bCannotDiscardPendingRowsForA` (dòng 126) và `CodexRoom51#discardAsB` (dòng 55), cả hai probe được viết theo hành vi cũ của Task 5.1 với dòng tiền điều kiện:
  ```kotlin
  check(status is GuestCartMergeStatus.Conflict && status.reason == CartMergeConflictReason.SESSION_CONFLICT)
  ```
- Với thiết kế cô lập triệt để của **Task 5.2 P1-01** (*"Chỉ đúng UID sở hữu mới được **xem**, retry, merge hoặc discard giỏ chờ"*), khi tài khoản B đăng nhập thì B hoàn toàn không nhìn thấy giỏ chờ của A nên nhận **`GuestCartMergeStatus.None`** (mức bảo mật chặt hơn: thậm chí không rò rỉ thông tin tồn tại giỏ chờ của A sang UI của B!). Do đó, dòng `check(...)` tiền điều kiện thất bại trước khi tới dòng `discardPendingGuestCart()`.
- Các kịch bản cốt lõi còn lại của cả hai probe đều **PASS 100%**:
  - `CodexSession51`: `logoutIsolatesPendingRows` (**PASS**), `recreateManagerBeforeBSignsIn` (**PASS**), `cancelDuringRoleVerification` (**PASS**), `revokedBeforeSlowProfileRead` (**PASS**).
  - `CodexRoom51` (cả API 35 & API 36): `guestAfterConflict` (**PASS**), `reopenAndSignInB` (**PASS**).
- Hành vi B không thể xem (`GuestCartMergeStatus.None`), không thể gộp và không thể xóa giỏ chờ của A — đồng thời A đăng nhập lại sau đóng/mở DB vẫn khôi phục và gộp thành công đúng 1 lần — đã được chứng minh cố định bằng 2 test tương đương mạnh hơn:
  - JVM: `Task52SessionAndDataIntegrityRegressionTest#p101_pendingGuestCart_isDurablyBoundToOwningUid_isolatedOnLogoutReopenAndDiscard`
  - Room SQLite + Firebase Auth Emulator thật (API 35 & API 36): `AuthSessionAndCartMergeInstrumentedTest#task52_p101_realRoomSqliteAndAuthEmulator_pendingGuestCartIsolationAcrossDbReopenAndRecovery`

---

## 5. Danh sách file thay đổi & Kiểm toán SHA-256

Chi tiết bảng SHA-256 trước/sau của toàn bộ 20 file Task 5.2 + file patch P3-01 lưu tại `docs/asset-review/task-05-2/sha256-audit.txt`.

### File thêm mới (2 file mã/schema + bộ bằng chứng)
- `app/schemas/com.example.foodapp.data.local.AppDatabase/3.json` *(Room schema v3 do KSP xuất)*
- `app/src/test/java/com/example/foodapp/domain/session/Task52SessionAndDataIntegrityRegressionTest.kt`
- `docs/task-05-2-review-fixes-report.md` và thư mục bằng chứng `docs/asset-review/task-05-2/`

### File chỉnh sửa (18 file + 1 patch P3-01)
- **Room & Cart Repository (P1-01):**
  - `app/src/main/java/com/example/foodapp/data/local/entity/GuestSessionEntity.kt`
  - `app/src/main/java/com/example/foodapp/data/local/AppDatabase.kt`
  - `app/src/main/java/com/example/foodapp/di/DatabaseModule.kt`
  - `app/src/main/java/com/example/foodapp/data/local/dao/CartDao.kt`
  - `app/src/main/java/com/example/foodapp/domain/repository/CartRepository.kt`
  - `app/src/main/java/com/example/foodapp/data/repository/CartRepositoryImpl.kt`
- **Session Lifecycle & Admin Revocation (P1-01, P2-01, P2-02):**
  - `app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt`
- **Address Server-Enforced Consistency (P2-03):**
  - `database.rules.json`
  - `app/src/main/java/com/example/foodapp/data/repository/FirebaseUserRepositoryImpl.kt`
  - `docs/firebase-data-schema.md`
  - `scripts/firebase/tests/security-rules.test.mjs`
- **Regression Tests:**
  - `app/src/test/java/com/example/foodapp/testutil/FakeCartRepository.kt`
  - `app/src/test/java/com/example/foodapp/feature/cart/SessionCartIsolationTest.kt`
  - `app/src/test/java/com/example/foodapp/domain/session/UserSessionManagerTest.kt`
  - `app/src/test/java/com/example/foodapp/domain/session/Task51SessionAndConsistencyRegressionTest.kt`
  - `app/src/androidTest/java/com/example/foodapp/data/local/RoomCartInstrumentedTest.kt`
  - `app/src/androidTest/java/com/example/foodapp/feature/AuthSessionAndCartMergeInstrumentedTest.kt`
- **P3-01 Erratum & Patch Fix:**
  - `docs/task-05-1-review-fixes-report.md`
  - `docs/asset-review/task-05-1/task-05-1-only.patch`

---

## 6. Ảnh bằng chứng Live E2E (đã kiểm tra trực quan)

- **`Pixel_7a` (API 35):**
  - `docs/asset-review/task-05-2/screenshots/pixel7a_api35/01_two_client_address_single_default.png` — Sổ địa chỉ hiển thị đúng 1 huy hiệu `Mặc định` sau khi thiết bị thứ hai đổi `defaultAddressId` theo schema chuẩn không có trường `isDefault` trùng lặp trên RTDB.
  - `docs/asset-review/task-05-2/screenshots/pixel7a_api35/02_admin_dashboard_active.png` — Khu vực quản lý hiển thị bình thường khi tài khoản có quyền `ADMIN`.
  - `docs/asset-review/task-05-2/screenshots/pixel7a_api35/03_admin_revoked_live_to_home.png` — Thu hồi `ADMIN → CUSTOMER` tức thì đưa về màn hình Home kèm thông báo thu hồi quyền quản trị và xóa sạch back stack quản trị.
- **`Pixel_8_Pro` (API 36):**
  - `docs/asset-review/task-05-2/screenshots/pixel8pro_api36/01_two_client_address_single_default.png`
  - `docs/asset-review/task-05-2/screenshots/pixel8pro_api36/02_admin_dashboard_active.png`
  - `docs/asset-review/task-05-2/screenshots/pixel8pro_api36/03_admin_revoked_live_to_home.png`

---

## 7. Dọn dẹp tài nguyên, Rủi ro còn lại & Đánh giá sẵn sàng cho Task 6

- **Dọn dẹp tài nguyên:** Toàn bộ Android Emulator (`qemuLeft=0`) và Firebase Emulator (`portsLeft=0` trên các port `9000`, `9099`, `4000`, `4400`, `4500`) đã được dừng sạch. Không có thông tin nhạy cảm, mật khẩu, token hay đường dẫn cá nhân trong báo cáo, log, XML và patch (`SECRET_OR_PERSONAL_PATH_LEAKS=0`, `PATCH_HEADER_ABS_HITS=0`).
- **Rủi ro còn lại / Lưu ý triển khai sau:**
  - Khi deploy Firebase Production ở giai đoạn sau, cần deploy bản `database.rules.json` mới nhất (yêu cầu `defaultAddressId` làm nguồn duy nhất cho `Addresses/$uid`); dữ liệu legacy có trường `isDefault` (nếu từng tồn tại) vẫn được client đọc tương thích ngược và tự chuẩn hóa khi lưu lại.
  - Các cảnh báo lint (41 warnings) đều là cảnh báo kế thừa từ baseline các task trước, không phát sinh cảnh báo hay lỗi mới.
- **Đánh giá sẵn sàng:** Toàn bộ 1 P1, 3 P2 và 1 P3 của Task 5.2 đã được khắc phục ở nguyên nhân gốc, chứng minh bằng automated tests trên JVM, Room SQLite thật, Firebase Auth/RTDB Emulator thật và 2 AVD API 35/36. **Đủ điều kiện chuyển sang independent code review của Codex trước khi triển khai Task 6 (Checkout & Orders).**
