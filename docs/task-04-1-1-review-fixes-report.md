# Báo cáo triển khai Task 4.1.1 — Sửa bốn lỗi sau review Room Cart UI

- **Dự án:** UILoveFoodApp (`C:\BACKUP\IdeaProjects\UILoveFoodApp`)
- **Mốc nền:** Git HEAD `d7fa55f939b163c3d87953b2dee49a4fd277b8a4` (`d7fa55f`) cộng toàn bộ working tree Task 4.1 chưa commit.
- **Tài liệu yêu cầu:** [task-04-1-1-antigravity-prompt.md](task-04-1-1-antigravity-prompt.md)
- **Gói bằng chứng Codex đầu vào:** `docs/asset-review/task-04-1-codex-review.zip` (SHA-256 `66EC3308AB96F2E4710982702CFDD2FCAC273AA14592B7D03112D7EE8D73AF9B` — **MATCH**).
- **Bằng chứng đính kèm (đường dẫn tương đối):**
  - Diff riêng Task 4.1.1 so với snapshot đầu Task 4.1.1: [task-04-1-1-diff.patch](asset-review/task-04-1-1/task-04-1-1-diff.patch)
  - Kiểm toán SHA-256 (18 file sửa + 13/13 file bảo vệ `MATCH`): [task-04-1-1-sha256-audit.md](asset-review/task-04-1-1/task-04-1-1-sha256-audit.md)
  - Bằng chứng kiểm chứng đã lọc (XML, Room SQLite, PID, TC28, Release DEX): [task-04-1-1-verification-evidence.md](asset-review/task-04-1-1/task-04-1-1-verification-evidence.md)
  - Ảnh chụp dọc/ngang sau sửa (14 ảnh, đã mở kiểm tra trực quan 14/14): [pixel7a_api35](asset-review/task-04-1-1/screenshots/pixel7a_api35) và [pixel8pro_api36](asset-review/task-04-1-1/screenshots/pixel8pro_api36)

---

## 1. Phân tích nguyên nhân gốc, vị trí sửa sau format và kết quả cho từng ID

### 1.1. P2-01 — Vẫn tăng được số lượng từ trạng thái món đã cũ (`CartViewModel.incrementQuantity`)

- **Nguyên nhân gốc:** `CartViewModel.incrementQuantity()` chỉ kiểm tra `line.availability is CartLineAvailability.Available` lấy từ `uiState.value` (snapshot `combine` trễ nhịp) rồi gọi thẳng `cartRepository.updateItemQuantity(owner, id, line.quantity + 1)` với `verifyCalls = 0` và số lượng tuyệt đối tính từ UI cũ.
- **File / hàm / dòng sau format (`ktfmt 0.54`):**
  - `CartRepository.kt` / `CartRepositoryImpl.kt` (`adjustItemQuantity` L333): thêm API cập nhật số lượng **tương đối (`delta`)** trong một transaction Room, kiểm tra `requireActiveIfGuest(owner)`, `expectedFoodId`, `expectedUnitPriceVnd`, giới hạn `1..99` theo số lượng hiện hành trong SQLite và chốt kiểm tra cuối `isWriteStillValid()` ngay trước `cartDao.update`.
  - `CartViewModel.kt` (`incrementQuantity` L133, `decrementQuantity` L281, `ensureLiveFoodStillValidForIncrement` L659): gọi `foodRepository.verifyOrderableFoodForCart(line.foodId)` ngoài transaction Room trước khi tăng, đối chiếu đơn giá hiện hành với giá đã chấp nhận (nếu giá đổi hiển thị `PriceChangedAgain` và giữ nguyên số lượng), kiểm tra lại `getActiveGuestOwner()` + `validateLiveFoodForCartWrite()` rồi gọi `adjustItemQuantity(delta = +1)`. Luồng giảm (`decrementQuantity`) cũng chuyển sang `adjustItemQuantity(delta = -1)` và vẫn cho phép giảm/xóa khi offline hoặc hết hàng.
- **Test cố định:**
  - JVM mô phỏng: `CartViewModelTest.p201_incrementQuantity_verifiesLiveFoodBeforeWriting_blocksStaleOosPriceChangeAndAllowsOfflineDecrement`, `CartRepositoryImplTest.adjustItemQuantity_enforcesRelativeDeltaGuardsAndPreCommitAbort`.
  - Real Room + Compose + Firebase Emulator: `CartScreenAndNavigationComposeTest` (4/4 mỗi AVD), `FirebaseSdkEmulatorIntegrationTest` (8/8 mỗi AVD), E2E trực tiếp trên `Pixel_7a` & `Pixel_8_Pro` (bấm `+` trên món OOS -> Room giữ nguyên `qty=2`; bấm `-` -> Room giảm còn `1`).
