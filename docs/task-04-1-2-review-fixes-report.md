# Báo cáo bàn giao Task 4.1.2 — Cô lập dữ liệu guest và hủy thao tác giỏ đã mất hiệu lực

- **Dự án:** `UILoveFoodApp` (`com.example.foodapp`)
- **Mốc Git gốc (HEAD):** `d7fa55f939b163c3d87953b2dee49a4fd277b8a4` (`d7fa55f`) + toàn bộ working tree chưa commit của Task 4.1 và 4.1.1 (giữ nguyên 100%, không commit/push/reset/stash/clean).
- **Schema Room:** Giữ nguyên **version 2** (`MIGRATION_1_2` không đổi, dữ liệu tài khoản và biên nhận merge không bị ảnh hưởng).
- **Tài liệu đối chiếu:**
  - Diff riêng Task 4.1.2 so với snapshot đầu task: [task-04-1-2-diff.patch](asset-review/task-04-1-2/task-04-1-2-diff.patch)
  - Bảng đối chiếu SHA-256 (16/16 file bảo vệ `MATCH`, 18 file Kotlin sửa): [task-04-1-2-sha256-audit.md](asset-review/task-04-1-2/task-04-1-2-sha256-audit.md)
  - Bằng chứng kiểm chứng & XML đã lọc: [task-04-1-2-verification-evidence.md](asset-review/task-04-1-2/task-04-1-2-verification-evidence.md)

---

## 1. Tổng hợp kết quả 4 phát hiện (Trước / Sau) và nguyên nhân gốc

| ID | Mức độ | Trước sửa (mốc 4.1.1) | Sau sửa (mốc 4.1.2) | Trạng thái |
|---|---|---|---|---|
| **P2-01** | Medium | `CodexGuest411Extra.guestAppearsWhileQueuedForFirstOwner` **FAIL**: Guest B nhận thêm `ORIGINAL_REQUEST × 1` sau `OTHER × 2` | Loại bỏ cửa sổ TOCTOU bằng transaction nguyên tử `addItemToNewFirstGuestIfNone(...)`; Guest B chỉ còn `OTHER × 2`, không tạo phiên rỗng thừa, không phát snackbar giả (JVM + Room thật trên 2 AVD) | **PASS** |
| **P2-02** | Medium | `CodexGuest411Extra.detailNoteAfterSwitch` **FAIL**: Detail giữ `PRIVATE_A × 2` sau khi chuyển A → B; B bấm thêm thì giỏ B nhận `PRIVATE_A × 2` | `FoodDetailViewModel` ràng buộc bản nháp với `(ownerKey, foodId)` và theo dõi `observeActiveGuestOwner()` độc lập với collector badge; đổi chủ xóa ngay `_note`, `_quantity`, `SavedStateHandle`, notice, sự kiện chờ và hủy job cũ; `detailNoteAfterSwitch` **PASS** + Compose/Room thật **PASS** | **PASS** |
| **P2-03** | Medium | `CodexGuest411Extra.queuedWritesAfterFullReconnect` **FAIL**: cả 3 thao tác cũ (thêm món, tăng số lượng, cập nhật giá) vẫn ghi sau chu kỳ background → disconnect → foreground → `Verified(++gen)` (`rows=[(, 2, 97000), (prior_request, 1, 89000)]`) | Bổ sung `verificationEpoch` + `foodMutationEpoch(foodId)` + loại bỏ độ trễ `menuSyncState` trong `FoodRepositoryImpl`; `queuedWritesAfterFullReconnect` **PASS** (`rows=[(, 1, 89000)]`); `Review411Stress` đạt **0/30 missed** trên cả 2 AVD | **PASS** |
| **P3-01** | Low | `CodexGuest411Extra.resumeBeforeTimeoutWithoutWaitingForUi` **FAIL**: sau ngừng collect 1s (< 5s), đổi A → B và gọi `first()` ngay vẫn phát `EditNote(guest:a, PRIVATE_A)` và `badge=2` | Thay `stateInResettingOnStop` bằng `ResettingOnUnsubscribeStateFlow` reset đồng bộ khi collector về 0 hoặc khi subscribe lại + `observeCartStateVerifiedOnStart()` lọc cache cũ khi màn khác còn collect; `resumeBeforeTimeoutWithoutWaitingForUi` **PASS** (`first=None, firstBadge=0`) + JVM & Compose/Room thật **PASS** | **PASS** |

### Chi tiết nguyên nhân, vị trí sửa, test cố định và giới hạn từng lỗi

