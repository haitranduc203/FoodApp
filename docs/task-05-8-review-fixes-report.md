# Báo cáo Bàn giao Task 5.8 — Session Safety & Android Test Stability

- **Dự án:** `UILoveFoodApp` (`com.example.foodapp`)
- **Baseline:** Task 5.7 (Git `HEAD = a6f02e0`, giữ nguyên working tree chưa commit của Task 5.4–5.8 theo yêu cầu)
- **Phạm vi:** Sửa triệt để 1 phát hiện **P2**, 1 phát hiện **P3** và ổn định hóa **2 Android regression test** từ báo cáo independent code review Task 5.7 của Codex. Không triển khai Task 6, không tác động Firebase Production, không commit/push.
- **Gói bằng chứng kiểm thử:** [`docs/asset-review/task-05-8/`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-8/)

---

## 1. Công cụ, Android Skills & Quy trình đã sử dụng

| Công cụ / Skill | Trạng thái | Ghi chú áp dụng thực tế |
|---|---|---|
| **CodeGraph** (`AGENTS.md`) | Đã chạy thực tế | Khảo sát caller/impact trước khi sửa; cuối task chạy `codegraph sync` (exit `0`) và `codegraph cycles` (exit `0`, `[OK] No circular imports found`). |
| **Android CLI (`android`)** | Đã chạy thực tế | Kiểm tra môi trường (`android info`), kiểm tra APK sau build (`android analyze` cho cả debug & release APK đều exit `0`). |
| **Android Skills (`android-cli`, `testing-setup`)** | Đã nạp & áp dụng | Áp dụng quy trình kiểm thử phân tầng (JVM + instrumented Room/Firebase Emulator thật trên 2 AVD API 35 & API 36 + kiểm chứng sạch/bẩn + stress test 5×). |
| **Firebase CLI & Local Emulator Suite** | Đã chạy thực tế | Chạy thật Firebase Auth Emulator (`9099`) & RTDB Emulator (`9000`) cho toàn bộ Validator, Harness, Acceptance, Node 2 lượt, Codex `newAddress.mjs`, instrumented tests và Live E2E. |
| **ktfmt 0.54 (`--kotlinlang-style`)** | Đã chạy thực tế | Format toàn bộ 7 file Kotlin thay đổi/thêm mới; kiểm tra cuối `--dry-run --set-exit-if-changed` trả exit `0`. |

---

## 2. Tái hiện lỗi trước khi sửa & Phân tích Root Cause

### 2.1. P2-01 — `signOut()` báo `Success` khi phiên A vẫn còn hoạt động trên SDK & UI
- **Vị trí:** [`UserSessionManager.kt`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt)
- **Tái hiện trước khi sửa:** Chạy nguyên bản `CodexSession57` -> **0/1 FAIL** (`docs/asset-review/task-05-8/baseline/TEST-CodexSession57-before.xml`). Khi A đang `signOut()` và chờ Room park giỏ, B bắt đầu `signIn()` nhưng Firebase Auth SDK chưa chuyển sang B; nhánh `hasInFlightAuthAfter(gen)` trước đây trả `AuthResult.Success` trong khi `sdkUser` vẫn là A và `_sessionState` vẫn giữ `Customer(A)`.
- **Root cause:**
  1. `signOut()` và `handleSessionExpiredInternal()` coi mọi `hasInFlightAuthAfter(gen)` đều đồng nghĩa với việc phiên mới đã thay thế A ở SDK, nên không thu hồi `_sessionState` của A và vẫn báo `AuthResult.Success`.
  2. Khi `_sessionState` đã thu hồi A về `Guest` nhưng SDK vẫn giữ A (để tránh phá `signIn(B)` đang chạy), nếu `signIn(B)` bị cancel trước khi đổi SDK thì `handleCancelledPreVerificationAuth()` cần nhận diện `sdkUser.uid == pendingSignOutUid` để thực hiện deferred SDK `signOut()`, thay vì hiểu nhầm A là user mới đăng nhập.
