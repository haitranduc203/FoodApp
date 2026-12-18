# Báo cáo Bàn giao Task 5.4 — Cart Recovery & Explicit Discard Fixes

- **Dự án:** `UILoveFoodApp` (`com.example.foodapp`)
- **Phạm vi:** Commit phân nhóm theo chức năng cho Task 5.0–5.3 (`c3bcd43`..`a6f02e0`) và sửa triệt để 3 phát hiện sau independent code review Task 5.3 (**P1-01**, **P2-01**, **P3-01**).
- **Trạng thái Git:**
  - Các thay đổi Task 5.0–5.3 đã được commit sạch theo từng nhóm chức năng (8 commits, `HEAD = a6f02e0`), chưa push.
  - Toàn bộ thay đổi **Task 5.4** giữ nguyên trong working tree (chưa commit, chưa push) để Codex thực hiện independent code review.
- **Công cụ & Android Skills đã sử dụng thực tế:**
  - **CodeGraph:** `codegraph explore "UserSessionManager CartIsolationLockStore SessionViewModel CartScreen"`, `codegraph sync` (exit `0`), `codegraph cycles` (exit `0`, `[OK] No circular imports found`).
  - **Android CLI (`1.1.17205650`):** `android --version`, `android info`, `android analyze --analysis=basic,optimization` cho cả `app-debug.apk` (exit `0`) và `app-release-unsigned.apk` (exit `0`).
  - **Android Skills đã áp dụng:** `android-cli` (kiểm tra môi trường SDK/AVD và phân tích APK), `testing-setup` (kiểm thử JVM + Room SQLite thật + Compose UI + Firebase Emulator thật trên 2 mức API).
  - **Firebase CLI & Local Emulator Suite:** Auth Emulator (`127.0.0.1:9099`) và RTDB Emulator (`127.0.0.1:9000`), tuyệt đối không chạm Firebase Production.

---

## 1. Lịch sử Commit theo chức năng (Task 5.0–5.3)

Trước khi bắt đầu Task 5.4, toàn bộ công việc Task 5.0–5.3 đã được chia thành 8 commit riêng biệt theo đúng nhóm chức năng:

| Commit | Phạm vi chức năng |
|---|---|
| `c3bcd43` | `build(firebase): configure Firebase Auth, Emulator settings, and RTDB Security Rules` |
| `2cc6bf3` | `feat(room): upgrade AppDatabase to v3 with durable PENDING_MERGE and atomic claim-and-merge` |
| `abeb55a` | `feat(auth): implement Auth/User repositories, UserSessionManager, and cart isolation recovery` |
| `eace557` | `feat(ui): add Auth, Profile, Address Book, and Admin entry screens` |
| `f7d57dc` | `feat(navigation): wire role-gated routing and account-scoped Cart/Detail/Home UI` |
| `b906055` | `test(unit): add JVM tests for Auth, Session, Profile, Address, and pending cart recovery` |
| `b46dbc3` | `test(android): add Auth/Room/RTDB instrumented tests and stabilize P3 Compose/SDK tests` |
| `a6f02e0` | `docs(auth): add Task 5.0-5.3 reports, Task 4.1.5 erratum, and verification evidence` (`HEAD`) |

---

## 2. Phân tích Root Cause, Giải pháp & File thay đổi

### 2.1. P1-01 — Lộ giỏ hàng khi lỗi đọc danh sách pending (`UserSessionManager.kt`)

- **Root Cause:**
  1. Trong `mergeOwnedPendingAndActiveGuestCartsLocked`, khi `cartRepository.getPendingGuestOwnersForAccount(targetAccount)` trả về `CartOperationResult.StorageError`, hàm kết thúc sớm và trả `GuestCartMergeStatus.Failed("")` mà **chưa park giỏ `ACTIVE`** đang có trong Room sang `PENDING_MERGE` cho `targetAccount` và cũng không bật khóa phục hồi `CartIsolationState.RecoveryRequired`.
  2. Ngoài ra, trong `verifyAndActivateUserLocked`, khi chuyển tài khoản trực tiếp (`Customer(A) -> signIn(B)` không qua `signOut()`), `UserSessionManager` chưa thực thi `rotateGuestOnLeavingSessionLocked(previousState)` trước khi chuyển sang `VerifyingRole(B)`.
  3. Hệ quả: giỏ `ACTIVE` của tài khoản `A` vẫn mở trong Room; khi chuyển thẳng sang `B` hoặc restart app sau khi mất phiên Auth, Guest mới hoặc `B` có thể nhìn thấy hoặc gộp nhầm món riêng tư (`PRIVATE_A`) của `A`.
