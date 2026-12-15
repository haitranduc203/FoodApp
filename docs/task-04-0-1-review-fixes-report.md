# Báo cáo Bàn Giao Task 4.0.1 — Cô Lập Phiên Giỏ Vãng Lai (`P2-01`) và Lọc Thông Tin URL Trong Debug Log (`P3-01`)

- **Dự án:** `UILoveFoodApp` (`C:\BACKUP\IdeaProjects\UILoveFoodApp`)
- **Git HEAD:** `0fc547ff8dbd4750ad060224cbd7d36773a8521c` (không commit/push/reset/stash/clean; giữ nguyên toàn bộ thay đổi các task trước và không ghi đè báo cáo cũ)
- **Phạm vi:** Sửa triệt để 2 phát hiện sau independent review Task 4.0 (`P2-01` và `P3-01`), bổ sung regression & migration tests, format bằng `ktfmt 0.54`, kiểm thử thực tế trên Firebase RTDB Emulator thật và song song trên hai AVD (`Pixel_7a` API 35 & `Pixel_8_Pro` API 36). **Chưa** triển khai Task 4.1 (UI vẫn giữ `TinyDB`/`ManagmentCart`, không dual-write, chưa nhập/xóa `CartList`/`CartList_v2`, chưa làm màn Giỏ hàng/badge/Auth/Checkout).
- **Tài liệu đối chiếu kèm theo (`docs/asset-review/task-04-0-1/`):**
  - Bảng SHA-256 trước/sau 20 file riêng Task 4.0.1 & 6 file bảo vệ (`0` mismatch): [task-04-0-1-sha256-audit.md](asset-review/task-04-0-1/task-04-0-1-sha256-audit.md)
  - Diff riêng Task 4.0.1 (so bản snapshot ngay trước Task 4.0.1 với bản sau format): [task-04-0-1-changes.diff](asset-review/task-04-0-1/task-04-0-1-changes.diff)
  - 12 ảnh chụp hồi quy `TC28` trên 2 AVD (đã mở xem trực quan đủ 12/12 ảnh): `docs/asset-review/task-04-0-1/01..06-{p7a,p8p}-tc28-*.png`

---

## 1. Tổng Hợp Trạng Thái, Nguyên Nhân, Ảnh Hưởng CodeGraph & Bằng Chứng Trước / Sau

### 1.1. Bảng Trạng Thái Hạng Mục

| Hạng mục | Trạng thái | Nguyên nhân gốc | File / Hàm / Dòng sau format | Test cố định & Bằng chứng Trước / Sau |
|---|---|---|---|---|
| **P2-01** — Cô lập phiên giỏ vãng lai & ngăn retry cũ chiếm giỏ mới | **PASS** *(tầng dữ liệu Room/SQLite trên cả 2 AVD & JVM)* | Ở v1, mọi phiên guest dùng chung khóa `owner_key = "guest"`; `guestSessionId` chỉ dùng tra `guest_cart_merges`. Khi lần gộp đầu bị rollback (ví dụ `QuantityLimitExceeded` hoặc lỗi ghi biên nhận), không có biên nhận nên retry cũ của `"old"` sau khi đổi phiên đọc nhầm và xóa sạch giỏ của phiên `"new"`. | `CartOwner.kt` (`CartOwner.Guest` L17, `fromStorageKey` L56); `CartItem.kt` (L11); `CartOperationResult.kt` (`GuestSessionInactiveReason` L12, `CartOperationResult.SessionInactive` L37, `CartMergeResult.SessionInactive` L73); `GuestSessionEntity.kt` (L23); `CartDao.kt` (`observeActiveGuestItems` L27, `getActiveGuestItems` L40, `observeActiveGuestSession` L71, `findActiveGuestSession` L74, `findGuestSession` L77, `insertGuestSession` L80, `markGuestSessionEnded` L85, `markGuestSessionMerged` L90); `AppDatabase.kt` (`version = 2` L19, `MIGRATION_1_2` L38); `DatabaseModule.kt` (L20); `CartEntityMapper.kt` (`toEntity` L24); `CartRepository.kt` (L10–L53); `CartRepositoryImpl.kt` (`observeActiveGuestOwner` L89, `getActiveGuestOwner` L95, `getOrCreateActiveGuestOwner` L98, `endGuestSession` L117, `startNewGuestSession` L144, `observeCart` L174, `getCartSnapshot` L185, `addItem` L194, `updateItemQuantity` L272, `updateItemNote` L315, `removeItem` L392, `clearCart` L416, `mergeGuestCartToAccount` L433, `createFreshActiveGuestSessionLocked` L602, `requireActiveIfGuest` L633). | **Trước sửa (`RoomCartInstrumentedTest#staleSessionCannotMoveNewGuestCart`):** FAIL trên cả `Pixel_7a` (`0.108s`) và `Pixel_8_Pro` (`0.014s`) — retry `"old"` trả `Merged(guestSessionId=old, targetOwner=Account(uid=uid_A), mergedLineCount=1, mergedTotalQuantity=2)`, tài khoản A nhận thêm 2 Burger `new guest`, giỏ guest mới bị xóa trống (`guest=[]`).<br>**Sau sửa:** PASS trên cả `Pixel_7a` (`0.044s`) và `Pixel_8_Pro` (`0.052s`) cùng 5 bài test mới (`staleSessionCannotMoveNewGuestCart_acrossFileDbCloseReopen_andReceiptWriteFailure`, `activeSessionLifecycle_...`, `deterministicConcurrency_...`, `twoSessionCrudAndLiveFlowIsolation_...`, `migration1To2_...`) → **`13/13` PASS × 2 AVD** và **`CartRulesAndOwnerTest` (`7/7`), `CartRepositoryImplTest` (`6/6`)** PASS trên JVM. |
| **P3-01** — Chặn userinfo trong URL ảnh & lọc log debug độc lập | **PASS** *(JVM unit test & live TC28 trên cả 2 AVD)* | `FoodMenuMapper.normalizeSafeImagePath()` chỉ kiểm tra scheme `https` và `uri.host`, bỏ sót `userInfo`/`rawUserInfo` và các dạng authority bất thường; `FoodAsyncImage.sanitizeUriForDebugLog()` chỉ cắt `?` và `#`, giữ nguyên `demo:dummy@` và đường dẫn path có thể chứa token. | `FoodMenuMapper.kt` (`normalizeSafeImagePath` L51–L119); `FoodAsyncImage.kt` (`FoodAsyncImage` L21, `FoodImageDebugLogFormatter` L77, `summarizeSourceForDebugLog` L84, `formatSuccessLog` L153, `formatErrorLog` L156). | **Trước sửa (`FoodMenuMapperTest#normalizeSafeImagePath_rejectsHttpsUrlsWithUserInfo`):** FAIL trên JVM (`exit=1`) — `normalizeSafeImagePath("https://demo:dummy@example.org/image.png?test=yes#preview")` trả về nguyên URL có `demo:dummy@`; hàm `sanitizeUriForDebugLog` cũ giữ nguyên `https://demo:dummy@example.org/image.png`.<br>**Sau sửa:** `FoodMenuMapperTest` (`8/8` PASS) + `FoodImageDebugLogFormatterTest` (`3/3` PASS) xác minh chặn mọi biến thể userinfo/authority bất thường ở mapper và lọc độc lập không lọt sentinel ở log; live `TC28` trên cả 2 AVD ghi log chỉ gồm `source`, `scheme`, `host`, `size`, `error` (`0` path/query/fragment/userinfo). |
| **Hồi quy TC03–05, TC17, TC27 (tầng dữ liệu Room), TC28 (live UI), Firebase & Harness** | **PASS** *(trên Windows + 2 AVD thật)*; **NOT RUN** *(Linux/macOS kernel thật, E2E Auth/UI Room)* | Không để các sửa đổi Task 4.0.1 làm hỏng luồng Firebase realtime, giá lẻ, chặn hết hàng, `TC28` hoặc bộ kiểm thử Node/Harness hiện có. | `gradle/libs.versions.toml` (thêm `kotlinx-serialization-bom = "1.8.1"` khớp `room-testing:2.8.5`), `app/build.gradle.kts` (`implementation(platform(libs.kotlinx.serialization.bom))`), `app/schemas/.../2.json`. | Validator `23/23`, Acceptance `18/18`, Node `57/57` × 2 lượt, Harness `8/8`, JVM `79/79`, Instrumented song song `35/35` × 2 AVD (`70/70`), live `TC28` 12/12 ảnh xác nhận trực quan trên `Pixel_7a` & `Pixel_8_Pro`. |

