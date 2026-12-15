# Báo cáo Bàn Giao Task 4.0 — Sửa 4 Phát Hiện Sau Review 3.2.4, Hoàn Thiện TC28 và Xây Nền Tảng Room Cart

- **Dự án:** `UILoveFoodApp` (`C:\BACKUP\IdeaProjects\UILoveFoodApp`)
- **Git HEAD:** `0fc547ff8dbd4750ad060224cbd7d36773a8521c` (không commit/push/reset/clean/stash)
- **Phạm vi:** Phần A (`A1 · P2-01`, `A2 · P3-01`, `A3 · P3-02`, `A4 · P3-03` + hoàn thiện `TC28` trên 2 AVD) và Phần B (nền tảng `Room Cart` tầng dữ liệu/domain/DI). **Chưa** thực hiện Task 4.1 (chưa nối Room vào UI Detail/Home, chưa tạo màn Giỏ hàng/badge/Checkout/Auth, không dual-write, không sửa/xóa `TinyDB`/`ManagmentCart`).
- **Tài liệu đối chiếu kèm theo:**
  - Bảng SHA-256 trước/sau 29 file riêng Task 4.0: [task-04-0-sha256-audit.md](asset-review/task-04-0/task-04-0-sha256-audit.md)
  - Diff riêng Task 4.0 cho 8 file đã tồn tại trước Task 4.0: [task-04-0-changes.diff](asset-review/task-04-0/task-04-0-changes.diff)
  - Thư mục 20 ảnh chụp đã mở xem trực quan: `docs/asset-review/task-04-0/`

---

## 1. Bảng Tổng Hợp Trạng Thái (PASS / PARTIAL / FAIL / BLOCKED / NOT RUN)

| Hạng mục | Trạng thái | Nguyên nhân / Yêu cầu chính | File, hàm, dòng sau format | Test & bằng chứng xác minh |
|---|---|---|---|---|
| **A1 · P2-01** (Windows thiếu/rỗng `CommandLine` & POSIX DB đổi `ppid` sang `1`) | **PASS** *(Windows thật & POSIX mô phỏng)*; **PARTIAL** *(PID reuse OS thật bị cấm tạo)*; **NOT RUN** *(Linux/macOS kernel thật)* | (1) Windows CIM script ép `$null` → `""` và parser chấp nhận `""` khiến cùng PID/tên/creationDate bị phân loại nhầm thành `reused_foreign` thay vì `unknown`, làm `isStopped()=true` và xóa `tmpDir`. (2) POSIX so sánh nguyên chuỗi `rawLine` (gồm `ppid`), nên khi owner thoát và DB bị reparent `ppid 55789 → 1`, DB bị coi nhầm `reused_foreign` rồi bỏ lại đang chạy trong khi xóa `tmpDir`. | `scripts/firebase/harness-lifecycle.mjs`: `parseWindowsProcessIdentityOutput` (L151), `parsePosixProcessIdentityOutput` (L222), `queryProcessIdentity` (L269), `hasRequiredIdentityFields` (L418), `isProcessIdentityMatch` (L438), `verifyOwnedProcessState` (L456), `isProcessDescendantOf` (L69), `cleanupAttempt` (L1285). | `scripts/firebase/tests/harness-isolation.test.mjs`: `Task 4.0 A1 (P2-01) [win32]` (L2489), `Task 4.0 A1 (P2-01) [linux simulated]` (L2716); tái hiện lỗi trước sửa (`reused_foreign`) → sau sửa (`unknown missing_identity_fields` trên Win; `alive_owned` + dừng + hậu kiểm trên POSIX). |
| **A2 · P3-01** (Giới hạn tổng thời gian cleanup bằng một deadline duy nhất) | **PASS** *(Windows thật + mock clock/spy)*; **NOT RUN** *(Linux/macOS kernel thật)* | `taskkill` gọi `spawnSync` không có `timeout`, và `cleanupDeadline` chỉ được tạo sau bước kill (bước 3). Cleanup có `cleanupTimeoutMs=100` từng chạy 263 ms vẫn báo thành công. | `scripts/firebase/harness-lifecycle.mjs`: `sanitizePositiveTimeoutMs` (L57), `queryProcessIdentity` (L269), `killProcessTree` (L571), `cleanupAttempt` (L1285). | `harness-isolation.test.mjs`: `Task 4.0 A2 (P3-01)` (L2958) xác minh ngân sách truyền xuống OS giảm dần `[100, 85, 55, 40]`, không truyền `0`, fail cả khi `status=0` quá hạn, giữ `tmpDir`, retry được cấp deadline mới; thực nghiệm Windows `spawnSync` (`timeout=300`, `killSignal="SIGKILL"`) thực sự ngắt lệnh treo ở `314–317ms` (`ETIMEDOUT`). |
| **A3 · P3-02** (2 test mock 3.2.4 + test mới chạy đúng trên Windows & POSIX mô phỏng) | **PASS** *(Windows thật & POSIX mô phỏng)*; **NOT RUN** *(Linux/macOS kernel thật)* | `withDefaultAdapterOsSimulation` trước đây trả JSON CIM + `NOT_FOUND` cho lệnh POSIX `ps` và bỏ qua `ps -o ppid=`, làm 2 test 3.2.4 fail `0/2` khi mô phỏng `linux`. | `scripts/firebase/tests/harness-isolation.test.mjs`: `withDefaultAdapterOsSimulation` (L1690), `Task 3.2.4 P2-01 [win32]` (L2289), `[linux simulated]` (L2293), `Task 3.2.4 P3-02 [win32]` (L2297), `[linux simulated]` (L2485), `Task 4.0 A3 (P3-02)` (L3224). | Toàn bộ `24/24` test trong `harness-isolation.test.mjs` PASS (gồm 2 test vòng đời Emulator thật trên Windows `P2-01-04` & `P3-01-02`, tách biệt mock); `Task 4.0 A3` xác minh chặn lệnh ngoài giao thức nền tảng và khôi phục `process.platform` trong `finally`. |
| **A4 · P3-03** (Loại bỏ race kiểm tra giá lẻ qua Firebase Android SDK khi chạy song song 2 AVD) | **PASS** | `ValueEventListener` của `/Foods` giữ bản đệm `89000L` trong `SyncTree` nội bộ của SDK; sau REST `PUT 81234.75`, `readSingleSnapshot` nhận ngay callback cục bộ `89000L` trước khi delta WebSocket từ Emulator kịp về dưới tải song song. | `app/src/androidTest/java/com/example/foodapp/data/SnapshotAwaitHelper.kt`: `awaitMatchingValue` (L28), `awaitMatchingSnapshot` (L90), `readSingleSnapshot` (L115); `FirebaseSdkEmulatorIntegrationTest.kt` (L210, L284). | `SnapshotAwaitHelperTest.kt` (`4/4` PASS trên cả 2 AVD); chạy song song riêng test giá lẻ **3/3 lượt** trên cả `Pixel_7a` & `Pixel_8_Pro` (namespace ngẫu nhiên mỗi lượt); chạy song song trọn bộ `:app:connectedDebugAndroidTest` đạt `29/29` × 2 AVD (`58/58` PASS). |
| **TC28** (Hiển thị ảnh tiếng Việt, ký tự đặc biệt/khoảng trắng, tải mới HTTPS qua Coil, fallback lỗi & phục hồi seed) | **PASS** *(cả 2 AVD)* | Seed chuẩn không có URL HTTPS. Cần chứng minh tải mới HTTPS thực tế qua Coil trên UI của từng AVD (không dùng cache, giữ nguyên kiểm tra TLS/hostname của Android), ảnh lỗi fallback, phục hồi HTTPS mới và khôi phục seed. | `app/src/main/java/com/example/foodapp/core/ui/components/FoodAsyncImage.kt` (`FoodAsyncImage` L20, `sanitizeUriForDebugLog` L63 — log `onSuccess`/`onError` chỉ chạy khi `BuildConfig.DEBUG`, bị loại hoàn toàn ở release). | Logcat `FoodAsyncImage: onSuccess dataSource=NETWORK size=600x400`, `onError error=UnknownHostException`, 12 ảnh chụp `01..06` × 2 AVD đã mở xem trực quan; khôi phục seed `SEED_DEEP_EQUAL={"equal":true}`. |
| **Room Cart Foundation (B1/B2/B3)** | **PASS** *(tầng dữ liệu/domain/DI)* | Xây dựng `AppDatabase` v1 + schema JSON v1, `CartEntity`, `GuestCartMergeEntity`, `CartDao`, `CartEntityMapper`, `CartRepository`/`CartRepositoryImpl`, `CartOwner`, `CartRules`, `CartOperationResult`, `CartTotal`, `CalculateCartTotalUseCase`, Hilt `DatabaseModule` + `RepositoryModule`. | 16 file mới + 4 file chỉnh sửa trong `app/src/main`, `app/src/debug`, `app/schemas`, `gradle/libs.versions.toml`, `app/build.gradle.kts` (bảng chi tiết ở Mục 2 & Mục 5). | `73/73` JVM unit tests PASS (+16 test Room/Cart mới); `RoomCartInstrumentedTest` `7/7` PASS trên cả `Pixel_7a` & `Pixel_8_Pro` với SQLite thật; KSP sinh đầy đủ `AppDatabase_Impl.kt`, `CartDao_Impl.kt`, Hilt factories và `1.json`. |
| **TC03 & TC04** (Cộng dồn cùng món/ghi chú; tách dòng khác ghi chú; tổng VNĐ chính xác) | **PASS** *(tầng dữ liệu Room)* | Xác minh `2 × 89.000 + 1 × 119.000 = 297.000 ₫`, chuẩn hóa ghi chú, tách dòng & cộng dồn chính xác. | `CartRepositoryImpl.kt` (`addItem` L74), `CalculateCartTotalUseCase.kt` (L16), `CartRules.kt` (L7). | `CartRulesAndOwnerTest` (7), `CalculateCartTotalUseCaseTest` (5), `RoomCartInstrumentedTest#tc03AndTc04_...` (L127) PASS trên cả 2 AVD. |
| **TC05** (Persistence giỏ hàng qua đóng/mở lại DB file thật) | **PASS** *(tầng dữ liệu Room)* | Dùng DB file SQLite vật lý riêng (`room_cart_persistence_test_*.db`), đóng toàn bộ kết nối, khởi tạo lại DB/repository và đối chiếu đủ dòng, giá, ghi chú, số lượng và receipt gộp. | `AppDatabase.kt`, `CartDao.kt`, `CartRepositoryImpl.kt`. | `RoomCartInstrumentedTest#tc05_fileBackedRoomDatabase_persistsCartAndMergeReceiptAcrossFullCloseAndReopen` (L569) PASS trên cả 2 AVD. |
| **TC17 & TC27** (Gộp guest → tài khoản một lần & cô lập chủ / Room mới trống không nhập `TinyDB`) | **PASS** *(tầng dữ liệu Room)*; **NOT RUN** *(E2E màn đăng nhập & UI Room — thuộc Task 4.1 / Auth)* | Kiểm chứng cô lập `"guest"` vs `"user:$uid"`, DB Room khởi tạo trống kể cả khi có dữ liệu `TinyDB`, gộp nguyên tử 1 lần, retry cùng phiên (`AlreadyMerged`), mở lại DB không cộng lần 2, chống `SessionConflict`, gộp đồng thời và rollback khi vượt 99 hoặc lỗi SQLite. | `CartOwner.kt` (L13), `GuestCartMergeEntity.kt` (L8), `CartRepositoryImpl.kt` (`mergeGuestCartToAccount` L292). | `RoomCartInstrumentedTest#tc17AndTc27_...` (L369) & `#hiltProvision_schemaV1Asset_mainThreadProtection_andTinyDbBoundaryIsolation` (L651) PASS trên cả 2 AVD. UI vẫn giữ `TinyDB` đúng giới hạn Task 4.0. |
| **Hồi quy Mục 5** (Lỗi kép, nền 8s/12s, reconnect không đổi, giá lẻ/đổi giá/ẩn món/lỗi StoreSettings, `TC18`) | **PASS** *(cả 2 AVD)* | Xác minh toàn bộ luồng realtime Firebase SDK & UI hiện có không bị phá vỡ; `TC18` đổi PID và khôi phục màn/số lượng/back stack; ca reconnect giữ nguyên PID. | Giữ nguyên `FoodDetailRoute`/`ManagmentCart`/`TinyDB` và các cơ chế Task 3.2.x. | Kịch bản live dual-AVD PASS trên cả `Pixel_7a` (API 35) và `Pixel_8_Pro` (API 36), 8 ảnh chụp `07..10` × 2 AVD đã mở xem, `FATAL=0`, `ClassMapper=0`, `prodUrl=0`, `timeout=0`. |

