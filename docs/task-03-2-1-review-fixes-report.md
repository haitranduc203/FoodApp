# Báo cáo Task 3.2.1 — Sửa lỗi toàn vẹn dữ liệu Android và kiểm tra quyền sở hữu Firebase Emulator

- **Dự án:** `UILoveFoodApp` (`C:\BACKUP\IdeaProjects\UILoveFoodApp`)
- **Ngày hoàn thành:** `2026-12-14`
- **Git HEAD:** `0fc547ff8dbd4750ad060224cbd7d36773a8521c` *(giữ nguyên working tree, không tự commit, push hay deploy)*
- **Phạm vi thực hiện:** Xử lý đầy đủ 4 phát hiện sau independent code review Task 3.2 (`P2-01`, `P3-01`, `P3-02`, `P3-03`), bổ sung automated regression tests (JVM, Compose UI, Firebase Android SDK thật và Node harness), format toàn bộ phần code thuộc Task 3.2.1, chạy lại toàn bộ kiểm thử sau format trên Firebase RTDB Emulator thật và 2 AVD (`Pixel_7a` API 35, `Pixel_8_Pro` API 36), kèm 12 ảnh minh chứng đã kiểm tra trực quan. Chưa triển khai Task 4.

---

## 1. Bảng tổng hợp kết quả 4 phát hiện (`P2-01`, `P3-01`, `P3-02`, `P3-03`)

| Mã | Mức độ | Trạng thái | Nguyên nhân gốc | File / Hàm / Dòng sau format | Giải pháp đã triển khai | Tái hiện trước → Sau khi sửa | Test tương ứng |
|---|---|---|---|---|---|---|---|
| **P2-01** | High (P2) | **PASS** | `FoodRepositoryImpl` gọi trực tiếp `DataSnapshot.getValue(FoodDto::class.java)` / `StoreSettingsDto::class.java`, để Firebase `CustomClassMapper` âm thầm cắt phần lẻ `Double` sang `Long`/`Int` (`81234.75 -> 81234L`, `15000.75 -> 15000L`) trước khi `FoodMenuMapper` kịp kiểm tra. | `StrictSnapshotValueParser.kt` (`L35–L253`: `parseExactLong` `L50`, `parseExactInt` `L92`, `parseOptionalExactInt` `L100`, `parseOptionalFiniteDouble` `L106`, `parseCategoryDto` `L160`, `parseFoodDto` `L173`, `parseStoreSettingsDto` `L223`); `FoodRepositoryImpl.kt` (`parseCategoriesSnapshot` `L171`, `parseFoodsSnapshot` `L216`, `parseStoreSettingsSnapshot` `L261`); `FoodDetailViewModel.kt` (`currentOrderableFood` `L178`); `FoodDetailScreen.kt` (`onAddToCartClick` `L77`) | Kiểm tra trực tiếp giá trị gốc từ `DataSnapshot.value` bằng helper thuần `StrictSnapshotValueParser` **trước** khi tạo DTO: kiểm tra đúng kiểu JVM, hữu hạn, nguyên chính xác, phạm vi đích (`Long`/`Int`), giữ nguyên độ chính xác 64-bit cho `Long` (không qua `Double`), từ chối số lẻ/chuỗi/Boolean/null/tràn biên, phân biệt optional thiếu (`Absent`) vs `0` vs sai kiểu (`Invalid`), bảo toàn giá trị `0`/`false` hợp lệ. Bỏ qua riêng món hỏng, trả `Error` nếu tất cả sai; `FoodDetailRoute` đọc `viewModel.currentOrderableFood()` trực tiếp từ live `StateFlow` để chặn thêm bằng giá cũ/giá bị cắt. | **Trước:** `CustomClassMapper` cắt `81234.75 -> 81234L`, `15000.75 -> 15000L`; trên AVD hiển thị `81.234 ₫` và ghi `unitPriceVnd=81234` vào `CartList_v2`. **Sau:** Cả 2 AVD chuyển tức thời sang `"Món ăn hiện không còn phục vụ hoặc đã bị ẩn."`, ẩn footer, `CartList_v2` không thêm/tăng SL; khôi phục `89000` tự phục hồi trên cùng listener và thêm giỏ lưu đúng `unitPriceVnd=89000`. | `StrictSnapshotValueParserTest` (5 JVM tests); `FoodRepositoryImplTest.p201_*`; `FoodDetailViewModelTest.p201_*`; `FirebaseSdkEmulatorIntegrationTest.p201_*` (2 AVD); Live AVD Scenario 1 (2 AVD) |
| **P3-01** | Medium (P3) | **PASS** | Trong `parseCategoriesSnapshot` và `parseFoodsSnapshot`, khi node RTDB tồn tại nhưng là scalar (`"invalid schema"`, số, Boolean), `snapshot.exists() == true` còn `snapshot.children` rỗng nên nhánh `if (entries.isEmpty()) return DataStreamState.Success(emptyList())` trả nhầm `Success([])`, làm UI hiển thị trạng thái rỗng (`"Hiện chưa có món nổi bật"`). | `FoodRepositoryImpl.kt` (`parseCategoriesSnapshot` `L171–L214`, `parseFoodsSnapshot` `L216–L259`) | Phân biệt rõ `!snapshot.exists() || snapshot.value == null` → `Success(emptyList())` với node tồn tại (`snapshot.value != null`): nếu `rawRoot !is Map<*, *> && rawRoot !is List<*>` (hoặc node không rỗng nhưng không có child hợp lệ) → trả `DataStreamState.Error(SchemaMappingException(...))`. Không giả định RTDB lưu được object rỗng `{}` khác `null`. | **Trước:** `Foods = "invalid schema"` và `Category = 12345L` trả `Success(data=[])` → Home hiện `"Hiện chưa có món nổi bật"`. **Sau:** Cả 2 AVD hiển thị `"Không thể tải danh sách món ăn"` / `"Không thể tải danh mục món ăn"` kèm nút `"Thử lại"`, không lộ stack trace, tự phục hồi khi sửa dữ liệu trên cùng listener. | `FoodRepositoryImplTest.p301_*`; `FirebaseSdkEmulatorIntegrationTest.p301AndP302_*` (2 AVD); Live AVD Scenario 2 (2 AVD) |
| **P3-02** | Medium (P3) | **PASS** | `HomeViewModel.storeSettings: StateFlow<StoreSettings?>` và `FoodDetailUiState.Success.storeSettings: StoreSettings?` gộp cả `Loading`, `Empty` và `Error` thành `null`. Khi `StoreSettings` chuyển từ `isAcceptingOrders=false` sang lỗi (`shippingFeeVnd="oops"`), banner Home và cảnh báo tạm ngừng ở Detail biến mất, không có nút thử lại độc lập. | `StoreSettingsUiState.kt` (`L11–L52`); `FoodRepository.kt` (`lastKnownStoreSettings` `L14–L15`); `FoodRepositoryImpl.kt` (`lastKnownStoreSettingsRef` `L62–L65`, `L265`, `L284`); `StateComponents.kt` (`StoreSettingsLoadingBanner` `L87`, `StoreSettingsErrorBanner` `L111`); `HomeViewModel.kt` (`storeSettingsState` `L25`, `retryStoreSettings` `L102`); `TopBar.kt` (`L42`, `L98`); `HomeScreen.kt`; `FoodDetailViewModel.kt` (`storeSettingsState` `L56`, `retryStoreSettings` `L194`); `FoodDetailScreen.kt` (`L219`); `DescriptionSection.kt` (`L19`, `L39`); `strings.xml` | Tạo `sealed interface StoreSettingsUiState` tách rõ 4 trạng thái `Loading`, `Success`, `Empty`, `Error(messageResId, lastKnownAcceptingOrders)` cùng mapper `toStoreSettingsUiState()` lưu `lastKnownAcceptingOrders` qua `runningFold` và `FoodRepository.lastKnownStoreSettings`. Khi lỗi: giữ nguyên thực đơn/món/số lượng/back stack, hiển thị `"Không thể tải cấu hình cửa hàng"` + nút `"Thử lại"` độc lập (chỉ gọi `retryStoreSettings()`), ẩn phí/ưu đãi freeship chưa xác minh, không suy diễn quán đang nhận đơn, và hiển thị cảnh báo cam `"Trạng thái trước đó: Quán tạm ngừng nhận đơn (có thể đã cũ)"` nếu trạng thái tốt gần nhất là `false`. | **Trước:** `isAcceptingOrders=false` → lỗi khiến `homeAfter=null`, `detailAfter=null`, mất cảnh báo tạm ngừng và không có nút retry. **Sau:** Home & Detail giữ nguyên menu/món/SL `3`, hiện cảnh báo trạng thái tạm ngừng trước đó (có thể đã cũ) + lỗi tiếng Việt + nút `"Thử lại"` độc lập; không tự retry khi recompose; không nhân đôi listener; chuyển mượt `false → lỗi → false → true`. | `FoodRepositoryImplTest.p302_*`; `HomeViewModelTest.p302_*`; `FoodDetailViewModelTest.p302_*`; `ReviewFixesComposeTest.p302_*` (2 tests x 2 AVD); `FirebaseSdkEmulatorIntegrationTest.p301AndP302_*` (2 AVD); Live AVD Scenario 3 (2 AVD) |
| **P3-03** | Medium (P3) | **PASS** | `harness-lifecycle.mjs` đặt mặc định `assertStillOwned({ verifyHub = false })`, nên 6/8 điểm gọi trong `verify-review-findings.mjs` chỉ kiểm tra tiến trình Firebase CLI còn sống (`0` lần gọi Hub), bỏ qua trường hợp DB PID đổi, mất quan hệ tiến trình hoặc Hub rớt giữa phiên. | `scripts/firebase/harness-lifecycle.mjs` (`queryHubOwnership` `L112`, `assertStillOwned` `L409`, `getVerifiedWriteEndpoint` `L457`, `guardedDbRequest` `L468`); `scripts/firebase/verify-review-findings.mjs` (`runVerificationHarness` `L138`, `runGuardedChild` `L160`, `runGuardedNodeTests` `L165`, mọi điểm gọi `guardedDbRequest` `L184–L484`); `scripts/firebase/tests/harness-isolation.test.mjs` (`P3-03-01..P3-03-04`) | Bỏ bypass `verifyHub = false`: `assertStillOwned()` **luôn** xác minh lại CLI còn sống + Hub phản hồi HTTP 200 + khớp `hubPort` + còn entry `database` + khớp `dbPort` + khớp `verifiedDbPid` ban đầu + xác minh cây tiến trình OS (`checkPidDescendantImpl`). Tập trung guard vào `guardedDbRequest()` (trước mọi `PUT`/`PATCH`/`POST`/`DELETE`, gồm `PUT /` và `PUT /.settings/rules`) và `getVerifiedWriteEndpoint()` (trước mọi handoff tới subprocess có quyền ghi). Export `runVerificationHarness()` để regression test đi xuyên đường ghi thực tế. | **Trước:** CLI sống, đổi `dbPid 999991->888888` & `pidOwned=false`, `assertStillOwned()` mặc định trả thành công với `hubCallsDelta=0`. **Sau:** `assertStillOwned()` mặc định gọi Hub và ném `HARNESS_OWNERSHIP_ERROR`; khi chạy qua đường ghi thực tế của `runVerificationHarness` và mất sở hữu sau startup (`PID đổi`, `ancestry=false`, `Hub đóng`, `mất database`), chặn với **0 request ghi** (`PUT / = 0`, `PUT /.settings/rules = 0`), **0 child spawn**, thoát khác `0` và dọn sạch temp dir. | `harness-isolation.test.mjs` (`A1-01..A1-06` + `P3-03-01..P3-03-04`: 7/7 PASS); `verify-review-findings.mjs` thực tế (8/8 PASS) |

