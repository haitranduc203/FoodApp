# Báo cáo Task 3.2 — Sửa lỗi Emulator (A1–A3) & Tích hợp Thực đơn Schema mới trên Android (B1–B4)

- **Dự án:** `UILoveFoodApp` (`C:\BACKUP\IdeaProjects\UILoveFoodApp`)
- **Ngày hoàn thành:** `2026-12-14`
- **Git HEAD:** `0fc547ff8dbd4750ad060224cbd7d36773a8521c` *(giữ nguyên working tree, không tự commit, push hay deploy)*
- **Phạm vi thực hiện:** Phần A (`A1`, `A2`, `A3`), Phần B (`B1`, `B2`, `B3`, `B4`), Phần C (kiểm thử thực tế trên Firebase RTDB Emulator, Android JVM Unit Tests, Lint, APK/DEX audit, Android Instrumented Tests gồm bài test Firebase Android SDK thật, kiểm thử đồng bộ 2 AVD `TC28`, kiểm thử process death thật `TC18`, ngắt/nối lại Emulator và 18 ảnh chụp trực quan).

---

## 1. Tóm tắt kết quả tổng thể (A1–A3, B1–B4, TC18, TC28)

| Hạng mục | Mô tả | Trạng thái | Tóm tắt bằng chứng chính |
|---|---|---|---|
| **A1 (P2)** | Harness `verify-review-findings.mjs` không nhận nhầm Emulator đang chạy sẵn; cấp phát cổng loopback động & xác minh sở hữu tiến trình | **PASS** | `scripts/firebase/harness-lifecycle.mjs` + `scripts/firebase/tests/harness-isolation.test.mjs` (`A1-01..A1-06`: **0 request ghi** vào instance có sẵn rỗng/có dữ liệu khi lỗi startup, tranh chấp cổng, sai PID Hub, timeout). Chạy thật `verify-review-findings.mjs` song song Emulator cổng `9000`: khởi tạo thành công trên `dbPort=63346`, `hubPort=63347`, `dbPid=32592`, **8/8 PASS**, exit `0`. |
| **A2 (P3)** | Phân biệt HTTP `502`/`503`/`504` cho cả `PUT /.settings/rules.json` và `PATCH /.json` thành trạng thái `uncertain` | **PASS** | `import-seed-emulator.mjs` bổ sung `RULES_UNCERTAIN_ERROR` (`rulesState=uncertain`, dừng trước PATCH) và `UNCERTAIN_WRITE_ERROR` (`seedWriteState=uncertain`, `observedState=current_matches_seed\|not_matching_seed\|unreachable_after_failure`). Kiểm chứng bằng proxy + RTDB thật ở `error-classification.test.mjs` cho cả 2 nhánh (lỗi trước khi chuyển tiếp & lỗi sau khi Emulator đã ghi) với cả 3 mã `502/503/504`. |
| **A3 (P3)** | CLI subprocess tôn trọng tường minh `--emulator-url` và `FOODAPP_TEST_EMULATOR_URL` trên cổng khác `9000` | **PASS** | `verify-emulator-acceptance.mjs` đọc `FOODAPP_TEST_EMULATOR_URL` làm mặc định và ưu tiên `--emulator-url`; `import-safety.test.mjs` kiểm tra `argv`, chạy thật acceptance CLI qua proxy cổng khác `9000` (proxy nhận request & trả exit `0`), chặn dev namespace với `TEST_NAMESPACE_GUARD_ERROR` và `0` request proxy. |
| **B1** | DTO (`@Keep`, `@IgnoreExtraProperties`, `@get/@set:PropertyName`), `FoodMenuMapper` thuần và Domain bất biến (`Long` VNĐ/ms, nullable `rating`/`calories`) | **PASS** | `FoodMenuMapperTest` (7 tests) + `MenuFiltersTest` (2 tests đọc thật `docs/seed/firebase-seed.json`) + `FirebaseSdkEmulatorIntegrationTest` xác minh real Firebase Android SDK deserialize đúng cả `true`/`false` cho `isActive`, `isAvailable`, `isFeatured`, `isAcceptingOrders`; `dexdump` xác nhận các DTO và phương thức giữ nguyên trong `app-release-unsigned.apk`. |
| **B2** | Luồng realtime dùng chung (`callbackFlow` + `addValueEventListener` + `awaitClose` + `stateIn(WhileSubscribed(5_000))` trên `@ApplicationScope`), lọc cục bộ, retry thật | **PASS** | `FoodRepositoryImplTest` (5 tests: tối đa 1 listener/path giữa nhiều collector, gỡ đúng instance sau 5s, phân biệt rỗng vs toàn bộ sai schema, bỏ qua 1 child hỏng, `onCancelled` + retry gắn listener mới, initial connect timeout `10s`) + kiểm thử realtime thật trên 2 AVD. |
| **B3** | UI tiếng Việt, `VndFormatter` (`Long`), `FoodAsyncImage` (asset + HTTPS + placeholder/fallback), `detail/{foodId}`, giỏ tạm versioned `CartList_v2` | **PASS** | `VndFormatterTest` (3 tests gồm 4 locale), `ManagmentCartTest` (3 tests), `HomeViewModelTest` (3), `ItemListViewModelTest` (3), `FoodDetailViewModelTest` (4), `ReviewFixesComposeTest` (4 instrumented tests gồm nâng cấp giỏ legacy `CartList` USD không crash, không diễn giải thành VNĐ, giữ nguyên prefs khác). |
| **B4** | Hilt tách `src/debug` (Emulator `demo-uilovefoodapp-default-rtdb`, `useEmulator`, cleartext chỉ local) và `src/release` (production URL, không `useEmulator`, không cleartext) | **PASS** | Merged manifests xác nhận `network_security_config` chỉ có ở `debug`. `dexdump` bản Release xác nhận `0` chuỗi `demo-uilovefoodapp`/`10.0.2.2`/`useEmulator`. Kiểm thử ngắt Emulator trên `Pixel_7a`: `PROD_HITS_WHILE_DISCONNECTED=0`, hiện lỗi + `Thử lại`, nối lại hồi phục 100%. |
| **TC28** | Đồng bộ realtime trên **2 AVD thật** (`Pixel_7a` API 35 & `Pixel_8_Pro` API 36) kết nối cùng 1 Firebase Emulator (`10.0.2.2:9000`) | **PASS** | Cả 2 máy đồng thời cập nhật live: giá `65.000 ₫ → 75.000 ₫`, ảnh HTTPS `https://www.gstatic.com/webp/gallery/4.sm.jpg`, `isAvailable=false` (`Hết hàng` + chặn CTA `Tạm hết hàng`), `isActive=false` (`Món ăn hiện không còn phục vụ hoặc đã bị ẩn.`), `StoreSettings` (`Quán tạm ngừng nhận đơn`, phí `20.000 ₫` / `200.000 ₫`), rồi khôi phục seed gốc thành công. Logcat cả 2 máy: `0 ClassMapper`, `0 FATAL EXCEPTION`, `0 foodapp-6ac14`. |
| **TC18** | Khôi phục màn chi tiết & back stack sau **process death thật** (`am kill`) trên `Pixel_7a` | **PASS** | Mở `Home → Pizza → food_006` (`Pizza đại tiệc thịt nướng`, ảnh `Meat Feast pizza.jpg`), tăng SL `1 → 3`, thêm giỏ (`477.000 ₫`), nhấn `HOME`, giết tiến trình `PID 5319` (`am kill` → `pidof` rỗng), mở lại từ Recents → `PID 5796` (tiến trình mới), giữ nguyên `food_006`, SL `3`, tổng `477.000 ₫`; nhấn Back lần 1 về `ItemList(Pizza)`, Back lần 2 về `Home`. |

> **Lưu ý phát hành (Release readiness):** Bản `release` build thành công (`:app:assembleRelease` exit `0`) và giữ nguyên URL production, **nhưng KHÔNG đồng nghĩa đã xác minh tương thích dữ liệu production** vì Firebase production (`foodapp-6ac14`) hiện vẫn đang giữ schema cũ (tiếng Anh, USD). Xem chi tiết rủi ro & kế hoạch chuyển đổi tại **Mục 8**.

---

## 2. Trạng thái Git, phạm vi thay đổi & phân tích CodeGraph

### 2.1. Git HEAD và phân biệt thay đổi có sẵn trước Task 3.2

- **Git HEAD:** `0fc547ff8dbd4750ad060224cbd7d36773a8521c`
- **Trạng thái trước khi bắt đầu Task 3.2:** `32` file tracked đang sửa/xóa (`10 M`, `22 D`) và `76` file untracked từ các Task 1, 2, 2.1, 3.1, 3.1.1, 3.1.2 (bao gồm các báo cáo lịch sử, `docs/seed/firebase-seed.json`, 10 ảnh thay thế, `database.rules.json`, `firebase.json`, `scripts/firebase/*`, `app/src/main/java/com/example/foodapp/*`).
- **Bảo toàn tài nguyên cũ:** Giữ nguyên toàn bộ `google-services.json`, 73 ảnh đang dùng + 10 ảnh legacy trong `app/src/main/assets/`, `docs/seed/firebase-seed.json`, `database.rules.json`, `firebase.json`, toàn bộ các báo cáo lịch sử (`docs/android-build-foundation-report.md`, `docs/task-02-*`, `docs/task-03-1*`), và bản backup production tại `C:\BACKUP\FoodAppFirebaseBackups\foodapp-rtdb-backup-20261214-091357.json` (xác minh SHA-256 trước và sau không đổi: `9fdb17a6829332d2bf9f345e12796a40daeb1076712299c2ee4e4b8c44864804`).