#### P2-01 — Phiên khác xuất hiện trong lúc thêm món đầu tiên
- **Nguyên nhân gốc:** `FoodDetailViewModel.requestAddToCart()` kiểm tra `ownerBeforeVerify == null` và `ownerAfterVerify == null`, rồi gọi `CartRepository.getOrCreateActiveGuestOwner()` — hàm này trả về bất kỳ phiên active nào đang tồn tại khi vào transaction, tạo ra cửa sổ TOCTOU cho phép yêu cầu cũ tự gắn vào Guest B vừa xuất hiện trước đó.
- **Vị trí sửa:**
  - `app/src/main/java/com/example/foodapp/domain/model/CartOperationResult.kt` (`GuestSessionInactiveReason.ALREADY_ACTIVE`, dòng 12–17)
  - `app/src/main/java/com/example/foodapp/domain/repository/CartRepository.kt` (`addItemToNewFirstGuestIfNone(...)`, dòng 40–51)
  - `app/src/main/java/com/example/foodapp/data/repository/CartRepositoryImpl.kt` (`addItemToNewFirstGuestIfNone(...)`, dòng 290–353 — kiểm tra `isWriteStillValid()`, `cartDao.findActiveGuestSession() == null`, tạo phiên mới và chèn dòng giỏ trong **cùng một** Room transaction; nếu `isWriteStillValid()` sai sau khi tạo phiên thì ném `AbortOperationTransactionException` để rollback không để lại phiên rỗng)
  - `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt` (`requestAddToCart()` nhánh `ownerBeforeVerify == null`, dòng 489–527)
- **Test cố định & kết quả probe gốc:**
  - **JVM mô phỏng:** `FoodDetailViewModelTest.task412_p201_guestAppearsWhileQueuedForFirstOwner_rejectsStaleAddAndPreservesGuestB` (chặn đúng cửa sổ trước `addItemToNewFirstGuestIfNone` bằng `CompletableDeferred`, chứng minh `reachedAtomicCreate.isCompleted && getActiveGuestOwner() == null`, tạo Guest B với `OTHER × 2`, mở chặn -> Guest B chỉ còn `OTHER × 2`, 0 snackbar giả, `startNewGuestSessionCount == 0`; kiểm tra thêm Guest B xuất hiện ngay trong lúc verify Firebase).
  - **Room SQLite thật (Pixel_7a & Pixel_8_Pro):** `RoomCartInstrumentedTest.task412_p201_realRoom_atomicFirstGuestCreation_rejectsConcurrentOwnerAndHandlesReopen` (2 coroutine `addItemToNewFirstGuestIfNone` đua song song trên SQLite thật -> đúng 1 tạo phiên & chèn món, 1 nhận `SessionInactive(ALREADY_ACTIVE)`; cộng dồn cùng phiên; Guest B `OTHER × 2` chặn `ORIGINAL_REQUEST`; mở lại DB trên đĩa giữ nguyên `OTHER × 2`; `isWriteStillValid = { false }` rollback sạch không để lại phiên rỗng).
  - **Kết quả probe gốc `CodexGuest411Extra.guestAppearsWhileQueuedForFirstOwner`:** Sau refactor, `FoodDetailViewModel` không còn gọi `getOrCreateActiveGuestOwner()` trong nhánh thêm món đầu tiên nên mock `gated` trong probe gốc không kích hoạt `afterRead.complete(Unit)` và dừng ở `check(afterRead.isCompleted)` (`CodexGuest411Extra.kt:100`). Điểm chặn tương đương trên hàm nguyên tử mới đã được kiểm chứng đầy đủ như trên.
- **Giới hạn:** Không tồn tại thao tác ghi cross-process nhiều tiến trình đồng thời từ ứng dụng khác ngoài Room WAL lock trong cùng tiến trình app.

#### P2-02 — Bản nháp Detail đi theo guest cũ sang guest mới
- **Nguyên nhân gốc:** `FoodDetailViewModel` lưu `_note` và `_quantity` trong `SavedStateHandle` không kèm `ownerKey`, đồng thời chỉ quan sát đổi chủ bên trong `cartBadgeCount.map { ... }` (chỉ chạy khi có collector badge và chỉ xóa `confirmedCartLinePrice`, không xóa bản nháp/thông báo/sự kiện/job đang chạy).
- **Vị trí sửa:**
  - `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt`:
    - Lưu kèm `KEY_DRAFT_OWNER_KEY` (`"food_detail_draft_owner_key"`) và `KEY_DRAFT_FOOD_ID` (`"food_detail_draft_food_id"`), dòng 829–834.
    - Khởi chạy observer `cartRepository.observeActiveGuestOwner()` trong `init` trên `viewModelScope` (độc lập với `cartBadgeCount`, hoạt động cả khi Detail ở back stack/nền), dòng 128–136.
    - Giữ bản nháp khôi phục từ `SavedStateHandle` trong `pendingRestoredDraft` và chỉ expose giá trị mặc định an toàn (`qty=1, note=""`) trong khi chưa xác định chủ; chỉ khôi phục khi chủ thật khớp `ownerMarker` và `foodId`, ngược lại xóa và ghi đè `SavedStateHandle` (`onActiveGuestOwnerObserved`, `extractPendingRestoredDraft`, `resetDraftStateForCurrentOwner`, `cancelActiveAddToCartAndDrainEvents`, dòng 691–758).
    - Giữ nguyên bản nháp hợp lệ khi xoay máy/tạo lại cùng chủ và khi khách chưa có phiên nhập ghi chú rồi tạo giỏ lần đầu.