- **Giải pháp:**
  - Bổ sung `isolateActiveGuestOnMergeFailureLocked(targetAccount, originalCause, exposeParkedId)`:
    - Ghi nhận khóa phục hồi cho `targetAccount` trước khi gọi `cartRepository.parkActiveGuestSessionForAccount(targetOwner = targetAccount, startFreshGuest = false)`.
    - Nếu park thành công, gỡ khóa an toàn và trả `Failed(guestSessionId = if (exposeParkedId) parkedId else "")` (`exposeParkedId = false` khi lỗi đọc danh sách pending để không suy đoán sai giỏ mục tiêu nếu trước đó còn giỏ `PENDING_MERGE` cũ hơn).
    - Nếu park tiếp tục trả `StorageError`, giữ `CartIsolationState.RecoveryRequired(ownerToIsolate = targetAccount)` bền vững để chặn hoàn toàn Guest và mọi tài khoản khác cho tới khi phục hồi thành công.
  - Gọi `isolateActiveGuestOnMergeFailureLocked` ở cả nhánh `getPendingGuestOwnersForAccount()` lỗi (`exposeParkedId = false`) và nhánh `getActiveGuestOwner()` lỗi (`exposeParkedId = pendingForAccount.isEmpty()`).
  - Trong `verifyAndActivateUserLocked`, nếu `previousState` đã xác thực với UID khác `user.uid`, luôn gọi `rotateGuestOnLeavingSessionLocked(previousState)` trước khi chuyển sang `VerifyingRole(user)`.

### 2.2. P2-01 — Bỏ qua giỏ khách nhưng lại gộp món hoặc xóa nhầm giỏ (`UserSessionManager.kt`, `SessionViewModel.kt`, `CartScreen.kt`)

- **Root Cause:**
  1. `discardPendingGuestCart()` trước đây tự fallback sang `ownedPending.firstOrNull()` khi không xác định được `guestSessionId` (ví dụ `GuestCartMergeStatus.Failed(guestSessionId = "")`), khiến thao tác bỏ qua giỏ mới lỗi lại xóa nhầm giỏ `PENDING_MERGE` cũ hơn (`PRIVATE_A`).
  2. Khi `ownedPending` không chứa mục tiêu (ví dụ giỏ đang chờ vẫn ở trạng thái `ACTIVE` sau lỗi ghi/park, hoặc `guestSessionId` không xác định), `discardPendingGuestCart()` vẫn tiếp tục gọi `mergeOwnedPendingAndActiveGuestCartsLocked(...)`, dẫn tới hành vi người dùng bấm **Bỏ qua** nhưng ứng dụng lại **gộp luôn** giỏ khách vào tài khoản hoặc trả về `Success` giả.
  3. Ở tầng UI/ViewModel (`CartScreen.kt`, `SessionViewModel.kt`), nút Discard vẫn hiển thị kể cả khi `mergeStatus.guestSessionId` rỗng và không gắn `(expectedUid, expectedGeneration, guestSessionId)` tại thời điểm người dùng nhấn nút.