### 2.2. Khảo sát CodeGraph trước khi sửa và đồng bộ sau khi sửa

Tuân thủ `AGENTS.md`, đã gọi CodeGraph với đường dẫn tuyệt đối `C:\BACKUP\IdeaProjects\UILoveFoodApp` trước khi đọc/sửa source:
- **Snapshot ban đầu:** `65` file, `1,245` nodes, `2,341` edges, `0` vòng lặp phụ thuộc.
- **Callers xác định qua CodeGraph trước khi refactor:**
  - `FoodModel` / `CategoryModel`: được dùng tại `FoodRepository`, `FoodRepositoryImpl`, `HomeViewModel`, `ItemListViewModel`, `FoodDetailViewModel`, `FoodSelectionViewModel`, `AppNavHost`, `HomeScreen`, `CategorySection`, `FoodItemCardGrid`, `ItemListScreen`, `ItemsCard`, `FoodDetailScreen`, `HeaderSection`, `TitleNumberRow`, `RowDetail`, `RecommendedList`, `ManagmentCart`, `TinyDB`, `FakeFoodRepository`, 4 file unit test và `ReviewFixesComposeTest`.
  - `FoodSelectionViewModel`: chỉ được gọi bởi `AppNavHost` (cùng `LastFoodHolder` workaround) và `FoodSelectionViewModelTest` → sau khi chuyển sang `detail/{foodId}` + `SavedStateHandle`, toàn bộ caller bằng `0` nên đã gỡ bỏ sạch.
  - Phần A (`verify-review-findings.mjs`, `import-seed-emulator.mjs`, `verify-emulator-acceptance.mjs`, `import-safety.test.mjs`, `error-classification.test.mjs`): xác định đầy đủ caller nội bộ và ranh giới subprocess CLI.
- **Xác minh sau khi sửa (`codegraph sync` & `codegraph cycles`):** index đồng bộ thành công, **`[OK] No circular imports found`**.

### 2.3. Danh sách chi tiết file mới, file sửa và file xóa trong Task 3.2

*(Lưu ý: nhiều file trong `app/src/main/java/com/example/foodapp/` và `scripts/firebase/` vốn đang là untracked từ Task 2/3.1, nên liệt kê tường minh dưới đây thay vì chỉ dựa vào `git diff`.)*

#### Phần A — Firebase Emulator Harness & Scripts

| Loại | Đường dẫn file | Thay đổi chính & ký hiệu liên quan |
|---|---|---|
| **Mới** | `scripts/firebase/harness-lifecycle.mjs` | `allocateDistinctLoopbackPorts`, `isProcessDescendantOf`, `startOwnedIsolatedEmulator`, `assertStillOwned`, `killProcessTree` — cấp phát cổng loopback động (database/hub/logging), xác minh sở hữu 4 lớp, retry khi port-bind race, dọn đúng tài nguyên thuộc phiên. |
| **Mới** | `scripts/firebase/tests/harness-isolation.test.mjs` | Bộ regression test `A1-01..A1-06` kiểm chứng **0 request ghi** vào instance RTDB có sẵn (rỗng & có dữ liệu) khi lỗi khởi động, tranh chấp cổng, sai PID Hub, timeout, crash giữa chừng và retry động. |
| **Sửa** | `scripts/firebase/verify-review-findings.mjs` | Thay cổng cứng `9199` và `waitForIsolatedEmulator` bằng `startOwnedIsolatedEmulator()` + `assertStillOwned()` trước từng pha; tăng `server.keepAliveTimeout = 60_000` cho proxy nội bộ tránh `ECONNRESET` khi máy chạy song song nhiều tiến trình. |
| **Sửa** | `scripts/firebase/import-seed-emulator.mjs` | Xử lý HTTP `502`/`503`/`504` tại `applyRulesToEmulator` (`RULES_UNCERTAIN_ERROR`, `rulesState=uncertain`, dừng trước PATCH, đọc thăm dò `observedRulesState`) và tại `patchSeedAtomically` (`UNCERTAIN_WRITE_ERROR`, `seedWriteState=uncertain`, `observedState=current_matches_seed\|not_matching_seed\|unreachable_after_failure`). |
| **Sửa** | `scripts/firebase/verify-emulator-acceptance.mjs` | `parseArgs` và `runSuite` tôn trọng `FOODAPP_TEST_EMULATOR_URL` làm mặc định và ưu tiên `--emulator-url` khi truyền tường minh. |
| **Sửa** | `scripts/firebase/tests/error-classification.test.mjs` | Bổ sung test `A2 (P3)` kiểm thử `502`/`503`/`504` cho cả `PATCH seed` và `PUT Rules` ở cả hai kịch bản (trước chuyển tiếp và sau khi Emulator thật đã commit) kèm đọc độc lập đối chiếu. |
| **Sửa** | `scripts/firebase/tests/import-safety.test.mjs` | Truyền tường minh `--emulator-url TEST_EMULATOR_URL` cho mọi subprocess CLI và bổ sung test `A3 (P3)` chứng minh subprocess chạy qua proxy cổng khác `9000` với cả `--emulator-url` và `FOODAPP_TEST_EMULATOR_URL`, đồng thời chặn dev namespace với `0` request. |

#### Phần B — Android Schema mới, Repository dùng chung, UI tiếng Việt & DI Emulator

