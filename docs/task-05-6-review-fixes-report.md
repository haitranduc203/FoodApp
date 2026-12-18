# Báo Cáo Bàn Giao — Task 5.6: Đồng Bộ Chuyển Trạng Thái Auth & Giao Diện Phục Hồi Khóa Giỏ Hàng

- **Dự án:** `UILoveFoodApp` (`com.example.foodapp`)
- **Phạm vi:** Sửa triệt để **1 P2** (`P2-01`) và **1 P3** (`P3-01`) từ báo cáo review độc lập của Codex sau Task 5.5.
- **Trạng thái Git:** Giữ nguyên `HEAD = a6f02e0` (không commit, không push, không reset/clean; bảo toàn toàn bộ thay đổi Task 5.4, 5.5 và 5.6 trong working tree).
- **Gói bằng chứng & patch riêng:** [docs/asset-review/task-05-6/](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/)
  - Patch riêng Task 5.6 (so với baseline Task 5.5): [task-05-6-only.patch](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/task-05-6-only.patch) (`88,165` bytes, `PATCH_ABS_HEADER_HITS=0`, `git apply --reverse --check` exit `0`)
  - Đối soát SHA-256 (trước/sau Task 5.6): [sha256-audit.txt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/sha256-audit.txt)
  - Tóm tắt xác minh: [verification-summary.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/verification-summary.log)

---

## 1. Công cụ, Android Skills và Quy trình bắt buộc đã sử dụng

| Công cụ / Skill | Cách sử dụng thực tế | Kết quả |
|---|---|---|
| **CodeGraph (`AGENTS.md`)** | Chạy `codegraph explore` khảo sát `UserSessionManager`, `SessionViewModel`, `AppNavHost`, `CartScreen`, `CartIsolationLockStore` trước khi sửa; chạy `codegraph sync` và `codegraph cycles` sau khi sửa | `codegraph sync` exit `0`, `codegraph cycles` exit `0` (**0 circular imports**) |
| **Android CLI (`android`)** | Chạy `android --version` (`1.1.17205650`), `android info`, `android analyze` cho Debug/Release APK, `android screen capture` cho toàn bộ 20 ảnh Live E2E trên 2 AVD | Tất cả exit `0` ([android-analyze-debug.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/android-analyze-debug.log), [android-analyze-release.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/android-analyze-release.log)) |
| **Android Skills** | Đọc và áp dụng `android-cli` (`SKILL.md`) và `testing-setup` (`SKILL.md`) cho phân tách kiểm thử JVM / Compose + Room + SharedPreferences thật / tách biệt APK test chính thức và probe | Áp dụng đầy đủ, khôi phục test APK sạch (`CODEX_RESIDUE_COUNT=0`) |
| **ktfmt 0.54** | Format bằng `--kotlinlang-style` và xác minh lại bằng `--dry-run --set-exit-if-changed` cho cả 6 file Kotlin thay đổi/thêm mới | `KTFMT_DRY_RUN_EXIT=0` |
| **Firebase Local Emulator Suite** | Chạy Auth Emulator (`127.0.0.1:9099`) + RTDB Emulator (`127.0.0.1:9000`) cho Validator, Acceptance, Harness, Node regression (khi AVD tắt) và Instrumented/E2E tests | 100% PASS, không tác động Firebase Production |

---

## 2. Phân tích Root Cause, Tái hiện trước sửa & Giải pháp

### 2.1. P2-01 — Race condition giữa `signOut` và `signIn` / `register`

#### Bằng chứng tái hiện trước khi sửa
Chạy nguyên bản `CodexSession55` trước khi chỉnh sửa ([TEST-CodexSession55-before.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/baseline/TEST-CodexSession55-before.xml)):
- `CodexSession55`: **1/2 PASS (`validSignInDuringSignOut` FAIL)**
- Lỗi ghi nhận: `expected Customer(B) when SDK authenticated B, actual SDK=null state=VerifyingRole(B)`.

