# Task 2.1 – Báo cáo sửa 4 vấn đề sau review MVVM và Hilt

**Dự án:** `UILoveFoodApp` (`C:\BACKUP\IdeaProjects\UILoveFoodApp`)  
**Ngày hoàn thành:** 14/12/2026  
**Phạm vi:** Khắc phục đúng 4 phát hiện từ đợt code review Task 2 (`P2-01`, `P2-02`, `P3-01`, `P3-02`), bổ sung regression test (JVM unit test + Compose instrumented test), cập nhật hiệu chỉnh sau review trong `docs/task-02-mvvm-hilt-integration-report.md` và giữ toàn bộ thay đổi trong working tree để review trước khi commit. Hai góp ý cũ của Task 1 (`room-ktx`, kết luận R8) đã đóng và được giữ nguyên.

---

## 1. Tóm tắt kết quả

| Mã | Nội dung phát hiện | Trạng thái | Tóm tắt xử lý & kiểm chứng |
|---|---|---|---|
| **P2-01** | Dừng tự động retry khi tải danh mục bị lỗi | **PASS** | Xóa `SideEffect { viewModel.loadCategory(categoryId) }` khỏi `ItemListRoute` (`SavedStateHandle` là nguồn khởi tạo duy nhất); sửa `ItemListViewModel.loadCategory` bỏ qua cùng `categoryId` kể cả khi `uiState` là `Error`. Kiểm chứng bằng `ItemListViewModelTest` (JVM) và `ReviewFixesComposeTest` (Compose UI trên `Pixel_7a`). |
| **P2-02** | Gỡ đúng Firebase listener khi hủy lượt đọc đang chờ | **PASS** | Thay `addListenerForSingleValueEvent(listener)` bằng `addValueEventListener(listener)` + `AtomicBoolean` giới hạn 1 kết quả + `close()` + `awaitClose { query.removeEventListener(listener) }` cho cả `getBestFoods()` và `getFoodsByCategory()`. Kiểm chứng ở ranh giới `Query` bằng 9 test MockK trong `FoodRepositoryImplTest` (`assertSame` giữa listener đăng ký và listener gỡ). |
| **P3-01** | Hiển thị thông báo lỗi phù hợp cho người dùng | **PASS** | Đổi `UiState.Error` từ `message: String` sang `@StringRes val messageResId: Int`, dùng `error_load_categories`, `error_load_foods` và `error_load_recommended_foods`; ghi log kỹ thuật bằng `java.util.logging.Logger` (giữ ViewModel độc lập `Context`). Kiểm chứng bằng JVM unit test + Compose UI test với exception có message kỹ thuật khác rỗng. |
| **P3-02** | Sửa test reset số lượng khi chuyển món | **PASS** | Logic `FoodDetailViewModel.syncFood` đã đúng; sửa `FoodDetailViewModelTest.quantity_incrementsDecrementsClampsAtOneAndResetsOnFoodSwitch` kiểm tra tuần tự Pizza (`1 → 3`), đồng bộ lại Pizza (`3`), Burger (`numberInCart = 5 → 5`), Sushi (`numberInCart = 0 → 1`). |

---

## 2. Công cụ, Android Skills và CodeGraph đã sử dụng

### 2.1. Android CLI (`android`)

Phiên bản xác minh: `1.1.17123800` (launcher `1.0.16625370`), SDK `C:\Users\hai.tran3\AppData\Local\Android\Sdk`.

| Lệnh thực tế đã chạy | Exit code | Kết quả liên quan |
|---|---:|---|
| `android info` | `0` | Xác nhận `sdk: C:\Users\hai.tran3\AppData\Local\Android\Sdk`, `version: 1.1.17123800`, `launcher_version: 1.0.16625370`. |
| `android skills list` | `0` | Xác nhận các Android Skills đã cài cho Antigravity, bao gồm `android-cli` và `testing-setup`. |
| `android emulator list` | `0` | Phát hiện 2 AVD sẵn có: `Pixel_7a`, `Pixel_8_Pro`. |
| `android docs search "SavedStateHandle ViewModel Navigation Compose"` & `"UI state error handling ViewModel"` | `0` | Tra cứu tài liệu Android Knowledge Base (`viewmodel-savedstate`, `state-saving`, `stateholders`). |
| `android studio version-lookup io.mockk:mockk` | `1` | Trả về `No compatible Studio instances found` (Android Studio không mở tại thời điểm chạy); đã tra cứu phiên bản `io.mockk:mockk:1.14.13` trên Maven Central và xác minh resolve + lint trực tiếp qua Gradle (`0` cảnh báo `NewerVersionAvailable`). |
| `android run --apks="app\build\outputs\apk\debug\app-debug.apk"` | `0` | Cài đặt `app-debug.apk` (`Standard Install: Sent 23.33 MB (1 APK)`) lên `Pixel_7a` (`emulator-5554`). |
| `android layout --flat` | `0` | Kiểm chứng live UI Home (`Pizza`, `Margherita`, `Foods for you`) và sau khi nhấn `Pizza` mở danh sách món qua `SavedStateHandle` (`Margherita`, `Pepperoni`). |

### 2.2. Android Skills đã đọc và áp dụng

