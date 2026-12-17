# Báo cáo Bàn giao Task 5.1 — Authentication, Session & Data Consistency Review Fixes

- **Dự án:** UILoveFoodApp (`com.example.foodapp`)
- **Mốc Git cơ sở (`HEAD`):** `20c1e18` (giữ nguyên toàn bộ thay đổi Task 5 + Task 5.1 trong working tree để Codex review độc lập; chưa commit/push)
- **Nguồn review đầu vào:** `review5/review-task-05/` (`README.md`, `probes/CodexSession5.kt`, `probe.gradle`, `rules.mjs`, `rules.log`, `xml/`)
- **Phạm vi thực hiện:** Khắc phục triệt để **6 vấn đề P2 (P2-01 đến P2-06)** và **2 vấn đề ổn định Android regression test**, bổ sung bộ regression test chính thức (JVM, Room, Compose, Firebase Auth + RTDB Emulator thật), chạy lại nguyên bản `CodexSession5.kt` và `rules.mjs`, kiểm thử clean & dirty trên cả `Pixel_7a` (API 35) và `Pixel_8_Pro` (API 36).
- **Ngoài phạm vi:** Không triển khai Task 6 (Checkout/Orders), không sửa test Codex gốc hoặc bằng chứng review cũ, không tác động Firebase Production.

---

## 1. Công cụ và Kỹ năng đã sử dụng thực tế

| Công cụ / Skill | Phiên bản / Đường dẫn | Cách sử dụng thực tế | Kết quả |
|---|---|---|---|
| **CodeGraph** | `.codegraph/` (`codegraph explore`, `codegraph sync`, `codegraph cycles`) | Khảo sát `UserSessionManager`, `AddressViewModel`, `ProfileViewModel`, `FirebaseUserRepositoryImpl`, `CartRepositoryImpl` trước khi sửa; đồng bộ & kiểm tra vòng phụ thuộc sau khi sửa | `codegraph sync` exit `0`, `codegraph cycles` exit `0` (**0 circular imports**) |
| **Android CLI** | `android` `1.1.17205650` | Chạy `android --version`, `android info`, `android skills list`, `android emulator start/stop`, `android screen capture`, `android analyze --analysis=basic,optimization` trên Release APK | Tất cả `exit=0` |
| **Android Skills** | `android-cli` (`C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md`)<br>`testing-setup` (`C:\Users\hai.tran3\.gemini\config\skills\testing-setup\SKILL.md`) | Áp dụng quy trình kiểm chứng AVD tuần tự, kiểm toán Release APK và thiết kế phân tầng regression test JVM + Emulator + Live E2E | Áp dụng đầy đủ |
| **Firebase CLI & Emulators** | `firebase-tools` `15.39.0`, Node `v24.22.2`, npm `11.19.1` | Chạy Auth Emulator (`127.0.0.1:9099`) & RTDB Emulator (`127.0.0.1:9000`) cho Security Rules, `rules.mjs`, instrumented tests và Live E2E 2 client cùng UID | 107/107 bài test Node/Firebase PASS |
| **Formatters** | `ktfmt 0.54 --kotlinlang-style`, Prettier `3.5.3` | Format và kiểm tra dry-run/check trên toàn bộ 54 file `.kt` và 4 file `.mjs`/`.json` | `exit=0` |

---

## 2. Đối chiếu chi tiết từng vấn đề (P2-01..P2-06 và 2 vấn đề Android Test)