- **Test cố định:**
  - **Probe Codex gốc:** `CodexGuest411Extra.detailNoteAfterSwitch` — **PASS** (`Detail switched badge=1 text=`, `After B taps add: [(B, 1), (, 1)]`).
  - **JVM mô phỏng:** `FoodDetailViewModelTest.task412_p202_detailDraftResetsOnOwnerSwitch_withoutBadgeCollector_andNeverResurrectsFromSavedState` (A → B không collect badge, B → null → C, tái tạo ViewModel từ `SavedStateHandle` cũ của A khi C đang active — kiểm tra cả lúc Loading chưa xác định chủ lẫn sau xác định, tái tạo cùng chủ C giữ nguyên bản nháp, và khách chưa có phiên tạo giỏ lần đầu).
  - **Compose + Room thật (Pixel_7a & Pixel_8_Pro):** `CartScreenAndNavigationComposeTest.task412_p202_realRoomCompose_detailDraftResetsOnOwnerSwitch_andBAddsWithoutLeakingGuestA` (A nhập `PRIVATE_A`, qty 2 -> đổi phiên trong Room sang B với `B × 1` -> UI Detail về `""`, qty 1, badge 1, 0 node `PRIVATE_A` -> B bấm `Thêm vào giỏ` -> Room của B chỉ có `[(B, 1), ("", 1)]`).
- **Giới hạn:** Nếu người dùng gõ ghi chú cực nhanh trước khi Room trả emission đầu tiên của `observeActiveGuestOwner()`, bản nháp mới nhập thuộc thao tác trực tiếp của phiên hiện tại và sẽ được gắn `ownerMarker` ngay khi owner xác nhận (nếu owner sau đó đổi khác nữa sẽ tự reset).

#### P2-03 — Thao tác cũ được ghi sau một chu kỳ mất kết nối và phục hồi
- **Nguyên nhân gốc:**
  1. `FoodRepository.validateLiveFoodForCartWrite()` chỉ so sánh `currentSync.syncGeneration >= verifiedSyncGeneration` trên trạng thái hiện tại, nên sau chu kỳ `background -> Unverified(DISCONNECTED) -> foreground -> Verified(++gen)` với cùng giá, điều kiện vẫn trả `Valid` và cả 3 yêu cầu cũ tiếp tục ghi vào Room.
  2. `FoodRepositoryImpl.menuSyncState` dùng `combine(_menuSyncState, connectionObserverFlow).stateIn(applicationScope, ...)` tạo độ trễ dispatch giữa `_menuSyncState` nội bộ và `menuSyncState` công khai ngay sau khi `verifyOrderableFoodForCart` trả `Orderable`, đồng thời tồn tại race đa luồng khi `.info/connected = false` gọi `startBoundedMenuResync(gen=4)` ghi đè `gen=5` từ `onAppForegrounded()`.
- **Vị trí sửa:**
  - `app/src/main/java/com/example/foodapp/domain/model/MenuSyncState.kt` (`FoodVerificationResult.Orderable` thêm trường tùy chọn `verificationEpoch: Long? = null` và `foodMutationEpoch: Long? = null`, dòng 18–23).
  - `app/src/main/java/com/example/foodapp/domain/repository/FoodRepository.kt` (`verificationEpoch`, `foodMutationEpoch(foodId)`, `isVerificationContinuityIntact(...)`, giữ nguyên chữ ký 3 tham số của `validateLiveFoodForCartWrite` để tương thích tuyệt đối với `Review411Stress`, dòng 34–64).
  - `app/src/main/java/com/example/foodapp/data/repository/FoodRepositoryImpl.kt`:
    - Tăng `verificationEpochCounter` khi `onAppBackgrounded`, `onAppForegrounded`, `.info/connected -> false`, `markMenuUnverified`, `retry*` (không tăng khi `cart_verify_*` hợp lệ cho món khác chạy song song).
    - Theo dõi `foodSignatures` + `foodMutationEpochs[foodId]` phát hiện mọi chu kỳ ABA (còn hàng → hết hàng → còn hàng; giá `89k -> 97k -> 89k`) mà không làm nhiễu món khác.
    - Expose `menuSyncState = _menuSyncState.asStateFlow()` (zero-lag) kết hợp quản lý `connectionObserverFlow` theo `_menuSyncState.subscriptionCount` trong `init`, và override `validateLiveFoodForCartWrite` đọc trực tiếp trạng thái nội bộ nguyên tử (`isAppInForegroundFlag`, `rtdbConnected`, `_menuSyncState`, `lastValidCategories`, `lastValidFoods`).
    - Chụp `inForegroundAtDrop` trước `markMenuUnverified` và chặn `nextGen < current.syncGeneration` ghi đè trong `startBoundedMenuResync` (sửa triệt để race đa luồng lộ ra trên `Pixel_7a`).
  - `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt` và `app/src/main/java/com/example/foodapp/feature/cart/CartViewModel.kt`: gắn `verifiedEpoch` + `verifiedFoodEpoch` cho mọi nhánh `requestAddToCart`, `incrementQuantity`, `confirmUpdateItemPrice`, kiểm tra sát điểm ghi trong `isWriteStillValid` (ưu tiên thông báo cụ thể như `PriceChangedAgain` trước khi fallback sang `Unverified` cho chu kỳ ABA).