- **Kết quả trước -> sau:** Codex probe `staleIncrement`: **FAIL** (`STALE qty=2 verifyCalls=0`) -> **PASS** (`STALE qty=1 verifyCalls=1`).

### 1.2. P2-02 — Kết quả xác minh hết hiệu lực trong lúc chờ đọc owner hoặc chờ ghi Room

- **Nguyên nhân gốc:** Sau khi `verifyOrderableFoodForCart()` trả `Orderable`, các luồng `FoodDetailViewModel.requestAddToCart()` và `CartViewModel.confirmUpdateItemPrice()` (cũng như luồng tăng mới) còn đi qua các điểm chờ `getActiveGuestOwner()`, `getOrCreateActiveGuestOwner()` và hàng đợi transaction Room mà không kiểm tra lại trạng thái kết nối, đồng bộ, foreground, tồn kho và đơn giá trước khi ghi.
- **File / hàm / dòng sau format (`ktfmt 0.54`):**
  - `MenuSyncState.kt` (`FoodVerificationResult.Orderable(..., verifiedSyncGeneration)` L18, `LiveFoodWriteValidity` L28).
  - `CartOperationResult.kt` (`WriteAborted` L54).
  - `FoodRepository.kt` (`validateLiveFoodForCartWrite` L60, `isAppInForeground`) & `FoodRepositoryImpl.kt` (`isAppInForeground` L122, `verifyOrderableFoodForCart` L318 — trả kèm `verifiedSyncGeneration`, giữ ưu tiên báo `UnverifiedReason.DISCONNECTED` khi mất kết nối).
  - `CartRepositoryImpl.kt` (`addItem` L194, `adjustItemQuantity` L333, `updateItemPriceSnapshot` L492): thêm predicate không suspend `isWriteStillValid: () -> Boolean` kiểm tra ngay trong transaction Room trước khi ghi (không chạy mạng trong transaction).
  - `FoodDetailViewModel.kt` (`requestAddToCart` L304, `ensureLiveFoodStillValidForDetailWrite` L594): đặt kiểm tra `validateLiveFoodForCartWrite` trước và sau `getActiveGuestOwner()`, trước và sau `getOrCreateActiveGuestOwner()`, cùng `isWriteStillValid` trong `addItem`. Không phát `AddedToCart`, không tự ghi lại khi resume/phục hồi, giữ lựa chọn để khách bấm lại.
  - `CartViewModel.kt` (`incrementQuantity` L133, `confirmUpdateItemPrice` L453, `ensureLiveFoodStillValidForPriceUpdate` L695): áp dụng cùng chuỗi kiểm tra hậu-await và xử lý giá đổi lần hai.
- **Giới hạn kiến trúc minh bạch:** Kiểm tra `validateLiveFoodForCartWrite` đóng toàn bộ cửa sổ trễ giữa kết quả verify cục bộ và thời điểm commit SQLite, nhưng dữ liệu Firebase Realtime Database và SQLite Room là hai hệ thống độc lập nên không có tính nguyên tử phân tán giữa server và client (việc chốt giá/tồn kho chính thức cuối cùng vẫn phải xác nhận ở tầng tạo đơn/backend sau này).
- **Test cố định:**
  - JVM mô phỏng: `FoodDetailViewModelTest.p202_requestAddToCart_lostVerificationDuringOwnerReadOrCreateOrBackground_abortsWithoutWritingAndAllowsRetry` (gồm cả nhánh `ownerBeforeVerify == null`, `onAppBackgrounded()` và nhánh `verify` tự tăng `syncGeneration` 2 -> 3 vẫn ghi thành công), `CartViewModelTest.p202_incrementAndPriceUpdate_lostVerificationOrSecondPriceChangeAfterAwait_abortWithoutRoomMutation`.
  - Real Room + Firebase Emulator: `FirebaseSdkEmulatorIntegrationTest` (8/8 PASS mỗi AVD), `RoomCartInstrumentedTest` (14/14 PASS mỗi AVD).