| Tên Skill | Đường dẫn | Nội dung áp dụng trong Task 2.1 |
|---|---|---|
| `android-cli` | `C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md` | Quy trình dùng `android info`, `skills list`, `docs search`, `emulator list`, `run`, `layout --flat` và tương tác thiết bị. |
| `testing-setup` | `C:\Users\hai.tran3\.gemini\config\skills\testing-setup\SKILL.md` & `references/android/develop/ui/compose/testing/common-patterns.md` | (1) Bước 3–4: chỉ cài `io.mockk:mockk` khi không thể fake trực tiếp class SDK có constructor package-private (`FirebaseDatabase`/`DatabaseReference`/`Query`/`DataSnapshot`); (2) Bước 6 & `common-patterns.md`: viết Compose UI behavior test cô lập bằng `createAndroidComposeRule<ComponentActivity>()` (cập nhật lên API `v2.createAndroidComposeRule` không deprecated), đọc string resource từ `activity.getString(...)` và assert bằng semantic matcher (`onNodeWithText`). |

### 2.3. CodeGraph (trước và sau khi sửa, theo `AGENTS.md`)

MCP tool `codegraph_explore` không có trong danh sách tool phiên này; đã chạy CLI `codegraph` với đường dẫn tuyệt đối `"C:\BACKUP\IdeaProjects\UILoveFoodApp"` **trước khi đọc source code**:

| Lệnh CodeGraph thực tế | Exit code | Kết quả chính |
|---|---:|---|
| `codegraph status "C:\BACKUP\IdeaProjects\UILoveFoodApp"` | `0` | Xác nhận index hiện hữu trước khi phân tích. |
| `codegraph explore -p "C:\BACKUP\IdeaProjects\UILoveFoodApp" --max-files 15 "loadCategory retry ItemListRoute ItemListViewModel"` | `0` | Xác định chuỗi `AppNavHost → ItemListRoute (SideEffect) → ItemListViewModel.loadCategory`. |
| `codegraph explore -p "C:\BACKUP\IdeaProjects\UILoveFoodApp" --max-files 15 "getBestFoods getFoodsByCategory observeCategories FoodRepositoryImpl"` | `0` | Xác định toàn bộ caller của `getBestFoods` (`HomeViewModel`, `FoodDetailViewModel`) và `getFoodsByCategory` (`ItemListViewModel`). |
| `codegraph explore -p "C:\BACKUP\IdeaProjects\UILoveFoodApp" --max-files 15 "UiState ErrorStateView HomeViewModel FoodDetailViewModel HomeScreen CategorySection RecommendedList"` | `0` | Xác định đủ 4 vị trí hiển thị `UiState.Error` trên 3 màn hình (`CategorySection`, `HomeScreen`, `ItemListScreen`, `RecommendedList`). |
| `codegraph explore -p "C:\BACKUP\IdeaProjects\UILoveFoodApp" --max-files 10 "FoodDetailViewModelTest syncSelectedFood increaseQuantity decreaseQuantity"` | `0` | Xác định phạm vi ảnh hưởng của `FoodDetailViewModelTest`. |
| `codegraph impact -p "C:\BACKUP\IdeaProjects\UILoveFoodApp" <symbol>` cho `loadCategory`, `retry`, `getBestFoods`, `getFoodsByCategory`, `UiState`, `ErrorStateView` | `0` | Lập đầy đủ blast radius: `loadCategory` (8 symbol), `retry` (2), `getBestFoods` (3 định nghĩa), `getFoodsByCategory` (3 định nghĩa), `UiState` (36 symbol), `ErrorStateView` (14 symbol). |
| `codegraph sync "C:\BACKUP\IdeaProjects\UILoveFoodApp"` & `codegraph cycles "C:\BACKUP\IdeaProjects\UILoveFoodApp"` *(sau khi sửa)* | `0` | Đồng bộ 16 file thay đổi; `[OK] No circular imports found`. |

---

## 3. Chi tiết xử lý 4 phát hiện review

### 3.1. P2-01 — Dừng tự động retry khi tải danh mục bị lỗi

- **Nguyên nhân:**
  1. `ItemListRoute` gọi `SideEffect { viewModel.loadCategory(categoryId) }` sau mỗi lần recomposition.
  2. Trong `ItemListViewModel.loadCategory(categoryId)`, điều kiện bảo vệ cũ là `if (current != null && current.categoryId == categoryId && uiState.value !is UiState.Error) return`. Khi truy vấn thất bại và `uiState` chuyển sang `UiState.Error`, màn hình recompose kích hoạt `SideEffect` → gọi lại `loadCategory(categoryId)` → do `uiState.value is UiState.Error` nên lại tạo `CategoryRequest` mới, gây vòng lặp tự động `Loading ↔ Error` khi Firebase liên tục từ chối đọc.
- **File và dòng đã sửa:**
  - `app/src/main/java/com/example/foodapp/core/navigation/AppNavHost.kt` (`L54-L65`): bỏ đọc/truyền `categoryId` sang `ItemListRoute`; `SavedStateHandle` của `NavBackStackEntry` là nguồn duy nhất cung cấp `Screen.Items.ARG_ID`.
  - `app/src/main/java/com/example/foodapp/feature/itemlist/ItemListScreen.kt` (`L11-L13`, `L33-L49`): xóa import `SideEffect`, bỏ tham số `categoryId` và khối `SideEffect { viewModel.loadCategory(categoryId) }` trong `ItemListRoute`.
  - `app/src/main/java/com/example/foodapp/feature/itemlist/ItemListViewModel.kt` (`L74-L84`): sửa điều kiện `loadCategory` thành `if (current?.categoryId == categoryId) return` — bỏ hoàn toàn điều kiện `&& uiState.value !is UiState.Error`. Chỉ `retry()` (`L86-L89`) tạo request mới cho cùng danh mục; `loadCategory` với danh mục khác vẫn đổi danh mục và hủy request cũ qua `flatMapLatest`.