### 1.2. Phân Tích Ảnh Hưởng Qua CodeGraph (`codegraph 1.6.7`, `projectPath = C:/BACKUP/IdeaProjects/UILoveFoodApp`)

- **Trước khi sửa:** Chạy `codegraph status`, `codegraph explore -p "C:/BACKUP/IdeaProjects/UILoveFoodApp"`, `codegraph callers`, và `codegraph impact` trên `CartOwner`, `CartEntity`, `GuestCartMergeEntity`, `CartDao`, `CartRepository`, `CartRepositoryImpl`, `mergeGuestCartToAccount`, `AppDatabase`, `DatabaseModule`, `CartItem`, `FoodMenuMapper`, `normalizeSafeImagePath`, `FoodAsyncImage`, `sanitizeUriForDebugLog`:
  - Xác định `CartOwner` có 39 symbol phụ thuộc (toàn bộ nằm trong `domain/model`, `domain/repository`, `data/mapper`, `data/repository`, và 3 file test; **0** caller UI → bảo toàn hoàn toàn ranh giới Task 4.0 / chưa nối UI).
  - Xác định `CartItem` được `TinyDB.java` (L401, L425) và `ManagmentCart.kt` (L63) khởi tạo bằng constructor 5 tham số → đổi `owner: CartOwner? = null` vẫn giữ nguyên `@JvmOverloads` 5 tham số mà không cần chạm file `.java` và không bịa ra `CartOwner.Guest` giả cho dữ liệu legacy.
  - Xác định `FoodAsyncImage` có 5 điểm gọi UI (`CategorySection.kt:50`, `FoodItemCardGrid.kt:48`, `ItemsCard.kt:161`, `HeaderSection.kt:25`, `RecommendedList.kt:82`), không caller nào tự gọi `Log.*` với `imagePath`. Quét toàn bộ `app/src/main` và `app/src/debug` cho `Log.`, `Logger`, `println`, `printStackTrace` xác nhận chỉ `FoodAsyncImage.kt` ghi log URI ảnh.
- **Sau khi sửa:**
  - `codegraph sync "C:/BACKUP/IdeaProjects/UILoveFoodApp"` → `Synced 18 changed files (Added: 2, Modified: 16 - 426 nodes in 1.9s)`, `exit=0`.
  - `codegraph cycles "C:/BACKUP/IdeaProjects/UILoveFoodApp"` → `[OK] No circular imports found`, `exit=0`.
  - `codegraph callers` xác nhận `CartRepository.mergeGuestCartToAccount` vẫn có `0` caller UI; `normalizeSafeImagePath` giữ đúng 4 caller sản phẩm (`FoodAsyncImage`, `isSafeImagePath`, `mapCategory`, `mapFood`) và 2 caller test.

---

## 2. Chi Tiết Kỹ Thuật P2-01 — Cô Lập Phiên Giỏ Vãng Lai

### 2.1. Bảng Kịch Bản 2.1 Từng Bước (Trước Sửa vs Sau Sửa & Qua Đóng/Mở Lại File DB)