- **Kết quả trước -> sau:** Codex probe `detailLostVerificationAfterAwait`: **FAIL** (`DETAIL reads=2 gen=Unverified(reason=DISCONNECTED) qty=1`) -> **PASS** (`DETAIL reads=2 gen=Unverified(reason=DISCONNECTED) qty=0`).

### 1.3. P2-03 — Phát lại dữ liệu guest cũ khi quay về màn hình sau timeout

- **Nguyên nhân gốc:** `stateIn(..., SharingStarted.WhileSubscribed(stopTimeoutMillis))` dừng luồng upstream sau timeout nhưng **vẫn giữ nguyên `StateFlow.value` cuối cùng của guest A trong bộ nhớ đệm** (ở cả `ObserveActiveGuestCartUseCase`, `CartViewModel`, `HomeViewModel`, `FoodDetailViewModel`). Khi guest chuyển từ A -> B trong lúc không có collector, lời gọi `first()` đầu tiên khi quay lại phát ngay state cũ của A (`badge=2`, `dialog=EditNote(guest:a, OLD_PRIVATE)`).
- **File / hàm / dòng sau format (`ktfmt 0.54`):**
  - `ObserveActiveGuestCartUseCase.kt` (`cartState` L97, `stateInResettingOnStop` L192): khi hết `stopTimeoutMillis` không còn subscriber, dừng upstream **đồng thời xóa cache về giá trị khởi tạo an toàn (`Loading(null)` / `CartScreenUiState()` / `0`)**; nếu subscriber quay lại trong thời hạn `stopTimeoutMillis` (như xoay màn hình) thì hủy hẹn giờ dừng và giữ nguyên luồng mượt mà.
  - `CartViewModel.kt` (`uiState` L105, `handleOwnerChangeIfNeeded` L638, `buildUiState` L779): dùng `stateInResettingOnStop`, gắn `actionMessageOwnerKey` cùng `dialog.ownerKey` để `buildUiState` chỉ hiển thị dialog/thông báo khi `cartState` là `Ready(owner)` khớp đúng owner, hủy toàn bộ job/dialog khi đổi chủ (`A -> B`, `A -> null -> B`), và vẫn giữ được dialog hợp lệ nếu đúng chủ A quay lại.
  - `HomeViewModel.kt` (`cartBadgeCount` L33) và `FoodDetailViewModel.kt` (`cartBadgeCount` L116): dùng `stateInResettingOnStop` và xóa `confirmedCartLinePrice` khi đổi chủ.
  - `CartScreen.kt` (`CartScreen` L115): khóa `rememberLazyListState()` theo `contentState.activeOwner.storageKey`.
- **Test cố định:**
  - JVM mô phỏng: `CartViewModelTest.p203_replayAfterOwnerSwitch_afterAndBeforeTimeout_viaNoSession_andWhileSharedObserverActive_neverLeaksPreviousGuest` (kiểm tra `first()` lẫn toàn bộ chuỗi phát cho cả sau 15s, trước 5s, `A -> null -> B`, khi `sharedObserver` vẫn có màn khác collect, và khi cùng chủ quay lại), `HomeViewModelTest.p203_homeCartBadgeCount_afterTimeoutAndOwnerSwitch_neverReplaysOldGuestBadge`, `FoodDetailViewModelTest.p203_detailCartBadgeCount_afterTimeoutAndOwnerSwitch_neverReplaysOldGuestBadge`.
  - Real Room + Compose (2 AVD): `CartScreenAndNavigationComposeTest.p203_realRoomAndCompose_ownerSwitchWhileOffCart_neverReplaysOldGuestDataAndUpdatesHomeBadge`.
- **Kết quả trước -> sau:** Codex probe `replayAfterOwnerSwitch`: **FAIL** (`FIRST badge=2 dialog=EditNote(..., OLD_PRIVATE) settled=1`) -> **PASS** (`FIRST badge=0 dialog=None settled=1`).

### 1.4. P3-01 — Màn hình ngang bị thanh tổng tiền cố định che danh sách giỏ hàng