- **Giải pháp:**
  - Bổ sung `pendingSignOutUid: AtomicReference<String?>`.
  - Khi `hasInFlightAuthAfter(gen)` đúng:
    - Nếu `sdkUser == null` -> đặt `_sessionState = Guest`, xóa `pendingSignOutUid`, trả `AuthResult.Success`.
    - Nếu `previousUid != null && sdkUser.uid != previousUid` (SDK đã chuyển sang B) -> giữ luồng chuyển sang `VerifyingRole(sdkUser)`, xóa `pendingSignOutUid`, trả `AuthResult.Success` (bảo toàn hoàn toàn `CodexSession56` & `CodexSdk56`).
    - Nếu `sdkUser.uid == previousUid` (SDK vẫn đang giữ A) -> thu hồi ngay lập tức quyền truy cập của A trên Manager (`_sessionState = Guest`, đóng role/profile listener của A), ghi nhận `pendingSignOutUid = previousUid` & `pendingSignOutGen = gen` để thực hiện deferred SDK sign-out ngay khi thao tác B kết thúc thất bại/hủy, và trả `AuthResult.Error(AuthError.SessionExpired)` — **tuyệt đối không báo `Success` khi SDK vẫn giữ A**.
  - Trong `handleCancelledPreVerificationAuth()`, kiểm tra `isSdkStillPendingSignOutUser` (`pendingSignOutGen > latestAuthSuccessGen && sdkUser.uid == pendingSignOutUid.get()`) trước khi kích hoạt `sdkUser`, đảm bảo khi B bị hủy trước khi đổi SDK thì A bị đăng xuất triệt để trên cả SDK và Manager.

### 2.2. P3-01 — `cartRecoveryUiState.dialogContextKey` giữ generation cũ sau `signIn` thất bại
- **Vị trí:** [`UserSessionManager.kt`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt), [`SessionViewModel.kt`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/core/navigation/SessionViewModel.kt)
- **Ghi chú minh bạch về `CodexJournal57`:** Thư mục `review57/probes/` không đính kèm file nguồn `CodexJournal57.kt` (chỉ có XML lỗi gốc `TEST-com.example.foodapp.domain.session.CodexJournal57.xml`). Chúng tôi đã tái hiện đúng kịch bản và assertion gốc trong [`Task58SessionSafetyAndDialogGenerationRegressionTest.kt`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/test/java/com/example/foodapp/domain/session/Task58SessionSafetyAndDialogGenerationRegressionTest.kt).
- **Root cause:** `transitionGeneration` và `journalErrorEpoch` là `AtomicLong`, không phải luồng reactive nên `combine` trong `SessionViewModel` không phát lại khi `signIn`/`register` thất bại (trường hợp `sessionState` vẫn là `Guest` và `cartIsolationState` vẫn là `JournalReadError`).
- **Giải pháp:**
  - Chuyển `sessionGenerationFlow: StateFlow<Long>` (cập nhật trong `nextTransitionGeneration()`) và `journalErrorEpochFlow: StateFlow<Long>` (cập nhật trong `updateCartIsolationState()`) thành reactive `StateFlow`.
  - Đưa cả hai `StateFlow` vào `combine` của `cartRecoveryUiState` và `init` cleanup observer trong `SessionViewModel`, giúp `dialogContextKey` cập nhật ngay lập tức khi generation thay đổi, tự đóng dialog cũ, từ chối xác nhận stale key, và mở lại dialog nhận key mới hợp lệ.

### 2.3. Ổn định hóa Test 1 — `RoomCartInstrumentedTest` (`SQLiteConnectionPool closed`)
- **Vị trí:** [`RoomCartInstrumentedTest.kt`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/androidTest/java/com/example/foodapp/data/local/RoomCartInstrumentedTest.kt) (`twoSessionCrudAndLiveFlowIsolation_collectorsNeverLeakAcrossOwners`)
- **Root cause:** Khối `finally` gọi `cancel()` trên 4 collector coroutine (`j1`, `j2`, `jA`, `jActive`) rồi đóng ngay `db.close()` mà không `join()`, khiến Room invalidation tracker có thể truy cập `SQLiteConnectionPool` ngay lúc pool đang đóng.
- **Giải pháp:** Trong `finally`, chạy `withContext(NonCancellable) { listOf(j1, j2, jA, jActive).forEach { it.cancel() }; listOf(j1, j2, jA, jActive).forEach { it.join() } }` trước khi gọi `db.close()`. Không thêm sleep hay nới timeout.

