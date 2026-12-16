# Báo cáo triển khai Task 4.1 — Nối Room vào giao diện và hoàn thiện giỏ hàng khách vãng lai

- **Dự án:** UILoveFoodApp (`C:\BACKUP\IdeaProjects\UILoveFoodApp`)
- **Mốc Git nền (HEAD):** `d7fa55f939b163c3d87953b2dee49a4fd277b8a4` (`d7fa55f` — Task 4.0.1 đã được Codex review và duyệt)
- **Tài liệu yêu cầu:** [task-04-1-antigravity-prompt.md](task-04-1-antigravity-prompt.md)
- **Bằng chứng đính kèm (đường dẫn tương đối):**
  - Diff riêng Task 4.1 (gồm cả file thêm mới và file xóa bỏ): [task-04-1-diff.patch](asset-review/task-04-1/task-04-1-diff.patch)
  - Bảng kiểm toán SHA-256 trước/sau và 10 file bảo vệ: [task-04-1-sha256-audit.md](asset-review/task-04-1/task-04-1-sha256-audit.md)
  - Bằng chứng kiểm thử đã lọc (XML, Room SQLite, PID, TC28, Release DEX): [task-04-1-verification-evidence.md](asset-review/task-04-1/task-04-1-verification-evidence.md)
  - Ảnh chụp màn hình (22 ảnh, đã mở kiểm tra trực quan 22/22): [pixel7a_api35](asset-review/task-04-1/screenshots/pixel7a_api35) và [pixel8pro_api36](asset-review/task-04-1/screenshots/pixel8pro_api36)

---

## 1. Tổng quan thay đổi, Git status, CodeGraph và kiến trúc

### 1.1. Trạng thái Git trước và sau

- **Trước khi sửa (`HEAD = d7fa55f`):** working tree sạch đối với mọi file theo dõi, chỉ có 1 file untracked là `docs/task-04-1-antigravity-prompt.md` (SHA-256 trước/sau `MATCH`).
- **Sau khi hoàn thành (chưa commit, chưa push, không reset/stash/clean):**
  - **25 file chỉnh sửa (`M`)**, **10 file mã nguồn/test thêm mới (`??` trong `app/`)**, **4 file di sản TinyDB/ManagmentCart bị xóa (`D`)**.
  - **10/10 file bảo vệ (`firebase.json`, `database.rules.json`, `docs/seed/firebase-seed.json`, `app/google-services.json`, Room schema `1.json`/`2.json`, file backup RTDB ngoài repo, báo cáo Task 4.0 & 4.0.1, prompt 4.1):** SHA-256 trước/sau **100% MATCH** (chi tiết tại [task-04-1-sha256-audit.md](asset-review/task-04-1/task-04-1-sha256-audit.md)).
  - **Không sửa schema Room v2**, không sửa `MIGRATION_1_2`, không thêm plugin format, không chạm production Firebase.

### 1.2. Kết quả phân tích đường gọi qua CodeGraph

Đã chạy `codegraph` (`1.6.7`, truyền đường dẫn tuyệt đối `C:/BACKUP/IdeaProjects/UILoveFoodApp`) trước khi đọc source và chạy `sync` + `cycles` sau khi hoàn tất:

- **Trước sửa (`codegraph explore` / `callers`):** xác định toàn bộ caller của `ManagmentCart`, `TinyDB`, `ChangeNumberItemsListener` chỉ tập trung tại `FoodDetailScreen.kt` (`remember(context) { ManagmentCart(context) }`), `ManagmentCartTest.kt`, `FirebaseSdkEmulatorIntegrationTest.kt`, `ReviewFixesComposeTest.kt`, `RoomCartInstrumentedTest.kt`; xác định `gson` chỉ còn dùng trong `TinyDB` (production) và test helper -> hạ `libs.gson` trong `app/build.gradle.kts` từ `implementation` xuống `testImplementation`.
- **Sau sửa:**
  - `codegraph sync "C:/BACKUP/IdeaProjects/UILoveFoodApp"`: `Synced 38 changed files (Added: 10, Modified: 24, Removed: 4 - 1,562 nodes in 2.8s)`, `exit=0`.
  - `codegraph cycles "C:/BACKUP/IdeaProjects/UILoveFoodApp"`: `[OK] No circular imports found`, `exit=0`.
  - `codegraph status "C:/BACKUP/IdeaProjects/UILoveFoodApp"`: `116 files, 2,989 nodes, 7,755 edges`, `[OK] Index is up to date`, `exit=0`.

### 1.3. Quyết định kiến trúc chính

1. **Một nguồn trạng thái giỏ khách duy nhất (`ObserveActiveGuestCartUseCase`):**
   - Dùng `StateFlow<ActiveGuestCartState>` (`stateIn` trên `applicationScope` với `SharingStarted.WhileSubscribed(5_000)`), ghép `observeActiveGuestOwner()` -> `flatMapLatest { owner -> observeCart(owner) }` và dùng `CalculateCartTotalUseCase` tính tổng số lượng + tạm tính.
   - Chia sẻ giữa `HomeViewModel`, `FoodDetailViewModel`, `CartViewModel`: tránh nhân đôi collector Room, đảm bảo badge mọi màn hình đồng bộ tức thì và tự hủy theo dõi chủ cũ khi đổi phiên.
   - Mở giỏ trống **không** gọi `getOrCreateActiveGuestOwner()` hay `startNewGuestSession()`; chỉ tạo phiên khách khi thực sự ghi lần đầu (`FoodDetailViewModel.requestAddToCart`).