### Chính sách số thực biểu diễn chính xác giá trị nguyên (P2-01)

Được định nghĩa và kiểm chứng tại `StrictSnapshotValueParser.kt` (`L35–L104`):
1. **Kiểu nguyên JVM (`Byte`, `Short`, `Int`, `Long`, `BigInteger`):** đọc trực tiếp nguyên vẹn **không bao giờ đi qua `Double`**, bảo toàn 100% độ chính xác 64-bit cho `Long` (`Long.MAX_VALUE`, `Long.MAX_VALUE - 1`, `createdAt`/`updatedAt`). Với đích `Int`, kiểm tra `exactLong in Int.MIN_VALUE..Int.MAX_VALUE` trước khi chuyển (không cắt bit hay clamp).
2. **Kiểu số thực (`Double`, `Float`, `BigDecimal`) trên các trường nguyên** (`priceVnd`, `shippingFeeVnd`, `freeShippingThresholdVnd`, `minimumOrderVnd`, `preparationTimeMinutes`, `calories`, `estimatedPreparationMinutes`, `createdAt`, `updatedAt`):
   - **Chỉ chấp nhận** khi hữu hạn (`isFinite()`), có phần lẻ đúng bằng `0` (`floor(v) == v` hoặc `BigDecimal.toBigIntegerExact()`), **và** nằm trong miền số nguyên chính xác từng đơn vị của IEEE-754 (`|Double| <= 2^53 - 1 = 9_007_199_254_740_991`, `|Float| <= 2^24 - 1 = 16_777_215`) cùng phạm vi kiểu đích (`Long`/`Int`). Chuẩn hóa `-0.0` thành `0L`.
   - **Từ chối tuyệt đối** mọi số có phần lẻ (`81234.75`, `15000.5`, `0.0001`), `NaN`/`±Infinity`, số thực vượt biên độ chính xác (`9_007_199_254_740_992.0`, `Long.MAX_VALUE.toDouble()`, `1e20`, `16_777_216f`), chuỗi số (`"89000"`), Boolean (`true`/`false`), `null` (với trường bắt buộc), `List`, `Map`.
