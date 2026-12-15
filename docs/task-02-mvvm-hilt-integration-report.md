# Task 02 – MVVM Architecture & Hilt Integration Report

**Dự án:** `UILoveFoodApp` (`C:\BACKUP\IdeaProjects\UILoveFoodApp`)  
**Ngày hoàn thành:** 11/12/2026  
**Phạm vi:** Xử lý 2 vấn đề `P3` từ review Task 1 (`P3-01`, `P3-02`) và triển khai Task 2 (Tuần 1–2 của `docs/foodapp-development-plan.md`): kiến trúc MVVM theo feature, tích hợp Hilt thực tế (`@HiltAndroidApp`, `@AndroidEntryPoint`, `@HiltViewModel`, `@Module`/`@Provides`/`@Binds`), tách Repository interface/implementation, `UiState` (Loading/Success/Empty/Error + Retry), nâng Java/Kotlin bytecode target lên Java 17, bổ sung unit test với `FakeFoodRepository` và xác minh runtime trên emulator. Toàn bộ thay đổi được giữ trong working tree để review, chưa commit/push.

---

## 1. Executive Summary

- **Mục tiêu:**
  1. **Part A (P3 từ Task 1):** Loại bỏ dependency dư thừa `androidx.room:room-ktx` (`P3-01`) và điều chỉnh lại kết luận chưa đủ bằng chứng về `R8 Enabled=false` trong `docs/android-build-foundation-report.md` (`P3-02`).
  2. **Part B (Task 2):** Thiết lập kiến trúc MVVM phân tầng theo feature (`core`, `domain`, `data`, `di`, `feature`), tích hợp Hilt thực tế cho Application, Activity, Firebase, Repository và ViewModel; sửa lỗi nuốt lỗi Firebase thành danh sách rỗng và lỗi `callbackFlow` không `close()` ở truy vấn đọc một lần; bổ sung 4 trạng thái UI (`Loading`, `Success`, `Empty`, `Error` kèm `Retry`).
  3. **Part C (Kiểm thử & Xác minh):** Xác minh mã sinh thực tế của Hilt qua KSP, pass toàn bộ build `debug`/`release`, unit test, `lintDebug` (`0 errors`), kiểm tra APK qua Android CLI và kiểm thử runtime thực tế trên emulator `Pixel_7a`.
- **Kết quả thực hiện:** Hoàn tất toàn bộ Part A, Part B và Part C.
  - `P3-01` & `P3-02`: **PASS**.
  - Kiến trúc MVVM theo feature + Hilt DI: **PASS** — Hilt thực sự sinh đầy đủ mã nguồn cho `FoodApplication`, `MainActivity`, 4 `@HiltViewModel` (`HomeViewModel`, `ItemListViewModel`, `FoodDetailViewModel`, `FoodSelectionViewModel`), `FirebaseModule`, `RepositoryModule` và toàn bộ dependency graph (`DaggerFoodApplication_HiltComponents_SingletonC`) ở cả `debug` và `release`.
  - Build & Static Analysis: `help` (`0`), `:app:assembleDebug` (`0`), `:app:assembleRelease` (`0`), `:app:testDebugUnitTest` (`0`, `16/16` test `PASS`), `:app:lintDebug` (`0`, `0 errors`, `35 warnings` có sẵn), `:app:kspDebugKotlin :app:kspReleaseKotlin --rerun-tasks --info` (`0`), `codegraph cycles` (`0`, không có vòng phụ thuộc).
  - Runtime Verification trên emulator `Pixel_7a` (`emulator-5554`, `PID 2258`): **PASS** toàn bộ các luồng chính (khởi chạy Hilt, Home tải dữ liệu thật từ Firebase `asia-southeast1`, `Pizza` & `Burger` ItemList, FoodDetail, tăng/giảm số lượng, xoay màn hình ngang/dọc bảo toàn món & số lượng, chuyển liên tiếp 2 món đề xuất, thêm vào giỏ, Back navigation, Logcat `0` lỗi).
- **Trạng thái hoàn thành:** **HOÀN THÀNH (26/26 tiêu chí nghiệm thu đạt PASS)**.
- **Những phần còn tồn đọng (đúng phạm vi để chuyển sang Task 3+):**
  - `FoodSelectionViewModel` (Activity-scoped `@HiltViewModel`) vẫn được giữ làm cầu nối tạm cho `selectedFood` giữa `Home`/`ItemList` và `FoodDetail` vì việc bỏ hoàn toàn đòi hỏi đổi điều hướng `detail/{foodId}` và tra cứu món theo `foodId` (thuộc Task 3). Do đó, khôi phục màn hình Detail sau **process death** chưa có (đã thêm fallback an toàn tự `navigateUp()` khi `selectedFood == null`).
  - Các màn hình `feature/` vẫn giữ Material 2 hiện hữu (migration toàn bộ sang Material 3, tiếng Việt hóa, VNĐ, luồng realtime dùng chung `/Foods`, Room Cart thay `Helper/TinyDB` & `ManagmentCart`, Firebase Auth/Rules thuộc các task tiếp theo).

---

## 2. Công cụ và môi trường

### 2.1. Android CLI đã sử dụng

Công cụ cài đặt: `android.exe` tại `C:\Users\hai.tran3\AppData\AndroidCLI\android.exe` (phiên bản `1.1.17123800`, launcher `1.0.16625370`).

| Lệnh Android CLI thực tế đã chạy | Kết quả liên quan |
|---|---|
| `android --version` | `1.1.17123800` |
| `android info` | `sdk: C:\Users\hai.tran3\AppData\Local\Android\Sdk`, `version: 1.1.17123800`, `launcher_version: 1.0.16625370` |
| `android skills list` & `android skills find hilt/architecture/viewmodel` | Liệt kê toàn bộ Android Skills đã cài cho Antigravity; xác nhận không có skill riêng tên `hilt`/`mvvm`/`architecture`, các skill phù hợp nhất là `android-cli`, `testing-setup`, `jetpack-compose-performance`, `agp-9-upgrade`. |
| `android sdk list` | Xác nhận `platforms/android-37.0` (`2.0.0`), `build-tools/36.0.0`, `platform-tools` (`37.0.1`), `emulator` (`37.2.12`) và các system image từ API 24 đến API 37.0. |
| `android studio check` | Phát hiện Android Studio `Rabbit 1 \| 2026.2.1` (PID `4464`), project `FoodApp` trạng thái `READY`. |
| `android studio version-lookup androidx.hilt:hilt-navigation-compose androidx.hilt:hilt-lifecycle-viewmodel-compose androidx.lifecycle:lifecycle-runtime-compose org.jetbrains.kotlinx:kotlinx-coroutines-test` | Xác nhận bản stable mới nhất: `hilt-lifecycle-viewmodel-compose:1.4.0`, `hilt-navigation-compose:1.4.0`, `lifecycle-runtime-compose:2.11.1`, `kotlinx-coroutines-test:1.11.0`. |
| `android docs search` & `android docs fetch` | Tra cứu và đọc trực tiếp tài liệu chính thức: `kb://android/training/dependency-injection/hilt-android`, `kb://android/training/dependency-injection/hilt-jetpack`, `kb://android/develop/ui/compose/libraries`, `kb://android/kotlin/flow/stateflow-and-sharedflow`, `kb://android/topic/libraries/architecture/viewmodel/viewmodel-apis`, `kb://android/kotlin/flow/test`, `kb://android/build/migrate-to-built-in-kotlin`, `kb://android/build/kotlin-support`, `kb://android/build/jdks`, `kb://android/topic/architecture/ui-layer/state-production`. |
| `android emulator list` | Phát hiện 2 AVD: `Pixel_7a`, `Pixel_8_Pro`. |
| `android run --apks="app\build\outputs\apk\debug\app-debug.apk"` | Cài đặt (`Standard Install: Sent 23.37 MB (1 APK)`) và khởi chạy `FoodApp` trên `emulator-5554` (`EC_RUN=0`). |
| `android layout --flat` | Kiểm chứng trực tiếp cây UI cho Home, Pizza ItemList, Burger ItemList, FoodDetail, trạng thái xoay màn hình, chuyển món đề xuất và Back navigation. |
| `android analyze --analysis=basic,optimization` (Debug & Release APK) | Debug APK: `Uncompressed Dex Size: 39,874,236 bytes (38.03 MB)`, `D8 Enabled=true`, `Obfuscation: 0.97%`. Release APK: `Uncompressed Dex Size: 6,255,068 bytes (5.97 MB)`, `Dex Heuristic Obfuscation: 64.61%`, `Dex Marker Metadata: R8 Enabled=false, D8 Enabled=false, Full Mode=false`. |

### 2.2. Android Skills đã sử dụng

| Tên Skill | Đường dẫn | Nội dung hướng dẫn đã áp dụng |
|---|---|---|
| `android-cli` | `C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md` | Quy trình dùng `android` CLI cho kiểm tra SDK, tra cứu Android Knowledge Base (`docs search`/`fetch`), `studio version-lookup`, `analyze` APK, `emulator`, `run` và `layout --flat`. |
| `testing-setup` | `C:\Users\hai.tran3\.gemini\config\skills\testing-setup\SKILL.md` & `references/android/training/dependency-injection/hilt-testing.md` | Bước 4–5: dùng constructor injection + `FakeFoodRepository` (không cần Hilt container trong JVM unit test); tập trung unit test vào logic ViewModel, không viết unit test cho Activity/DI module. |
| `jetpack-compose-performance` | `C:\Users\hai.tran3\.gemini\config\skills\jetpack-compose-performance\SKILL.md`, `references/lazy-layouts.md`, `references/effects-and-threading.md` | (1) Cung cấp `key` ổn định (Bundle-saveable) và `contentType` cho mọi `LazyVerticalGrid`, `LazyColumn`, `LazyRow`; (2) Dùng `collectAsStateWithLifecycle()` ở Route, truyền state thuần xuống composable trình bày; (3) Không dùng `LaunchedEffect` cho thao tác đồng bộ không suspend *(lịch sử Task 2: từng dùng `SavedStateHandle` + `SideEffect` cho `ItemListRoute` và `FoodDetailRoute`)*; (4) Dùng `AsyncImage` thay `Image(rememberAsyncImagePainter(...))` tại `HeaderSection`; (5) Tránh bọc `MutableState` dư thừa cho `LastFoodHolder` trong `AppNavHost`.<br>**[Hiệu chỉnh sau review – Task 2.1]:** Phát hiện `P2-01` chỉ ra `SideEffect { viewModel.loadCategory(categoryId) }` trong `ItemListRoute` kết hợp điều kiện `uiState.value !is UiState.Error` trong `ItemListViewModel` gây tự động retry lặp vô hạn khi đang ở trạng thái lỗi. Đã gỡ hoàn toàn `SideEffect` khỏi `ItemListRoute` (chỉ giữ `SavedStateHandle` làm nguồn khởi tạo duy nhất) và bỏ điều kiện tự retry trên `Error` trong `loadCategory`. |
| `agp-9-upgrade` *(tham chiếu cấu hình AGP 9)* | `C:\Users\hai.tran3\.gemini\config\skills\agp-9-upgrade\references\android\build\migrate-to-built-in-kotlin.md` | Xác nhận AGP 9 built-in Kotlin tự đồng bộ `kotlin.compilerOptions.jvmTarget` theo `android.compileOptions.targetCompatibility` (không cần DSL `kotlinOptions` cũ). |

> **Ghi nhận về skill không tồn tại:** Qua `android skills list` và `android skills find hilt / architecture / viewmodel`, môi trường Antigravity **không** có skill độc lập chuyên biệt cho Hilt/MVVM/ViewModel. Phương án thay thế đã áp dụng là tra cứu trực tiếp các tài liệu Android Knowledge Base chính thức qua `android docs fetch` (`hilt-android`, `hilt-jetpack`, `compose/libraries`, `stateflow-and-sharedflow`, `state-production`, `viewmodel-apis`, `flow/test`) kết hợp với `testing-setup` và `jetpack-compose-performance`.