- **Giải pháp:**
  - Cập nhật chữ ký `UserSessionManager.discardPendingGuestCart(guestSessionId: String? = null, expectedUid: String? = null, expectedGeneration: Long? = null)`:
    - Kiểm tra phiên hiện tại là `Customer`, khớp `expectedUid` và `expectedGeneration` (trả `CartOperationResult.WriteAborted` ngay nếu lệch do đổi tài khoản/phiên).
    - Từ chối ngay bằng `CartOperationResult.InvalidInput` nếu `guestSessionId` truyền vào là chuỗi trắng.
    - Kiểm tra `getPendingGuestOwnersForAccount(current.cartOwner)` (nếu lỗi `StorageError` thì trả thẳng `StorageError`, bảo toàn toàn bộ hàng trong Room).
    - Xác định `targetSessionId` **chỉ** từ `guestSessionId` truyền tường minh hoặc `guestSessionId` khác rỗng đang hiển thị trên `Conflict`/`Failed` — **tuyệt đối không fallback sang `ownedPending.firstOrNull()`**. Nếu chưa xác định được (`targetSessionId == null`), trả `CartOperationResult.InvalidInput`, không xóa và không gộp.
    - Nếu `targetSessionId` chưa nằm trong `ownedPending` do còn `ACTIVE` sau lỗi ghi/park trước đó: kiểm tra khóa phục hồi không thuộc tài khoản khác, park đúng phiên `ACTIVE` trùng `targetSessionId` về `current.cartOwner`, xác minh lại `ownedPending` rồi mới xóa đúng `targetSessionId`.
    - Nếu `targetSessionId` vẫn không thuộc `ownedPending` (ví dụ double-click hoặc đã xóa), trả `CartOperationResult.SessionInactive` — không trả `Success` giả và không gọi merge.
    - Chỉ nối tiếp xử lý các giỏ còn lại trong hàng đợi sau khi `discardPendingGuestSessionForAccount` trả `Success` và `transitionGeneration` chưa thay đổi.
  - Cập nhật `SessionViewModel.discardPendingGuestCart(guestSessionId: String)`: bỏ qua chuỗi trắng, chụp `(expectedUid, expectedGen)` tại thời điểm nhấn và chuyển tiếp tường minh sang `UserSessionManager`.
  - Cập nhật `CartRoute`, `CartScreen`, `GuestCartMergeBanner`: callback đổi thành `onDiscardPendingGuestCart: (String) -> Unit = {}`; chỉ hiển thị nút `cart_merge_discard_button` khi `mergeStatus.guestSessionId.isNotBlank()` và truyền đúng `mergeStatus.guestSessionId`. Khi chưa xác định giỏ mục tiêu (`guestSessionId == ""`), chỉ hiển thị nút **Thử lại**.

### 2.3. P3-01 — Không kiểm tra kết quả ghi/xóa khóa phục hồi (`CartIsolationLockStore.kt`, `UserSessionManager.kt`)

- **Root Cause:** `SharedPrefsCartIsolationLockStore` gọi `prefs.edit().putString(...).commit()` và `prefs.edit().remove(...).commit()` nhưng bỏ qua giá trị `Boolean` trả về và không bắt ngoại lệ I/O, khiến `UserSessionManager` mặc định khóa đã được lưu hoặc xóa bền vững ngay cả khi `commit()` trả `false`.
- **Giải pháp:**
  - Đổi chữ ký `CartIsolationLockStore.setPendingOwnerKey(ownerKey: String): Boolean` và `clearPendingOwnerKey(): Boolean`.
  - Trong `SharedPrefsCartIsolationLockStore`, bổ sung `internal constructor(prefs: SharedPreferences)` để kiểm thử trực tiếp trên JVM, kiểm tra giá trị `Boolean` của `commit()` và bắt ngoại lệ để trả `false` kèm log cảnh báo; chú thích `@SuppressLint("ApplySharedPref", "UseKtx")` để giữ nguyên `0` cảnh báo Lint mới.
  - Trong `UserSessionManager`, bổ sung `persistCartIsolationLockLocked` và `clearCartIsolationLockLocked`: hoạt động theo nguyên tắc **fail-closed** — nếu `setPendingOwnerKey` hoặc `clearPendingOwnerKey` trả `false`, giữ `CartIsolationState.RecoveryRequired` trong bộ nhớ để không bao giờ để lệch RAM với đĩa hoặc mở khóa sớm cho Guest/tài khoản khác.

### 2.4. Danh sách file thay đổi trong Task 5.4

| File | Loại | Nội dung chính |
|---|---|---|
| `app/src/main/java/com/example/foodapp/domain/session/CartIsolationLockStore.kt` | Sửa | Trả về `Boolean` từ `commit()` cho `setPendingOwnerKey`/`clearPendingOwnerKey`, bắt lỗi an toàn, thêm constructor `internal` cho unit test |
| `app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt` | Sửa | Xử lý P1-01 (park/khóa khi lỗi đọc pending & đổi UID trực tiếp), P2-01 (explicit discard theo UID/generation/sessionId, phục hồi unparked active, không fallback `firstOrNull`, không merge khi discard), P3-01 (fail-closed theo kết quả `commit()`) |
| `app/src/main/java/com/example/foodapp/core/navigation/SessionViewModel.kt` | Sửa | Bắt buộc truyền `guestSessionId` không rỗng kèm `expectedUid` và `expectedGeneration` chụp tại thời điểm thao tác |
| `app/src/main/java/com/example/foodapp/feature/cart/CartScreen.kt` | Sửa | Ẩn nút Discard khi `guestSessionId` rỗng (chỉ cho Retry); truyền tường minh `mergeStatus.guestSessionId` khi bấm Discard |
| `app/src/test/java/com/example/foodapp/domain/session/Task54CartRecoveryAndDiscardRegressionTest.kt` | Mới | 7 JVM regression tests cho P1-01, P2-01, P3-01 (bao gồm direct switch, restart không Auth, multi-pending, double-click, stale UID/gen, `commit() == false` & exception) |
| `app/src/androidTest/java/com/example/foodapp/feature/AuthSessionAndCartMergeInstrumentedTest.kt` | Sửa | Thêm 2 instrumented tests: Room SQLite thật + Auth Emulator + `SharedPrefsCartIsolationLockStore` và Compose UI `CartScreen` banner test |

