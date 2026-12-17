# Báo cáo Bàn giao Task 5 — Firebase Authentication, User Session & Authorization

- **Dự án:** UILoveFoodApp (`com.example.foodapp`)
- **Mốc Git cơ sở (`HEAD`):** `20c1e18` (đã commit hoàn tất chuỗi Task 4.1–4.1.5)
- **Trạng thái Working Tree:** Giữ nguyên chưa commit / chưa push để phục vụ independent code review
- **Phạm vi thực hiện:** Sửa đính chính **P3-01** của báo cáo Task 4.1.5 và triển khai đầy đủ **Task 5** (Firebase Authentication Email/Password, Hồ sơ `Users/{uid}`, Sổ địa chỉ `Addresses/{uid}/{addressId}`, Phân quyền `Roles/{uid}`, Điều hướng Khách/Admin, Quản lý phiên thống nhất `UserSessionManager` tích hợp Room Cart & gộp giỏ Guest một lần nguyên tử, Security Rules và kiểm thử trên Emulator + 2 AVD).
- **Ngoài phạm vi (không triển khai):** Checkout/COD, Orders, Favorites persistence và các màn hình vận hành Admin chuyên sâu (thuộc Task 6+).

---

## 1. Công cụ và Kỹ năng đã sử dụng thực tế

| Công cụ / Skill | Phiên bản / Đường dẫn | Cách sử dụng thực tế trong Task 5 | Kết quả |
|---|---|---|---|
| **CodeGraph** | `.codegraph/` (`codegraph explore`, `codegraph sync`, `codegraph cycles`) | Khảo sát kiến trúc trước khi sửa (`AppNavHost`, `ObserveActiveGuestCartUseCase`, `CartRepositoryImpl`, `FoodDetailViewModel`, `CartViewModel`, `FirebaseModule`), đồng bộ index và kiểm tra vòng phụ thuộc sau khi sửa | `codegraph sync` exit `0`, `codegraph cycles` exit `0` (**0 circular imports**) |
| **Android CLI** | `android` `1.1.17123800` | Chạy `android --version`, `android info`, `android skills list`, `android emulator list`, `android emulator start/stop`, `android screen capture`, `android analyze --analysis=basic,optimization` trên Release APK | Tất cả lệnh thực thi thành công (`exit=0`) |
| **Android Skills** | `android-cli` (`C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md`)<br>`testing-setup` (`C:\Users\hai.tran3\.gemini\config\skills\testing-setup\SKILL.md`) | Đọc và áp dụng quy trình kiểm chứng AVD tuần tự (1 AVD tại một thời điểm), kiểm tra Release APK bằng `android analyze`, thiết kế phân tầng kiểm thử JVM + Compose + Room + Firebase Emulator | Áp dụng đầy đủ; không có skill chuyên biệt cho Firebase Auth Emulator nên đối chiếu trực tiếp tài liệu chính thức Firebase |
| **Firebase CLI & Local Emulator Suite** | `firebase-tools` `15.39.0`, Node.js `v24.22.2`, npm `11.19.1` | Chạy Auth Emulator (`127.0.0.1:9099`) và RTDB Emulator (`127.0.0.1:9000`) song song cho toàn bộ Security Rules matrix, Android instrumented tests và Live E2E; **tuyệt đối không chạm Firebase Production** | Toàn bộ 107/107 bài test Node/Firebase PASS |
| **Formatters** | `ktfmt` `0.54` (`--kotlinlang-style`), Prettier `3.5.3` | Format toàn bộ 51 file `.kt` bị sửa/tạo mới và kiểm tra `.mjs`/`.json` | `ktfmt --dry-run` exit `0`, `prettier --check` exit `0` |

---

## 2. Kết quả sửa P3-01 của Task 4.1.5