### 2.3. CodeGraph đã sử dụng

- Công cụ MCP `codegraph_explore` không có trong danh sách tool phiên này; đã tuân thủ `AGENTS.md` sử dụng CLI `codegraph` với đường dẫn tuyệt đối `"C:\BACKUP\IdeaProjects\UILoveFoodApp"` **trước khi** đọc bất kỳ file mã nguồn nào:
  - `codegraph status "C:\BACKUP\IdeaProjects\UILoveFoodApp"` → `Files: 35`, `Nodes: 609`, `Edges: 704`, `[OK] Index is up to date`.
  - `codegraph files -p "C:\BACKUP\IdeaProjects\UILoveFoodApp"` → ánh xạ toàn bộ cấu trúc ban đầu.
  - `codegraph explore -p "C:\BACKUP\IdeaProjects\UILoveFoodApp" --max-files 20 "MainActivity AppNavHost MainViewModel MainRepository Screen"` và `"MainScreen ItemListScreen DetailScreen RecommendedList FoodModel CategoryModel ManagmentCart TinyDB"` + `"DetailScreen ManagmentCart TinyDB ChangeNumberItemsListener"`.
  - `codegraph impact -p "C:\BACKUP\IdeaProjects\UILoveFoodApp"` cho 7 symbol trọng tâm: `MainViewModel` (20 affected symbols), `MainRepository` (11), `FoodModel` (22), `CategoryModel` (4), `Screen`, `ManagmentCart`, `TinyDB`.
  - Sau refactor: `codegraph sync "C:\BACKUP\IdeaProjects\UILoveFoodApp"` và `codegraph cycles "C:\BACKUP\IdeaProjects\UILoveFoodApp"` → `[OK] No circular imports found` (`exit code 0`).

### 2.4. Phiên bản công cụ và tài liệu tham khảo

| Thành phần | Phiên bản thực tế |
|---|---|
| Android SDK (`compileSdk` / `targetSdk` / `minSdk`) | `37` / `37` / `24` (`platforms/android-37.0`, `build-tools/36.0.0`) |
| Gradle | `9.6.0` |
| AGP | `9.4.1` |
| JDK chạy Gradle | JetBrains Runtime `25.0.3+-15898627-b508.16` (`C:\Program Files\Android\Android Studio\jbr`) |
| Java & Kotlin JVM Bytecode Target | **Java 17** (`JavaVersion.VERSION_17`, bytecode `major version: 61`) |
| Kotlin (Built-in KGP + Compose Plugin) | `2.2.10` (runtime `kotlin-stdlib:2.2.20`) |
| Hilt / KSP / Room | `2.59.2` / `2.3.15` / `2.8.5` |
| AndroidX Hilt Compose (`hilt-lifecycle-viewmodel-compose`) | `1.4.0` |
| Lifecycle (`runtime-ktx`, `runtime-compose`, `viewmodel-compose`) | `2.11.1` |

**Tài liệu dự án đã đọc:** `AGENTS.md`, `docs/foodapp-development-plan.md`, `docs/android-build-foundation-report.md`, `docs/feedback/plan/foodapp-development-plan-feedback-round2.md` *(lưu ý: file phản hồi vòng 2 nằm tại `docs/feedback/plan/`, không nằm trực tiếp tại `docs/`)*.

---

## 3. Kết quả xử lý hai vấn đề P3

### 3.1. P3-01 – Loại bỏ `androidx.room:room-ktx` dư thừa

- **Nội dung review:** Artifact `androidx.room:room-ktx:2.8.5` chỉ chứa metadata phiên bản (API coroutine đã tích hợp sẵn vào `room-runtime`), nên khai báo thêm là dư thừa.
- **Nguyên nhân:** Task 1 khai báo `androidx-room-ktx` theo thói quen của Room 2.6 trở về trước.
- **File và dòng đã chỉnh:**
  - `app/build.gradle.kts` (đã xóa dòng `implementation(libs.androidx.room.ktx)` tại vùng dependencies `L60-L65`, giữ `implementation(libs.androidx.room.runtime)` và `ksp(libs.androidx.room.compiler)`).
  - `gradle/libs.versions.toml` (đã xóa alias `androidx-room-ktx` tại vùng `[libraries]` `L47-L50`).
- **Cách xử lý:** Gỡ khai báo `androidx-room-ktx` khỏi Version Catalog và `app/build.gradle.kts`, kiểm tra dependency graph trước khi tiếp tục Task 2.
- **Kết quả xác minh (chạy độc lập ngay sau chỉnh P3-01):**
  - `.\gradlew.bat :app:dependencies --configuration debugCompileClasspath | Select-String "room"` → chỉ còn `androidx.room:room-runtime:2.8.5` (kèm `room-runtime-android:2.8.5`, `room-common:2.8.5`), **không còn `room-ktx`**.
  - `.\gradlew.bat :app:dependencies --configuration ksp | Select-String "room|hilt"` → vẫn giữ `com.google.dagger:hilt-compiler:2.59.2` và `androidx.room:room-compiler:2.8.5`.
  - `.\gradlew.bat :app:assembleDebug :app:assembleRelease` → **PASS** (`exit code 0`, `BUILD SUCCESSFUL in 2m 47s`, 92 tasks executed).

### 3.2. P3-02 – Điều chỉnh kết luận về R8 trong báo cáo Task 1

- **Nội dung review:** Tại mục `5.2` của `docs/android-build-foundation-report.md`, báo cáo kết luận `android analyze` hiển thị `R8 Enabled=false` là *do `packageScope` trên AGP 9.4.1* — kết luận nguyên nhân này chưa có đủ bằng chứng.
- **Nguyên nhân:** Suy luận nguyên nhân trực tiếp từ trùng khớp cấu hình `packageScope` mà chưa kiểm chứng bằng build đối chứng không có `packageScope`.
- **File và dòng đã chỉnh:** `docs/android-build-foundation-report.md` (`L145-L147`).
- **Cách xử lý:** Chỉnh riêng đoạn nhận xét tại mục `5.2` (giữ nguyên toàn bộ lịch sử kết quả kiểm thử của Task 1) để nêu rõ:
  1. Task `:app:minifyReleaseWithR8` đã chạy thành công.
  2. `mapping.txt` (`33,758,248` bytes, ánh xạ 3,587 class `androidx.*` và 587 class `kotlin.*`/`kotlinx.*`) xác nhận R8 thực sự được sử dụng.
  3. Cấu hình `packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")` giới hạn phạm vi tối ưu.
  4. `android analyze` vẫn báo `Dex Marker Metadata: R8 Enabled=false, D8 Enabled=false, Full Mode=false`.
  5. Nguyên nhân chính xác của sự khác biệt này **chưa được xác minh**; việc liên hệ với `packageScope` trên AGP `9.4.1` chỉ là **một giả thuyết cần kiểm chứng thêm**.
- **Kết quả xác minh:** Đã đọc lại trực tiếp `docs/android-build-foundation-report.md` (`L145-L147`) — nội dung khớp yêu cầu review và không thay đổi số liệu lịch sử Task 1.

---

## 4. Kiến trúc trước và sau khi refactor

### 4.1. Sơ đồ kiến trúc trước refactor

```mermaid
flowchart TD
    MA["MainActivity"] --> ANH["AppNavHost (in MainActivity.kt)"]
    ANH -->|"viewModel() (manual, no DI)"| MVM["MainViewModel (God ViewModel)"]
    MVM -->|"MainRepository() direct ctor"| MR["MainRepository"]
    MR -->|"FirebaseDatabase.getInstance()"| FB["Firebase Realtime Database (asia-southeast1)"]
    ANH --> MS["screens/dashboard/MainScreen"]
    ANH --> ILS["screens/ItemList/ItemListScreen"]
    ANH --> DS["screens/detailFood/DetailScreen"]
    DS --> RL["RecommendedList (takes MainViewModel)"]
    DS -->|"ManagmentCart(context)"| MC["Helper/ManagmentCart -> TinyDB"]
    MS --> MVM
    ILS --> MVM
    DS --> MVM
    RL --> MVM
```

**Hạn chế của kiến trúc cũ:**
- Không có DI: `MainViewModel` tự khởi tạo `MainRepository()`, `MainRepository` tự gọi `FirebaseDatabase.getInstance(...)`.
- `MainViewModel` ôm toàn bộ trách nhiệm của 3 màn hình + state điều hướng `selectedFood`, và bị truyền xuống tận composable con (`RecommendedList`).
- `MainRepository` biến lỗi `onCancelled` thành `trySend(emptyList())` (UI không phân biệt được lỗi với rỗng) và không gọi `close()` sau `addListenerForSingleValueEvent`.
- UI dùng `collectAsState()` (không lifecycle-aware), chỉ phân biệt `null` (loading) vs `non-null` (không có `Empty`/`Error`/`Retry`).
- Package lộn xộn hoa/thường (`screens/dashboard`, `screens/ItemList`, `screens/detailFood`, `viewModel`, `repository`, `ui`).

### 4.2. Sơ đồ kiến trúc và Dependency Graph sau refactor

```mermaid
flowchart TD
    APP["FoodApplication (@HiltAndroidApp)"] --> SC["Hilt SingletonComponent"]
    FM["FirebaseModule (@Provides @Singleton)"] -->|"FirebaseDatabase (asia-southeast1)"| SC
    RM["RepositoryModule (@Binds @Singleton)"] -->|"FoodRepository -> FoodRepositoryImpl"| SC
    SC -->|"injects FirebaseDatabase"| FRI["FoodRepositoryImpl (@Inject)"]
    FRI -.->|"implements"| FR["domain/repository/FoodRepository (interface)"]

    ACT["MainActivity (@AndroidEntryPoint)"] --> ANH["core/navigation/AppNavHost"]
    ANH -->|"hiltViewModel() [Activity scope]"| FSVM["FoodSelectionViewModel (@HiltViewModel)"]

    ANH --> HR["feature/home/HomeRoute"]
    HR -->|"hiltViewModel() [Home BackStackEntry]"| HVM["HomeViewModel (@HiltViewModel)"]
    HR -->|"UiState + callbacks"| HS["HomeScreen (stateless)"]

    ANH --> ILR["feature/itemlist/ItemListRoute"]
    ILR -->|"hiltViewModel() [Items BackStackEntry + SavedStateHandle]"| ILVM["ItemListViewModel (@HiltViewModel)"]
    ILR -->|"UiState + callbacks"| ILS["ItemListScreen (stateless)"]

    ANH --> FDR["feature/fooddetail/FoodDetailRoute"]
    FDR -->|"hiltViewModel() [Detail BackStackEntry]"| FDVM["FoodDetailViewModel (@HiltViewModel)"]
    FDR -->|"UiState + quantity + callbacks"| FDS["FoodDetailScreen (stateless)"]
    FDR -->|"ManagmentCart(context) [legacy until Task 4]"| MC["Helper/ManagmentCart -> TinyDB"]

    HVM -->|"injects"| FR
    ILVM -->|"injects"| FR
    FDVM -->|"injects"| FR
    FRI --> FB["Firebase Realtime Database"]
```

### 4.3. Cấu trúc package sau khi hoàn thành

```text
com.example.foodapp
├── FoodApplication.kt
├── MainActivity.kt
├── core
│   ├── navigation
│   │   ├── AppNavHost.kt
│   │   ├── FoodSelectionViewModel.kt
│   │   └── Screen.kt
│   └── ui
│       ├── UiState.kt
│       ├── components
│       │   └── StateComponents.kt
│       └── theme
│           ├── Color.kt
│           ├── Theme.kt
│           └── Type.kt
├── domain
│   ├── model
│   │   ├── CategoryModel.kt
│   │   └── FoodModel.kt
│   └── repository
│       └── FoodRepository.kt
├── data
│   └── repository
│       └── FoodRepositoryImpl.kt
├── di
│   ├── FirebaseModule.kt
│   └── RepositoryModule.kt
├── feature
│   ├── home
│   │   ├── CategorySection.kt
│   │   ├── FoodItemCardGrid.kt
│   │   ├── HomeScreen.kt
│   │   ├── HomeViewModel.kt
│   │   ├── MyBottomBar.kt
│   │   └── TopBar.kt
│   ├── itemlist
│   │   ├── ItemListScreen.kt
│   │   ├── ItemListViewModel.kt
│   │   └── ItemsCard.kt
│   └── fooddetail
│       ├── DescriptionSection.kt
│       ├── FoodDetailScreen.kt
│       ├── FoodDetailViewModel.kt
│       ├── FooterSection.kt
│       ├── HeaderSection.kt
│       ├── RecommendedList.kt
│       ├── RowDetail.kt
│       └── TitleNumberRow.kt
└── Helper                              # Legacy cart code, giữ nguyên đến Task Room (Tuần 4)
    ├── ChangeNumberItemsListener.kt
    ├── ManagmentCart.kt
    └── TinyDB.java
```