- **Nguyên nhân gốc:** `CartScreen` luôn ghim `CartSummaryBar` trong `Scaffold.bottomBar` bất kể chiều cao khả dụng; ở màn hình ngang (`~411dp` trên `Pixel_7a`, `~448dp` trên `Pixel_8_Pro`), thanh tổng tiền đặc biệt ở font `1.5` chiếm gần như toàn bộ chiều cao và che khuất thẻ món lẫn nút `Cập nhật giá`.
- **File / hàm / dòng sau format (`ktfmt 0.54`):**
  - `CartScreen.kt` (`CartScreen` L115, `shouldUseInlineCartSummary` L322, `CartTopBar` L332, `EditCartNoteDialog` L997): dùng `BoxWithConstraints` đo `maxHeight` thực tế + `LocalDensity.current.fontScale`. Khi chiều cao hạn chế (`maxHeight < 600.dp` hoặc `maxHeight < 720.dp && fontScale >= 1.3f`), bỏ `Scaffold.bottomBar` và đưa `CartSummaryBar` vào cuối `LazyColumn` (`key = "cart_summary_inline"`), thu gọn padding dọc `CartTopBar`, áp dụng `WindowInsets.safeDrawing` (tránh cutout ngang) và thêm `verticalScroll` cho `EditCartNoteDialog`. Màn hình dọc khi đủ chỗ vẫn giữ nguyên thanh tổng tiền cố định ở đáy.
- **Test cố định & kiểm chứng trực tiếp:**
  - Real Room + Compose (2 AVD): `CartScreenAndNavigationComposeTest.p301_constrainedLandscapeAndLargeFont_movesSummaryInline_allowsUpdatePriceStepNoteAndScrollToSummary` (khung `400.dp` × font `1.5`, bấm `Cập nhật giá`, `+`, `-`, sửa ghi chú, cuộn tới dòng cuối và cuộn tới `cart_summary_bar` hiển thị `Miễn phí`).
  - Thao tác trực tiếp trên 2 AVD thật (`Pixel_7a` & `Pixel_8_Pro`): kiểm tra đầy đủ Dọc/Ngang × Font `1.0`/`1.5`, đối chiếu Room SQLite sau từng bước bấm `Cập nhật giá` (`89.000 -> 97.000`), `+` (`2 -> 3`), `-` (`3 -> 2`), sửa ghi chú + IME (`"It cay"`).

---

## 2. Bảng đối chiếu trạng thái verify, đổi chủ, Room, badge và ảnh ngang trước/sau

### 2.1. Ma trận thời điểm verify, thay đổi menu/owner, quyết định ghi, Room và badge

| Kịch bản | Thời điểm thay đổi menu / owner | Quyết định ghi Room | Số lượng trong Room | Badge & Giá trị đầu khi collect lại |
|---|---|---|---|---|
| **P2-01 Stale Increment** | Phát `Unverified(DISCONNECTED)` + `isAvailable=false` trước khi `combine` kịp cập nhật UI | Gọi `verifyOrderableFoodForCart` (`verifyCalls=1`) -> từ chối ghi | Giữ `1` (không tăng thành `2`) | Badge giữ `1` |
| **P2-01 Live OOS (2 AVD)** | Đổi `food_001/isAvailable=false` trên RTDB Emulator -> bấm `+` rồi `-` | Chặn `+`; cho phép `-` | `+` giữ `2`; `-` giảm còn `1` | Badge `2 -> 1` |
| **P2-02 Detail Lost Verify** | `verify` trả `Orderable`, sau đó mất mạng + OOS ngay trong `getActiveGuestOwner()` lần 2 (`reads=2`) | Dừng yêu cầu tại `validateLiveFoodForCartWrite`, không gọi `addItem`, không phát snackbar | Giỏ trống (`0`) | Badge `0`, giữ nguyên `qty=2` & note `"Ít cay"` để khách thử lại |
| **P2-02 Price Update 2nd Change** | Giá đổi `89k -> 95k`, trong lúc `getActiveGuestOwner()` giá đổi tiếp `95k -> 99k` | Hủy ghi, phát `PriceChangedAgain(99k)` | Giữ `unitPriceVnd=89.000` | Badge không đổi; lần xác nhận lại ở `99k` cập nhật tại chỗ thành công |
| **P2-02 Background & New Owner** | Ban đầu chưa có owner (`null`), `onAppBackgrounded()` trong lúc tạo owner | Hủy ghi (`addItemCallCount=0`), không tự ghi lại khi resume | `0` dòng | Badge `0` |
| **P2-03 Replay After 15s Timeout** | A (`qty=2`, dialog `EditNote("OLD_PRIVATE")`) -> dừng collect 15s -> chuyển sang B (`qty=1`, `"NEW_B"`) | Không ghi chéo Room; reset cache state về an toàn khi stop | Room A tách biệt B; B có `1` | Giá trị đầu `first()`: **`badge=0`, `dialog=None`, `Loading`** (0 dữ liệu A), sau đó ổn định về B (`badge=1`, `"NEW_B"`) |
| **P2-03 Home & Detail Badge** | A (`qty=7`/`5`) -> dừng collect 15s -> chuyển sang B (`qty=1`) | Không ghi Room | B có `1` | `cartBadgeCount.first()` = **`0`** (không phát lại `7`/`5`), sau đó ổn định về `1` |