---

## 3. Kết quả kiểm thử Trước & Sau sửa

### 3.1. Bộ 9 test mới của Codex (Task 5.3 Review) — Nguyên bản không chỉnh sửa

| Bộ test | Trước khi sửa | Sau khi sửa | Trạng thái | Bằng chứng XML |
|---|---:|---:|---|---|
| `CodexSession53` (JVM, 4 tests) | **0/4 PASS (4 FAIL)** | **4/4 PASS (0 FAIL)** | **PASS** | `baseline/TEST-CodexSession53-before.xml` → `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession53.xml` |
| `CodexRoom53` (Pixel_7a API 35, 5 tests) | Tái hiện lỗi bởi Codex | **5/5 PASS (0 FAIL)** | **PASS** | `xml/codex/TEST-CodexRoom53-api35.xml` |
| `CodexRoom53` (Pixel_8_Pro API 36, 5 tests) | Tái hiện lỗi bởi Codex | **5/5 PASS (0 FAIL)** | **PASS** | `xml/codex/TEST-CodexRoom53-api36.xml` |

> Tất cả **9/9 kịch bản Codex mới** (`4/4` JVM + `5/5` Room SQLite thật trên mỗi AVD) đều chạy nguyên bản bằng `--init-script` của Codex và đạt **100% PASS**.

### 3.2. Các bộ regression Codex trước đây

| Bộ test | Kết quả | Ghi chú | Bằng chứng XML |
|---|---:|---|---|
| `CodexSession52` (JVM) | **1/1 PASS** | Nguyên bản | `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession52.xml` |
| `CodexSession5` (JVM) | **6/6 PASS** | Nguyên bản | `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession5.xml` |
| `CodexGuest41` (JVM) | **3/3 PASS** | Nguyên bản | `xml/codex/TEST-com.example.foodapp.feature.cart.CodexGuest41.xml` |
| `CodexGuest412` (JVM) | **4/4 PASS** | Nguyên bản | `xml/codex/TEST-com.example.foodapp.feature.cart.CodexGuest412.xml` |
| `CodexRoom52` (API 35) | **3/3 PASS** | Nguyên bản | `xml/codex/TEST-CodexRoom52-api35.xml` |
| `CodexRoom52` (API 36) | **3/3 PASS** | Nguyên bản | `xml/codex/TEST-CodexRoom52-api36.xml` |
| `CodexSession51` (JVM) | **4/5 PASS** | 1 test fail đúng precondition cũ tại dòng 126 (đã xác nhận từ Task 5.2–5.3; hành vi tương đương được kiểm chứng PASS ở `CodexRoom52#discardAsBRevised`) | `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession51.xml` |

### 3.3. Build, Lint, Format, Static Checks & APK Audit (sau lần format cuối)

| Hạng mục | Kết quả | Chi tiết |
|---|---|---|
| `ktfmt 0.54 --kotlinlang-style --dry-run --set-exit-if-changed` | **PASS** (exit `0`) | Kiểm tra toàn bộ 6 file Kotlin Task 5.4 |
| `git diff --check` | **PASS** (exit `0`) | Không có whitespace error / conflict marker |
| `codegraph sync` & `codegraph cycles` | **PASS** (exit `0`) | `[OK] No circular imports found` |
| `:app:assembleDebug` | **PASS** (exit `0`) | Build thành công |
| `:app:assembleRelease` | **PASS** (exit `0`) | Build R8 thành công |
| `:app:assembleDebugAndroidTest` | **PASS** (exit `0`) | Build APK test thành công |
| `:app:lintDebug` | **PASS** (`0 errors, 41 warnings`) | **0 cảnh báo mới** so với baseline Task 5.3 (`0 errors, 41 warnings`) |
| `:app:testDebugUnitTest --rerun` | **157/157 PASS** (`0 FAIL`) | 25 suites XML (+7 tests mới trong `Task54CartRecoveryAndDiscardRegressionTest`), lưu tại `xml/jvm/` |
| Release Emulator Audit | **PASS** | `buildConfigForbiddenHits=0`, `manifestForbiddenHits=0` |
| `android analyze --analysis=basic,optimization` | **PASS** | `debugExit=0`, `releaseExit=0` (`android-analyze-debug.log`, `android-analyze-release.log`) |