### 4.4. Trách nhiệm từng thành phần và lý do điều chỉnh cấu trúc

- **`core/navigation`:** `Screen` (định nghĩa route + hằng số argument), `AppNavHost` (điều phối điều hướng, tách khỏi `MainActivity`), `FoodSelectionViewModel` (giữ trạng thái `selectedFood` ở Activity scope cho tới khi Task 3 chuyển sang route `detail/{foodId}`).
- **`core/ui`:** `UiState<out T>` dùng chung (`Loading`, `Success`, `Empty`, `Error`), `components/StateComponents.kt` (`LoadingStateView`, `EmptyStateView`, `ErrorStateView` dùng chung cho cả 3 feature), và `theme/`.
- **`domain`:** `model/` (`CategoryModel`, `FoodModel` giữ nguyên schema Firebase hiện tại) và `repository/FoodRepository` (interface Kotlin thuần, không import Firebase SDK).
- **`data/repository`:** `FoodRepositoryImpl` triển khai `FoodRepository` với `FirebaseDatabase` được inject qua constructor.
  - **Lý do không tạo `data/remote/`:** Hiện tại Firebase schema chưa đổi sang DTO riêng và chỉ có 3 truy vấn trực tiếp; tạo thêm `FirebaseFoodDataSource` lúc này chỉ là lớp bọc chuyển tiếp dư thừa (trái nguyên tắc tránh overengineering và không tạo package rỗng). `data/remote/` sẽ được tạo ở Task 3 khi bổ sung Firebase DTO và mapper tiếng Việt/`priceVnd`.
- **`di`:** `FirebaseModule` (`@Provides @Singleton FirebaseDatabase`) và `RepositoryModule` (`@Binds @Singleton FoodRepository`).
- **`feature/{home,itemlist,fooddetail}`:** Mỗi feature độc lập hoàn toàn, chỉ phụ thuộc `core` và `domain`, không phụ thuộc chéo nhau (`codegraph cycles` xác nhận `0` vòng lặp). Mỗi màn hình tách `*Route` (lấy `hiltViewModel()`, collect `StateFlow` bằng `collectAsStateWithLifecycle()`) và `*Screen` (stateless, có `@Preview`).
- **`Helper/` (legacy):** Giữ nguyên vị trí `com.example.foodapp.Helper` và chỉ sửa 1 dòng import `FoodModel` trong `ManagmentCart.kt` và `TinyDB.java` để tuân thủ mục 6 (*giữ hành vi giỏ hàng cũ tới khi xóa bỏ lúc chuyển sang Room*) và giảm tối đa diff trên mã kế thừa.

---

## 5. Danh sách file thay đổi

### 5.1. Thay đổi từ Task 1 (đã tồn tại trước Task 2, có cập nhật bổ sung ở P3/Task 2)

| File | Loại thay đổi | Trước | Sau | Lý do | Dòng code |
|---|---|---|---|---|---:|
| `build.gradle.kts` | Đã sửa từ Task 1 (giữ nguyên) | Không có `ksp`, `hilt-android` | Khai báo `ksp` & `hilt.android` `apply false` | Nền tảng plugin Task 1 (bảo toàn nguyên vẹn) | 8 |
| `gradle/libs.versions.toml` | Đã sửa từ Task 1 + cập nhật P3-01 & Task 2 | Có `androidx-room-ktx`; chưa có `hilt-lifecycle-viewmodel-compose`, `lifecycle-runtime-compose`, `kotlinx-coroutines-test` | Xóa `androidx-room-ktx` (P3-01); thêm `hiltLifecycleViewmodelCompose = "1.4.0"`, `kotlinxCoroutines = "1.10.2"` và 3 library alias (Task 2) | Xử lý P3-01 + quản lý dependency Task 2 qua Version Catalog | 61 |
| `app/build.gradle.kts` | Đã sửa từ Task 1 + cập nhật P3-01 & Task 2 | `VERSION_11`, có `implementation(libs.androidx.room.ktx)` | Xóa `room-ktx` (P3-01); nâng `compileOptions` lên `VERSION_17`; thêm `lifecycle-runtime-compose`, `hilt-lifecycle-viewmodel-compose`, `testImplementation(kotlinx-coroutines-test)` | Xử lý P3-01 + chuẩn Java 17 cho Hilt/Compose + API `hiltViewModel()`/`collectAsStateWithLifecycle()` + unit test coroutine | 74 |
| `docs/android-build-foundation-report.md` | Tạo từ Task 1 + cập nhật P3-02 | Mục 5.2 khẳng định `R8 Enabled=false` là do `packageScope` | Chỉnh `L145-L147` nêu rõ nguyên nhân chưa được xác minh, `packageScope` chỉ là giả thuyết; giữ nguyên toàn bộ số liệu Task 1 | Xử lý review P3-02 | 173 |

### 5.2. File chỉnh sửa trong Task 2

| File | Loại thay đổi | Trước | Sau | Lý do | Dòng code |
|---|---|---|---|---|---:|
| `gradle.properties` | Chỉnh sửa (sửa lỗi Lint có sẵn) | `L22`: `C:/Program Files/...` | `L22`: `C\:/Program Files/...` | Khắc phục lỗi Lint `[PropertyEscape]` có sẵn từ commit `b0f649f` mà vẫn giữ nguyên đường dẫn JBR 25 | 22 |
| `app/src/main/AndroidManifest.xml` | Chỉnh sửa | Chưa có `android:name` trên `<application>` | Thêm `android:name=".FoodApplication"` (`L6`) | Kích hoạt `@HiltAndroidApp` | 29 |
| `app/src/main/res/values/strings.xml` | Chỉnh sửa | Chỉ có `app_name` | Bổ sung 7 chuỗi cho nút `Retry` và thông điệp `Empty`/`Error` (`L3-L9`) | Chuẩn hóa text trạng thái UI vào resource | 10 |
| `app/src/main/java/com/example/foodapp/MainActivity.kt` | Chỉnh sửa | Chứa cả `AppNavHost`, dùng `viewModel()`, chưa có `@AndroidEntryPoint` | Gắn `@AndroidEntryPoint`, bọc `FoodAppTheme { AppNavHost() }`, tách `AppNavHost` sang `core/navigation/` | Entry point Hilt sạch, đúng trách nhiệm | 22 |
| `app/src/main/java/com/example/foodapp/Helper/ManagmentCart.kt` | Chỉnh sửa (tối thiểu) | `import com.example.foodapp.domain.FoodModel` | `import com.example.foodapp.domain.model.FoodModel` (`L5`) | Cập nhật đường dẫn package mới của `FoodModel`, giữ nguyên logic giỏ hàng cũ | 56 |
| `app/src/main/java/com/example/foodapp/Helper/TinyDB.java` | Chỉnh sửa (tối thiểu) | `import com.example.foodapp.domain.FoodModel;` | `import com.example.foodapp.domain.model.FoodModel;` (`L34`) | Cập nhật đường dẫn package mới của `FoodModel`, giữ nguyên toàn bộ mã legacy | 624 |

### 5.3. File tạo mới trong Task 2

| File | Loại thay đổi | Trước | Sau | Lý do | Dòng code |
|---|---|---|---|---|---:|
| `app/src/main/java/com/example/foodapp/FoodApplication.kt` | Tạo mới | Chưa có | `@HiltAndroidApp class FoodApplication : Application()` | Khởi tạo Hilt container cấp ứng dụng | 8 |
| `app/src/main/java/com/example/foodapp/di/FirebaseModule.kt` | Tạo mới | `MainRepository` tự gọi `FirebaseDatabase.getInstance(...)` | `@Module @InstallIn(SingletonComponent::class)` cung cấp `@Singleton FirebaseDatabase` | Đưa quản lý instance Firebase `asia-southeast1` vào Hilt | 23 |
| `app/src/main/java/com/example/foodapp/di/RepositoryModule.kt` | Tạo mới | Chưa có | `@Module @InstallIn(SingletonComponent::class)` `@Binds @Singleton FoodRepository` | Bind interface `FoodRepository` với `FoodRepositoryImpl` | 21 |
| `app/src/main/java/com/example/foodapp/domain/repository/FoodRepository.kt` | Tạo mới | Chưa có interface | Interface `observeCategories()`, `getBestFoods()`, `getFoodsByCategory(categoryId)` không phụ thuộc Firebase SDK | Tách hợp đồng domain khỏi tầng data/Firebase | 12 |
| `app/src/main/java/com/example/foodapp/data/repository/FoodRepositoryImpl.kt` | Tạo mới (thay `repository/MainRepository.kt`) | `repository/MainRepository.kt` (71 dòng) | Inject `FirebaseDatabase`, sửa `onCancelled` -> `close(error.toException())`, sửa single-value query gọi `close()` sau `trySend` | Chuẩn Repository Pattern + xử lý lỗi & hoàn tất Flow đúng | 101 |
| `app/src/main/java/com/example/foodapp/core/ui/UiState.kt` | Tạo mới | Chưa có | `sealed interface UiState<out T>` (`Loading`, `Success`, `Empty`, `Error`) | Biểu diễn rõ 4 trạng thái dữ liệu cho UI | 9 |
| `app/src/main/java/com/example/foodapp/core/ui/components/StateComponents.kt` | Tạo mới | Chưa có | `LoadingStateView`, `EmptyStateView`, `ErrorStateView` (Material 3, nút Retry) | Component hiển thị trạng thái dùng chung giữa 3 feature | 91 |
| `app/src/main/java/com/example/foodapp/core/navigation/AppNavHost.kt` | Tạo mới (tách từ `MainActivity.kt`) | Nằm trong `MainActivity.kt` (`L39-L96`) | NavHost dùng `hiltViewModel()`, `FoodSelectionViewModel`, `LastFoodHolder` chống chớp màn hình khi Back | Tách điều hướng vào `core/navigation` | 99 |
| `app/src/main/java/com/example/foodapp/core/navigation/FoodSelectionViewModel.kt` | Tạo mới (tách từ `MainViewModel.kt`) | Nằm chung trong `viewModel/MainViewModel.kt` | Activity-scoped `@HiltViewModel` giữ `selectedFood` tạm thời cho tới Task 3 | Bảo toàn `selectedFood` an toàn khi tách feature ViewModel | 29 |
| `app/src/main/java/com/example/foodapp/feature/home/HomeViewModel.kt` | Tạo mới (tách từ `MainViewModel.kt`) | Nằm chung trong `viewModel/MainViewModel.kt` | `@HiltViewModel` inject `FoodRepository`, expose `categoriesState` & `bestFoodsState` (`WhileSubscribed(5_000)`) + retry | Tách trách nhiệm Home theo MVVM | 79 |
| `app/src/main/java/com/example/foodapp/feature/itemlist/ItemListViewModel.kt` | Tạo mới (tách từ `MainViewModel.kt`) | Nằm chung trong `viewModel/MainViewModel.kt` | `@HiltViewModel` inject `FoodRepository` + `SavedStateHandle`, `flatMapLatest` chống race condition khi đổi danh mục nhanh + retry | Tách trách nhiệm ItemList + xử lý cancellation chuẩn | 87 |
| `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt` | Tạo mới (tách từ `MainViewModel.kt` & `DetailScreen.kt`) | `bestFood` từ `MainViewModel`, `numberInCart` dùng `remember` mất khi xoay | `@HiltViewModel` inject `FoodRepository`, quản lý `recommendedFoodsState` + `quantity` sống sót qua xoay màn hình | Tách trách nhiệm FoodDetail + sửa lỗi mất số lượng khi xoay | 74 |
| `app/src/test/java/com/example/foodapp/testutil/MainDispatcherRule.kt` | Tạo mới | Chưa có | JUnit `TestWatcher` thiết lập `Dispatchers.setMain` / `resetMain` | Hỗ trợ test `viewModelScope` xác định | 25 |
| `app/src/test/java/com/example/foodapp/testutil/FakeFoodRepository.kt` | Tạo mới | Chưa có | Fake `FoodRepository` kiểm soát flow, đếm lượt gọi và theo dõi cancellation | Unit test ViewModel không dùng Firebase thật | 43 |
| `app/src/test/java/com/example/foodapp/feature/home/HomeViewModelTest.kt` | Tạo mới | Chưa có | 5 test case: loading→success, empty, loading→error, retry cho categories & bestFoods | Xác minh hành vi thực tế `HomeViewModel` | 173 |
| `app/src/test/java/com/example/foodapp/feature/itemlist/ItemListViewModelTest.kt` | Tạo mới | Chưa có | 5 test case: `SavedStateHandle`, empty, error+retry, đổi danh mục nhanh hủy request cũ, chặn query trùng khi recomposition | Xác minh hành vi thực tế `ItemListViewModel` | 175 |
| `app/src/test/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModelTest.kt` | Tạo mới | Chưa có | 4 test case: recommended loading→success, empty, error+retry, tăng/giảm/giữ/reset `quantity` | Xác minh hành vi thực tế `FoodDetailViewModel` | 127 |
| `app/src/test/java/com/example/foodapp/core/navigation/FoodSelectionViewModelTest.kt` | Tạo mới | Chưa có | 1 test case: chọn món, đổi món đề xuất liên tiếp và xóa lựa chọn | Xác minh shared selection state | 27 |
| `docs/task-02-mvvm-hilt-integration-report.md` | Tạo mới | Chưa có | Báo cáo bàn giao Task 2 phục vụ independent code review | Yêu cầu Part D | *(file này)* |