| Mã | Vấn đề review Codex | Bằng chứng trước khi sửa | Giải pháp tận gốc | Kết quả sau sửa |
|---|---|---|---|---|
| **P2-01** | `AddressViewModel` (và `ProfileViewModel`) chỉ dọn `localState` bên trong `uiState` (`WhileSubscribed(5s)`). Khi UI ngừng collect rồi đổi A→B, `saveAddress()` đổi nhãn `ownerUid` sang B trước khi kiểm tra chủ form cũ → ghi `PRIVATE_ADDRESS_A` sang B | `CodexSession5#staleAddressCallbackAfterSwitch` FAIL: `B got A draft=[PRIVATE_ADDRESS_A]` | Mở `UserSessionManager.currentSessionGeneration`. Thêm collector eager trong `init` của `AddressViewModel`, `ProfileViewModel` và `AuthViewModel` để dọn draft/dialog, hủy `activeOperationJob` và reset `isBusy` ngay khi `(uid, generation)` thay đổi kể cả khi UI dừng collect. Gắn `SessionStamp(uid, generation)` vào `LocalAddressState`/`LocalFormState`, **không bao giờ đổi nhãn chủ cũ**, kiểm tra `isStampStillCurrent` trước và sau mọi thao tác thêm/sửa/xóa/đặt mặc định/lưu hồ sơ/đổi mật khẩu | `CodexSession5#staleAddressCallbackAfterSwitch` **PASS**; `Task51SessionAndConsistencyRegressionTest#p201_*` **PASS** |
| **P2-02** | `UserSessionManager.syncCustomerProfileLocked` dùng `(existingRes as? AuthResult.Success)?.data` nên xem lỗi đọc `AuthResult.Error` như `null` rồi ghi đè hồ sơ dự phòng; `FirebaseUserRepositoryImpl.upsertUserProfile` bỏ qua các lỗi đọc khác `NetworkError` | `CodexSession5#failedProfileReadMustNotOverwriteExisting` FAIL: `Real profile replaced with fallback` | Phân biệt rạch ròi `AuthResult.Error`, `Success(existing)` và `Success(null)` trong `syncCustomerProfileLocked` và `retryProfileSync()`. Khi đọc lỗi: **không bao giờ ghi đè**, đặt `isProfileSyncPending = true` để thử đọc lại an toàn. Chỉ khi xác nhận `Success(null)` mới gọi `UserRepository.createUserProfileIfAbsent` dùng RTDB `runTransaction` (abort giữ nguyên nếu bản ghi xuất hiện đồng thời). Trong `upsertUserProfile`: trả về ngay mọi lỗi đọc | `CodexSession5#failedProfileReadMustNotOverwriteExisting` **PASS**; `p202_*` **PASS** |
| **P2-03** | Lỗi `getActiveGuestOwner()` bị nuốt thành `null` → `GuestCartMergeStatus.None`; khi `signOut()` gọi `startNewGuestSession(clearPreviousItems = true)` làm mất âm thầm các dòng giỏ khách chưa gộp | `CodexSession5#guestLookupFailure` FAIL: `Lookup failure hidden as None, old guest rows after logout=0` | Tách `ActiveGuestLookup.Found` vs `ActiveGuestLookup.Failed`; khi lỗi đọc Room phát `GuestCartMergeStatus.Failed("")` (hiển thị banner lỗi + nút thử lại) và gắn `pendingUnmergedGuestRef(boundUid)`. Khi `signOut()` mà có giỏ chưa gộp (`Failed`, `Conflict`, `Admin`, `RoleVerificationFailed`): **bảo toàn nguyên giỏ khách**, không xóa âm thầm. Khi tài khoản **UID khác** đăng nhập: phát `SESSION_CONFLICT` chặn gộp nhầm sang UID khác; khi đúng UID ban đầu đăng nhập lại: gộp nguyên tử 1 lần kèm receipt. Logout bình thường dùng `clearPreviousItems = false` | `CodexSession5#guestLookupFailure` **PASS**; `p203_*` **PASS** |
| **P2-04** | `signIn()`/`register()` tăng `transitionGeneration` **sau** khi `authRepository` trả kết quả nên callback đến muộn vượt thế hệ của `signOut()` và khôi phục `Customer` | `CodexSession5#signOutDuringAuthCall` FAIL: `Late sign-in restored Customer after logout` | Cấp phát `requestGen = transitionGeneration.incrementAndGet()` **ngay đầu** `signIn()` và `register()` trước mọi lời gọi Auth bất đồng bộ; gắn `generation` vào `PendingRegistrationData`. Khi callback hoàn tất muộn (hoặc bị hủy) thấy `transitionGeneration != requestGen`: gọi `reconcileStaleAuthCompletionLocked` đồng bộ lại FirebaseAuth SDK và `sessionState` (signOut SDK nếu state là `Guest` hoặc phát hiện 2 UID chồng nhau làm lệch SDK), tuyệt đối không merge giỏ hay ghi hồ sơ | `CodexSession5#signOutDuringAuthCall` **PASS**; `p204_*` **PASS** |
| **P2-05** | `onAppForegrounded()` chỉ reload Auth và chỉ đọc lại role cho `RoleVerificationFailed`, không có listener theo dõi `Roles/{uid}` → thu hồi `ADMIN` không có hiệu lực trên phiên đang mở | `CodexSession5#demoteWhileBackgrounded` FAIL: `Still Admin after returning with revoked role` | Bổ sung `UserRepository.observeUserRole(uid)` (1 `ValueEventListener` duy nhất, giải phóng trong `awaitClose`). `UserSessionManager` gắn 1 `roleObserverJob` theo `(uid, generation)` khi đăng nhập (hủy ngay khi signOut/đổi UID/lỗi) **và** xác minh lại `getUserRole(uid)` mỗi lần `onAppForegrounded()`. Khi `ADMIN → CUSTOMER`: lập tức chuyển sang `Customer`, phát `SessionEvent.AdminRoleRevoked`, `AppNavHost` dọn sạch back stack Admin về `Home` kèm snackbar. Khi lỗi đọc/sai schema/mất mạng lúc đang `Admin`: **fail-closed** sang `RoleVerificationFailed` | `CodexSession5#demoteWhileBackgrounded` **PASS**; `p205_*` JVM + `task51_p205` Emulator thật + Live E2E trên 2 AVD **PASS** |
| **P2-06** | `saveAddress`/`setDefaultAddress`/`deleteAddress` đọc rồi `updateChildren` từng phần → 2 thiết bị cùng UID từ cùng snapshot tạo ra 2 địa chỉ `isDefault = true` | `rules.log` trước khi sửa: `PATCH Addresses 200` × 2, `defaults after two updates from same snapshot 2` | Chuẩn hóa `Addresses/{uid}/defaultAddressId` làm nguồn chân lý scalar duy nhất trên server + cập nhật `database.rules.json` bắt buộc `defaultAddressId` trỏ tới địa chỉ tồn tại và `isDefault === false \|\| parent.defaultAddressId === $addressId`. Chuyển toàn bộ `saveAddress`, `setDefaultAddress`, `deleteAddress` sang RTDB **`runTransaction(..., fireLocalEvents = false)`** nguyên tử trên `Addresses/{uid}` (xóa sạch node khi xóa địa chỉ cuối). `parseAddresses` chuẩn hóa tất định dữ liệu cũ (`normalizeSingleDefault`) | Unmodified `rules.mjs` bị Rules chặn `401`; proof `defaultAddressId` đạt `count = 1`; `RULE-29..34` **PASS**; `task51_p206` 2 client đồng thời trên Emulator thật + Live E2E 2 thiết bị trên 2 AVD **PASS** |
| **Test Stability 1** | `FirebaseSdkEmulatorIntegrationTest.kt:734` và `:1083` chỉ chờ `foodDetailState` & `menuSyncState`, chưa chờ `detailVm.isDraftSessionReady` trước khi tăng số lượng / gọi `canAddCurrentFoodToCart()` | Codex lượt đầu fail ở `:734` (`expected:<2> but was:<1>`) và `:1083` | Bổ sung `withTimeout(15_000L) { detailVm.isDraftSessionReady.first { it } }` (không dùng `delay`/`sleep`, giữ nguyên toàn bộ assertion) | **PASS** ổn định 100% ở cả clean & dirty trên API 35 & API 36 |
| **Test Stability 2** | `RoomCartInstrumentedTest.kt:1818` kiểm tra TC27 legacy SharedPreferences trực tiếp trên `AppDatabase` Hilt dùng chung nên fail khi AVD đã có dữ liệu giỏ hàng từ lần chạy trước | Codex lượt đầu fail ở `:1818` (`New Room cart must start empty...`) | Cô lập kiểm thử TC27 bằng file-backed Room DB tạm (`test_tc27_boundary_<uuid>.db`) tạo mới sau khi nạp SharedPreferences cũ, xóa sạch DB tạm trong `finally`, đồng thời vẫn kiểm tra Hilt `AppDatabase` hoạt động off-main-thread | **PASS** ở cả clean install lẫn dirty device (không `pm clear`) trên API 35 & API 36 |