### 2.4. Ổn định hóa Test 2 — `task51_p205` (`Error(Unknown)` trên Auth Emulator)
- **Vị trí:** [`FirebaseAuthRepositoryImpl.kt`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/data/repository/FirebaseAuthRepositoryImpl.kt), [`AuthSessionAndCartMergeInstrumentedTest.kt`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/androidTest/java/com/example/foodapp/feature/AuthSessionAndCartMergeInstrumentedTest.kt)
- **Root cause:** Firebase Auth Emulator (Node.js) đóng kết nối HTTP/1.1 keep-alive sau 5 giây rảnh, trong khi `com.android.okhttp` bên trong Firebase Android SDK giữ pool lâu hơn. Khi gọi `createUserWithEmailAndPassword` đúng lúc socket bị đóng ở phía server, SDK ném ngoại lệ transport (`unexpected end of stream` / `Connection reset` / `EOFException`), trước đây rơi vào nhánh `else -> AuthError.Unknown` và không phục hồi socket.
- **Giải pháp:**
  - Phân loại lỗi stale keep-alive EOF / `IOException` thành `AuthError.NetworkError` trong `mapAuthException`.
  - Bổ sung `runWithFreshSocketOnKeepAliveEof`: **chỉ** thực hiện đúng 1 lượt gửi lại trên socket mới khi thỏa đồng thời `firebaseAuth.currentUser == null` và `isStaleKeepAliveTransportError(e)` (không `delay`/sleep, không retry mù cho lỗi auth/validation/email collision/timeout).
  - Bổ sung thông điệp chẩn đoán chi tiết vào assertion của `task51_p205`.

---

## 3. Danh sách file thay đổi & Kiểm toán SHA-256 (Task 5.7 -> Task 5.8)

Chi tiết đầy đủ trong [`docs/asset-review/task-05-8/sha256-audit.txt`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-8/sha256-audit.txt) và bản diff tương đối [`docs/asset-review/task-05-8/task-05-8-only.patch`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-8/task-05-8-only.patch) (đã kiểm chứng `PATCH_ABS_HEADER_HITS=0` và `git apply --reverse --check` trả exit `0`).

| File | Loại | SHA-256 BEFORE (Task 5.7) | SHA-256 AFTER (Task 5.8) |
|---|---|---|---|
| `app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt` | Modified | `F3D9F644CFE333BBD659E341E7D21A4F3C8853661E494C0C85ECFF5A4A265BC3` | `18B51590D0643D21D1CDA427A26D0B85B45EE016DC5226644C9C1676A1FBA6B1` |
| `app/src/main/java/com/example/foodapp/core/navigation/SessionViewModel.kt` | Modified | `18DD3E7DAFAB6EC01B7B7E51EDF51C69802D58F7ADD3E1BCD5DFA76FE0C003F6` | `441FB237E14D06804F8DDC591215D6306490F272C0587F697B45C0AA37027014` |
| `app/src/main/java/com/example/foodapp/data/repository/FirebaseAuthRepositoryImpl.kt` | Modified | `4064AB5D84BF9175D6D6B693CA07B8720FC587DB903CB7501AEF3877E599FD7F` | `9C92C746EBC3D54B67004F57DA672D81CC92EB03C5E7D0779F86E89A06177450` |
| `app/src/androidTest/java/com/example/foodapp/data/local/RoomCartInstrumentedTest.kt` | Modified | `A2A8F2E9B25F555D0BB774A9A554EC19B9E3CB148DB01A0B5E3A877FA6485A21` | `BC46FE162DAEA51A780CA73093723E0B776A88BEF9EC74DD14D000FF83020B0F` |
| `app/src/androidTest/java/com/example/foodapp/feature/AuthSessionAndCartMergeInstrumentedTest.kt` | Modified | `99F92A3F5FEF5CB66C6DEEF450368F7FB136F7B7FF1DEBD4277D17A37802CABC` | `4A78C346E8DF04CB76EC432AC4188BA235E203B941A3E17EE34DF137C89C63CF` |
| `app/src/test/java/com/example/foodapp/domain/session/Task57AuthSyncAndDialogSafetyRegressionTest.kt` | Modified | `974C14F0808DEE5752F16C940E50AC0B43D04738D2D83F4D6A8215B56C0D88E0` | `20F1A8385DA11A02EEC6D43837D3C05F3369F4AB3810B5463502D502CEC35071` |
| `app/src/test/java/com/example/foodapp/domain/session/Task58SessionSafetyAndDialogGenerationRegressionTest.kt` | Added | `NEW_FILE` | `D4C5E1F695009602BAFB2A1DF3897CBE5770FA87D1B9C10436FACDAD9E681953` |