### 5.4. File di chuyển / refactor trong Task 2 (kèm file cũ đã xóa)

| File mới (Sau) | Loại thay đổi | File cũ (Trước — đã xóa) | Lý do | Dòng code |
|---|---|---|---|---:|
| `app/src/main/java/com/example/foodapp/domain/model/CategoryModel.kt` | Di chuyển | `domain/CategoryModel.kt` | Chuyển vào `domain.model` theo kiến trúc chuẩn | 8 |
| `app/src/main/java/com/example/foodapp/domain/model/FoodModel.kt` | Di chuyển | `domain/FoodModel.kt` | Chuyển vào `domain.model` (giữ nguyên các field schema Firebase) | 21 |
| `app/src/main/java/com/example/foodapp/core/navigation/Screen.kt` | Di chuyển + chỉnh nhẹ | `ui/navigation/Screen.kt` | Chuyển vào `core.navigation`, bỏ import thừa, thêm hằng `ARG_ID`/`ARG_TITLE` | 17 |
| `app/src/main/java/com/example/foodapp/core/ui/theme/Color.kt` | Di chuyển | `ui/theme/Color.kt` | Chuyển vào `core.ui.theme` | 12 |
| `app/src/main/java/com/example/foodapp/core/ui/theme/Theme.kt` | Di chuyển | `ui/theme/Theme.kt` | Chuyển vào `core.ui.theme`, bỏ import `Activity` thừa | 47 |
| `app/src/main/java/com/example/foodapp/core/ui/theme/Type.kt` | Di chuyển | `ui/theme/Type.kt` | Chuyển vào `core.ui.theme` | 18 |
| `app/src/main/java/com/example/foodapp/feature/home/HomeScreen.kt` | Di chuyển + refactor | `screens/dashboard/MainScreen.kt` | Tách `HomeRoute` (`hiltViewModel()`, `collectAsStateWithLifecycle`) & `HomeScreen` (stateless + `@Preview`), thêm `Empty`/`Error`/`Retry`, thêm `key`/`contentType` cho `LazyVerticalGrid` | 202 |
| `app/src/main/java/com/example/foodapp/feature/home/CategorySection.kt` | Di chuyển + refactor | `screens/dashboard/CategoryItem.kt` | Nhận `UiState<List<CategoryModel>>` + `onRetry` thay vì boolean loading rời | 129 |
| `app/src/main/java/com/example/foodapp/feature/home/FoodItemCardGrid.kt` | Di chuyển | `screens/dashboard/FoodItemCardGrid.kt` | Chuyển sang `feature.home`, cập nhật import | 134 |
| `app/src/main/java/com/example/foodapp/feature/home/MyBottomBar.kt` | Di chuyển + sửa nhỏ | `screens/dashboard/MyBottomBar.kt` | Chuyển sang `feature.home`, dùng `rememberSaveable` giữ tab khi xoay, sửa typo `lable`→`label` | 65 |
| `app/src/main/java/com/example/foodapp/feature/home/TopBar.kt` | Di chuyển | `screens/dashboard/TopBar.kt` | Chuyển sang `feature.home` | 87 |
| `app/src/main/java/com/example/foodapp/feature/itemlist/ItemListScreen.kt` | Di chuyển + refactor | `screens/ItemList/ItemListScreen.kt` | Tách `ItemListRoute` & `ItemListScreen` (+ `@Preview`), nhận `UiState` với 4 trạng thái + `Retry`, bỏ `LaunchedEffect` không suspend | 153 |
| `app/src/main/java/com/example/foodapp/feature/itemlist/ItemsCard.kt` | Di chuyển + tối ưu nhẹ | `screens/ItemList/ItemsCard.kt` | Chuyển sang `feature.itemlist`, thêm `key`/`contentType` cho `LazyColumn`, chuẩn hóa tên `FoodListItemCard`/`TimingRow`/`onItemClick` | 174 |
| `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailScreen.kt` | Di chuyển + refactor | `screens/detailFood/DetailScreen.kt` | Tách `FoodDetailRoute` & `FoodDetailScreen` (+ `@Preview`), bỏ truyền `MainViewModel` vào UI trình bày, dùng `item.copy(numberInCart = quantity)` tránh mutate trực tiếp model | 163 |
| `app/src/main/java/com/example/foodapp/feature/fooddetail/RecommendedList.kt` | Di chuyển + refactor | `screens/detailFood/RecommendedList.kt` | Loại bỏ phụ thuộc `MainViewModel`, nhận `UiState<List<FoodModel>>` + `onRetry`, thêm `key`/`contentType` | 85 |
| `app/src/main/java/com/example/foodapp/feature/fooddetail/HeaderSection.kt` | Di chuyển + tối ưu nhẹ | `screens/detailFood/HeaderSection.kt` | Chuyển sang `feature.fooddetail`, dùng `AsyncImage` thay `Image(rememberAsyncImagePainter(...))` | 94 |
| `app/src/main/java/com/example/foodapp/feature/fooddetail/TitleNumberRow.kt` | Di chuyển | `screens/detailFood/TitleNumberRow.kt` | Chuyển sang `feature.fooddetail` | 129 |
| `app/src/main/java/com/example/foodapp/feature/fooddetail/RowDetail.kt` | Di chuyển | `screens/detailFood/RowDetail.kt` | Chuyển sang `feature.fooddetail`, bỏ import thừa `android.R.attr.text` | 65 |
| `app/src/main/java/com/example/foodapp/feature/fooddetail/DescriptionSection.kt` | Di chuyển | `screens/detailFood/DescriptionSection.kt` | Chuyển sang `feature.fooddetail` | 42 |
| `app/src/main/java/com/example/foodapp/feature/fooddetail/FooterSection.kt` | Di chuyển | `screens/detailFood/FooterSection.kt` | Chuyển sang `feature.fooddetail` | 84 |

### 5.5. File cũ đã xóa (được thay thế hoàn toàn)

- `app/src/main/java/com/example/foodapp/repository/MainRepository.kt` → thay bằng `domain/repository/FoodRepository.kt` + `data/repository/FoodRepositoryImpl.kt`.
- `app/src/main/java/com/example/foodapp/viewModel/MainViewModel.kt` → thay bằng `HomeViewModel`, `ItemListViewModel`, `FoodDetailViewModel` và `FoodSelectionViewModel`.
- Toàn bộ 20 file cũ đã di chuyển ở bảng `5.4` (và các thư mục rỗng `repository/`, `viewModel/`, `ui/`, `screens/` đã được dọn sạch).

---

## 6. Chi tiết triển khai Hilt

### 6.1. Các thành phần Hilt chính

- **`FoodApplication`** (`app/src/main/java/com/example/foodapp/FoodApplication.kt`): gắn `@HiltAndroidApp`, khai báo `android:name=".FoodApplication"` tại `app/src/main/AndroidManifest.xml:6`. Duy nhất 1 lớp `Application`.
- **`MainActivity`** (`app/src/main/java/com/example/foodapp/MainActivity.kt`): kế thừa `ComponentActivity`, gắn `@AndroidEntryPoint`.
- **`FirebaseModule`** (`app/src/main/java/com/example/foodapp/di/FirebaseModule.kt`): `@Module @InstallIn(SingletonComponent::class) object FirebaseModule`, cung cấp `FirebaseDatabase.getInstance("https://foodapp-6ac14-default-rtdb.asia-southeast1.firebasedatabase.app")` với `@Provides @Singleton`.
- **`RepositoryModule`** (`app/src/main/java/com/example/foodapp/di/RepositoryModule.kt`): `@Module @InstallIn(SingletonComponent::class) abstract class RepositoryModule`, dùng `@Binds @Singleton` ánh xạ `FoodRepositoryImpl` → `FoodRepository`.
- **ViewModel Injection:** 4 ViewModel đều dùng `@HiltViewModel` + `@Inject constructor(...)` và được lấy trong Compose bằng API không deprecated `androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()` từ `androidx.hilt:hilt-lifecycle-viewmodel-compose:1.4.0`.

### 6.2. Bảng Component và Scope của từng Dependency

| Dependency / Type | Cách cung cấp | Hilt Component | Scope | Giải thích lựa chọn |
|---|---|---|---|---|
| `FirebaseDatabase` | `@Provides` (`FirebaseModule`) | `SingletonComponent` | `@Singleton` | Một kết nối RTDB `asia-southeast1` duy nhất dùng chung toàn app, tránh gọi `getInstance()` rải rác. |
| `FoodRepository` (`FoodRepositoryImpl`) | `@Binds` (`RepositoryModule`) + `@Inject constructor` | `SingletonComponent` | `@Singleton` | Chia sẻ 1 instance duy nhất cho mọi `ViewModel` (`HomeViewModel`, `ItemListViewModel`, `FoodDetailViewModel`) và sẵn sàng giữ luồng realtime menu dùng chung ở Task 3 mà không phải đổi scope. |
| `HomeViewModel` | `@HiltViewModel` | `ViewModelComponent` | Scoped theo `Screen.Home` `NavBackStackEntry` | Tự sống sót khi xoay màn hình và chỉ tồn tại cùng destination Home. |
| `ItemListViewModel` | `@HiltViewModel` (inject `FoodRepository`, `SavedStateHandle`) | `ViewModelComponent` | Scoped theo `Screen.Items` `NavBackStackEntry` | Tự nhận argument `id` từ `SavedStateHandle`, tự hủy `viewModelScope` & listener Firebase ngay khi Back rời khỏi danh mục. |
| `FoodDetailViewModel` | `@HiltViewModel` | `ViewModelComponent` | Scoped theo `Screen.Detail` `NavBackStackEntry` | Tách biệt quản lý món đề xuất và `quantity` theo vòng đời màn hình Detail; giữ `quantity` qua xoay màn hình. |
| `FoodSelectionViewModel` | `@HiltViewModel` | `ViewModelComponent` | Scoped theo `MainActivity` (`LocalViewModelStoreOwner` ngoài `NavHost`) | 1 instance chia sẻ duy nhất giữa `Home`, `Items`, `Detail`, sống sót qua xoay màn hình cho tới khi Task 3 chuyển sang `detail/{foodId}`. |

