# Kế hoạch Triển khai Task 5.9 — Authentication Final Stabilization & Session Consistency

- **Dự án:** `UILoveFoodApp` (`com.example.foodapp`)
- **Baseline:** Task 5.8 (`HEAD = a6f02e0`, giữ nguyên working tree chưa commit)
- **Mục tiêu:** Giải quyết dứt điểm 4 hạng mục từ independent code review Task 5.8 của Codex (**P2-01**, **P3-01**, **P3-02**, **Improvement**) bằng kiến trúc phiên thống nhất, đơn giản, không deadlock, an toàn xuyên qua process death, đủ điều kiện chuyển sang Task 6.

---

## 1. Phân tích Root Cause, Call Graph & Phạm vi Ảnh hưởng

### 1.1. Luồng phụ thuộc chuẩn (CodeGraph)
```
FirebaseAuth SDK (AuthStateListener + persisted token on disk)
   └── FirebaseAuthRepositoryImpl (AuthRepository)
         └── UserSessionManager (SessionStateProvider — Single Source of Truth)
               ├── SessionRevocationStore (durable pre-commit revocation journal)
               ├── CartIsolationLockStore (durable Room cart isolation journal)
               ├── CartRepositoryImpl / Room SQLite (guest_sessions, cart_items, merge_receipts)
               ├── FirebaseUserRepositoryImpl (Users/{uid}, Roles/{uid}, Addresses/{uid})
               └── SessionViewModel
                     ├── AppNavHost (Guest / Customer / Admin routing & back stack)
                     ├── AuthScreen / ProfileScreen / AddressScreen
                     └── CartScreen / FoodDetailScreen (cart + recovery dialog)
```

### 1.2. Root Cause từng hạng mục

| ID | Vị trí | Root Cause | Hậu quả đã tái hiện |
|---|---|---|---|
| **P2-01** | `UserSessionManager.kt:165–166, 827–877` | Khi A đang `signOut()` chờ Room và B bắt đầu `signIn()` nhưng chưa đổi SDK, `signOut()` chỉ chuyển `_sessionState = Guest` và lưu `pendingSignOutUid`/`pendingSignOutGen` trong RAM mà không gọi `authRepository.signOut()` và không ghi trạng thái thu hồi bền vững xuống disk. | `CodexSession58` FAIL (`recreatedManagerA=true`); `CodexSdk58` FAIL; `CodexRestart58` tái hiện `sdkA=true, customerA=true` sau `force-stop` đổi PID trên cả API 35 & API 36. |
| **P3-01** | `UserSessionManager.kt:211, 268, 386–433` | Khi `signIn`/`register` thất bại, `scheduleReconcileAfterFailedAuthAttempt()` chạy fire-and-forget trên `applicationScope.launch`, nên `signIn()` có thể trả `AuthResult.Error` **trước** khi `executeDeferredSignOutIfNeededLocked()` hoàn tất dọn SDK. | `CodexSdk57` chỉ đạt 2/5 trên API 36 (lỗi tại bước kiểm tra `auth.currentUser() == null` ngay sau `login.await()`). |
| **P3-02** | `FirebaseAuthRepositoryImpl.kt:113, 158, 264–279, 348` | `runWithFreshSocketOnKeepAliveEof` áp dụng cho cả `createUserWithEmailAndPassword` ở cả debug và release, khớp mọi `SocketException` khi `currentUser == null`. Trạng thái client `currentUser == null` không chứng minh server chưa tạo tài khoản. | Nguy cơ gửi lại `createUserWithEmailAndPassword` khi server đã tạo tài khoản nhưng mất phản hồi -> báo `EmailAlreadyInUse` giả và bỏ qua quy trình tạo hồ sơ. |
| **Improvement** | `UserSessionManager.kt:150–155, 161–183` | `transitionGeneration.incrementAndGet()` và `_sessionGenerationFlow.value = next` là 2 thao tác rời rạc (tương tự `journalErrorEpoch`). | Khi nhiều thread xen kẽ, thread lấy `n` có thể ghi đè `_sessionGenerationFlow` sau thread lấy `n+1`, làm StateFlow phát lùi generation. |

---

## 2. Sơ đồ Trạng thái Phiên & Trình tự Đồng bộ

### 2.1. Sơ đồ Trạng thái Phiên (`UserSessionState`)