- **Test cố định:**
  - **Probe Codex gốc:** `CodexGuest411Extra.queuedWritesAfterFullReconnect` — **PASS** (`After full reconnect, gen=4 verifyCount=3 rows=[(, 1, 89000)]`) và `CodexGuest41.detailLostVerificationAfterAwait` + `staleIncrement` — **PASS**.
  - **JVM mô phỏng:**
    - `FoodDetailViewModelTest.task412_p203_addToCart_abortsAfterFullReconnectOosBounceOrPriceBounce_andAllowsFreshRetry`
    - `CartViewModelTest.task412_p203_incrementAndPriceUpdate_abortAfterReconnectOosOrPriceBounce_andSucceedOnFreshRetry`
    - `FoodRepositoryImplTest.task412_p203_verificationContinuityAndZeroLagMenuSyncState_detectDisconnectOosAndPriceBounce`
  - **RTDB Emulator + Room thật (Pixel_7a & Pixel_8_Pro):** `Review411Stress.priceStress` đạt **`TOTAL missed=0 / 30`** trên cả 2 AVD; `FirebaseSdkEmulatorIntegrationTest` đạt 100% trên cả 2 AVD.
- **Giới hạn đồng bộ RTDB ↔ Room:** Firebase RTDB và SQLite Room không chia sẻ giao dịch phân tán hai pha (2PC). Cửa sổ rất nhỏ giữa lúc RTDB server đổi giá và lúc gói tin WebSocket tới client vẫn tồn tại theo bản chất mạng bất đồng bộ; kiểm tra cuối cùng tại thời điểm đặt hàng (Checkout / Server validation) ở giai đoạn sau vẫn là chốt chặn cuối cùng bắt buộc.

#### P3-01 — Phát state A khi B quay lại trước timeout
- **Nguyên nhân gốc:** `stateInResettingOnStop` chỉ reset `state.value = resetValue` sau khi `delay(stopTimeoutMillis)` (5 giây) kết thúc. Do đó khi collector dừng 1 giây (< 5s), phiên đổi A → B và caller gọi `uiState.first()` ngay (không chờ `runCurrent()`), `StateFlow` trả ngay giá trị cache cũ của Guest A (`EditNote(guest:a, PRIVATE_A)`, `badge=2`). Ngoài ra, nếu màn khác (ví dụ Home) vẫn đang collect `ObserveActiveGuestCartUseCase.cartState`, cache chia sẻ có thể vẫn giữ `Ready(A)` trong một tick trước khi Room kịp xử lý A → B.
- **Vị trí sửa:**
  - `app/src/main/java/com/example/foodapp/domain/usecase/ObserveActiveGuestCartUseCase.kt`:
    - Bổ sung `observeCartStateVerifiedOnStart()` đọc `cartRepository.getActiveGuestOwner()` ngay khi bắt đầu subscribe và chặn mọi emission cache cũ khác `ownerAtStart`/`latestOwner` cho tới khi luồng chia sẻ bắt kịp chủ hiện tại (dòng 118–171).
    - Thay cài đặt `stateInResettingOnStop` bằng `ResettingOnUnsubscribeStateFlow` (dòng 248–350): đếm `activeCollectors` và `sessionGeneration` bằng `AtomicInteger`/`AtomicLong`; ngay khi collector cuối rời đi hoặc collector đầu mới vào (`0 -> 1`), đặt đồng bộ `backing.value = resetValue` (`Loading`, `badge=0`, `dialog=None`) và nâng `sessionGeneration` để vô hiệu hóa mọi ghi muộn từ `upstreamJob` cũ.
  - `app/src/main/java/com/example/foodapp/feature/cart/CartViewModel.kt`, `HomeViewModel.kt`, `FoodDetailViewModel.kt`: dùng `observeActiveGuestCartUseCase.observeCartStateVerifiedOnStart()`.
- **Test cố định:**
  - **Probe Codex gốc:** `CodexGuest411Extra.resumeBeforeTimeoutWithoutWaitingForUi` — **PASS** (`first=None, firstBadge=0`, không chứa `PRIVATE_A`), và `CodexGuest41.replayAfterOwnerSwitch` — **PASS**.
  - **JVM mô phỏng:**
    - `CartViewModelTest.task412_p301_resumeBeforeAtAndAfterTimeoutWithoutRunCurrent_withAndWithoutOtherCollector_neverLeaksGuestA` (kiểm tra `0ms`, `1000ms`, `4999ms`, `5000ms` không gọi `runCurrent()` trước `first()`, cả khi không có collector khác lẫn khi màn khác còn collect `cartState`, đồng thời xác nhận B nhận đúng dữ liệu sau khi settle và cùng chủ B xoay máy giữ nguyên dialog `EditNote`).
    - `HomeViewModelTest.task412_p301_homeBadge_beforeTimeoutWithoutRunCurrent_neverReplaysOldGuestBadge`
    - `FoodDetailViewModelTest.task412_p301_detailCartBadgeCount_beforeAtAndAfterTimeoutWithoutRunCurrent_neverReplaysOldGuest`
  - **Compose + Room thật (Pixel_7a & Pixel_8_Pro):** `CartScreenAndNavigationComposeTest.task412_p301_realRoomCompose_cartResumeBefore5sTimeoutAfterOwnerSwitch_neverEmitsOrRendersGuestA` (tách biệt kiểm chứng state phát ra `cartVm.uiState.first()` ngay sau đổi chủ trước 5s với khung hình Compose hiển thị trên thiết bị sau khi mount lại `CartRoute`).