---

## 2. Phạm Vi Thay Đổi, Hash/Diff, Dependency, CodeGraph, Android CLI & Android Skills

### 2.1. Git Baseline & File Thay Đổi Riêng Task 4.0

- **Git HEAD:** `0fc547ff8dbd4750ad060224cbd7d36773a8521c` (working tree vốn chứa thay đổi chưa commit từ các Task 1 → 3.2.4 và không bị sửa/reset/xóa).
- **Tổng phạm vi riêng Task 4.0 (code, test, schema, cấu hình):** **29 file** (**8 file chỉnh sửa** + **21 file tạo mới**; 0 file `.java` bị sửa).
- **File đối chiếu dành riêng cho reviewer:**
  - Bảng đầy đủ SHA-256 trước/sau 29 file: [task-04-0-sha256-audit.md](asset-review/task-04-0/task-04-0-sha256-audit.md) (đã kiểm chứng lại `TOTAL_CHECKED=29 MISMATCHES=0`).
  - Unified diff riêng Task 4.0 (so bản snapshot ngay trước Task 4.0 với bản sau format của 8 file đã tồn tại): [task-04-0-changes.diff](asset-review/task-04-0/task-04-0-changes.diff).

| Nhóm | Trạng thái Task 4.0 | Git | Đường dẫn | Tóm tắt thay đổi |
|---|---|---|---|---|
| Build / Catalog | MODIFIED | `M` | `gradle/libs.versions.toml` | Thêm alias `androidx-room-testing` (dùng lại `room = "2.8.5"`). |
| Build / Catalog | MODIFIED | `M` | `app/build.gradle.kts` | Cấu hình KSP `room.schemaLocation`, `room.incremental`, `room.generateKotlin`; thêm `androidTest` assets dir `$projectDir/schemas` (dùng API không deprecated `assets.directories.add`); thêm `androidTestImplementation(libs.androidx.room.testing)` & `libs.kotlinx.coroutines.test`. |
| Room Schema | ADDED | `??` | `app/schemas/com.example.foodapp.data.local.AppDatabase/1.json` | Schema JSON v1 nguyên bản do Room 2.8.5 KSP sinh (`identityHash = fb995fd12955156d4ea7c8ddbb1a7b48`), **không format lại**. |
| Phần A (Harness) | MODIFIED | `??` | `scripts/firebase/harness-lifecycle.mjs` | Sửa `A1`, `A2`: không ép `$null` → `""` trên Windows; kiểm tra `hasRequiredIdentityFields`; bỏ `rawLine` trong POSIX `isProcessIdentityMatch`; giữ `isProcessDescendantOf` cho startup/pre-write; một `cleanupDeadline` duy nhất với ngân sách giảm dần + `killSignal: "SIGKILL"`. |
| Phần A (Harness) | MODIFIED | `??` | `scripts/firebase/tests/harness-isolation.test.mjs` | Sửa `A3` (`withDefaultAdapterOsSimulation` chuẩn giao thức `win32` & `linux` simulated + chặn lệnh ngoài ý muốn + khôi phục `process.platform` trong `finally`) và thêm test `A1 [win32]`, `A1 [linux simulated]`, `A2`, `A3`, cộng 2 test `3.2.4 [linux simulated]`. |
| Phần A (`A4`) | ADDED | `??` | `app/src/androidTest/java/com/example/foodapp/data/SnapshotAwaitHelper.kt` | Thêm `awaitMatchingValue` (tách thuần để unit-test) và `awaitMatchingSnapshot` (chờ giá trị đúng điều kiện, tránh resume hai lần, gỡ đúng listener ở mọi nhánh), giữ nguyên `readSingleSnapshot`. |
| Phần A (`A4`) | ADDED | `??` | `app/src/androidTest/java/com/example/foodapp/data/SnapshotAwaitHelperTest.kt` | 4 test xác định: stale→new, timeout không bao giờ khớp, `onCancelled` sau stale value, và external coroutine cancellation. |
| Phần A (`A4`) | MODIFIED | `??` | `app/src/androidTest/java/com/example/foodapp/data/FirebaseSdkEmulatorIntegrationTest.kt` | Dùng `awaitMatchingSnapshot` kiểm tra đúng `raw is Double && raw == 81234.75` trong test `p201_realFirebaseSdk_rejectsFractionalFoodPrice...`. |
| Phần A (`TC28`) | MODIFIED | `??` | `app/src/main/java/com/example/foodapp/core/ui/components/FoodAsyncImage.kt` | Bổ sung log debug (`if (BuildConfig.DEBUG)`) cho Coil `onSuccess` (`dataSource`, `size`) và `onError` (`error`), có `sanitizeUriForDebugLog` loại query/fragment/userInfo; bị loại bỏ khỏi bản release. |
| Phần B (Domain) | ADDED | `??` | `app/src/main/java/com/example/foodapp/domain/model/CartOwner.kt` | `CartOwner.Guest` (`"guest"`) và `CartOwner.Account(uid)` (`"user:$uid"`), bảo đảm đơn ánh không va chạm. |
| Phần B (Domain) | ADDED | `??` | `app/src/main/java/com/example/foodapp/domain/model/CartRules.kt` | Quy tắc ghi chú, giới hạn `1..99`, kiểm tra `Food.canBeOrdered`, toán học số nguyên VNĐ chống tràn số. |
| Phần B (Domain) | MODIFIED | `??` | `app/src/main/java/com/example/foodapp/domain/model/CartItem.kt` | Dùng `@JvmOverloads` giữ nguyên constructor 5 tham số cho `TinyDB.java`; bổ sung `note`, `id`, `owner`, `createdAt`, `updatedAt` và `lineTotalVnd` chống tràn qua `CartRules.multiplyExactLineTotalVnd`. |
| Phần B (Domain) | ADDED | `??` | `app/src/main/java/com/example/foodapp/domain/model/CartOperationResult.kt` | `CartOperationResult<T>`, `CartMergeResult`, `CartFoodInvalidReason`. |
| Phần B (Domain) | ADDED | `??` | `app/src/main/java/com/example/foodapp/domain/model/CartTotal.kt` | `CartTotalSummary`, `CartTotalResult`, enum lỗi invalid/overflow. |
| Phần B (Domain) | ADDED | `??` | `app/src/main/java/com/example/foodapp/domain/repository/CartRepository.kt` | Hợp đồng `CartRepository` độc lập hoàn toàn với Android/Room/Firebase Auth. |
| Phần B (Domain) | ADDED | `??` | `app/src/main/java/com/example/foodapp/domain/usecase/CalculateCartTotalUseCase.kt` | Use case tính `lineCount`, `totalQuantity`, `subtotalVnd` bằng số nguyên chống tràn. |
| Phần B (Data) | ADDED | `??` | `app/src/main/java/com/example/foodapp/data/local/entity/CartEntity.kt` | Bảng `cart_items` + unique index `(owner_key, food_id, normalized_note)` + index thứ tự `(owner_key, created_at, id)`. |
| Phần B (Data) | ADDED | `??` | `app/src/main/java/com/example/foodapp/data/local/entity/GuestCartMergeEntity.kt` | Bảng `guest_cart_merges` lưu receipt gộp theo `guest_session_id`. |
| Phần B (Data) | ADDED | `??` | `app/src/main/java/com/example/foodapp/data/local/dao/CartDao.kt` | DAO truy vấn theo `owner_key`, CRUD, và quản lý `guest_cart_merges`. |
| Phần B (Data) | ADDED | `??` | `app/src/main/java/com/example/foodapp/data/local/AppDatabase.kt` | `AppDatabase` version 1, `exportSchema = true`, `DATABASE_NAME = "foodapp.db"`. |
| Phần B (Data) | ADDED | `??` | `app/src/main/java/com/example/foodapp/data/mapper/CartEntityMapper.kt` | Mapper 2 chiều `CartEntity ↔ CartItem`. |
| Phần B (Data) | ADDED | `??` | `app/src/main/java/com/example/foodapp/data/repository/CartRepositoryImpl.kt` | Triển khai `CartRepository` dùng `database.withTransaction`, bảo toàn `CancellationException`, hỗ trợ gộp ghi chú trùng và gộp guest 1 lần nguyên tử. |
| Phần B (DI) | ADDED | `??` | `app/src/main/java/com/example/foodapp/di/DatabaseModule.kt` | Hilt `@Singleton` `AppDatabase` (dùng `@ApplicationContext`, không destructive migration, không `allowMainThreadQueries`) và `CartDao`. |
| Phần B (DI) | MODIFIED | `??` | `app/src/main/java/com/example/foodapp/di/RepositoryModule.kt` | Bind `@Binds @Singleton CartRepositoryImpl → CartRepository`. |
| Phần B (Debug DI) | ADDED | `??` | `app/src/debug/java/com/example/foodapp/di/CartFoundationDebugEntryPoint.kt` | `@EntryPoint` chỉ tồn tại trong `debug` để instrumented test xác minh thực tế graph Hilt `SingletonComponent` (không đưa vào release). |
| Phần B (Tests) | ADDED | `??` | `app/src/test/java/com/example/foodapp/domain/model/CartRulesAndOwnerTest.kt` | 7 JVM tests cho `CartOwner`, `CartRules`, `CartItem.lineTotalVnd`, `CartEntityMapper`. |
| Phần B (Tests) | ADDED | `??` | `app/src/test/java/com/example/foodapp/domain/usecase/CalculateCartTotalUseCaseTest.kt` | 5 JVM tests cho `CalculateCartTotalUseCase` (gồm `2 × 89.000 + 1 × 119.000 = 297.000 ₫` và tràn số). |
| Phần B (Tests) | ADDED | `??` | `app/src/test/java/com/example/foodapp/data/repository/CartRepositoryImplTest.kt` | 4 JVM tests cho validation đầu vào, `StorageError` và bảo toàn `CancellationException`. |
| Phần B (Tests) | ADDED | `??` | `app/src/androidTest/java/com/example/foodapp/data/local/RoomCartInstrumentedTest.kt` | 7 instrumented tests dùng SQLite thật (in-memory + file DB đóng/mở lại + Hilt + schema v1 + ranh giới `TinyDB`). |