| Bước | Thao tác | Phiên đang hoạt động (`guest_sessions`) | Giỏ Tài khoản A (`user:uid_A`) | Giỏ Tài khoản B (`user:uid_B`) | Giỏ Guest (`guest:<sessionId>`) | Biên nhận (`guest_cart_merges`) | Kết quả trả về (Sau sửa) |
|---|---|---|---|---|---|---|---|
| **1** | Thêm 99 `food_001` (`note=""`) vào A | *(chưa tạo)* | `food_001 × 99` (`""`) | Rỗng | Rỗng | Trống | `Success` |
| **2** | `getOrCreateActiveGuestOwner()` → `"old"`; thêm 1 `food_001` (`""`) | `old: ACTIVE (slot=1)` | `food_001 × 99` (`""`) | Rỗng | `guest:old`: `food_001 × 1` | Trống | `Success(Guest("old"))`, `Success` |
| **3** | `mergeGuestCartToAccount("old", A)` | `old: ACTIVE (slot=1)` *(rollback)* | `food_001 × 99` *(không đổi)* | Rỗng | `guest:old`: `food_001 × 1` *(không đổi)* | Trống *(chưa ghi)* | `QuantityLimitExceeded(food_001, "", 99, 1)` |
| **4a** | `clearCart(Guest("old"))` *(chứng minh xóa giỏ ≠ kết thúc phiên)* | `old: ACTIVE (slot=1)` *(vẫn hoạt động)* | `food_001 × 99` | Rỗng | `guest:old`: Rỗng | Trống | `Success(1)` |
| **4b** | `startNewGuestSession(clearPreviousItems=true)` → `"new"` | `old: ENDED (slot=NULL)`; `new: ACTIVE (slot=1)` | `food_001 × 99` | Rỗng | `guest:old`: Rỗng; `guest:new`: Rỗng | Trống | `Success(Guest("new"))` |
| **5** | Thêm 2 `food_016` (`note="new guest"`) vào `"new"` | `new: ACTIVE (slot=1)` | `food_001 × 99` | Rỗng | `guest:new`: `food_016 × 2 ("new guest")` | Trống | `Success` |
| **5b** *(ca file DB)* | `db.close()` → mở `AppDatabase` + `CartRepositoryImpl` mới trên cùng file `.db` | `getActiveGuestOwner() == Guest("new")` *(khôi phục đúng từ SQLite)* | `food_001 × 99` | Rỗng | `guest:new`: `food_016 × 2 ("new guest")` | Trống | Khôi phục nguyên vẹn 100% |
| **6** | **Retry cũ `mergeGuestCartToAccount("old", A)`** | `old: ENDED`, `new: ACTIVE` *(không đổi)* | **`food_001 × 99`** *(trước sửa bị dính thêm 2 Burger!)* | Rỗng | **`guest:new`: `food_016 × 2 ("new guest")`** *(trước sửa bị xóa trống!)* | **Trống** *(không tạo biên nhận giả cho `"old"`)* | **Trước sửa:** `Merged(1, 2)` (LỖI)<br>**Sau sửa:** `SessionInactive("old", ENDED)` |
| **7** | Gộp hợp lệ `mergeGuestCartToAccount("new", B)` | `old: ENDED`, `new: MERGED (slot=NULL)` | `food_001 × 99` | `food_016 × 2 ("new guest")` | `guest:new`: Rỗng | `new → user:uid_B (1, 2)` | `Merged("new", B, 1, 2)` |
| **8** | Retry `"new"` vào B và vào A | `new: MERGED` | `food_001 × 99` | `food_016 × 2 ("new guest")` *(không cộng trùng)* | Rỗng | `new → user:uid_B (1, 2)` | Vào B: `AlreadyMerged`; vào A: `SessionConflict("new", B)` |

*(Kịch bản tương tự với lần gộp đầu thất bại do lỗi ghi biên nhận giữa transaction — SQLite trigger `BEFORE INSERT ON guest_cart_merges` → rollback hoàn toàn → kết thúc phiên `old_tx_fail`, đổi sang `new_after_tx_fail` → đóng/mở lại file DB → retry `old_tx_fail` trả `SessionInactive("old_tx_fail", ENDED)`, bảo toàn A & `new_after_tx_fail`, gộp `new_after_tx_fail` vào B thành công — đã PASS trên cả 2 AVD trong `staleSessionCannotMoveNewGuestCart_acrossFileDbCloseReopen_andReceiptWriteFailure`.)*

### 2.2. Thiết Kế Vòng Đời Phiên, Transaction, Concurrency, Schema v2 & Migration v1 → v2

1. **Khóa chủ giỏ đơn ánh theo phiên (`CartOwner`):**
   - `CartOwner.Guest(sessionId)` → `"guest:$sessionId"`, `CartOwner.Account(uid)` → `"user:$uid"`.
   - `CartOwner.fromStorageKey("guest")` (khóa v1 không gắn phiên) ném `IllegalArgumentException`, loại bỏ mọi đường dẫn dự phòng chuyển ID cũ về guest hiện tại.
2. **Lưu trạng thái phiên ngay trong Room SQLite (`guest_sessions`, `GuestSessionEntity.kt`) — 1 nguồn chân lý duy nhất:**
   - Tránh hoàn toàn nguy cơ race/split-brain hay gián đoạn giữa DataStore/SharedPreferences ngoài với Room vì toàn bộ trạng thái phiên (`ACTIVE` / `ENDED` / `MERGED`), dòng giỏ (`cart_items`) và biên nhận (`guest_cart_merges`) nằm trong cùng một cơ sở dữ liệu SQLite và được cập nhật trong cùng một `database.withTransaction`.
   - **Hai bất biến ở mức SQLite engine:**
     1. `PRIMARY KEY (session_id)` và không xóa bản ghi lịch sử: cấm tuyệt đối tái sử dụng ID phiên đã kết thúc hoặc đã gộp.
     2. `UNIQUE INDEX idx_guest_sessions_single_active (active_slot)` với `active_slot = 1` khi `state = 'ACTIVE'` và `NULL` khi `ENDED`/`MERGED`: SQLite đảm bảo tối đa **1** phiên guest hoạt động tại mọi thời điểm.
   - **Nguồn tạo & ổn định qua restart:** Sinh bằng `UUID.randomUUID().toString()` (tiêm được qua internal constructor cho test xác định; không suy ra từ nội dung giỏ, không tạo ID mới mỗi lần retry). `getOrCreateActiveGuestOwner()` trả lại đúng phiên `ACTIVE` hiện có qua mọi lần đóng/mở DB hoặc khởi tạo lại tiến trình.