---

## 3. Thay đổi Schema, Firebase Security Rules và Room

- **Room Database:** Không cần migration mới (giữ nguyên schema v2 đã hỗ trợ `CartOwner.Account(uid)` và `guest_cart_merges`).
- **Firebase Realtime Database Schema (`docs/firebase-data-schema.md` Mục 8):**
  - Bổ sung trường scalar `Addresses/{uid}/defaultAddressId` làm nguồn chân lý duy nhất cho địa chỉ mặc định; các bản ghi cũ chưa có `defaultAddressId` hoặc có nhiều/0 `isDefault` vẫn được đọc an toàn qua `normalizeSingleDefault()` và tự phục hồi ở lần ghi transaction tiếp theo.
- **Security Rules (`database.rules.json` dòng 50–70):**
  - `Addresses/$uid/defaultAddressId`: `.validate: "newData.isString() && newData.val().length > 0 && newData.val() !== 'defaultAddressId' && newData.parent().child(newData.val()).exists()"`
  - `Addresses/$uid/$addressId`: bổ sung `$addressId !== 'defaultAddressId'` và `(newData.child('isDefault').val() === false || newData.parent().child('defaultAddressId').val() === $addressId)`.
  - Giữ nguyên toàn bộ quyền đọc công khai menu (`Category`, `Foods`, `StoreSettings`, `PublicStats/BestSelling`), quyền tự đọc `Roles/$uid` (`.write: false`), và quyền owner-only cho `Users/$uid`.