- **Giới hạn:** Trên thiết bị thật, quá trình chuyển đổi `Loading -> Content(B)` diễn ra trong vài mili-giây sau khi `CartRoute` mount lại, nên bài test phân biệt rõ lớp kiểm chứng chuỗi `StateFlow` (không chứa bất kỳ emission A nào) với lớp khung hình Compose quan sát được (`0` node `PRIVATE_A`, hiển thị `GUEST_B_SAFE`).

---

## 2. Bảng trình tự chi tiết cho từng race (Nhánh bị chặn & Nhánh hợp lệ)

### 2.1. P2-01 — Tạo phiên guest đầu tiên đồng thời
| Bước | Owner Room | `foodId` | Gen / Sync | Foreground / Conn | Bản nháp Detail | Quyết định ghi | Dữ liệu Room | Badge / State |
|---|---|---|---|---|---|---|---|---|
| 1 (Nhánh bị chặn) | `null` | `food_001` | `Verified(1)` | FG / Connected | `ORIGINAL_REQUEST × 1` | Gọi verify -> vào hàng đợi `addItemToNewFirstGuestIfNone` | `∅` | `badge=0` |
| 2 (Race) | `guest:new_session` (B) | `food_001` | `Verified(1)` | FG / Connected | `onActiveGuestOwnerObserved` đợi giao dịch kết thúc | B chèn `OTHER × 2` trước khi giao dịch A lấy khóa SQLite | `B: [OTHER × 2]` | `badge=2` |
| 3 (Commit bị chặn) | `guest:new_session` (B) | `food_001` | `Verified(1)` | FG / Connected | Reset về `"" × 1` sau kết quả | `findActiveGuestSession() != null` -> trả `SessionInactive(ALREADY_ACTIVE)` | `B: [OTHER × 2]` (nguyên vẹn) | `badge=2`, 0 snackbar giả |
| 4 (Nhánh hợp lệ) | `null` | `food_001` | `Verified(1)` | FG / Connected | `FIRST_CART_NOTE × 2` | `findActiveGuestSession() == null` -> tạo `guest_sess_1` + chèn dòng trong 1 transaction | `guest_sess_1: [FIRST_CART_NOTE × 2]` | `badge=2`, 1 snackbar thành công |

### 2.2. P2-02 — Đổi chủ khi Detail có bản nháp (không cần badge collector)
| Bước | Owner Room | `foodId` | Gen / Sync | Foreground / Conn | Bản nháp Detail & `SavedStateHandle` | Quyết định ghi | Dữ liệu Room | Badge / State |
|---|---|---|---|---|---|---|---|---|
| 1 | `guest:a` | `food_001` | `Verified(1)` | FG / Connected | `PRIVATE_A × 2`, `KEY_DRAFT_OWNER_KEY=guest:a` | Chưa ghi | `A: [A × 2]` | `badge=2` |
| 2 (Đổi chủ A → B) | `guest:b` | `food_001` | `Verified(1)` | FG / Connected | `observeActiveGuestOwner()` reset ngay về `"" × 1`, `KEY_DRAFT_OWNER_KEY=guest:b`, xóa notice/event/job cũ | Hủy mọi job thuộc A | `B: [B × 1]` | `badge=1`, 0 `PRIVATE_A` |
| 3 (B nhấn thêm) | `guest:b` | `food_001` | `Verified(1)` | FG / Connected | `"" × 1` | Verify + ghi hợp lệ cho `guest:b` | `B: [B × 1, "" × 1]` | `badge=2`, 0 `PRIVATE_A` |
| 4 (Process death A → C) | `guest:c` | `food_001` | `Verified(1)` | FG / Connected | Trước khi owner resolve: expose `"" × 1` (ẩn `PRIVATE_A_SAVED`); khi C resolve: ghi đè `SavedStateHandle` sang `guest:c` | Không gửi bản nháp A | `C` nguyên vẹn | 0 `PRIVATE_A_SAVED` |
| 5 (Xoay máy cùng chủ C) | `guest:c` | `food_001` | `Verified(1)` | FG / Connected | `KEY_DRAFT_OWNER_KEY == guest:c` -> khôi phục `C_DRAFT × 3` | Hợp lệ cho C | `C` sẵn sàng | Giữ đúng `C_DRAFT × 3` |