- **Tên test & hành vi kiểm tra:**
  1. `ItemListViewModelTest.errorState_staysStableOnRepeatedLoadCategoryAndRetriesOncePerRetryCall` (`app/src/test/java/com/example/foodapp/feature/itemlist/ItemListViewModelTest.kt:176-235`):
     - Khởi tạo `ItemListViewModel` qua `SavedStateHandle(mapOf(Screen.Items.ARG_ID to "2"))` với repository trả lỗi.
     - Kiểm tra số lần đọc là `1`, trạng thái là `UiState.Error(R.string.error_load_foods)`.
     - Gọi lặp `viewModel.loadCategory("2")` 2 lần (mô phỏng đường gọi cũ của `SideEffect` khi recomposition) → xác nhận số lần đọc **vẫn là `1`**, không phát lại `UiState.Loading`, trạng thái lỗi giữ ổn định.
     - Gọi `viewModel.retry()` 1 lần khi repo vẫn lỗi → số lần đọc tăng lên **`2`**, tiếp tục gọi `loadCategory("2")` số lần đọc vẫn giữ nguyên **`2`**.
     - Cho repo trả dữ liệu và gọi `viewModel.retry()` → số lần đọc là **`3`** và chuyển sang `UiState.Success`.
  2. `ItemListViewModelTest.rapidCategorySwitch_cancelsOldRequestAndPreventsStaleOverwrite` (`ItemListViewModelTest.kt:108-148`): giữ nguyên kiểm chứng đổi nhanh `"0" → "1"` hủy request cũ và bỏ qua kết quả đến muộn.
  3. `ReviewFixesComposeTest.itemListRoute_errorState_doesNotAutoRetryOnRecomposition_andHidesTechnicalMessage` (`app/src/androidTest/java/com/example/foodapp/feature/ReviewFixesComposeTest.kt:42-99`):
     - Render `ItemListRoute` thật trên `ComponentActivity` với `SavedStateHandle(ARG_ID = "2")` và repository lỗi.
     - Ép 3 lần recomposition thật bằng cách thay đổi `titleState` (`"Chicken"` → `"(1)"` → `"(2)"` → `"(3)"`), xác nhận tiêu đề `"Chicken (3)"` đã render, trạng thái lỗi giữ nguyên và số lần gọi repository **vẫn là `1`**.
     - Nhấn nút `Retry` trên UI → số lần gọi repository tăng đúng lên **`2`** và hiển thị món `"Fried Chicken"`.
- **Kết quả thực tế:** **PASS** cả JVM unit test (`6/6` trong `ItemListViewModelTest`) và Compose UI instrumented test trên `Pixel_7a`.

---

### 3.2. P2-02 — Gỡ đúng Firebase listener khi hủy lượt đọc đang chờ

- **Nguyên nhân (đã xác minh trực tiếp bằng bytecode SDK):**
  - Kiểm tra bytecode `com.google.firebase.database.Query` trong `firebase-database-23.0.0.aar` bằng `javap -c -p`:
    - `addListenerForSingleValueEvent(ValueEventListener)` khởi tạo `new ValueEventRegistration(this.repo, new Query$1(this, listener), this.getSpec())` — tức SDK **bọc `listener` gốc vào một đối tượng ẩn danh `Query$1`** rồi mới đăng ký.
    - `removeEventListener(ValueEventListener)` tạo `new ValueEventRegistration(this.repo, listener, this.getSpec())` bằng chính tham chiếu `listener` truyền vào.
    - Do `listener` gốc ≠ `Query$1`, lời gọi `query.removeEventListener(listener)` trong `awaitClose` **không khớp** registration đang chờ và không gỡ được listener khi collector hủy sớm trước callback đầu tiên.
    - Ngược lại, `addValueEventListener(ValueEventListener)` đăng ký trực tiếp `listener` (`new ValueEventRegistration(this.repo, listener, this.getSpec())`), nên `removeEventListener(listener)` gỡ đúng chính instance đó.
- **File và dòng đã sửa:**
  - `app/src/main/java/com/example/foodapp/data/repository/FoodRepositoryImpl.kt` (`L14`, `L43-L83`):
    - Hợp nhất logic đọc một lần cho `getBestFoods()` (`L43-L48`, giữ nguyên query `Foods → orderByChild("BestFood") → equalTo(true)`) và `getFoodsByCategory(categoryId)` (`L50-L56`, giữ nguyên query `Foods → orderByChild("CategoryId") → equalTo(categoryId)`) vào `singleValueFoodsFlow` (`L58-L83`, giữ tính chất cold flow bằng `queryProvider: () -> Query`).
    - Đăng ký bằng `query.addValueEventListener(listener)` (`L81`) và gỡ chính instance `listener` trong `awaitClose { query.removeEventListener(listener) }` (`L82`).
    - Dùng `AtomicBoolean(false)` (`L61`, `L64`, `L77`) bảo đảm phát tối đa đúng 1 kết quả rồi `close()` ngay trong `onDataChange` (`L69-L70`) kể cả khi có callback thứ hai đua vào trước khi removal lan truyền; chuyển mọi `onCancelled` sang `close(error.toException())` (`L78`) và mọi lỗi deserialize sang `close(exception)` (`L72`).
  - `gradle/libs.versions.toml` (`L22`, `L55`) và `app/build.gradle.kts` (`L68`): bổ sung `testImplementation(libs.mockk)` (`io.mockk:mockk:1.14.13`) theo hướng dẫn của skill `testing-setup` vì `FirebaseDatabase`, `DatabaseReference`, `Query`, `DataSnapshot` có constructor package-private, giúp kiểm thử trực tiếp `FoodRepositoryImpl` mà không phải tạo lớp bọc trung gian giả tạo làm thoát lời gọi `Query` ra ngoài phạm vi test.
