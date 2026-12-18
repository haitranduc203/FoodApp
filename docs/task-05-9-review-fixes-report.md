# Báo cáo Bàn giao Task 5.9 — Authentication Final Stabilization & Session Consistency

- **Dự án:** `UILoveFoodApp` (`com.example.foodapp`)
- **Baseline:** Task 5.8 (`HEAD = a6f02e0`, giữ nguyên working tree chưa commit của Task 5.4–5.9)
- **Kế hoạch triển khai trước khi code:** [`docs/task-05-9-implementation-plan.md`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/task-05-9-implementation-plan.md)
- **Gói bằng chứng kiểm thử:** [`docs/asset-review/task-05-9/`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-9/)

---

## 1. Công cụ, Skills & Quy trình đã sử dụng

| Công cụ / Skill | Trạng thái | Ghi chú áp dụng |
|---|---|---|
| **CodeGraph** (`AGENTS.md`) | Đã chạy thực tế | Phân tích call graph trước khi lập kế hoạch; chạy cuối `codegraph sync` (exit `0`) và `codegraph cycles` (exit `0`, `[OK] No circular imports found`). |
| **Android CLI (`android`)** | Đã chạy thực tế | `android info`, `android analyze --analysis=basic,optimization` cho cả debug & release APK (đều exit `0`). |
| **Android Skills + `systematic-debugging` + `test-driven-development`** | Đã nạp & áp dụng | Tái hiện lỗi trước khi sửa (`CodexSession58` 0/1 FAIL), phân tích root cause trước khi viết code, kiểm chứng toàn bộ bộ test sau mỗi sửa đổi. |
| **Firebase Local Emulator Suite** | Đã chạy thực tế | Auth (`9099`) & RTDB (`9000`) cho Validator, Acceptance, Harness, Node 2 lượt, Security Rules, instrumented tests, 2-PID process death và Live E2E. |
| **ktfmt 0.54 (`--kotlinlang-style`)** | Đã chạy thực tế | Format 10/10 file Kotlin Task 5.9; `--dry-run --set-exit-if-changed` trả exit `0`. |

---

## 2. Root Cause, Giải pháp & Đối chiếu Implementation Plan

Toàn bộ 4 hạng mục đã được triển khai **đúng khớp 100%** với [`docs/task-05-9-implementation-plan.md`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/task-05-9-implementation-plan.md):

### 2.1. P2-01 — Ngăn khôi phục phiên A sau Process Death (và thống nhất SDK–Manager)
- **Root cause:** Khi A đăng xuất chờ Room park và B bắt đầu `signIn` trước khi đổi SDK, `signOut()` trước đây bỏ qua `authRepository.signOut()` và chỉ lưu `pendingSignOutUid`/`pendingSignOutGen` trong RAM. Khi tạo lại manager hoặc `force-stop` đổi PID, Firebase Auth SDK trên disk vẫn giữ A và khôi phục `Customer(A)`.
- **Giải pháp 2 lớp (Defense-in-Depth):**
  1. **Lớp 1 — Xóa SDK có điều kiện và tuần tự hóa (`AuthRepository.signOutIfCurrentUser` + `sdkAuthMutex` + `authEpoch`):**
     - `FirebaseAuthRepositoryImpl` tuần tự hóa các thao tác mutation SDK (`signInWithEmailAndPassword`, `createUserWithEmailAndPassword`, `signOut`, `signOutIfCurrentUser`) bằng `sdkAuthMutex` nội bộ (thứ tự khóa một chiều `transitionMutex` → `sdkAuthMutex`, tuyệt đối không deadlock) và tăng `authEpoch` nguyên tử khi auth thành công trên SDK.
     - Khi `signOut()` hoàn tất park Room và có auth đồng thời, `signOutIfCurrentUser(expectedUid, expectedAuthEpoch)` lập tức xóa A trên SDK & disk nếu SDK chưa đổi sang user khác và chưa tăng `authEpoch` (bảo toàn tuyệt đối `A -> B` trong `CodexSdk56` và `A -> A` đăng nhập lại cùng UID!).
  2. **Lớp 2 — Nhật ký thu hồi bền vững trước commit (`SessionRevocationStore`):**
     - Tạo [`SessionRevocationStore.kt`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/domain/session/SessionRevocationStore.kt) (chỉ lưu `pending_revoked_uid`, **không lưu mật khẩu hay ID token**), inject qua `DatabaseModule` và tự gắn per-`FirebaseApp` qua `FirebaseAuthRepositoryImpl.defaultSessionRevocationStore()` cho cả constructor 4 tham số.
     - `signOut()` & `handleSessionExpiredInternal()` ghi đồng bộ `markPendingRevocation(previousUid)` (`SharedPreferences.commit()`) **TRƯỚC** Room park và SDK signOut; chỉ xóa khi SDK không còn giữ `previousUid` hoặc khi `signIn`/`register` mới thành công.
     - Lúc startup (`handleAuthStateChanged(AuthState.Authenticated)`), kiểm tra `sessionRevocationStore.readPendingRevocation()` **TRƯỚC** khi chuyển sang `VerifyingRole`/`Customer`/`Admin`:
       - `Present(uid)` khớp `user.uid` → gọi `signOutIfCurrentUser(uid)`, giữ `Guest`, **không bao giờ phát `Customer`/`Admin` kể cả tạm thời**.
       - `ReadError` (dữ liệu hỏng/không đọc được) → **fail-closed**, gọi `authRepository.signOut()` và ở `Guest`.