---

## 4. Danh sách file thay đổi trong Task 5.1 & Kiểm toán SHA-256

Chi tiết bảng SHA-256 đầy đủ lưu tại [sha256-audit.txt](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-1/sha256-audit.txt) và patch riêng Task 5.1 tại [task-05-1-only.patch](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-1/task-05-1-only.patch) (`git apply --reverse --check` = `0`).

| File | Trạng thái | Tóm tắt thay đổi |
|---|---|---|
| `app/src/main/java/com/example/foodapp/domain/model/UserSessionState.kt` | MODIFIED | Thêm `SessionEvent.AdminRoleRevoked` |
| `app/src/main/java/com/example/foodapp/domain/repository/UserRepository.kt` | MODIFIED | Thêm `observeUserRole(uid)` và `createUserProfileIfAbsent(profile)` |
| `app/src/main/java/com/example/foodapp/data/repository/FirebaseUserRepositoryImpl.kt` | MODIFIED | Triển khai `observeUserRole`, `createUserProfileIfAbsent` (`runTransaction`), trả lỗi đọc trong `upsertUserProfile`, chuyển `saveAddress`/`setDefaultAddress`/`deleteAddress` sang `runTransaction` + `defaultAddressId` + `normalizeSingleDefault` |
| `app/src/main/java/com/example/foodapp/domain/session/UserSessionManager.kt` | MODIFIED | Cấp `requestGen` đầu hàm, `reconcileStaleAuthCompletionLocked`, phân biệt lỗi đọc hồ sơ, báo lỗi lookup giỏ khách + bảo toàn giỏ chưa gộp khi logout + chặn gộp chéo UID, gắn 1 `roleObserverJob` live + kiểm tra role khi foreground |
| `app/src/main/java/com/example/foodapp/feature/address/AddressViewModel.kt` | MODIFIED | Collector eager trong `init`, gắn `SessionStamp(uid, generation)`, hủy `activeOperationJob` khi đổi phiên, kiểm tra ownership trước/sau mọi thao tác |
| `app/src/main/java/com/example/foodapp/feature/profile/ProfileViewModel.kt` | MODIFIED | Collector eager trong `init`, gắn `SessionStamp(uid, role, generation)`, hủy `activeOperationJob`, kiểm tra ownership trước/sau `saveProfile`/`retryProfileSync`/`confirmSignOut` |
| `app/src/main/java/com/example/foodapp/feature/auth/AuthViewModel.kt` | MODIFIED | Dọn mật khẩu khi đổi phiên và kiểm tra `(uid, generation)` quanh `submitChangePassword` |
| `app/src/main/java/com/example/foodapp/core/navigation/AppNavHost.kt` | MODIFIED | Xử lý `SessionEvent.AdminRoleRevoked` (dọn back stack về `Home` + hiển thị snackbar) |
| `app/src/main/res/values/strings.xml` | MODIFIED | Thêm `session_admin_role_revoked` |
| `database.rules.json` | MODIFIED | Ràng buộc `Addresses/$uid/defaultAddressId` và single-default trên `$addressId` |
| `docs/firebase-data-schema.md` | MODIFIED | Bổ sung Mục 8 tài liệu schema `Roles`, `Users`, `Addresses` (`defaultAddressId`) |
| `scripts/firebase/tests/security-rules.test.mjs` | MODIFIED | Cập nhật & mở rộng `RULE-29..RULE-34` kiểm chứng `defaultAddressId` và chặn đa địa chỉ mặc định |
| `app/src/test/java/com/example/foodapp/testutil/FakeAuthAndUserRepositories.kt` | MODIFIED | Thêm `observeUserRole`, `activeRoleObserverCount`, `createUserProfileIfAbsent` và hooks async |
| `app/src/test/java/com/example/foodapp/domain/session/Task51SessionAndConsistencyRegressionTest.kt` | **ADDED** | 7 JVM regression tests chính thức phủ trọn P2-01..P2-06 |
| `app/src/androidTest/java/com/example/foodapp/data/FirebaseSdkEmulatorIntegrationTest.kt` | MODIFIED | Chờ `detailVm.isDraftSessionReady.first { it }` tại dòng 732 và 1081 |
| `app/src/androidTest/java/com/example/foodapp/data/local/RoomCartInstrumentedTest.kt` | MODIFIED | Cô lập Room DB fixture cho kiểm thử TC27 legacy SharedPreferences |
| `app/src/androidTest/java/com/example/foodapp/feature/AuthSessionAndCartMergeInstrumentedTest.kt` | MODIFIED | Bổ sung 2 bài kiểm thử RTDB Emulator thật cho P2-06 (2 client đồng thời cùng UID) và P2-05 (thu hồi ADMIN trực tiếp & sai schema) |