2. **Tách thuần phép tính phí dự kiến (`CalculateCartEstimateUseCase`):**
   - Tách riêng khỏi Compose/ViewModel, tính bằng `Long` VND với kiểm tra tràn số `Math.addExact` / `Math.multiplyExact`, không dùng `Float`/`Double` hay chuỗi đã format.
   - Phân biệt rõ: tạm tính theo giỏ đã lưu (`storedSubtotalVnd`) vs dự toán theo giá hiện tại (`liveSubtotalVnd`), và trả trạng thái `UNVERIFIED` (hiển thị `"Chưa xác minh"`, không gán phí `0 ₫`) khi giỏ có món hết hàng, món bị ẩn/xóa, dữ liệu lỗi, mất mạng hoặc `StoreSettings` chưa xác minh.
3. **Phân biệt dữ liệu lỗi schema với món bị ẩn/xóa mà không thêm listener Firebase:**
   - Mở rộng `MappedCollection` thêm `skippedKeys: Set<String>` trong `FoodMenuMapper.kt` và expose `invalidFoodIds: StateFlow<Set<String>>` ngay trong bộ parser `/Foods` hiện có của `FoodRepositoryImpl`. Nhờ đó `CartViewModel` phân biệt chính xác bản ghi lỗi kiểu dữ liệu (như `priceVnd = 81234.75`) với món bị ẩn/xóa và không thêm bất kỳ Firebase listener nào.
4. **Cập nhật giá có điều kiện và phòng thủ ghi đè giá trong transaction SQLite:**
   - Thêm `CartRepository.updateItemPriceSnapshot(owner, cartItemId, expectedOldUnitPriceVnd, newUnitPriceVnd, ...)` cập nhật tại chỗ trong transaction (bảo toàn `id`, `owner`, `quantity`, `note`, `createdAt`, trả `PriceChangedConflict` nếu snapshot đã thay đổi).
   - Bổ sung `rejectIfExistingPriceDiffers` vào `addItem` và `rejectIfMergedPriceDiffers` vào `updateItemNote` để ngăn thao tác thêm trùng hoặc gộp ghi chú âm thầm bỏ qua cảnh báo giá đổi.
5. **Xóa sạch di sản TinyDB/ManagmentCart và bỏ qua `CartList` / `CartList_v2`:**
   - Xóa 4 file: `TinyDB.java`, `ManagmentCart.kt`, `ChangeNumberItemsListener.kt`, `ManagmentCartTest.kt` (thư mục `Helper` rỗng đã được loại bỏ).
   - Ứng dụng không đọc, không migrate và không xóa hàng loạt SharedPreferences `CartList` / `CartList_v2`; chứng minh bằng instrumented test cố định trên Room thật.

### 1.4. Danh sách file thêm / sửa / xóa và vị trí hàm/dòng sau format (`ktfmt 0.54`)