*(Ghi chú: 3 assertion trong `Task57AuthSyncAndDialogSafetyRegressionTest.kt` về giá trị trả về của `signOut()` bị superseded khi SDK vẫn giữ `u1` đã được cập nhật từ `AuthResult.Success` sang `AuthResult.Error` + `_sessionState == Guest` để khớp đúng contract mới của P2-01.)*

---

## 4. Tổng hợp Kết quả Kiểm thử Sau Format Cuối

### 4.1. Build, Lint, Format & Kiểm tra Tĩnh
| Hạng mục | Kết quả | Bằng chứng / Ghi chú |
|---|---|---|
| `:app:assembleDebug` | **PASS** | Exit `0`, `android analyze` exit `0` |
| `:app:assembleRelease` | **PASS** | Exit `0`, `android analyze` exit `0` |
| `:app:assembleDebugAndroidTest` | **PASS** | Exit `0`, test APK chuẩn `CODEX_RESIDUE_COUNT=0` |
| `:app:lintDebug` | **PASS** | 0 errors, 41 warnings (0 warning mới) |
| Release Emulator Audit | **PASS** | `buildConfigForbiddenHits=0`, `manifestForbiddenHits=0` |
| `ktfmt 0.54 --dry-run --set-exit-if-changed` | **PASS** | Exit `0` trên toàn bộ 7 file Kotlin |
| `git diff --check` | **PASS** | Exit `0` |
| `codegraph sync` & `codegraph cycles` | **PASS** | Exit `0`, `[OK] No circular imports found` |
| `task-05-8-only.patch` reverse check | **PASS** | `PATCH_ABS_HEADER_HITS=0`, `git apply --reverse --check` exit `0` |
| Sanitization & XML integrity | **PASS** | `XML_PARSE_ERRORS=0`, `SECRET_OR_PERSONAL_PATH_LEAKS=0` |

### 4.2. Official JVM & Toàn bộ Codex JVM Probes (Nguyên bản)
| Bộ test | Trước sửa | Sau sửa | Bằng chứng XML |
|---|---|---|---|
| Official JVM Unit Tests (29 suites) | — | **173/173 PASS** | `docs/asset-review/task-05-8/xml/jvm/` |
| **`CodexSession57`** (nguyên bản) | **0/1 FAIL** | **1/1 PASS** | `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession57.xml` |
| `CodexSession56` (nguyên bản) | — | **1/1 PASS** | `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession56.xml` |
| `CodexSession55` (nguyên bản) | — | **2/2 PASS** | `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession55.xml` |
| `CodexSession54` (nguyên bản) | — | **2/2 PASS** | `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession54.xml` |
| `CodexSession53` (nguyên bản) | — | **4/4 PASS** | `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession53.xml` |
| `CodexSession52` (nguyên bản) | — | **1/1 PASS** | `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession52.xml` |
| `CodexSession5` (nguyên bản) | — | **6/6 PASS** | `xml/codex/TEST-com.example.foodapp.domain.session.CodexSession5.xml` |
| `CodexGuest41` (nguyên bản) | — | **3/3 PASS** | `xml/codex/TEST-com.example.foodapp.domain.session.CodexGuest41.xml` |
| `CodexGuest412` (nguyên bản) | — | **4/4 PASS** | `xml/codex/TEST-com.example.foodapp.domain.session.CodexGuest412.xml` |
| `CodexSession51` (nguyên bản) | — | **4/5 PASS** | 1 case cũ lỗi thời từ precondition Task 5.1 dòng 126 (đã ghi nhận từ Task 5.2–5.7) |