| Loại | Đường dẫn file | Thay đổi chính & ký hiệu liên quan |
|---|---|---|
| **Mới** | `app/src/main/java/com/example/foodapp/data/remote/dto/CategoryDto.kt` | DTO Firebase `@Keep`, `@IgnoreExtraProperties` cho `Category/{id}`. |
| **Mới** | `app/src/main/java/com/example/foodapp/data/remote/dto/FoodDto.kt` | DTO Firebase `@Keep`, `@IgnoreExtraProperties`, `@get/@set:PropertyName` cho `isActive`, `isAvailable`, `isFeatured`; `Long?` cho `priceVnd`/`createdAt`/`updatedAt`, `Double?` cho `rating`, `Int?` cho `calories`. |
| **Mới** | `app/src/main/java/com/example/foodapp/data/remote/dto/StoreSettingsDto.kt` | DTO Firebase `@Keep`, `@IgnoreExtraProperties`, `@get/@set:PropertyName("isAcceptingOrders")` cho `StoreSettings`. |
| **Mới** | `app/src/main/java/com/example/foodapp/data/mapper/FoodMenuMapper.kt` | Mapper thuần (`resolveRecordId`, `normalizeSafeImagePath`, `isSafeImagePath`, `mapCategory`, `mapCategories`, `mapFood`, `mapFoods`, `mapStoreSettings`, `SchemaMappingException`). |
| **Mới** | `app/src/main/java/com/example/foodapp/domain/model/Category.kt` | Domain model bất biến thuần Kotlin. |
| **Mới** | `app/src/main/java/com/example/foodapp/domain/model/Food.kt` | Domain model bất biến thuần Kotlin (không có `numberInCart`, thêm `canBeOrdered`). |
| **Mới** | `app/src/main/java/com/example/foodapp/domain/model/StoreSettings.kt` | Domain model bất biến cấu hình quán (`Long` VNĐ). |
| **Mới** | `app/src/main/java/com/example/foodapp/domain/model/CartItem.kt` | Domain model giỏ tạm tách khỏi `Food`, tính `lineTotalVnd: Long`. |
| **Mới** | `app/src/main/java/com/example/foodapp/domain/model/DataStreamState.kt` | Sealed interface `Loading` / `Success` / `Error` cho luồng dùng chung. |
| **Mới** | `app/src/main/java/com/example/foodapp/domain/model/MenuFilters.kt` | Quy tắc lọc thuần cục bộ (`visibleFoods`, `featuredFoods`, `foodsByCategory`, `findVisibleFoodById`, `recommendedFoodsFor`). |
| **Mới** | `app/src/main/java/com/example/foodapp/di/CoroutineScopeModule.kt` | Cung cấp `@Singleton @ApplicationScope CoroutineScope(SupervisorJob() + Dispatchers.Default)` thay thế hoàn toàn `GlobalScope`. |
| **Mới** | `app/src/debug/java/com/example/foodapp/di/FirebaseModule.kt` | Kết nối bắt buộc tới `demo-uilovefoodapp-default-rtdb` + `useEmulator(host, port)` + cache instance đã gắn Emulator. |
| **Mới** | `app/src/release/java/com/example/foodapp/di/FirebaseModule.kt` | Giữ nguyên URL production, không chứa `useEmulator` hay cấu hình debug. |
| **Mới** | `app/src/debug/res/xml/network_security_config.xml` | `base-config cleartextTrafficPermitted="false"`, chỉ mở cleartext cho `10.0.2.2`, `127.0.0.1`, `localhost`. |
| **Mới** | `app/src/debug/AndroidManifest.xml` | Gắn `android:networkSecurityConfig="@xml/network_security_config"` chỉ cho build `debug`. |
| **Mới** | `app/src/main/java/com/example/foodapp/core/ui/VndFormatter.kt` | Định dạng tiền VNĐ độc lập locale (`35.000 ₫`) và `calculateLineTotal` bằng `Long`. |
| **Mới** | `app/src/main/java/com/example/foodapp/core/ui/components/FoodAsyncImage.kt` | Component Coil 3 an toàn có guard `normalizeSafeImagePath`, placeholder & fallback. |
| **Mới** | `app/src/main/res/drawable/ic_food_placeholder.xml` | Vector drawable làm placeholder và fallback cho `FoodAsyncImage`. |
| **Sửa** | `app/build.gradle.kts` | Bật `buildConfig = true`, thêm Gradle properties `-PfirebaseEmulatorHost` (mặc định `10.0.2.2`) & `-PfirebaseEmulatorPort` (mặc định `9000`), tách `buildConfigField` riêng cho `debug` và `release`. |
| **Sửa** | `app/src/main/java/com/example/foodapp/domain/repository/FoodRepository.kt` | Chuyển từ truy vấn 1 lần sang 3 `StateFlow<DataStreamState<...>>` dùng chung + `retryCategories()`, `retryFoods()`, `retryStoreSettings()`. |
| **Sửa** | `app/src/main/java/com/example/foodapp/data/repository/FoodRepositoryImpl.kt` | `callbackFlow` + `addValueEventListener` + `awaitClose { removeEventListener }` + `stateIn(WhileSubscribed(5_000L))` + per-child safe parsing + phân biệt empty vs toàn bộ sai schema + initial connect timeout `10s`. |
| **Sửa** | `app/src/main/java/com/example/foodapp/core/navigation/Screen.kt`, `AppNavHost.kt` | Đổi sang `detail/{foodId}`, bỏ hoàn toàn `FoodSelectionViewModel` và `LastFoodHolder`. |
| **Sửa** | `app/src/main/res/values/strings.xml` | Toàn bộ chuỗi giao diện tiếng Việt có dấu. |
| **Sửa** | `app/src/main/java/com/example/foodapp/feature/home/*` (6 file) | `HomeViewModel`, `HomeScreen`, `TopBar` (banner `StoreSettings`), `CategorySection`, `FoodItemCardGrid`, `MyBottomBar` sang domain mới, VNĐ, tiếng Việt. |
| **Sửa** | `app/src/main/java/com/example/foodapp/feature/itemlist/*` (3 file) | `ItemListViewModel`, `ItemListScreen`, `ItemsCard` (lọc cục bộ, nhãn `Hết hàng`, ẩn nút `+ Thêm` khi hết hàng, VNĐ). |
| **Sửa** | `app/src/main/java/com/example/foodapp/feature/fooddetail/*` (7 file) | `FoodDetailViewModel` (`SavedStateHandle` `foodId` + `quantity`, live `Unavailable`/`Out-of-Stock`), `FoodDetailScreen`, `HeaderSection`, `TitleNumberRow`, `RowDetail`, `DescriptionSection`, `RecommendedList`, `FooterSection` (`Long` VNĐ, nút `Tạm hết hàng` khi `!canBeOrdered`). |
| **Sửa** | `app/src/main/java/com/example/foodapp/Helper/TinyDB.java`, `ManagmentCart.kt` | Chuyển sang `CartItem`, key phiên bản `CartList_v2`, parse thủ công bằng `JsonParser` + `BigDecimal` (bỏ qua `CartList` USD cũ, không crash JSON hỏng, không gọi `clear()`), gộp theo `foodId`, chặn món hết hàng/ẩn, tính tổng bằng `Long`. |
| **Xóa** | `app/src/main/java/com/example/foodapp/di/FirebaseModule.kt` | Thay bằng cặp biến thể `src/debug/.../FirebaseModule.kt` và `src/release/.../FirebaseModule.kt`. |
| **Xóa** | `app/src/main/java/com/example/foodapp/domain/model/CategoryModel.kt`, `FoodModel.kt`, `core/navigation/FoodSelectionViewModel.kt`, `app/src/test/.../FoodSelectionViewModelTest.kt` | Không còn caller sau khi hoàn tất chuyển sang domain mới và `detail/{foodId}`. |

#### Phần C — Bộ kiểm thử Android, Tài liệu & Ảnh minh chứng

| Loại | Đường dẫn file | Nội dung |
|---|---|---|
| **Mới** | `app/src/test/java/com/example/foodapp/data/mapper/FoodMenuMapperTest.kt` | 7 unit tests cho DTO → Domain, fallback/mâu thuẫn key, `true/false/null`, `0/null`, ảnh đặc biệt & bảo mật đường dẫn. |
| **Mới** | `app/src/test/java/com/example/foodapp/core/ui/VndFormatterTest.kt` | 3 unit tests định dạng VNĐ trên 4 locale và phép nhân `Long` chống tràn số. |
| **Mới** | `app/src/test/java/com/example/foodapp/domain/model/MenuFiltersTest.kt` | 2 unit tests quy tắc lọc và xác minh thực tế 9/64/61/56/5/3/12 trên `docs/seed/firebase-seed.json`. |
| **Mới** | `app/src/test/java/com/example/foodapp/Helper/ManagmentCartTest.kt` | 3 unit tests gộp theo `foodId`, chặn món hết hàng/ẩn, `plus/minus`, `Long` total và key `CartList_v2`. |
| **Sửa** | `app/src/test/java/com/example/foodapp/testutil/FakeFoodRepository.kt`, `data/repository/FoodRepositoryImplTest.kt`, `feature/home/HomeViewModelTest.kt`, `feature/itemlist/ItemListViewModelTest.kt`, `feature/fooddetail/FoodDetailViewModelTest.kt` | Cập nhật toàn bộ theo luồng `StateFlow` dùng chung, giữ đủ coverage hồi quy Task 2.1 và mở rộng kiểm thử 1 listener/path, timeout `10s`, `SavedStateHandle` process death, live out-of-stock/hidden. |
| **Sửa** | `app/src/androidTest/java/com/example/foodapp/feature/ReviewFixesComposeTest.kt` | 4 instrumented tests (3 màn hình Compose tiếng Việt + bài test nâng cấp giỏ legacy `CartList` trên `SharedPreferences` thật). |
| **Mới** | `app/src/androidTest/java/com/example/foodapp/data/FirebaseSdkEmulatorIntegrationTest.kt` | 3 instrumented tests đọc trực tiếp Firebase RTDB Emulator thật qua Firebase Android SDK (`CustomClassMapper` thật, kiểm tra `true/false` cho mọi cờ `is*`, mở thật `73/73` file asset trong APK, xác minh Guest write bị từ chối `PERMISSION_DENIED`). |
| **Sửa** | `docs/firebase-emulator-setup.md` | Cập nhật mã lỗi `RULES_UNCERTAIN_ERROR`, `502/503/504`, harness cổng động và hướng dẫn chạy Android `debug`/`release` đầy đủ. |
| **Mới** | `docs/asset-review/task-03-2/01-*.png` .. `17-*.png` (18 file) | Ảnh chụp trực quan từ `android screen capture` trên `Pixel_7a` và `Pixel_8_Pro`. |
| **Mới** | `docs/task-03-2-android-firebase-integration-report.md` | Báo cáo bàn giao này. |

---

## 3. Chi tiết sửa lỗi Phần A (A1, A2, A3) — Bằng chứng trước và sau

### 3.1. A1 (P2) — Harness nhận nhầm Emulator đang chạy sẵn

- **Nguyên nhân gốc:** `scripts/firebase/verify-review-findings.mjs` cố định `ISO_DB_PORT = 9199`, `ISO_HUB_PORT = 4499`, `ISO_LOG_PORT = 4599`, và hàm `waitForIsolatedEmulator` chỉ thăm dò `GET /.inspect/databases.json` trả HTTP `200`. Khi cổng `9199` đã có RTDB khác chiếm sẵn, tiến trình Firebase CLI con thoát lỗi nhưng `waitForIsolatedEmulator` lại nhận nhầm `200` từ instance có sẵn và ghi 64 món vào đó.
- **Bằng chứng trước khi sửa:** Đọc trực tiếp `verify-review-findings.mjs` ghi nhận hằng số cứng `ISO_DB_PORT = 9199`, không lắng nghe sự kiện `exit`/`error` của child process và không đối chiếu PID sở hữu từ Hub.
- **Giải pháp đã triển khai (`scripts/firebase/harness-lifecycle.mjs` + `verify-review-findings.mjs`):**
  1. Cấp phát động 3 cổng loopback khác nhau (`database`, `hub`, `logging`) bằng `allocateDistinctLoopbackPorts(3)` và hỗ trợ retry giới hạn khi xảy ra tranh chấp cổng giữa lúc chọn và lúc bind.
  2. Theo dõi liên tục sự kiện `error`, `exit`, `close` và timeout của tiến trình con; truyền cấu hình cổng nhất quán qua file config tạm trong thư mục temp riêng.
  3. Xác minh sở hữu 4 lớp trước khi trả về endpoint: (a) tiến trình con còn sống, (b) stdout của chính tiến trình con phát tín hiệu sẵn sàng `All emulators ready` khớp đúng `dbPort`/`hubPort`, (c) `GET http://127.0.0.1:<hubPort>/emulators` báo đúng `database.port == dbPort` và `database.pid` là hậu duệ trong cây tiến trình của child PID (`Get-CimInstance Win32_Process`), (d) `verifyFirebaseEmulator` vượt qua đủ 4 kiểm tra.
  4. Gọi `assertStillOwned()` trước mỗi pha chạy; dọn đúng proxy, cây tiến trình con và thư mục tạm do phiên tạo ra (kể cả khi lỗi), không bao giờ tắt tiến trình có sẵn.