| Nhóm | File | Vị trí chính (sau format) | Vai trò |
|---|---|---|---|
| **Xóa** | `app/src/main/java/com/example/foodapp/Helper/TinyDB.java` | *(đã xóa)* | Loại bỏ lưu trữ SharedPreferences cũ |
| **Xóa** | `app/src/main/java/com/example/foodapp/Helper/ManagmentCart.kt` | *(đã xóa)* | Loại bỏ giỏ hàng cũ |
| **Xóa** | `app/src/main/java/com/example/foodapp/Helper/ChangeNumberItemsListener.kt` | *(đã xóa)* | Callback di sản chỉ dùng bởi giỏ cũ |
| **Xóa** | `app/src/test/java/com/example/foodapp/Helper/ManagmentCartTest.kt` | *(đã xóa)* | Đã chuyển đổi coverage sang Room/ViewModel tests |
| **Thêm** | `app/src/main/java/com/example/foodapp/domain/usecase/ObserveActiveGuestCartUseCase.kt` | `ActiveGuestCartState` L27, `CartBadgeFormatter` L52, `ObserveActiveGuestCartUseCase` L73, `createCartStateFlow` L106 | Nguồn quan sát giỏ khách & định dạng badge `99+` dùng chung |
| **Thêm** | `app/src/main/java/com/example/foodapp/domain/usecase/CalculateCartEstimateUseCase.kt` | `StoreSettingsEstimateInput` L9, `CartEstimateSummary` L29, `CalculateCartEstimateUseCase` L55, `unverifiedSummary` L230, `overflowSummary` L255 | Tính tạm tính, phí giao, ngưỡng miễn phí, đơn tối thiểu & overflow guard |
| **Thêm** | `app/src/main/java/com/example/foodapp/core/ui/components/CartBadgeButton.kt` | `CartBadgeBox` L31 | Component badge tổng số lượng + semantics accessibility dùng chung |
| **Thêm** | `app/src/main/java/com/example/foodapp/feature/cart/CartUiState.kt` | `CartLineAvailability` L11, `CartLineUiModel` L27, `CartDialogState` L59, `CartActionMessage` L72, `CartScreenUiState` L100 | Mô hình trạng thái màn Giỏ hàng |
| **Thêm** | `app/src/main/java/com/example/foodapp/feature/cart/CartViewModel.kt` | `incrementQuantity` L132, `decrementQuantity` L172, `removeItem` L197, `saveEditedNote` L243, `confirmUpdateItemPrice` L340, `confirmClearAll` L432, `handleOwnerChangeIfNeeded` L482, `resolveLineAvailability` L656 | Điều phối Room, verify realtime, khóa chống bấm đúp, bảo vệ đổi phiên |
| **Thêm** | `app/src/main/java/com/example/foodapp/feature/cart/CartScreen.kt` | `CartRoute` L79, `CartScreen` L108, `CartEmptyContent` L319, `CartLineCard` L366, `CartSummaryBar` L663, `EditCartNoteDialog` L925, `ClearCartConfirmDialog` L1000 | Giao diện màn Giỏ hàng đầy đủ trạng thái, hộp thoại, edge-to-edge |
| **Sửa** | `app/build.gradle.kts` | `testImplementation(libs.gson)` | Loại `gson` khỏi production runtime classpath |
| **Sửa** | `app/src/main/res/values/strings.xml` | Tài nguyên chuỗi Detail, Cart, lỗi, dialog, accessibility | Việt hóa đầy đủ có dấu, dọn chuỗi dư gây Lint warning |
| **Sửa** | `app/src/main/java/com/example/foodapp/core/navigation/Screen.kt` | `Screen.Cart` | Thêm đích điều hướng giỏ hàng |
| **Sửa** | `app/src/main/java/com/example/foodapp/core/navigation/AppNavHost.kt` | `AppNavHost` L17, `navigateToCartSingleTop` L76 | Đăng ký route `Cart`, chống mở trùng khi bấm liên tục |
| **Sửa** | `app/src/main/java/com/example/foodapp/domain/model/CartItem.kt` | `CartItem` L9 | Bỏ `@JvmOverloads` & chú thích TinyDB |
| **Sửa** | `app/src/main/java/com/example/foodapp/domain/model/CartOperationResult.kt` | `PriceChangedConflict` L38 | Kết quả xung đột giá trong transaction |
| **Sửa** | `app/src/main/java/com/example/foodapp/domain/repository/CartRepository.kt` | `addItem` L30, `updateItemNote` L44, `updateItemPriceSnapshot` L57 | Hợp đồng repository có kiểm tra xung đột giá & cập nhật tại chỗ |
| **Sửa** | `app/src/main/java/com/example/foodapp/data/repository/CartRepositoryImpl.kt` | `addItem` L194, `updateItemNote` L323, `updateItemPriceSnapshot` L408 | Thực thi giao dịch Room an toàn, bảo toàn `id`/owner/note/quantity |
| **Sửa** | `app/src/main/java/com/example/foodapp/data/mapper/FoodMenuMapper.kt` | `MappedCollection` L14, `mapFoods` L287 | Theo dõi `skippedKeys` cho bản ghi lỗi schema |
| **Sửa** | `app/src/main/java/com/example/foodapp/domain/repository/FoodRepository.kt` & `data/repository/FoodRepositoryImpl.kt` | `invalidFoodIds` (`FoodRepositoryImpl` L52, `parseFoodsSnapshot` L799) | Cung cấp tập `invalidFoodIds` từ snapshot `/Foods` sẵn có |
| **Sửa** | `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt` | `selectFoodId` L236, `updateNote` L247, `requestAddToCart` L290, `AddToCartNotice` L48, `FoodDetailEvent` L63 | Ghi vào Room qua `CartRepository`, giới hạn `1..99`, giữ note theo `SavedStateHandle`, xác nhận đổi giá |
| **Sửa** | `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailScreen.kt`, `HeaderSection.kt`, `TitleNumberRow.kt` | `FoodDetailRoute` L70, `FoodDetailScreen` L145, `NoteInputSection` L407, `HeaderSection` L33, `TitleNumberRow` L35 | Xóa `ManagmentCart`, thêm ô ghi chú, snackbar `"Xem giỏ"`, badge trên header, `LocalResources.current`, `clearFocus()` khi thêm |
| **Sửa** | `app/src/main/java/com/example/foodapp/feature/home/HomeViewModel.kt`, `HomeScreen.kt`, `MyBottomBar.kt` | `HomeViewModel` L25, `HomeRoute` L42, `MyBottomBar` L27 | Đồng bộ `cartBadgeCount` từ Room, `navigationBarsPadding()`, nối nút giỏ hàng |
| **Thêm (Test)** | `FakeCartRepository.kt`, `CalculateCartEstimateUseCaseTest.kt`, `CartViewModelTest.kt`, `CartScreenAndNavigationComposeTest.kt` | JVM + AndroidTest | Bộ regression test cố định mới |
| **Sửa (Test)** | `FakeFoodRepository.kt`, `HomeViewModelTest.kt`, `FoodDetailViewModelTest.kt`, `CartRepositoryImplTest.kt`, `RoomCartInstrumentedTest.kt`, `FirebaseSdkEmulatorIntegrationTest.kt`, `ReviewFixesComposeTest.kt` | JVM + AndroidTest | Chuyển đổi hoàn toàn sang Room/CartRepository, bổ sung test hồi quy |