- **Bằng chứng xác nhận việc gỡ listener ở ranh giới repository (`FoodRepositoryImplTest` — `app/src/test/java/com/example/foodapp/data/repository/FoodRepositoryImplTest.kt:1-399`):**
  - Mọi test gọi trực tiếp `FoodRepositoryImpl(mockFirebaseDatabase)` và bắt (capture) chính xác instance `ValueEventListener` truyền vào `query.addValueEventListener(...)` (`registeredSlot`) và instance truyền vào `query.removeEventListener(...)` (`removedSlot`):
    - Khẳng định `verify(exactly = 0) { query.addListenerForSingleValueEvent(any()) }` (không còn dùng API bọc `Query$1`).
    - Khẳng định **`assertSame(registeredSlot.captured, removedSlot.captured)`** (so sánh danh tính tham chiếu `===`, không phải chỉ kiểm tra `equals` hay hủy fake Flow).
    - Khẳng định `verify(exactly = 1) { query.removeEventListener(any<ValueEventListener>()) }`.
  - Danh sách 9 test case trong `FoodRepositoryImplTest`:
    1. `getBestFoods_whenCancelledBeforeCallback_removesExactRegisteredListener` (`L31-L63`): truy vấn đang chờ (chưa có `onDataChange`/`onCancelled`), hủy collector → `removedSlot` được gọi ngay với **đúng cùng instance** đã đăng ký.
    2. `getBestFoods_onSuccess_emitsSingleResultCompletesAndRemovesExactListener` (`L65-L106`): kích hoạt `onDataChange` 2 lần liên tiếp → chỉ phát đúng 1 danh sách đầu, Flow hoàn tất sạch (`completed == true`, `job.isCompleted == true`) và gỡ đúng instance đã đăng ký.
    3. `getBestFoods_onCancelledError_propagatesExceptionAndRemovesExactListener` (`L108-L145`): kích hoạt `onCancelled(DatabaseError.fromCode(PERMISSION_DENIED))` → không phát `emptyList()`, ném `DatabaseException` và gỡ đúng instance đã đăng ký.
    4. `getFoodsByCategory_whenCancelledBeforeCallback_removesExactRegisteredListener` (`L147-L179`): tương tự cho `getFoodsByCategory("2")` khi hủy trước callback đầu tiên.
    5. `getFoodsByCategory_onSuccess_emitsSingleResultCompletesAndRemovesExactListener` (`L181-L219`): thành công phát đúng 1 kết quả cho query `CategoryId == "2"`, hoàn tất và gỡ đúng instance.
    6. `getFoodsByCategory_onCancelledError_propagatesExceptionAndRemovesExactListener` (`L221-L258`): lỗi `onCancelled` truyền `DatabaseException` và gỡ đúng instance.
    7. `getFoodsByCategory_onDeserializationError_propagatesExceptionAndRemovesExactListener` (`L260-L299`): lỗi `child.getValue(FoodModel::class.java)` ném `DatabaseException` được chuyển thành lỗi của Flow và gỡ đúng instance.
    8. `observeCategories_streamsUpdatesAndRemovesExactListenerOnCancel` (`L301-L339`): listener liên tục phát nhiều đợt cập nhật và gỡ đúng instance khi hủy collector.
    9. `observeCategories_onCancelledError_propagatesExceptionAndRemovesExactListener` (`L341-L373`): lỗi `onCancelled` ở `observeCategories()` truyền `DatabaseException` và gỡ đúng instance.
- **Kết quả thực tế:** **PASS (`9/9`)**; kiểm thử smoke-test live trên `Pixel_7a` xác nhận cả Home (`getBestFoods`) và ItemList (`getFoodsByCategory`) vẫn tải đúng dữ liệu từ Firebase `asia-southeast1` mà không ghi dữ liệu mới.

---

### 3.3. P3-01 — Hiển thị thông báo lỗi phù hợp cho người dùng