- **Bằng chứng sau khi sửa:**
  - `scripts/firebase/tests/harness-isolation.test.mjs` (`A1-01..A1-06`): mô phỏng instance RTDB giả lập có sẵn (cả dev DB rỗng và có dữ liệu `existing`), lỗi khởi động/xung đột cổng, sai PID Hub, timeout, crash giữa chừng và retry tranh chấp cổng → **0 request ghi** (`PUT=0, PATCH=0, POST=0, DELETE=0`, `rulesWrites=0`), snapshot & Rules của instance có sẵn giữ nguyên 100%, exit/error đúng kỳ vọng.
  - Chạy thực tế `node scripts/firebase/verify-review-findings.mjs` trong khi Emulator ứng dụng đang chạy song song trên cổng `9000`: harness cấp phát động `dbPort=63346`, `hubPort=63347`, `dbPid=32592`, đạt **8/8 PASS** (exit `0`), `devRequests` có `PUT=0, PATCH=0, POST=0, DELETE=0, rulesWrites=0` trên toàn bộ pha kiểm thử, không hề đụng tới cổng `9000`.

### 3.2. A2 (P3) — HTTP `502`/`503`/`504` bị báo nhầm là chưa commit

- **Nguyên nhân gốc:** Trong `scripts/firebase/import-seed-emulator.mjs`, mọi phản hồi HTTP `!res.ok` cho `PATCH /.json` đều trả `WRITE_ERROR` (`seedWriteState="rejected_not_committed"`), và cho `PUT /.settings/rules.json` đều trả `RULES_ERROR` (`rulesState="rejected"`). Khi proxy/gateway trả `502`/`503`/`504` sau khi Emulator đã thực sự ghi dữ liệu (ví dụ giá `777 → 89000`), script kết luận sai rằng dữ liệu chưa commit.
- **Bằng chứng tái hiện trước khi sửa (chạy trên proxy trả `504` sau commit thật):**
  - `BEFORE_A2_PATCH_504`: `WRITE_ERROR {"stage":"seed_patch","seedWriteState":"rejected_not_committed","rulesState":"applied","status":504}` *(trong khi DB thật đã đổi thành `89000`)*.
  - `BEFORE_A2_RULES_504`: `RULES_ERROR {"stage":"rules_apply","seedWriteState":"not_attempted","rulesState":"rejected","status":504}` *(trong khi Rules thật đã được áp dụng)*.
- **Giải pháp đã triển khai (`scripts/firebase/import-seed-emulator.mjs`):**
  - Định nghĩa `UNCERTAIN_HTTP_STATUSES = new Set([502, 503, 504])`.
  - Với `PUT /.settings/rules.json` gặp `502`/`503`/`504`: ném `RULES_UNCERTAIN_ERROR` (`stage="rules_apply"`, `seedWriteState="not_attempted"`, `rulesState="uncertain"`), **dừng trước `PATCH`**, đồng thời thăm dò đọc `/.settings/rules.json` báo `observedRulesState` (`current_matches_rules` / `not_matching_rules` / `unreachable_after_failure`).
  - Với `PATCH /.json` gặp `502`/`503`/`504`: ném `UNCERTAIN_WRITE_ERROR` (`stage="seed_patch"`, `seedWriteState="uncertain"`, `rulesState="applied"`), thăm dò đọc 3 node và báo `observedState` (`current_matches_seed` / `not_matching_seed` / `unreachable_after_failure`) — thông điệp nêu rõ dữ liệu khớp chỉ phản ánh trạng thái hiện tại, không tự chứng minh request vừa lỗi đã commit.
  - Phản hồi từ chối rõ ràng như HTTP `400` từ Emulator vẫn giữ `WRITE_ERROR` (`rejected_not_committed`) / `RULES_ERROR` (`rejected`). Không tự rollback hay ghi lại mù quáng.
- **Bằng chứng sau khi sửa:**
  - `scripts/firebase/tests/error-classification.test.mjs` (`A2 (P3)`): chạy proxy với Firebase RTDB Emulator thật cho cả 3 mã `502`, `503`, `504` x 2 thao tác (`PATCH seed` và `PUT Rules`) x 2 thời điểm (trước khi chuyển tiếp và sau khi Emulator đã commit thật) = **12 tình huống thực tế**, đối chiếu bằng GET độc lập trực tiếp trên Emulator: **PASS 100%** cùng đầy đủ các test cũ (`ERR-01..ERR-12`).

### 3.3. A3 (P3) — CLI subprocess bỏ qua URL kiểm thử

- **Nguyên nhân gốc:** `scripts/firebase/tests/import-safety.test.mjs` (dòng `183`, `197` cũ) gọi subprocess `verify-emulator-acceptance.mjs` mà không truyền `--emulator-url TEST_EMULATOR_URL`, đồng thời `verify-emulator-acceptance.mjs` dùng mặc định `DEFAULT_EMULATOR_URL` (`http://127.0.0.1:9000`) thay vì đọc `process.env.FOODAPP_TEST_EMULATOR_URL`.
- **Giải pháp đã triển khai:**
  - `verify-emulator-acceptance.mjs`: `parseArgs()` và `runSuite()` đọc `process.env.FOODAPP_TEST_EMULATOR_URL` làm mặc định và cho phép cờ `--emulator-url` ghi đè.
  - `scripts/firebase/tests/import-safety.test.mjs`: truyền tường minh `--emulator-url TEST_EMULATOR_URL` trong các lệnh gọi subprocess, đồng thời bổ sung bài test `A3 (P3)` khởi tạo proxy thật trên cổng động khác `9000` để kiểm chứng:
    1. Kiểm tra `argv` thực tế của subprocess chứa `--emulator-url <proxyOrigin>`.
    2. Chạy acceptance CLI hợp lệ với `--emulator-url <proxyOrigin>` → exit `0`, proxy ghi nhận trực tiếp lưu lượng tới namespace test (`> 0` request).
    3. Chạy acceptance CLI hợp lệ với `FOODAPP_TEST_EMULATOR_URL=<proxyOrigin>` (không truyền cờ) → exit `0`, proxy ghi nhận trực tiếp lưu lượng (`> 0` request).
    4. Chạy acceptance CLI với `--namespace demo-uilovefoodapp-default-rtdb` → exit `1`, mã `TEST_NAMESPACE_GUARD_ERROR`, proxy ghi nhận **0 request**.

---

## 4. Kiến trúc Android mới (B1–B4)

### 4.1. Sơ đồ luồng dữ liệu đầu cuối

```mermaid
flowchart LR
    RTDB["Firebase RTDB Emulator (debug: 10.0.2.2:9000 / demo-uilovefoodapp-default-rtdb)"] -->|"addValueEventListener (max 1/path)"| Repo["FoodRepositoryImpl (@Singleton, @ApplicationScope)"]
    Repo -->|"DataSnapshot.getValue(Dto)"| DTO["CategoryDto / FoodDto / StoreSettingsDto (@Keep, @PropertyName)"]
    DTO -->|"FoodMenuMapper (thuần, per-child safe)"| Domain["Category / Food / StoreSettings (Domain bất biến)"]
    Domain -->|"StateFlow<DataStreamState<T>> WhileSubscribed(5_000)"| VM["HomeViewModel / ItemListViewModel / FoodDetailViewModel"]
    VM -->|"combine + MenuFilters + SavedStateHandle"| UI["HomeScreen / ItemListScreen / FoodDetailScreen (collectAsStateWithLifecycle)"]
    UI -->|"VndFormatter (Long) + FoodAsyncImage (Coil 3)"| User["Hiển thị tiếng Việt & VNĐ"]
    UI -->|"ManagmentCart (CartList_v2, merge foodId)"| Cart["TinyDB (SharedPreferences)"]
```

### 4.2. Bảng đối chiếu schema cũ và mới, kiểu dữ liệu & fallback