---

## 2. Đối chiếu yêu cầu với triển khai, test cố định và kết quả từng AVD

| Yêu cầu / Kịch bản | Triển khai chính | Test cố định trong repo | Pixel 7a (API 35) | Pixel 8 Pro (API 36) | Trạng thái |
|---|---|---|---|---|---|
| **Mục 2 — Room là nguồn duy nhất & vòng đời phiên** | `ObserveActiveGuestCartUseCase`, `CartViewModel.handleOwnerChangeIfNeeded`, chỉ dùng `clearCart(owner)`, không gọi `startNewGuestSession()` khi mở/xoay/xóa | `CartViewModelTest`, `RoomCartInstrumentedTest` (14 test), `HomeViewModelTest` (8 test) | 39/39 PASS + E2E Room `{"sessions":[],"items":[]}` khi mở giỏ trống | 39/39 PASS + E2E Room `{"sessions":[],"items":[]}` khi mở giỏ trống | **PASS** |
| **Mục 3 — Chi tiết món, giới hạn 1–99, xóa TinyDB, bỏ qua `CartList`/`CartList_v2`** | `FoodDetailViewModel.requestAddToCart`, `FoodDetailScreen`, xóa `Helper/*`, `RoomCartInstrumentedTest.hiltProvision_...andTinyDbBoundaryIsolation` | `FoodDetailViewModelTest` (14 test), `RoomCartInstrumentedTest`, Release DEX scan (`FORBIDDEN_HITS=0`) | PASS + 0 đường gọi TinyDB | PASS + 0 đường gọi TinyDB | **PASS** |
| **Mục 4 — Màn giỏ, điều hướng `Screen.Cart`, `navigateToCartSingleTop`, badge `99+`** | `Screen.Cart`, `AppNavHost`, `CartBadgeBox`, `MyBottomBar`, `HeaderSection`, `CartScreen` | `CartScreenAndNavigationComposeTest` (2 test E2E), `HomeViewModelTest`, `ReviewFixesComposeTest` (10 test) | 2/2 targeted + 39/39 full + E2E UI/Back/Large font | 2/2 targeted + 39/39 full + E2E UI/Back/Large font | **PASS** |
| **TC03–04 — Cộng dồn cùng ghi chú sau trim, tách dòng khác ghi chú, sửa ghi chú gộp** | `CartRules.normalizeNote`, `CartRepositoryImpl.addItem` & `updateItemNote` | `CartRepositoryImplTest`, `CartScreenAndNavigationComposeTest`, E2E live | PASS (`2 dòng -> gộp 1 dòng qty=3, 267.000 ₫`, badge `3`) | PASS (`2 dòng -> gộp 1 dòng qty=3, 267.000 ₫`, badge `3`) | **PASS** |
| **Giới hạn & thao tác nhanh (98+1=99, chặn vượt 99, gộp 98+2 rollback, xóa hết giữ phiên)** | `CartRepositoryImpl` transaction + `inFlightItemIds` / `isSubmittingAdd` lock | `CartRepositoryImplTest` (7 test), `CartViewModelTest` (6 test), `FoodDetailViewModelTest`, `RoomCartInstrumentedTest` | PASS | PASS | **PASS** |
| **TC05, TC18 — Xoay màn, background, kill tiến trình mở từ Recents, Cold start** | `SavedStateHandle` (note/quantity) + Room persistent DB | E2E live: `am kill` + Recents + `am force-stop` (không `pm clear`) | PASS (`PID 7588 -> 8310`, cold `8390`, cùng phiên `8867006e-...`) | PASS (`PID 4079 -> 4859`, cold `4939`, cùng phiên `b26fde99-...`) | **PASS** |
| **TC17, TC27 — Bỏ qua khóa cũ, đổi guest khi mở dialog/đang verify, migration v1->v2, 2 tài khoản (tầng dữ liệu & guest UI)** | `CartViewModel.handleOwnerChangeIfNeeded`, `CartRepositoryImpl` expectedOwner & migration v1->v2 | `CartViewModelTest`, `FoodDetailViewModelTest`, `RoomCartInstrumentedTest` (14 test) | PASS *(chỉ phạm vi dữ liệu Room & guest UI)* | PASS *(chỉ phạm vi dữ liệu Room & guest UI)* | **PARTIAL** *(Auth E2E: NOT RUN — ngoài phạm vi Task 4.1)* |
| **TC14 — Phí giao 149.999 / 150.000 / 150.001 ₫, giỏ trống, phí 0, min order, overflow, lỗi cấu hình** | `CalculateCartEstimateUseCase` (thuần `Long`, `Math.addExact`/`multiplyExact`) | `CalculateCartEstimateUseCaseTest` (6 test), `CartViewModelTest` | PASS (JVM 6/6 + E2E live) | PASS (JVM 6/6 + E2E live) | **PASS** |
| **TC06–08, TC25 ở màn giỏ — Đổi giá 2 lần, cập nhật giá tại chỗ, OOS, ẩn/xóa, giá lẻ `81234.75`, tạm ngừng, mất mạng & phục hồi** | `CartRepositoryImpl.updateItemPriceSnapshot`, `FoodRepositoryImpl.invalidFoodIds`, `CartViewModel.resolveLineAvailability` | `CartRepositoryImplTest`, `CartViewModelTest`, `FirebaseSdkEmulatorIntegrationTest` (8 test), E2E live | PASS *(không đánh dấu PASS cho checkout)* | PASS *(không đánh dấu PASS cho checkout)* | **PASS** *(màn giỏ & đồng bộ realtime; Checkout: NOT RUN)* |
| **Hồi quy Task 3.2 & 4.0.1 — Background OOS cùng PID, mất quyền, retry, mapper, log URL sạch** | `FoodRepositoryImpl.verifyOrderableFoodForCart`, `FoodImageDebugLogFormatter` | `FirebaseSdkEmulatorIntegrationTest` (8 test), `FoodImageDebugLogFormatterTest` (3 test), E2E live | PASS (`PID 8390 -> 8390`, Room không thêm `food_002`) | PASS (`PID 4939 -> 4939`, Room không thêm `food_002`) | **PASS** |
| **TC28 — Ảnh asset Unicode (`Jalapeño`), HTTPS thật `NETWORK`, fallback lỗi, phục hồi URL mới** | `FoodAsyncImage`, `FoodMenuMapper.normalizeSafeImagePath` | `FoodMenuMapperTest` (8 test), `ReviewFixesComposeTest`, E2E live logcat `FoodAsyncImage:D` | PASS (`NETWORK` `www.google.com` -> `UnknownHostException` -> `NETWORK` `www.gstatic.com`) | PASS (`NETWORK` `www.google.com` -> `UnknownHostException` -> `NETWORK` `www.gstatic.com`) | **PASS** |