**Thay đổi dependency:** Chỉ thêm đúng 2 dependency phục vụ `androidTest` từ các phiên bản sẵn có trong catalog (không nâng cấp phiên bản thư viện nào):
- `androidx-room-testing = { group = "androidx.room", name = "room-testing", version.ref = "room" }` (`2.8.5`)
- `androidTestImplementation(libs.kotlinx.coroutines.test)` (`1.10.2`, alias đã có sẵn)

### 2.2. Kết Quả CodeGraph (Trước & Sau Sửa)

- **Công cụ:** `codegraph 1.6.7`, luôn truyền đường dẫn tuyệt đối `C:/BACKUP/IdeaProjects/UILoveFoodApp` theo `AGENTS.md`.
- **Trước khi sửa:** Chạy `codegraph status` và `codegraph explore -p "C:/BACKUP/IdeaProjects/UILoveFoodApp"` trên các cụm symbol:
  - `queryProcessIdentity`, `isProcessIdentityMatch`, `verifyOwnedProcessState`, `cleanupAttempt`, `withDefaultAdapterOsSimulation` → xác định rõ caller và đường gọi vào `handle.stop()`.
  - `readSingleSnapshot`, `p201_realFirebaseSdk_rejectsFractionalFoodPriceAndStoreSettingsFeeBlocksCartAndRecovers` → xác định các vị trí gọi `readSingleSnapshot` để không phá vỡ ngữ nghĩa mặc định.
  - `CartItem`, `Food`, `ManagmentCart`, `TinyDB`, `FoodDetailRoute`, `FoodDetailViewModel`, `verifyOrderableFoodForCart`, `RepositoryModule` → phát hiện `TinyDB.java` gọi constructor 5 tham số của `CartItem` từ Java, dẫn tới quyết định giữ `@JvmOverloads` để bảo toàn 100% tương thích mà không cần đụng file Java.
- **Sau khi sửa:**
  - `codegraph sync "C:/BACKUP/IdeaProjects/UILoveFoodApp"` (`exit=0`)
  - `codegraph cycles "C:/BACKUP/IdeaProjects/UILoveFoodApp"` → `[OK] No circular imports found` (`exit=0`)
  - `codegraph callers`: `CartRepository` có 3 tham chiếu (`RepositoryModule`, `CartFoundationDebugEntryPoint`, `CartRepositoryImplTest`/`RoomCartInstrumentedTest`, 0 caller UI nên ranh giới Task 4.0 được giữ sạch); `verifyOwnedProcessState` có 4 caller trong `harness-lifecycle.mjs`; `awaitMatchingSnapshot` có 2 caller trong `FirebaseSdkEmulatorIntegrationTest.kt` & `SnapshotAwaitHelper.kt`.

### 2.3. Android CLI và Android Skills Đã Thực Sự Sử Dụng

- **Android CLI:** `C:\Users\hai.tran3\AppData\AndroidCLI\android.exe` — phiên bản `1.1.17123800` (launcher `1.0.16625370`), Android SDK `C:\Users\hai.tran3\AppData\Local\Android\Sdk`.
  - Lệnh môi trường & tìm kiếm: `android info`, `android skills list`, `android skills find testing` (`appfunctions`, `testing-setup`), `android skills find firebase` (`No skills found matching 'firebase'`), `android skills find room` (`ios-to-android`, `ink-app-builder` — không có skill Room Android thuần nên tra trực tiếp Android Knowledge Base qua `android docs`), `android sdk list`, `android emulator list` (`Pixel_7a`, `Pixel_8_Pro`) — tất cả `exit=0`.
  - Lệnh tài liệu chính thức: `android docs search "Room KSP schema export inMemoryDatabaseBuilder"`, `android docs search "Room test database schemaLocation ksp"`, `android docs fetch kb://android/training/data-storage/room/v2/index`, `android docs fetch kb://android/training/data-storage/room/testing-db`, `android docs fetch kb://android/training/data-storage/room/migrating-db-versions` (`exit=0`).
  - Lệnh thiết bị, UI & kiểm tra APK: `android emulator start --cold --headless Pixel_7a` / `Pixel_8_Pro`, `android emulator stop`, `android layout --device=<serial> --flat --full`, `android screen capture --device=<serial> --output=<path>` (chụp đủ 20 ảnh), và `android analyze --analysis=basic,optimization` trên cả `app-debug.apk` và `app-release-unsigned.apk` (`exit=0`).