| Node | Field cũ (bỏ) | Field mới (DTO → Domain) | Kiểu Kotlin | Quy tắc mapping / fallback |
|---|---|---|---|---|
| `Category` | `Id: Int` (index mảng) | `id` | `String?` → `String` | Khớp `snapshot.key`; fallback về `snapshot.key` khi `dto.id` thiếu/trống; từ chối bản ghi nếu `dto.id != snapshot.key` hoặc chứa ký tự Firebase cấm (`. $ # [ ] /` hoặc control chars). |
| `Category` | `Name: String` | `name` | `String?` → `String` | Bắt buộc không rỗng sau `trim()`. |
| `Category` | `ImagePath: String` | `imagePath` | `String?` → `String` | Qua `normalizeSafeImagePath`: chấp nhận `file:///android_asset/...` (giữ nguyên hoa/thường, `-`, `%HH`, tự chuẩn hóa khoảng trắng/`ñ` UTF-8) và `https://...`; chặn `http://`, `..`, `\`, `?`/`#` trên asset. |
| `Foods` | `Id: Int`, `CategoryId: String` (`"0".."7"`) | `id`, `categoryId` | `String?` → `String` | `id` theo quy tắc `resolveRecordId`; `categoryId` phải hợp lệ và được lọc đối chiếu tồn tại trong `Category` bởi `MenuFilters` (loại bỏ món mồ côi). |
| `Foods` | `Title`, `Description` | `name`, `description` | `String?` → `String` | Bắt buộc không rỗng sau `trim()`. |
| `Foods` | `Price: Double` (USD) | `priceVnd` | `Long?` → `Long` | Bắt buộc `> 0L`, tuyệt đối không tạo món giá `0` hay âm, không dùng `Double` cho tiền. |
| `Foods` | `Star: Double`, `Calorie: Int` | `rating`, `calories` | `Double?`, `Int?` | **Optional/nullable:** giữ nguyên `null` khi thiếu (ẩn kcal/sao trên UI), bảo toàn nguyên giá trị `0.0` / `0` hợp lệ; từ chối ngoài `[0.0, 5.0]`, `NaN` hoặc `< 0`. |
| `Foods` | `TimeValue: Int` | `preparationTimeMinutes` | `Int?` → `Int` | Bắt buộc `> 0`. |
| `Foods` | `BestFood: Boolean` | `isActive`, `isAvailable`, `isFeatured` | `Boolean?` → `Boolean` | Bắt buộc có mặt (không tự mặc định `true` để tránh cho đặt sai món thiếu cờ); gắn **cả `@get:PropertyName` lẫn `@set:PropertyName`** để Firebase `CustomClassMapper` không cắt tiền tố `is` của getter/setter Kotlin. |
| `Foods` | *(mới)* | `createdAt`, `updatedAt` | `Long?` → `Long` | Epoch milliseconds, `createdAt > 0L` và `updatedAt >= createdAt`. |
| `Foods` | `LocationId`, `LocationsId`, `PriceId`, `TimeId`, `numberInCart` | *(Loại bỏ hoàn toàn)* | — | `@IgnoreExtraProperties` bỏ qua trường thừa mà không sinh cảnh báo `ClassMapper`; số lượng giỏ tách sang `CartItem`. |
| `StoreSettings` | *(chưa có)* | `storeName`, `address`, `phone`, `isAcceptingOrders`, `openingTime`, `closingTime`, `timezone`, `shippingFeeVnd`, `freeShippingThresholdVnd`, `minimumOrderVnd`, `estimatedPreparationMinutes`, `updatedAt` | `String`, `Boolean`, `Long`, `Int` | `isAcceptingOrders` dùng `@get/@set:PropertyName("isAcceptingOrders")`; giờ `HH:mm` 24h; phí `>= 0L`; node thiếu trả `Success(null)`, node sai schema trả `Error(SchemaMappingException)`. |

### 4.3. Xử lý giỏ tạm, listener, retry, điều hướng và khôi phục tiến trình

- **Giỏ tạm tương thích ngược (`Helper/ManagmentCart.kt`, `Helper/TinyDB.java`):**
  - Đổi khóa lưu trữ sang `CartList_v2` (JSON array các `CartItem`: `foodId`, `foodName`, `imagePath`, `unitPriceVnd`, `quantity`).
  - Hoàn toàn **không đọc/không diễn giải** khóa cũ `CartList` (USD `Double`) sang VNĐ, **không gọi `SharedPreferences.clear()`** (bảo toàn mọi preference khác của ứng dụng).
  - Đọc bằng `JsonParser` + `BigDecimal` kiểm tra số nguyên dương (`unitPriceVnd > 0`, `quantity > 0`), bỏ qua phần tử/JSON hỏng mà không crash.
  - Gộp món theo **`foodId` ổn định** (không theo tên món), cập nhật lại giá/tên mới nhất khi thêm tiếp, chặn món `!food.canBeOrdered` (ẩn/hết hàng/giá `<= 0`) ở cả UI và logic, tính tổng bằng `Long` (`getTotalFeeVnd()`).
- **Quản lý listener & Retry (`FoodRepositoryImpl`):**
  - Mỗi đường dẫn `/Category`, `/Foods`, `/StoreSettings` được chia sẻ bởi đúng 1 `StateFlow<DataStreamState<T>>` thông qua `flatMapLatest` (trên `retryTrigger`) + `callbackFlow` (`addValueEventListener` / `awaitClose { removeEventListener }`) + `stateIn(applicationScope, SharingStarted.WhileSubscribed(5_000L), Loading)` dùng `@ApplicationScope` Hilt (không dùng `GlobalScope`).
  - Bảo đảm tối đa **1 listener hoạt động trên mỗi path** dù Home, ItemList và FoodDetail cùng thu thập; khi tất cả collector dừng > 5s, gỡ đúng instance đã đăng ký.
  - Phân biệt node trống (`!snapshot.exists()` → `Success(emptyList())` / `Success(null)`) với lỗi đọc (`onCancelled`) hoặc toàn bộ bản ghi sai schema (`rawCount > 0 && validItems.isEmpty()` → `Error(SchemaMappingException)`). Nếu chỉ 1 bản ghi con hỏng, bỏ qua bản ghi đó (ghi log cảnh báo) mà không làm crash app hay ẩn các món hợp lệ.
  - Khi mới mở app hoặc bấm Retry mà Emulator đang tắt, sau `10s` (`DEFAULT_INITIAL_CONNECT_TIMEOUT_MILLIS`) luồng báo `Error` và gỡ listener để UI hiện nút `Thử lại` (khi đã nhận snapshot đầu tiên, timeout bị hủy để duy trì kết nối realtime vô hạn). Bấm Retry tăng `retryTrigger`, thực sự đăng ký `ValueEventListener` mới.
  - Với `PublicStats/BestSelling`: theo đúng mục B2, chưa có màn hình consumer thống kê ở Task 3.2 nên không tạo code chết hay số liệu bán chạy giả; mục trên Trang chủ hiển thị rõ nhãn **`Món nổi bật`** theo `isFeatured`, tách biệt với bán chạy.
- **Điều hướng & Process Death (`Screen.kt`, `AppNavHost.kt`, `FoodDetailViewModel`):**
  - Route chi tiết là `detail/{foodId}`; `FoodDetailViewModel` đọc `foodId` và `KEY_QUANTITY` từ `SavedStateHandle`, tra cứu trực tiếp từ luồng `foodsState` + `categoriesState` + `storeSettingsState`.
  - Khi món đang mở bị ẩn (`isActive=false`) hoặc xóa: chuyển ngay sang `FoodDetailUiState.Unavailable` (`Món ăn hiện không còn phục vụ hoặc đã bị ẩn.` + nút `Quay lại`, ẩn footer). Khi chuyển sang hết hàng (`isAvailable=false`): hiện nhãn `Hết hàng`, banner thông báo, vô hiệu hóa `+/-` và nút `Tạm hết hàng`.
  - Bỏ hoàn toàn `FoodSelectionViewModel` và `LastFoodHolder`.

---

## 5. Hướng dẫn chạy lại từ máy sạch & kiểm tra không truy cập production

Đã cập nhật đầy đủ vào [docs/firebase-emulator-setup.md](./firebase-emulator-setup.md). Tóm tắt quy trình tái hiện trên Windows PowerShell:

```powershell
# 1. Thiết lập JDK 25 (JetBrains Runtime từ Android Studio)
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"

# 2. Terminal 1 — Khởi động Firebase RTDB Emulator riêng cho app (cổng 9000)
firebase emulators:start --only database --project demo-uilovefoodapp

# 3. Terminal 2 — Seed dữ liệu chuẩn vào development namespace & chạy bộ test Node/Firebase
node scripts/firebase/import-seed-emulator.mjs --emulator-url http://127.0.0.1:9000
node scripts/firebase/validate-seed.mjs --self-test
node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9000
$env:FOODAPP_TEST_EMULATOR_URL = "http://127.0.0.1:9000"
node --test scripts/firebase/tests/*.test.mjs
node --test scripts/firebase/tests/*.test.mjs
node scripts/firebase/verify-review-findings.mjs

# 4. Build Debug/Release, chạy JVM unit tests và Lint
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue

# 5. Khởi động AVD bằng Android CLI và chạy Instrumented Tests (gồm Firebase SDK thật)
android emulator start --headless Pixel_7a
.\gradlew.bat :app:connectedDebugAndroidTest
```

- **Kiểm tra không truy cập production:**
  - `debug` sử dụng riêng `app/src/debug/java/com/example/foodapp/di/FirebaseModule.kt` trỏ cứng `demo-uilovefoodapp-default-rtdb` + `useEmulator(10.0.2.2, 9000)` (cấu hình được qua `-PfirebaseEmulatorHost`/`-PfirebaseEmulatorPort`) và `app/src/debug/res/xml/network_security_config.xml` chỉ cho phép cleartext tới `10.0.2.2`, `127.0.0.1`, `localhost`.
  - Khi tắt Emulator cổng `9000`, app `debug` hiển thị lỗi + `Thử lại`, `adb logcat -d` ghi nhận `0` lần nhắc `foodapp-6ac14`.
  - Bản `release` dùng `app/src/release/java/com/example/foodapp/di/FirebaseModule.kt`, merged manifest không có `networkSecurityConfig`, `dexdump` trên `app-release-unsigned.apk` xác nhận `0` chuỗi `demo-uilovefoodapp`, `10.0.2.2`, `FIREBASE_EMULATOR`, `network_security_config` và `0` lời gọi `useEmulator`.