### Ghi chú kỹ thuật về các cơ chế bảo vệ cốt lõi

- **Bỏ qua `CartList` và `CartList_v2`:** Không tồn tại bất kỳ lệnh đọc/ghi SharedPreferences giỏ hàng nào trong `app/src/main`. Test `RoomCartInstrumentedTest.hiltProvision_schemaV1AndV2Assets_mainThreadProtection_andTinyDbBoundaryIsolation` tạo sẵn fixture chứa cả hai khóa `CartList` và `CartList_v2`, sau đó xác nhận cả trường hợp Room trống (giỏ vẫn trống, không import) và Room đã có dữ liệu (giữ nguyên dữ liệu Room, không ghi đè hay xóa SharedPreferences).
- **Bảo vệ đổi phiên & xử lý race:** Mọi hành động trong `CartViewModel` chụp lại `owner` + `cartItemId` tại thời điểm bấm và khóa thao tác theo `inFlightItemIds` / `isClearAllInFlight`. Khi `ObserveActiveGuestCartUseCase` phát chủ phiên mới, `handleOwnerChangeIfNeeded()` lập tức hủy toàn bộ job đang chờ, đóng mọi dialog (`EditNote`, `ConfirmClearAll`) và xóa thông báo cũ trước khi hiển thị dữ liệu phiên mới; `CartRepositoryImpl` tiếp tục đối chiếu `owner` còn `ACTIVE` ngay trong SQLite transaction.
- **Xác nhận đổi giá an toàn:** Không âm thầm ghi đè `unitPriceVnd` khi nhận sự kiện realtime. Nếu giá đổi, dòng hiển thị giá cũ -> giá mới kèm nút `"Cập nhật giá"` (gọi `verifyOrderableFoodForCart` ngoài transaction rồi gọi `updateItemPriceSnapshot` có điều kiện `expectedOldUnitPriceVnd` trong transaction; nếu giá lại đổi lần hai giữa lúc xác nhận, hiển thị thông báo `PriceChangedAgain` yêu cầu xác nhận lại). Cả `addItem` và `updateItemNote` đều kiểm tra giá xung đột để không bỏ qua cảnh báo đổi giá.
- **Offline & phục hồi:** Khi mất kết nối Firebase, người dùng vẫn xem, giảm số lượng hoặc xóa các dòng đang lưu trong Room; thao tác thêm/tăng bị chặn cho tới khi xác minh lại được món; khu vực tính tiền hiển thị `"Chưa xác minh"` thay vì phí `0 ₫`.

---

## 3. Đối chiếu trực tiếp UI, Badge và Room DB theo từng bước E2E (cả hai AVD)