- **Vấn đề:** Báo cáo Task 4.1.5 dòng 84 ghi nhận chưa chính xác điểm thất bại của `CodexGuest413`. Thực tế trong `CodexGuest413`, test thất bại tại **dòng 80** (`check(vm.canAddCurrentFoodToCart())`) do phiên chưa xác minh nên quyền thêm giỏ bị khóa đúng như thiết kế an toàn mới.
- **File đã đính chính:**
  - [docs/task-04-1-5-review-fixes-report.md](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/task-04-1-5-review-fixes-report.md#L84)
  - [docs/asset-review/task-04-1-5/task-04-1-5-verification-evidence.md](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-04-1-5/task-04-1-5-verification-evidence.md#L77)
- **Bảo toàn chứng cứ gốc:** Giữ nguyên kết quả `1/2` và giữ nguyên vẹn file XML gốc `docs/asset-review/task-04-1-5/CodexGuest413_TEST-CodexGuest413.xml` (không sửa hay xóa).

---

## 3. Đối chiếu yêu cầu với Development Plan (`docs/foodapp-development-plan.md`)

| Hạng mục theo Plan | Yêu cầu chính | Hiện thực trong Task 5 | Trạng thái |
|---|---|---|---|
| **Authentication** | Email/Password: đăng ký, đăng nhập, đăng xuất, quên mật khẩu, đổi mật khẩu, khôi phục phiên lúc khởi động, chống double-submit, validation, lỗi tiếng Việt, xử lý mất mạng/process death/phiên hết hạn | `AuthModels.kt`, `AuthValidators`, `AuthRepository`, `FirebaseAuthRepositoryImpl`, `AuthViewModel`, `LoginScreen`, `RegisterScreen`, `ForgotPasswordScreen`, `ChangePasswordScreen`, `AuthErrorMapper` | **PASS** |
| **User Profile (`Users/{uid}`)** | Tạo/cập nhật họ tên, email, số điện thoại, `createdAt`/`updatedAt`; nhất quán nếu Auth thành công nhưng ghi RTDB thất bại | `UserRepository`, `FirebaseUserRepositoryImpl`, `ProfileViewModel`, `ProfileScreen`; lưu `isProfileSyncPending` + banner & nút **Đồng bộ lại hồ sơ** khi ghi RTDB lần đầu thất bại | **PASS** |
| **Address Book (`Addresses/{uid}/{addressId}`)** | Thêm, sửa, xóa, chọn địa chỉ mặc định nguyên tử | `AddressViewModel`, `AddressBookScreen`; đổi mặc định và tự động thăng hạng địa chỉ mặc định khi xóa bằng `updateChildren` đa vị trí nguyên tử | **PASS** |
| **Role & Authorization (`Roles/{uid}`)** | Mặc định `CUSTOMER`, `ADMIN` chỉ cấp thủ công phía server; không tự nâng quyền; lỗi đọc role tuyệt đối không cấp `ADMIN` | `UserSessionManager` fail-closed (`RoleVerificationError` khi đọc role lỗi); Security Rules đặt `.write: false` cho toàn bộ nhánh `Roles` | **PASS** |
| **Navigation & Auth Gate** | Guest duyệt/tìm/thêm giỏ; bắt đăng nhập khi đặt hàng, địa chỉ, yêu thích, đơn hàng; Admin vào điểm vào khu vực quản lý; dọn back stack sạch khi đăng nhập/đăng xuất/đổi tài khoản | `AppNavHost`, `SessionViewModel`, `SessionGateScreens`, `AdminDashboardScreen`, `CartScreen`, `HeaderSection`, `MyBottomBar`; `popUpTo(0)` khi đổi role/đăng xuất | **PASS** |
| **Unified Session & Room Cart Merge** | `CartOwner.Account(uid)`, gộp giỏ Guest → Customer đúng 1 lần trong Room transaction có receipt, cộng dồn cùng `(foodId, note)`, khác note tạo dòng riêng, giới hạn 1–99, xử lý xung đột giá/quá 99 không mất dữ liệu âm thầm, không gộp vào Admin, signOut xoay Guest mới, cô lập tuyệt đối | `UserSessionManager` (`SessionStateProvider`), `CartRepositoryImpl.mergeGuestCartToAccount(rejectOnPriceConflict)`, `ObserveActiveGuestCartUseCase` (1 `sessionTriggerFlow` thống nhất), `CartViewModel` (banner thành công/xung đột/thử lại), `FoodDetailViewModel` | **PASS** |
| **Firebase Security Rules** | Chủ sở hữu chỉ đọc/ghi dữ liệu của chính `auth.uid`; chặn tự cấp `ADMIN`; giữ quyền đọc menu công khai; Auth+RTDB Emulator chỉ ở `debug`; Release sạch Emulator | `database.rules.json`, `firebase.json`, `scripts/firebase/emulator-safety.mjs`, `scripts/firebase/tests/security-rules.test.mjs` (`RULE-24`–`RULE-32`), `debug/` vs `release/` `FirebaseModule.kt` | **PASS** |
| **Test Cases (TC01, TC02, TC17, TC19, TC27)** | Admin routing, Security Rules cross-user/self-promotion, Guest→Customer merge 1 lần, multi-account isolation | Đã phủ đầy đủ qua JVM (`UserSessionManagerTest`, `SessionCartIsolationTest`), Node (`RULE-24..32`), Instrumented (`AuthSessionAndCartMergeInstrumentedTest`) và Live E2E trên 2 AVD | **PASS** |

---

## 4. Kiến trúc Authentication, Session, Role, Navigation và Cart Merge

### 4.1. Luồng trạng thái phiên thống nhất (`UserSessionManager`)
- `UserSessionManager` triển khai `SessionStateProvider` (Hilt `@Singleton`) là **nguồn chân lý duy nhất** cho trạng thái phiên toàn ứng dụng:
  - `Initializing`: đang kiểm tra/khôi phục phiên khi khởi động (`reloadCurrentUser()` phát hiện phiên bị thu hồi/xóa từ server → phát `SessionEvent.SessionExpired`, chuyển về `Guest`).
  - `Guest`: duyệt menu và dùng giỏ hàng Room với `CartOwner.Guest(sessionId)`.
  - `Authenticating`: đang xác minh role từ `Roles/{uid}` trước khi mở khóa UI tài khoản (không có trạng thái trung gian lộ quyền Admin hay lộ giỏ người cũ).
  - `Customer(user, profile, isProfileSyncPending, mergeStatus)`: đã xác minh `UserRole.CUSTOMER`; thực hiện gộp giỏ Guest một lần nguyên tử trong Room trước khi kích hoạt trạng thái hoàn chỉnh.
  - `Admin(user)`: đã xác minh `Roles/{uid} == "ADMIN"`; **tuyệt đối không gộp giỏ Guest**, tách hoàn toàn khỏi không gian khách hàng.
  - `RoleVerificationError(user, error)`: khi đọc `Roles/{uid}` thất bại (mất mạng, lỗi dữ liệu), ứng dụng khóa vào màn hình lỗi xác minh với 2 hành động **Thử lại** hoặc **Đăng xuất**, **không bao giờ** hạ bậc nhầm sang Guest hay nâng nhầm lên Admin.
- **Đồng bộ hóa và chống race condition:**
  - Dùng `Mutex` (`stateMutex`), bộ đếm thế hệ chuyển phiên `transitionGeneration` và `explicitAuthCallDepth` để các thao tác chủ động (`signIn`, `register`, `signOut`) không bị `FirebaseAuth.AuthStateListener` chạy chồng chéo làm ghi đè `mergeStatus` hoặc xoay phiên Guest hai lần.
  - Khi ứng dụng quay lại foreground (`FoodApplication` → `ProcessLifecycleOwner`), `userSessionManager.onAppForegrounded()` kiểm tra hiệu lực phiên bằng `reloadCurrentUser()` (nếu mất mạng thì bỏ qua an toàn, nếu token/tài khoản đã bị vô hiệu hóa thì đăng xuất cục bộ và phát thông báo phiên hết hạn).

### 4.2. Tích hợp Room Cart & Gộp giỏ nguyên tử
- **Không cần Room schema migration mới:** Schema Room v2 (hoàn thiện ở Task 4.0) đã định nghĩa sẵn `owner_key` (`guest:<sessionId>` / `user:<uid>`) và bảng `guest_cart_merges` với `guest_session_id` làm khóa chính.
- **Cơ chế gộp giỏ (`CartRepositoryImpl.mergeGuestCartToAccount`):**
  - Chạy toàn bộ trong **một Room transaction duy nhất** (`withTransaction`): kiểm tra receipt `guest_cart_merges` (nếu đã gộp → `AlreadyMerged`), kiểm tra giới hạn 1–99 (`QuantityOverflow`), kiểm tra xung đột giá khi `rejectOnPriceConflict = true` (`PriceChangedConflict`), gộp dòng theo `(foodId, normalizedNote)`, xóa dòng giỏ Guest, đánh dấu phiên Guest `MERGED` và chèn receipt `GuestCartMergeEntity`.
  - Khi gặp `PriceChangedConflict`, transaction chủ động rollback (`PriceConflictAbortException`) nên **không mất bất kỳ dữ liệu nào** ở cả giỏ Guest lẫn giỏ Account; UI `CartScreen` hiển thị banner cảnh báo với nút **Cập nhật theo giá mới** (`retryGuestCartMerge(acceptPriceChanges = true)`) hoặc **Thử lại**.
  - Khi `signOut()`, `UserSessionManager` gọi `cartRepository.startNewGuestSession(clearPreviousItems = false)` tạo phiên Guest hoàn toàn mới, đồng thời bảo toàn nguyên vẹn giỏ hàng Room của các tài khoản `user:<uid>`.
- **Cô lập quan sát giỏ hàng (`ObserveActiveGuestCartUseCase`):**
  - Sử dụng một `sessionTriggerFlow` duy nhất kết hợp `triggerSeq` và `SessionCartScope` (`Guest`, `Account(uid)`, `Unavailable`).
  - Trong các trạng thái `Initializing`, `Authenticating`, `Admin`, `RoleVerificationError`, phạm vi là `Unavailable`: không mở truy vấn giỏ hàng và chặn mọi thao tác ghi từ `FoodDetailViewModel` / `CartViewModel`.
  - Bổ sung tham số mặc định `guestOwnerReader: CartRepository = cartRepository` cho `resolveCurrentLiveCartOwner()` để `FoodDetailViewModel` truyền `cartRepository` của chính nó, giữ nguyên khả năng chặn/kiểm tra trước khi ghi và bảo toàn 100% tương thích với bộ test tích hợp Firebase SDK hiện có.

### 4.3. Điều hướng & Auth Gate (`AppNavHost` & `SessionGateScreens`)
- Phân tách rõ 3 không gian gốc:
  - **Customer/Guest graph:** `Home`, `ItemList`, `Detail`, `Cart`, `Profile`, `Addresses`, `Login`, `Register`, `ForgotPassword`, `ChangePassword`.
  - **Admin graph:** `AdminDashboardScreen` (`Khu vực quản lý`) và `ChangePassword` — khi `sessionState` là `Admin`, `AppNavHost` tự động chuyển về Admin root với `popUpTo(0)`.
  - **Gate screens:** `SessionLoadingScreen` (đang khôi phục/xác minh phiên) và `RoleVerificationErrorScreen` (lỗi đọc role, cho phép Thử lại hoặc Đăng xuất).
- **Chặn thao tác yêu cầu đăng nhập của Guest:**
  - `CartScreen`: hiển thị nút xanh **"Đăng nhập để đặt hàng"** (khi `onLoginForCheckout` được truyền từ `AppNavHost`), điều hướng đến `Login` với `returnTo = cart` để sau khi đăng nhập và gộp giỏ xong người dùng quay thẳng về `Cart`.
  - `HeaderSection` (nút Yêu thích trên `FoodDetailScreen`) và `MyBottomBar` (tab Yêu thích / Đơn hàng): khi là Guest, điều hướng tới màn hình đăng nhập; khi đã đăng nhập `Customer`, hiển thị thông báo tính năng thuộc giai đoạn tiếp theo.
  - `Addresses` và `ChangePassword`: tự động bảo vệ nếu chưa đăng nhập `Customer` (hoặc `Admin` đối với `ChangePassword`).

---

## 5. Firebase Schema, Security Rules và Cấu hình Emulator

### 5.1. Schema mới trên Realtime Database
- **`Roles/{uid}`:** Chuỗi `"CUSTOMER"` hoặc `"ADMIN"`. Mặc định nếu chưa có node (tài khoản mới) phía client xử lý như `"CUSTOMER"`, nhưng chỉ cấp `"ADMIN"` khi node thực sự trả về `"ADMIN"`.
- **`Users/{uid}`:** `{ fullName, email, phone, createdAt, updatedAt }` (giữ bất biến `createdAt` khi cập nhật hồ sơ).
- **`Addresses/{uid}/{addressId}`:** `{ recipientName, phone, addressLine, note, isDefault, createdAt, updatedAt }`.

### 5.2. Security Rules (`database.rules.json`)
- Gốc database giữ mặc định từ chối (`.read: false`, `.write: false`).
- Giữ nguyên quyền đọc công khai cho `Category`, `Foods`, `StoreSettings`, `PublicStats/BestSelling` và chặn toàn bộ client write (`.write: false`).
- `Roles/$uid`: `.read: "auth != null && auth.uid === $uid"`, **`.write: false`** (chặn hoàn toàn tự nâng quyền hoặc sửa role từ client).
- `Users/$uid`: chỉ chủ sở hữu (`auth != null && auth.uid === $uid`) được đọc/ghi, `.validate` ràng buộc đủ trường bắt buộc, kiểu dữ liệu, giới hạn độ dài, `createdAt` bất biến khi cập nhật (`!data.exists() || newData.val() === data.val()`), `$other: { ".validate": false }`.
- `Addresses/$uid/$addressId`: chỉ chủ sở hữu được đọc/ghi, `.validate` kiểm tra từng trường + `$other: { ".validate": false }`.
- Cập nhật bộ kiểm tra chính sách `scripts/firebase/emulator-safety.mjs` (`validateRulesPolicy`) nhận diện đúng biểu thức `auth != null && auth.uid === $uid` chỉ trên các nhánh được phép (`Users/$uid`, `Addresses/$uid/$addressId`, và chỉ `.read` cho `Roles/$uid`), đồng thời vẫn từ chối mọi public read/write ngoài danh sách hoặc client write dưới `Roles`.

### 5.3. Tách biệt Debug Emulator vs Release Production
- `firebase.json`: bổ sung `"auth": { "host": "127.0.0.1", "port": 9099 }` song song với `"database": { "host": "127.0.0.1", "port": 9000 }`.
- `app/build.gradle.kts`: chỉ thêm `FIREBASE_AUTH_EMULATOR_PORT` vào `debug` `buildConfigField`; không đặt bất kỳ trường Emulator nào trong `release`.
- `app/src/debug/java/com/example/foodapp/di/FirebaseModule.kt`: kết nối `FirebaseAuth.getInstance().useEmulator(host, port)` và `FirebaseDatabase.useEmulator(...)` chỉ trong `debug`.
- `app/src/release/java/com/example/foodapp/di/FirebaseModule.kt`: trả về `FirebaseAuth.getInstance()` và `FirebaseDatabase.getInstance()` thuần production.
- **Xác minh bản Release:**
  - `app/build/generated/source/buildConfig/release/com/example/foodapp/BuildConfig.java`: `buildConfigForbiddenHits = 0`.
  - `app/build/intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml`: `manifestForbiddenHits = 0`.
  - `android analyze --analysis=basic,optimization app/build/outputs/apk/release/app-release-unsigned.apk`: `exit = 0`, AGP `9.4.1`, kích thước Dex chưa nén `9.09 MB`.

---

## 6. Dependency mới và Danh sách file thay đổi

### 6.1. Dependency mới
- `gradle/libs.versions.toml`: `firebaseAuth = "24.0.1"` → `firebase-auth = { group = "com.google.firebase", name = "firebase-auth", version.ref = "firebaseAuth" }`.
- `app/build.gradle.kts`: `implementation(libs.firebase.auth)`.

### 6.2. File tracked đã chỉnh sửa (30 file — có patch tại `docs/asset-review/task-05/task-05-tracked.patch`)
- **Build & Firebase Config:** `gradle/libs.versions.toml`, `app/build.gradle.kts`, `firebase.json`, `database.rules.json`, `scripts/firebase/emulator-safety.mjs`, `scripts/firebase/tests/security-rules.test.mjs`.
- **DI & Application:** `app/src/debug/java/com/example/foodapp/di/FirebaseModule.kt`, `app/src/release/java/com/example/foodapp/di/FirebaseModule.kt`, `app/src/debug/java/com/example/foodapp/di/CartFoundationDebugEntryPoint.kt`, `app/src/main/java/com/example/foodapp/di/RepositoryModule.kt`, `app/src/main/java/com/example/foodapp/FoodApplication.kt`.
- **Domain & Data Cart Integration:** `app/src/main/java/com/example/foodapp/domain/model/CartOperationResult.kt`, `app/src/main/java/com/example/foodapp/domain/repository/CartRepository.kt`, `app/src/main/java/com/example/foodapp/data/repository/CartRepositoryImpl.kt`, `app/src/main/java/com/example/foodapp/domain/usecase/ObserveActiveGuestCartUseCase.kt`, `app/src/test/java/com/example/foodapp/testutil/FakeCartRepository.kt`.
- **Navigation & Existing Feature UI Integration:** `app/src/main/java/com/example/foodapp/core/navigation/Screen.kt`, `app/src/main/java/com/example/foodapp/core/navigation/AppNavHost.kt`, `app/src/main/java/com/example/foodapp/feature/cart/CartUiState.kt`, `app/src/main/java/com/example/foodapp/feature/cart/CartViewModel.kt`, `app/src/main/java/com/example/foodapp/feature/cart/CartScreen.kt`, `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt`, `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailScreen.kt`, `app/src/main/java/com/example/foodapp/feature/fooddetail/HeaderSection.kt`, `app/src/main/java/com/example/foodapp/feature/home/HomeScreen.kt`, `app/src/main/java/com/example/foodapp/feature/home/MyBottomBar.kt`, `app/src/main/java/com/example/foodapp/feature/home/TopBar.kt`, `app/src/main/res/values/strings.xml` (+134 chuỗi tiếng Việt).
- **Đính chính P3-01 Task 4.1.5:** `docs/task-04-1-5-review-fixes-report.md`, `docs/asset-review/task-04-1-5/task-04-1-5-verification-evidence.md`.

### 6.3. File mới tạo (30 file source & test)
- **Domain & Session:** `domain/model/AuthModels.kt`, `domain/model/UserSessionState.kt`, `domain/repository/AuthRepository.kt`, `domain/repository/UserRepository.kt`, `domain/session/UserSessionManager.kt`.
- **Data Repositories:** `data/repository/TaskAwaitExt.kt`, `data/repository/FirebaseAuthRepositoryImpl.kt`, `data/repository/FirebaseUserRepositoryImpl.kt`.
- **UI Core & Navigation:** `core/ui/AuthErrorMapper.kt`, `core/ui/components/AuthUiComponents.kt`, `core/navigation/SessionViewModel.kt`, `core/navigation/SessionGateScreens.kt`.
- **Features:** `feature/auth/AuthViewModel.kt`, `feature/auth/LoginScreen.kt`, `feature/auth/RegisterScreen.kt`, `feature/auth/ForgotPasswordScreen.kt`, `feature/auth/ChangePasswordScreen.kt`, `feature/profile/ProfileViewModel.kt`, `feature/profile/ProfileScreen.kt`, `feature/address/AddressViewModel.kt`, `feature/address/AddressBookScreen.kt`, `feature/admin/AdminDashboardScreen.kt`.
- **Unit & Instrumented Tests:** `test/testutil/FakeAuthAndUserRepositories.kt`, `test/domain/model/AuthValidatorsTest.kt`, `test/domain/session/UserSessionManagerTest.kt`, `test/feature/auth/AuthViewModelTest.kt`, `test/feature/profile/ProfileViewModelTest.kt`, `test/feature/address/AddressViewModelTest.kt`, `test/feature/cart/SessionCartIsolationTest.kt`, `androidTest/feature/AuthSessionAndCartMergeInstrumentedTest.kt`.

---

## 7. Quyết định kỹ thuật và các lỗi trung gian đã phát hiện & khắc phục

Trong quá trình kiểm thử thực tế, các lỗi trung gian sau đã xuất hiện và được phân tích, sửa tận gốc (không làm yếu assertion hay thêm sleep):

1. **Lượt JVM đầu tiên (130/135 PASS, 5 FAIL):**
   - `UserSessionManager.signIn()` kích hoạt `AuthStateListener` chạy song song làm ghi đè `mergeStatus` từ `Merged` về `None` → sửa bằng `explicitAuthCallDepth` để bỏ qua phản hồi dư từ listener trong khi thao tác chủ động đang nắm quyền chuyển phiên.
   - `CartViewModel.handleOwnerChangeIfNeeded` đóng sớm dialog khi gặp `Loading(null)` lúc xoay màn hình → giữ cơ chế ẩn dialog an toàn qua `safeDialogState` khi đang `Loading(null)` và chỉ hủy vĩnh viễn khi đổi owner thực sự.
   - `ObserveActiveGuestCartUseCase` dư một nhịp `combine`/`flatMapLatest` làm chậm cập nhật draft ban đầu → gộp thành một `sessionTriggerFlow` duy nhất.
   - `UserSessionManagerTest.startupReloadSessionExpired` dùng `UnconfinedTestDispatcher` khiến `SharedFlow` phát trước khi collector gắn vào → chuyển sang `StandardTestDispatcher` trong `runTest`.
   - **Kết quả sau sửa:** `135/135` JVM PASS.

2. **Lượt Instrumented đầu tiên trên `Pixel_7a` API 35 (53/57 PASS, 4 FAIL):**
   - `AuthSessionAndCartMergeInstrumentedTest` tự tạo `UserSessionManager` cục bộ cạnh tranh với Hilt singleton `UserSessionManager` của `FoodApplication` trên cùng `FirebaseAuth` → chuyển sang dùng trực tiếp Hilt singleton qua `CartFoundationDebugEntryPoint` và dọn sạch Room + `signOut()` trong `try`/`finally`.
   - `UserSessionManager.signOut()` chưa bọc `explicitAuthCallDepth`, khiến `AuthStateListener(Unauthenticated)` tăng `transitionGeneration` và xoay phiên Guest hai lần (`guest3` bị chuyển `ENDED`) → bọc `explicitAuthCallDepth` đồng nhất cho cả `signIn`, `register` và `signOut`.
   - `RoomCartInstrumentedTest` gặp dữ liệu tồn dư trên thiết bị từ lượt E2E cũ → đảm bảo `db.clearAllTables()` trong `finally` của test mới và chạy `pm clear` trước suite.

3. **Lượt Instrumented thứ hai trên `Pixel_7a` API 35 (56/57 PASS, 1 FAIL):**
   - `FirebaseSdkEmulatorIntegrationTest#task413_p202_realFirebaseSdk_backgroundReconnectBeforeVerify_abortsStaleAddAndAllowsFreshRetry` timeout 5000ms tại `ownerReadStarted.await()`.
   - **Nguyên nhân gốc:** `FoodDetailViewModel` gọi `observeActiveGuestCartUseCase.resolveCurrentLiveCartOwner()` vốn đọc `cartRepository` nội bộ của UseCase thay vì `cartRepository` được inject vào `FoodDetailViewModel` (nơi bài test gắn `gatedCartRepo` để tạm dừng trước bước verify).
   - **Khắc phục:** Bổ sung tham số mặc định `guestOwnerReader: CartRepository = cartRepository` cho `ObserveActiveGuestCartUseCase.resolveCurrentLiveCartOwner(...)` và truyền `cartRepository` từ `FoodDetailViewModel`.
   - **Kết quả sau sửa:** `57/57` PASS trên cả `Pixel_7a` (API 35) và `Pixel_8_Pro` (API 36), `135/135` PASS trên JVM.

---

## 8. Kết quả kiểm thử cuối cùng (Sau khi format)

| Bộ kiểm thử / Kiểm tra | Lệnh thực thi | Kết quả cuối | Trạng thái |
|---|---|---|---|
| **Format Kotlin (`ktfmt 0.54`)** | `java -jar ktfmt-0.54.jar --kotlinlang-style --dry-run --set-exit-if-changed` (51 file) | `exit=0`, 0 thay đổi | **PASS** |
| **Format JS/JSON (Prettier 3.5.3)** | `npx --yes prettier@3.5.3 --check firebase.json database.rules.json scripts/firebase/emulator-safety.mjs scripts/firebase/tests/security-rules.test.mjs` | `exit=0` | **PASS** |
| **Git & CodeGraph** | `git diff --check`, `git apply --reverse --check task-05-tracked.patch`, `codegraph sync`, `codegraph cycles` | Tất cả `exit=0`, 0 circular imports | **PASS** |
| **Firebase Seed Validator** | `node scripts/firebase/validate-seed.mjs --self-test` | `23/23` PASS (`exit=0`) | **PASS** |
| **Firebase Acceptance Suite** | `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9120` | `18/18` PASS (`exit=0`) | **PASS** |
| **Node + Security Rules Matrix (`RULE-01..32`)** | `node --test scripts/firebase/tests/*.test.mjs` (chạy 2 lượt liên tiếp trên Auth+RTDB Emulator thật) | `58/58` PASS × 2 (`exit=0`) | **PASS** |
| **Firebase Review Verification Harness** | `node scripts/firebase/verify-review-findings.mjs` | `8/8` PASS (`exit=0`) | **PASS** |
| **Gradle Build + JVM + Lint + Release Audit** | `.\gradlew.bat --max-workers=2 :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebugAndroidTest --continue` | `BUILD SUCCESSFUL` (`exit=0`); **135/135 JVM PASS**; **Lint 0 errors / 41 warnings**; Release forbidden hits `= 0` | **PASS** |
| **Codex JVM Regression Probes** | Chạy nguyên bản `CodexGuest41` & `CodexGuest412` | `CodexGuest41`: **3/3 PASS**, `CodexGuest412`: **4/4 PASS** (`exit=0`) | **PASS** |
| **Instrumented Suite — Pixel_7a (API 35)** | `.\gradlew.bat --max-workers=2 :app:connectedDebugAndroidTest` | **57/57 PASS** (`0` fail, `0` error, `0` skip, `exit=0`) | **PASS** |
| **Instrumented Suite — Pixel_8_Pro (API 36)** | `.\gradlew.bat --max-workers=2 :app:connectedDebugAndroidTest` | **57/57 PASS** (`0` fail, `0` error, `0` skip, `exit=0`) | **PASS** |
| **Live E2E (2 tài khoản CUSTOMER & ADMIN)** | Chạy thực tế trên Auth Emulator `9099` + RTDB Emulator `9000` trên cả `Pixel_7a` (API 35) và `Pixel_8_Pro` (API 36), kiểm tra trực quan 16 ảnh chụp | **16/16 ảnh PASS** (Guest Profile, Guest Cart CTA, Login, Customer Cart Merged banner, Customer Profile, Address Book mặc định, Sign out về Home Guest, Admin Dashboard, Landscape + Font Scale 1.5x) | **PASS** |

*Lưu ý minh bạch:* Không có bài kiểm thử nào bị bỏ qua, giảm assertion hay đánh dấu PASS khi chưa chạy. Các tài khoản thử nghiệm E2E (`customer.e2e@lovefood.vn`, `admin.e2e@lovefood.vn`) chỉ tồn tại tạm trên Auth/RTDB Emulator cục bộ và đã được xóa sạch sau kiểm thử; **không lưu mật khẩu hay token trong mã nguồn, log hay báo cáo**.

---

## 9. Thư mục Bằng chứng Kiểm thử (`docs/asset-review/task-05/`)

- **Patch thay đổi tracked (đã kiểm chứng `git apply --reverse --check` = 0):** [task-05-tracked.patch](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05/task-05-tracked.patch)
- **Log tổng hợp đã làm sạch:** [verification-summary.log](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05/verification-summary.log)
- **Kết quả XML (đã ẩn hostname):**
  - JVM (21 suite, 135 tests): `docs/asset-review/task-05/xml/jvm/`
  - Codex JVM Probes (`CodexGuest41`, `CodexGuest412`): `docs/asset-review/task-05/xml/codex/`
  - Pixel_7a API 35 (57 tests): [TEST-Pixel_7a(AVD) - 15.xml](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05/xml/api35/TEST-Pixel_7a(AVD)%20-%2015.xml)
  - Pixel_8_Pro API 36 (57 tests): [TEST-Pixel_8_Pro(AVD) - 16.xml](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-05/xml/api36/TEST-Pixel_8_Pro(AVD)%20-%2016.xml)
- **Ảnh chụp Live E2E đã kiểm tra trực quan trên cả 2 AVD:**
  - **Pixel_7a (API 35):** `docs/asset-review/task-05/screenshots/pixel7a_api35/` (`01_guest_profile.png`, `02_guest_cart_login_cta.png`, `03_login_screen.png`, `04_customer_cart_merged.png`, `05a_customer_profile.png`, `05b_customer_address_book.png`, `06_admin_dashboard.png`, `07_admin_landscape_font15.png`)
  - **Pixel_8_Pro (API 36):** `docs/asset-review/task-05/screenshots/pixel8pro_api36/` (`01_guest_profile.png` → `07_admin_landscape_font15.png`)

---

## 10. Hướng dẫn cấu hình Firebase Production cần thực hiện sau này

*(Trong Task 5 chưa tác động hay deploy lên Firebase Production. Khi chuẩn bị phát hành production, thực hiện tuần tự các bước sau:)*

1. **Bật Firebase Authentication Email/Password:** Vào Firebase Console → Authentication → Sign-in method → bật nhà cung cấp **Email/Password**.
2. **Kiểm tra mẫu email Quên mật khẩu:** Vào Authentication → Templates → Password reset, cấu hình nội dung tiếng Việt và tên ứng dụng phù hợp.
3. **Triển khai Security Rules:** Đối chiếu lại `database.rules.json` (đảm bảo `Roles/$uid` có `.write: false`, `Users/$uid` và `Addresses/$uid/$addressId` giới hạn `auth.uid === $uid`), kiểm tra lại trên Staging/Emulator rồi mới deploy bằng `firebase deploy --only database` trên project chính thức.
4. **Cấp quyền `ADMIN` thủ công:** Tạo tài khoản Admin trong Firebase Console Authentication, lấy `uid`, sau đó tạo node `/Roles/{uid} = "ADMIN"` trực tiếp trên Firebase Console Realtime Database hoặc qua Firebase Admin SDK phía server (tuyệt đối không mở quyền ghi `Roles` từ client).
5. **Xác minh `google-services.json` và bản Release:** Kiểm tra `app/google-services.json` khớp SHA-1/SHA-256 signing key của bản release và xác nhận lại bản `release` không kết nối bất kỳ host/port Emulator nào.

---

## 11. Rủi ro còn lại và Đánh giá sẵn sàng chuyển sang Task 6

- **Rủi ro / lưu ý nhỏ còn tồn tại:**
  1. **Mức độ Low — `Users/{uid}` chưa tạo tự động qua Cloud Functions:** Do dự án dùng kiến trúc client + RTDB Rules không có Cloud Functions, nếu người dùng đăng ký Auth thành công nhưng mất kết nối ngay trước bước ghi `Users/{uid}`, ứng dụng giữ trạng thái `isProfileSyncPending = true` và cung cấp nút **Đồng bộ lại hồ sơ** ở màn hình Tài khoản (đã có test bao phủ).
  2. **Mức độ Low — Cảnh báo deprecation `createComposeRule`:** `AuthSessionAndCartMergeInstrumentedTest.kt` dùng `androidx.compose.ui.test.junit4.createComposeRule` đồng bộ với các Compose test hiện có của dự án (có thể nâng đồng loạt sang `v2.createComposeRule` ở đợt bảo trì test riêng).
  3. **Mức độ Info — 41 cảnh báo Lint Debug:** Không có lỗi Lint (`0` errors); các cảnh báo chủ yếu là cảnh báo phiên bản dependency và tài nguyên sẵn có từ các task trước.
- **Đánh giá sẵn sàng chuyển sang Task 6 (Checkout, COD Orders & Order Tracking):**
  - **ĐỦ ĐIỀU KIỆN CHUYỂN SANG TASK 6** sau khi reviewer độc lập (Codex) kiểm duyệt và phê duyệt Task 5. Nền tảng xác thực, phiên thống nhất, sổ địa chỉ mặc định, phân quyền `CUSTOMER`/`ADMIN` và giỏ hàng Room theo UID đã hoạt động ổn định và được kiểm chứng đầy đủ trên cả hai API 35 và API 36.