3. **Phân biệt `clearCart` với kết thúc/đổi phiên & chặn mọi thao tác từ phiên cũ:**
   - `clearCart(CartOwner.Guest(id))` chỉ xóa các dòng `owner_key = "guest:$id"` trong transaction và giữ nguyên `state = 'ACTIVE'`.
   - `endGuestSession(guestOwner, clearItems)` chuyển phiên sang `ENDED` (`active_slot = NULL`, `ended_at = now`); `startNewGuestSession(clearPreviousItems)` kết thúc phiên đang chạy và tạo phiên mới trong cùng 1 transaction (nếu ID mới trùng lịch sử/không hợp lệ, toàn bộ transaction rollback giữ nguyên phiên cũ).
   - Mọi thao tác đọc (`observeCart`, `getCartSnapshot`) của `CartOwner.Guest` dùng SQL `INNER JOIN guest_sessions s ON c.owner_key = 'guest:' || s.session_id WHERE s.session_id = :sessionId AND s.state = 'ACTIVE'` (kèm `.distinctUntilChanged()` trên `Flow`); mọi thao tác ghi/xóa (`addItem`, `updateItemQuantity`, `updateItemNote`, `removeItem`, `clearCart`, `endGuestSession`) đều gọi `requireActiveIfGuest(owner)` trong transaction trước khi đọc/ghi/xóa `cart_items` → ID cũ trả `SessionInactive` và không bao giờ chạm dữ liệu phiên mới.
4. **Transaction & Concurrency xác định (0 `delay()`):**
   - `mergeGuestCartToAccount` trong một `database.withTransaction` duy nhất: (1) tra `guest_cart_merges` (`AlreadyMerged` / `SessionConflict`), (2) xác minh `guest_sessions` đang `ACTIVE` (nếu `null` / `ENDED` trả `SessionInactive`, không chạm dữ liệu và không tạo biên nhận), (3) đọc riêng `guest:<sessionId>`, (4) kiểm tra và cộng vào `user:<uid>` (vượt 99 hoặc lỗi SQLite rollback toàn bộ cả 3 bảng), (5) xóa đúng `guest:<sessionId>`, (6) đánh dấu phiên `MERGED`, (7) chèn biên nhận vào `guest_cart_merges`.
   - `deterministicConcurrency_staleRetryVsSessionRotateAndMerge_sameSessionAndTwoAccounts` dùng `GatedRoomTransactionRunner` với `CompletableDeferred` bọc `database.withTransaction` thật (0 `delay`) để ép đủ cả hai thứ tự cho từng cặp đua: retry cũ vs đổi phiên, retry cũ vs gộp phiên mới, hai yêu cầu cùng phiên vào cùng tài khoản A, và hai yêu cầu cùng phiên vào A vs B.
5. **Schema v2, `MIGRATION_1_2` tường minh & Chính sách khóa `guest` cũ:**
   - Giữ nguyên tuyệt đối `app/schemas/com.example.foodapp.data.local.AppDatabase/1.json` (SHA-256 không đổi: `59CC3C...`).
   - Nâng `AppDatabase` lên `version = 2`, KSP xuất tự động `app/schemas/com.example.foodapp.data.local.AppDatabase/2.json` (`identityHash = "3002d7fcfd75e80db0d3fe647ac9c678"`, không format thủ công).
   - Đăng ký `.addMigrations(AppDatabase.MIGRATION_1_2)` trong `DatabaseModule.kt` (không dùng destructive migration, không `allowMainThreadQueries`).
   - **Chính sách nâng cấp dữ liệu v1 (`MIGRATION_1_2`):**
     1. Tạo bảng `guest_sessions` và `idx_guest_sessions_single_active`.
     2. Chèn toàn bộ `guest_cart_merges.guest_session_id` hiện có vào `guest_sessions` với `state = 'MERGED'`, `active_slot = NULL` để cấm tái sử dụng các phiên v1 đã gộp.
     3. Với các dòng `cart_items` cũ có `owner_key = 'guest'` (nếu có): vì schema v1 không lưu danh tính phiên sở hữu các dòng này, tự động gắn chúng vào một phiên `ACTIVE` mới có rủi ro chuyển nhầm vào tài khoản đăng nhập kế tiếp. `MIGRATION_1_2` tạo một ID cách ly duy nhất `legacy-v1-<uuid>` ở trạng thái `ENDED` (`active_slot = NULL`) và đổi `owner_key` từ `'guest'` → `'guest:legacy-v1-<uuid>'` (không xóa dữ liệu, không bỏ sót khóa `'guest'` không parse được, đồng thời ngăn tuyệt đối mọi lần retry cũ hoặc đăng nhập mới tự động chuyển dữ liệu này sang tài khoản khác). Nếu DB v1 không có dòng `'guest'` nào, không tạo thêm dòng `legacy-v1-*`.
     4. Bảo toàn 100% các giỏ tài khoản (`user:*`, kể cả `user:guest`) và biên nhận `guest_cart_merges`.
     5. Đã kiểm chứng thực tế bằng `MigrationTestHelper` đọc `1.json` → chạy `MIGRATION_1_2` → đối chiếu `2.json` → thao tác qua `CartRepositoryImpl` trong `migration1To2_...` (PASS trên cả 2 AVD).

---

## 3. Chi Tiết Kỹ Thuật P3-01 — Lọc URL & An Toàn Debug Log + Hồi Quy `TC28`

### 3.1. Ma Trận URL Giả & Kết Quả Mapper / Log Formatter (Không Gửi Userinfo Ra Mạng)

*(Toàn bộ chuỗi bên dưới là dữ liệu giả đánh dấu trong unit test cục bộ `FoodMenuMapperTest` và `FoodImageDebugLogFormatterTest`; không chứa thông tin thật và không gửi ra mạng.)*