3. **Trường tùy chọn (`rating: Double?`, `calories: Int?`):** dùng `OptionalFieldResult` (`Absent` / `Present` / `Invalid`) để phân biệt trường thiếu (`Absent` → `null` hợp lệ) với giá trị `0` / `0.0` hợp lệ (`Present(0)` / `Present(0.0)`) và giá trị sai kiểu/có phần lẻ (`calories = 320.5`, `rating = "4.5"`, `rating = NaN` → `Invalid` → loại bỏ toàn bộ bản ghi món thay vì im lặng coi như thiếu).

---

## 2. Git HEAD, phạm vi thay đổi, phân biệt logic/format & phân tích CodeGraph

### 2.1. Git HEAD và mốc so sánh

- **Git HEAD:** `0fc547ff8dbd4750ad060224cbd7d36773a8521c` (không tạo commit/push mới, không dùng `git reset`/`clean`/`restore`).
- **Thay đổi có sẵn trước Task 3.2.1:** `32` file tracked đang sửa/xóa (`10 M`, `22 D`) và `116` file untracked từ các Task 1, 2, 2.1, 3.1, 3.1.1, 3.1.2, 3.2 (đã chụp bản sao mốc so sánh của toàn bộ `app/src/` và `scripts/firebase/` vào thư mục scratch trước khi sửa để đối chiếu chính xác bằng SHA-256).
- **Bảo toàn nguyên vẹn ngoài phạm vi:** Không sửa `build.gradle.kts`, `app/build.gradle.kts`, `gradle/libs.versions.toml`, `google-services.json`, `database.rules.json`, `firebase.json`, `docs/seed/firebase-seed.json`, `app/src/main/assets/*`, `TinyDB.java`, `ManagmentCart.kt`, các báo cáo lịch sử (`docs/task-03-2-android-firebase-integration-report.md`, v.v.) và bản sao lưu production `C:\BACKUP\FoodAppFirebaseBackups\foodapp-rtdb-backup-20261214-091357.json` (SHA-256 trước và sau không đổi: `9FDB17A6829332D2BF9F345E12796A40DAEB1076712299C2EE4E4B8C44864804`).

### 2.2. Khảo sát CodeGraph trước khi sửa và đồng bộ sau khi sửa

Tuân thủ `AGENTS.md`, đã chạy CodeGraph với đường dẫn tuyệt đối `C:\BACKUP\IdeaProjects\UILoveFoodApp` trước khi đọc/sửa source:
- **Lệnh khảo sát trước sửa:**
  - `codegraph status` → `83 files, 1,611 nodes, 3,204 edges, [OK] Index is up to date`.
  - `codegraph explore -p "C:\BACKUP\IdeaProjects\UILoveFoodApp"` trên 4 nhóm:
    1. `FoodRepositoryImpl parseFoodsSnapshot parseCategoriesSnapshot parseStoreSettingsSnapshot FoodDto StoreSettingsDto FoodMenuMapper ManagmentCart` → xác định rõ 1 caller nội bộ mỗi hàm `parse*`, callers của `FoodRepositoryImpl` (`RepositoryModule`, `FoodRepositoryImplTest`, `FirebaseSdkEmulatorIntegrationTest`).
    2. `HomeViewModel FoodDetailViewModel retryStoreSettings HomeScreen TopBar DetailScreen` → xác định đầy đủ blast radius của `storeSettings`, `FoodDetailUiState.Success` và `retryStoreSettings()` trên `HomeScreen`, `TopBar`, `FoodDetailScreen`, `DescriptionSection`, `HomeViewModelTest`, `FoodDetailViewModelTest`, `ReviewFixesComposeTest`.
    3. `ItemListViewModel ItemListScreen FoodDetailRoute AppNavHost` → xác nhận `ItemListViewModel` không phụ thuộc `storeSettings`, `AppNavHost` giữ nguyên route `detail/{foodId}`.
    4. `harness-lifecycle assertStillOwned verify-review-findings harness-isolation` → xác định `assertStillOwned` chỉ được gọi từ `verify-review-findings.mjs` và `harness-isolation.test.mjs`, đảm bảo thay đổi chữ ký và thêm `guardedDbRequest` / `getVerifiedWriteEndpoint` đồng bộ 100% caller.
- **Xác minh sau khi sửa & format:** `codegraph sync "C:\BACKUP\IdeaProjects\UILoveFoodApp"` (`exit=0`) và `codegraph cycles "C:\BACKUP\IdeaProjects\UILoveFoodApp"` (`exit=0`, **`[OK] No circular imports found`**).

### 2.3. Danh sách đầy đủ file mới / sửa / xóa trong Task 3.2.1 (phân biệt logic & format)

*(Đối chiếu SHA-256 trực tiếp với mốc Task 3.2; gồm cả file untracked trong Git. Tổng `22` file source/test + `12` ảnh chụp + `1` báo cáo này; `0` file bị xóa.)*

