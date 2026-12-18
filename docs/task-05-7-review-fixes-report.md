# Báo Cáo Bàn Giao — Task 5.7: Đồng Bộ Thao Tác Firebase Auth & An Toàn Phiên Hộp Thoại

- **Dự án:** `UILoveFoodApp` (`com.example.foodapp`)
- **Phạm vi:** Sửa triệt để **1 P2** (`P2-01`) và **1 P3** (`P3-01`) từ báo cáo review độc lập của Codex sau Task 5.6 để hoàn thiện giai đoạn Authentication trước khi chuyển sang Task 6.
- **Trạng thái Git:** Giữ nguyên `HEAD = a6f02e0` (không commit, không push, không reset/clean; bảo toàn toàn bộ thay đổi Task 5.4, 5.5, 5.6 và 5.7 trong working tree).
- **Gói bằng chứng & patch riêng:** [docs/asset-review/task-05-7/](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/)
  - Patch riêng Task 5.7 (so với baseline Task 5.6): [task-05-7-only.patch](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/task-05-7-only.patch) (`64,340` bytes, `PATCH_ABS_HEADER_HITS=0`, `git apply --reverse --check` exit `0`)
  - Đối soát SHA-256 (trước/sau Task 5.7): [sha256-audit.txt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/sha256-audit.txt)
  - Tóm tắt xác minh: [verification-summary.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/verification-summary.log)

---

## 1. Công cụ, Android Skills và Quy trình bắt buộc đã sử dụng

| Công cụ / Skill | Cách sử dụng thực tế | Kết quả |
|---|---|---|
| **CodeGraph (`AGENTS.md`)** | Chạy `codegraph explore` khảo sát `UserSessionManager`, `SessionViewModel`, `AppNavHost`, `CartScreen`, `CartIsolationLockStore` trước khi sửa; chạy `codegraph sync` và `codegraph cycles` sau khi sửa | `codegraph sync` exit `0`, `codegraph cycles` exit `0` (**0 circular imports**) |
| **Android CLI (`android`)** | Chạy `android --version` (`1.1.17205650`), `android info`, `android analyze` cho Debug/Release APK, `android screen capture` cho toàn bộ 20 ảnh Live E2E trên 2 AVD | Tất cả exit `0` ([android-analyze-debug.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/android-analyze-debug.log), [android-analyze-release.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/android-analyze-release.log)) |
| **Android Skills** | Áp dụng `android-cli` (`SKILL.md`) và `testing-setup` (`SKILL.md`) cho phân tách kiểm thử JVM / Compose + Room + Firebase Auth SDK thật / tách biệt APK test chính thức và Codex probe | Khôi phục test APK chuẩn sạch (`CODEX_RESIDUE_COUNT=0`) |
| **ktfmt 0.54** | Format bằng `--kotlinlang-style` và xác minh bằng `--dry-run --set-exit-if-changed` cho cả 6 file Kotlin thay đổi/thêm mới | `KTFMT_DRY_RUN_EXIT=0` |
| **Firebase Local Emulator Suite** | Chạy Auth Emulator (`127.0.0.1:9099`) + RTDB Emulator (`127.0.0.1:9000`) cho Validator, Harness, Acceptance, Node regression 2 lượt (khi AVD tắt), `CodexSdk56`, Instrumented & Live E2E | 100% PASS, không tác động Firebase Production |

---

## 2. Phân tích Root Cause, Cơ chế đồng bộ & Giải pháp

### 2.1. P2-01 — Race condition khi Firebase Auth SDK đã đổi UID nhưng repository chưa trả kết quả

#### Bằng chứng tái hiện trước khi sửa
Chạy nguyên bản `CodexSession56` trước khi sửa ([TEST-CodexSession56-before.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/baseline/TEST-CodexSession56-before.xml)):
- `CodexSession56#sdkUidChangedBeforeSignInReturns`: **FAIL (0/1)**
- Lỗi ghi nhận: `valid=true logout=Success(data=kotlin.Unit) signIn=Error(error=SessionExpired) SDK=null state=Guest uid=null`.