| Bước | Hành động | Badge (Home/Detail) | Trạng thái Room DB (đối chiếu trực tiếp SQLite) | Pixel 7a (API 35) | Pixel 8 Pro (API 36) |
|---|---|---|---|---|---|
| 1 | Mở Giỏ hàng lần đầu khi chưa thêm món | Ẩn (`0`) | `sessions=[]`, `items=[]` (không tự tạo phiên) | [01_empty_cart.png](asset-review/task-04-1/screenshots/pixel7a_api35/01_empty_cart.png) | [01_empty_cart.png](asset-review/task-04-1/screenshots/pixel8pro_api36/01_empty_cart.png) |
| 2 | Thêm `food_001` (`89.000 ₫`) với `"  It cay  "`, `"It cay"`, `"Khong hanh"` | `3` (hiện snackbar `"Xem giỏ"`) | 1 phiên `ACTIVE` (`8867006e-...` / `b26fde99-...`), 2 dòng (`id=1 qty=2 "It cay"`, `id=2 qty=1 "Khong hanh"`) | [02_detail_added_snackbar.png](asset-review/task-04-1/screenshots/pixel7a_api35/02_detail_added_snackbar.png) | [02_detail_added_snackbar.png](asset-review/task-04-1/screenshots/pixel8pro_api36/02_detail_added_snackbar.png) |
| 3 | Quay về Home kiểm tra thanh điều hướng dưới | `3` | Giữ nguyên 1 phiên, tổng số lượng `3` | [03_home_badge_3.png](asset-review/task-04-1/screenshots/pixel7a_api35/03_home_badge_3.png) | [03_home_badge_3.png](asset-review/task-04-1/screenshots/pixel8pro_api36/03_home_badge_3.png) |
| 4 | Mở màn Giỏ hàng xem 2 dòng | `3` | 2 dòng (`178.000 ₫` + `89.000 ₫`), tạm tính `267.000 ₫`, phí `Miễn phí` | [04_cart_two_lines.png](asset-review/task-04-1/screenshots/pixel7a_api35/04_cart_two_lines.png) | [04_cart_two_lines.png](asset-review/task-04-1/screenshots/pixel8pro_api36/04_cart_two_lines.png) |
| 5 | Sửa ghi chú dòng `id=2` thành `"It cay"` -> gộp dòng | `3` | Gộp thành 1 dòng `id=1 qty=3 "It cay"`, cùng phiên, banner `"Đã gộp hai dòng có cùng ghi chú."` | [05_cart_merged.png](asset-review/task-04-1/screenshots/pixel7a_api35/05_cart_merged.png) | [05_cart_merged.png](asset-review/task-04-1/screenshots/pixel8pro_api36/05_cart_merged.png) |
| 6 | TC18: Đưa ra nền -> `am kill` -> mở lại từ Recents | `3` | Giữ nguyên phiên & dòng `id=1 qty=3`; PID đổi (`7588 -> 8310` / `4079 -> 4859`) | [06_after_tc18_process_death.png](asset-review/task-04-1/screenshots/pixel7a_api35/06_after_tc18_process_death.png) | [06_after_tc18_process_death.png](asset-review/task-04-1/screenshots/pixel8pro_api36/06_after_tc18_process_death.png) |
| 7 | TC06: Đổi giá `/Foods/food_001/priceVnd` `89.000 -> 95.000` | `3` | Room giữ nguyên snapshot `89.000 ₫` (không ghi đè ngầm); UI hiện `"Giá đã đổi"` (`267.000 ₫` vs `285.000 ₫`) | [07_cart_price_changed.png](asset-review/task-04-1/screenshots/pixel7a_api35/07_cart_price_changed.png) | [07_cart_price_changed.png](asset-review/task-04-1/screenshots/pixel8pro_api36/07_cart_price_changed.png) |
| 8 | Bấm `"Cập nhật giá"` rồi đổi `isAvailable=false` & `isAcceptingOrders=false` | `3` | Room cập nhật tại chỗ `id=1 unit_price_vnd=95000` (giữ `id`, `qty=3`, `note`, phiên); UI hiện `"Tạm hết hàng"`, banner tạm ngừng, `"Chưa xác minh"` | [08_cart_oos_and_paused.png](asset-review/task-04-1/screenshots/pixel7a_api35/08_cart_oos_and_paused.png) | [08_cart_oos_and_paused.png](asset-review/task-04-1/screenshots/pixel8pro_api36/08_cart_oos_and_paused.png) |
| 9 | Font chữ lớn `1.35x` trên màn Giỏ hàng | `3` | Không thay đổi DB; văn bản tự xuống dòng gọn gàng, không che khuất | [09_cart_large_font.png](asset-review/task-04-1/screenshots/pixel7a_api35/09_cart_large_font.png) | [09_cart_large_font.png](asset-review/task-04-1/screenshots/pixel8pro_api36/09_cart_large_font.png) |
| 10 | TC28 (Asset Unicode): Mở `Burger bò cay ớt Jalapeño` | `3` | Không thay đổi DB; ảnh asset có dấu/khoảng trắng hiển thị sắc nét | [10_tc28_jalapeno_asset.png](asset-review/task-04-1/screenshots/pixel7a_api35/10_tc28_jalapeno_asset.png) | [10_tc28_jalapeno_asset.png](asset-review/task-04-1/screenshots/pixel8pro_api36/10_tc28_jalapeno_asset.png) |
| 11 | TC28 (HTTPS -> lỗi -> phục hồi URL mới `www.gstatic.com`) | `3` | Log `FoodAsyncImage:D` chứng minh `NETWORK` -> `UnknownHostException` -> `NETWORK` | [11_tc28_https_recovered.png](asset-review/task-04-1/screenshots/pixel7a_api35/11_tc28_https_recovered.png) | [11_tc28_https_recovered.png](asset-review/task-04-1/screenshots/pixel8pro_api36/11_tc28_https_recovered.png) |