### 2.2. P3-01 — Đồng bộ hoàn tất đăng xuất (loại bỏ flake 2/5 của `CodexSdk57` trên API 36)
- **Root cause:** `scheduleReconcileAfterFailedAuthAttempt()` trước đây chạy fire-and-forget qua `applicationScope.launch`, nên `signIn()` có thể trả `AuthResult.Error` trước khi deferred sign-out kết thúc.
- **Giải pháp:** Chuyển sang `reconcileAfterFailedAuthAttempt(failedRequestGen)` bọc `withContext(NonCancellable)` dùng `transitionMutex.tryLock()`:
  - Khi `transitionMutex` rảnh (sau khi `signOut` đã trả về): hoàn tất `executeDeferredSignOutIfNeededLocked()` **đồng bộ trước khi `signIn`/`register` trả lỗi**.
  - Khi `transitionMutex` đang bị giữ bởi `signOut()` đang park Room: không block caller (tránh deadlock với kịch bản `CodexSession55`/`CodexRoom55`), lập lịch reconcile ngay sau khi khóa được nhả.
- **Kết quả:** `CodexSdk57` đạt **10/10 PASS trên API 35** và **10/10 PASS trên API 36** (từ 2/5 ở Task 5.8).

### 2.3. P3-02 — Loại bỏ nguy cơ tự động đăng ký lại trên Production
- **Root cause:** `runWithFreshSocketOnKeepAliveEof` trong `FirebaseAuthRepositoryImpl` tự gọi lại `createUserWithEmailAndPassword` trên cả debug và release khi `currentUser == null` và gặp bất kỳ `SocketException` nào.
- **Giải pháp:** Xóa hoàn toàn `runWithFreshSocketOnKeepAliveEof` khỏi cả `registerWithEmail` và `signInWithEmail`. `createUserWithEmailAndPassword` chỉ chạy **đúng 1 lần**, ánh xạ lỗi EOF/Socket/IO sang `AuthError.NetworkError` tách biệt với `EmailAlreadyInUse`/`Unknown`. Người dùng có thể đăng nhập lại an toàn và `createUserProfileIfAbsent` phục hồi hồ sơ mà không ghi đè hồ sơ đã có.
- **Ổn định hóa `task51_p205`:** Dù đã bỏ hoàn toàn auto-retry, `task51_p205` vẫn đạt **5/5 PASS trên API 35** và **5/5 PASS trên API 36**.

### 2.4. Improvement — Đồng bộ nguyên tử Generation & Journal Epoch
- **Root cause:** `AtomicLong.incrementAndGet()` và `_sessionGenerationFlow.value = next` (và `journalErrorEpoch`) là 2 thao tác rời rạc.
- **Giải pháp:** Xóa `AtomicLong` trùng lặp, dùng nguồn duy nhất `_sessionGenerationFlow.updateAndGet { it + 1L }` và `_journalErrorEpochFlow.updateAndGet { it + 1L }`. Đã kiểm chứng stress 8 thread × 25 lượt (200 lượt đồng thời trên `Dispatchers.Default`) hoàn toàn đơn điệu và `CodexJournal57` đạt **1/1 PASS**.