### 2.3. P2-03 — Chu kỳ mất kết nối / phục hồi & ABA giá / OOS trước điểm ghi Room
| Bước | Owner Room | `foodId` | Gen / Epoch / FoodEpoch | Foreground / Conn | Hành động chờ | Quyết định ghi | Dữ liệu Room | Badge / Notice |
|---|---|---|---|---|---|---|---|---|
| 1 (Verify đầu) | `guest:a` | `food_001` | `gen=1 / ep=0 / fEp=0` | FG / Connected | `addItem`, `adjustItemQuantity`, `updateItemPriceSnapshot` vào cửa sổ chờ | Đã verify hợp lệ tại `ep=0, fEp=0` | `A: [("", 1, 89k)]` | `badge=1` |
| 2 (Bounce) | `guest:a` | `food_001` | `Unverified -> Verified(++gen) / ep=3 / fEp=0` | BG+Disc → FG+Conn | Yêu cầu cũ chạy tiếp tới `isWriteStillValid()` | `isVerificationContinuityIntact` thấy `3 != 0` -> `WriteAborted` | `A: [("", 1, 89k)]` (0 dòng `prior_request`, không tăng qty, không đổi giá) | Không tự ghi, không snackbar giả |
| 3 (ABA OOS / giá) | `guest:a` | `food_001` | `Verified / ep=3 / fEp: 0 -> 1 -> 2` | FG / Connected | OOS→Available hoặc `89k→97k→89k` lúc chờ | `isVerificationContinuityIntact` thấy `fEp 2 != 0` -> `WriteAborted` | `A: [("", 1, 89k)]` | Chặn ghi cũ |
| 4 (Nhánh hợp lệ) | `guest:a` | `food_001` | `Verified(4) / ep=9 / fEp=2` | FG / Connected | Người dùng chủ động nhấn lại -> verify mới chụp `ep=9, fEp=2` | `isVerificationContinuityIntact == true` & `Valid` -> ghi thành công 1 lần | Cập nhật đúng 1 lần theo thao tác mới | Thành công chuẩn |

### 2.4. P3-01 — Quay lại trước, sát và sau timeout 5s không chờ `runCurrent()`
| Bước | Owner Room | Collector `CartViewModel.uiState` | Collector màn khác (`cartState`) | Khoảng dừng | State đầu tiên (`first()`) | Chuỗi phát ra tiếp theo | Dữ liệu cuối sau settle |
|---|---|---|---|---|---|---|---|
| 1 (Trước/sát/sau timeout, 0 collector khác) | `A -> B` | Dừng `j1` -> `activeCollectors=0` | Không | `0ms`, `1000ms`, `4999ms`, `5000ms` | `CartScreenUiState(Loading, badge=0, dialog=None)` — **0 `PRIVATE_A`** | `[Loading, Content(B, badge=1, dialog=None)]` | `B: [B × 1]`, `badge=1` |
| 2 (Màn khác còn collect) | `A -> B` | Dừng `cartJob1` | Có (`sharedObserver.cartState`) | `1000ms` (không `runCurrent()`) | `Loading, badge=0, dialog=None` — `observeCartStateVerifiedOnStart()` chặn cache `Ready(A)` | `[Loading, Content(B, badge=1, dialog=None)]` | `B: [SHARED_B × 1]`, `badge=1` |
| 3 (Cùng chủ xoay máy) | `B -> B` | Dừng `cartJob2`, mở lại `cartJobRotate` | Có | `500ms` | `Loading` ngắn an toàn -> `ownerAtStart == B` | `[Loading, Content(B, badge=1, dialog=EditNote(B))]` | Giữ nguyên `EditNote(B)` & `badge=1` |

---

## 3. Hiện trạng Git, Công cụ, Android CLI, Skills và Nhật ký kiểm thử

### 3.1. Trạng thái Git và danh sách file Task 4.1.2
- **HEAD:** `d7fa55f939b163c3d87953b2dee49a4fd277b8a4`
- **`git diff --check`:** `exit=0` (0 lỗi whitespace trên toàn bộ file tracked).
- **File bảo vệ (16 file):** **16/16 `MATCH`** (bao gồm `docs/seed/firebase-seed.json`, `database.rules.json`, `firebase.json`, `app/google-services.json`, 2 file ZIP review Codex, các báo cáo & schema cũ và bản backup RTDB ngoài repo).
- **18 file Kotlin sửa trong Task 4.1.2 (0 file code mới thừa, 0 file xóa mới trong 4.1.2):**
  - Production (10 file): `CartOperationResult.kt`, `MenuSyncState.kt`, `CartRepository.kt`, `FoodRepository.kt`, `CartRepositoryImpl.kt`, `FoodRepositoryImpl.kt`, `ObserveActiveGuestCartUseCase.kt`, `HomeViewModel.kt`, `FoodDetailViewModel.kt`, `CartViewModel.kt`.
  - Unit tests & fakes (6 file): `FakeFoodRepository.kt`, `FakeCartRepository.kt`, `FoodRepositoryImplTest.kt`, `HomeViewModelTest.kt`, `FoodDetailViewModelTest.kt`, `CartViewModelTest.kt`.
  - Instrumented tests (2 file): `RoomCartInstrumentedTest.kt`, `CartScreenAndNavigationComposeTest.kt`.