- **Android Skills đã đọc `SKILL.md` và áp dụng thực tế:**
  1. `android-cli` (`C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md`): Áp dụng đúng vòng đời AVD headless, dùng `android layout --flat --full` để xác minh cây UI & tọa độ bấm chính xác, dùng `android screen capture` kèm mở xem trực quan toàn bộ 20 ảnh trước khi báo cáo, dùng `android docs` kiểm chứng Room KSP `schemaLocation`, dùng `android analyze` kiểm tra APK debug/release.
  2. `testing-setup` (`C:\Users\hai.tran3\.gemini\config\skills\testing-setup\SKILL.md`): Áp dụng cấu trúc kiểm thử phân tầng — Step 5 (JVM unit test nhanh cho quy tắc thuần `CartRules`, `CartOwner`, `CalculateCartTotalUseCase`, `CartRepositoryImpl` kết hợp `kotlinx-coroutines-test`) và Step 7 (instrumented test chạy trên SQLite thật qua `Room.inMemoryDatabaseBuilder` & `Room.databaseBuilder` file vật lý trên cả 2 AVD, không chỉ mock DAO).

---

## 3. Ma Trận Mô Phỏng Cleanup (`A1`, `A2`, `A3`) và Kết Quả Giá Lẻ Song Song (`A4`)

### 3.1. Ma Trận Kiểm Chứng Cleanup Harness (Phân Biệt Windows Thật, POSIX Mô Phỏng & Linux/macOS Thật)

> **Lưu ý trung thực về nền tảng:** Máy thực thi là Windows (`win32`). Toàn bộ kịch bản POSIX (`linux`) được kiểm chứng bằng bộ mô phỏng giao thức `ps` + `SIGTERM`/`ESRCH`/`EACCES` theo chuẩn POSIX trong `withDefaultAdapterOsSimulation` (với `taskkill`/`process.kill`/OS thật bị chặn trước khi import module trong test giả). **Linux/macOS kernel thật là `NOT RUN`**. Không tạo PID reuse OS thật; mọi kịch bản PID reuse được kiểm chứng qua mock adapter với bộ đếm lệnh dừng PID thay thế.

| Kịch bản | Môi trường | Trình tự `check → kill → hậu kiểm` | Số lệnh dừng PID thay thế | PPID / Identity | Ngân sách timeout | Metadata (đã loại bí mật) | Trạng thái `tmpDir` & `isStopped()` | Retry & kết quả |
|---|---|---|---|---|---|---|---|---|
| **A1-Win-1** (Baseline CIM `CommandLine = null / ""`) | Windows (mock adapter mặc định) | Startup lấy baseline → parser trả `unknown (missing_identity_fields)` → từ chối startup với `HARNESS_OWNERSHIP_ERROR` | `0` | `commandLine=""` không bị ép thành chuỗi hợp lệ | Trong hạn | Không lộ token/path nhạy cảm | Giữ nguyên `tmpDir` để chẩn đoán (test tự dọn `tmpDir` giả trong `finally` sau assert) | **PASS** (trước sửa từng nhận `commandLine=""`) |
| **A1-Win-2** (Sau dừng owner, DB mất `CommandLine`) | Windows (mock adapter mặc định) | `check(owner=alive)` → `kill(owner)` → `post(owner=exited)` → `check(db: CommandLine="")` → `unknown (missing_identity_fields)` → dừng sớm, **không kill mù** | `0` | Không đánh nhầm `reused_foreign`, giữ baseline gốc | Trong hạn | Báo `phase`, `role=database`, `pid`, `port`, `reason=missing_identity_fields` | Giữ `tmpDir`, `isStopped() == false` | Retry khi truy vấn hồi phục → `check(db=alive_owned)` → `kill(db)` → `post(db=exited)` → xóa `tmpDir`, `isStopped() == true` (**PASS**) |
| **A1-Posix-1** (Owner `55789` thoát, DB `52525` bị reparent `ppid 55789 → 1`) | POSIX (`linux` mô phỏng) | `check(owner=alive)` → `kill(owner, SIGTERM)` → `post(owner=exited)` → `check(db: ppid=1, pid/lstart/args giữ nguyên)` → `alive_owned` → `kill(db, SIGTERM)` → `post(db=exited)` | `0` | `ppid` đổi `55789 → 1` **không** phá vỡ match cleanup; startup & pre-write vẫn kiểm tra `isProcessDescendantOf` qua `ps -o ppid=` | Trong hạn | Không lộ bí mật | DB được dừng sạch, `tmpDir` bị xóa, `isStopped() == true` | **PASS** (trước sửa nhận `stopped=true` sớm, xóa `tmpDir` khi DB vẫn chạy) |
| **A1-Posix-2** (DB thực sự bị đổi chủ sang PID thay thế) | POSIX (`linux` mô phỏng) | `check(owner=alive)` → `kill(owner)` → `post(owner=exited)` → `check(db: lstart/args khác)` → `reused_foreign` → **bỏ qua kill** | **`0`** | Không khớp `(lstart, commandLine)` | Trong hạn | Không lộ bí mật | `tmpDir` được dọn khi đã xác nhận không còn tiến trình sở hữu | **PASS** |
| **A2-Budget** (`cleanupTimeoutMs=100`, kill chậm 250ms, hoặc `status=0` quá muộn) | Windows (mock clock + spy `spawnSync`) | Tạo **1** `cleanupDeadline` trước truy vấn đầu → `precheck(100)` → `kill(85)` → `non-zero probe(55)` → `post-verify(40)` → quá hạn dừng ngay, không cấp thêm bước | `0` | Giữ nguyên baseline gốc | Giảm dần `[100, 85, 55, 40]`; không bao giờ truyền `0`; quá hạn khi kill trả `status=0` ở `250ms` vẫn fail timeout | Báo `pid`, `role`, `port`, `phase`, `elapsedMs`, `cleanupTimeoutMs` | Giữ `tmpDir`, `isStopped() == false`, CLI exit khác `0` | Retry riêng được cấp deadline mới → hoàn tất `isStopped() == true`, xóa `tmpDir` (**PASS**) |
| **A2-Real-Win-Timeout** (Xác minh năng lực ngắt lệnh treo trên Windows) | **Windows thật** | `spawnSync("powershell", ["Start-Sleep -Seconds 10"], { timeout: 300, killSignal: "SIGKILL" })` | N/A | N/A | `300ms` | N/A | Process con bị ngắt thật ở `314–317ms` (`ETIMEDOUT`/`SIGKILL`) | **PASS** (chứng minh OS thật; không khẳng định từ mock đồng bộ) |
| **A3-Guard** (2 test 3.2.4 + test A3 trên cả 2 platform) | Windows & POSIX (`linux` mô phỏng) | Chạy đầy đủ `Task 3.2.4 P2-01` & `P3-02` trên `[win32]` và `[linux simulated]`, cộng `Task 4.0 A3` chặn lệnh lệch nền tảng (`taskkill` trên `linux`, `ps` trên `win32`) | **`0`** | Đầy đủ `ps -o ppid=`, `ps -o pid=,ppid=,lstart=,args=`, CIM, `taskkill`, `SIGTERM` | Trong hạn | Sanitized | `process.platform` luôn khôi phục trong `finally` | **PASS** (2 test 3.2.4 trên `linux simulated` từ `0/2` → `2/2`) |
| **Vòng đời Emulator thật** (`P2-01-04`, `P3-01-02`, `verify-review-findings.mjs`) | **Windows thật** (Java + Firebase RTDB Emulator) | Khởi động Emulator sở hữu riêng → kiểm tra thành công & kiểm tra khi assertion sau startup thất bại → `handle.stop()` dọn sạch | `0` | Xác minh PID/port/ancestry thật | Trong hạn | Sanitized | PID thoát, port giải phóng, `tmpDir` xóa sạch, instance khác không bị ảnh hưởng | **PASS** (`verify-review-findings.mjs` `8/8`, `dbPid=21424` thoát sạch) |
| **Linux / macOS kernel thật** | Linux / macOS thật | Chưa có máy chủ Linux/macOS để chạy trực tiếp | — | — | — | — | — | **NOT RUN** |

### 3.2. Kết Quả Test Giá Lẻ Song Song Qua Firebase Android SDK (`A4 · P3-03`)

- **Cơ chế sửa:** Trong `SnapshotAwaitHelper.kt` (`awaitMatchingValue` L28, `awaitMatchingSnapshot` L90), dùng `ValueEventListener` chờ điều kiện `raw is Double && raw == 81234.75` với `withTimeout` hữu hạn, `AtomicBoolean` bảo đảm chỉ resume đúng 1 lần, và `AtomicReference` + `try/finally` + `invokeOnCancellation` bảo đảm gỡ chính xác listener ở cả 4 nhánh (khớp điều kiện, `onCancelled`, timeout, hủy coroutine).
- **Test xác định cho helper (`SnapshotAwaitHelperTest.kt`):** `4/4` PASS trên cả `Pixel_7a` (`0.146s`) và `Pixel_8_Pro` (`0.150s`), phủ đủ 4 nhánh: stale `89000L` → mới `Double(81234.75)`, không bao giờ khớp (timeout), `onCancelled` sau stale value, và hủy coroutine từ bên ngoài.
- **3 lượt chạy song song riêng test đích** (`p201_realFirebaseSdk_rejectsFractionalFoodPriceAndStoreSettingsFeeBlocksCartAndRecovers`, mỗi lượt dùng namespace ngẫu nhiên cô lập, giữ nguyên toàn bộ assertion từ chối món giá lẻ, giỏ không đổi, từ chối phí ship lẻ và khôi phục giá hợp lệ trên cùng luồng):