| Nhóm đầu vào | Mẫu thử nghiệm giả | `FoodMenuMapper.normalizeSafeImagePath()` | `FoodImageDebugLogFormatter.summarizeSourceForDebugLog()` (độc lập với mapper) | Rò rỉ sentinel / `@` / `?` / `#` / path / `ex.message` |
|---|---|---|---|---|
| **Mẫu tái hiện Codex** | `https://demo:dummy@example.org/image.png?test=yes#preview` | `null` *(từ chối; trước sửa chấp nhận!)* | `source=network scheme=https host=example.org userinfo=redacted` | **0** |
| **Username đơn** | `https://SENTINEL_USER_401@example.org/SENTINEL_PATH_TOKEN_401?q=SENTINEL_QUERY_401` | `null` | `source=network scheme=https host=example.org userinfo=redacted` | **0** |
| **Userinfo đầy đủ + path token + query + fragment + exception chứa URL** | `https://SENTINEL_USER_401:SENTINEL_PASS_401@example.org/secret-bucket/SENTINEL_PATH_TOKEN_401/photo.png?token=SENTINEL_QUERY_401#SENTINEL_FRAG_401` + `IOException("HTTP 401 for <fullUrl> SENTINEL_EX_MSG_401")` | `null` | Success: `onSuccess dataSource=NETWORK size=600x400 source=network scheme=https host=example.org userinfo=redacted`<br>Error: `onError error=IOException source=network scheme=https host=example.org userinfo=redacted` | **0** |
| **Userinfo rỗng / mã hóa / nhiều `@` / `\`** | `https://@example.org/image.png`, `https://demo%3Adummy@example.org/image.png`, `https://demo%3Adummy%40example.org/image.png`, `https://demo@evil@example.org/image.png`, `https://demo:dummy\@example.org/image.png` | `null` | `userinfo=redacted` (1 `@` hợp lệ) hoặc `source=invalid` / `source=invalid scheme=https` | **0** |
| **Authority / cổng bất thường** | `https://example.org:/image.png`, `:0`, `:70000`, `:0443`, `:abc`, `https://:443/image.png`, `https:///image.png`, `https://..example.org/image.png`, `https://ex%61mple.org/image.png` | `null` | `source=invalid` hoặc `source=invalid scheme=https` | **0** |
| **Null / rỗng / lỗi cú pháp / ký tự điều khiển** | `null`, `""`, `"   "`, `"not a url SENTINEL_RAW_BAD_401"`, `"ht!tp://SENTINEL_RAW_BAD_401/img.png"`, `"https://example.org/a\nSENTINEL_RAW_BAD_401"` | `null` | `source=none` / `source=invalid` | **0** |
| **HTTPS hợp lệ (kèm path nhạy cảm, port, `@` trong path)** | `https://cdn.example.org/secret-bucket/SENTINEL_PATH_TOKEN_401/img.png?sig=SENTINEL_QUERY_401#SENTINEL_FRAG_401`, `https://cdn.example.com:8443/menu/pho-bo.jpg`, `https://example.org/assets/photo@2x.png` | **Giữ nguyên (hợp lệ)** | `source=network scheme=https host=cdn.example.org` | **0** |
| **Asset nội bộ (có dấu `ñ`, khoảng trắng, tên đánh dấu)** | `file:///android_asset/food/Spicy Jalapeño Burger.jpg`, `file:///android_asset/food/Meat Feast pizza.jpg`, `file:///android_asset/food/SENTINEL_PATH_TOKEN_401.jpg` | Chuẩn hóa RFC 3986 (`%20`, `%C3%B1`) | `source=asset scheme=file` | **0** |
| **Asset lỗi (`..`, `?`, `#`) & scheme khác (`http`, `content`, `data`, `file:///etc/...`)** | `file:///android_asset/food/../SENTINEL_PATH_TOKEN_401.jpg`, `http://SENTINEL_USER_401:SENTINEL_PASS_401@example.org/...`, `content://...`, `data:...` | `null` *(không nới cleartext/TLS)* | `source=invalid scheme=file`, `source=network scheme=http host=example.org userinfo=redacted`, `source=other scheme=content/data/file` | **0** |

- **Kiểm tra tách debug/release:** Cả hai lệnh `Log.d`/`Log.w` trong `FoodAsyncImage.kt` (L42, L56) chỉ chạy khi `if (BuildConfig.DEBUG)`. Toàn bộ cấu hình TLS/cleartext/hostname verification của Android không bị nới lỏng.

### 3.2. Hồi Quy Live `TC28` Trên Cả Hai AVD (Đã Mở Xem Trực Quan 12/12 Ảnh)

- Chạy tuần tự trên `Pixel_7a` (API 35, `emulator-5554`, `PID 5195`, giữ nguyên PID từ đầu tới cuối, `FATAL=0`) rồi `Pixel_8_Pro` (API 36, `emulator-5556`, `PID 5048`, giữ nguyên PID, `FATAL=0`), dùng Firebase RTDB Emulator thật `http://127.0.0.1:9000` (`demo-uilovefoodapp-default-rtdb`), cài bản APK debug mới qua `android install`, điều hướng bằng `android layout --flat --full`, chụp bằng `android screen capture`, khôi phục seed chuẩn trong `finally` và xác nhận `SEED_DEEP_EQUAL={"equal":true,"categories":9,"foods":64,"shippingFeeVnd":15000}` sau mỗi máy.