### 3.4. Kiểm thử Firebase Auth + RTDB Emulator & Node Regression

| Hạng mục | Kết quả | Log bằng chứng |
|---|---|---|
| `node scripts/firebase/validate-seed.mjs --self-test` | **23/23 PASS** (exit `0`) | `firebase-validator.log` |
| `node scripts/firebase/verify-review-findings.mjs` (solo harness) | **8/8 PASS** (exit `0`) | `firebase-harness.log` |
| `node scripts/firebase/verify-emulator-acceptance.mjs` | **18/18 PASS** (exit `0`) | `firebase-acceptance.log` |
| `node --test scripts/firebase/tests/*.test.mjs` — Lượt 1 | **58/58 PASS** (exit `0`) | `firebase-node-run1.log` |
| `node --test scripts/firebase/tests/*.test.mjs` — Lượt 2 | **58/58 PASS** (exit `0`) | `firebase-node-run2.log` |
| Codex `newAddress.mjs` (RTDB Security Rules) | **PASS** (exit `0`) | `firebase-codex-newAddress.log` |

### 3.5. Kiểm thử Android Instrumented, P3 Non-Regression & Live E2E trên 2 AVD

| Hạng mục | `Pixel_7a` (API 35) | `Pixel_8_Pro` (API 36) | Bằng chứng |
|---|---:|---:|---|
| Full Instrumented Clean (`:app:connectedDebugAndroidTest`) | **64/64 PASS** (exit `0`) | **64/64 PASS** (exit `0`) | `xml/api35/TEST-api35-full.xml`, `xml/api36/TEST-api36-full.xml` |
| Dirty-device (`AuthSessionAndCartMergeInstrumentedTest`, không `pm clear`) | **12/12 PASS** (exit `0`) | **12/12 PASS** (exit `0`) | `xml/api35/TEST-api35-dirty-p3.xml`, `xml/api36/TEST-api36-dirty-auth.xml` |
| Không hồi quy 2 test P3 của Task 5.3 (`FirebaseSdkEmulatorIntegrationTest#p201...` & `CartScreenAndNavigationComposeTest#tc03_04...`) | **PASS** (trong clean 64/64) | **PASS** (trong clean 64/64 + dedicated check) | `xml/api35/TEST-api35-full.xml`, `xml/api36/TEST-api36-full.xml` |
| Unmodified `CodexRoom53` | **5/5 PASS** (exit `0`) | **5/5 PASS** (exit `0`) | `xml/codex/TEST-CodexRoom53-api35.xml`, `xml/codex/TEST-CodexRoom53-api36.xml` |
| Unmodified `CodexRoom52` | **3/3 PASS** (exit `0`) | **3/3 PASS** (exit `0`) | `xml/codex/TEST-CodexRoom52-api35.xml`, `xml/codex/TEST-CodexRoom52-api36.xml` |
| Live E2E (đăng nhập, địa chỉ đồng bộ 2 client, Admin & thu hồi quyền live) | **PASS** (3/3 ảnh đã duyệt trực quan) | **PASS** (3/3 ảnh đã duyệt trực quan) | `screenshots/pixel7a_api35/*.png`, `screenshots/pixel8pro_api36/*.png` |

- **Dọn dẹp tài nguyên sau kiểm thử:** Khôi phục sạch seed Firebase Emulator (`SEED_RESTORE_EXIT=0`), tắt hoàn toàn cả 2 AVD và Firebase Emulator (`qemuLeft=0`, `portsLeft=0`).

---

## 4. Patch riêng Task 5.4 & SHA-256 Audit

### 4.1. Kiểm tra Patch tương đối (`docs/asset-review/task-05-4/task-05-4-only.patch`)