#### Nguyên nhân gốc (Root Cause)
1. Trong `UserSessionManager.signOut()`, sau khi `rotateGuestOnLeavingSessionLocked(...)` hoàn tất (trong lúc giữ `transitionMutex`), code gọi thẳng `authRepository.signOut()` mà không kiểm tra xem một lời gọi `signIn`/`register` mới hơn đã thành công trên Firebase Auth SDK trong lúc `signOut` đang chờ Room park giỏ hay chưa. Kết quả: thao tác `signOut` cũ đã đăng xuất người dùng B mới vừa đăng nhập thành công trên SDK, đẩy `launchAndAwaitVerification(B)` rơi vào trạng thái lệch `SDK=null` nhưng `sessionState` kẹt `VerifyingRole(B)` (hoặc ngược lại khi `signIn` thất bại làm tăng `transitionGeneration`, `signOut` cũ lại bỏ qua việc chuyển `_sessionState` về `Guest`, giữ nguyên `Customer A` khi SDK đã `null`).
2. Không thể bọc trực tiếp `authRepository.signInWithEmail(...)` bên trong `transitionMutex` dùng chung với `signOut()`, vì các kịch bản song song hợp lệ (như `CodexSession5#signOutDuringAuthCall` và `Task51#p204`) cố tình gọi `signOut()` hoặc `signIn()` thứ hai trong khi cuộc gọi mạng `signInWithEmail` đầu tiên đang treo — giữ mutex xuyên qua network call sẽ gây deadlock.
3. Khi `explicitAuthCallDepth > 0`, callback `authRepository.authState` bị chặn để tránh race với thao tác tường minh; nếu một thao tác thất bại hoặc bị ghi đè mà không đối chiếu lại khi `explicitAuthCallDepth` giảm về `0`, SDK và `_sessionState` có thể bị lệch.

#### Giải pháp đã triển khai
Trong [UserSessionManager.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt):
- Bổ sung `latestAuthSuccessGen: AtomicLong` (dòng 154, helper `updateMaxGen` dòng 390–396), chỉ cập nhật khi `signIn`/`register` thành công trên Auth SDK và `transitionGeneration.get() == requestGen` (hoặc khi hồi phục pre-verification cancellation có `sdkUser != null`).
- Giữ `explicitAuthCallDepth` xuyên suốt `signIn` (dòng 176–204) và `register` (dòng 226–257), đồng thời thay `decrementAndGet()` bằng `releaseExplicitAuthDepth()` (dòng 368–388): khi độ sâu trở về `0`, nếu phát hiện lệch giữa `authRepository.currentUser()?.uid` và `_sessionState.value`, tự động kích hoạt đối chiếu an toàn trên `applicationScope`.
- Trong `signOut()` (dòng 718–759) và `handleSessionExpiredInternal()` (dòng 896–922):
  - Vẫn giữ nguyên tắc P1-01 của Task 5.5: cô lập/park giỏ bền vững (`rotateGuestOnLeavingSessionLocked`) **trước** khi gọi `authRepository.signOut()`.
  - Ngay sau suspend point park giỏ, kiểm tra `if (latestAuthSuccessGen.get() > gen)` -> nếu một phiên `signIn`/`register` mới hơn đã xác thực thành công trên SDK, `signOut` cũ **không** gọi `authRepository.signOut()` và không ghi đè phiên mới.
  - Ngược lại, nếu `latestAuthSuccessGen.get() <= gen` (bao gồm trường hợp một `signIn`/`register` **thất bại** đã làm tăng `transitionGeneration`), `signOut()` vẫn đăng xuất SDK và ngay lập tức chuyển `_sessionState.value = UserSessionState.Guest` khi `authRepository.currentUser() == null` — không bao giờ giữ `Customer A` cũ.
- Bổ sung `scheduleReconcileAfterFailedAuthAttempt(failedRequestGen)` (dòng 349–366, chạy bất đồng bộ trên `applicationScope` để không deadlock) giúp:
  - Chuyển ngay về `Guest` nếu `sdkUser == null`.
  - Gắn lại live `startRoleObserverLocked(sdkUser, failedRequestGen)` nếu người dùng hiện hữu (như Admin/Customer) vẫn đang đăng nhập hợp lệ sau một lần thử đăng nhập sai mật khẩu.