| Bước `TC28` | `Pixel_7a` (API 35, `PID=5195`) | `Pixel_8_Pro` (API 36, `PID=5048`) |
|---|---|---|
| **1. Asset có ký tự đặc biệt `ñ` (`food_009`, `Spicy Jalapeño Burger.jpg`)** | [01-p7a-tc28-jalapeno-special-char.png](asset-review/task-04-0-1/01-p7a-tc28-jalapeno-special-char.png) | [01-p8p-tc28-jalapeno-special-char.png](asset-review/task-04-0-1/01-p8p-tc28-jalapeno-special-char.png) |
| **2. Asset có khoảng trắng (`food_006`, `Meat Feast pizza.jpg`)** | [02-p7a-tc28-meat-feast-spaces.png](asset-review/task-04-0-1/02-p7a-tc28-meat-feast-spaces.png) | [02-p8p-tc28-meat-feast-spaces.png](asset-review/task-04-0-1/02-p8p-tc28-meat-feast-spaces.png) |
| **3. Trước đổi ảnh (`food_001`, `margherita.jpg`)** | [03-p7a-tc28-before-asset.png](asset-review/task-04-0-1/03-p7a-tc28-before-asset.png) | [03-p8p-tc28-before-asset.png](asset-review/task-04-0-1/03-p8p-tc28-before-asset.png) |
| **4. Ảnh HTTPS mới không cache (banner xanh/vàng)** | Ảnh hiển thị `TC28 PIXEL7A 1797318790816`: [04-p7a-tc28-after-https-network.png](asset-review/task-04-0-1/04-p7a-tc28-after-https-network.png)<br>Logcat (`14:13:13.084`): `D FoodAsyncImage: onSuccess dataSource=NETWORK size=600x400 source=network scheme=https host=placehold.co` | Ảnh hiển thị `TC28 PIXEL8PRO 1797318880487`: [04-p8p-tc28-after-https-network.png](asset-review/task-04-0-1/04-p8p-tc28-after-https-network.png)<br>Logcat (`14:14:43.652`): `D FoodAsyncImage: onSuccess dataSource=NETWORK size=600x400 source=network scheme=https host=placehold.co` |
| **5. URL HTTPS lỗi kèm path/query/fragment giả (`.../secret-token-path/broken.png?token=should_not_appear#frag`)** | Placeholder `ic_food_placeholder`, 0 crash: [05-p7a-tc28-broken-https-fallback.png](asset-review/task-04-0-1/05-p7a-tc28-broken-https-fallback.png)<br>Logcat (`14:13:16.111`): `W FoodAsyncImage: onError error=UnknownHostException source=network scheme=https host=tc28-nonexistent-p7a-1797318797453.invalid` *(0 path/query/fragment)* | Placeholder `ic_food_placeholder`, 0 crash: [05-p8p-tc28-broken-https-fallback.png](asset-review/task-04-0-1/05-p8p-tc28-broken-https-fallback.png)<br>Logcat (`14:14:46.673`): `W FoodAsyncImage: onError error=UnknownHostException source=network scheme=https host=tc28-nonexistent-p8p-1797318887063.invalid` *(0 path/query/fragment)* |
| **6. Phục hồi HTTPS hợp lệ mới (banner xanh lá)** | Ảnh hiển thị `TC28 RECOVER PIXEL7A 1797318803927`: [06-p7a-tc28-https-recovered.png](asset-review/task-04-0-1/06-p7a-tc28-https-recovered.png)<br>Logcat (`14:13:25.123`): `D FoodAsyncImage: onSuccess dataSource=NETWORK size=600x400 source=network scheme=https host=placehold.co` | Ảnh hiển thị `TC28 RECOVER PIXEL8PRO 1797318893655`: [06-p8p-tc28-https-recovered.png](asset-review/task-04-0-1/06-p8p-tc28-https-recovered.png)<br>Logcat (`14:14:56.301`): `D FoodAsyncImage: onSuccess dataSource=NETWORK size=600x400 source=network scheme=https host=placehold.co` |

---

## 4. Thay Đổi File, Công Cụ, Format, Kết Quả Kiểm Thử, Sự Cố Trung Gian & Dọn Tài Nguyên

### 4.1. Git Baseline & Danh Sách 20 File Riêng Task 4.0.1 (Kể Cả Untracked)

- **Git HEAD:** `0fc547ff8dbd4750ad060224cbd7d36773a8521c` (working tree vẫn giữ nguyên vẹn mọi thay đổi từ Task 1 → 4.0; không commit/push/reset/stash/clean).
- **Phạm vi riêng Task 4.0.1:** **20 file** (**17 chỉnh sửa** + **3 tạo mới**; 0 file `.java` bị sửa; `1.json` và 5 file bảo vệ không đổi — xem đầy đủ SHA-256 tại [task-04-0-1-sha256-audit.md](asset-review/task-04-0-1/task-04-0-1-sha256-audit.md)):
  - **Build / Catalog (2 `MODIFIED`, tracked `M`):** `gradle/libs.versions.toml` (thêm `kotlinx-serialization-bom = "1.8.1"`), `app/build.gradle.kts` (`implementation(platform(libs.kotlinx.serialization.bom))` để đồng bộ ABI cho `room-testing:2.8.5` khi chạy `MigrationTestHelper`).
  - **Room Schema (1 `ADDED`, untracked `??`):** `app/schemas/com.example.foodapp.data.local.AppDatabase/2.json` (KSP Room 2.8.5 tự sinh, không format tay).
  - **Main Source P2-01 (9 `MODIFIED` + 1 `ADDED`, untracked `??`):** `CartOwner.kt`, `CartItem.kt`, `CartOperationResult.kt`, `CartRepository.kt`, `GuestSessionEntity.kt` *(NEW)*, `CartDao.kt`, `AppDatabase.kt`, `DatabaseModule.kt`, `CartEntityMapper.kt`, `CartRepositoryImpl.kt`.
  - **Main Source P3-01 (2 `MODIFIED`, untracked `??`):** `FoodMenuMapper.kt`, `FoodAsyncImage.kt`.
  - **Tests (4 `MODIFIED` + 1 `ADDED`, untracked `??`):** `CartRulesAndOwnerTest.kt`, `CartRepositoryImplTest.kt`, `FoodMenuMapperTest.kt`, `FoodImageDebugLogFormatterTest.kt` *(NEW)*, `RoomCartInstrumentedTest.kt`.
  - **Tài liệu & Bằng chứng Task 4.0.1 (`??`):** `docs/task-04-0-1-review-fixes-report.md` và `docs/asset-review/task-04-0-1/*` (12 PNG + audit SHA-256 + diff).

### 4.2. Android CLI & Android Skills Đã Thực Sự Sử Dụng

- **Android CLI (`1.1.17123800`, launcher `1.0.16625370`, SDK `C:\Users\hai.tran3\AppData\Local\Android\Sdk`):**
  - Đã chạy thực tế (`exit=0`): `android info`, `android skills list`, `android skills find testing` (`appfunctions`, `testing-setup`), `android skills find room` (`ios-to-android`, `ink-app-builder`), `android skills find firebase` (`No skills found matching 'firebase'`), `android sdk list`, `android emulator list` (`Pixel_7a`, `Pixel_8_Pro`), `android docs search "Room MigrationTestHelper Migration test"`, `android docs fetch kb://android/training/data-storage/room/migrating-db-versions`.
  - Đã dùng trong thực thi & xác minh: `android emulator start --cold --headless Pixel_7a` / `Pixel_8_Pro`, `android install --device=<serial> --apks=app\build\outputs\apk\debug\app-debug.apk`, `android layout --device=<serial> --flat --full`, `android screen capture --device=<serial> --output=<path>` (12 ảnh), `android analyze --analysis=basic,optimization` cho cả `app-debug.apk` và `app-release-unsigned.apk`.