- **Nguyên nhân:** `UiState.Error` trước đây chứa `val message: String` và cả 3 ViewModel (`HomeViewModel`, `ItemListViewModel`, `FoodDetailViewModel`) truyền thẳng `throwable.message.orEmpty()` vào `UiState.Error`. Các màn hình dùng `error.message.ifBlank { stringResource(...) }`, nên bất cứ khi nào Firebase hoặc `ClassMapper` trả về chuỗi lỗi kỹ thuật khác rỗng (ví dụ `Firebase Database error: Permission denied`, `No setter/field...`), chuỗi đó bị hiển thị trực tiếp cho người dùng.
- **File và dòng đã sửa:**
  - `app/src/main/res/values/strings.xml` (`L8-L10`): giữ `error_load_categories`, `error_load_foods` và bổ sung `error_load_recommended_foods` (`Unable to load recommended foods`) để thông báo của mục món đề xuất trên màn hình chi tiết khớp đúng thao tác bị lỗi (không làm người dùng nhầm rằng toàn bộ màn hình món bị lỗi).
  - `app/src/main/java/com/example/foodapp/core/ui/UiState.kt` (`L3`, `L9`): đổi `UiState.Error` thành `data class Error(@get:StringRes @param:StringRes val messageResId: Int) : UiState<Nothing>` — loại bỏ hoàn toàn khả năng lọt chuỗi kỹ thuật thô vào `UiState.Error`.
  - `app/src/main/java/com/example/foodapp/feature/home/HomeViewModel.kt` (`L5`, `L21-L22`, `L42-L45`, `L61-L64`, `L82`): ghi log chẩn đoán bằng `java.util.logging.Logger` (chạy thuần JVM trong unit test và tự đổ về Logcat qua `AndroidHandler` trên thiết bị Android, giữ ViewModel độc lập hoàn toàn với `Context` và `android.util.Log`), phát `UiState.Error(R.string.error_load_categories)` cho danh mục và `UiState.Error(R.string.error_load_foods)` cho món nổi bật.
  - `app/src/main/java/com/example/foodapp/feature/itemlist/ItemListViewModel.kt` (`L6`, `L23-L24`, `L59-L66`, `L93`): ghi log kỹ thuật kèm `categoryId` và phát `UiState.Error(R.string.error_load_foods)`.
  - `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt` (`L5`, `L21-L22`, `L41-L44`, `L76`): ghi log kỹ thuật và phát `UiState.Error(R.string.error_load_recommended_foods)`.
  - `app/src/main/java/com/example/foodapp/feature/home/CategorySection.kt` (`L87-L95`), `app/src/main/java/com/example/foodapp/feature/home/HomeScreen.kt` (`L142-L156`), `app/src/main/java/com/example/foodapp/feature/itemlist/ItemListScreen.kt` (`L105-L111`), `app/src/main/java/com/example/foodapp/feature/fooddetail/RecommendedList.kt` (`L50-L56`): thay `.ifBlank { ... }` bằng `stringResource(state.messageResId)` và giữ nguyên callback `Retry` gắn đúng với từng phần dữ liệu bị lỗi.
- **Tên test & hành vi kiểm tra:**
  1. `HomeViewModelTest.categories_transitionsFromLoadingToErrorAndRecoversOnRetry` (`HomeViewModelTest.kt:104-138`): ném `IllegalStateException("Firebase Database error: Permission denied at /Category")` (khác rỗng) → xác nhận trạng thái là `UiState.Error(R.string.error_load_categories)` và phục hồi qua `retryCategories()`.
  2. `HomeViewModelTest.bestFoods_transitionsFromLoadingToErrorAndRecoversOnRetry` (`HomeViewModelTest.kt:140-172`): ném `RuntimeException("ClassMapper: No setter/field for Price")` (khác rỗng) → xác nhận trạng thái là `UiState.Error(R.string.error_load_foods)` và phục hồi qua `retryBestFoods()`.
  3. `ItemListViewModelTest.loadCategory_transitionsFromLoadingToErrorAndRecoversOnRetry` (`ItemListViewModelTest.kt:72-106`): ném `IllegalStateException("Firebase Database error: Permission denied at /Foods")` → xác nhận `UiState.Error(R.string.error_load_foods)`.
  4. `FoodDetailViewModelTest.recommendedFoods_transitionsToErrorAndRecoversOnRetry` (`FoodDetailViewModelTest.kt:67-98`): ném `IllegalStateException("Firebase Database error: Permission denied at /Foods")` → xác nhận `UiState.Error(R.string.error_load_recommended_foods)`.
  5. `ReviewFixesComposeTest.homeRoute_errorStates_displayUserFriendlyResourcesAndRetryIndependently` (`ReviewFixesComposeTest.kt:101-168`): kiểm chứng trực tiếp trên UI `HomeRoute` hiển thị đúng `error_load_categories` và `error_load_foods`, **không** xuất hiện `"Permission denied"` hay `"ClassMapper"`, và từng nút `Retry` chỉ gọi lại đúng luồng dữ liệu tương ứng.
  6. `ReviewFixesComposeTest.foodDetailRoute_recommendedError_displaysUserFriendlyResourceAndRecoversOnRetry` (`ReviewFixesComposeTest.kt:170-222`): kiểm chứng trên UI `FoodDetailRoute` hiển thị `error_load_recommended_foods`, **không** xuất hiện `"Permission denied"`, nhấn `Retry` phục hồi sạch.
  7. `ReviewFixesComposeTest.itemListRoute_errorState_doesNotAutoRetryOnRecomposition_andHidesTechnicalMessage` (`ReviewFixesComposeTest.kt:42-99`): kiểm chứng UI `ItemListRoute` hiển thị `error_load_foods` và không lộ chuỗi lỗi kỹ thuật.
- **Kết quả thực tế:** **PASS** toàn bộ JVM unit test và 3/3 Compose UI test.

---

### 3.4. P3-02 — Sửa test reset số lượng khi chuyển món

- **Nguyên nhân:** Trong `FoodDetailViewModelTest` bản Task 2, test tăng Pizza lên `3` rồi chuyển sang Burger cũng có `numberInCart = 3`, khiến khẳng định `assertEquals(3, viewModel.quantity.value)` vẫn đạt ngay cả khi logic bị lỗi giữ nhầm số lượng món trước. Logic sản xuất trong `FoodDetailViewModel.syncFood` (`FoodDetailViewModel.kt:56-60`) thực tế đã đúng (`if (activeFoodId == food.Id) return`, cập nhật `activeFoodId` và đặt `_quantity.value = if (food.numberInCart > 0) food.numberInCart else 1`).
- **File và dòng đã sửa:**
  - `app/src/test/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModelTest.kt` (`L100-L129`). Không cần sửa mã sản xuất `FoodDetailViewModel.kt` cho phát hiện này.