| Lượt song song | `Pixel_7a` (API 35, `emulator-5554`) | `Pixel_8_Pro` (API 36, `emulator-5556`) | Trạng thái |
|---|---|---|---|
| **Lượt 1** | `1/1` PASS (`1.301s`, XML `TEST-Pixel_7a(AVD) - 15.xml`) | `1/1` PASS (`1.521s`, XML `TEST-Pixel_8_Pro(AVD) - 16.xml`) | **PASS** |
| **Lượt 2** | `1/1` PASS (`0.583s`) | `1/1` PASS (`0.296s`) | **PASS** |
| **Lượt 3** | `1/1` PASS (`0.301s`) | `1/1` PASS (`0.264s`) | **PASS** |
| **Trọn bộ song song cuối cùng (`:app:connectedDebugAndroidTest`)** | **`29/29` PASS** (`FirebaseSdkEmulatorIntegrationTest`: `7/7`, `19.947s`) | **`29/29` PASS** (`FirebaseSdkEmulatorIntegrationTest`: `7/7`, `17.557s`) | **PASS (`58/58`)** |

---

## 4. Bằng Chứng Hoàn Thiện TC28 Trên Cả Hai AVD

### 4.1. Kiểm Tra 9 Danh Mục, 64 Món & Asset Đặc Biệt / Khoảng Trắng

- Seed chuẩn được nạp vào instance Android riêng (`http://127.0.0.1:9000`, `demo-uilovefoodapp-default-rtdb`), đối chiếu `9` danh mục, `64` món ăn, ID liên kết, tên tiếng Việt, giá VNĐ và mở thành công toàn bộ `73/73` asset trong `FirebaseSdkEmulatorIntegrationTest#realFirebaseAndroidSdk_readsSeedFromEmulatorDeserializesBooleansAndOpensAll73Assets` trên cả hai AVD.
- Trực quan trên cả 2 AVD cho asset có ký tự đặc biệt tiếng Tây Ban Nha và khoảng trắng:
  - `food_009` (`Burger bò cay ớt Jalapeño`, `65.000 ₫`, asset `Spicy Jalapeño Burger.jpg`): [Pixel_7a](asset-review/task-04-0/01-p7a-tc28-jalapeno-special-char.png) | [Pixel_8_Pro](asset-review/task-04-0/01-p8p-tc28-jalapeno-special-char.png)
  - `food_006` (`Pizza đại tiệc thịt nướng`, `159.000 ₫`, asset `Meat Feast pizza.jpg`): [Pixel_7a](asset-review/task-04-0/02-p7a-tc28-meat-feast-spaces.png) | [Pixel_8_Pro](asset-review/task-04-0/02-p8p-tc28-meat-feast-spaces.png)

### 4.2. Kiểm Chứng Tải Mới HTTPS Qua Coil, Fallback Lỗi & Phục Hồi (Từng AVD Tuần Tự, Không Ghi Đè Nhau)

- **Món kiểm thử:** `food_001` (`Pizza phô mai Margherita`, `89.000 ₫`, ảnh gốc `file:///android_asset/food/margherita.jpg`).
- **Cơ chế tin cậy TLS:** Giữ nguyên cấu hình CA/TLS/hostname chuẩn của Android (không tắt TLS, không thêm ngoại lệ chứng chỉ vào app, không dùng Firebase production, không upload tài sản dự án). Mỗi AVD dùng một URL HTTPS mới gắn mã AVD + timestamp duy nhất trong `?text=...` để bảo đảm không ăn cache. Trong `FoodAsyncImage.kt`, `sanitizeUriForDebugLog` luôn loại bỏ query string/fragment/userinfo trước khi ghi log debug.

| Bước | `Pixel_7a` (API 35, `PID=7476`) | `Pixel_8_Pro` (API 36, `PID=5567`) |
|---|---|---|
| **1. Trước khi đổi (asset nội bộ `margherita.jpg`)** | [03-p7a-tc28-before-asset.png](asset-review/task-04-0/03-p7a-tc28-before-asset.png) | [03-p8p-tc28-before-asset.png](asset-review/task-04-0/03-p8p-tc28-before-asset.png) |
| **2. Đổi sang HTTPS mới (lượt 1 — banner xanh/vàng)** | URL: `https://placehold.co/600x400/0D47A1/FFD600.png` (query tag `TC28 PIXEL7A 1797306083222`)<br>Logcat (`12-15 10:41:24.206`): `D FoodAsyncImage: onSuccess dataSource=NETWORK size=600x400 uri=https://placehold.co/600x400/0D47A1/FFD600.png`<br>Ảnh: [04-p7a-tc28-after-https-network.png](asset-review/task-04-0/04-p7a-tc28-after-https-network.png) | URL: `https://placehold.co/600x400/0D47A1/FFD600.png` (query tag `TC28 PIXEL8PRO 1797306344202`)<br>Logcat (`12-15 10:45:45.783`): `D FoodAsyncImage: onSuccess dataSource=NETWORK size=600x400 uri=https://placehold.co/600x400/0D47A1/FFD600.png`<br>Ảnh: [04-p8p-tc28-after-https-network.png](asset-review/task-04-0/04-p8p-tc28-after-https-network.png) |
| **3. Đổi sang URL HTTPS lỗi (`*.invalid`) → Fallback** | URL: `https://tc28-nonexistent-p7a-1797306087832.invalid/broken.png`<br>Logcat: `W FoodAsyncImage: onError error=UnknownHostException`<br>Hiển thị `ic_food_placeholder`, 0 crash: [05-p7a-tc28-broken-https-fallback.png](asset-review/task-04-0/05-p7a-tc28-broken-https-fallback.png) | URL: `https://tc28-nonexistent-p8p-1797306348294.invalid/broken.png`<br>Logcat: `W FoodAsyncImage: onError error=UnknownHostException`<br>Hiển thị `ic_food_placeholder`, 0 crash: [05-p8p-tc28-broken-https-fallback.png](asset-review/task-04-0/05-p8p-tc28-broken-https-fallback.png) |
| **4. Phục hồi sang URL HTTPS hợp lệ mới (lượt 2 — banner xanh lá)** | URL: `https://placehold.co/600x400/1B5E20/FFFFFF.png` (query tag `TC28 RECOVER PIXEL7A 1797306090456`)<br>Logcat: `onSuccess dataSource=NETWORK size=600x400`<br>Ảnh: [06-p7a-tc28-https-recovered.png](asset-review/task-04-0/06-p7a-tc28-https-recovered.png) | URL: `https://placehold.co/600x400/1B5E20/FFFFFF.png` (query tag `TC28 RECOVER PIXEL8PRO 1797306351001`)<br>Logcat: `onSuccess dataSource=NETWORK size=600x400`<br>Ảnh: [06-p8p-tc28-https-recovered.png](asset-review/task-04-0/06-p8p-tc28-https-recovered.png) |
| **5. Khôi phục seed trong `finally`** | `SEED_DEEP_EQUAL={"equal":true}` (`Category=9`, `Foods=64`, `StoreSettings.shippingFeeVnd=15000`) | `SEED_DEEP_EQUAL={"equal":true}` (`Category=9`, `Foods=64`, `StoreSettings.shippingFeeVnd=15000`) |

---

## 5. Kiến Trúc & Hợp Đồng Nghiệp Vụ Nền Tảng Room Cart (Phần B)

### 5.1. Schema Room v1, Khóa & Index

- **Database:** `AppDatabase` (`version = 1`, `exportSchema = true`, `DATABASE_NAME = "foodapp.db"`).
- **Schema JSON xuất tự động bởi Room 2.8.5 KSP:** `app/schemas/com.example.foodapp.data.local.AppDatabase/1.json` (`identityHash = "fb995fd12955156d4ea7c8ddbb1a7b48"`, đã được đưa vào `androidTest` assets để xác minh sự tồn tại & khớp `identityHash`).
- **Bảng 1 — `cart_items` (`CartEntity`):**
  - **Khóa chính:** `id` (`INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL`).
  - **Các cột:** `owner_key` (`TEXT NOT NULL`), `food_id` (`TEXT NOT NULL`), `food_name` (`TEXT NOT NULL`), `image_path` (`TEXT NOT NULL`), `unit_price_vnd` (`INTEGER NOT NULL`), `quantity` (`INTEGER NOT NULL`), `normalized_note` (`TEXT NOT NULL`), `created_at` (`INTEGER NOT NULL`), `updated_at` (`INTEGER NOT NULL`).
  - **Ràng buộc duy nhất ở cấp DB:** `UNIQUE INDEX idx_cart_items_owner_food_note (owner_key, food_id, normalized_note)` — không dùng tên món, URL ảnh hay vị trí danh sách làm khóa.
  - **Index thứ tự ổn định:** `INDEX idx_cart_items_owner_order (owner_key, created_at, id)` — khớp truy vấn `ORDER BY created_at ASC, id ASC`.
- **Bảng 2 — `guest_cart_merges` (`GuestCartMergeEntity`):**
  - **Khóa chính:** `guest_session_id` (`TEXT PRIMARY KEY NOT NULL`).
  - **Các cột:** `target_owner_key` (`TEXT NOT NULL`), `merged_line_count` (`INTEGER NOT NULL`), `merged_total_quantity` (`INTEGER NOT NULL`), `merged_at` (`INTEGER NOT NULL`).
  - Lưu receipt gộp bền vững trong SQLite để chống gộp lặp qua đóng/mở DB và chống `SessionConflict`.