---

## 3. Sơ đồ Trạng thái Phiên sau khi Sửa

```mermaid
stateDiagram-v2
    [*] --> Initializing
    Initializing --> Guest : "Unauthenticated | Revoked(A)->signOutIfCurrentUser | RevocationReadError (fail-closed)"
    Initializing --> VerifyingRole : "Authenticated(U) & Revocation Missing/OtherUid"
    Guest --> VerifyingRole : "signIn(U)/register(U) success (clearPendingRevocation)"
    VerifyingRole --> Customer : "Role=CUSTOMER (profile sync + atomic cart merge)"
    VerifyingRole --> Admin : "Role=ADMIN (no guest merge)"
    VerifyingRole --> RoleVerificationFailed : "Reload/Role read error (fail-closed)"
    Customer --> Guest : "signOut/Expired (persist revocation -> park cart -> signOutIfCurrentUser -> clear)"
    Admin --> Customer : "Live Roles/{uid}=CUSTOMER (instant revoke)"
    Admin --> RoleVerificationFailed : "Live Roles/{uid} error (instant revoke)"
    Admin --> Guest : "signOut/Expired (persist revocation -> rotate guest -> signOutIfCurrentUser -> clear)"
```

---

## 4. Danh sách File Thay đổi & Kiểm toán SHA-256 (Task 5.8 → Task 5.9)

Chi tiết tại [`sha256-audit.txt`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-9/sha256-audit.txt) và bản diff tương đối [`task-05-9-only.patch`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-9/task-05-9-only.patch) (`PATCH_ABS_HEADER_HITS=0`, `git apply --reverse --check` exit `0`).

| File | Loại | SHA-256 BEFORE (Task 5.8) | SHA-256 AFTER (Task 5.9) |
|---|---|---|---|
| `app/src/main/java/com/example/foodapp/domain/session/SessionRevocationStore.kt` | Added | `NEW_FILE` | `B73EA9A4299B18B44AC85830913A45AA411CB9D1D345F0452C1F667B063040AA` |
| `app/src/main/java/com/example/foodapp/domain/repository/AuthRepository.kt` | Modified | `B06E091D208C37EB786C0D5D25A9E9C8C04DFFC588F8EA28C20D790381FD408F` | `C5BE06A7D5A8E318433811D660EE3A2D1310683C35BCA7386084C20D7B0802C1` |
| `app/src/main/java/com/example/foodapp/data/repository/FirebaseAuthRepositoryImpl.kt` | Modified | `9C92C746EBC3D54B67004F57DA672D81CC92EB03C5E7D0779F86E89A06177450` | `7B74B2CCC285675C8FA881D9B7FA1FBA6907D53DE99098553D07C01305C07480` |
| `app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt` | Modified | `18B51590D0643D21D1CDA427A26D0B85B45EE016DC5226644C9C1676A1FBA6B1` | `0787DE3E1852E21A8E77B4FEB00DE14C7AD91B310FDB3039C3206671450F4F24` |
| `app/src/main/java/com/example/foodapp/di/DatabaseModule.kt` | Modified | `43A02E0DED49723EDB27981CDC4F8F9CFB10CEFADF7CB5623C93D0F13D3A760B` | `E3F08046AEA0A23833FD1A2F8667798CBD6967D8E59CBF613C492A5A0B13CE0D` |
| `app/src/test/java/com/example/foodapp/testutil/FakeAuthAndUserRepositories.kt` | Modified | `0163B5EEF71662721ABA840B20CCD15DF4CDED1876F807449A79E3626E620552` | `4D2EF134E1102F60F3F896B981081A6D412B1EC4F9503877F74E0CFD988955FC` |
| `app/src/test/java/com/example/foodapp/domain/session/Task57AuthSyncAndDialogSafetyRegressionTest.kt` | Modified | `20F1A8385DA11A02EEC6D43837D3C05F3369F4AB3810B5463502D502CEC35071` | `42C8D69ED476F780B9182B235BAC123CEC1DE73C2BF6A122EA97F401303C714C` |
| `app/src/test/java/com/example/foodapp/domain/session/Task58SessionSafetyAndDialogGenerationRegressionTest.kt` | Modified | `D4C5E1F695009602BAFB2A1DF3897CBE5770FA87D1B9C10436FACDAD9E681953` | `895D16BBCA16D35CAC81F776AFE132ED8492B89442ED8BDE8319F78F0BEC986F` |
| `app/src/test/java/com/example/foodapp/domain/session/Task59AuthStabilizationRegressionTest.kt` | Added | `NEW_FILE` | `A949B45B4C7831AE1511CD4300F1AE41A7A00ADFEE314796E2ADBA065380DD13` |
| `app/src/androidTest/java/com/example/foodapp/feature/Task59ProcessDeathRestartInstrumentedTest.kt` | Added | `NEW_FILE` | `2DED5642837B534581D644642D0085837ECF97D7C1CE0BDF2CAFBE2C3D5E4406` |