---

## 5. Kết quả kiểm thử (Trước / Trung gian / Cuối sau format)

### 5.1. Lỗi trung gian đã phát hiện & xử lý minh bạch
- Lượt đầu chạy `connectedDebugAndroidTest` trên `Pixel_7a` (API 35) sau khi thêm 2 bài test mới trong `AuthSessionAndCartMergeInstrumentedTest.kt` báo `initializationError` ở lớp này (51/51 test của các lớp khác PASS) vì biểu thức cuối của `runBlocking { ... }` trả về `UserSessionState` thay vì `Unit` (JUnit4 yêu cầu `@Test` trả `void`). Sau khi khai báo rõ kiểu trả về `: Unit` và format lại bằng `ktfmt`, toàn bộ `59/59` PASS ngay lập tức trên cả API 35 và API 36.

### 5.2. Bảng tổng hợp kết quả cuối cùng

| Hạng mục kiểm thử | Trước Task 5.1 | Sau Task 5.1 (Final) | Trạng thái |
|---|---|---|---|
| **Codex `CodexSession5.kt` (nguyên bản)** | `1/6` PASS (`5` FAIL: P2-01..P2-05) | **`6/6` PASS** (`0` fail, `0` error) | **PASS** |
| **Codex `rules.mjs` (nguyên bản)** | `PUT/PATCH Addresses 200` → `defaults = 2` | `PUT Addresses 401`, `PATCH Addresses 401/401` (bị Rules chặn ghi thiếu `defaultAddressId` & ghi đa mặc định) | **BLOCKED BY RULES (EXPECTED)** |
| **P2-06 Server Rules Proof (`defaultAddressId`)** | *(chưa có)* | Canonical `PUT 200`, stale `PATCH 401/401`, kết quả `defaultAddressId = C`, `count = 1` | **PASS** |
| **Codex Regression cũ (`CodexGuest41`, `CodexGuest412`)** | `3/3`, `4/4` | **`3/3` PASS**, **`4/4` PASS** | **PASS** |
| **JVM Unit Tests (`:app:testDebugUnitTest --rerun`)** | `135/135` (21 suites) | **`142/142` PASS** (22 suites, `+7` Task 5.1 tests) | **PASS** |
| **Gradle Build & Lint (`assembleDebug`, `assembleRelease`, `lintDebug`)** | `0` err / `41` warn | `BUILD SUCCESSFUL`, **`0` errors / `41` warnings** (0 cảnh báo mới), Release forbidden hits `= 0`, `android analyze` exit `0` | **PASS** |
| **Firebase Validator / Acceptance / Node / Harness** | `23/23`, `18/18`, `58/58`, `8/8` | **`23/23`**, **`18/18`**, **`58/58` × 2** (`RULE-29..34`), **`8/8`** | **PASS** |
| **Pixel_7a (API 35) — Clean & Dirty & Live E2E** | Clean `57/57`; Dirty `54/57` | Clean **`59/59` PASS**; Dirty (không `pm clear`) **PASS**; Live E2E 3/3 ảnh (`LIVE_ADDRESS_DEFAULT_BADGE_COUNT=1` + snackbar thu hồi Admin live) | **PASS** |
| **Pixel_8_Pro (API 36) — Clean & Dirty & Live E2E** | Clean `57/57`; Dirty `55/57` | Clean **`59/59` PASS**; Dirty (không `pm clear`) **PASS**; Live E2E 3/3 ảnh (`LIVE_ADDRESS_DEFAULT_BADGE_COUNT=1` + snackbar thu hồi Admin live) | **PASS** |
| **Format, Git & CodeGraph** | `51/51` ktfmt | `ktfmt 0.54` **`54/54`**, Prettier **`4/4`**, `git diff --check` `0`, `codegraph sync/cycles` `0` (0 cycles) | **PASS** |