- **File báo cáo & bằng chứng mới tạo trong Task 4.1.2:**
  - `docs/task-04-1-2-review-fixes-report.md`
  - `docs/asset-review/task-04-1-2/task-04-1-2-diff.patch`
  - `docs/asset-review/task-04-1-2/task-04-1-2-sha256-audit.md`
  - `docs/asset-review/task-04-1-2/task-04-1-2-verification-evidence.md`
  - `docs/asset-review/task-04-1-2/xml/*.xml` (9 file XML đã lọc `hostname`)
  - `docs/asset-review/task-04-1-2/screenshots/Pixel_7a/01..07_*.png` và `screenshots/Pixel_8_Pro/01..07_*.png` (14 ảnh PNG)

### 3.2. Công cụ, CodeGraph, Android CLI và Android Skills đã sử dụng thực tế
- **CodeGraph:**
  - `codegraph explore "FoodDetailViewModel CartViewModel HomeViewModel ObserveActiveGuestCartUseCase stateInResettingOnStop FoodRepositoryImpl CartRepositoryImpl CartDao" -p "C:/BACKUP/IdeaProjects/UILoveFoodApp"` (`exit=0`, 53 symbol trước khi đọc source).
  - `codegraph sync "C:/BACKUP/IdeaProjects/UILoveFoodApp"` (`exit=0`) và `codegraph cycles "C:/BACKUP/IdeaProjects/UILoveFoodApp"` (`exit=0`, `[OK] No circular imports found`).
- **Android CLI (`version: 1.1.17123800`, `launcher_version: 1.0.16625370`):**
  - Đã chạy thực tế (`exit=0`): `android info`, `android skills list`, `android skills find testing`, `android skills find compose`, `android skills find room`, `android sdk list`, `android emulator list`, `android install`, `android layout --device=... --flat --full`, `android screenshot`, `android analyze --analysis=basic,optimization` trên cả Debug & Release APK.
- **Android Skills đã đọc và áp dụng:**
  - `android-cli` (`C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md`): áp dụng quy trình kiểm tra môi trường, cài đặt APK, chụp `android layout` / `android screenshot` trong E2E trên 2 AVD và `android analyze` kiểm tra APK Debug/Release.
  - `testing-setup` (`C:\Users\hai.tran3\.gemini\config\skills\testing-setup\SKILL.md`): áp dụng nguyên tắc kiểm thử xác định bằng `CompletableDeferred`, thời gian ảo `StandardTestDispatcher`, không dùng `sleep` để né race, tách lớp JVM và Instrumented Room/Compose.
  - `edge-to-edge` và `adaptive`: giữ nguyên hành vi insets, cuộn ngang/dọc với font scale `1.0` và `1.5`, kiểm tra lại toàn bộ 14 ảnh chụp không che khuất hay chồng chữ.
- **Format:** `ktfmt 0.54` (`--kotlinlang-style`) trên toàn bộ 18 file Kotlin thay đổi; kiểm tra hậu kiểm `--dry-run --set-exit-if-changed` đạt **`exit=0`**. Không sửa file `.mjs` trong repo nên không cần chạy Prettier.

### 3.3. Bảng tổng hợp kết quả chạy lệnh kiểm chứng

| Hạng mục | Lệnh / Phạm vi | Baseline 4.1.1 | Kết quả 4.1.2 | Exit code | Ghi chú chênh lệch số test |
|---|---|---|---|---|---|
| Codex probes cũ (`CodexGuest41`) | `--init-script "$old/probe.gradle"` | 3/3 | **3/3 PASS** | `0` | Giữ nguyên 3/3 |
| Codex probes mới (`CodexGuest411Extra`) trước sửa | `--init-script "$new/probe.gradle"` | — | 0/4 (4/4 FAIL tại assertion) | `1` | Tái hiện đúng mốc Codex |
| Codex probes mới (`CodexGuest411Extra`) sau sửa | `--init-script "$new/probe.gradle"` | — | **3/4 PASS**, 1/4 hook cũ obsolete | `1` | `guestAppearsWhileQueuedForFirstOwner` hook `getOrCreateActiveGuestOwner` bị thay bằng `addItemToNewFirstGuestIfNone`; test tương đương PASS (JVM + Room) |
| Seed Validator | `node scripts/firebase/validate-seed.mjs --self-test` | 23 | **23/23 PASS** | `0` | Không đổi |
| Acceptance Emulator | `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9120` | 18 | **18/18 PASS** | `0` | Không đổi |
| Node tests (2 lượt liên tiếp) | `node --test scripts/firebase/tests/*.test.mjs` | 57 × 2 | **57/57 × 2 PASS** | `0` | Không đổi |
| Verification Harness | `node scripts/firebase/verify-review-findings.mjs` | 8 | **8/8 PASS** | `0` | Không đổi |
| Gradle Debug + Release + JVM + Lint | `:app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue` | 99 JVM, Lint 0 err / 36 warn | **107/107 JVM PASS**, **Lint 0 err / 36 warn** | `0` | **+8 JVM tests** (4 `FoodDetailViewModelTest`, 2 `CartViewModelTest`, 1 `HomeViewModelTest`, 1 `FoodRepositoryImplTest`) |
| Codex Stress (`Pixel_7a` API 35) | `--init-script "$new/stress.gradle"` `Review411Stress` | — | **1/1 PASS (`TOTAL missed=0 / 30`)** | `0` | Đã build lại test APK chuẩn sau stress |
| Codex Stress (`Pixel_8_Pro` API 36) | `--init-script "$new/stress.gradle"` `Review411Stress` | — | **1/1 PASS (`TOTAL missed=0 / 30`)** | `0` | Đã build lại test APK chuẩn sau stress |
| Instrumented (`Pixel_7a` API 35) | `:app:connectedDebugAndroidTest` | 41 | **44/44 PASS** | `0` | **+3 instrumented tests** (1 Room thật P2-01, 2 Compose+Room P2-02 & P3-01); có 1 lỗi trung gian đã sửa nguyên nhân gốc |
| Instrumented (`Pixel_8_Pro` API 36) | `:app:connectedDebugAndroidTest` | 41 | **44/44 PASS** | `0` | **+3 instrumented tests**, 0 lỗi trung gian |
| Live E2E + UI (`Pixel_7a` & `Pixel_8_Pro`) | Portrait/Landscape × font 1.0/1.5, giá `89k→97k`, `+`/`-`, ghi chú + IME, OOS, TC18 PID, TC05, TC28 | PASS | **PASS trên cả 2 AVD** (14 ảnh đã kiểm tra) | `0` | Khôi phục seed chuẩn + font/hướng màn hình |
| CodeGraph & Cleanup | `codegraph sync`, `codegraph cycles`, kiểm tra port/QEMU | 0 cycles | **0 cycles**, `PORTS=0`, `QEMU=0` | `0` | Đã xóa `database-debug.log`, `firebase-debug.log` |