- **Android Skills đã đọc `SKILL.md` và áp dụng:**
  1. `android-cli` (`C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md`): Áp dụng quy trình quản lý AVD headless, đọc cây giao diện JSON `android layout --flat --full` (mảng window chứa `.content`), chụp và mở xem trực quan toàn bộ 12 PNG `android screen capture`, tra tài liệu Room migration bằng `android docs`, và phân tích APK bằng `android analyze`.
  2. `testing-setup` (`C:\Users\hai.tran3\.gemini\config\skills\testing-setup\SKILL.md`): Áp dụng phân tầng kiểm thử (Step 5: JVM unit test nhanh cho `FoodMenuMapper`, `FoodImageDebugLogFormatter`, `CartOwner`, `CartRepositoryImpl`; Step 7: instrumented test trên SQLite thật cho cả in-memory DB, file DB đóng/mở lại và `MigrationTestHelper` v1 → v2 trên cả 2 AVD).
  3. `verification-before-completion` (`C:\Users\hai.tran3\.gemini\config\plugins\superpowers\skills\verification-before-completion\SKILL.md`): Áp dụng chu trình Red-Green thực tế (chạy test thấy FAIL trước sửa trên JVM và 2 AVD rồi mới sửa và chạy lại), chạy lại trọn bộ kiểm thử sau lần sửa cuối trước khi báo PASS.

### 4.3. Kết Quả Format & Toàn Bộ Bộ Kiểm Thử Sau Lần Sửa Cuối

| Hạng mục / Lệnh tái hiện | Exit code | Kết quả Task 4.0.1 | Baseline Task 4.0 | Ghi chú |
|---|---:|---|---|---|
| `java -jar <ktfmt-0.54> --kotlinlang-style --dry-run --set-exit-if-changed <17 .kt files>` | `0` | **PASS (`17/17` file `.kt`)** | `24/24` | Không sửa file `.mjs`/`.java`; không format `2.json` |
| `git diff --check` | `0` | **PASS** | PASS | Không có lỗi whitespace/conflict marker |
| `node scripts/firebase/validate-seed.mjs --self-test` | `0` | **`23/23` PASS** (`0` fail, `0` skip) | `23/23` | Giữ nguyên |
| `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9120` | `0` | **`18/18` PASS** (`0` fail, `0` skip) | `18/18` | Chạy trên RTDB Emulator riêng cổng `9120` (tách khỏi `9000`) |
| `node --test scripts/firebase/tests/*.test.mjs` (Lượt 1 & Lượt 2) | `0` / `0` | **`57/57` PASS × 2 lượt** (`0` fail, `0` skip) | `57/57` × 2 | Chạy trước khi boot AVD; giữ đủ guard OS Windows & POSIX mô phỏng |
| `node scripts/firebase/verify-review-findings.mjs` | `0` | **`8/8` PASS** (`dbPort=60564`, `dbPid=14712` dừng sạch) | `8/8` | Harness sở hữu Emulator riêng, chạy trước boot AVD |
| `node scripts/firebase/import-seed-emulator.mjs --emulator-url "http://127.0.0.1:9000"` | `0` | **PASS** (`9` danh mục, `64` món, `12` trường `StoreSettings`, read-back khớp 100%) | PASS | Instance riêng cho Android trên cổng `9000` |
| `.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue` | `0` | **BUILD SUCCESSFUL**, JVM **`79/79` PASS** (`0` fail, `0` skip), Lint **`0` errors / `36` warnings** | JVM `73/73`, Lint `0` err / `35` warn | `+6` JVM tests (`+3` `FoodImageDebugLogFormatterTest`, `+2` `CartRepositoryImplTest`, `+1` `FoodMenuMapperTest`). `+1` Lint warning là `NewerVersionAvailable` cho `kotlinx-serialization-bom:1.8.1` (cố ý ghim đúng `1.8.1` khớp `room-testing:2.8.5`). |
| `android analyze --analysis=basic,optimization app\build\outputs\apk\debug\app-debug.apk` | `0` | **PASS** (`40,306,340` bytes / `38.44 MB`, `D8=true`, obfuscation `0.96%`) | `40.25 MB` | Bình thường cho debug APK |
| `android analyze --analysis=basic,optimization app\build\outputs\apk\release\app-release-unsigned.apk` | `0` | **PASS** (`6,645,764` bytes / `6.34 MB`, heuristic obfuscation `64.91%`, Dex Marker `R8=false, D8=false` nhất quán với Task 1) | `6.30 MB` | `minifyReleaseWithR8` đã chạy thành công |
| **Lượt riêng RoomCart:** `.\gradlew.bat :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.example.foodapp.data.local.RoomCartInstrumentedTest` | `0` | `Pixel_7a`: **`13/13` PASS** (`1.112s`)<br>`Pixel_8_Pro`: **`13/13` PASS** (`1.450s`)<br>**Tổng: `26/26` PASS** | `7/7` × 2 | XML lưu tại `scratch/xml-task401-roomcart-only/` trước khi bị ghi đè |
| **Lượt trọn bộ song song:** `.\gradlew.bat :app:connectedDebugAndroidTest` | `0` | `Pixel_7a` (API 35): **`35/35` PASS** (`0` fail, `0` skip)<br>`Pixel_8_Pro` (API 36): **`35/35` PASS** (`0` fail, `0` skip)<br>**Tổng: `70/70` PASS** | `29/29` × 2 (`58/58`) | XML lưu tại `scratch/xml-task401-full-parallel/`: `ExampleInstrumentedTest` `1/1`, `FirebaseSdkEmulatorIntegrationTest` `7/7`, `SnapshotAwaitHelperTest` `4/4`, `RoomCartInstrumentedTest` `13/13` (`+6` test cố định của dự án, phân biệt rõ với 2 test tạm reviewer đã dọn ở vòng trước), `ReviewFixesComposeTest` `10/10` trên mỗi AVD. |
| `codegraph sync` & `codegraph cycles` | `0` / `0` | **PASS** (`0` circular imports, synced 18 files) | PASS | Truyền `projectPath` tuyệt đối `C:/BACKUP/IdeaProjects/UILoveFoodApp` |

### 4.4. Sự Cố Trung Gian & Cách Xử Lý (Báo Cáo Trung Thực)