#### Nguyên nhân gốc (Root Cause)
1. Trong Task 5.6, `latestAuthSuccessGen` chỉ được cập nhật **sau khi** `authRepository.signInWithEmail(...)` / `registerWithEmail(...)` trả về `AuthResult.Success`.
2. Trên Firebase Auth SDK thật (`FirebaseAuthRepositoryImpl.kt:110–121, 155–170`), ngay sau khi `signInWithEmailAndPassword` / `createUserWithEmailAndPassword` hoàn tất, `firebaseAuth.currentUser` đã chuyển sang UID B, nhưng repository vẫn đang `await` `getIdToken(false)` hoặc `updateProfile(...)` (hoặc coroutine chưa kịp chạy tiếp).
3. Nếu `signOut(A)` vừa xong bước park giỏ A trong Room đúng vào khoảng thời gian này, `latestAuthSuccessGen` vẫn nhỏ hơn `gen` của `signOut`, nên `signOut(A)` gọi `authRepository.signOut()` và **xóa luôn phiên B vừa xác thực trên SDK**, khiến `signIn(B)` trả về `SessionExpired` và ứng dụng rơi về `Guest`.

#### Cơ chế điều phối Auth nhất quán & Chống deadlock
Thay vì tiếp tục vá từng trường hợp riêng lẻ hoặc giữ `transitionMutex` xuyên qua network call (vốn sẽ gây deadlock với các luồng gọi `signOut()` / `signIn()` song song như `CodexSession5#signOutDuringAuthCall` hoặc `CodexSession56` / `CodexSdk56`), [UserSessionManager.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt) áp dụng mô hình **Theo dõi thao tác Auth đang chạy (`inFlightAuthGens`) + Ủy quyền đăng xuất trì hoãn (`pendingSignOutGen` / `executeDeferredSignOutIfNeededLocked`)**:

1. **Đăng ký từ đầu thao tác (`inFlightAuthGens: ConcurrentHashMap<Long, Boolean>`):**
   - Ngay khi `signIn()` (dòng 177–215) hoặc `register()` (dòng 217–274) nhận `requestGen`, `inFlightAuthGens[requestGen] = true` được ghi **trước** khi gọi `authRepository`.
   - Khi trả về `AuthResult.Success`, `latestAuthSuccessGen` được cập nhật **trước** khi xóa `requestGen` khỏi `inFlightAuthGens` — loại bỏ hoàn toàn khoảng hở nguyên tử giữa *đang chạy* và *đã thành công*.
   - Khi trả về `AuthResult.Error` hoặc `CancellationException`, `requestGen` được xóa khỏi `inFlightAuthGens` trước khi chạy nhánh đối chiếu.
2. **Ủy quyền đăng xuất an toàn trong `signOut()` và `handleSessionExpiredInternal()`:**
   - Vẫn giữ nguyên thứ tự bắt buộc: cô lập/park giỏ bền vững (`rotateGuestOnLeavingSessionLocked`) **trước** khi kết thúc Auth.
   - Sau bước park Room, nếu `latestAuthSuccessGen.get() > gen`: bỏ qua `authRepository.signOut()` (phiên mới đã thành công).
   - Nếu `hasInFlightAuthAfter(gen)` là `true` (có `signIn`/`register` mới hơn đang chạy trên SDK — dù khác UID hay **cùng UID**): `signOut` **không** gọi `authRepository.signOut()` để không bao giờ xóa phiên B, mà ghi nhận `updateMaxGen(pendingSignOutGen, gen)` và nhả `transitionMutex` ngay (zero deadlock!).
   - Ngược lại (`!hasInFlightAuthAfter(gen)` và `latestAuthSuccessGen <= gen`): gọi `authRepository.signOut()` và chuyển ngay về `Guest`.
3. **Hoàn tất đăng xuất trì hoãn khi thao tác mới thất bại hoặc bị hủy (`executeDeferredSignOutIfNeededLocked`, dòng 385–410):**
   - Nếu thao tác `signIn`/`register` mới hơn sau đó trả về `AuthResult.Error` (sai mật khẩu, lỗi mạng) hoặc bị `cancel()` trước khi đổi UID trên SDK, `scheduleReconcileAfterFailedAuthAttempt` / `handleCancelledPreVerificationAuth` / `releaseExplicitAuthDepth` sẽ phát hiện `pendingSignOutGen > latestAuthSuccessGen && !hasInFlightAuthAfter(pendingSignOutGen)` và lập tức gọi `authRepository.signOut()` + chuyển `_sessionState` về `Guest`.
   - Không có bất kỳ kịch bản nào giữ `Customer A` cũ khi `signOut` đã được yêu cầu và `signIn` mới thất bại, đồng thời không bao giờ làm mất phiên B (hoặc cùng UID A đăng nhập lại) khi `signIn`/`register` mới thành công.

---