---

## 4. Phân loại trạng thái nghiệm thu và đánh giá chuyển giai đoạn

### 4.1. Phân loại trạng thái
- **PASS:**
  - Sửa triệt để và kiểm chứng 4/4 phát hiện (**P2-01**, **P2-02**, **P2-03**, **P3-01**) cùng 1 lỗi race đa luồng `FoodRepositoryImpl` phát hiện trong quá trình kiểm thử thật.
  - Kiểm chứng hồi quy TC03–05, TC06–08, TC14, TC17/27 (tầng dữ liệu & guest UI), TC18 (process death có PID trước/sau trên cả 2 AVD), TC25 (tầng giỏ), TC28 (ảnh HTTPS `NETWORK` trên cả 2 AVD), giới hạn 1–99, badge `99+`, merge ghi chú, rollback, giảm/xóa khi offline, giá lẻ, phí giao, migration Room 1 → 2.
  - `Review411Stress` **0/30 missed** trên cả 2 AVD; Build Debug/Release, 107/107 JVM, 44/44 × 2 AVD, Lint 0 lỗi / 36 cảnh báo, Firebase/Node 100% PASS, 16/16 file bảo vệ `MATCH`, `ktfmt 0.54` đạt chuẩn.
- **PARTIAL:** Không có mục thuộc phạm vi Task 4.1.2 dừng ở mức một phần.
- **FAIL:** `0` mục thuộc phạm vi Task 4.1.2 (riêng probe gốc `CodexGuest411Extra.guestAppearsWhileQueuedForFirstOwner` dừng tại hook cũ `getOrCreateActiveGuestOwner` do đổi sang API nguyên tử `addItemToNewFirstGuestIfNone` và đã có test tương đương PASS ở cả JVM và Room thật).
- **BLOCKED:** Không có blocker.
- **NOT RUN (ngoài phạm vi Task 4.1.2 — chưa đánh dấu PASS):**
  - **E2E Firebase Authentication (đăng nhập / đăng xuất / chuyển tài khoản thật):** CHƯA CHẠY / chưa triển khai trong Task 4.1.2.
  - **Checkout / Đặt hàng / Thanh toán COD / Quản lý đơn hàng:** CHƯA CHẠY / chưa triển khai trong Task 4.1.2.

### 4.2. Đánh giá điều kiện chuyển sang Authentication vs Phát hành Production
1. **Điều kiện chuyển sang giai đoạn Authentication (Task tiếp theo): SẴN SÀNG (sau khi Codex duyệt Task 4.1.2).**
   - Cô lập phiên guest ở cả tầng Room transaction (P2-01), tầng bản nháp/SavedStateHandle Detail (P2-02), tầng xác minh liên tục RTDB→Room (P2-03) và tầng StateFlow khi resume trước/sau timeout (P3-01) đã được khép kín và có bộ regression test tự động đầy đủ; schema Room v2 cùng bảng `guest_sessions` và `guest_cart_merges` đã sẵn sàng cho luồng merge guest -> account khi tích hợp Firebase Auth.
2. **Khả năng phát hành Production hiện tại: CHƯA SẴN SÀNG.**
   - Ứng dụng mới hoàn thiện tầng thực đơn + giỏ hàng guest cục bộ; chưa có Firebase Authentication, phân quyền Roles, Checkout/COD, đơn hàng, Security Rules sản xuất triển khai thực tế và xác thực giá/tồn kho phía server khi chốt đơn.