| Loại | Đường dẫn file | Phân loại thay đổi | Mô tả thay đổi chính |
|---|---|---|---|
| **Mới** | `app/src/main/java/com/example/foodapp/data/mapper/StrictSnapshotValueParser.kt` | Logic + Format (`ktfmt`) | Helper thuần kiểm tra kiểu/số nguyên chính xác/optional trên `DataSnapshot.value` gốc (P2-01). |
| **Mới** | `app/src/main/java/com/example/foodapp/core/ui/StoreSettingsUiState.kt` | Logic + Format (`ktfmt`) | Sealed state 4 nhánh `Loading`/`Success`/`Empty`/`Error(lastKnownAcceptingOrders)` + `toStoreSettingsUiState()` (P3-02). |
| **Mới** | `app/src/test/java/com/example/foodapp/data/mapper/StrictSnapshotValueParserTest.kt` | Test + Format (`ktfmt`) | 5 JVM unit tests bao phủ toàn bộ biên kiểu số, `81234.75`, `Long.MAX_VALUE`, IEEE-754 `2^53-1`, chuỗi, Boolean, null, optional `0` vs thiếu vs sai kiểu (P2-01). |
| **Sửa** | `app/src/main/java/com/example/foodapp/domain/repository/FoodRepository.kt` | Logic + Format (`ktfmt`) | Thêm thuộc tính đọc `lastKnownStoreSettings: StoreSettings?` có getter mặc định `null` (P3-02). |
| **Sửa** | `app/src/main/java/com/example/foodapp/data/repository/FoodRepositoryImpl.kt` | Logic + Format (`ktfmt`) | Đọc raw `snapshot.value`/`child.value` qua `StrictSnapshotValueParser`, chặn scalar node tại `/Category` & `/Foods` thành `SchemaMappingException`, lưu `lastKnownStoreSettingsRef` (P2-01, P3-01, P3-02). |
| **Sửa** | `app/src/main/java/com/example/foodapp/core/ui/components/StateComponents.kt` | Logic + Format (`ktfmt` cả file) | Thêm `StoreSettingsLoadingBanner` & `StoreSettingsErrorBanner` (P3-02); `ktfmt` chuẩn hóa lại định dạng phần sẵn có từ Task 2 trong cùng file. |
| **Sửa** | `app/src/main/java/com/example/foodapp/feature/home/HomeViewModel.kt` | Logic + Format (`ktfmt`) | Đổi `storeSettings` → `storeSettingsState: StateFlow<StoreSettingsUiState>`, thêm `retryStoreSettings()` độc lập, tách khỏi `retryCategories`/`retryFeaturedFoods` (P3-02). |
| **Sửa** | `app/src/main/java/com/example/foodapp/feature/home/TopBar.kt` | Logic + Format (`ktfmt`) | Hiển thị đủ 4 trạng thái `StoreSettingsUiState` và nút `Thử lại` độc lập (P3-02). |
| **Sửa** | `app/src/main/java/com/example/foodapp/feature/home/HomeScreen.kt` | Logic + Format (`ktfmt`) | Nối `storeSettingsState` và `onRetryStoreSettings = viewModel::retryStoreSettings` vào `TopBar` (P3-02). |
| **Sửa** | `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt` | Logic + Format (`ktfmt`) | Tách `storeSettingsState` khỏi `FoodDetailUiState.Success`, thêm `retryStoreSettings()` độc lập và `currentOrderableFood()` chống race khi giá chuyển sai (P2-01, P3-02). |
| **Sửa** | `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailScreen.kt` | Logic + Format (`ktfmt`) | Nối `storeSettingsState` + `onRetryStoreSettings`, hiển thị `StoreSettingsErrorBanner` / `StoreSettingsLoadingBanner`, dùng `viewModel.currentOrderableFood()` khi thêm giỏ (P2-01, P3-02). |
| **Sửa** | `app/src/main/java/com/example/foodapp/feature/fooddetail/DescriptionSection.kt` | Logic + Format (`ktfmt`) | Chỉ hiển thị ưu đãi miễn phí giao hàng khi `StoreSettingsUiState.Success` có ngưỡng xác minh; ẩn hoàn toàn khi `Loading`/`Error` (P3-02). |
| **Sửa** | `app/src/main/res/values/strings.xml` | Resource (XML 4 spaces) | Thêm 3 chuỗi tiếng Việt: `error_load_store_settings`, `store_settings_loading`, `store_settings_stale_paused_notice` (P3-02). |
| **Sửa** | `app/src/test/java/com/example/foodapp/testutil/FakeFoodRepository.kt` | Test + Format (`ktfmt`) | Cập nhật `lastKnownStoreSettings` khi `emitStoreSettings(Success)` (P3-02). |
| **Sửa** | `app/src/test/java/com/example/foodapp/data/repository/FoodRepositoryImplTest.kt` | Test + Format (`ktfmt`) | Chuyển mock snapshot sang raw map thực tế + bổ sung 3 nhóm regression tests `p201_*`, `p301_*`, `p302_*` (5 → 8 tests). |
| **Sửa** | `app/src/test/java/com/example/foodapp/feature/home/HomeViewModelTest.kt` | Test + Format (`ktfmt`) | Cập nhật theo `storeSettingsState` + bổ sung `p302_*` (`false -> error -> false -> true`, retry độc lập) (3 → 4 tests). |
| **Sửa** | `app/src/test/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModelTest.kt` | Test + Format (`ktfmt`) | Bổ sung `p201_*` (giá sai chặn thêm giỏ & tự phục hồi) và `p302_*` (giữ món/SL `3`, retry riêng StoreSettings, mở mới sau lỗi vẫn giữ trạng thái tạm ngừng) (4 → 6 tests). |
| **Sửa** | `app/src/androidTest/java/com/example/foodapp/feature/ReviewFixesComposeTest.kt` | Instrumented Test + Format (`ktfmt`) | Bổ sung 2 Compose tests `p302_homeRoute_*` & `p302_foodDetailRoute_*` (4 → 6 tests). |
| **Sửa** | `app/src/androidTest/java/com/example/foodapp/data/FirebaseSdkEmulatorIntegrationTest.kt` | Instrumented Test + Format (`ktfmt`) | Bổ sung 2 bài tích hợp **Firebase Android SDK thật + RTDB Emulator thật** trên namespace test cô lập theo từng lượt (`p201_*`, `p301AndP302_*`) (3 → 5 tests). |
| **Sửa** | `scripts/firebase/harness-lifecycle.mjs` | Logic + Format (`Prettier`) | Bắt buộc re-check Hub/port/initial DB PID/ancestry trong `assertStillOwned()`, thêm `getVerifiedWriteEndpoint()` & `guardedDbRequest()` (P3-03). |
| **Sửa** | `scripts/firebase/verify-review-findings.mjs` | Logic + Format (`Prettier`) | Export `runVerificationHarness()`, định tuyến 100% thao tác ghi trực tiếp qua `emulator.guardedDbRequest()` và 100% handoff subprocess qua `runGuardedChild`/`runGuardedNodeTests` (P3-03). |
| **Sửa** | `scripts/firebase/tests/harness-isolation.test.mjs` | Test + Format (`Prettier`) | Bổ sung 4 test `P3-03-01..P3-03-04` mô phỏng mất sở hữu sau startup chạy qua đường ghi thực tế của `runVerificationHarness` (3 → 7 tests). |
| **Mới** | `docs/asset-review/task-03-2-1/01-*.png` .. `12-*.png` (12 file) | Bằng chứng hình ảnh | 12 ảnh chụp bằng `android screen capture` trên `Pixel_7a` và `Pixel_8_Pro` (đã mở xem kiểm tra trực quan 12/12). |
| **Mới** | `docs/task-03-2-1-review-fixes-report.md` | Tài liệu báo cáo | Báo cáo bàn giao này. |

---

## 3. Bằng chứng kỹ thuật chi tiết theo từng vấn đề

### 3.1. P2-01 — Giá gốc → Mapping → UI → `CartList_v2` (Trước và Sau)

| Giai đoạn | Giá trị gốc trong RTDB (`Foods/food_001/priceVnd`) | Kết quả mapping (`FoodRepositoryImpl`) | Hiển thị UI (`Pixel_7a` & `Pixel_8_Pro`) | Nội dung `CartList_v2` (`SharedPreferences`) |
|---|---|---|---|---|
| **Trước khi sửa (tái hiện JVM + báo cáo review)** | `81234.75` (`java.lang.Double`) | `CustomClassMapper` cắt thành `FoodDto.priceVnd = 81234L` (`StoreSettingsDto.shippingFeeVnd = 15000L` từ `15000.75`) | Hiển thị `81.234 ₫` và cho bấm `"Thêm vào giỏ"` | Ghi `unitPriceVnd = 81234` |
| **Sau sửa — Trước mutation (Live 2 AVD)** | `89000` (`Long`) | `Food(id="food_001", priceVnd=89000L)` | `Pizza phô mai Margherita`, `89.000 ₫`, `"Thêm vào giỏ"` | `null` (chưa thêm; trong `FirebaseSdkEmulatorIntegrationTest` có sẵn `food_002` và được giữ nguyên) |
| **Sau sửa — Đặt `81234.75` (Live 2 AVD + SDK thật)** | `81234.75` (`Double`, xác nhận `rawPriceSnap.value == 81234.75`) | `StrictSnapshotValueParser.parseExactLong(81234.75) == null` → bỏ qua `food_001`, giữ 63 món còn lại | **Cả 2 AVD:** `["Món ăn hiện không còn phục vụ hoặc đã bị ẩn.", "Quay lại"]`; **0** chuỗi `81.234`; footer bị ẩn | **Không đổi** (`null` trên live AVD; giữ nguyên đúng `[food_002]` trên `FirebaseSdkEmulatorIntegrationTest` — 0 dòng mới, 0 tăng SL) |
| **Sau sửa — Khôi phục `89000` + Thêm giỏ (Live 2 AVD + SDK thật)** | `89000` (`Long`) | Tự phục hồi `Food(id="food_001", priceVnd=89000L)` trên cùng listener (`registeredListeners = 1`) | Tự trở lại `89.000 ₫`, `"Thêm vào giỏ"` | `[{"foodId":"food_001","foodName":"Pizza phô mai Margherita","imagePath":"file:///android_asset/food/margherita.jpg","unitPriceVnd":89000,"quantity":1}]` |