---

## 6. Bằng chứng đính kèm (`docs/asset-review/task-05-1/`)

- **Baseline trước sửa:** [TEST-CodexSession5-before.xml](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-1/baseline/TEST-CodexSession5-before.xml), [sha256-before.txt](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-1/baseline/sha256-before.txt)
- **SHA-256 Audit & Patches (đã kiểm chứng `git apply --reverse --check` = 0):**
  - [sha256-audit.txt](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-1/sha256-audit.txt)
  - [task-05-1-only.patch](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-1/task-05-1-only.patch) *(patch riêng Task 5.1 — **Hiệu chỉnh P3-01 tại Task 5.2:** đã khắc phục đường dẫn tuyệt đối và bổ sung đủ diff file mới `Task51SessionAndConsistencyRegressionTest.kt` thành đúng 17/17 file với đường dẫn tương đối, đã xác minh `git apply --reverse --check` = 0 trên mốc Task 5.1)*
  - [task-05-plus-05-1-tracked.patch](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-1/task-05-plus-05-1-tracked.patch) *(patch gộp tracked từ HEAD)*
- **Logs đã làm sạch (0 mật khẩu/token):**
  - [verification-summary.log](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-1/verification-summary.log)
  - [rules-after.log](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-1/logs/rules-after.log)
  - [rules-default-address-proof.log](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-1/logs/rules-default-address-proof.log)
- **XML Kết quả sau sửa:**
  - Codex: [TEST-CodexSession5-after.xml](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-1/xml/codex/TEST-CodexSession5-after.xml), [TEST-CodexGuest41](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-1/xml/codex/TEST-com.example.foodapp.feature.cart.CodexGuest41.xml), [TEST-CodexGuest412](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-1/xml/codex/TEST-com.example.foodapp.feature.cart.CodexGuest412.xml)
  - JVM (22 suites, 142 tests): `docs/asset-review/task-05-1/xml/jvm/`
  - Pixel_7a API 35 (59 tests): [TEST-Pixel_7a(AVD) - 15.xml](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-1/xml/api35/TEST-Pixel_7a(AVD)%20-%2015.xml)
  - Pixel_8_Pro API 36 (59 tests): [TEST-Pixel_8_Pro(AVD) - 16.xml](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05-1/xml/api36/TEST-Pixel_8_Pro(AVD)%20-%2016.xml)
- **Ảnh chụp Live E2E đã kiểm tra trực quan (2 AVD):**
  - `Pixel_7a` (API 35): `docs/asset-review/task-05-1/screenshots/pixel7a_api35/` (`01_two_client_address_single_default.png`, `02_admin_dashboard_active.png`, `03_admin_revoked_live_to_home.png`)
  - `Pixel_8_Pro` (API 36): `docs/asset-review/task-05-1/screenshots/pixel8pro_api36/` (`01_two_client_address_single_default.png`, `02_admin_dashboard_active.png`, `03_admin_revoked_live_to_home.png`)

---

## 7. Rủi ro còn lại và Đánh giá sẵn sàng cho Task 6

- **Rủi ro còn lại (mức độ thấp, không cản trở Task 6):**
  1. Dữ liệu `Addresses/{uid}` legacy đã tồn tại trước Task 5.1 (không có `defaultAddressId`) vẫn đọc đúng 1 địa chỉ mặc định qua `normalizeSingleDefault()` và sẽ tự ghi kèm `defaultAddressId` ngay ở lần thao tác địa chỉ tiếp theo (dữ liệu production chưa bật Auth nên không bị ảnh hưởng).
  2. Cảnh báo deprecation `createComposeRule` và 41 cảnh báo Lint có sẵn từ Task 5 giữ nguyên, không phát sinh cảnh báo mới.
  3. Toàn bộ tiến trình Emulator và AVD đã được dọn sạch (`portsLeft=0`, `qemuLeft=0`), seed chuẩn đã được khôi phục.
- **Kết luận:** Toàn bộ 6 phát hiện P2 và 2 vấn đề ổn định Android test đã được xử lý tận gốc kèm bằng chứng tái hiện trước/sau đầy đủ. Dự án **SẴN SÀNG CHUYỂN SANG TASK 6** sau khi Codex xác nhận duyệt Task 5.1.