```mermaid
stateDiagram-v2
    [*] --> Initializing
    Initializing --> Guest : "AuthState.Unauthenticated"
    Initializing --> Guest : "AuthState.Authenticated(A) & Revoked(A) -> signOutIfCurrentUser(A)"
    Initializing --> Guest : "RevocationStore.ReadError (fail-closed -> signOut)"
    Initializing --> VerifyingRole : "AuthState.Authenticated(U) & NotRevoked(U)"

    Guest --> VerifyingRole : "signIn(U) / register(U) succeeds -> clearPendingRevocation()"
    VerifyingRole --> Customer : "Role = CUSTOMER (profile sync + atomic cart merge)"
    VerifyingRole --> Admin : "Role = ADMIN (no guest cart merge)"
    VerifyingRole --> RoleVerificationFailed : "Reload/Role read error (fail-closed)"
    VerifyingRole --> Guest : "SessionExpired / signOut()"

    RoleVerificationFailed --> VerifyingRole : "retryRoleVerification() / foreground"
    RoleVerificationFailed --> Guest : "signOut() / SessionExpired"

    Customer --> Guest : "signOut() / SessionExpired (persist revocation -> park cart -> signOutIfCurrentUser -> clear revocation)"
    Admin --> Customer : "Live Roles/{uid} -> CUSTOMER (instant admin revocation)"
    Admin --> RoleVerificationFailed : "Live Roles/{uid} error/corrupt (instant admin revocation)"
    Admin --> Guest : "signOut() / SessionExpired"
```

### 2.2. Trình tự `signOut(A)` Cạnh tranh `signIn(B)` & Process Death

```mermaid
sequenceDiagram
    participant UI as Caller / UI
    participant USM as UserSessionManager
    participant Rev as SessionRevocationStore (Disk)
    participant Room as CartRepository (Room)
    participant Auth as FirebaseAuthRepositoryImpl (sdkAuthMutex)

    UI->>USM: signOut() [gen=G1, capture authEpoch=E0]
    USM->>Rev: markPendingRevocation(uidA) [sync commit()]
    USM->>Room: parkActiveGuestSessionForAccount(A, startFreshGuest=true)
    Note over Room: Suspended in Room...
    UI->>USM: signIn(B) [gen=G2 > G1]
    Note over Auth: B paused BEFORE SDK OR inside sdkAuthMutex

    Room-->>USM: park completed
    USM->>Auth: signOutIfCurrentUser(expectedUid=uidA, expectedAuthEpoch=E0)
    alt B has NOT switched SDK yet (SDK == uidA & epoch == E0)
        Auth->>Auth: firebaseAuth.signOut() [clears RAM & Disk]
        Auth-->>USM: Success (SDK == null)
        USM->>Rev: clearPendingRevocation()
        USM->>USM: _sessionState = Guest
        USM-->>UI: AuthResult.Success(Unit)
    else B ALREADY switched SDK (SDK == uidB or epoch != E0)
        Auth-->>USM: Success (no-op, B untouched!)
        USM->>Rev: clearPendingRevocation()
        USM->>USM: _sessionState = VerifyingRole(uidB)
        USM-->>UI: AuthResult.Success(Unit)
    end

    Note over USM,Rev: If process dies BEFORE signOutIfCurrentUser completes:
    Note over USM,Rev: New PID startup reads Rev.Present(uidA) BEFORE publishing authState -> calls signOutIfCurrentUser(uidA) -> stays Guest!
```

---

## 3. Phân tích Thiết kế & So sánh Phương án

### 3.1. Nguồn dữ liệu chuẩn cho Trạng thái Phiên
- **`UserSessionManager.sessionState`** là nguồn chân lý duy nhất cho UI/Navigation/Cart.
- **`FirebaseAuthRepositoryImpl`** là adapter duy nhất thao tác với `FirebaseAuth` SDK, cung cấp:
  - `currentAuthEpoch(): Long` (tăng nguyên tử khi `signInWithEmailAndPassword` / `createUserWithEmailAndPassword` hoàn tất trên SDK).
  - `signOutIfCurrentUser(expectedUid: String, expectedAuthEpoch: Long?): AuthResult<Unit>` được tuần tự hóa bằng `sdkAuthMutex` nội bộ của repository.
  - `defaultSessionRevocationStore(): SessionRevocationStore?` trả về `SharedPrefsSessionRevocationStore` gắn theo `firebaseAuth.app.name` (chỉ lưu `revoked_uid`, không lưu mật khẩu hay token) để mọi instance khởi tạo bằng 4-arg constructor (như `CodexRestart58`) vẫn có bền vững qua `force-stop` mà không dùng biến static toàn cục.
- **Thứ tự khóa chống Deadlock (Strict Lock Hierarchy):**
  `transitionMutex` (trong `UserSessionManager`) → `sdkAuthMutex` (trong `FirebaseAuthRepositoryImpl`).
  `FirebaseAuthRepositoryImpl` không bao giờ gọi ngược `UserSessionManager`; `AuthStateListener` chỉ gọi `trySend(...)` (non-blocking). Do đó **tuyệt đối không có deadlock**.

### 3.2. So sánh Phương án cho P2-01 + P3-01