---

## 6. Môi trường, Android CLI, Android Skills, Lệnh thực thi & Đối chiếu Baseline

### 6.1. Phiên bản môi trường đã kiểm chứng

| Công cụ | Phiên bản thực tế |
|---|---|
| OS / Shell | Windows 11, Windows PowerShell 5.1 |
| JDK (`JAVA_HOME`) | JetBrains OpenJDK `25.0.3` (`C:\Program Files\Android\Android Studio\jbr`) |
| Android CLI (`android`) | `1.1.17123800` |
| Node.js / npm | `v24.22.2` / `11.19.1` |
| Firebase CLI | `15.39.0` (Database Emulator `v4.11.2`, UI `v1.15.0`) |
| AGP / Gradle / Hilt / KSP / Room | AGP `9.4.1`, Gradle `9.6.0`, Hilt `2.59.2`, KSP `2.3.15`, Room `2.8.5` |
| AVD đã chạy thật | `Pixel_7a` (API 35, `emulator-5554`), `Pixel_8_Pro` (API 36, `emulator-5556`) |

### 6.2. Android Skills đã tìm, đọc và áp dụng

| Tên skill | Đường dẫn `SKILL.md` | Nội dung hướng dẫn đã áp dụng |
|---|---|---|
| `android-cli` | `C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md` | Kiểm tra môi trường (`android info`, `sdk list`, `emulator list`), xác minh cú pháp qua `--help`, khởi động AVD bằng `android emulator start --headless <avd>`, kiểm tra APK (`android analyze --analysis=basic,optimization`), đọc cây UI (`android layout --device=... --flat --output=...`) và chụp màn hình (`android screen capture --device=... --output=...`). |
| `testing-setup` | `C:\Users\hai.tran3\.gemini\config\skills\testing-setup\SKILL.md` | Phân tầng kiểm thử: pure JVM tests cho mapper/formatter/filters/cart/ViewModels với `FakeFoodRepository` và `MainDispatcherRule`, tách rõ Compose instrumented tests với real Android SDK integration test chạy trên AVD + Firebase Emulator thật. |
| *(Tìm kiếm `firebase`)* | Không có (`android skills find firebase` → `No skills found matching 'firebase'`) | Ghi nhận không có Android Skill chuyên biệt cho Firebase Emulator; áp dụng tài liệu chính thức Firebase RTDB/Emulator & Android Networking KB cùng Firebase CLI/Node.js built-in test runner. |

### 6.3. Nhật ký lệnh đã chạy thực tế & kết quả

| # | Lệnh thực tế | Exit code | Kết quả tóm tắt |
|---|---|---:|---|
| 1 | `android info`, `android skills list`, `android skills find testing`, `android skills find firebase`, `android sdk list`, `android emulator list` | `0` | Xác nhận SDK, 2 AVD (`Pixel_7a`, `Pixel_8_Pro`), kỹ năng `android-cli` & `testing-setup`, không có skill `firebase`. |
| 2 | `node scripts/firebase/import-seed-emulator.mjs --emulator-url http://127.0.0.1:9000` | `0` | Seed nguyên tử 9 danh mục, 64 món, 12 trường `StoreSettings` vào `demo-uilovefoodapp-default-rtdb`, read-back khớp 100%. |
| 3 | `node scripts/firebase/validate-seed.mjs --self-test` | `0` | **23/23 PASS** (`NEG-01..NEG-23`), 0 errors, 0 warnings, 73 ảnh hoạt động + 10 ảnh legacy. |
| 4 | `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9000` | `0` | **18/18 PASS** (`SEED-01..SEED-18`) trên `demo-uilovefoodapp-test-default-rtdb`. |
| 5 | `$env:FOODAPP_TEST_EMULATOR_URL="http://127.0.0.1:9000"; node --test scripts/firebase/tests/*.test.mjs` *(chạy 2 lần liên tiếp)* | `0` / `0` | **Lần 1: 36/36 PASS**; **Lần 2: 36/36 PASS** (không ghi dữ liệu development). |
| 6 | `node scripts/firebase/verify-review-findings.mjs` | `0` | **8/8 PASS** trên Emulator sở hữu riêng (`dbPort=63346`, `hubPort=63347`, `dbPid=32592`) chạy song song Emulator cổng `9000`. |
| 7 | `.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue` | `0` | Debug & Release APK build thành công (0 cảnh báo Kotlin), **31/31 JVM tests PASS**, Lint **0 errors, 35 warnings**. |
| 8 | `android analyze --analysis=basic,optimization app\build\outputs\apk\debug\app-debug.apk` & `app-release-unsigned.apk` | `0` / `0` | Debug DEX `38.12 MB` (obfuscation `0.97%`); Release DEX `6.03 MB` (obfuscation `64.51%`, giảm `84.2%`). |
| 9 | `dexdump` trên `classes.dex` của `app-release-unsigned.apk` | `0` | Giữ nguyên `CategoryDto`, `FoodDto`, `StoreSettingsDto` (`<init>()V`, `isActive/setActive`, `isAvailable/setAvailable`, `isFeatured/setFeatured`, `isAcceptingOrders/setAcceptingOrders`); **0** chuỗi debug/Emulator; `FirebaseModule` chỉ gọi `getInstance(productionUrl)`. |
| 10 | `.\gradlew.bat :app:connectedDebugAndroidTest` *(trên cả `Pixel_7a` API 35 & `Pixel_8_Pro` API 36)* | `0` | **8/8 PASS trên `Pixel_7a` + 8/8 PASS trên `Pixel_8_Pro`** (16/16 lượt chạy thiết bị, gồm Compose, legacy cart và real Firebase Android SDK + 73 APK assets + Guest write `PERMISSION_DENIED`). |
| 11 | `codegraph sync` & `codegraph cycles` | `0` | `[OK] No circular imports found`. |

### 6.4. Đối chiếu Baseline kiểm thử & Lint

| Nhóm kiểm thử | Baseline Task 3.1.2 | Kết quả Task 3.2 | Chênh lệch & giải thích |
|---|---:|---:|---|
| Validator (`validate-seed --self-test`) | 23 | **23** | Giữ nguyên đủ `NEG-01..NEG-23`. |
| Acceptance (`verify-emulator-acceptance`) | 18 | **18** | Giữ nguyên đủ `SEED-01..SEED-18`. |
| Node regression (`node --test`) | 31 | **36** | **+5 tests mới**: `A1-01..A1-06` (3 test nhóm trong `harness-isolation.test.mjs`), `A2` (`502/503/504` cho PATCH/Rules trong `error-classification.test.mjs`), `A3` (proxy cổng khác `9000` cho CLI/env trong `import-safety.test.mjs`). |
| Harness độc lập (`verify-review-findings`) | 8 | **8** | Giữ nguyên đủ 8 kịch bản độc lập nhưng nâng cấp chạy trên cổng động & kiểm tra sở hữu 4 lớp. |
| Android JVM unit tests (`testDebugUnitTest`) | 26 | **31** | **+5 net tests**: xóa `FoodSelectionViewModelTest` (3 tests gắn API tạm đã loại bỏ) và gộp test single-shot cũ; bổ sung mới `FoodMenuMapperTest` (7), `VndFormatterTest` (3), `MenuFiltersTest` (2), `ManagmentCartTest` (3), cùng các test chia sẻ 1 listener/timeout/SavedStateHandle. |
| Android Instrumented tests (`connectedDebugAndroidTest`) | 4 | **8** *(chạy trên 2 AVD = 16 lượt)* | **+4 tests mới**: thêm 1 test nâng cấp giỏ legacy (`ReviewFixesComposeTest`) và 3 bài test tích hợp Firebase Android SDK thật (`FirebaseSdkEmulatorIntegrationTest`). |
| Android Lint (`lintDebug`) | 0 errors, 35 warnings | **0 errors, 35 warnings** | Phát hiện 4 cảnh báo mới ở lần build đầu (`ModifierParameter` x2, `UnusedResources` `label_rating_format`, `PluralsCandidate` `kcal`) và đã xử lý sạch để giữ nguyên 35 cảnh báo có sẵn. |

### 6.5. Sự cố thực tế đã gặp trong quá trình kiểm thử & cách xử lý