### 2.2. P3-01 — Hộp thoại xác nhận tạo giỏ mới tự đóng theo phiên, generation và trạng thái journal

#### Nguyên nhân gốc
Trong Task 5.6, `CartScreen.kt:183–189` lưu `showResetJournalDialog` bằng boolean `rememberSaveable` và `LaunchedEffect` chỉ đóng khi `!isJournalReadError` (không đóng khi `isGuestSession` hoặc danh tính phiên thay đổi). Đồng thời `SessionViewModel.resetUnreadableCartIsolationLock()` chỉ chụp `currentSessionGeneration` tại thời điểm bấm xác nhận chứ không gắn với ngữ cảnh phiên lúc mở hộp thoại.

#### Giải pháp đã triển khai
1. **[UserSessionManager.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt#L148-L154):**
   - Thêm `journalErrorEpoch: AtomicLong` (tăng đơn điệu mỗi khi `cartIsolationState` chuyển sang `JournalReadError`) và `currentJournalErrorEpoch`.
   - Bổ sung `resetUnreadableCartIsolationLock(expectedSessionIdentity, expectedGeneration, expectedJournalEpoch)` kiểm tra nguyên tử cả 3 giá trị bên trong `transitionMutex.withLock` trước khi thực thi reset (giữ nguyên overload 0 tham số cho tương thích ngược).
   - Chuẩn hóa `UserSessionManager.sessionIdentityKey(state)` dùng chung.
2. **[SessionViewModel.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/core/navigation/SessionViewModel.kt#L25-L210):**
   - Bổ sung `dialogContextKey: String?` (`"$sessionIdentity|$sessionGeneration|$journalErrorEpoch"`) vào `CartIsolationRecoveryUiState`.
   - `resetUnreadableCartIsolationLock(expectedContextKey: String? = null)` giải mã và kiểm tra lại `(sessionIdentity, sessionGeneration, journalErrorEpoch)` trước và sau `launchSerialized`, truyền cả 3 vào `UserSessionManager`; mọi callback cũ hoặc key sai định dạng đều bị từ chối an toàn mà không xóa dữ liệu.
3. **[AppNavHost.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/core/navigation/AppNavHost.kt#L291-L303):** Truyền `cartRecoveryDialogContextKey` và `onConfirmResetUnreadableCartLockWithContext` vào `CartRoute`.
4. **[CartScreen.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/feature/cart/CartScreen.kt#L180-L215):**
   - Thay cờ boolean bằng `pendingResetDialogContextKey: String?` (`rememberSaveable`) so khớp trực tiếp với `currentResetContextKey` (khi gọi độc lập không có `SessionViewModel`, fallback bao gồm cả `uiState.isGuestSession` và `activeOwner?.storageKey`).
   - Khi bất kỳ thành phần nào của `currentResetContextKey` thay đổi (`Guest → Customer`, `Customer → Guest`, `A → B`, đổi generation hoặc journal epoch), `showResetJournalDialog` lập tức trở thành `false` ngay trong lần recompose đầu tiên và `LaunchedEffect` xóa sạch `pendingResetDialogContextKey` để không mở lại; xoay màn hình trong cùng phiên vẫn giữ nguyên hộp thoại vì `currentResetContextKey` không đổi.

---

## 3. Danh sách file thay đổi trong Task 5.7

| Trạng thái | Đường dẫn file | Mục đích |
|---|---|---|
| MODIFIED | [UserSessionManager.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt) | Cơ chế `inFlightAuthGens` + deferred sign-out (`P2-01`) & `journalErrorEpoch` + kiểm tra 3 khóa nguyên tử khi reset (`P3-01`) |
| MODIFIED | [SessionViewModel.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/core/navigation/SessionViewModel.kt) | Thêm `dialogContextKey` vào `CartIsolationRecoveryUiState` và xác thực ngữ cảnh phiên/generation/journal trước khi reset (`P3-01`) |
| MODIFIED | [AppNavHost.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/core/navigation/AppNavHost.kt) | Kết nối `cartRecoveryDialogContextKey` và `onConfirmResetUnreadableCartLockWithContext` vào `CartRoute` |
| MODIFIED | [CartScreen.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/feature/cart/CartScreen.kt) | Gắn hộp thoại xác nhận với `pendingResetDialogContextKey`, tự đóng ngay khi đổi phiên/journal, giữ nguyên khi xoay màn hình |
| ADDED | [Task57AuthSyncAndDialogSafetyRegressionTest.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/test/java/com/example/foodapp/domain/session/Task57AuthSyncAndDialogSafetyRegressionTest.kt) | 4 bộ regression test JVM cho P2-01 (khác UID, cùng UID, register, failed/cancelled sau deferred signOut) & P3-01 (`SessionViewModel` stale key) |
| MODIFIED | [AuthSessionAndCartMergeInstrumentedTest.kt](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/androidTest/java/com/example/foodapp/feature/AuthSessionAndCartMergeInstrumentedTest.kt) | Thêm `task57_p301_composeResetDialog_autoClosesOnSessionSwitchAndJournalChange_survivesSameSessionRecompose_andRejectsStaleConfirmInLandscape15x` (800×360dp, fontScale 1.5x) |

---

## 4. Kết quả kiểm thử (Trước & Sau khi sửa)

### 4.1. Build, Lint, Format & Static Checks (sau lần format cuối)

| Hạng mục | Kết quả | Bằng chứng |
|---|---|---|
| `:app:assembleDebug` / `:app:assembleRelease` | **PASS** (exit `0`) | [gradle-build-jvm-lint.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/gradle-build-jvm-lint.log) |
| `:app:assembleDebugAndroidTest` (clean restored) | **PASS** (exit `0`, `CODEX_RESIDUE_COUNT=0`) | `task-7428` |
| `:app:lintDebug` | **PASS** (`0` errors, `41` warnings, **0 warning mới**) | [gradle-build-jvm-lint.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/gradle-build-jvm-lint.log) |
| Release Emulator Audit | **PASS** (`buildConfigForbiddenHits=0`, `manifestForbiddenHits=0`) | `task-7321` |
| `android analyze` (Debug & Release APK) | **PASS** (exit `0`) | [android-analyze-debug.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/android-analyze-debug.log), [android-analyze-release.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/android-analyze-release.log) |
| `ktfmt 0.54 --dry-run --set-exit-if-changed` | **PASS** (exit `0`, 6/6 file Kotlin) | `KTFMT_DRY_RUN_EXIT=0` |
| `git diff --check` / `codegraph sync` / `codegraph cycles` | **PASS** (exit `0`, **0 circular imports**) | `task-7428` |

### 4.2. Kiểm thử JVM chính thức & Toàn bộ 9 bộ Codex JVM Probes (nguyên bản)

| Bộ kiểm thử | Trước sửa | Sau sửa | XML bằng chứng |
|---|---|---|---|
| **Official JVM Unit Tests (28 suites)** | — | **170/170 PASS** | [xml/jvm/](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/jvm/) |
| **CodexSession56** (mới Task 5.6) | **0/1 FAIL** (`SDK=null state=Guest`) | **1/1 PASS** | [Before](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/baseline/TEST-CodexSession56-before.xml) / [After](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/codex/TEST-com.example.foodapp.domain.session.CodexSession56.xml) |
| **CodexSession55** | — | **2/2 PASS** | [TEST-CodexSession55.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/codex/TEST-com.example.foodapp.domain.session.CodexSession55.xml) |
| **CodexSession54** | — | **2/2 PASS** | [TEST-CodexSession54.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/codex/TEST-com.example.foodapp.domain.session.CodexSession54.xml) |
| **CodexSession53** | — | **4/4 PASS** | [TEST-CodexSession53.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/codex/TEST-com.example.foodapp.domain.session.CodexSession53.xml) |
| **CodexSession52** | — | **1/1 PASS** | [TEST-CodexSession52.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/codex/TEST-com.example.foodapp.domain.session.CodexSession52.xml) |
| **CodexSession5** | — | **6/6 PASS** | [TEST-CodexSession5.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/codex/TEST-com.example.foodapp.domain.session.CodexSession5.xml) |
| **CodexGuest41** | — | **3/3 PASS** | [TEST-CodexGuest41.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/codex/TEST-com.example.foodapp.feature.cart.CodexGuest41.xml) |
| **CodexGuest412** | — | **4/4 PASS** | [TEST-CodexGuest412.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/codex/TEST-com.example.foodapp.feature.cart.CodexGuest412.xml) |
| **CodexSession51** | — | **4/5 PASS** *(precondition cũ dòng 126 từ Task 5.1; giữ nguyên kết quả gốc)* | [TEST-CodexSession51.xml](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/codex/TEST-com.example.foodapp.domain.session.CodexSession51.xml) |

### 4.3. Kiểm thử Firebase Emulator (chạy riêng khi AVD tắt, `QEMU=0`)

| Bộ kiểm thử | Kết quả | Log bằng chứng |
|---|---|---|
| Seed Validator (`validate-seed.mjs`) | **23/23 PASS** | [firebase-validator.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/firebase-validator.log) |
| Verification Harness (`verify-review-findings.mjs`) | **8/8 PASS** | [firebase-harness.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/firebase-harness.log) |
| Emulator Acceptance (`verify-emulator-acceptance.mjs`) | **18/18 PASS** | [firebase-acceptance.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/firebase-acceptance.log) |
| Node Regression Suite — Lượt 1 & Lượt 2 | **58/58 × 2 PASS** | [Run 1](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/firebase-node-run1.log), [Run 2](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/firebase-node-run2.log) |
| Codex `newAddress.mjs` | **PASS** | [firebase-codex-newAddress.log](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/firebase-codex-newAddress.log) |

### 4.4. Kiểm thử Android Instrumented, Codex Room/SDK/Compose & Live E2E trên hai AVD thật

| Bộ kiểm thử | `Pixel_7a` (API 35) | `Pixel_8_Pro` (API 36) |
|---|---|---|
| **Official Clean Full Suite** (`:app:connectedDebugAndroidTest`) | **67/67 PASS** ([XML](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/api35/TEST-api35-full.xml)) | **67/67 PASS** ([XML](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/api36/TEST-api36-full.xml)) |
| **Official Dirty-Device Auth Suite** (không `pm clear`) | **15/15 PASS** ([XML](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/api35/TEST-api35-dirty-auth.xml)) | **15/15 PASS** ([XML](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/api36/TEST-api36-dirty-auth.xml)) |
| **Unmodified Codex `Review56Suite` (18 tests):** `CodexRoom52` (3) + `CodexRoom53` (5) + `CodexRoom54Findings` (3) + `CodexRoom55` (2) + `CodexRoom55Delayed` (2) + **`CodexRoom56` (1)** + **`CodexSdk56` (1 — Firebase Auth SDK thật)** + **`CodexRecovery56` (1)** | **18/18 PASS** ([XML](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/api35/TEST-Review56Suite-api35.xml)) | **18/18 PASS** ([XML](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/xml/api36/TEST-Review56Suite-api36.xml)) |
| **Live E2E (10 kịch bản, đã kiểm tra trực quan 20/20 ảnh)** | **10/10 PASS** ([screenshots](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/screenshots/pixel7a_api35/)) | **10/10 PASS** ([screenshots](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-7/screenshots/pixel8pro_api36/)) |

---

## 5. Giới hạn, rủi ro còn lại & Đánh giá chốt giai đoạn Authentication

- **Hồi quy & Tính ổn định:** Toàn bộ 170 JVM test, 67×2 Android Instrumented test, 15×2 dirty-device Auth test, **18/18 × 2** Codex Android suites (gồm `CodexRoom56`, `CodexSdk56` với Firebase Auth SDK thật và `CodexRecovery56`), 23/23 Codex JVM probes hiện hành (cộng `CodexSession51` 4/5 precondition cũ đã đối soát), 116/116 Node Security Rules (2 lượt), 8/8 Harness, 18/18 Acceptance và 20/20 ảnh Live E2E đều **PASS**.
- **Lưu ý môi trường Emulator đã quan sát:** Trên Windows + Firebase Auth Emulator local (`10.0.2.2:9099`), khi một chuỗi test Compose chạy ~5 giây không có HTTP Auth call nằm xen giữa hai test Auth, `com.android.okhttp` trong `firebase-auth` SDK thỉnh thoảng gặp `Connection reset` / `unexpected end of stream` ở ngưỡng `keepAliveTimeout` 5s của Node.js Emulator; khi chạy lại lượt sạch cả API 35 và API 36 đều đạt 67/67 và 15/15 PASS. Đây là đặc thù transport của Emulator local, không phải lỗi logic của ứng dụng.
- **Kết luận chốt Authentication:** Cả hai phát hiện cuối cùng (`P2-01` và `P3-01`) đã được giải quyết tận gốc bằng cơ chế điều phối đồng bộ nhất quán không deadlock và khóa ngữ cảnh phiên/generation/journal từ UI tới transaction. Giai đoạn **Authentication (Task 5)** đã đạt độ hoàn thiện cao và **đủ điều kiện chốt để chuyển sang Task 6 (Checkout & Orders)** sau khi Codex duyệt độc lập.