| Tiêu chí | Phương án A: Chỉ giữ deferred signOut + thêm Disk Store | Phương án B (ĐƯỢC CHỌN): `signOutIfCurrentUser(uid, epoch)` tuần tự hóa + Durable Pre-Commit Revocation + Synchronous Failed-Auth Reconcile |
|---|---|---|
| SDK & Manager nhất quán ngay khi `signOut()` xong | Không (SDK vẫn giữ A trong khi Manager là Guest) | **Có** (SDK xóa A ngay lập tức nếu B chưa đổi SDK) |
| Qua được `CodexSession58` (JVM, 4-arg constructor) | Không (JVM không share SharedPrefs) | **Có** (`auth.currentUser()` là `null` ngay lập tức) |
| Qua được `CodexSdk57` (10×/AVD) & `CodexSdk58` | Phụ thuộc async launch | **Có** (xóa ngay + reconcile đồng bộ trong `NonCancellable`) |
| An toàn qua Process Death ở MỌI điểm cắt (kể cả giữa Room park) | Có (nếu commit trước) | **Có** (durable `SessionRevocationStore` commit TRƯỚC Room park, kiểm tra TRƯỚC khi publish `AuthState` lúc startup) |
| Bảo vệ `A -> B` (`CodexSdk56`) & `A -> A` | Phức tạp | **Đơn giản & tuyệt đối an toàn** nhờ `(expectedUid, expectedAuthEpoch)` |
| Ảnh hưởng `CodexRestart58#setupBeforeStop` | Giữ precondition cũ | Tiền điều kiện dòng 76 (`stillSdkA == true && out is Error`) không còn xảy ra vì A đã được xóa sạch trên SDK. Giữ nguyên `CodexRestart58`, báo cáo trung thực và bổ sung test 2-PID tương đương (kill app giữa Room park khi SDK còn A -> PID mới xác minh A không phục hồi!). |

### 3.3. Thiết kế cho P3-02 (`FirebaseAuthRepositoryImpl`)
- **Xóa bỏ hoàn toàn** `runWithFreshSocketOnKeepAliveEof` khỏi `registerWithEmail` và khỏi đường dẫn Production của `signInWithEmail`.
- `createUserWithEmailAndPassword` chỉ chạy **đúng 1 lần**. Mọi lỗi transport (`EOFException`, `SocketException`, `IOException`, `FirebaseNetworkException`) được ánh xạ sang `AuthError.NetworkError` (tách biệt hẳn với `EmailAlreadyInUse`, `InvalidCredentials`, `WeakPassword`, `Unknown`).
- Khi server đã tạo tài khoản nhưng mất phản hồi: người dùng nhận thông báo lỗi mạng và có thể đăng nhập an toàn; `UserSessionManager.syncCustomerProfileLocked` sẽ tạo hồ sơ còn thiếu nếu `Users/{uid}` chưa tồn tại và **không ghi đè** hồ sơ đã tồn tại.

### 3.4. Thiết kế cho Improvement (Atomic Generation & Journal Epoch)
- Loại bỏ cặp `AtomicLong` + `MutableStateFlow` trùng lặp.
- Dùng trực tiếp `MutableStateFlow.updateAndGet { it + 1L }` cho cả `_sessionGenerationFlow` và `_journalErrorEpochFlow`.
- Đảm bảo cập nhật nguyên tử, đơn điệu tăng, và `currentSessionGeneration` luôn trùng khớp tuyệt đối với `sessionGenerationFlow.value`.

---

## 4. Ma trận Kiểm thử & Tiêu chí Nghiệm thu

| Nhóm | Kịch bản kiểm thử | Kết quả kỳ vọng |
|---|---|---|
| Authentication race | A logout trong khi B signIn/register (paused before SDK & paused after SDK) | B không bị sign out nếu SDK đã đổi; A không quay lại nếu B chưa đổi hoặc B lỗi |
| SDK timing | B chưa đổi SDK; B đã đổi SDK nhưng repository chưa trả kết quả | Không lộ A; không mất B; SDK == Manager |
| Kết quả B | Thành công, sai mật khẩu, lỗi mạng, timeout, cancellation | Mọi nhánh kết thúc sạch, không kẹt `VerifyingRole`, cleanup không mất khi cancel |
| Identity | `A -> A`, `A -> B`, `A -> Guest -> B` | `authEpoch` bảo vệ đăng nhập mới cùng UID `A`; cô lập tuyệt đối `A` và `B` |
| Concurrent requests | Nhiều signIn/signOut/register chồng nhau, callback sai thứ tự | Không deadlock, generation đơn điệu, trạng thái cuối khớp thao tác mới nhất |
| Process death | Force-stop trước/sau lưu revocation, giữa Room park (khi SDK còn A), lúc B đang chờ | PID mới **không bao giờ** phát `Customer(A)`/`Admin(A)` kể cả trạng thái trung gian |
| Storage failure | RevocationStore read error, write false, corrupt value | Fail-closed (`Guest`, signOut SDK), phục hồi an toàn khi đăng nhập lại |
| Cart | Guest, Pending Merge, receipt, retry, discard, cô lập tài khoản | Không mất giỏ, không gộp chéo, bảo toàn 100% cơ chế Task 4.0–5.8 |
| Permission | ADMIN bị thu hồi live, khi chuyển phiên và khi khởi động lại | Thu hồi ngay tức thì, không tự cấp lại ADMIN khi chưa xác minh |
| Dialog | Generation thay đổi (concurrent + failed auth), stale confirm, mở lại, xoay màn hình | `CodexJournal57` PASS, stress đa luồng đơn điệu 100% |
| Registration | Server tạo tài khoản thành công nhưng client mất phản hồi (`EOF`/`SocketException`) | `createUserAttempts == 1`, trả `AuthError.NetworkError`, đăng nhập lại phục hồi hồ sơ an toàn |
| Lifecycle | Background, foreground, process recreation | Không leak coroutine/listener, phục hồi đồng bộ |