- **Tên test & hành vi kiểm tra:**
  - `FoodDetailViewModelTest.quantity_incrementsDecrementsClampsAtOneAndResetsOnFoodSwitch`:
    1. Chọn Pizza (`Id = 1, numberInCart = 0`), kiểm tra giá trị ban đầu `1`, kẹp giảm tại `1`, tăng từ `1` lên `3`.
    2. Gọi lại `syncFood(pizza)` → số lượng vẫn giữ `3`.
    3. Chuyển sang Burger (`Id = 2, numberInCart = 5`) → số lượng đổi thành `5`.
    4. Chuyển sang Sushi (`Id = 3, numberInCart = 0`) → số lượng reset về `1`.
- **Kết quả thực tế:** **PASS**.

---

## 4. Cập nhật hiệu chỉnh trong báo cáo Task 2

File `docs/task-02-mvvm-hilt-integration-report.md` đã được giữ nguyên lịch sử số liệu Task 2 và bổ sung ghi chú rõ ràng `[Hiệu chỉnh sau review – Task 2.1]` tại các vị trí trước đây có nhận định chưa chính xác:

- **Mục 2.2 (`jetpack-compose-performance`):** ghi nhận `SideEffect` trong `ItemListRoute` gây auto-retry trên `Error` và đã bị gỡ bỏ ở Task 2.1.
- **Mục 7 (`Repository, ViewModel và StateFlow`):** hiệu chỉnh 3 nhận định về (a) `addListenerForSingleValueEvent` + `removeEventListener` khi hủy sớm, (b) việc đưa `throwable.message` vào `UiState.Error`, và (c) việc `loadCategory` cho phép gọi lại khi `uiState` là `Error`.
- **Mục 9.1 (sau bảng test):** giữ nguyên bảng lịch sử `16` test của Task 2 và chú thích hiệu chỉnh `UT-14` (`P3-02`), các test lỗi (`P3-01`) và bổ sung `connectedDebugAndroidTest` ở Task 2.1.
- **Mục 12 (mục 2 & mục 5):** cập nhật ghi chú reviewer về `FoodRepositoryImpl` listener removal và việc bỏ `SideEffect` trong `ItemListRoute`.

---

## 5. Kết quả kiểm thử, Build, Lint và Emulator

### 5.1. Lệnh kiểm chứng đã chạy

| Lệnh thực tế đã chạy | Exit code | Trạng thái | Chi tiết kết quả |
|---|---:|---|---|
| `.\gradlew.bat :app:testDebugUnitTest --tests "com.example.foodapp.data.repository.FoodRepositoryImplTest" --rerun` | `0` | **PASS** | Chạy độc lập kiểm chứng P2-02 trên MockK `1.14.13` (`BUILD SUCCESSFUL in 1m 31s`). |
| `.\gradlew.bat --stop; .\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue` *(vòng cuối sau bản sửa cuối)* | `0` | **PASS** | `BUILD SUCCESSFUL in 42s` (111 tasks: 10 executed, 101 up-to-date). **Unit test:** `26/26 PASS` (`0` fail, `0` error, `0` skipped). **Lint:** `0 errors`, `35 warnings`. **Debug APK:** `24,458,462` bytes. **Release APK:** `11,295,868` bytes (`:app:minifyReleaseWithR8` PASS). |
| `.\gradlew.bat :app:connectedDebugAndroidTest --rerun-tasks` *(trên `Pixel_7a`, `emulator-5554`, API 35)* | `0` | **PASS** | `BUILD SUCCESSFUL in 3m 33s`, `0` warning biên dịch trên `ReviewFixesComposeTest.kt`. **Instrumented test:** `4/4 PASS` (`0` fail, `0` error, `0` skipped). |
| `android run --apks="app\build\outputs\apk\debug\app-debug.apk"` + `android layout --flat` + `adb logcat --pid=6378 *:E` *(smoke-test live trên `Pixel_7a`)* | `0` | **PASS** | Home tải `Pizza`, `Margherita`, `Foods for you`; nhấn `Pizza` mở danh sách món qua `SavedStateHandle` hiển thị `Margherita` & `Pepperoni`; Logcat của `com.example.foodapp` (`PID 6378`) có `0` dòng lỗi. |

> **Ghi nhận môi trường Gradle trên Windows / Antigravity IDE:** Khi chạy Gradle sau lúc extension `redhat.java` tự bật một Gradle daemon nền bằng JRE nội bộ (`redhat.java-.../jre/25.0.5.1-win32-x86_64`, thiếu `jlink.exe`), Gradle có thể báo lỗi `JdkImageTransform: jlink.exe does not exist` dù `JAVA_HOME` của shell đang trỏ đúng về `C:\Program Files\Android\Android Studio\jbr`. Chạy `.\gradlew.bat --stop` trước lệnh Gradle giúp khởi chạy daemon đúng trên JetBrains JDK 25 và build thành công ổn định (không cần thay đổi `gradle.properties`).

### 5.2. Đối chiếu Unit Test, Instrumented Test và Lint so với mốc Task 2