### 6.3. Bằng chứng Hilt thực sự sinh mã (phân biệt rõ với việc KSP chỉ chạy)

Trong Task 1, KSP chạy nhưng `:app:hiltJavaCompile{Debug,Release}` là `NO-SOURCE` và thư mục `app/build/generated/ksp` có `0` file. Ở Task 2, **Hilt và Dagger thực sự đã sinh đầy đủ mã nguồn Java + quy tắc ProGuard ở cả hai biến thể `debug` và `release`**, và các task `:app:hiltJavaCompileDebug`, `:app:hiltJavaCompileRelease`, `:app:transform{Debug,Release}ClassesWithAsm` đều biên dịch thành công không lỗi (`MissingBinding`/`DuplicateBindings` = `0`):

| Hạng mục kiểm chứng | File generated thực tế tiêu biểu (đều tồn tại cho cả `debug` và `release`) |
|---|---|
| **Application** | `app/build/generated/hilt/component_sources/{debug,release}/com/example/foodapp/Hilt_FoodApplication.java`<br>`app/build/generated/ksp/{debug,release}/java/com/example/foodapp/FoodApplication_GeneratedInjector.java` |
| **Activity** | `app/build/generated/ksp/{debug,release}/java/com/example/foodapp/Hilt_MainActivity.java`<br>`app/build/generated/ksp/{debug,release}/java/com/example/foodapp/MainActivity_GeneratedInjector.java` |
| **ViewModels (4/4)** | `app/build/generated/ksp/{debug,release}/java/com/example/foodapp/feature/home/HomeViewModel_{Factory,HiltModules}.java`<br>`app/build/generated/ksp/{debug,release}/java/com/example/foodapp/feature/itemlist/ItemListViewModel_{Factory,HiltModules}.java`<br>`app/build/generated/ksp/{debug,release}/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel_{Factory,HiltModules}.java`<br>`app/build/generated/ksp/{debug,release}/java/com/example/foodapp/core/navigation/FoodSelectionViewModel_{Factory,HiltModules}.java` |
| **Firebase & Repository DI** | `app/build/generated/ksp/{debug,release}/java/com/example/foodapp/di/FirebaseModule_ProvideFirebaseDatabaseFactory.java`<br>`app/build/generated/ksp/{debug,release}/java/com/example/foodapp/data/repository/FoodRepositoryImpl_Factory.java`<br>`app/build/generated/ksp/{debug,release}/java/hilt_aggregated_deps/_com_example_foodapp_di_{FirebaseModule,RepositoryModule}.java` |
| **Dependency Graph** | `app/build/generated/hilt/component_sources/{debug,release}/com/example/foodapp/DaggerFoodApplication_HiltComponents_SingletonC.java`<br>`app/build/generated/hilt/component_sources/{debug,release}/com/example/foodapp/FoodApplication_HiltComponents.java`<br>`app/build/generated/hilt/component_trees/{debug,release}/com/example/foodapp/FoodApplication_ComponentTreeDeps.java` |
| **ProGuard / R8 Rules** | 8 file `app/build/generated/ksp/{debug,release}/resources/META-INF/proguard/*_LazyClassKeys.pro` (đã hợp nhất đủ 8 rule vào `app/build/outputs/mapping/release/configuration.txt`). |

**Kiểm tra nội dung `DaggerFoodApplication_HiltComponents_SingletonC.java` (`L490-L505`, `L594-L638`):**
- `SingletonCImpl` khởi tạo `provideFirebaseDatabaseProvider = DoubleCheck.provider(...)` (`@Singleton`) và `bindFoodRepositoryProvider = DoubleCheck.provider((Provider)(foodRepositoryImplProvider))` (`@Singleton`), truyền `provideFirebaseDatabaseProvider.get()` vào `new FoodRepositoryImpl(...)`.
- `ViewModelCImpl.SwitchingProvider` khởi tạo trực tiếp `HomeViewModel`, `ItemListViewModel` (kèm `savedStateHandle`), `FoodDetailViewModel` (cùng nhận `singletonCImpl.bindFoodRepositoryProvider.get()`) và `FoodSelectionViewModel`.

---

## 7. Repository, ViewModel và StateFlow

- **Tổ chức Repository:** `domain/repository/FoodRepository` chỉ khai báo `Flow<List<CategoryModel>>` và `Flow<List<FoodModel>>`, không import Firebase. `data/repository/FoodRepositoryImpl` giữ nguyên tên node/field Firebase hiện tại (`Category`, `Foods`, `BestFood`, `CategoryId`) và hành vi truy vấn (`addValueEventListener` cho `observeCategories()`, `addListenerForSingleValueEvent` cho `getBestFoods()` và `getFoodsByCategory()`).
- **Xử lý Firebase listener & hoàn tất Flow:**
  - `observeCategories()`: đăng ký `ref.addValueEventListener(listener)` và luôn gỡ trong `awaitClose { ref.removeEventListener(listener) }`.
  - `getBestFoods()` và `getFoodsByCategory()`: *(lịch sử Task 2)* đã gọi `close()` ngay sau `trySend(foods)` trong `onDataChange` và giữ `addListenerForSingleValueEvent(listener)` với giả định `awaitClose { query.removeEventListener(listener) }` sẽ gỡ được listener khi hủy sớm.
  - **[Hiệu chỉnh sau review – Task 2.1 (P2-02)]:** Nhận định trên là **chưa chính xác** với `firebase-database:23.0.0`. Kiểm tra bytecode `Query.class` xác nhận `addListenerForSingleValueEvent(listener)` bọc `listener` bên trong `new Query$1(this, listener)` khi đăng ký, nên `query.removeEventListener(listener)` với instance gốc trong `awaitClose` **không** gỡ được listener đang chờ. Task 2.1 đã sửa cả `getBestFoods()` và `getFoodsByCategory()` sang `query.addValueEventListener(listener)` kết hợp `AtomicBoolean` giới hạn một kết quả + `close()` + `awaitClose { query.removeEventListener(listener) }`, và bổ sung `FoodRepositoryImplTest` kiểm chứng trực tiếp bằng `assertSame`.
  - **Xử lý lỗi `onCancelled` và deserialization:** Trong mọi phương thức, `onCancelled(error)` gọi `close(error.toException())` (và bọc `getValue(...)` bằng `try/catch -> close(exception)`) — **tuyệt đối không** chuyển lỗi thành `emptyList()`.
- **Quản lý UI State, Error & Retry:**
  - `UiState<out T>` phân biệt rõ `Loading`, `Success`, `Empty`, `Error`.
  - Cả 3 feature ViewModel dùng mô hình trigger `MutableStateFlow` + `flatMapLatest` + `.map { if (isEmpty) Empty else Success(it) }` + `.onStart { emit(Loading) }` + `.catch { ... }` + `.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)`. *(Lịch sử Task 2 từng đưa `it.message.orEmpty()` vào `UiState.Error`.)*
  - **[Hiệu chỉnh sau review – Task 2.1 (P3-01)]:** Đưa `throwable.message` vào `UiState.Error` có thể làm lộ thông báo nội bộ Firebase hoặc lỗi deserialize lên UI. Task 2.1 đã đổi `UiState.Error` sang giữ `@StringRes val messageResId: Int` (`error_load_categories`, `error_load_foods`, `error_load_recommended_foods`) và ghi chi tiết kỹ thuật bằng `java.util.logging.Logger` mà vẫn giữ ViewModel độc lập với `Context`.
  - `Flow.catch` tự động không bắt `CancellationException`, nên cancellation được truyền đúng quy tắc structured concurrency.
  - Khi gặp lỗi, `flatMapLatest` vẫn sống (do lỗi đã được bắt ở inner flow), nên nhấn `Retry` tăng counter trigger sẽ tự hủy flow cũ, phát `Loading` và gọi lại repository.
- **Tránh duplicate listener & race condition:**
  - `stateIn(..., SharingStarted.WhileSubscribed(5_000), ...)` chia sẻ một upstream duy nhất cho mọi collector và giữ sống 5 giây khi xoay màn hình (không tạo lại listener Firebase khi xoay), đồng thời tự dừng và kích hoạt `awaitClose` khi màn hình vào nền quá 5 giây (nhờ `collectAsStateWithLifecycle()`).
  - Trong `ItemListViewModel`: *(lịch sử Task 2)* `loadCategory(categoryId)` trước đây chỉ bỏ qua khi `uiState.value !is UiState.Error`, và được gọi trong `SideEffect` của `ItemListRoute`. Khi đổi sang `categoryId` khác, `flatMapLatest` hủy ngay request cũ nên kết quả trả về chậm của danh mục trước không thể ghi đè danh mục mới.
  - **[Hiệu chỉnh sau review – Task 2.1 (P2-01)]:** Nhận định Task 2 rằng cách kết hợp `SideEffect` + `loadCategory` tránh gọi lặp khi recomposition là **sai ở trạng thái `UiState.Error`** (có thể tạo vòng lặp `Loading ↔ Error` liên tục khi Firebase từ chối đọc). Task 2.1 đã gỡ `SideEffect` khỏi `ItemListRoute` (dùng duy nhất `SavedStateHandle` để khởi tạo lần tải đầu) và sửa `loadCategory(categoryId)` bỏ qua cùng `categoryId` bất kể `UiState` (chỉ `retry()` tạo request mới).
- **Quản lý `selectedFood`, Navigation & quyết định Shared ViewModel:**
  - Đã tách toàn bộ tải dữ liệu và state nghiệp vụ ra 3 feature ViewModel (`HomeViewModel`, `ItemListViewModel`, `FoodDetailViewModel`) scoped theo từng `NavBackStackEntry`.
  - Giữ lại `FoodSelectionViewModel` siêu gọn ở Activity scope để chia sẻ duy nhất `selectedFood: StateFlow<FoodModel?>` giữa `Home`/`ItemList` và `FoodDetail` mà không phải mở rộng phạm vi sang refactor navigation bằng `foodId` trong Task 2.
  - Trong `AppNavHost`, sử dụng `LastFoodHolder` (object thường được `remember`, không tạo `MutableState` thừa) để khi người dùng nhấn Back (`clearSelectedFood()` + `navigateUp()`), màn hình Detail không bị chớp trắng trong hoạt ảnh pop; đồng thời nếu tiến trình bị khởi tạo lại (`currentFood == null`) sẽ gọi `LaunchedEffect(Unit) { navController.navigateUp() }` để thoát an toàn thay vì kẹt màn hình trống.
  - `FoodDetailViewModel` giữ `quantity` sống sót qua xoay màn hình, chỉ reset khi `food.Id` đổi (ví dụ chọn món đề xuất khác). Khi thêm vào giỏ, truyền `item.copy(numberInCart = quantity)` sang `ManagmentCart` để không mutate trực tiếp object đang nằm trong `StateFlow`.
- **Giới hạn còn tồn tại (dành cho Task 3):**
  - `FoodDetail` vẫn phụ thuộc `selectedFood` trong bộ nhớ (chưa khôi phục được món cụ thể sau process death bằng `foodId`).
  - `HomeViewModel` và `FoodDetailViewModel` vẫn gọi `getBestFoods()` đọc một lần riêng lẻ (sẽ gộp về luồng realtime dùng chung `/Foods` trong Task 3 theo plan).

---

## 8. Dependency và cấu hình build