### 4.3. Firebase Local Emulator Suite (AVD đã tắt, `QEMU=0`)
| Hạng mục | Kết quả |
|---|---|
| Seed Validator (`validate-seed.mjs`) | **23/23 PASS** |
| Verification Harness | **8/8 PASS** |
| Emulator Acceptance (`verify-emulator-acceptance.mjs`) | **18/18 PASS** |
| Node Regression Suite — Lượt 1 | **58/58 PASS** |
| Node Regression Suite — Lượt 2 | **58/58 PASS** |
| Codex `newAddress.mjs` (Security Rules) | **PASS** |

### 4.4. Kiểm thử Android Thực tế trên 2 AVD (`Pixel_7a` API 35 & `Pixel_8_Pro` API 36)
| Hạng mục kiểm thử | `Pixel_7a` (API 35) | `Pixel_8_Pro` (API 36) | Bằng chứng |
|---|---|---|---|
| Official Clean Full Instrumented Suite | **67/67 PASS** | **67/67 PASS** | `xml/api35/TEST-api35-full.xml`, `xml/api36/TEST-api36-full.xml` |
| Official Dirty-Device Auth Suite (không `pm clear`) | **15/15 PASS** | **15/15 PASS** | `xml/api35/TEST-api35-dirty-auth.xml`, `xml/api36/TEST-api36-dirty-auth.xml` |
| Stress 5×: `RoomCartInstrumentedTest` (P3 stability 1) | **5/5 PASS** | **5/5 PASS** | `api35-stress-5x.log`, `api36-stress-5x.log` |
| Stress 5×: `task51_p205` (P3 stability 2) | **5/5 PASS** | **5/5 PASS** | `api35-stress-5x.log`, `api36-stress-5x.log` |
| Codex `Review55Suite` nguyên bản (9 class, gồm `CodexSdk57`) | **19/19 PASS** | **19/19 PASS** | `xml/api35/TEST-Review57Suite-api35.xml`, `xml/api36/TEST-Review57Suite-api36.xml` |
| Live E2E 10 bước (process death, single default address, logout/login isolation, live admin revoke, cart journal recovery UI & dialog) | **10/10 PASS** (10/10 PNG đã kiểm tra trực quan) | **10/10 PASS** (10/10 PNG đã kiểm tra trực quan) | `screenshots/pixel7a_api35/`, `screenshots/pixel8pro_api36/` |

---

## 5. Trạng thái Dọn dẹp & Bàn giao

- **Clean seed Firebase Emulator:** Đã khôi phục (`SEED_RESTORE_EXIT=0`).
- **Clean standard test APK:** Đã build lại sau khi xóa cache Codex (`CODEX_RESIDUE_COUNT=0`).
- **Tiến trình & Cổng:** Đã tắt toàn bộ AVD và Firebase Emulator (`QEMU_LEFT=0`, `PORTS_LEFT=0`).
- **Trạng thái Git:** `HEAD = a6f02e0` giữ nguyên, không commit, không push, không chạy `git reset`/`git clean`/`git restore`.
- **Tổng hợp kiểm chứng:** [`docs/asset-review/task-05-8/verification-summary.log`](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-8/verification-summary.log).