| Chỉ số | Mốc review Task 2 | Sau Task 2.1 | Chênh lệch & giải thích |
|---|---:|---:|---|
| **JVM Unit Test (`testDebugUnitTest`)** | `16` (`16 PASS`) | **`26` (`26 PASS`)** | **+10 test mới:** `+9` test trong `FoodRepositoryImplTest` (P2-02) và `+1` test `errorState_staysStableOnRepeatedLoadCategoryAndRetriesOncePerRetryCall` trong `ItemListViewModelTest` (P2-01). Các test lỗi hiện hữu (`HomeViewModelTest`, `ItemListViewModelTest`, `FoodDetailViewModelTest`) và test số lượng (`FoodDetailViewModelTest`) đã được cập nhật cho P3-01 và P3-02. |
| **Compose Instrumented Test (`connectedDebugAndroidTest`)** | `NOT TESTED` (chỉ có 1 `ExampleInstrumentedTest`) | **`4` (`4 PASS`)** | **+3 Compose UI test mới** trong `ReviewFixesComposeTest` (kiểm chứng P2-01 + P3-01 trên `ItemListRoute`, `HomeRoute`, `FoodDetailRoute`) + `1` `ExampleInstrumentedTest.useAppContext`, chạy thật trên `Pixel_7a (AVD) - API 35`. |
| **Lint Debug – Errors** | `0` | **`0`** | Không phát sinh lỗi mới. |
| **Lint Debug – Warnings** | `35` | **`35`** | **Chênh lệch = `0`:** toàn bộ `35` cảnh báo đều là cảnh báo có sẵn từ trước (`UsingMaterialAndMaterial3Libraries`: 18, `NewerVersionAvailable`: 7, `UnusedResources`: 5, `GradleDependency`: 2, `RedundantLabel`: 1, `AndroidGradlePluginVersion`: 1, `ModifierParameter`: 1). Việc thêm `io.mockk:mockk:1.14.13`, `error_load_recommended_foods`, `@StringRes`, `Logger` và `ReviewFixesComposeTest` không tạo thêm bất kỳ cảnh báo Lint nào. |

### 5.3. Danh sách đầy đủ 26 JVM Unit Test và 4 Instrumented Test

- **JVM Unit Tests (`26/26 PASS`):**
  - `FoodRepositoryImplTest` (`9`): `getBestFoods_whenCancelledBeforeCallback_removesExactRegisteredListener`, `getBestFoods_onSuccess_emitsSingleResultCompletesAndRemovesExactListener`, `getBestFoods_onCancelledError_propagatesExceptionAndRemovesExactListener`, `getFoodsByCategory_whenCancelledBeforeCallback_removesExactRegisteredListener`, `getFoodsByCategory_onSuccess_emitsSingleResultCompletesAndRemovesExactListener`, `getFoodsByCategory_onCancelledError_propagatesExceptionAndRemovesExactListener`, `getFoodsByCategory_onDeserializationError_propagatesExceptionAndRemovesExactListener`, `observeCategories_streamsUpdatesAndRemovesExactListenerOnCancel`, `observeCategories_onCancelledError_propagatesExceptionAndRemovesExactListener`.
  - `ItemListViewModelTest` (`6`): `savedStateHandleCategoryId_transitionsFromLoadingToSuccess`, `loadCategory_emitsEmptyWhenRepositoryReturnsEmptyList`, `loadCategory_transitionsFromLoadingToErrorAndRecoversOnRetry`, `rapidCategorySwitch_cancelsOldRequestAndPreventsStaleOverwrite`, `loadCategory_sameCategoryWhenAlreadyLoaded_doesNotDuplicateQuery`, `errorState_staysStableOnRepeatedLoadCategoryAndRetriesOncePerRetryCall`.
  - `HomeViewModelTest` (`5`): `categories_transitionsFromLoadingToSuccess`, `bestFoods_transitionsFromLoadingToSuccess`, `categoriesAndBestFoods_emitEmptyWhenRepositoryReturnsEmptyList`, `categories_transitionsFromLoadingToErrorAndRecoversOnRetry`, `bestFoods_transitionsFromLoadingToErrorAndRecoversOnRetry`.
  - `FoodDetailViewModelTest` (`4`): `recommendedFoods_transitionsFromLoadingToSuccess`, `recommendedFoods_emitsEmptyWhenRepositoryReturnsEmptyList`, `recommendedFoods_transitionsToErrorAndRecoversOnRetry`, `quantity_incrementsDecrementsClampsAtOneAndResetsOnFoodSwitch`.
  - `FoodSelectionViewModelTest` (`1`): `selectFood_preservesUpdatesAndClearsSelectedFood`.
  - `ExampleUnitTest` (`1`): `addition_isCorrect`.
- **Instrumented Tests trên `Pixel_7a (AVD) - 15` (`4/4 PASS`):**
  - `ReviewFixesComposeTest.itemListRoute_errorState_doesNotAutoRetryOnRecomposition_andHidesTechnicalMessage` (`6.797s`).
  - `ReviewFixesComposeTest.homeRoute_errorStates_displayUserFriendlyResourcesAndRetryIndependently` (`20.668s`).
  - `ReviewFixesComposeTest.foodDetailRoute_recommendedError_displaysUserFriendlyResourceAndRecoversOnRetry` (`5.669s`).
  - `ExampleInstrumentedTest.useAppContext` (`0.002s`).

---

## 6. Trạng thái Git và phân tách file thay đổi