1. **Bug thật phát hiện bởi `FirebaseSdkEmulatorIntegrationTest` (`FirebaseDatabase.useEmulator` cache-miss):** Ở lần chạy đầu trên cả 2 AVD, test 1 (`unauthenticatedGuestWriteToMenu`) PASS trong `251ms`, nhưng test 2 (`realFirebaseAndroidSdk_readsSeed`) timeout `15s` kèm logcat `PersistentConnection: pc_1 - Firebase Database connection was forcefully killed by the server`. Nguyên nhân: trong Firebase Android SDK `23.0.0`, `db.useEmulator()` thay đổi in-place khóa `RepoInfo` trong `HashMap` nội bộ của `FirebaseDatabaseComponent`, nên lần gọi `FirebaseDatabase.getInstance(url)` thứ 2 bị cache-miss và tạo instance mới không gắn `useEmulator` (cờ boolean cũ chặn gọi lại `useEmulator`). **Cách sửa:** cache trực tiếp instance `cachedEmulatorDatabase: FirebaseDatabase?` trong `src/debug/.../FirebaseModule.kt` → lần chạy lại đạt **16/16 PASS** trên cả 2 AVD!
2. **`verify-review-findings.mjs` gặp `ECONNRESET` khi máy chạy song song 2 AVD boot:** Proxy nội bộ dùng `keepAliveTimeout` mặc định `5s`, gây đóng kết nối khi chịu tải nặng. Sau khi đặt `server.keepAliveTimeout = 60_000` và `server.headersTimeout = 65_000` (giữ nguyên chuẩn HTTP/1.1 tránh lỗi undici `assert(!this.paused)` trên Node 24 khi ép `Connection: close`), harness đạt **8/8 PASS** ổn định.
3. **Windows Job Object đóng AVD khi `run_command` kết thúc:** Khi chạy `android emulator start --headless` như lệnh thường, shell thoát kéo theo `qemu-system-x86_64` bị tắt. Đã khởi động AVD dưới dạng daemon giữ tiến trình qua `Wait-Process -Id <emuPid>` và tắt gọn bằng `adb emu kill` khi hoàn tất.

---

## 7. Kiểm thử trực quan, Đồng bộ 2 thiết bị (`TC28`), Process Death (`TC18`) & Phân loại bằng chứng

### 7.1. Phân loại rạch ròi phạm vi Mock / Proxy / RTDB thật / Android SDK thật

| Loại kiểm chứng | Các thành phần / bài test cụ thể |
|---|---|
| **Mock / Fake thuần (JVM)** | `FoodMenuMapperTest`, `VndFormatterTest`, `MenuFiltersTest` (đọc thật `firebase-seed.json`), `ManagmentCartTest`, `HomeViewModelTest`, `ItemListViewModelTest`, `FoodDetailViewModelTest`, `FoodRepositoryImplTest` (mock `FirebaseDatabase`/`DataSnapshot` để kiểm chứng chính xác số lần gọi `addValueEventListener`/`removeEventListener` và virtual time `5s`/`10s`), 3 test Compose UI trong `ReviewFixesComposeTest`. |
| **Proxy HTTP cục bộ + RTDB Emulator thật** | `A2` (`error-classification.test.mjs`), `A3` (`import-safety.test.mjs`), `verify-review-findings.mjs` (đo chính xác 0 request ghi lên dev namespace và tiêm lỗi `502/503/504`/drop socket trước & sau khi RTDB thật ghi). |
| **Firebase RTDB Emulator thật (REST/Admin/JWT)** | `import-seed-emulator.mjs`, `verify-emulator-acceptance.mjs` (`SEED-01..18`), `atomic-import.test.mjs`, `security-rules.test.mjs` (`RULE-01..23`), `emulator-verification.test.mjs`. |
| **Android SDK thật + Firebase Android SDK thật + RTDB Emulator thật + APK thật** | `FirebaseSdkEmulatorIntegrationTest` (cả 2 AVD), test nâng cấp giỏ `SharedPreferences` thật trong `ReviewFixesComposeTest`, toàn bộ luồng live `TC28` trên `Pixel_7a` & `Pixel_8_Pro`, `TC18` (`am kill` process death) trên `Pixel_7a`, và kịch bản ngắt/nối lại Emulator trên `Pixel_7a`. |

### 7.2. Bảng Expected / Actual trên `Pixel_7a` (API 35) và `Pixel_8_Pro` (API 36)

| Kịch bản | Expected | Actual — `Pixel_7a` (`emulator-5554`) | Actual — `Pixel_8_Pro` (`emulator-5556`) | Ảnh minh chứng |
|---|---|---|---|---|
| **Trang chủ (Home)** | Tên quán `Love Food Kitchen`, badge `Đang nhận đơn • 08:00 - 22:00`, phí giao `15.000 ₫ • Miễn phí từ 150.000 ₫`, 9 danh mục tiếng Việt, mục `Món nổi bật` với giá VNĐ | Khớp 100% qua `android layout` & ảnh chụp | Khớp 100% qua `android layout` & ảnh chụp | [01-pixel7a-home.png](./asset-review/task-03-2/01-pixel7a-home.png), [02-pixel8pro-home.png](./asset-review/task-03-2/02-pixel8pro-home.png) |
| **Danh mục `Burger` & nhãn `Hết hàng`** | Hiện danh sách Burger tiếng Việt, giá VNĐ, món còn bán có `+ Thêm`, `food_014` (`isAvailable=false`) hiện nhãn `Hết hàng` và không có `+ Thêm`, không hiện món ẩn | Khớp 100% (ảnh `Spicy Jalapeño Burger.jpg` hiển thị sắc nét) | Khớp 100%, `food_014` hiển thị rõ badge vàng `Hết hàng`, giá `59.000 ₫` | [03-pixel7a-itemlist-burger.png](./asset-review/task-03-2/03-pixel7a-itemlist-burger.png), [03-pixel8pro-itemlist-burger-outofstock.png](./asset-review/task-03-2/03-pixel8pro-itemlist-burger-outofstock.png) |
| **Chi tiết `food_010` (ký tự đặc biệt `ñ` / `%C3%B1`, `%20`)** | Mở ảnh `Spicy%20Jalape%C3%B1o%20Burger.jpg`, giá `65.000 ₫`, `18 phút`, `680 kcal`, `4.7`, ngưỡng freeship `150.000 ₫`, gợi ý loại trừ `food_010` | Khớp 100% | Khớp 100% | [04-pixel7a-detail-jalapeno-before.png](./asset-review/task-03-2/04-pixel7a-detail-jalapeno-before.png), [05-pixel8pro-detail-jalapeno-before.png](./asset-review/task-03-2/05-pixel8pro-detail-jalapeno-before.png) |
| **TC28-A: Đổi giá `65.000 → 75.000 ₫` + ảnh HTTPS** | Tự đồng bộ không cần reload: đơn giá & tổng chân trang thành `75.000 ₫`, ảnh HTTPS `https://www.gstatic.com/webp/gallery/4.sm.jpg` tải thành công | Tự cập nhật tức thời `75.000 ₫` + ảnh HTTPS hiển thị rõ | Tự cập nhật tức thời `75.000 ₫` + ảnh HTTPS hiển thị rõ | [06-pixel7a-tc28-price-https-sync.png](./asset-review/task-03-2/06-pixel7a-tc28-price-https-sync.png), [07-pixel8pro-tc28-price-https-sync.png](./asset-review/task-03-2/07-pixel8pro-tc28-price-https-sync.png) |
| **TC28-B: Chuyển `isAvailable=false` khi đang mở** | Tự hiện badge `Hết hàng`, banner `Món ăn hiện tạm hết hàng.`, khóa `+/-`, footer đổi sang nút xám `Tạm hết hàng` không bấm được | Tự cập nhật tức thời đúng 100% | Tự cập nhật tức thời đúng 100% | [08-pixel7a-tc28-outofstock-sync.png](./asset-review/task-03-2/08-pixel7a-tc28-outofstock-sync.png), [09-pixel8pro-tc28-outofstock-sync.png](./asset-review/task-03-2/09-pixel8pro-tc28-outofstock-sync.png) |
| **TC28-C: Ẩn món `isActive=false` khi đang mở** | Chuyển ngay sang màn `Món ăn hiện không còn phục vụ hoặc đã bị ẩn.` + nút `Quay lại`, ẩn footer | Tự cập nhật tức thời đúng 100% | Tự cập nhật tức thời đúng 100% | [10-pixel7a-tc28-hidden-sync.png](./asset-review/task-03-2/10-pixel7a-tc28-hidden-sync.png), [11-pixel8pro-tc28-hidden-sync.png](./asset-review/task-03-2/11-pixel8pro-tc28-hidden-sync.png) |
| **TC28-D: Cập nhật `StoreSettings` (`isAcceptingOrders=false`, phí `20.000`/`200.000`) & khôi phục seed** | Banner Home đổi sang vàng `Quán tạm ngừng nhận đơn` + `Phí giao 20.000 ₫ • Miễn phí từ 200.000 ₫`; sau khi chạy `import-seed-emulator.mjs`, tự quay về `Đang nhận đơn • 08:00 - 22:00` | Tự cập nhật & tự khôi phục đúng 100% | Tự cập nhật & tự khôi phục đúng 100% | [12-pixel7a-tc28-storesettings-sync.png](./asset-review/task-03-2/12-pixel7a-tc28-storesettings-sync.png), [13-pixel8pro-tc28-storesettings-sync.png](./asset-review/task-03-2/13-pixel8pro-tc28-storesettings-sync.png) |
| **TC18: Process Death thật (`am kill`) + asset `Meat Feast pizza.jpg` + Thêm giỏ** | `food_006` SL `3` (`477.000 ₫`), Toast `Đã thêm vào giỏ hàng`; sau `HOME → am kill → Recents`, tiến trình mới khôi phục đúng `food_006`, SL `3`, `477.000 ₫`, Back về `Pizza → Home` | `PID 5319 → rỗng → PID 5796`; khôi phục 100% nội dung, SL `3`, ảnh `Meat Feast pizza.jpg`, back stack `Detail → Pizza → Home` | *(Chạy xác minh trên `Pixel_7a`)* | [14-pixel7a-tc18-before-process-death.png](./asset-review/task-03-2/14-pixel7a-tc18-before-process-death.png), [15-pixel7a-tc18-after-process-death.png](./asset-review/task-03-2/15-pixel7a-tc18-after-process-death.png) |
| **Ngắt & kết nối lại Emulator (`debug`)** | Tắt cổng `9000` → không fallback production (`0` hit `foodapp-6ac14`), hiện lỗi tiếng Việt + `Thử lại`; bật & seed lại Emulator → bấm `Thử lại` hồi phục 100% | `PORT_9000_OPEN=False`, `PROD_HITS_WHILE_DISCONNECTED=0`, hiện lỗi sạch, bấm `Thử lại` hồi phục đầy đủ thực đơn | *(Chạy xác minh trên `Pixel_7a`)* | [16-pixel7a-emulator-disconnected-error.png](./asset-review/task-03-2/16-pixel7a-emulator-disconnected-error.png), [17-pixel7a-emulator-reconnected-recovered.png](./asset-review/task-03-2/17-pixel7a-emulator-reconnected-recovered.png) |