### 5.2. Luồng DI (`Hilt → Repository → DAO`), API & Transaction

```text
DatabaseModule (@Singleton AppDatabase via @ApplicationContext, no destructive migration, no allowMainThreadQueries)
        │
        ├──► @Provides CartDao (database.cartDao())
        ▼
RepositoryModule (@Binds @Singleton CartRepositoryImpl ──► CartRepository)
        │
        ▼
CartRepositoryImpl (uses database.withTransaction { ... } via CartTransactionRunner)
        │
        ▼
CartDao + CartEntityMapper + CartRules + CartOwner
```

- **API `CartRepository` (`domain/repository/CartRepository.kt`):**
  - `observeCart(owner: CartOwner): Flow<List<CartItem>>` (thứ tự `created_at ASC, id ASC`).
  - `getCartSnapshot(owner: CartOwner): List<CartItem>`.
  - `addItem(owner: CartOwner, food: Food, quantity: Int, note: String? = null): CartOperationResult<CartItem>`.
  - `updateItemQuantity(owner: CartOwner, cartItemId: Long, quantity: Int): CartOperationResult<CartItem>`.
  - `updateItemNote(owner: CartOwner, cartItemId: Long, note: String?): CartOperationResult<CartItem>`.
  - `removeItem(owner: CartOwner, cartItemId: Long): CartOperationResult<Unit>`.
  - `clearCart(owner: CartOwner): CartOperationResult<Int>`.
  - `mergeGuestCartToAccount(guestSessionId: String, targetAccount: CartOwner.Account): CartMergeResult`.
- **Bảo toàn hủy coroutine & phân loại lỗi:** Mọi nhánh `catch` đều `if (e is CancellationException) throw e`, các lỗi lưu trữ khác trả về `StorageError(e)` rõ ràng; không gọi `Toast` hay phụ thuộc UI trong repository.
- **Cô lập chủ giỏ (`CartOwner`):** `CartOwner.Guest` ánh xạ sang `"guest"`, `CartOwner.Account(uid)` ánh xạ sang `"user:$uid"` (từ chối `uid` rỗng, có khoảng trắng đầu/cuối hoặc ký tự điều khiển). Ngay cả khi một UID thật có dạng `"guest"`, khóa lưu trữ là `"user:guest"` nên không thể va chạm với `"guest"`.

### 5.3. Quy Ước Nghiệp Vụ (Chi Tiết Hóa Những Điểm Plan Chưa Nêu Cụ Thể)

1. **Ghi chú (`CartRules.normalizeNote`):** `null`, `""` và chuỗi chỉ chứa khoảng trắng đều chuẩn hóa về `""`; cắt khoảng trắng hai đầu (`trim()`); **giữ nguyên** dấu tiếng Việt, phân biệt chữ hoa/thường và khoảng trắng bên trong (ví dụ `"Ít cay"` khác `"ít cay"`, `"Không hành   tây"` giữ nguyên khoảng trắng giữa).
2. **Giới hạn số lượng dòng (`1..99`):** Mọi thao tác (`addItem`, `updateItemQuantity`, `updateItemNote` trùng dòng, `mergeGuestCartToAccount`) đều yêu cầu số lượng sau thao tác nằm trong `[1, 99]`. Nếu số lượng `<= 0` hoặc `> 99` hoặc tổng sau cộng dồn vượt `99`, trả về `InvalidQuantity` hoặc `QuantityLimitExceeded` và **giữ nguyên hoàn toàn dữ liệu DB** (không âm thầm cắt về 99, không tự xóa dòng khi đặt 0 — xóa dùng `removeItem`).
3. **Kiểm tra món đầu vào (`CartRules.validateFoodForCart`):** Chặn `id` trống/có khoảng trắng thừa, `name` trống, `priceVnd <= 0`, và món ẩn/hết hàng (`!food.canBeOrdered` gồm `isActive == false` hoặc `isAvailable == false`).
4. **Chính sách snapshot giá & tính tổng (`CalculateCartTotalUseCase`):**
   - `addItem` luôn ghi thông tin snapshot mới nhất từ đối tượng `Food` đã được caller xác minh.
   - Khi gộp 2 dòng cùng `(owner, foodId, normalizedNote)` nhưng có đơn giá khác nhau:
     - Trong `updateItemNote` (gộp dòng nguồn vào dòng đích cùng chủ): giữ đơn giá/tên/ảnh của dòng có `updatedAt` mới hơn (nếu bằng nhau, ưu tiên dòng đích).
     - Trong `mergeGuestCartToAccount` (gộp dòng guest vào tài khoản): giữ đơn giá/tên/ảnh của dòng có `updatedAt` mới hơn (nếu bằng nhau, ưu tiên dòng guest mới thêm gần hơn).
   - **Tuyên bố rõ:** Đơn giá lưu trong Room là snapshot hiển thị tại thời điểm thêm/gộp, **không** phải báo giá chốt Checkout (Checkout ở task sau phải đối chiếu lại giá live trên Firebase).
   - Toàn bộ phép nhân/cộng dùng số nguyên `Long`/`Int` kiểm tra tràn số tường minh (`CartRules.multiplyExactVndOrNull`, `addExactVndOrNull`, `addExactIntOrNull`), tuyệt đối không dùng `Double`/`Float`. `CartItem.lineTotalVnd` cũng dùng `CartRules.multiplyExactLineTotalVnd`. Chưa tính phí giao hàng và voucher giảm giá.
5. **Gộp giỏ guest → tài khoản một lần nguyên tử (`mergeGuestCartToAccount`):**
   - Thực thi trọn vẹn trong một `database.withTransaction`:
     1. Kiểm tra `guest_cart_merges` theo `guestSessionId`: nếu đã có receipt cùng `targetAccount` → trả `AlreadyMerged` (kể cả sau khi đóng/mở lại DB, không cộng lần 2); nếu đã gộp vào tài khoản khác → trả `SessionConflict` (không lấy nhầm giỏ guest mới, không chuyển dữ liệu sang tài khoản khác).
     2. Đọc toàn bộ dòng của `CartOwner.Guest`; kiểm tra tổng hợp giới hạn `<= 99` trên từng dòng gộp trước khi ghi (nếu bất kỳ dòng nào vượt `99`, ném `AbortMergeTransactionException` rollback toàn bộ transaction — giữ nguyên cả 2 giỏ và chưa tạo receipt).
     3. Cập nhật/chèn dòng sang `targetAccount`, xóa dòng của `CartOwner.Guest`, và ghi receipt vào `guest_cart_merges` (kể cả phiên rỗng để khóa `guestSessionId` không bị retry cũ chiếm dụng giỏ mới sau này).
     4. Phiên guest mới với `guestSessionId` mới vẫn gộp bình thường.

### 5.4. Kết Quả Test Concurrency, Rollback, Persistence File DB & Ranh Giới `TinyDB`

- **Concurrency (ghi đồng thời):** `RoomCartInstrumentedTest#concurrentAddItem_isSerializedInRoomTransactionWithoutLostUpdatesOrDuplicates` chạy 20 coroutine song song gọi `addItem` cùng món/ghi chú → đúng 1 dòng duy nhất trong DB với `quantity = 20`, không mất cập nhật, không trùng khóa. Tương tự, `tc17AndTc27_...` gọi đồng thời 2 yêu cầu `mergeGuestCartToAccount` cùng `guestSessionId` → đúng 1 yêu cầu trả `Merged` và 1 yêu cầu trả `AlreadyMerged`, số lượng gộp chính xác không nhân đôi.
- **Rollback khi lỗi giữa chừng:** Kiểm chứng ở 2 lớp trên SQLite thật: (1) trigger SQLite ném `ABORT` khi đang `updateItemNote` trùng dòng → toàn bộ transaction rollback, dòng nguồn và dòng đích giữ nguyên; (2) trigger SQLite ném lỗi giữa chừng hoặc dòng gộp vượt `99` trong `mergeGuestCartToAccount` → rollback 100% cả giỏ guest, giỏ tài khoản và bảng `guest_cart_merges`.
- **Persistence qua đóng/mở file DB (`TC05`):** `tc05_fileBackedRoomDatabase_persistsCartAndMergeReceiptAcrossFullCloseAndReopen` dùng `Room.databaseBuilder` với file DB riêng, thêm món có ghi chú tiếng Việt, gộp một phiên guest, gọi `db.close()` đóng toàn bộ kết nối, mở lại `AppDatabase` + `CartRepositoryImpl` mới → đọc đủ dòng, đơn giá, ghi chú, số lượng, và retry cùng `guestSessionId` vẫn trả `AlreadyMerged`; xóa sạch file DB test trong `finally`.
- **Ranh giới với `TinyDB` / `ManagmentCart`:**
  - UI hiện tại (`FoodDetailRoute`, `FoodDetailViewModel`, `ManagmentCart`, `TinyDB`) **vẫn sử dụng `TinyDB`** (`CartList_v2`) theo đúng giới hạn Task 4.0 — không dual-write, không xóa/di cư dữ liệu cũ.
  - Room được kiểm chứng trực tiếp qua `RoomCartInstrumentedTest` và `CartFoundationDebugEntryPoint` trên `SingletonComponent` thật của app: xác minh `AppDatabase` & `CartRepository` là singleton, không cho truy vấn đồng bộ trên main thread, file `1.json` khớp `identityHash`, và `CartRepository` bắt đầu rỗng ngay cả khi `TinyDB` có sẵn item trong `CartList` / `CartList_v2`.