### 3.2. P3-01 — Bảng phân biệt Empty / Error cho `Category` và `Foods`

| Dữ liệu thực tế trong RTDB | Kết quả `FoodRepositoryImpl` (Trước) | Kết quả `FoodRepositoryImpl` (Sau) | Trạng thái UI trên Home (`Pixel_7a` & `Pixel_8_Pro`) |
|---|---|---|---|
| Node không tồn tại (`DELETE` → `exists=false, value=null`) | `Success(emptyList())` | `Success(emptyList())` | `UiState.Empty` (`"Hiện chưa có món nổi bật"` / `"Chưa có danh mục món ăn"`) |
| `Foods = "invalid schema"` (hoặc `12345L`, `42.5`, `true`, `false`) | `Success(emptyList())` *(sai — hiện Empty)* | `Error(SchemaMappingException)` | `"Không thể tải danh sách món ăn"` + `"Thử lại"` (không hiện Empty, không lộ stack trace) |
| `Category = "invalid schema"` (hoặc `12345L`, `true`) | `Success(emptyList())` *(sai — hiện Empty)* | `Error(SchemaMappingException)` | `"Không thể tải danh mục món ăn"` + `"Thử lại"` |
| Có child hợp lệ lẫn child sai (`food_001` sai giá `81234.75`, `food_002` tốt) | Bỏ qua child throw, nhưng lọt `81234.75` | Chỉ giữ `food_002`, bỏ qua `food_001` | Hiển thị các món hợp lệ bình thường |
| Tất cả child sai | `Error(SchemaMappingException)` | `Error(SchemaMappingException)` | UI Error + `"Thử lại"` |
| Sửa dữ liệu hợp lệ lại trên cùng listener | Tự phục hồi | Tự phục hồi (`registeredListeners = 1`) | Tự trở lại `UiState.Success` với đủ 9 danh mục & 12 món nổi bật |

### 3.3. P3-02 — Trạng thái `StoreSettings`, số lần Retry & số lượng Listener

| Bước chuyển trạng thái (`false → lỗi → retry → false → true`) | `HomeViewModel.storeSettingsState` | `FoodDetailViewModel.storeSettingsState` | Thực đơn / Món / Số lượng | Số lần Retry & Listener |
|---|---|---|---|---|
| 1. Khởi tạo (`Loading`) | `StoreSettingsUiState.Loading` (`"Đang tải thông tin cửa hàng…"`) | `StoreSettingsUiState.Loading` | Độc lập | `settingsListeners = 1` |
| 2. `isAcceptingOrders = false` | `Success(paused)` → `"Quán tạm ngừng nhận đơn"` | `Success(paused)` → `"Cửa hàng đang tạm ngừng nhận đơn mới."` | Menu OK; Detail `food_001`, SL `3` | `settingsListeners = 1` |
| 3. `shippingFeeVnd = "oops"` | `Error(error_load_store_settings, lastKnownAcceptingOrders=false)` → cảnh báo cam `"(có thể đã cũ)"` + `"Không thể tải cấu hình cửa hàng"` + `"Thử lại"`, ẩn phí giao | `Error(error_load_store_settings, lastKnownAcceptingOrders=false)` → cảnh báo cam + lỗi + `"Thử lại"`, ẩn dòng ưu đãi freeship | Menu OK; Detail giữ `food_001`, SL `3`, `"Thêm vào giỏ"` | `storeSettingsRetries = 0` sau nhiều lần recompose (không tự retry) |
| 4. Nhấn `"Thử lại"` riêng của `StoreSettings` | Chỉ gọi `retryStoreSettings()` | Chỉ gọi `retryStoreSettings()` | **Không** reload `Foods`/`Category`, **không** reset món/SL `3`/back stack | `storeSettingsRetries=1`, `categoriesRetries=0`, `foodsRetries=0`; `FoodRepositoryImpl` tháo listener cũ trước khi gắn mới (**active <= 1**) |
| 5. Khôi phục `shippingFeeVnd = 15000` (giữ `false`) | `Success(paused)` → `"Quán tạm ngừng nhận đơn"` | `Success(paused)` → `"Cửa hàng đang tạm ngừng nhận đơn mới."` | Giữ nguyên SL `3` | Active listener = `1` |
| 6. Mở lại `isAcceptingOrders = true` | `Success(open)` → `"Đang nhận đơn • 08:00 - 22:00"` & `"Phí giao 15.000 ₫ • Miễn phí từ 150.000 ₫"` | `Success(open)` → ẩn cảnh báo tạm ngừng, hiện `"Miễn phí giao hàng cho đơn từ 150.000 ₫"` | Giữ nguyên SL `3`, `267.000 ₫` | Active listener = `1` |
| *(Bổ sung — Lỗi kết nối `onCancelled`)* | `Error` | `Error` | Độc lập | `onCancelled` gỡ đúng instance listener (active = 0); `retryStoreSettings()` gắn listener mới (active = 1, tổng tháo = tổng gắn khi đóng) |

### 3.4. P3-03 — Log xác minh PID & số request ghi sau khi mất quyền sở hữu

- **Bằng chứng trước khi sửa (`repro-p3-03.mjs`):**
  ```text
  BEFORE_P3_03_DEFAULT: assertStillOwned() SUCCEEDED even though dbPid changed 999991->888888 & pidOwned=false! hubCallsDelta=0
  BEFORE_P3_03_VERIFY_HUB: threw HARNESS_OWNERSHIP_ERROR: Owned Firebase Emulator lost Hub/PID ownership on port 52776 (expected dbPid=999991, reason=RTDB PID 888888 on port 52776 is NOT owned by harness process 55599).
  ```