### Tiêu chí nghiệm thu bắt buộc
- Official JVM + tất cả test mới Task 5.9: **100% PASS**.
- Codex JVM probes nguyên bản (`CodexSession58`, `CodexSession57`, `CodexJournal57`, `CodexSession56`..`5`, `CodexGuest41`/`412`): **PASS** (ghi nhận riêng precondition cũ `CodexSession51:126`).
- Firebase Emulator (Validator, Acceptance, Security Rules, Node 2 lượt, Harness): **100% PASS**.
- `Pixel_7a` (API 35) & `Pixel_8_Pro` (API 36):
  - Full instrumented suite (clean + dirty-device): **100% PASS**.
  - Codex `Review55Suite` (gồm `CodexSdk57`, `CodexSdk58`): **100% PASS**.
  - `CodexSdk57` lặp **10/10** trên mỗi AVD.
  - Process-death 2-PID (`CodexRestart58` nguyên bản + test 2-PID mid-park crash tương đương) lặp **3/3** trên mỗi AVD.
  - 2 test ổn định Task 5.8 (`RoomCartInstrumentedTest`, `task51_p205`) lặp **5/5** trên mỗi AVD.
  - Live E2E kiểm tra trực quan 100% ảnh chụp màn hình.
- Format `ktfmt 0.54`, `git diff --check`, `codegraph sync/cycles`, `lintDebug` (0 error, 0 warning mới), Release audit, `git apply --reverse --check` exit `0`.

---

## 5. Snapshot SHA-256 Baseline Task 5.8 (Trước khi sửa Task 5.9)

| File | SHA-256 Baseline (Task 5.8) |
|---|---|
| `app/src/main/java/com/example/foodapp/domain/repository/AuthRepository.kt` | `B06E091D208C37EB786C0D5D25A9E9C8C04DFFC588F8EA28C20D790381FD408F` |
| `app/src/main/java/com/example/foodapp/data/repository/FirebaseAuthRepositoryImpl.kt` | `9C92C746EBC3D54B67004F57DA672D81CC92EB03C5E7D0779F86E89A06177450` |
| `app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt` | `18B51590D0643D21D1CDA427A26D0B85B45EE016DC5226644C9C1676A1FBA6B1` |
| `app/src/main/java/com/example/foodapp/domain/session/CartIsolationLockStore.kt` | `8C671123131FBFF561FD2DB604AD0FF0F84F4F246373ECADFE03651F34C06B76` |
| `app/src/main/java/com/example/foodapp/core/navigation/SessionViewModel.kt` | `441FB237E14D06804F8DDC591215D6306490F272C0587F697B45C0AA37027014` |
| `app/src/main/java/com/example/foodapp/di/DatabaseModule.kt` | `43A02E0DED49723EDB27981CDC4F8F9CFB10CEFADF7CB5623C93D0F13D3A760B` |
| `app/src/test/java/com/example/foodapp/domain/session/Task57AuthSyncAndDialogSafetyRegressionTest.kt` | `20F1A8385DA11A02EEC6D43837D3C05F3369F4AB3810B5463502D502CEC35071` |
| `app/src/test/java/com/example/foodapp/domain/session/Task58SessionSafetyAndDialogGenerationRegressionTest.kt` | `D4C5E1F695009602BAFB2A1DF3897CBE5770FA87D1B9C10436FACDAD9E681953` |
| `app/src/androidTest/java/com/example/foodapp/feature/AuthSessionAndCartMergeInstrumentedTest.kt` | `4A78C346E8DF04CB76EC432AC4188BA235E203B941A3E17EE34DF137C89C63CF` |