---

## 6. Lệnh Tái Hiện, Kết Quả Kiểm Thử, Format, Ảnh Đã Mở Xem, Dọn Tài Nguyên & Đề Xuất

### 6.1. Bộ Lệnh Tái Hiện & Kết Quả Thực Tế (Đối Chiếu Baseline Task 3.2.4)

| Lệnh đã chạy (Windows PowerShell) | Exit code | Kết quả Task 4.0 | Baseline 3.2.4 | Chênh lệch / Ghi chú |
|---|---:|---|---|---|
| `node scripts/firebase/validate-seed.mjs --self-test` | `0` | **`23/23` PASS** | `23/23` | Giữ nguyên |
| `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9110` | `0` | **`18/18` PASS** | `18/18` | Giữ nguyên (chạy trên instance Node test riêng `9110`) |
| `node --test scripts/firebase/tests/*.test.mjs` (Lượt 1) | `0` | **`57/57` PASS** | `51/51` | **+6 test mới** (`A1 [win32]`, `A1 [linux sim]`, `A2`, `A3`, và 2 bản `[linux sim]` của 3.2.4) |
| `node --test scripts/firebase/tests/*.test.mjs` (Lượt 2 liên tiếp) | `0` | **`57/57` PASS** | `51/51` | Ổn định 2 lượt liên tiếp |
| `node --test scripts/firebase/tests/harness-isolation.test.mjs` *(chạy lại sau khi thêm dọn `tmpDir` giả trong `finally` của test A1 và format lại)* | `0` | **`24/24` PASS** | `18/18` | Gồm 2 test Emulator thật trên Windows; `SESSION_TMPDIRS_REMAINING=0` |
| `node scripts/firebase/verify-review-findings.mjs` | `0` | **`8/8` PASS** | `8/8` | Emulator sở hữu `dbPort=60417, hubPort=60418, dbPid=21424` đã thoát sạch |
| `node scripts/firebase/import-seed-emulator.mjs --emulator-url http://127.0.0.1:9000` | `0` | **PASS** | PASS | Nạp sạch `9` danh mục, `64` món, `StoreSettings` vào instance Android riêng |
| `.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue` | `0` | **BUILD SUCCESSFUL**; **`73/73` JVM PASS** (`0` fail/err/skip); Lint **`0` errors / `35` warnings** | `57/57` JVM; Lint `0/35` | **+16 JVM tests mới** (`CartRulesAndOwnerTest` 7, `CalculateCartTotalUseCaseTest` 5, `CartRepositoryImplTest` 4); Lint không tăng cảnh báo |
| `.\gradlew.bat :app:connectedDebugAndroidTest` *(song song đồng thời trên cả `Pixel_7a` & `Pixel_8_Pro`)* | `0` | **`29/29` × 2 AVD = `58/58` PASS** (`0` fail/err/skip) | `18/18` × 2 AVD *(API 36 từng 17/18 khi song song)* | **+11 instrumented tests mới/AVD** (`SnapshotAwaitHelperTest` 4 + `RoomCartInstrumentedTest` 7); hết race song song trên API 36 |
| `git diff --check` | `0` | **PASS** | PASS | Không có lỗi whitespace / conflict marker |

#### Chi tiết XML theo từng thiết bị (lượt song song cuối cùng)

- **`app/build/outputs/androidTest-results/connected/debug/TEST-Pixel_7a(AVD) - 15.xml`** (`device=emulator-5554`, `tests="29" failures="0" errors="0" skipped="0"`):
  - `ExampleInstrumentedTest`: `1/1` (`0.000s`)
  - `FirebaseSdkEmulatorIntegrationTest`: `7/7` (`19.947s`)
  - `SnapshotAwaitHelperTest`: `4/4` (`0.146s`)
  - `RoomCartInstrumentedTest`: `7/7` (`0.370s`)
  - `ReviewFixesComposeTest`: `10/10` (`51.883s`)
- **`app/build/outputs/androidTest-results/connected/debug/TEST-Pixel_8_Pro(AVD) - 16.xml`** (`device=emulator-5556`, `tests="29" failures="0" errors="0" skipped="0"`):
  - `ExampleInstrumentedTest`: `1/1` (`0.002s`)
  - `FirebaseSdkEmulatorIntegrationTest`: `7/7` (`17.557s`)
  - `SnapshotAwaitHelperTest`: `4/4` (`0.150s`)
  - `RoomCartInstrumentedTest`: `7/7` (`0.271s`)
  - `ReviewFixesComposeTest`: `10/10` (`57.448s`)

#### Kiểm chứng KSP Code Generation & Release APK Hygiene

- **KSP generated (`app/build/generated/ksp/debug/`):** Đã xác nhận tồn tại `AppDatabase_Impl.kt`, `CartDao_Impl.kt`, `CartRepositoryImpl_Factory.java`, `DatabaseModule_ProvideAppDatabaseFactory.java`, `DatabaseModule_ProvideCartDaoFactory.java`, `CalculateCartTotalUseCase_Factory.java`, `_com_example_foodapp_di_DatabaseModule.java`, `_com_example_foodapp_di_RepositoryModule.java`.
- **Android CLI `android analyze --analysis=basic,optimization`:**
  - `app-debug.apk`: Uncompressed DEX `40,246,032` bytes (`38.38 MB`), `R8 Enabled=false, D8 Enabled=true`, Heuristic Obfuscation `0.96%` (`exit=0`).
  - `app-release-unsigned.apk`: Uncompressed DEX `6,601,520` bytes (`6.30 MB`), Dex Marker Metadata `R8 Enabled=false, D8 Enabled=false`, Heuristic Obfuscation `64.93%` (`exit=0`, ghi nhận nhất quán với Task 1).
- **Release hygiene (`app-release-unsigned.apk`):**
  - Merged release manifest: `RELEASE_MANIFEST_HAS_TEST_NETSEC=False` (không có `networkSecurityConfig`, không có `cleartextTrafficPermitted`).
  - Quét `classes.dex` bằng `dexdump`: **0** xuất hiện của `demo-uilovefoodapp`, `10.0.2.2`, `FIREBASE_EMULATOR`, `network_security_config`, `CartFoundationDebugEntryPoint`, hay lời gọi `useEmulator` từ `com.example.foodapp` (chỉ có định nghĩa phương thức thư viện chưa gọi trong Firebase SDK và hàm kiểm tra chuẩn của OkHttp do `packageScope` chỉ thu gọn `androidx.**`, `kotlin.**`, `kotlinx.**`). `AppDatabase_Impl`/`CartDao_Impl`/`CartRepositoryImpl` có mặt đầy đủ trong release DEX.

### 6.2. Kết Quả Format Sau Lần Sửa Cuối

| Công cụ | Phạm vi | Lệnh kiểm tra cuối | Exit code |
|---|---|---|---:|
| **ktfmt 0.54** | Toàn bộ **24** file `.kt` sửa/thêm trong Task 4.0 | `java -jar <ktfmt-0.54> --kotlinlang-style --dry-run --set-exit-if-changed <24 .kt files>` | **`0`** |
| **Prettier 3.6.2** | Toàn bộ **2** file `.mjs` sửa trong Task 4.0 (`harness-lifecycle.mjs`, `harness-isolation.test.mjs`) | `npx --no-install prettier --print-width 110 --trailing-comma es5 --check <2 .mjs files>` | **`0`** |
| **google-java-format** | `0` file `.java` bị sửa trong Task 4.0 (`TinyDB.java` giữ nguyên) | Không phát sinh mục tiêu | N/A |
| **Room Schema JSON** | `app/schemas/.../1.json` | Giữ nguyên bản KSP sinh, **không** chạy formatter | N/A |

### 6.3. Hồi Quy Live Trên Cả Hai AVD & Xác Nhận Đã Mở Xem 20/20 Ảnh Chụp