- **Bằng chứng sau khi sửa (chạy xuyên đường ghi thực tế của `runVerificationHarness` trong `harness-isolation.test.mjs`):**
  - `P3-03-01`: `assertStillOwned()` mặc định không tham số luôn gửi `GET /emulators` tới Hub (`hubRequests.length` tăng sau mỗi lần gọi) và ném `HARNESS_OWNERSHIP_ERROR` khi đổi PID `999991 → 888888` hoặc khi giữ nguyên số PID nhưng `checkPidDescendantImpl` trả `false`.
  - `P3-03-02`: Sau khi startup & `DEV-01` thành công, giữ CLI sống và đổi `database.pid` sang `777777` ngay trước `PUT /` fixture ở `REVIEW-01` → `guardedDbRequest` chặn ngay bằng `HARNESS_OWNERSHIP_ERROR`, **`writesAfterOwnershipLoss = 0`** (`PUT / = 0`), `childSpawnsAfterLoss = 0`, `devData === null`, `tmpDir` bị xóa sạch.
  - `P3-03-03`: Sau khi startup thành công, giữ CLI sống & giữ nguyên PID số nhưng `checkPidDescendantImpl` đổi sang `false` ngay trước `PUT /.settings/rules` ở `REVIEW-03` → `guardedDbRequest` chặn ngay bằng `HARNESS_OWNERSHIP_ERROR`, **`writesAfterLoss = 0`** (`PUT /.settings/rules = 0`), target Rules nguyên vẹn, `tmpDir` bị xóa sạch.
  - `P3-03-04`: Sau khi startup thành công, giữ CLI sống rồi lần lượt đóng Hub (`hub_closed`) và bỏ entry `database` khỏi Hub JSON (`missing_database`) ngay trước handoff `DEV-01` → `getVerifiedWriteEndpoint` chặn bằng `HARNESS_OWNERSHIP_ERROR`, **`childSpawnCount = 0`**, **`writes = 0`**, `tmpDir` bị xóa sạch.
- **Chạy thực tế `node scripts/firebase/verify-review-findings.mjs` (song song Emulator ứng dụng cổng `9000`):**
  ```text
  === INDEPENDENT VERIFICATION HARNESS RESULTS (OWNED EMULATOR dbPort=59175, hubPort=59176, dbPid=25908) ===
  TOTAL: 8 | PASS: 8 | FAIL: 0   (devRequests PUT=0, PATCH=0, POST=0, DELETE=0, rulesWrites=0)
  ```

---

## 4. Môi trường, Android CLI, Android Skills, Format, Kiểm thử sau Format & Đối chiếu Baseline

### 4.1. Công cụ, thiết bị và Android Skills đã sử dụng

| Công cụ / Thiết bị | Phiên bản / Thông tin thực tế |
|---|---|
| OS / Shell | Windows 11, Windows PowerShell 5.1 |
| JDK (`JAVA_HOME`) | JetBrains OpenJDK `25.0.3` (`C:\Program Files\Android\Android Studio\jbr`) |
| Android CLI (`android`) | `1.1.17123800` (launcher `1.0.16625370`, SDK `C:\Users\hai.tran3\AppData\Local\Android\Sdk`) |
| Node.js / npm / Firebase CLI | `v24.22.2` / `11.19.1` / `15.39.0` (RTDB Emulator `v4.11.2`) |
| Formatter đã dùng (sẵn có trên máy, không đổi build plugin) | `ktfmt 0.54` (`--kotlinlang-style`, 4 spaces) tại `C:\Users\hai.tran3\AppData\Local\Temp\momentbox-ktfmt-0.54.jar`; `Prettier 3.6.2` (`--print-width 110 --trailing-comma es5`) tại `C:\Users\hai.tran3\AppData\Local\Programs\Antigravity IDE\resources\app\node_modules\prettier\bin\prettier.cjs` *(không sửa file `.java` nên không cần chạy `google-java-format`)* |
| AVD đã chạy thật | `Pixel_7a` (API 35, `emulator-5554`), `Pixel_8_Pro` (API 36, `emulator-5556`) |

| Android Skill | Đường dẫn `SKILL.md` | Nội dung áp dụng thực tế |
|---|---|---|
| `android-cli` | `C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md` | Chạy `android info`, `skills list`, `skills find testing/firebase`, `sdk list`, `emulator list`, `emulator start --headless`, `analyze --analysis=basic,optimization`, `layout --device=... --flat --output=...`, `screen capture --device=... --output=...` và mở xem trực quan toàn bộ 12 PNG. |
| `testing-setup` | `C:\Users\hai.tran3\.gemini\config\skills\testing-setup\SKILL.md` | Áp dụng phân tầng test: pure JVM unit tests (`StrictSnapshotValueParserTest`, `FoodRepositoryImplTest`, `HomeViewModelTest`, `FoodDetailViewModelTest`) dùng Fake/Mock, tách bạch Compose UI tests (`ReviewFixesComposeTest`) và real-SDK instrumented integration tests (`FirebaseSdkEmulatorIntegrationTest`) chạy trên 2 AVD thật. |
| *(Tìm kiếm `firebase`)* | Không có (`android skills find firebase` → `No skills found matching 'firebase'`) | Ghi nhận thiếu skill chuyên biệt Firebase; sử dụng Firebase CLI + RTDB Emulator thật + `node --test` + tài liệu Firebase chính thức. |

### 4.2. Nhật ký lệnh thực tế sau khi format & kết quả

| # | Lệnh thực tế | Exit code | Kết quả tóm tắt |
|---|---|---:|---|
| 1 | `android --version; android info; android skills list; android skills find testing; android skills find firebase; android sdk list; android emulator list` | `0` | Xác nhận SDK, 2 AVD (`Pixel_7a`, `Pixel_8_Pro`), `android-cli` & `testing-setup`, không có skill `firebase`. |
| 2 | `java -jar ...\momentbox-ktfmt-0.54.jar --kotlinlang-style <18 file .kt>` + `--dry-run --set-exit-if-changed` | `0` / `0` | Format 18/18 file Kotlin Task 3.2.1; dry-run check đạt **0 diff**. |
| 3 | `node ...\prettier.cjs --write --print-width 110 --trailing-comma es5 <3 file .mjs>` + `--check` | `0` / `0` | Format 3/3 file MJS Task 3.2.1; `--check` đạt `All matched files use Prettier code style!`. |
| 4 | `node scripts/firebase/import-seed-emulator.mjs --emulator-url http://127.0.0.1:9000` | `0` | Seed nguyên tử 9 danh mục, 64 món, 12 trường `StoreSettings` vào `demo-uilovefoodapp-default-rtdb`, read-back khớp 100%. |
| 5 | `node scripts/firebase/validate-seed.mjs --self-test` | `0` | **23/23 PASS** (`NEG-01..NEG-23`), 0 errors, 0 warnings. |
| 6 | `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9000` | `0` | **18/18 PASS** (`SEED-01..SEED-18`) trên `demo-uilovefoodapp-test-default-rtdb`. |
| 7 | `$env:FOODAPP_TEST_EMULATOR_URL="http://127.0.0.1:9000"; node --test scripts/firebase/tests/*.test.mjs` *(2 lượt liên tiếp)* | `0` / `0` | **Lượt 1: 40/40 PASS**; **Lượt 2: 40/40 PASS**. |
| 8 | `node scripts/firebase/verify-review-findings.mjs` | `0` | **8/8 PASS** trên Emulator sở hữu riêng (`dbPort=59175`, `hubPort=59176`, `dbPid=25908`) với re-check Hub/PID bắt buộc trước mọi bước ghi. |
| 9 | `.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue` | `0` | Debug & Release APK build thành công (0 cảnh báo Kotlin), **42/42 JVM tests PASS**, Lint **0 errors, 35 warnings**. |
| 10 | `android analyze --analysis=basic,optimization` (Debug & Release APK) + manifest audit + `dexdump` Release DEX | `0` | Debug DEX `38.17 MB` (obf `0.97%`, `networkSecurityConfig=true`); Release DEX `6.06 MB` (obf `64.48%`, `networkSecurityConfig=false`, `usesCleartextTraffic=false`, `0` chuỗi `demo-uilovefoodapp`/`10.0.2.2`/`FIREBASE_EMULATOR`, `0` lệnh gọi `useEmulator` từ `com.example.foodapp`). |
| 11 | `.\gradlew.bat :app:connectedDebugAndroidTest` *(trên cả `Pixel_7a` API 35 & `Pixel_8_Pro` API 36)* | `0` | **12/12 PASS trên `Pixel_7a` + 12/12 PASS trên `Pixel_8_Pro`** (**24/24 lượt chạy thiết bị**). |
| 12 | Kịch bản live 2 AVD (`run-live-avd-checks.mjs`: P2-01, P3-01, P3-02, TC28, TC18, logcat, seed deep-equal) | `0` | **5/5 kịch bản PASS**, logcat cả 2 máy: `ClassMapper=0`, `FATAL_EXCEPTION=0`, `prodHits=0`; seed Emulator khôi phục khớp 100% `firebase-seed.json`. |
| 13 | `codegraph sync`, `codegraph cycles`, `git diff --check` | `0` / `0` / `0` | Index đồng bộ, `0` circular imports, `0` lỗi khoảng trắng diff. |