| Dependency / Cấu hình | Phiên bản trước (sau Task 1) | Phiên bản sau (Task 2) | Lý do |
|---|---|---|---|
| `androidx.room:room-ktx` | `2.8.5` | **Đã xóa** | Xử lý `P3-01`: artifact 2.8.5 chỉ chứa metadata phiên bản, dư thừa so với `room-runtime:2.8.5`. |
| `androidx.room:room-runtime` & `room-compiler` (KSP) | `2.8.5` | `2.8.5` *(giữ nguyên)* | Bảo toàn kết quả Task 1 cho giai đoạn Room giỏ hàng. |
| `androidx.hilt:hilt-lifecycle-viewmodel-compose` | *(chưa có)* | **`1.4.0`** *(thêm mới)* | Cung cấp `androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()` (API không deprecated, thay thế `androidx.hilt.navigation.compose.hiltViewModel` đã bị deprecated từ 1.3.0+). Xác minh `.module` khớp `hilt-android:2.59`, `lifecycle-viewmodel-compose:2.11.0`, `kotlin-stdlib:2.2.20`. |
| `androidx.lifecycle:lifecycle-runtime-compose` | *(chỉ có transitive `2.11.1`)* | **`2.11.1`** *(khai báo tường minh)* | Khai báo trực tiếp dependency cho `collectAsStateWithLifecycle()`, đồng bộ `lifecycleRuntimeKtx = "2.11.1"`. |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test` (`testImplementation`) | *(chưa có)* | **`1.10.2`** *(thêm mới)* | Phục vụ unit test ViewModel/Flow (`runTest`, `StandardTestDispatcher`, `UnconfinedTestDispatcher`), đồng khớp chính xác với `kotlinx-coroutines-core:1.10.2` đang resolve trên classpath. |
| `compileOptions` (`sourceCompatibility` / `targetCompatibility`) | `JavaVersion.VERSION_11` | **`JavaVersion.VERSION_17`** | Nâng theo khuyến nghị chính thức cho Hilt + Compose (`kb://android/training/dependency-injection/hilt-android`). |
| Kotlin JVM Target (AGP 9 built-in Kotlin `2.2.10`) | Tự đồng bộ `11` | Tự đồng bộ **`17`** | Theo `kb://android/build/migrate-to-built-in-kotlin`, AGP 9 built-in Kotlin mặc định đồng bộ `jvmTarget` theo `compileOptions.targetCompatibility`. Đã xác minh bằng `javap -v`: `HomeViewModel.class` = `major version: 61`, `Hilt_FoodApplication.class` = `major version: 61` (cả Java và Kotlin cùng Java 17, `minSdk = 24` vẫn build & chạy tốt nhờ D8/R8 desugaring). |
| JDK chạy Gradle | JetBrains JBR `25.0.3` | JetBrains JBR `25.0.3` *(giữ nguyên, sửa escape `C\:/` trong `gradle.properties`)* | Phân biệt rõ JDK chạy Gradle (`25.0.3`) với bytecode target (`17`). |

- **Trạng thái KSP (`2.3.15`):** Chạy sạch cho cả `:app:kspDebugKotlin` và `:app:kspReleaseKotlin`, nạp đủ 15 processor (14 Hilt/Dagger + 1 Room). Hilt đã sinh đầy đủ code ở cả hai biến thể; Room chưa sinh code vì chưa có `@Entity`/`@Dao`/`@Database` trong phạm vi Task 2.
- **Trạng thái R8 (Release):** Giữ nguyên cấu hình `optimization { enable = true; packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**") }`. `:app:minifyReleaseWithR8` đạt **PASS**; `app/build/outputs/mapping/release/configuration.txt` (`68,652` bytes) đã hợp nhất đủ **8** rule `*_LazyClassKeys.pro` do Hilt KSP sinh ra, với `0` `REMOVED CONSUMER RULE`. `app-release-unsigned.apk` đạt `11,295,428` bytes (`Uncompressed Dex Size: 6,255,068 bytes`, `Dex Heuristic Obfuscation: 64.61%`).

---

## 9. Kết quả kiểm thử

### 9.1. Bảng kết quả Unit Test và Kiểm thử Runtime

| Test ID | Tình huống | Kết quả mong đợi | Kết quả thực tế | Trạng thái |
|---|---|---|---|---|
| UT-01 | `HomeViewModelTest.categories_transitionsFromLoadingToSuccess` | Trạng thái chuyển `Loading` → `Success(categories)` | `Loading` trước khi emit, sau emit là `Success` khớp 2 danh mục | `PASS` |
| UT-02 | `HomeViewModelTest.bestFoods_transitionsFromLoadingToSuccess` | Trạng thái chuyển `Loading` → `Success(bestFoods)` | `Loading` trước khi emit, sau emit là `Success` khớp 2 món nổi bật | `PASS` |
| UT-03 | `HomeViewModelTest.categoriesAndBestFoods_emitEmptyWhenRepositoryReturnsEmptyList` | Trả về `UiState.Empty` khi danh sách rỗng | Cả `categoriesState` và `bestFoodsState` bằng `UiState.Empty` | `PASS` |
| UT-04 | `HomeViewModelTest.categories_transitionsFromLoadingToErrorAndRecoversOnRetry` | Chuyển `Loading` → `Error` khi repo lỗi và phục hồi `Success` khi `retryCategories()` | `Error("Permission denied")` → sau retry gọi repo lần 2 và chuyển `Success` | `PASS` |
| UT-05 | `HomeViewModelTest.bestFoods_transitionsFromLoadingToErrorAndRecoversOnRetry` | Chuyển `Loading` → `Error` khi repo lỗi và phục hồi `Success` khi `retryBestFoods()` | `Error("Network offline")` → sau retry gọi repo lần 2 và chuyển `Success` | `PASS` |
| UT-06 | `ItemListViewModelTest.savedStateHandleCategoryId_transitionsFromLoadingToSuccess` | Tự tải danh sách món theo `id` từ `SavedStateHandle` (`Loading` → `Success`) | Đọc `id="0"`, chuyển `Loading` → `Success` | `PASS` |
| UT-07 | `ItemListViewModelTest.loadCategory_emitsEmptyWhenRepositoryReturnsEmptyList` | Danh mục không có món trả về `UiState.Empty` | `uiState == UiState.Empty` | `PASS` |
| UT-08 | `ItemListViewModelTest.loadCategory_transitionsFromLoadingToErrorAndRecoversOnRetry` | `Loading` → `Error` khi lỗi, `retry()` phục hồi `Success` | `Error("Database cancelled")` → sau `retry()` thành `Success` | `PASS` |
| UT-09 | `ItemListViewModelTest.rapidCategorySwitch_cancelsOldRequestAndPreventsStaleOverwrite` | Đổi nhanh `"0"` → `"1"` hủy flow `"0"`, kết quả chậm của `"0"` không ghi đè `"1"` | `cancelledCategoryIds` chứa `"0"`, `uiState` giữ nguyên món của `"1"` | `PASS` |
| UT-10 | `ItemListViewModelTest.loadCategory_sameCategoryWhenAlreadyLoaded_doesNotDuplicateQuery` | Gọi lặp `loadCategory("0")` khi recomposition không query lại | `requestedCategoryIds == ["0"]` (chỉ 1 lượt gọi) | `PASS` |
| UT-11 | `FoodDetailViewModelTest.recommendedFoods_transitionsFromLoadingToSuccess` | Tải món đề xuất chuyển `Loading` → `Success` | `Loading` → `Success` khớp danh sách đề xuất | `PASS` |
| UT-12 | `FoodDetailViewModelTest.recommendedFoods_emitsEmptyWhenRepositoryReturnsEmptyList` | Không có món đề xuất trả `UiState.Empty` | `recommendedFoodsState == UiState.Empty` | `PASS` |
| UT-13 | `FoodDetailViewModelTest.recommendedFoods_transitionsToErrorAndRecoversOnRetry` | Lỗi trả `UiState.Error`, `retryRecommendedFoods()` phục hồi `Success` | `Error("Firebase read failed")` → retry thành `Success` (2 lượt gọi) | `PASS` |
| UT-14 | `FoodDetailViewModelTest.quantity_incrementsDecrementsClampsAtOneAndResetsOnFoodSwitch` | Tăng/giảm kẹp tối thiểu `1`, giữ số lượng khi `syncFood` cùng món (xoay màn hình), reset khi đổi món khác | `1 → 1 → 3 → 3 (same food) → 3 (burger) → 2` đúng từng bước | `PASS` |
| UT-15 | `FoodSelectionViewModelTest.selectFood_preservesUpdatesAndClearsSelectedFood` | Shared ViewModel giữ món đang chọn, cập nhật khi chuyển món đề xuất, xóa khi Back | `null → firstFood → recommendedFood → null` | `PASS` |
| UT-16 | `ExampleUnitTest.addition_isCorrect` (test có sẵn) | Giữ nguyên pass | `PASS` | `PASS` |
| RT-01 | Cài `app-debug.apk` và khởi chạy trên `Pixel_7a` (`emulator-5554`) | Khởi tạo Hilt `FoodApplication` & `MainActivity` không crash | Cài thành công (`23.37 MB`), chạy ổn định `PID 2258` | `PASS` |
| RT-02 | Màn hình Home tải dữ liệu live từ Firebase `asia-southeast1` | Hiển thị danh mục & `Foods for you` | Hiển thị `Pizza`, `Burger`, `Chicken`, `Sushi`, `Meat`, `Hotdog` và `Margherita`, `Pepperoni Lovers`, `Classic Beef Burger`, `Spicy Jalapeño Burger` | `PASS` |
| RT-03 | Home → `Pizza` → Back → `Burger` | Mở đúng danh mục, không dính dữ liệu cũ | `Pizza` hiển thị các món Pizza; sau Back và chọn `Burger` mở đúng danh sách Burger | `PASS` |
| RT-04 | `Burger` → `Classic Beef Burger` → `+`, `+`, `-` | Mở Detail, tăng/giảm số lượng từ `1 → 3 → 2` | Hiển thị `Classic Beef Burger`, số lượng cập nhật về `2` | `PASS` |
| RT-05 | Xoay màn hình Detail (Portrait → Landscape → Portrait) | Không crash, bảo toàn `selectedFood` và `quantity = 2` | `PID 2258` không đổi; sau xoay lại Portrait vẫn hiển thị `Classic Beef Burger` và `text="2"` | `PASS` |
| RT-06 | Mở 2 món đề xuất liên tiếp (`Margherita` → `Pepperoni Lovers`) + `Add to Cart` | Đổi nội dung món đúng, reset số lượng về `1`, thêm giỏ không crash | `REC1_HAS_MARGHERITA=True`, `REC1_HAS_QTY1=True`, `REC2_HAS_PEPPERONI=True`, `PID_AFTER_CART=2258` | `PASS` |
| RT-07 | Back navigation từ Detail → Burger → Home và Home → `Margherita` → Back | Quay về đúng màn hình trước trong backstack | `BACK1_IS_BURGER_LIST=True`, `BACK2_IS_HOME=True`, `HOME_TO_DETAIL_MARGHERITA=True`, `HOME_DETAIL_BACK_IS_HOME=True` | `PASS` |
| RT-08 | Kiểm tra Logcat của `com.example.foodapp` (`PID 2258`) | Không có lỗi Hilt, Firebase, ViewModel, Navigation hay crash | `0` log mức `Error`/`Fatal` trong `PID 2258` | `PASS` |
| RT-09 | Cài & chạy bản `app-release-unsigned.apk` đã ký trên thiết bị | Cần `signingConfig` release | Chưa cấu hình ký release trong phạm vi Task 2 | `NOT TESTED` |
| RT-10 | Instrumented UI test (`connectedDebugAndroidTest`) | Không thuộc yêu cầu bắt buộc của Task 2 | Chỉ kiểm tra unit test JVM + kiểm thử thủ công tự động hóa qua Android CLI trên `Pixel_7a` | `NOT TESTED` |

> **[Hiệu chỉnh sau review – Task 2.1]:** Số liệu bảng `9.1` được giữ nguyên làm lịch sử tại thời điểm bàn giao Task 2 (`16` unit test). Sau review, đã phát hiện `UT-14` (`P3-02`) chuyển từ Pizza (`3`) sang Burger (`3`) không phát hiện được lỗi giữ nhầm số lượng, và các test lỗi (`UT-04`, `UT-05`, `UT-08`, `UT-13`) kiểm tra nguyên văn exception (`P3-01`). Toàn bộ đã được khắc phục kèm bổ sung test ranh giới listener (`P2-02`), regression test `P2-01` và `connectedDebugAndroidTest` (`4/4 PASS`) — xem chi tiết tại `docs/task-02-1-review-fixes-report.md`.