### 7.3. Ảnh minh chứng trực quan tiêu biểu (tất cả 18 ảnh đã được mở xem kiểm tra)

#### Trang chủ 2 thiết bị (`Pixel_7a` & `Pixel_8_Pro`) & Danh mục `Burger` (có `Hết hàng`)

| `Pixel_7a` — Home | `Pixel_8_Pro` — Home | `Pixel_8_Pro` — ItemList (`Hết hàng`) |
|---|---|---|
| ![Pixel 7a Home](./asset-review/task-03-2/01-pixel7a-home.png) | ![Pixel 8 Pro Home](./asset-review/task-03-2/02-pixel8pro-home.png) | ![Pixel 8 Pro Burger Out of Stock](./asset-review/task-03-2/03-pixel8pro-itemlist-burger-outofstock.png) |

#### Đồng bộ realtime 2 thiết bị (`TC28`: Giá + HTTPS, Hết hàng, Ẩn món, `StoreSettings`)

| `Pixel_7a` — Chi tiết `Jalapeño` trước sửa | `Pixel_7a` — TC28 Giá `75.000 ₫` + HTTPS | `Pixel_8_Pro` — TC28 Giá `75.000 ₫` + HTTPS |
|---|---|---|
| ![Pixel 7a Jalapeno Before](./asset-review/task-03-2/04-pixel7a-detail-jalapeno-before.png) | ![Pixel 7a TC28 Price HTTPS](./asset-review/task-03-2/06-pixel7a-tc28-price-https-sync.png) | ![Pixel 8 Pro TC28 Price HTTPS](./asset-review/task-03-2/07-pixel8pro-tc28-price-https-sync.png) |

| `Pixel_7a` — TC28 `isAvailable=false` | `Pixel_7a` — TC28 `isActive=false` | `Pixel_8_Pro` — TC28 `StoreSettings` tạm ngừng |
|---|---|---|
| ![Pixel 7a TC28 Out of Stock](./asset-review/task-03-2/08-pixel7a-tc28-outofstock-sync.png) | ![Pixel 7a TC28 Hidden](./asset-review/task-03-2/10-pixel7a-tc28-hidden-sync.png) | ![Pixel 8 Pro TC28 StoreSettings](./asset-review/task-03-2/13-pixel8pro-tc28-storesettings-sync.png) |

#### Process Death thật (`TC18` — `PID 5319 → 5796`) & Ngắt/Nối lại Emulator (`debug`)

| `Pixel_7a` — TC18 Trước `am kill` (SL 3, Toast giỏ) | `Pixel_7a` — TC18 Sau `am kill` → Recents | `Pixel_7a` — Mất kết nối Emulator | `Pixel_7a` — Phục hồi sau `Thử lại` |
|---|---|---|---|
| ![Pixel 7a TC18 Before](./asset-review/task-03-2/14-pixel7a-tc18-before-process-death.png) | ![Pixel 7a TC18 After](./asset-review/task-03-2/15-pixel7a-tc18-after-process-death.png) | ![Pixel 7a Disconnected](./asset-review/task-03-2/16-pixel7a-emulator-disconnected-error.png) | ![Pixel 7a Recovered](./asset-review/task-03-2/17-pixel7a-emulator-reconnected-recovered.png) |

---

## 8. Tồn đọng, Rủi ro phát hành & Đề xuất bước tiếp theo

### 8.1. Tồn đọng theo mức độ

| Mức độ | Hạng mục | Ghi chú |
|---|---|---|
| **High (Release blocker)** | **Chênh lệch schema giữa code Android mới và Firebase production hiện tại (`foodapp-6ac14`)** | Firebase production vẫn đang chứa dữ liệu schema cũ (tiếng Anh, giá USD `Price`, `Id` kiểu số, `BestFood`). Nếu phát hành APK `release` hiện tại trỏ vào production khi chưa chuyển đổi dữ liệu production sang schema mới, `FoodRepositoryImpl` sẽ từ chối toàn bộ bản ghi không hợp lệ và báo `SchemaMappingException` (`Không thể tải danh mục/danh sách món ăn`) thay vì làm crash ứng dụng hay hiển thị sai giá USD thành VNĐ. **Điều kiện bắt buộc trước khi phát hành:** (1) backup lại production ngay trước giờ chuyển đổi, (2) đóng băng ghi tạm thời, (3) import đồng bộ bộ dữ liệu schema mới + deploy Security Rules tương ứng, (4) smoke test trên bản release kết nối môi trường staging/production trước khi rollout người dùng. |
| **Low** | `TinyDB.java` và `ManagmentCart.kt` còn lưu giỏ tạm trên `SharedPreferences` (`CartList_v2`) | Đúng phạm vi Task 3.2 (chưa chuyển sang Room); vẫn có 2 ghi chú javac `-Xlint:deprecation`/`unchecked` có sẵn từ trước của `TinyDB.java` (sẽ được thay thế khi triển khai Room Cart ở Task 4). |
| **Low** | Chưa kiểm thử thiết bị Android thật qua USB (`adb reverse`) trong phiên này | Môi trường chỉ có 2 AVD (`Pixel_7a`, `Pixel_8_Pro`), không gắn thiết bị USB vật lý; đã cập nhật đầy đủ hướng dẫn `-PfirebaseEmulatorHost=127.0.0.1` + `adb reverse tcp:9000 tcp:9000` trong `docs/firebase-emulator-setup.md`. |
| **Low** | Cảnh báo `Lint` giữ nguyên `35 warnings` có sẵn | Gồm 19 `UsingMaterialAndMaterial3Libraries` (chưa migrate M2→M3 ngoài phạm vi), 7 `NewerVersionAvailable`, 5 `UnusedResources` (`colors.xml`), 2 `GradleDependency`, 1 `RedundantLabel`, 1 `AndroidGradlePluginVersion`. Không phát sinh thêm cảnh báo nào từ Task 3.2. |

### 8.2. Các quyết định kỹ thuật bổ sung ngoài hướng dẫn cơ bản

1. **Tách `FirebaseModule` theo source set `src/debug` và `src/release` kèm cache `cachedEmulatorDatabase`:** bảo đảm ở mức biên dịch rằng bytecode `release` không chứa bất kỳ lời gọi `useEmulator` hay chuỗi debug nào, đồng thời khắc phục triệt để bug cache-miss `RepoInfo` của Firebase Android SDK khi `provideFirebaseDatabase()` được gọi lại trong môi trường test.
2. **Initial connect timeout `10s` trong `FoodRepositoryImpl`:** vì Firebase RTDB SDK tự động thử nối lại WebSocket vô hạn khi cổng `9000` bị đóng ở lần khởi chạy đầu (không tự gọi `onCancelled`), timeout `10s` chỉ áp dụng trước snapshot đầu tiên giúp người dùng nhận trạng thái lỗi thân thiện + nút `Thử lại` thay vì vòng quay vô tận, đồng thời hủy ngay sau snapshot đầu để không làm gián đoạn luồng realtime dài hạn.
3. **Tăng `keepAliveTimeout` lên `60s` trong proxy của `verify-review-findings.mjs`:** loại bỏ hoàn toàn `ECONNRESET` do keep-alive timeout mặc định `5s` khi máy chạy song song nhiều tiến trình kiểm thử.

### 8.3. Đề xuất bước tiếp theo

- Dừng tại đây để tiến hành **Codex independent code review** cho Task 3.2.
- Sau khi Task 3.2 được duyệt, chuyển sang **Task 4** (Room Database cho giỏ hàng `cart_items`, thay thế `TinyDB`/`ManagmentCart`, màn hình Giỏ hàng và các bước Auth/Checkout theo kế hoạch `docs/foodapp-development-plan.md`).