### 4.3. So sánh Baseline (Task 3.2 → Task 3.2.1)

| Nhóm kiểm thử | Baseline Task 3.2 | Kết quả Task 3.2.1 | Chênh lệch & giải thích |
|---|---:|---:|---|
| Validator (`validate-seed --self-test`) | 23 | **23** | Giữ nguyên đủ `NEG-01..NEG-23`. |
| Acceptance (`verify-emulator-acceptance`) | 18 | **18** | Giữ nguyên đủ `SEED-01..SEED-18`. |
| Node regression (`node --test`, mỗi lượt) | 36 | **40** | **+4 tests mới** (`P3-03-01..P3-03-04` trong `harness-isolation.test.mjs`). |
| Harness độc lập (`verify-review-findings`) | 8 | **8** | Giữ đủ 8 kịch bản với guard Hub/PID bắt buộc trước mọi bước ghi. |
| Android JVM unit tests (`testDebugUnitTest`) | 31 | **42** | **+11 tests mới**: `StrictSnapshotValueParserTest` (+5), `FoodRepositoryImplTest` (+3: `p201`, `p301`, `p302`), `HomeViewModelTest` (+1: `p302`), `FoodDetailViewModelTest` (+2: `p201`, `p302`). |
| Android Instrumented tests (`connectedDebugAndroidTest`) | 8 / AVD | **12 / AVD** *(24 lượt trên 2 AVD)* | **+4 tests / AVD**: `ReviewFixesComposeTest` (+2: Home & Detail `P3-02`) và `FirebaseSdkEmulatorIntegrationTest` (+2: real Firebase Android SDK cho `P2-01` & `P3-01`/`P3-02`). |
| Android Lint (`lintDebug`) | 0 errors, 35 warnings | **0 errors, 35 warnings** | Giữ nguyên 35 cảnh báo có sẵn (`19 UsingMaterialAndMaterial3Libraries`, `7 NewerVersionAvailable`, `5 UnusedResources`, `2 GradleDependency`, `1 RedundantLabel`, `1 AndroidGradlePluginVersion`), **0** cảnh báo phát sinh. |

### 4.4. Phân biệt phạm vi kiểm chứng (Mock / RTDB thật / Android SDK thật / Quan sát UI)

| Lớp kiểm chứng | Thành phần cụ thể |
|---|---|
| **Mock / Fake thuần (JVM & Compose UI)** | `StrictSnapshotValueParserTest` (5), `FoodMenuMapperTest` (7), `VndFormatterTest` (3), `MenuFiltersTest` (2, đọc file `firebase-seed.json` thật), `ManagmentCartTest` (3), `FoodRepositoryImplTest` (8, mock `FirebaseDatabase`/`DataSnapshot` để kiểm soát chính xác số listener và thời gian ảo `5s`/`10s`), `HomeViewModelTest` (4), `ItemListViewModelTest` (3), `FoodDetailViewModelTest` (6), `ReviewFixesComposeTest` (5 test Compose dùng `FakeComposeFoodRepository` + 1 test `SharedPreferences` thật). |
| **Simulated Hub/RTDB + đường ghi Harness thực tế (Node)** | `harness-isolation.test.mjs` (`A1-01..A1-06`, `P3-03-01..P3-03-04`) chạy qua chính `startOwnedIsolatedEmulator` & `runVerificationHarness` để kiểm soát chính xác thời điểm mất sở hữu sau startup mà không đụng dịch vụ thật. |
| **Firebase RTDB Emulator thật (REST/Proxy/CLI)** | `import-seed-emulator.mjs`, `verify-emulator-acceptance.mjs` (18), `atomic-import.test.mjs`, `security-rules.test.mjs`, `error-classification.test.mjs`, `import-safety.test.mjs`, `emulator-verification.test.mjs`, `verify-review-findings.mjs` (8/8). |
| **Firebase Android SDK thật + RTDB Emulator thật + Quan sát UI trên 2 AVD thật** | `FirebaseSdkEmulatorIntegrationTest` (5 tests x 2 AVD, gồm `81234.75`, `15000.75`, `"invalid schema"`, `StoreSettings` `false -> "oops" -> false -> true`, 73 APK assets, Guest `PERMISSION_DENIED`), và toàn bộ 5 kịch bản live (`P2-01` + `CartList_v2`, `P3-01`, `P3-02`, `TC28`, `TC18` `PID 7368 -> "" -> 7504`) kèm 12 ảnh chụp trực quan bên dưới. |

### 4.5. Ảnh minh chứng trực quan (`docs/asset-review/task-03-2-1/`, đã mở xem 12/12)

#### P2-01 — Giá lẻ `81234.75` bị chặn trên cả 2 AVD & tự phục hồi khi về `89000`

| `Pixel_7a` — Trước (`89.000 ₫`) | `Pixel_7a` — Khi đặt `81234.75` (chặn, ẩn footer) | `Pixel_8_Pro` — Khi đặt `81234.75` (chặn, ẩn footer) | `Pixel_7a` — Khôi phục `89.000 ₫` |
|---|---|---|---|
| ![P2-01 Before 7a](./asset-review/task-03-2-1/01-pixel7a-p201-before-89000.png) | ![P2-01 Invalid 7a](./asset-review/task-03-2-1/02-pixel7a-p201-invalid-81234-75.png) | ![P2-01 Invalid 8p](./asset-review/task-03-2-1/03-pixel8pro-p201-invalid-81234-75.png) | ![P2-01 Recovered 7a](./asset-review/task-03-2-1/04-pixel7a-p201-recovered-89000.png) |