### 9.2. Tổng hợp các lệnh Gradle đã chạy (trạng thái cuối cùng)

| Lệnh thực tế | Exit code | Trạng thái | Chi tiết kết quả |
|---|---:|---|---|
| `.\gradlew.bat help` | `0` | `PASS` | `BUILD SUCCESSFUL in 1s`, configuration cache reused. |
| `.\gradlew.bat :app:kspDebugKotlin :app:kspReleaseKotlin --rerun-tasks --info` | `0` | `PASS` | `BUILD SUCCESSFUL in 14s`, nạp đủ 15 processor, sinh đầy đủ mã Hilt cho cả 2 biến thể. |
| `.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest :app:lintDebug` *(vòng xác minh cuối cùng)* | `0` | `PASS` | `BUILD SUCCESSFUL in 1m 20s` (111 tasks: 29 executed, 82 up-to-date). **Unit test:** `16` chạy, `16` thành công, `0` thất bại, `0` bỏ qua. **Lint:** `0 errors`, `35 warnings`. **Debug APK:** `24,502,035` bytes. **Release APK:** `11,295,428` bytes. |

---

## 10. Các vấn đề gặp phải

| # | Vấn đề đã phát hiện | Phân loại | Nguyên nhân gốc | Cách khắc phục | Kết quả chạy lại |
|---|---|---|---|---|---|
| 1 | `:app:lintDebug` ban đầu `FAIL` với 1 lỗi `[PropertyEscape]` tại `gradle.properties:22` | Lỗi có sẵn từ commit `b0f649f` | Ký tự `:` trong đường dẫn Windows `C:/Program Files/Android/Android Studio/jbr` chưa được escape theo chuẩn `.properties` của Android Lint | Sửa `C:/` thành `C\:/` tại `gradle.properties:22` (giữ nguyên giá trị thực tế Java `Properties` đọc ra) | `:app:lintDebug` đạt `PASS` (`0 errors`); `.\gradlew.bat -q javaToolchains` xác nhận vẫn nhận đúng `JetBrains JDK 25 (25.0.3)` |
| 2 | 4 warning Lint `[UsingMaterialAndMaterial3Libraries]` trong file mới `StateComponents.kt` | Phát sinh khi tạo file mới | Dùng `androidx.compose.material.*` trong project đã có `material3` | Chuyển `StateComponents.kt` sang `androidx.compose.material3.{Button, ButtonDefaults, CircularProgressIndicator, Text}` | Giảm từ `39` xuống `35` warnings (`0` warning từ mã nguồn mới viết trong Task 2) |
| 3 | Diff của `TinyDB.java` ban đầu có 35 dòng thay đổi ngoài ý muốn | Phát sinh bởi formatter nền của IDE | Extension Java trên IDE tự wrap lại các comment Javadoc khi file được chỉnh | Khôi phục nguyên bản Javadoc của `HEAD:TinyDB.java`, chỉ giữ đúng 1 dòng thay đổi import `FoodModel` (`+1/-1`) | `git diff app/src/main/java/com/example/foodapp/Helper/TinyDB.java` gọn đúng 1 dòng; build & test `PASS` |
| 4 | Không tìm thấy `docs/foodapp-development-plan-feedback-round2.md` trực tiếp dưới `docs/` | Sai khác vị trí tài liệu | File thực tế nằm tại `docs/feedback/plan/foodapp-development-plan-feedback-round2.md` | Tìm và đọc đầy đủ file tại đúng đường dẫn | Đã đối chiếu đầy đủ trước khi triển khai |
| 5 | Trong kiểm thử xoay màn hình sang ngang (`Landscape`), kiểm tra text `Classic Beef Burger` ngay lập tức trên viewport trả `False` | Hành vi layout có sẵn của `HeaderSection` | Ảnh `HeaderSection` cao cố định `400.dp` (~1050px) chiếm hết chiều cao màn hình ngang `1080px` khi chưa cuộn | Xác minh xoay lại Portrait: cả `Classic Beef Burger` và số lượng `2` đều được bảo toàn nguyên vẹn (`PORTRAIT_HAS_BURGER=True`, `PORTRAIT_HAS_QTY2=True`) | `PASS` |

### Warning còn tồn tại & Technical Debt

- **35 Lint warnings có sẵn (không thuộc phạm vi sửa của Task 2):**
  - `UsingMaterialAndMaterial3Libraries` (18 warning trên các file UI di chuyển từ bản cũ: `HomeScreen`, `CategorySection`, `FoodItemCardGrid`, `MyBottomBar`, `TopBar`, `ItemListScreen`, `ItemsCard`, `FoodDetailScreen`, `DescriptionSection`, `FooterSection`, `RowDetail`, `TitleNumberRow`) — sẽ xử lý khi migrate toàn bộ sang Material 3.
  - `NewerVersionAvailable` / `GradleDependency` / `AndroidGradlePluginVersion` (10 warning trên các phiên bản đang cố tình ghim như `agp 9.4.1`, `kotlin 2.2.10`, `hilt 2.59.2`, `kotlinx-coroutines-test 1.10.2`, `compose-bom`, `coil`, `firebase-database`).
  - `UnusedResources` (5 màu template trong `colors.xml`), `RedundantLabel` (`AndroidManifest.xml:18`), `ModifierParameter` (`FooterSection.kt:32`).
- **Warning runtime/compiler có sẵn (Logcat & `javac`):**
  - `TinyDB.java`: `deprecation` và `unchecked` (mã legacy, sẽ xóa ở giai đoạn Room Cart).
  - `strip{Debug,Release}DebugSymbols`: không strip được `libandroidx.graphics.path.so`, `libdatastore_shared_counter.so` (không cài NDK).
  - Logcat `W/PersistentConnection`: khuyến nghị thêm `".indexOn": "BestFood"` và `".indexOn": "CategoryId"` trong Firebase Rules (thuộc giai đoạn Security Rules & luồng realtime dùng chung).
  - Logcat `W/ClassMapper`: `No setter/field for LocationId found on class com.example.foodapp.domain.model.FoodModel` (typo `LocationsId` có sẵn trong `FoodModel`, sẽ bỏ khi đổi sang schema tiếng Việt ở Task 3).
  - Logcat `W/WindowOnBackDispatcher`: `OnBackInvokedCallback is not enabled` (có sẵn từ manifest gốc).
- **Technical debt có chủ đích:** `FoodSelectionViewModel` tạm cho `selectedFood`, `Helper/TinyDB` + `ManagmentCart`, và chuỗi UI tiếng Anh/USD — toàn bộ nằm đúng ranh giới để Task 3 & Task 4 xử lý.

---

## 11. Checklist nghiệm thu

- [x] Đã xử lý P3-01.
- [x] Đã xử lý P3-02.
- [x] Đã sử dụng Android CLI.
- [x] Đã sử dụng Android Skills.
- [x] Đã sử dụng CodeGraph theo quy định.
- [x] Đã tích hợp @HiltAndroidApp.
- [x] Đã tích hợp @AndroidEntryPoint.
- [x] Đã tích hợp @HiltViewModel.
- [x] FirebaseDatabase được cung cấp qua Hilt.
- [x] Repository interface tách khỏi implementation.
- [x] Repository được inject qua constructor.
- [x] ViewModel không tự khởi tạo Repository.
- [x] Package được tổ chức theo feature.
- [x] StateFlow hoạt động đúng lifecycle.
- [x] Firebase listener được giải phóng đúng cách.
- [x] UI phân biệt được loading, success, empty và error.
- [x] Hilt thực sự sinh mã.
- [x] Build Debug thành công.
- [x] Build Release thành công.
- [x] Unit test thành công.
- [x] Đã kiểm tra lint và xử lý lỗi phát sinh.
- [x] Đã kiểm tra các luồng runtime nếu có thiết bị.
- [x] Bảo toàn chức năng hiện tại.
- [x] Không thay đổi Firebase data và schema.
- [x] Không phát sinh thay đổi ngoài phạm vi.
- [x] Đã viết báo cáo Markdown.

---

## 12. Các điểm cần reviewer kiểm tra

1. **Dependency Injection Scope (`di/FirebaseModule.kt`, `di/RepositoryModule.kt`):**
   - Kiểm tra `@Singleton` trên `@Binds bindFoodRepository` (thay vì lặp `@Singleton` trên cả `FoodRepositoryImpl`). Xác nhận có phù hợp với kế hoạch chia sẻ luồng realtime menu ở Task 3 không.
2. **Repository Design & Firebase Listener (`data/repository/FoodRepositoryImpl.kt`):**
   - *(Lịch sử Task 2)* Từng đề nghị kiểm tra `addListenerForSingleValueEvent` + `awaitClose { query.removeEventListener(listener) }` cũng như `close(error.toException())` và `try/catch` trong `onDataChange`.
   - **[Hiệu chỉnh sau review – Task 2.1 (P2-02)]:** Review xác nhận `addListenerForSingleValueEvent` trong Firebase `23.0.0` bọc listener bằng `Query$1` nên `removeEventListener(listener)` không gỡ được listener đang chờ. Đã thay bằng `addValueEventListener(listener)` + giới hạn 1 kết quả bằng `AtomicBoolean` + `close()` + `awaitClose { query.removeEventListener(listener) }`, được xác minh bằng `FoodRepositoryImplTest`.
3. **StateFlow Lifecycle & Coroutine Cancellation (`HomeViewModel.kt`, `ItemListViewModel.kt`, `FoodDetailViewModel.kt`):**
   - Kiểm tra mô hình `retryTrigger.flatMapLatest { ... }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)` kết hợp `collectAsStateWithLifecycle()`.
   - Lưu ý hành vi khi rời Home quá 5 giây (ví dụ ở màn hình Detail > 5s rồi quay lại): `WhileSubscribed(5_000)` sẽ hủy upstream và khi quay lại Home sẽ re-collect (gọi lại `observeCategories()`/`getBestFoods()`). Điều này đảm bảo giải phóng listener khi ở nền nhưng sẽ tạm hiển thị lại `Loading` trong tích tắc nếu quay lại sau > 5s — reviewer cần đánh giá xem đã phù hợp hay muốn cache danh sách mới nhất ở Task 3 khi có luồng realtime dùng chung tại Repository.
4. **Navigation & Shared State (`core/navigation/AppNavHost.kt`, `FoodSelectionViewModel.kt`):**
   - Kiểm tra cách `FoodSelectionViewModel` được scope vào `MainActivity` (qua `hiltViewModel()` bên ngoài `NavHost`) trong khi 3 feature ViewModel được scope theo từng `NavBackStackEntry`.
   - Kiểm tra `LastFoodHolder` trong `AppNavHost.kt:24-26, 70-71` (chống chớp trắng khi thoát Detail và tránh giữ `MutableState` thừa) và xử lý `if (currentFood == null) LaunchedEffect(Unit) { navController.navigateUp() }`.
5. **Khả năng Memory Leak & Regression:**
   - *(Lịch sử Task 2)* Từng nhận định `SideEffect { viewModel.loadCategory(categoryId) }` trong `ItemListRoute` là idempotent và an toàn trước recomposition. **[Hiệu chỉnh sau review – Task 2.1 (P2-01)]:** Nhận định này sai khi `uiState` là `UiState.Error`; đã gỡ `SideEffect` khỏi `ItemListRoute` (dùng duy nhất `SavedStateHandle`) và sửa `loadCategory` không tự retry trên `Error`. Riêng `SideEffect { viewModel.syncFood(item) }` trong `FoodDetailRoute` chỉ đồng bộ `quantity` theo `activeFoodId` và không kích hoạt tải mạng.
   - Kiểm tra `FoodDetailRoute` dùng `remember(context) { ManagmentCart(context) }` và `item.copy(numberInCart = quantity)` (không mutate model gốc trong `StateFlow`, không truyền `Context` vào `ViewModel`).
   - Kiểm tra sửa `gradle.properties:22` (`C\:/...`) có ảnh hưởng gì đến cấu hình Android Studio cục bộ trên máy reviewer hay không.