### 2.2. Đối chiếu ảnh màn hình trước/sau sửa (P3-01 — 2 × `food_001` đổi giá `89.000 -> 97.000`, `178.000 ₫` vs `194.000 ₫`)

| Thiết bị | Chế độ | Trước sửa (Gói Codex `task-04-1-codex-review.zip`) | Sau sửa (Task 4.1.1 — đã mở kiểm tra trực quan) |
|---|---|---|---|
| **Pixel 7a (API 35)** | Dọc — Font `1.0` & `1.5` | Dọc ổn định ở font `1.0` | [01_portrait_font10_price_changed.png](asset-review/task-04-1-1/screenshots/pixel7a_api35/01_portrait_font10_price_changed.png) · [02_portrait_font15_price_changed.png](asset-review/task-04-1-1/screenshots/pixel7a_api35/02_portrait_font15_price_changed.png) (giữ thanh tổng tiền cố định) |
| **Pixel 7a (API 35)** | Ngang — Font `1.0` | `emulator-5554-normal.png`: thanh tổng tiền che toàn bộ danh sách món | [03_landscape_font10_top.png](asset-review/task-04-1-1/screenshots/pixel7a_api35/03_landscape_font10_top.png) (thấy trọn thẻ món, `Cập nhật giá`, stepper, `Thêm ghi chú`) |
| **Pixel 7a (API 35)** | Ngang — Font `1.5` | `emulator-5554-large.png`: thanh tổng tiền che cả TopBar lẫn dòng món | [04_landscape_font15_top.png](asset-review/task-04-1-1/screenshots/pixel7a_api35/04_landscape_font15_top.png) · [05_landscape_font15_summary.png](asset-review/task-04-1-1/screenshots/pixel7a_api35/05_landscape_font15_summary.png) · [06_landscape_font15_edit_note_dialog.png](asset-review/task-04-1-1/screenshots/pixel7a_api35/06_landscape_font15_edit_note_dialog.png) · [07_landscape_font15_after_actions.png](asset-review/task-04-1-1/screenshots/pixel7a_api35/07_landscape_font15_after_actions.png) |
| **Pixel 8 Pro (API 36)** | Dọc — Font `1.0` & `1.5` | Dọc ổn định ở font `1.0` | [01_portrait_font10_price_changed.png](asset-review/task-04-1-1/screenshots/pixel8pro_api36/01_portrait_font10_price_changed.png) · [02_portrait_font15_price_changed.png](asset-review/task-04-1-1/screenshots/pixel8pro_api36/02_portrait_font15_price_changed.png) |
| **Pixel 8 Pro (API 36)** | Ngang — Font `1.0` | `emulator-5556-normal.png`: thanh tổng tiền che gần hết thẻ món | [03_landscape_font10_top.png](asset-review/task-04-1-1/screenshots/pixel8pro_api36/03_landscape_font10_top.png) |
| **Pixel 8 Pro (API 36)** | Ngang — Font `1.5` | `emulator-5556-large.png`: thanh tổng tiền che kín dòng món & nút cập nhật giá | [04_landscape_font15_top.png](asset-review/task-04-1-1/screenshots/pixel8pro_api36/04_landscape_font15_top.png) · [05_landscape_font15_summary.png](asset-review/task-04-1-1/screenshots/pixel8pro_api36/05_landscape_font15_summary.png) · [06_landscape_font15_edit_note_dialog.png](asset-review/task-04-1-1/screenshots/pixel8pro_api36/06_landscape_font15_edit_note_dialog.png) · [07_landscape_font15_after_actions.png](asset-review/task-04-1-1/screenshots/pixel8pro_api36/07_landscape_font15_after_actions.png) |

---

## 3. Git status, công cụ, lệnh kiểm thử, lỗi trung gian và khôi phục tài nguyên