#### P3-01 — Node `Foods` & `Category` dạng chuỗi `"invalid schema"` hiển thị Error + Thử lại

| `Pixel_7a` — `Foods = "invalid schema"` | `Pixel_8_Pro` — `Foods = "invalid schema"` | `Pixel_7a` — `Category` & `Foods = "invalid schema"` |
|---|---|---|
| ![P3-01 Foods Error 7a](./asset-review/task-03-2-1/05-pixel7a-p301-foods-scalar-error.png) | ![P3-01 Foods Error 8p](./asset-review/task-03-2-1/06-pixel8pro-p301-foods-scalar-error.png) | ![P3-01 Category Error 7a](./asset-review/task-03-2-1/07-pixel7a-p301-category-scalar-error.png) |

#### P3-02 (`StoreSettings`: `false → "oops" → false → true`) & TC18 (Process Death `PID 7368 → 7504`)

| `Pixel_7a` Home — Lỗi `StoreSettings` (giữ cảnh báo tạm ngừng cũ + menu + `Thử lại`) | `Pixel_8_Pro` Detail — Lỗi `StoreSettings` (giữ món, SL `3`, ẩn freeship + `Thử lại`) | `Pixel_7a` Home — Phục hồi `false` | `Pixel_8_Pro` Detail — Phục hồi `true` (vẫn giữ SL `3`) | `Pixel_7a` TC18 — Khôi phục sau `am kill` (`PID 7368 → 7504`) |
|---|---|---|---|---|
| ![P3-02 Home Error 7a](./asset-review/task-03-2-1/08-pixel7a-p302-home-settings-error.png) | ![P3-02 Detail Error 8p](./asset-review/task-03-2-1/09-pixel8pro-p302-detail-settings-error.png) | ![P3-02 Home Paused 7a](./asset-review/task-03-2-1/10-pixel7a-p302-home-recovered-paused.png) | ![P3-02 Detail Open 8p](./asset-review/task-03-2-1/11-pixel8pro-p302-detail-recovered-open.png) | ![TC18 Restored 7a](./asset-review/task-03-2-1/12-pixel7a-tc18-restored-after-kill.png) |

---

## 5. Hướng dẫn chạy lại, xác nhận dọn tài nguyên, giới hạn còn lại & đánh giá sẵn sàng

### 5.1. Hướng dẫn chạy lại toàn bộ kiểm thử

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"

# Terminal 1 — Khởi động Firebase RTDB Emulator riêng (cổng 9000)
firebase emulators:start --only database --project demo-uilovefoodapp

# Terminal 2 — Seed & chạy toàn bộ bộ kiểm thử Firebase/Node
$env:FOODAPP_TEST_EMULATOR_URL = "http://127.0.0.1:9000"
node scripts/firebase/import-seed-emulator.mjs --emulator-url $env:FOODAPP_TEST_EMULATOR_URL
node scripts/firebase/validate-seed.mjs --self-test
node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url $env:FOODAPP_TEST_EMULATOR_URL
node --test scripts/firebase/tests/*.test.mjs
node --test scripts/firebase/tests/*.test.mjs
node scripts/firebase/verify-review-findings.mjs

# Build Debug/Release, chạy 42 JVM unit tests và Lint
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue

# Khởi động AVD bằng Android CLI (ví dụ Pixel_7a / Pixel_8_Pro) và chạy 12 instrumented tests / AVD
android emulator start --headless Pixel_7a
.\gradlew.bat :app:connectedDebugAndroidTest
git diff --check
```

### 5.2. Xác nhận dọn tài nguyên & bảo toàn seed

- Đã tắt sạch cả 2 AVD (`adb emu kill`) và tiến trình Firebase RTDB Emulator của phiên này: `adb devices` trống, cổng `9000`/`4000`/`4400` hoàn toàn trống, `0` file `*-debug.log` còn lại tại thư mục gốc repo.
- Trước khi dừng Emulator, đã chạy lại `import-seed-emulator.mjs` và kiểm chứng 100% `deepEqualNormalized` với `docs/seed/firebase-seed.json`.
- Bản sao lưu production tại `C:\BACKUP\FoodAppFirebaseBackups\foodapp-rtdb-backup-20261214-091357.json` giữ nguyên SHA-256 `9FDB17A6829332D2BF9F345E12796A40DAEB1076712299C2EE4E4B8C44864804`.

### 5.3. Giới hạn chưa kiểm chứng & rủi ro còn lại

1. **Thiết bị Android vật lý qua USB (`adb reverse`):** Môi trường chỉ có 2 AVD (`Pixel_7a`, `Pixel_8_Pro`), chưa gắn điện thoại vật lý qua USB (hướng dẫn `adb reverse` đã sẵn sàng tại `docs/firebase-emulator-setup.md`).
2. **Giỏ hàng tạm `TinyDB`/`ManagmentCart` (`CartList_v2`):** Giữ nguyên đúng phạm vi trước Task 4 (chưa chuyển sang Room Database).
3. **35 cảnh báo Lint có sẵn:** Chưa xử lý vì nằm ngoài phạm vi Task 3.2.1 (chủ yếu là 19 cảnh báo M2/M3 chưa migrate và 7 gợi ý nâng phiên bản thư viện).
4. **Cửa sổ thời gian (TOCTOU) trong lúc subprocess đang chạy:** `runGuardedChild` xác minh Hub/PID/ancestry ngay trước khi spawn subprocess, nhưng nếu DB PID bị thay thế *giữa lúc* một subprocess đang gửi chuỗi request tới proxy, proxy chưa lặp lại `Get-CimInstance` trên từng gói tin con để tránh nghẽn PowerShell; rủi ro này rất nhỏ trên máy cục bộ và vẫn được cách ly bởi dynamic ephemeral ports.

### 5.4. Đánh giá riêng khả năng bắt đầu Task 4 & khả năng phát hành (Release Readiness)

- **Khả năng bắt đầu Task 4 (Room Cart / Auth / Checkout): SẴN SÀNG (sau khi Codex independent review duyệt Task 3.2.1).** Cả 4 vấn đề (`P2-01`, `P3-01`, `P3-02`, `P3-03`) đã được khắc phục tận gốc, có automated regression test bao phủ cả JVM, Compose, real Firebase Android SDK trên 2 AVD và Node harness; 100% build/test/lint/format check đều xanh.
- **Khả năng phát hành bản `release` lên Production: CHƯA SẴN SÀNG (BLOCKED bởi dữ liệu Production).** Dù `:app:assembleRelease` build thành công, không chứa `useEmulator` hay cleartext debug, **Firebase production (`foodapp-6ac14`) hiện vẫn sử dụng schema cũ (tiếng Anh, giá USD)** theo báo cáo trước và không được tự ý migration trong task này. Phát hành APK mới lên production chỉ hợp lệ sau khi thực hiện kế hoạch chuyển đổi schema production đồng bộ (backup ngay trước giờ cắt, khóa ghi tạm, import schema mới + deploy Security Rules tương ứng và smoke test trên staging/production).