*(Ngoài bảng trên, các bước **TC05 Cold start** bằng `am force-stop`, **xóa từng dòng / xóa cả giỏ giữ nguyên phiên**, **đổi phiên guest khi mở dialog/verify**, và **Background OOS cùng PID** đều đã chạy xác minh qua test cố định và E2E trực tiếp; chi tiết tại [task-04-1-verification-evidence.md](asset-review/task-04-1/task-04-1-verification-evidence.md).)*

---

## 4. Công cụ Android CLI, Android Skills, kết quả chạy lệnh và lỗi trung gian

### 4.1. Android CLI & Android Skills đã sử dụng thực tế

- **Android CLI (`1.1.17123800`, launcher `1.0.16625370`):**
  - Khám phá môi trường: `android info`, `android skills list`, `android skills find testing`, `android skills find room`, `android skills find compose`, `android skills find firebase` *(không có skill firebase cài sẵn)*, `android sdk list`, `android emulator list` (`Pixel_7a`, `Pixel_8_Pro`) — tất cả `exit=0`.
  - Tương tác thiết bị thực tế trong E2E trên cả hai AVD: `android install`, `android layout --flat --full`, `android screen capture --output=...` (`exit=0`).
  - Phân tích artifact sau build: `android analyze --analysis=basic,optimization` cho `app-debug.apk` (`40,413,284` bytes, `exit=0`) và `app-release-unsigned.apk` (`6,808,724` bytes, `66.47%` obfuscation, `exit=0`).
- **Android Skills đã đọc và áp dụng (`SKILL.md`):**
  - `android-cli`: chuẩn cú pháp `android layout --flat --full`, `android screen capture --output=...`, `android analyze`.
  - `testing-setup`: cấu trúc fake/Room instrumented tests, tách test mới chạy riêng từng AVD và lưu XML trước khi chạy full parallel.
  - `edge-to-edge`: bổ sung `navigationBarsPadding()` trên `MyBottomBar`, `CartSummaryBar`, `FoodDetailScreen` và kiểm tra trực quan không bị gesture bar/IME che khuất.
  - `jetpack-compose-performance`: tách route/stateful và screen/stateless, khóa ổn định `key = { it.cartItemId }` trong `LazyColumn`, dùng `collectAsStateWithLifecycle()`.
  - `verification-before-completion`: chỉ kết luận PASS sau khi chạy lại trọn bộ sau lượt format cuối cùng và tự mở kiểm tra 22/22 ảnh chụp.

### 4.2. Tổng hợp kết quả kiểm thử & đối chiếu baseline Task 4.0.1

| Hạng mục / Lệnh tái hiện | Baseline 4.0.1 | Kết quả Task 4.1 | Exit Code | Trạng thái | Ghi chú chênh lệch |
|---|---:|---:|---:|---|---|
| `ktfmt 0.54 --kotlinlang-style --dry-run --set-exit-if-changed` (33 file `.kt` sửa/thêm) | PASS | **0 file cần sửa lại** | `0` | **PASS** | Format đúng phạm vi Task 4.1 |
| `git diff --check` + kiểm tra untracked trailing whitespace | 0 | **0 lỗi** | `0` | **PASS** | Đã quét riêng cả file untracked |
| `node scripts/firebase/validate-seed.mjs --self-test` | 23 | **23/23 PASS** | `0` | **PASS** | Giữ nguyên |
| `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9120` | 18 | **18/18 PASS** | `0` | **PASS** | Chạy trên Emulator cô lập |
| `node --test scripts/firebase/tests/*.test.mjs` (Lượt 1 & Lượt 2) | 57 × 2 | **57/57 × 2 PASS** | `0` | **PASS** | Ổn định qua 2 lượt liên tiếp |
| `node scripts/firebase/verify-review-findings.mjs` | 8 | **8/8 PASS** | `0` | **PASS** | Giữ nguyên |
| `.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue` | 79 JVM / 0 err, 36 warn | **92/92 JVM PASS**, **Lint: 0 errors, 36 warnings** | `0` | **PASS** | `-4` `ManagmentCartTest` xóa bỏ, `+17` test mới (`CalculateCartEstimateUseCaseTest` 6, `CartViewModelTest` 6, mở rộng `FoodDetailViewModelTest`/`HomeViewModelTest`/`CartRepositoryImplTest` 5) |
| Targeted `CartScreenAndNavigationComposeTest` (`Pixel_7a` & `Pixel_8_Pro`) | *(mới)* | **2/2 PASS** mỗi AVD | `0` | **PASS** | XML lưu riêng trước lượt full |
| `.\gradlew.bat :app:connectedDebugAndroidTest` (cả 2 AVD song song) | 35 mỗi AVD | **39/39 PASS** mỗi AVD | `0` | **PASS** | `+4` test mới (`+2` `CartScreenAndNavigationComposeTest`, `+1` `RoomCartInstrumentedTest`, `+1` `FirebaseSdkEmulatorIntegrationTest`) |
| Kiểm tra E2E trực tiếp trên 2 AVD (11 kịch bản, 22 ảnh) | — | **11/11 PASS** mỗi AVD | `0` | **PASS** | Đã khôi phục seed `SEED_DEEP_EQUAL={"equal":true}` |
| Linux / macOS kernel verification | NOT RUN | **NOT RUN** | — | **NOT RUN** | Máy chạy Windows |
| E2E Firebase Auth & đăng nhập hợp nhất giỏ trên UI | NOT RUN | **NOT RUN** | — | **NOT RUN** | Thuộc task Auth sau (ngoài phạm vi 4.1) |
| Đặt hàng / Checkout COD / Lưu đơn Firebase | NOT RUN | **NOT RUN** | — | **NOT RUN** | Thuộc task Checkout sau (ngoài phạm vi 4.1) |