---

## 5. Tổng hợp Kết quả Kiểm thử Sau Format Cuối

### 5.1. Build, Lint, Format & Static Audit
- `:app:assembleDebug`, `:app:assembleRelease`, `:app:assembleDebugAndroidTest`: **PASS** (exit `0`).
- `:app:lintDebug`: **PASS** (0 errors, 41 warnings — 0 warning mới).
- `android analyze` Debug & Release APKs: **PASS** (exit `0`).
- Release Emulator Audit: `buildConfigForbiddenHits=0`, `manifestForbiddenHits=0`.
- `ktfmt 0.54 --dry-run`: exit `0`; `git diff --check`: exit `0`; `codegraph sync` & `codegraph cycles`: exit `0` (`[OK] No circular imports found`).
- `task-05-9-only.patch`: `PATCH_ABS_HEADER_HITS=0`, `git apply --reverse --check` exit `0`; `XML_PARSE_ERRORS=0`, `SECRET_OR_PERSONAL_PATH_LEAKS=0`.

### 5.2. Official JVM & Toàn bộ Codex JVM Probes Nguyên bản
| Bộ test | Trước sửa (Task 5.8) | Sau sửa (Task 5.9) |
|---|---|---|
| Official JVM Unit Tests (30 suites, gồm 5 test mới Task 5.9) | 173/173 | **178/178 PASS** |
| **`CodexSession58`** (nguyên bản) | **0/1 FAIL** (`recreatedManagerA=true`) | **1/1 PASS** |
| `CodexSession57` / `CodexJournal57` / `CodexSession56` | 3/3 PASS | **3/3 PASS** |
| `CodexSession55` (2) / `54` (2) / `53` (4) / `52` (1) / `5` (6) / `Guest41` (3) / `Guest412` (4) | 22/22 PASS | **22/22 PASS** |
| `CodexSession51` (nguyên bản) | 4/5 | **4/5** (precondition cũ dòng 126 từ Task 5.1) |

### 5.3. Firebase Local Emulator Suite (AVD tắt, `QEMU=0`)
- Seed Validator: **23/23 PASS**
- Emulator Acceptance: **18/18 PASS**
- Verification Harness (`verify-review-findings.mjs`): **8/8 PASS**
- Node Regression Run 1 & Run 2: **58/58 PASS** & **58/58 PASS**
- Codex `newAddress.mjs` (Security Rules): **PASS**

### 5.4. Kiểm thử Android Thực tế trên 2 AVD (`Pixel_7a` API 35 & `Pixel_8_Pro` API 36)
| Hạng mục kiểm thử | `Pixel_7a` (API 35) | `Pixel_8_Pro` (API 36) |
|---|---|---|
| Official Clean Full Instrumented Suite | **69/69 PASS** | **69/69 PASS** |
| Official Dirty-Device Auth Suite (không `pm clear`) | **15/15 PASS** | **15/15 PASS** |
| Stress 5×: `RoomCartInstrumentedTest` | **5/5 PASS** | **5/5 PASS** |
| Stress 5×: `task51_p205` (không auto-retry đăng ký) | **5/5 PASS** | **5/5 PASS** |
| **Codex `Review55Suite` nguyên bản (10 class, gồm `CodexSdk57` & `CodexSdk58`)** | **20/20 PASS** | **20/20 PASS** |
| **Codex `CodexSdk57` lặp 10 lượt liên tiếp** | **10/10 PASS** | **10/10 PASS** *(Task 5.8: 2/5)* |
| **Process Death thật 2-PID (`Task59ProcessDeathRestartInstrumentedTest`, 3 lượt)** | **3/3 PASS** (`pidBefore=6913, 7036, 7150 → PID mới`) | **3/3 PASS** (`pidBefore=6559, 6666, 6771 → PID mới`) |
| Live E2E 10 bước (10/10 PNG đã kiểm tra trực quan mỗi AVD) | **10/10 PASS** | **10/10 PASS** |