- Bao gồm đầy đủ 5 file sửa (`git diff HEAD`) và 1 file mới (`Task54CartRecoveryAndDiscardRegressionTest.kt`) với đường dẫn tương đối `a/` và `b/`.
- Kiểm tra đường dẫn tuyệt đối trong header: `PATCH absHeaderHits=0`.
- Kiểm tra áp dụng ngược trên working tree hiện tại:
  ```powershell
  git apply --reverse --check docs/asset-review/task-05-4/task-05-4-only.patch
  # Exit code: 0
  ```

### 4.2. SHA-256 Audit (`HEAD = a6f02e0` → Working Tree)

Chi tiết lưu tại `docs/asset-review/task-05-4/sha256-audit.txt`:

| File | SHA-256 Trước (`HEAD = a6f02e0`) | SHA-256 Sau (Working Tree) |
|---|---|---|
| `app/src/main/java/com/example/foodapp/core/navigation/SessionViewModel.kt` | `5ef5950add3da042dcb59eaf3d03d49469e82049683bc4345191c233aa420f44` | `d828b433cda23d0972410e8b5591e1f92e844ba06d9cfc010010c6987a150069` |
| `app/src/main/java/com/example/foodapp/domain/session/CartIsolationLockStore.kt` | `5c17d6c473cc2c2b566dc53d9e1253dcaff17800021c16f34e92f5845bb4219c` | `fd05899ac385140f0e536ceb7a1fcf4b6d2c4926bd3defe49343a163e9c982f9` |
| `app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt` | `c4d68c80d43be8fc2d76f07141c611ac1675f87a2da043baba041c9f5fc0f661` | `7de8514fb3b277d0b026f7ef85ea5f9b5b66d47f1b1ec9f560a9a6ee706b0a33` |
| `app/src/main/java/com/example/foodapp/feature/cart/CartScreen.kt` | `1db18ca804ff263ae07eb80506548e2ac9754a6d4579f84f2197752196fc3fbc` | `fed3a8ced91c297b8368715a13382bda353e9de7599454bf87c9c83787bc2403` |
| `app/src/test/java/com/example/foodapp/domain/session/Task54CartRecoveryAndDiscardRegressionTest.kt` | `(NEW FILE)` | `6b45306dc7ce772cbaed63c8295dcf6dbf4a5455075c4d4575df60b5019d821c` |
| `app/src/androidTest/java/com/example/foodapp/feature/AuthSessionAndCartMergeInstrumentedTest.kt` | `776dcbda34120980ccd8e58e24dee1deac6e89d9fd6a8cbe2d18e2ed89600571` | `9188995f8cdbfb5a797b2037541b36462a23e7508ffb9322f429c640a1293162` |

---

## 5. Giới hạn, Rủi ro còn lại & Đánh giá sẵn sàng chuyển sang Task 6

- **Giới hạn đã biết:**
  - Nếu **cả Room SQLite lẫn `SharedPreferences.commit()` cùng thất bại đồng thời** và process bị hệ điều hành kill ngay lập tức trước khi cả hai kho lưu trữ phục hồi, trạng thái khóa chỉ tồn tại trên RAM nên không thể ghi ra đĩa vật lý (giới hạn phần cứng/lưu trữ nền tảng). Trong cùng vòng đời tiến trình, hệ thống fail-closed tuyệt đối (`RecoveryRequired`) và chặn mọi truy cập Guest/tài khoản khác; ngay khi một trong hai cơ chế phục hồi, dữ liệu được cô lập bền vững mà không mất mát.
  - `CodexSession51` giữ kết quả `4/5` do precondition cũ ở dòng 126 (từ Task 5.2 trở đi `B` không thấy conflict banner của `A`); hành vi tương đương được xác minh PASS hoàn toàn qua `CodexRoom52#discardAsBRevised` trên cả 2 AVD.
- **Đánh giá sẵn sàng chuyển sang Task 6 (Checkout & Orders):**
  - Toàn bộ 3 phát hiện của Codex (P1-01, P2-01, P3-01) đã được xử lý triệt để tại root cause, không refactor ngoài phạm vi, không phát sinh lỗi hay cảnh báo Lint mới.
  - Toàn bộ 9 test Codex mới (`4/4` JVM + `5/5` Room trên API 35 + `5/5` Room trên API 36), 157/157 JVM unit tests, 64/64 Android instrumented tests trên mỗi AVD, Firebase Emulator suites và Live E2E đều đạt **PASS**.
  - **Kết luận:** Đủ điều kiện để gửi Codex thực hiện independent code review và chuyển sang **Task 6** sau khi được phê duyệt.