1. **Pha Red trên AVD gặp Windows Job Object:** Lượt chạy đầu dùng `android emulator start --cold --headless` không đặt `IsDaemon=true` nên khi shell kết thúc, tiến trình `qemu` bị Job Object của Windows dừng theo (`No connected devices`). Đã chuyển sang giữ daemon trong suốt bước test AVD và dừng gọn bằng `adb emu kill` + hủy daemon sau khi hoàn tất.
2. **Lỗi ABI bắc cầu khi chạy `MigrationTestHelper` của `room-testing:2.8.5` (lượt chạy RoomCart đầu tiên):** `12/13` test PASS ngay lượt đầu nhưng `migration1To2_...` báo `AbstractMethodError: GeneratedSerializer.typeParametersSerializers()` trên `FieldBundle$$serializer`. Điều tra bằng `:app:dependencyInsight --configuration debugAndroidTestRuntimeClasspath --dependency kotlinx-serialization` xác định `lifecycle-viewmodel-savedstate:2.11.1` ghim `kotlinx-serialization-core:1.7.3` trong khi `room-migration:2.8.5` yêu cầu `kotlinx-serialization-json:1.8.1` + `core:1.8.1`. Đã bổ sung `kotlinx-serialization-bom = "1.8.1"` vào `gradle/libs.versions.toml` và `implementation(platform(libs.kotlinx.serialization.bom))` vào `app/build.gradle.kts`, chạy lại đạt `13/13` × 2 AVD, `35/35` × 2 AVD và chạy lại toàn bộ build debug/release/unit/lint (`exit=0`).
3. **Kịch bản live `TC28` lượt đầu:** (a) Sau `:app:connectedDebugAndroidTest`, Android Gradle Plugin gỡ APK debug → bổ sung `android install --device=$serial --apks="app\build\outputs\apk\debug\app-debug.apk"`; (b) `android layout --flat --full` trả về mảng các đối tượng window có danh sách node bên trong `.content` và cần bấm nút `Wait` trên hộp thoại cold-boot `System UI isn't responding`; (c) PowerShell 5.1 làm mất ngoặc kép khi truyền code ESM dài vào `node -e` → tách thành file `verify-seed-deep-equal.mjs` trong thư mục scratch. Sau khi sửa, cả `Pixel_7a` và `Pixel_8_Pro` chạy thông suốt `12/12` ảnh và `SEED_DEEP_EQUAL={"equal":true}`.

### 4.5. Xác Minh Dọn Tài Nguyên & Toàn Vẹn File Bảo Vệ

- **AVD & tiến trình QEMU:** Đã dừng sạch cả `Pixel_7a` và `Pixel_8_Pro`; `adb devices -l` trống; `Get-Process qemu*` trống.
- **Cổng lắng nghe:** `9000, 4000, 4400, 4500, 9120, 4420, 4520` → `PORTS_STILL_LISTENING=0`.
- **Thư mục tạm & file log phát sinh trong phiên:** `foodapp-task401-*` trong `%TEMP%` còn `0`; đã xóa 2 file `database-debug.log` và `firebase-debug.log` do phiên `firebase emulators:start` tạo tại repo root (xác minh timestamp `12/15/2026 2:15:00 PM` trước khi xóa).
- **File bảo vệ & `1.json`:** `6/6` khớp 100% SHA-256 (`PROTECTED_MISMATCHES=0`, xem bảng chi tiết tại [task-04-0-1-sha256-audit.md](asset-review/task-04-0-1/task-04-0-1-sha256-audit.md)).

---

## 5. Rủi Ro Còn Lại & Đánh Giá Điều Kiện Chuyển Bước

### 5.1. Rủi Ro / Giới Hạn Còn Lại

1. **Kernel Linux/macOS thật cho `harness-lifecycle.mjs`:** Tiếp tục ở trạng thái **`NOT RUN`** vì máy chủ chạy Windows; các nhánh POSIX được kiểm chứng bằng mô phỏng giao thức `ps`/`SIGTERM`.
2. **E2E Đăng nhập (Firebase Auth) & Giao diện Giỏ hàng Room:** Tiếp tục ở trạng thái **`NOT RUN`** (đúng giới hạn phạm vi: chưa triển khai Firebase Auth và chưa nối `CartRepository` vào UI; UI hiện tại vẫn dùng `TinyDB`/`ManagmentCart`).
3. **Bản ghi `guest_sessions` lịch sử (`ENDED` / `MERGED`) & dữ liệu cách ly `legacy-v1-*`:** Giữ vĩnh viễn trong SQLite để chống tái sử dụng ID phiên và không mất dữ liệu khi nâng cấp v1 → v2; về dài hạn khi tích hợp UI, nếu cần dọn rác các dòng `cart_items` thuộc phiên `ENDED` cũ (không xóa bản ghi `guest_sessions.session_id`), có thể bổ sung tác vụ dọn định kỳ có điều kiện ở giai đoạn sau.

### 5.2. Đánh Giá Riêng Hai Cổng Nghiệm Thu

| Cổng đánh giá | Kết luận | Giải thích cụ thể |
|---|---|---|
| **Điều kiện chuyển sang Task 4.1 (Nối Room vào UI & Màn Giỏ hàng)** | **ĐẠT ĐIỀU KIỆN** *(chờ Codex independent code review phê duyệt)* | Cả `P2-01` và `P3-01` đã được sửa triệt để ở đúng lớp kiến trúc, có regression test cố định chứng minh trước/sau trên cả 2 AVD và JVM, có Room schema v2 + `MIGRATION_1_2` tường minh đã kiểm chứng qua `MigrationTestHelper`, toàn bộ `79/79` JVM + `70/70` instrumented + `106/106` kiểm thử Firebase/Harness + live `TC28` đều PASS. |
| **Khả năng phát hành Production** | **CHƯA ĐẠT (NOT READY)** | Dự án mới hoàn thành nền tảng Room Cart ở tầng dữ liệu/domain/DI; chưa có UI Giỏ hàng Room, chưa gỡ `TinyDB`/`ManagmentCart`, chưa tích hợp Firebase Auth, phân quyền, Checkout COD, đối chiếu giá live khi đặt đơn, và chưa ký release / mở rộng R8 / chạy CI trên Linux thật. |