### 4.3. Lỗi trung gian đã gặp và cách xử lý minh bạch

1. **Biên dịch `CartScreen.kt`:** gọi hàm `@Composable resolveCartActionMessage` trong lambda `LazyColumn` -> tách ra gọi trước `LazyColumn`.
2. **7 JVM test fail ở lượt đầu (`CartViewModelTest`, `HomeViewModelTest`):** `shareIn(replay = 1, extraBufferCapacity = 0)` + `WhileSubscribed(0L)` gây treo/ngắt trên `TestCoroutineScheduler` -> chuyển `ObserveActiveGuestCartUseCase` sang `stateIn` và đồng bộ test với `runCurrent()`. Sau sửa đạt `92/92 PASS`.
3. **Race song song của AGP 9 Lint ở lần build đầu:** `:app:lintAnalyzeDebugUnitTest` chạy đồng thời `:app:hiltAggregateDepsRelease` gây `FileNotFoundException` tạm thời trên file sinh của Hilt -> ổn định hoàn toàn khi chạy lại lệnh Gradle gộp sau khi nguồn Hilt release được sinh (`exit=0`).
4. **2 lỗi Compose Lint (`LocalContextGetResourceValueCall`) & 7 cảnh báo `UnusedResources`:** đổi sang `LocalResources.current.getString(...)` trong `FoodDetailScreen.kt` và dọn 7 chuỗi không dùng trong `strings.xml` -> đưa Lint về đúng chuẩn **0 errors, 36 warnings**.
5. **1 failure trên `Pixel_7a` (38/39) ở lượt đầu `CartScreenAndNavigationComposeTest`:** trên màn hình 6.1", bàn phím IME đẩy `HeaderSection` lên ngoài viewport -> thêm `focusManager.clearFocus()` khi bấm thêm vào giỏ trong `FoodDetailScreen.kt` và `waitUntil` + `performScrollTo()` trong test; format lại và chạy lại trọn bộ đạt **39/39 PASS trên cả hai AVD**.
6. **Bộ nhớ ảo Windows (`800705af`) khi chạy đồng thời 2 AVD nặng cho phiên E2E:** chạy lần lượt từng AVD riêng biệt cho kịch bản E2E live (sau khi đã chạy thành công `connectedDebugAndroidTest` song song), dừng gọn QEMU và dọn sạch cổng/log sau hoàn tất.

---

## 5. Rủi ro còn lại và đánh giá sẵn sàng

### 5.1. Rủi ro & giới hạn còn lại

- **Trải nghiệm khi đang cuộn nhẹ màn Chi tiết món (`02_detail_added_snackbar.png` trên Pixel 8 Pro):** `HeaderSection` nằm trong `Column` có `verticalScroll`, nên khi người dùng cuộn xuống phần ô ghi chú để bấm thêm món, nút Back/Giỏ ở đỉnh sẽ trôi lên vùng thanh trạng thái theo hành vi layout hiện có (khi ở đỉnh trang như `10_tc28_jalapeno_asset.png` hoặc `11_tc28_https_recovered.png` thì hiển thị hoàn toàn bình thường). Có thể cân nhắc làm top bar cố định ở đợt hoàn thiện UI sau nếu cần.
- **Một vài nút placeholder trên `MyBottomBar` (Yêu thích, Đơn hàng, Hồ sơ) và nút `"Đặt hàng (sắp ra mắt)"` trên `CartScreen`:** được vô hiệu hóa có chủ đích kèm giải thích rõ theo đúng phạm vi Task 4.1.
- **Chưa kiểm thử trên Linux/macOS** và **chưa triển khai E2E Auth / Checkout COD / Security Rules production**.

### 5.2. Đánh giá hai mốc tách biệt

1. **Điều kiện chuyển sang Task tiếp theo (Auth / Checkout):** **ĐẠT (READY FOR CODEX REVIEW).**
   - Luồng giỏ hàng khách vãng lai đã nối hoàn chỉnh từ Detail -> Room -> Badge -> Cart -> Navigation, loại bỏ hoàn toàn TinyDB/ManagmentCart khỏi ứng dụng, bảo toàn 100% file bảo vệ, đạt 92/92 JVM, 39/39 instrumented trên cả hai AVD, 0 lỗi Lint, 22/22 ảnh kiểm tra trực quan đạt và 0 circular imports trên CodeGraph.
2. **Khả năng phát hành Production:** **CHƯA SẴN SÀNG (NOT READY FOR PRODUCTION).**
   - Chưa có Firebase Authentication E2E, chưa có luồng đặt hàng/Checkout COD, chưa có quản lý địa chỉ/đơn hàng, chưa deploy Security Rules production, chưa ký release keystore chính thức và chưa kiểm thử thực địa trên thiết bị vật lý.