#### Ghi chú minh bạch về `CodexRestart58` nguyên bản & Lỗi trung gian trong quá trình triển khai
- **`CodexRestart58` nguyên bản (`api35/api36-codexrestart58-orig.log`):** `setupBeforeStop` dừng tại tiền điều kiện dòng 76 (`check(out is AuthResult.Error && stillSdkA && m.sessionState.value == UserSessionState.Guest)`) vì với kiến trúc Task 5.9, `signOut()` đã xóa A khỏi `FirebaseAuth` SDK ngay lập tức (`stillSdkA == false`, `out is AuthResult.Success`). Không coi lỗi tiền điều kiện này là bằng chứng PASS; thay vào đó chúng tôi giữ nguyên `CodexRestart58` và chứng minh trực tiếp kịch bản process death **khắc nghiệt hơn** (cắt nguồn bằng `adb shell am force-stop` ngay giữa Room park khi SDK trên disk **vẫn còn giữ A**!) qua [`Task59ProcessDeathRestartInstrumentedTest.kt`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/androidTest/java/com/example/foodapp/feature/Task59ProcessDeathRestartInstrumentedTest.kt) — đạt **3/3 PASS** trên cả API 35 và API 36 với PID thực sự đổi mỗi lượt, xác nhận `sdk == null`, `sessionState == Guest` và **0 lần phát tạm thời `Customer(A)`/`Admin(A)`**.
- **Lỗi trung gian đã phát hiện & xử lý trong quá trình làm:**
  1. Phiên bản đầu của `reconcileAfterFailedAuthAttempt` dùng `transitionMutex.withLock` chặn khi `signOut()` đang giữ khóa Room, làm `CodexSession55` & `Task56` timeout → đã chuyển sang `transitionMutex.tryLock()` + fallback `applicationScope.launch`, loại bỏ hoàn toàn deadlock.
  2. Kotlin interface delegation (`object : AuthRepository by auth`) bỏ qua wrapper `override suspend fun signOut()` khi gọi `signOutIfCurrentUser` → đã giữ nhánh gọi trực tiếp `authRepository.signOut()` khi `!hasInFlightAuthAfter(gen)`, bảo toàn toàn bộ `Task55`.

---

## 6. Tự Review & Đánh giá Chuyển sang Task 6

- **Kiểm tra phản ví dụ:** Đã rà soát 5 phản ví dụ trọng yếu (process death trước/sau `commit()` & giữa Room park, đăng nhập lại cùng UID `A -> A` bảo vệ bằng `authEpoch`, `signIn(B)` lỗi trong khi `signOut(A)` giữ mutex, `signIn(B)` lỗi sau khi `signOut(A)` trả về, và server tạo tài khoản rồi rớt socket trước khi trả response) — tất cả đều an toàn và đã có regression test deterministic.
- **Dọn dẹp:** Đã khôi phục seed sạch (`FINAL_SEED_RESTORE_EXIT=0`), build lại test APK chuẩn (`CODEX_RESIDUE_COUNT=0`), tắt toàn bộ AVD và Firebase Emulator (`QEMU_LEFT=0`, `PORTS_LEFT=0`), giữ nguyên `HEAD = a6f02e0` (chưa commit/push).
- **Đánh giá khách quan:** Toàn bộ các rủi ro về cô lập phiên, process death, đồng bộ SDK–Manager, đăng ký trùng lặp và tính đơn điệu generation đã được giải quyết tận gốc và kiểm chứng định lượng trên cả JVM, Firebase Emulator và 2 AVD thật (API 35 & API 36). **Đủ điều kiện an toàn để chuyển sang Task 6** sau khi Codex hoàn tất independent code review.