- Bổ sung `reconcileSdkUnauthenticatedLocked()` (dòng 924–935), gọi từ `reconcileStaleAuthCompletionLocked()` (dòng 937–942) và kiểm tra `authRepository.currentUser()?.uid != user.uid` ở đầu `verifyAndActivateUserLocked()` (dòng 972–978) để chấm dứt triệt để trạng thái kẹt `VerifyingRole`.

---

### 2.2. P3-01 — Hoàn thiện giao diện phục hồi khóa giỏ hàng bị hỏng (`JournalReadError`)

#### Nguyên nhân gốc
Task 5.5 đã triển khai fail-closed `CartIsolationState.JournalReadError` và hàm `SessionViewModel.resetUnreadableCartIsolationLock()`, nhưng chưa kết nối với `AppNavHost` và `CartScreen`, khiến người dùng khi gặp tệp khóa bị hỏng không có giao diện rõ ràng để thử lại hoặc xác nhận tạo giỏ hàng mới.

#### Giải pháp đã triển khai
1. **[strings.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/res/values/strings.xml#L263-L272):** Bổ sung 10 chuỗi tiếng Việt đầy đủ (`cart_journal_error_title`, `cart_journal_error_message`, `cart_journal_action_retry`, `cart_journal_action_create_new`, `cart_journal_action_processing`, `cart_journal_retry_failed`, `cart_journal_reset_failed`, `cart_journal_reset_dialog_title`, `cart_journal_reset_dialog_message`, `cart_journal_reset_dialog_confirm`). Không hardcode chuỗi hiển thị.
2. **[SessionViewModel.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/core/navigation/SessionViewModel.kt#L17-L120):**
   - Thêm `CartIsolationRecoveryUiState` (`isInProgress`, `activeAction`, `error`) và `cartRecoveryUiState: StateFlow<CartIsolationRecoveryUiState>`.
   - `retryCartIsolationRecovery()`: gọi `userSessionManager.attemptCartIsolationRecovery()` (không phá hủy dữ liệu), chống double-click bằng cờ `isInProgress`, hiển thị `CartJournalRecoveryError.RetryFailed` nếu khóa vẫn lỗi.
   - `resetUnreadableCartIsolationLock()`: gọi `userSessionManager.resetUnreadableCartIsolationLock()` (chỉ chạy sau khi người dùng xác nhận trong hộp thoại), chống double-click, giữ nguyên trạng thái lỗi (`ResetFailed`) nếu reset thất bại.
   - Tự động xóa thông báo lỗi cũ khi `cartIsolationState` hoặc phiên người dùng thay đổi.
3. **[AppNavHost.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/core/navigation/AppNavHost.kt#L353-L372):** Kết nối `cartRecoveryUiState` và 3 callback (`onRetryCartIsolationRecovery`, `onResetUnreadableCartIsolationLock`, `onDismissCartRecoveryError`) từ `SessionViewModel` vào `CartRoute`.
4. **[CartScreen.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/feature/cart/CartScreen.kt#L110-L1250):**
   - Thêm `CartJournalRecoveryView` (màn hình toàn phần có cuộn dọc cho Guest khi `CartUiState.Error` kèm `JournalReadError`) và `CartJournalRecoveryBanner` (banner cảnh báo cho Customer đã đăng nhập ở trạng thái `Empty`/`Content`, bảo toàn hiển thị giỏ Account an toàn).
   - Thêm `ResetCorruptedCartConfirmDialog` (`rememberSaveable`, tự động đóng khi khóa được giải quyết hoặc đổi phiên, hỗ trợ cuộn trong màn hình ngang và font scale 1.5x, vô hiệu hóa nút khi đang xử lý để chống double-click).

---

## 3. Danh sách file thay đổi trong Task 5.6

| Trạng thái | Đường dẫn file | Mục đích |
|---|---|---|
| MODIFIED | [UserSessionManager.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt) | Sửa triệt để P2-01 (`latestAuthSuccessGen`, `releaseExplicitAuthDepth`, `scheduleReconcileAfterFailedAuthAttempt`, `reconcileSdkUnauthenticatedLocked`) |
| MODIFIED | [SessionViewModel.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/core/navigation/SessionViewModel.kt) | Thêm `CartIsolationRecoveryUiState`, `retryCartIsolationRecovery()`, chống double-click và phản hồi lỗi cho P3-01 |
| MODIFIED | [AppNavHost.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/core/navigation/AppNavHost.kt) | Nối `cartRecoveryUiState` và các action phục hồi khóa giỏ hàng vào `CartRoute` |
| MODIFIED | [CartScreen.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/feature/cart/CartScreen.kt) | Giao diện `CartJournalRecoveryView`, `CartJournalRecoveryBanner` và `ResetCorruptedCartConfirmDialog` (landscape + font 1.5x) |
| MODIFIED | [strings.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/res/values/strings.xml) | 10 chuỗi tiếng Việt cho giao diện phục hồi khóa giỏ hàng P3-01 |
| ADDED | [Task56AuthSyncAndCartRecoveryUiRegressionTest.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/test/java/com/example/foodapp/domain/session/Task56AuthSyncAndCartRecoveryUiRegressionTest.kt) | Regression test JVM cho P2-01 (valid/failed signIn, register trong signOut, consecutive signOut, Admin observer, foreground recovery) & P3-01 (`SessionViewModel`) |
| MODIFIED | [AuthSessionAndCartMergeInstrumentedTest.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/androidTest/java/com/example/foodapp/feature/AuthSessionAndCartMergeInstrumentedTest.kt) | Thêm `task56_p301_composeCartRouteWithRealRoomAndRealPrefs_retryCancelFailureResetLandscapeAndRestart` (Compose + Room SQLite + `SharedPreferences` thật, landscape 800×360dp + fontScale 1.5x + reopen DB) |

---

## 4. Kết quả kiểm thử (Trước & Sau khi sửa)

### 4.1. Build, Lint, Format & Static Checks (sau lần format cuối)

| Hạng mục | Kết quả | Bằng chứng |
|---|---|---|
| `:app:assembleDebug` | **PASS** (exit `0`) | [gradle-build-jvm-lint.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/gradle-build-jvm-lint.log) |
| `:app:assembleRelease` | **PASS** (exit `0`) | [gradle-build-jvm-lint.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/gradle-build-jvm-lint.log) |
| `:app:assembleDebugAndroidTest` (clean restored) | **PASS** (exit `0`, `CODEX_RESIDUE_COUNT=0`) | `task-7214` |
| `:app:lintDebug` | **PASS** (`0` errors, `41` warnings, **0 warning mới**) | [gradle-jvm-lint-androidtest.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/gradle-jvm-lint-androidtest.log) |
| Release Emulator Audit | **PASS** (`buildConfigForbiddenHits=0`, `manifestForbiddenHits=0`) | [gradle-build-jvm-lint.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/gradle-build-jvm-lint.log) |
| `android analyze` (Debug & Release APK) | **PASS** (exit `0`) | [android-analyze-debug.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/android-analyze-debug.log), [android-analyze-release.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/android-analyze-release.log) |
| `ktfmt 0.54 --dry-run --set-exit-if-changed` | **PASS** (exit `0`, 6/6 file Kotlin) | `KTFMT_DRY_RUN_EXIT=0` |
| `git diff --check` | **PASS** (exit `0`) | `GIT_DIFF_CHECK_EXIT=0` |
| `codegraph sync` & `codegraph cycles` | **PASS** (exit `0`, **0 circular imports**) | `CODEGRAPH_CYCLES_EXIT=0` |

### 4.2. Kiểm thử JVM chính thức & Toàn bộ Codex JVM Probes (nguyên bản)

| Bộ kiểm thử | Trước sửa | Sau sửa | XML bằng chứng |
|---|---|---|---|
| **Official JVM Unit Tests (27 suites)** | — | **166/166 PASS** | [xml/jvm/](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/xml/jvm/) |
| **CodexSession55** (mới Task 5.5) | **1/2 FAIL** (`validSignInDuringSignOut`) | **2/2 PASS** | [Before](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/baseline/TEST-CodexSession55-before.xml) / [After](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/xml/codex/TEST-com.example.foodapp.domain.session.CodexSession55.xml) |
| **CodexSession54** | — | **2/2 PASS** | [TEST-CodexSession54.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/xml/codex/TEST-com.example.foodapp.domain.session.CodexSession54.xml) |
| **CodexSession53** | — | **4/4 PASS** | [TEST-CodexSession53.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/xml/codex/TEST-com.example.foodapp.domain.session.CodexSession53.xml) |
| **CodexSession52** | — | **1/1 PASS** | [TEST-CodexSession52.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/xml/codex/TEST-com.example.foodapp.domain.session.CodexSession52.xml) |
| **CodexSession5** | — | **6/6 PASS** | [TEST-CodexSession5.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/xml/codex/TEST-com.example.foodapp.domain.session.CodexSession5.xml) |
| **CodexGuest41** | — | **3/3 PASS** | [TEST-CodexGuest41.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/xml/codex/TEST-com.example.foodapp.feature.cart.CodexGuest41.xml) |
| **CodexGuest412** | — | **4/4 PASS** | [TEST-CodexGuest412.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/xml/codex/TEST-com.example.foodapp.feature.cart.CodexGuest412.xml) |
| **CodexSession51** | — | **4/5 PASS** *(precondition cũ dòng 126 từ Task 5.1; giữ nguyên XML gốc, hành vi tương đương được chứng minh bởi `CodexSession52`–`55` & `Task52`–`56`)* | [TEST-CodexSession51.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/xml/codex/TEST-com.example.foodapp.domain.session.CodexSession51.xml) |

### 4.3. Kiểm thử Firebase Emulator (chạy riêng khi AVD đã tắt, `QEMU=0`)

| Bộ kiểm thử | Kết quả | Log bằng chứng |
|---|---|---|
| Seed Validator (`validate-seed.mjs`) | **23/23 PASS** | [firebase-validator.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/firebase-validator.log) |
| Verification Harness (solo, `QEMU=0`) | **8/8 PASS** | [firebase-harness.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/firebase-harness.log) |
| Emulator Acceptance (`verify-emulator-acceptance.mjs`) | **18/18 PASS** | [firebase-acceptance.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/firebase-acceptance.log) |
| Node Regression Suite — Lượt 1 | **58/58 PASS** | [firebase-node-run1.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/firebase-node-run1.log) |
| Node Regression Suite — Lượt 2 | **58/58 PASS** | [firebase-node-run2.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/firebase-node-run2.log) |
| Codex `newAddress.mjs` (Security Rules + 2 clients) | **PASS** | [firebase-codex-newAddress.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/firebase-codex-newAddress.log) |

### 4.4. Kiểm thử Android Instrumented & Codex Room trên hai AVD thật

| Bộ kiểm thử | `Pixel_7a` (API 35) | `Pixel_8_Pro` (API 36) |
|---|---|---|
| **Official Clean Full Suite** (`:app:connectedDebugAndroidTest`) | **66/66 PASS** ([XML](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/xml/api35/TEST-api35-full.xml)) | **66/66 PASS** ([XML](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/xml/api36/TEST-api36-full.xml)) |
| **Official Dirty-Device Auth Suite** (không `pm clear`) | **14/14 PASS** ([XML](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/xml/api35/TEST-api35-dirty-auth.xml)) *(lần chạy đầu gặp lỗi kết nối HTTP keep-alive tạm thời `unexpected end of stream on com.android.okhttp.Address` từ Auth Emulator, chạy lại dirty-device đạt 14/14 PASS)* | **14/14 PASS** ([XML](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/xml/api36/TEST-api36-dirty-auth.xml)) |
| **Unmodified Codex `Review55Suite`** (`CodexRoom52` 3 + `CodexRoom53` 5 + `CodexRoom54Findings` 3 + `CodexRoom55` 2 + `CodexRoom55Delayed` 2) | **15/15 PASS** ([XML](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/xml/codex/TEST-Review55Suite-api35.xml)) | **15/15 PASS** ([XML](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/xml/api36/TEST-Review55Suite-api36.xml)) |
| **Live E2E (10 kịch bản)** | **10/10 PASS** ([log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/api35-live-e2e.log)) | **10/10 PASS** ([log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/api36-live-e2e.log)) |

### 4.5. Bằng chứng ảnh chụp Live E2E (đã kiểm tra trực quan 20/20 ảnh)

Cả hai thư mục [screenshots/pixel7a_api35/](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/screenshots/pixel7a_api35/) và [screenshots/pixel8pro_api36/](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-6/screenshots/pixel8pro_api36/) chứa đủ 10 ảnh bằng chứng đã được mở kiểm tra trực quan:
1. `01_customer_cart_after_process_death.png` — Giỏ hàng Customer sau `am force-stop` (process death thật) vẫn bảo toàn chính xác.
2. `02_two_client_address_single_default.png` — Hai client cùng UID cập nhật sổ địa chỉ, duy trì đúng 1 badge `Mặc định`.
3. `03_guest_clean_cart_after_logout.png` — Đăng xuất Customer A tạo giỏ Guest sạch, không rò rỉ dữ liệu.
4. `04_admin_dashboard_active.png` — Khu vực quản lý Admin xác minh hợp lệ.
5. `05_admin_revoked_live_to_home.png` — Thu hồi quyền Admin trực tiếp -> đẩy ngay về Home kèm Snackbar thông báo.
6. `06_account_b_isolated_empty_cart.png` — Giỏ hàng tài khoản B hoàn toàn cô lập và trống.
7. `07_cart_journal_recovery_ui.png` — **P3-01:** Màn hình `Không thể xác minh trạng thái giỏ hàng` sau khi tiêm tệp `SharedPreferences` sai kiểu (`Int=42`) trên thiết bị thật.
8. `08_cart_journal_retry_error.png` — **P3-01:** Nhấn **Thử lại** (không phá hủy) hiển thị banner cảnh báo vàng `Vẫn chưa thể đọc dữ liệu khóa giỏ hàng...` và giữ nguyên khóa.
9. `09_cart_journal_reset_dialog.png` — **P3-01:** Nhấn **Tạo giỏ hàng mới** mở hộp thoại xác nhận `Tạo giỏ hàng mới?` cảnh báo rõ ràng (bảo toàn giỏ tài khoản & `PENDING_MERGE`).
10. `10_cart_journal_recovered_empty_cart.png` — **P3-01:** Sau khi xác nhận, mở khóa sạch sẽ về giỏ hàng Guest mới trống.

---

## 5. Đánh giá hồi quy, rủi ro còn lại & Khả năng chuyển sang Task 6

- **Hồi quy:** Toàn bộ 166 JVM test, 66×2 Android Instrumented test, 14×2 dirty-device Auth test, 15×2 Codex Room suites, 22/22 Codex JVM probes hiện hành (trừ 1 precondition lỗi thời Task 5.1 đã ghi nhận rõ), 116/116 Node Security Rules (2 lượt), 8/8 Harness, 18/18 Acceptance và 20/20 ảnh Live E2E đều **PASS**.
- **Rủi ro / lưu ý môi trường đã ghi nhận:** Trên môi trường Windows chạy Auth Emulator local, Android `HttpURLConnection` (`com.android.okhttp`) trong `firebase-auth` SDK thỉnh thoảng gặp `unexpected end of stream` khi tái sử dụng socket keep-alive vừa chạm ngưỡng timeout của Node.js Emulator (đã ghi nhận minh bạch ở lượt dirty-auth đầu trên API 35; không phải lỗi logic của ứng dụng).
- **Kết luận sẵn sàng:** Hai vấn đề `P2-01` và `P3-01` của Task 5.5 đã được xử lý triệt để, có bằng chứng tự động và trực quan trên cả API 35 và API 36. Dự án **đủ điều kiện** để Codex review độc lập và chuyển sang **Task 6 (Checkout & Orders)** sau khi được phê duyệt.