### 3.1. Công cụ đã sử dụng thực tế

- **CodeGraph (`1.6.7`, truyền đường dẫn tuyệt đối `C:/BACKUP/IdeaProjects/UILoveFoodApp`):**
  - Trước sửa: `codegraph explore "CartViewModel FoodDetailViewModel ObserveActiveGuestCartUseCase CartRepositoryImpl FoodRepositoryImpl CartSummaryBar" -p "C:/BACKUP/IdeaProjects/UILoveFoodApp"` (`135` symbols, blast radius đầy đủ).
  - Sau sửa: `codegraph sync` (`Synced 18 changed files`, `exit=0`), `codegraph cycles` (`No circular imports found`, `exit=0`).
- **Android CLI (`1.1.17123800`, launcher `1.0.16625370`):** `android info`, `android skills list`, `android skills find testing/compose/room`, `android sdk list`, `android emulator list`, `android install`, `android layout --flat --full`, `android screen capture --output=...`, `android analyze --analysis=basic,optimization` — tất cả `exit=0`.
- **Android Skills đã đọc và áp dụng (`SKILL.md`):**
  - `adaptive`: dùng `BoxWithConstraints` thích ứng theo không gian khả dụng (`maxHeight` + `fontScale`), không khóa xoay, không dùng `android:configChanges`.
  - `edge-to-edge`: `WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)` cho `CartTopBar`, `Bottom + Horizontal` cho `CartSummaryBar` khi ghim, `verticalScroll` cho `EditCartNoteDialog`.
  - `android-cli`: dùng `android layout --flat --full`, `android screen capture --output=...` và tự mở kiểm tra 14/14 ảnh bằng `read_file`.
  - `testing-setup`: tách test JVM giả lập khỏi test Compose/Room thật và lưu XML từng lượt trước khi chạy tiếp.

### 3.2. Bảng tổng hợp kết quả kiểm thử (đối chiếu baseline Task 4.1)

| Hạng mục | Baseline 4.1 | Task 4.1.1 | Exit Code | Trạng thái |
|---|---:|---:|---:|---|
| `ktfmt 0.54 --kotlinlang-style --dry-run --set-exit-if-changed` (18 file `.kt`) | PASS | **0 file cần sửa lại** | `0` | **PASS** |
| `git diff --check` + untracked whitespace | 0 | **0 lỗi** | `0` | **PASS** |
| Codex probes `CodexGuest41` (trước -> sau) | 0/3 (3 FAIL) | **3/3 PASS** | `0` | **PASS** |
| `node scripts/firebase/validate-seed.mjs --self-test` | 23 | **23/23 PASS** | `0` | **PASS** |
| `node scripts/firebase/verify-emulator-acceptance.mjs` (`127.0.0.1:9120`) | 18 | **18/18 PASS** | `0` | **PASS** |
| `node --test scripts/firebase/tests/*.test.mjs` (Lượt 1 & Lượt 2) | 57 × 2 | **57/57 × 2 PASS** | `0` | **PASS** |
| `node scripts/firebase/verify-review-findings.mjs` | 8 | **8/8 PASS** | `0` | **PASS** |
| `.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue` | 92 JVM / 0 err, 36 warn | **99/99 JVM PASS** (`+7`), **Lint: 0 errors, 36 warnings** | `0` | **PASS** |
| Targeted `CartScreenAndNavigationComposeTest` (`Pixel_7a` & `Pixel_8_Pro`) | 2 mỗi AVD | **4/4 PASS** mỗi AVD (`+2`) | `0` | **PASS** |
| Full `:app:connectedDebugAndroidTest` (`Pixel_7a` & `Pixel_8_Pro` chạy tuần tự) | 39 mỗi AVD | **41/41 PASS** mỗi AVD (`+2`) | `0` | **PASS** |
| Live E2E (ngang/dọc × font 1.0/1.5, Room, OOS, TC18, TC05, TC28) | PASS | **PASS** cả hai AVD (14/14 ảnh kiểm tra trực quan) | `0` | **PASS** |
| Release DEX/Manifest hygiene & 13 file bảo vệ SHA-256 | PASS | `FORBIDDEN_HITS=0`, `CLEARTEXT=0`, **13/13 MATCH** | `0` | **PASS** |

### 3.3. Lỗi trung gian đã gặp và xử lý minh bạch