- **Lỗi kép (`Category=false`, `Foods="invalid schema"`):** Nhấn Thử lại 1 lần khi dữ liệu vẫn sai (không crash) → phục hồi đúng trên Detail (`qty=2`, `178.000 ₫`, giữ ổn định qua 11 giây, `timeoutLogs=0`), ItemList, Home nút trên và Home nút dưới (ổn định qua 11 giây).
- **Nền 8s (giỏ trống `CartList_v2=<EMPTY>`) & 12s (giỏ sẵn `food_002`) đổi món hết hàng (`isAvailable=false`):** Quay lại nhấn thêm giỏ ngay lập tức → bị chặn tức thì, hiển thị `Tạm hết hàng`, **PID giữ nguyên** (`Pixel_7a: 7476`, `Pixel_8_Pro: 5567`), `CartList_v2` không bị ghi sai món hết hàng.
- **Reconnect dữ liệu không đổi (11s nền, 0 thay đổi DB):** PID giữ nguyên, không tự replay thêm giỏ, `CartList_v2` giữ nguyên.
- **Đột biến realtime:** Giá lẻ `81234.75` bị chặn; đổi giá `89000 → 95000` cập nhật live; ẩn món `isActive=false` bị chặn; lỗi riêng `StoreSettings` (`shippingFeeVnd="oops"`) hiển thị `"Không thể tải cấu hình cửa hàng"` nhưng vẫn cho thêm món hợp lệ vào giỏ (`food_002` + `food_001`).
- **`TC18` Process Death (`HOME → am kill → Recents`):** **PID thực sự thay đổi** (`Pixel_7a: 8322 → <killed> → 8471`; `Pixel_8_Pro: 5567 → <killed> → 6336`), khôi phục đúng `food_006` (`Pizza đại tiệc thịt nướng`), `qty=3`, `477.000 ₫` và back stack (`Pizza` → `Home`).
- **Logcat hygiene cả hai AVD:** `FATAL=0`, `ClassMapper=0`, `prodUrl=0`, `timeout=0`.
- **Xác nhận mở xem trực quan đủ 20/20 ảnh chụp (`docs/asset-review/task-04-0/`):** Đã mở xem lần lượt cả 20 ảnh bằng công cụ đọc ảnh trước khi tổng hợp báo cáo:
  - `TC28` (12 ảnh): `01..06-p7a-*.png` và `01..06-p8p-*.png` (đã liên kết ở Mục 4).
  - Hồi quy lỗi kép, nền 12s hết hàng giữ PID & `TC18` đổi PID (8 ảnh):
    - [07-p7a-dual-error-detail-past11s.png](asset-review/task-04-0/07-p7a-dual-error-detail-past11s.png) | [07-p8p-dual-error-detail-past11s.png](asset-review/task-04-0/07-p8p-dual-error-detail-past11s.png)
    - [08-p7a-dual-error-home-recovered.png](asset-review/task-04-0/08-p7a-dual-error-home-recovered.png) | [08-p8p-dual-error-home-recovered.png](asset-review/task-04-0/08-p8p-dual-error-home-recovered.png)
    - [09-p7a-bg12s-oos-blocked-same-pid.png](asset-review/task-04-0/09-p7a-bg12s-oos-blocked-same-pid.png) | [09-p8p-bg12s-oos-blocked-same-pid.png](asset-review/task-04-0/09-p8p-bg12s-oos-blocked-same-pid.png)
    - [10-p7a-tc18-process-death-restored.png](asset-review/task-04-0/10-p7a-tc18-process-death-restored.png) | [10-p8p-tc18-process-death-restored.png](asset-review/task-04-0/10-p8p-tc18-process-death-restored.png)

### 6.4. Sự Cố Trung Gian & Cách Xử Lý (Báo Cáo Trung Thực)

1. `CartTransactionRunner` ban đầu khai báo `internal fun interface` có phương thức `suspend fun <T> run(...)` → lỗi biên dịch Kotlin (functional interface không cho phương thức trừu tượng generic); sửa sang `internal interface CartTransactionRunner`.
2. `app/build.gradle.kts` dùng `assets.srcDirs(...)` gây cảnh báo deprecation của AGP 9.4.1 → đổi sang `assets.directories.add("$projectDir/schemas")`.
3. `SnapshotAwaitHelper.kt` gắn `@Volatile` lên biến cục bộ → sửa dùng `AtomicReference<L?>(null)`.
4. `RoomCartInstrumentedTest#hiltProvision_...` lượt đầu lỗi `ClassCastException` do `@EntryPoint` đặt trong `androidTest` không nằm trên `SingletonComponent` của app debug → chuyển `CartFoundationDebugEntryPoint` vào source set `app/src/debug` (chỉ có ở debug, không ảnh hưởng release), format lại và chạy đạt `29/29 × 2 AVD`.
5. `Task 4.0 A2` mock test lượt đầu quay đồng hồ ảo trong lúc startup làm `setTimeout(15ms)` bị trễ → chuyển sang dùng đồng hồ ảo ngay tại thời điểm cleanup bắt đầu (`inCleanup = true`).
6. Trong kịch bản kiểm thử live AVD: `placehold.co` trả HTTP 400 nếu thêm tham số query `&ts=` không hợp lệ → nhúng mã AVD + timestamp trực tiếp vào `?text=TC28+<AVD>+<ts>`; lọc logcat `FoodAsyncImage:D FoodAsyncImage:W` bị `:W` ghi đè `:D` → sửa thành `FoodAsyncImage:D`; hộp thoại `System UI isn't responding` lúc cold-boot được bấm `Wait`; tên chuỗi lỗi `StoreSettings` là `"Không thể tải cấu hình cửa hàng"`.
7. Test `Task 4.0 A1` nhánh lỗi startup cố ý kiểm chứng `tmpDir` giả được bảo toàn khi `HARNESS_OWNERSHIP_ERROR` nên sau các lượt chạy để lại 9 thư mục mock `foodapp-owned-emu-*` trong `%TEMP%` → đã dọn sạch 9 thư mục do phiên tạo, bổ sung `finally` xóa thư mục mock ngay trong test sau khi assert, chạy lại Prettier và chạy lại `harness-isolation.test.mjs` (`24/24 PASS`, `0` thư mục tạm còn sót từ phiên).

### 6.5. Kiểm Tra Dọn Tài Nguyên & Toàn Vẹn File Bảo Vệ

- **AVD & ADB:** Cả `Pixel_7a` và `Pixel_8_Pro` đã dừng bằng `android emulator stop`; `adb devices` trống.
- **Cổng lắng nghe:** `9000, 4000, 4400, 4500, 9110, 4410, 4510` → `PORTS_STILL_LISTENING=0`.
- **Thư mục tạm & log rác:** `0` file `*-debug.log` phát sinh trong repo; `0` thư mục tạm `foodapp-owned-emu-*` của phiên còn sót trong `%TEMP%` (có 1 thư mục từ `08:48:49 AM` tạo trước phiên Task 4.0 được giữ nguyên đúng quy tắc không xóa tài nguyên ngoài phiên).
- **Đối chiếu SHA-256 5 file bảo vệ (100% `MATCH`, không bị thay đổi):**
  - `app/google-services.json`: `1949BE0E3FC0AF0559248FBEB4EC229ACA642627DE207A7018D66979EAD12C2C`
  - `firebase.json`: `477AD94730497B2135B2B04FF471351D7F6243058DE2A12B4527C59738E10266`
  - `database.rules.json`: `F43D1B5F42A8C89557D1CD45E94BB325C992B7FAA25FB2F2498C80118636A568`
  - `docs/seed/firebase-seed.json`: `259B43E8111E30C835EF65CB7C17CB65AA9B79C0525295016073B767FA8F12C3`
  - `C:\BACKUP\FoodAppFirebaseBackups\foodapp-rtdb-backup-20261214-091357.json`: `9FDB17A6829332D2BF9F345E12796A40DAEB1076712299C2EE4E4B8C44864804`

### 6.6. Rủi Ro Còn Lại & Đề Xuất

- **Rủi ro / phần chưa thể xác minh trên host hiện tại:**
  1. Hành vi thực thi kernel **Linux/macOS thật** cho `harness-lifecycle.mjs` (`ps` thực, reparenting thực của kernel, `SIGTERM` thực) hiện là `NOT RUN` do host chạy Windows; mới xác minh trên bộ mô phỏng giao thức POSIX (`linux simulated`).
  2. `TC17` (gộp giỏ sau đăng nhập) và `TC27` (cô lập giỏ trên giao diện người dùng) mới xác minh ở **tầng dữ liệu Room**; chưa kiểm chứng E2E vì UI vẫn đang nối `TinyDB` và chưa có Firebase Auth.
- **Đề xuất riêng cho Task 4.1 (Tích hợp Room vào UI & Màn Giỏ Hàng):**
  1. Nối `FoodDetailViewModel`, màn Giỏ hàng, badge số lượng (dùng `CartRepository.observeCart(owner)` + `CalculateCartTotalUseCase`) và hỗ trợ nhập/sửa ghi chú món ăn trực tiếp trên UI.
  2. Giữ nguyên bước `verifyOrderableFoodForCart` kiểm tra Firebase realtime trước khi gọi `CartRepository.addItem`.
  3. Chỉ xóa `ManagmentCart` và `TinyDB` sau khi mọi màn hình & test đã chuyển hẳn sang `CartRepository`, đồng thời thêm Compose UI test cho `TC03`, `TC04`, `TC05` (đóng mở app thật) và giữ `Room` bắt đầu sạch (không tự nhập `CartList`/`CartList_v2`).
  4. Tạo bộ quản lý `guestSessionId` ổn định trong DataStore/Preferences cục bộ để sẵn sàng gọi `mergeGuestCartToAccount` ở task Firebase Auth.
- **Đề xuất riêng cho Production:**
  1. Ở task Checkout, **luôn** đọc lại giá và trạng thái `isActive`/`isAvailable` mới nhất từ Firebase (không dùng `unitPriceVnd` snapshot trong Room làm giá chốt đơn hàng), và xác thực lại phía server/Rules.
  2. Mọi thay đổi schema Room sau v1 phải bổ sung `Migration` tường minh kèm `MigrationTestHelper` đọc `app/schemas/.../1.json`, tuyệt đối không bật `fallbackToDestructiveMigration`.
  3. Chạy thử bộ `scripts/firebase/tests/*.test.mjs` trên một runner CI Linux/macOS thật để khép kín phần `NOT RUN` của POSIX kernel.