- `git diff --check`: **`exit code 0`** (không có lỗi whitespace hay conflict marker).
- Working tree vẫn giữ trọn vẹn các thay đổi chưa commit từ Task 1, Task 2 và Task 2.1 để reviewer đối chiếu trước khi commit (`31` file tracked trong `git diff --stat`: `48+ / 1654-`).

### 6.1. Các file thuộc phạm vi Task 2.1 (20 file)

1. **File tracked chỉnh bổ sung trong Task 2.1 (3 file):**
   - `gradle/libs.versions.toml` (`L22`, `L55` — thêm `mockk = "1.14.13"`).
   - `app/build.gradle.kts` (`L68` — thêm `testImplementation(libs.mockk)`).
   - `app/src/main/res/values/strings.xml` (`L10` — thêm `error_load_recommended_foods`).
2. **File untracked (tạo từ Task 2) được chỉnh trong Task 2.1 (14 file):**
   - `app/src/main/java/com/example/foodapp/core/navigation/AppNavHost.kt` (`L54-L65`).
   - `app/src/main/java/com/example/foodapp/core/ui/UiState.kt` (`L3`, `L9`).
   - `app/src/main/java/com/example/foodapp/data/repository/FoodRepositoryImpl.kt` (`L14`, `L43-L83`).
   - `app/src/main/java/com/example/foodapp/feature/home/HomeViewModel.kt` (`L5`, `L21-L22`, `L42-L45`, `L61-L64`, `L82`).
   - `app/src/main/java/com/example/foodapp/feature/home/HomeScreen.kt` (`L142-L156`).
   - `app/src/main/java/com/example/foodapp/feature/home/CategorySection.kt` (`L87-L95`).
   - `app/src/main/java/com/example/foodapp/feature/itemlist/ItemListViewModel.kt` (`L6`, `L23-L24`, `L59-L66`, `L74-L84`, `L93`).
   - `app/src/main/java/com/example/foodapp/feature/itemlist/ItemListScreen.kt` (`L11-L13`, `L33-L49`, `L105-L111`).
   - `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt` (`L5`, `L21-L22`, `L41-L44`, `L76`).
   - `app/src/main/java/com/example/foodapp/feature/fooddetail/RecommendedList.kt` (`L50-L56`).
   - `app/src/test/java/com/example/foodapp/feature/home/HomeViewModelTest.kt` (`L3`, `L111-L127`, `L147-L162`).
   - `app/src/test/java/com/example/foodapp/feature/itemlist/ItemListViewModelTest.kt` (`L4`, `L79-L97`, `L176-L235`).
   - `app/src/test/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModelTest.kt` (`L3`, `L74-L89`, `L100-L129`).
   - `docs/task-02-mvvm-hilt-integration-report.md` (hiệu chỉnh sau review tại mục `2.2`, `7`, `9.1`, `12`).
3. **File mới hoàn toàn tạo trong Task 2.1 (3 file untracked mới):**
   - `app/src/test/java/com/example/foodapp/data/repository/FoodRepositoryImplTest.kt` (`399` dòng).
   - `app/src/androidTest/java/com/example/foodapp/feature/ReviewFixesComposeTest.kt` (`224` dòng).
   - `docs/task-02-1-review-fixes-report.md` *(file báo cáo này)*.

### 6.2. Toàn bộ file untracked hiện có trong working tree (43 file)

- **3 file mới tạo trong Task 2.1:** `FoodRepositoryImplTest.kt`, `ReviewFixesComposeTest.kt`, `docs/task-02-1-review-fixes-report.md`.
- **40 file có sẵn từ Task 1 & Task 2:** `FoodApplication.kt`, `core/` (8 file), `data/repository/FoodRepositoryImpl.kt`, `di/` (2 file), `domain/` (3 file), `feature/fooddetail/` (8 file), `feature/home/` (6 file), `feature/itemlist/` (3 file), `test/` (6 file cũ: `FoodSelectionViewModelTest`, `FoodDetailViewModelTest`, `HomeViewModelTest`, `ItemListViewModelTest`, `FakeFoodRepository`, `MainDispatcherRule`), `docs/android-build-foundation-report.md`, `docs/task-02-mvvm-hilt-integration-report.md`.

---

## 7. Phần còn chưa xác minh / Giới hạn ngoài phạm vi Task 2.1

1. **Firebase Emulator Suite thực tế (luồng mạng RTDB cục bộ với Security Rules):** Chưa thiết lập ở giai đoạn này (thuộc phạm vi Task 3 theo `docs/foodapp-development-plan.md`). Việc gỡ listener cho `P2-02` đã được xác minh ở mức bytecode SDK (`firebase-database:23.0.0`) và bằng unit test MockK trực tiếp trên `FoodRepositoryImpl`/`Query`, đồng thời smoke-test live xác nhận đọc thành công từ Firebase hiện tại mà không ghi dữ liệu.
2. **Cài và chạy `app-release-unsigned.apk` đã ký trên thiết bị:** Chưa cấu hình `signingConfig` release trong phạm vi Task 2/2.1; đã xác minh `:app:assembleRelease` và `:app:minifyReleaseWithR8` đạt `PASS`.
3. **Cảnh báo ByteBuddy `sun.misc.Unsafe::objectFieldOffset` trên JDK 25 khi chạy MockK/Protobuf test:** Cảnh báo chuẩn từ JVM 25 của `byte-buddy:1.18.2` (phụ thuộc của MockK) trong `testDebugUnitTest` và `protobuf-java:3.25.5` trong `connectedDebugAndroidTest`; không ảnh hưởng mã sản xuất hay kết quả test.