1. **Biên dịch `FoodRepositoryImpl.kt` lượt đầu:** thiếu import `asStateFlow` và target edit `if (observeConnectionStatus && !rtdbConnected.get())` trùng 3 chỗ phụ -> đã sửa gọn về đúng điểm `verifyOrderableFoodForCart`.
2. **`FirebaseSdkEmulatorIntegrationTest.p201_realFirebaseSdk_controlledDisconnectRecoversOnSameRepoBlocksStaleOutOfStockAndVerifiesUnchangedReconnect` thất bại (40/41):** kiểm tra `!isAppInForegroundFlag.get()` đặt trước `rtdbConnected.get()` làm trả `VERIFICATION_FAILED` thay vì `DISCONNECTED` khi máy vừa chạy nền vừa mất mạng -> đã đảo kiểm tra `DISCONNECTED` lên trước, format lại và chạy lại đạt **41/41 PASS** trên cả hai AVD.
3. **`p301_constrainedLandscapeAndLargeFont` trong Compose test:** dùng `requiredSize(760.dp, 400.dp)` trên Activity dọc rộng `411.dp` làm cột phải bị cắt ngang và cần `.performScrollTo()` cho các nút con trong thẻ cao -> đổi sang `fillMaxWidth().height(400.dp)` + `.performScrollTo()`, đạt **4/4 PASS** trên cả hai AVD.
4. **Cạn pagefile Windows khi chạy song song 2 AVD + Gradle daemon cũ 46 phút (`hs_err_pid32760.log`):** đã xóa log crash tại root repo và chuyển sang chạy tuần tự từng AVD theo đúng hướng dẫn mục 7 -> cả hai AVD đều hoàn tất sạch **41/41 PASS** + E2E.
5. **Khôi phục tài nguyên:** Đã khôi phục seed chuẩn (`SEED_DEEP_EQUAL={"equal":true,"categories":9,"foods":64,"storeSettingsKeys":12}`), khôi phục `font_scale=1.0` & xoay dọc trên hai AVD, tắt hết QEMU (`QEMU_PROCESSES=0`), đóng mọi cổng Emulator (`PORTS_STILL_LISTENING=0`) và xóa `database-debug.log` / `firebase-debug.log`.

---

## 4. Phân loại trạng thái & Đánh giá sẵn sàng

| Phạm vi | Trạng thái | Giải thích |
|---|---|---|
| **P2-01, P2-02, P2-03, P3-01** | **PASS** | Cả 3 probe Codex chuyển 3/3 FAIL -> 3/3 PASS; 7 JVM test + 2 Compose/Room test cố định mới PASS; 14/14 ảnh dọc/ngang và Room SQLite kiểm chứng trực tiếp trên cả hai AVD |
| **Hồi quy TC03–05, TC06–08, TC14, TC18, TC25 (tầng giỏ), TC28, 0 TinyDB** | **PASS** | 99/99 JVM, 41/41 instrumented trên mỗi AVD, 23/18/57×2/8 Firebase/Node, Release DEX sạch |
| **TC17 / TC27 (tầng dữ liệu Room & guest UI)** | **PARTIAL** | Phần Room migration v1 -> v2, guest session isolation và merge tầng dữ liệu **PASS**; E2E UI đăng nhập Firebase Auth là **NOT RUN** (ngoài phạm vi) |
| **E2E Firebase Authentication & Checkout/COD/Lưu đơn** | **NOT RUN** | Chưa triển khai theo đúng phạm vi; nút đặt hàng vẫn vô hiệu hóa kèm giải thích rõ |
| **Kiểm thử kernel Linux / macOS** | **NOT RUN** | Môi trường hiện tại là Windows |

### Đánh giá tách biệt hai mốc

1. **Điều kiện chuyển sang Task Authentication tiếp theo:** **ĐẠT (READY FOR CODEX REVIEW).** Bốn phát hiện review P2-01, P2-02, P2-03 và P3-01 đều đã được xử lý tận gốc, có regression test cố định, giữ nguyên toàn bộ working tree Task 4.1, 13/13 file bảo vệ `MATCH` và 0 lỗi Lint / 0 circular imports.
2. **Khả năng phát hành Production:** **CHƯA SẴN SÀNG (NOT READY FOR PRODUCTION).** Chưa có Firebase Authentication E2E, chưa có Checkout/COD/tạo đơn hàng và xác thực giá/tồn kho phía server, chưa deploy Security Rules production và chưa ký release keystore chính thức.