6. **Khả năng mở rộng cho Task 3+:**
   - Khi chuyển sang `detail/{foodId}` ở Task 3, chỉ cần xóa `FoodSelectionViewModel`, thêm `foodId` vào `Screen.Detail` và đọc từ `SavedStateHandle` trong `FoodDetailViewModel` mà không ảnh hưởng cấu trúc `Home` hay `ItemList`.

---

## 13. Git Change Summary

### `git status --short`

```text
 M app/build.gradle.kts
 M app/src/main/AndroidManifest.xml
 M app/src/main/java/com/example/foodapp/Helper/ManagmentCart.kt
 M app/src/main/java/com/example/foodapp/Helper/TinyDB.java
 M app/src/main/java/com/example/foodapp/MainActivity.kt
 D app/src/main/java/com/example/foodapp/domain/CategoryModel.kt
 D app/src/main/java/com/example/foodapp/domain/FoodModel.kt
 D app/src/main/java/com/example/foodapp/repository/MainRepository.kt
 D app/src/main/java/com/example/foodapp/screens/ItemList/ItemListScreen.kt
 D app/src/main/java/com/example/foodapp/screens/ItemList/ItemsCard.kt
 D app/src/main/java/com/example/foodapp/screens/dashboard/CategoryItem.kt
 D app/src/main/java/com/example/foodapp/screens/dashboard/FoodItemCardGrid.kt
 D app/src/main/java/com/example/foodapp/screens/dashboard/MainScreen.kt
 D app/src/main/java/com/example/foodapp/screens/dashboard/MyBottomBar.kt
 D app/src/main/java/com/example/foodapp/screens/dashboard/TopBar.kt
 D app/src/main/java/com/example/foodapp/screens/detailFood/DescriptionSection.kt
 D app/src/main/java/com/example/foodapp/screens/detailFood/DetailScreen.kt
 D app/src/main/java/com/example/foodapp/screens/detailFood/FooterSection.kt
 D app/src/main/java/com/example/foodapp/screens/detailFood/HeaderSection.kt
 D app/src/main/java/com/example/foodapp/screens/detailFood/RecommendedList.kt
 D app/src/main/java/com/example/foodapp/screens/detailFood/RowDetail.kt
 D app/src/main/java/com/example/foodapp/screens/detailFood/TitleNumberRow.kt
 D app/src/main/java/com/example/foodapp/ui/navigation/Screen.kt
 D app/src/main/java/com/example/foodapp/ui/theme/Color.kt
 D app/src/main/java/com/example/foodapp/ui/theme/Theme.kt
 D app/src/main/java/com/example/foodapp/ui/theme/Type.kt
 D app/src/main/java/com/example/foodapp/viewModel/MainViewModel.kt
 M app/src/main/res/values/strings.xml
 M build.gradle.kts
 M gradle.properties
 M gradle/libs.versions.toml
?? app/src/main/java/com/example/foodapp/FoodApplication.kt
?? app/src/main/java/com/example/foodapp/core/
?? app/src/main/java/com/example/foodapp/data/
?? app/src/main/java/com/example/foodapp/di/
?? app/src/main/java/com/example/foodapp/domain/model/
?? app/src/main/java/com/example/foodapp/domain/repository/
?? app/src/main/java/com/example/foodapp/feature/
?? app/src/test/java/com/example/foodapp/core/
?? app/src/test/java/com/example/foodapp/feature/
?? app/src/test/java/com/example/foodapp/testutil/
?? docs/android-build-foundation-report.md
?? docs/task-02-mvvm-hilt-integration-report.md
```

### `git diff --stat`

```text
 app/build.gradle.kts                               |  13 +-
 app/src/main/AndroidManifest.xml                   |   1 +
 .../com/example/foodapp/Helper/ManagmentCart.kt    |   2 +-
 .../java/com/example/foodapp/Helper/TinyDB.java    |   2 +-
 .../main/java/com/example/foodapp/MainActivity.kt  |  86 +----------
 .../com/example/foodapp/domain/CategoryModel.kt    |   7 -
 .../java/com/example/foodapp/domain/FoodModel.kt   |  20 ---
 .../example/foodapp/repository/MainRepository.kt   |  71 ---------
 .../foodapp/screens/ItemList/ItemListScreen.kt     |  90 -----------
 .../example/foodapp/screens/ItemList/ItemsCard.kt  | 164 ---------------------
 .../foodapp/screens/dashboard/CategoryItem.kt      | 101 -------------
 .../foodapp/screens/dashboard/FoodItemCardGrid.kt  | 135 -----------------
 .../foodapp/screens/dashboard/MainScreen.kt        |  98 ------------
 .../foodapp/screens/dashboard/MyBottomBar.kt       |  64 --------
 .../example/foodapp/screens/dashboard/TopBar.kt    |  84 -----------
 .../screens/detailFood/DescriptionSection.kt       |  41 ------
 .../foodapp/screens/detailFood/DetailScreen.kt     | 111 --------------
 .../foodapp/screens/detailFood/FooterSection.kt    |  83 -----------
 .../foodapp/screens/detailFood/HeaderSection.kt    |  88 -----------
 .../foodapp/screens/detailFood/RecommendedList.kt  |  63 --------
 .../foodapp/screens/detailFood/RowDetail.kt        |  60 --------
 .../foodapp/screens/detailFood/TitleNumberRow.kt   | 126 ----------------
 .../com/example/foodapp/ui/navigation/Screen.kt    |  14 --
 .../java/com/example/foodapp/ui/theme/Color.kt     |  11 --
 .../java/com/example/foodapp/ui/theme/Theme.kt     |  58 --------
 .../main/java/com/example/foodapp/ui/theme/Type.kt |  34 -----
 .../com/example/foodapp/viewModel/MainViewModel.kt |  46 ------
 app/src/main/res/values/strings.xml                |   7 +
 build.gradle.kts                                   |   2 +
 gradle.properties                                  |   2 +-
 gradle/libs.versions.toml                          |  14 ++
 31 files changed, 44 insertions(+), 1654 deletions(-)
```

### `git diff --check`

- `exit code 0` — **không có lỗi whitespace hay conflict marker** *(chỉ có cảnh báo chuẩn `LF will be replaced by CRLF` của Git trên Windows đối với 7 file tracked)*.

### Danh sách chi tiết các file untracked (40 file)

1. `app/src/main/java/com/example/foodapp/FoodApplication.kt`
2. `app/src/main/java/com/example/foodapp/core/navigation/AppNavHost.kt`
3. `app/src/main/java/com/example/foodapp/core/navigation/FoodSelectionViewModel.kt`
4. `app/src/main/java/com/example/foodapp/core/navigation/Screen.kt`
5. `app/src/main/java/com/example/foodapp/core/ui/UiState.kt`
6. `app/src/main/java/com/example/foodapp/core/ui/components/StateComponents.kt`
7. `app/src/main/java/com/example/foodapp/core/ui/theme/Color.kt`
8. `app/src/main/java/com/example/foodapp/core/ui/theme/Theme.kt`
9. `app/src/main/java/com/example/foodapp/core/ui/theme/Type.kt`
10. `app/src/main/java/com/example/foodapp/data/repository/FoodRepositoryImpl.kt`
11. `app/src/main/java/com/example/foodapp/di/FirebaseModule.kt`
12. `app/src/main/java/com/example/foodapp/di/RepositoryModule.kt`
13. `app/src/main/java/com/example/foodapp/domain/model/CategoryModel.kt`
14. `app/src/main/java/com/example/foodapp/domain/model/FoodModel.kt`
15. `app/src/main/java/com/example/foodapp/domain/repository/FoodRepository.kt`
16. `app/src/main/java/com/example/foodapp/feature/fooddetail/DescriptionSection.kt`
17. `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailScreen.kt`
18. `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt`
19. `app/src/main/java/com/example/foodapp/feature/fooddetail/FooterSection.kt`
20. `app/src/main/java/com/example/foodapp/feature/fooddetail/HeaderSection.kt`
21. `app/src/main/java/com/example/foodapp/feature/fooddetail/RecommendedList.kt`
22. `app/src/main/java/com/example/foodapp/feature/fooddetail/RowDetail.kt`
23. `app/src/main/java/com/example/foodapp/feature/fooddetail/TitleNumberRow.kt`
24. `app/src/main/java/com/example/foodapp/feature/home/CategorySection.kt`
25. `app/src/main/java/com/example/foodapp/feature/home/FoodItemCardGrid.kt`
26. `app/src/main/java/com/example/foodapp/feature/home/HomeScreen.kt`
27. `app/src/main/java/com/example/foodapp/feature/home/HomeViewModel.kt`
28. `app/src/main/java/com/example/foodapp/feature/home/MyBottomBar.kt`
29. `app/src/main/java/com/example/foodapp/feature/home/TopBar.kt`
30. `app/src/main/java/com/example/foodapp/feature/itemlist/ItemListScreen.kt`
31. `app/src/main/java/com/example/foodapp/feature/itemlist/ItemListViewModel.kt`
32. `app/src/main/java/com/example/foodapp/feature/itemlist/ItemsCard.kt`
33. `app/src/test/java/com/example/foodapp/core/navigation/FoodSelectionViewModelTest.kt`
34. `app/src/test/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModelTest.kt`
35. `app/src/test/java/com/example/foodapp/feature/home/HomeViewModelTest.kt`
36. `app/src/test/java/com/example/foodapp/feature/itemlist/ItemListViewModelTest.kt`
37. `app/src/test/java/com/example/foodapp/testutil/FakeFoodRepository.kt`
38. `app/src/test/java/com/example/foodapp/testutil/MainDispatcherRule.kt`
39. `docs/android-build-foundation-report.md` *(tạo từ Task 1, chỉnh P3-02 ở Task 2)*
40. `docs/task-02-mvvm-hilt-integration-report.md` *(báo cáo này)*

---

## 14. Đề xuất cho Task 3

Dựa trên Giai đoạn 1 (Tuần 1–2) của `docs/foodapp-development-plan.md`, các hạng mục kế tiếp nên triển khai ở Task 3 gồm:

1. **Chuẩn hóa dữ liệu thực đơn & Firebase Emulator:** Xuất backup JSON dữ liệu hiện tại, tạo `docs/seed/firebase-seed.json` tiếng Việt với `id`/`categoryId` kiểu `String`, `priceVnd: Long`, cờ `isActive`/`isAvailable`/`isFeatured`, `StoreSettings`, và kiểm thử nhập liệu trên Firebase Emulator (`TC28`).
2. **Luồng thực đơn realtime dùng chung (`data/remote` + `FoodRepositoryImpl`):** Tách Firebase DTO/Mapper vào `data/remote/`, thay các lượt đọc một lần bằng một `addValueEventListener` dùng chung cho `Category`, `Foods`, `StoreSettings`, `PublicStats/BestSelling` kết hợp lọc/sắp xếp cục bộ bằng Kotlin `Flow` (`combine`).
3. **Điều hướng Detail bằng `foodId` & bỏ `FoodSelectionViewModel`:** Đổi `Screen.Detail` sang `detail/{foodId}`, tải món theo `foodId` trong `FoodDetailViewModel` (qua `SavedStateHandle`) để khôi phục trọn vẹn sau process death (`TC18`) và tách `numberInCart` khỏi `FoodModel`.
4. **Thống nhất Material 3, Tiếng Việt và định dạng tiền VNĐ:** Migrate phần còn lại của 3 màn hình sang Material 3 (dọn nốt 18 lint warnings `UsingMaterialAndMaterial3Libraries`), bổ sung DataStore, chuyển toàn bộ chuỗi giao diện sang tiếng Việt và chuẩn hóa định dạng giá `35.000 ₫` (sửa lỗi cắt thập phân ở `FooterSection`).
