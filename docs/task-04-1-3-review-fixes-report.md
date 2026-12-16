# Báo cáo Task 4.1.3 — Cô lập bản nháp guest, hủy yêu cầu cũ và phục hồi giỏ hàng

- **Dự án:** `UILoveFoodApp` (`com.example.foodapp`)
- **Ngày hoàn thành:** 2026-12-16
- **`HEAD` cơ sở (bảo toàn, chưa commit/push):** `d7fa55f939b163c3d87953b2dee49a4fd277b8a4` + thay đổi working tree của Task 4.1–4.1.2
- **Thư mục bằng chứng:** [`docs/asset-review/task-04-1-3/`](asset-review/task-04-1-3/task-04-1-3-verification-evidence.md)

---

## Tóm tắt kết quả phân loại

| Hạng mục | Mức độ | Trạng thái | Ghi chú bằng chứng |
|---|---|---|---|
| **P2-01** — Rò rỉ bản nháp ghi chú giữa phiên guest | Medium | **PASS** | Trước sửa tái hiện FAIL ở `CodexGuest412` & `CodexRoom412` (`PRIVATE_A × 2` lọt vào giỏ B); sau sửa PASS 100% trên JVM, `Pixel_7a` API 35 và `Pixel_8_Pro` API 36 (cả 2 chiều & marker lỗi) |
| **P2-02** — Yêu cầu thêm/sửa món cũ vẫn ghi sau reconnect | Medium | **PASS** | Trước sửa tái hiện FAIL ở `CodexGuest412` (`verifyCount=1`, `[PRE_VERIFY]`) & `CodexPreVerify412` (`[Ít cay, PRE_VERIFY]`, epoch `0 → 3`); sau sửa PASS trên JVM + Room + RTDB Emulator thật ở cả 3 luồng (thêm, tăng, cập nhật giá) |
| **P3-01** — Nút Thử lại không đọc lại owner sau lần đọc đầu lỗi | Low | **PASS** | Trước sửa tái hiện FAIL ở `CodexGuest412` & `CodexRoom412` (`reads=1`, kẹt `ReadError`, badge `0`); sau sửa PASS trên JVM + Compose + Room thật (`reads=2`, giỏ B & badge `2` khôi phục, không nhân listener, không auto-retry) |
| **P3-02** — Test Compose P2-02 không ổn định trên API 36 | Low | **PASS** | Đã phân tích đầy đủ `android layout`, ảnh IME (`+` dịch lên `263 px`), phát hiện và sửa luôn lỗi đồng bộ `OutlinedTextField` + `collectAsStateWithLifecycle()` gây lỗi trung gian `run_05`/`run_08` (8/10); bản cuối đạt **10/10 PASS trên API 36**, **5/5 PASS trên API 35**, và **47/47 full suite trên cả hai AVD** |
| Hồi quy Firebase/Node, Build, Lint, Release & Live E2E | — | **PASS** | Validator `23/23`, Acceptance `18/18`, Node `57/57 × 2`, Harness `8/8`, JVM `113/113`, Lint `0` lỗi / `36` cảnh báo, Release APK sạch emulator, Live E2E + TC18 + TC05 + TC28 PASS trên cả hai AVD |
| `CodexGuest411Extra::guestAppearsWhileQueuedForFirstOwner` | — | **PASS (kỳ vọng lỗi điểm chặn cũ)** | Báo trung thực `exit=1` (`3/4` đạt; test thứ 4 dừng ở `CodexGuest411Extra.kt:83` vì điểm chặn cũ `getOrCreateActiveGuestOwner` đã chuyển sang `addItemToNewFirstGuestIfNone` từ 4.1.2 và PASS trong `CodexGuest412`) |

---

## 1. Bảng đối chiếu Trước / Sau theo 4 vấn đề

| ID | Mức độ | Hiện trạng trước sửa (đã tái hiện) | Nguyên nhân gốc đã xác minh | File / Hàm / Dòng đã sửa | Cách sửa | Phần chưa chắc chắn / giới hạn |
|---|---|---|---|---|---|---|
| **P2-01** | Medium | `CodexGuest412::staleSavedNoteReassignedToB` FAIL (`expected:<[]> but was:<[PRIVATE_A]>`); `CodexRoom412::rotatedDraftCrossesGuest` FAIL trên API 36 (`expected:<[(, 2)]> but was:<[(PRIVATE_A, 2)]>`) | Khi `FoodDetailViewModel` khôi phục từ `SavedStateHandle` chứa bản nháp của A (`PRIVATE_A`) lúc emission đầu của `observeActiveGuestOwner()` chưa về: B bấm tăng số lượng (`incrementQuantity`) chỉ ghi `KEY_QUANTITY=2` và đặt `userEditedBeforeOwnerResolved=true`, bỏ sót `KEY_NOTE` cũ (`PRIVATE_A`) trong handle. Khi owner B tới, `onActiveGuestOwnerObserved` thấy `userEditedBeforeOwnerResolved=true` nên gọi `persistDraftOwnerMarker(guestB)` — **gắn marker B đè lên `KEY_NOTE="PRIVATE_A"` cũ**! | `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt`: `updateNote` (L265), `incrementQuantity` (L283), `decrementQuantity` (L294), `onActiveGuestOwnerObserved` (L709), `extractPendingRestoredDraft` (L742), `scrubInvalidSavedDraft` (L766), `syncDraftToSavedState` (L792), `setQuantity` (L862), `setNote` (L868) | Thay `persistDraftOwnerMarker` bằng `syncDraftToSavedState(owner)` ghi nguyên tử đủ 4 khóa (`KEY_QUANTITY`, `KEY_NOTE`, `KEY_DRAFT_FOOD_ID` và chỉ ghi `KEY_DRAFT_OWNER_KEY` khi `hasConfirmedInitialOwner == true`, nếu chưa xác nhận thì xóa marker). Khi sửa trước lúc xác nhận owner (`incrementQuantity`/`decrementQuantity`/`updateNote` kể cả no-op `updateNote("")`), hủy `pendingRestoredDraft` và đồng bộ toàn bộ trạng thái bộ nhớ hiện tại xuống handle (xóa sạch trường cũ chưa sửa). `extractPendingRestoredDraft` bắt buộc có đủ cặp `ownerMarker` + `foodId` trùng khớp, nếu thiếu/sai thì `scrubInvalidSavedDraft()` ngay lập tức. | Các test `SavedStateHandle` mô phỏng lưu/tạo lại ViewModel (và xoay màn hình/recreation). Chưa có test tự động cho OS process death thật ở giữa màn hình Detail (đã kiểm chứng OS process death thật cho giỏ Room qua `am kill` trong TC18 trên cả hai AVD). |
| **P2-02** | Medium | `CodexGuest412::backgroundBeforeVerify` FAIL (`verifyCount=1`, `rows=[PRE_VERIFY]`); `CodexPreVerify412::beforeVerify` FAIL trên API 36 (`old epoch=0 vs new=3`, `expected:<[Ít cay]> but was:<[Ít cay, PRE_VERIFY]>`) | `FoodDetailViewModel.requestAddToCart()` chỉ bắt đầu kiểm tra `verificationEpoch` và `foodMutationEpoch` **sau khi** `verifyOrderableFoodForCart()` trả về. Khi thao tác bị chặn trước verify (ở `getActiveGuestOwner()` hoặc xếp hàng chờ `verifyMutex`), toàn bộ chu kỳ background → disconnect → foreground → `Verified(++gen)` diễn ra xong rồi `verifyOrderableFoodForCart()` mới chạy và cấp một `Verified` mới hợp lệ cho yêu cầu cũ! Tương tự ở `CartViewModel.incrementQuantity()`, `confirmUpdateItemPrice()` và hàng đợi `verifyMutex` trong `FoodRepositoryImpl.verifyOrderableFoodForCart()`. | `FoodDetailViewModel.kt`: `requestAddToCart` (L331); `FoodRepositoryImpl.kt`: `verifyOrderableFoodForCart` (L413, `epochAtRequest` L427); `CartViewModel.kt`: `incrementQuantity` (L133), `confirmUpdateItemPrice` (L528) | Gắn yêu cầu đồng bộ tại thời điểm nhận thao tác người dùng (`requestEpoch`, `requestFoodEpoch`, `requestSyncGen`) **trước** khi launch coroutine / đọc Room / chờ mutex. Kiểm tra lại tính liên tục ở 4 chốt: (1) đồng bộ ngay lúc nhấn, (2) sau `getActiveGuestOwner()` trước khi gọi `verifyOrderableFoodForCart()`, (3) bên trong `FoodRepositoryImpl.verifyOrderableFoodForCart()` capture `epochAtRequest` trước `verifyMutex.withLock` và hủy ngay nếu epoch/foreground/connection đã thay đổi trong lúc chờ khóa, (4) sau verify và bên trong `writeStillValid` của transaction Room. Không cấp hiệu lực mới cho yêu cầu cũ; luôn giải phóng cờ bận và không tự retry. | Không có phần mơ hồ trong luồng guest; vẫn giữ nguyên không mở Room transaction xuyên qua gọi mạng. |
| **P3-01** | Low | `CodexGuest412::retryInitialRead` FAIL (`Retry reads=1 state=ReadError expected:<2> but was:<0>`); `CodexRoom412::retryAfterFirstReadError` FAIL trên API 36 (`owner reads=1 after retry=ReadError expected:<2> but was:<0>`) | Trong `ObserveActiveGuestCartUseCase.observeCartStateVerifiedOnStart()`, khi `cartRepository.getActiveGuestOwner()` ném lỗi ở lần đọc đầu tiên, code phát `ActiveGuestCartState.ReadError` rồi `return@flow` — **kết thúc vĩnh viễn flow**. Sau đó người dùng bấm `Thử lại` (`retryCartRead()` → `retryTrigger.tryEmit(...)`) không thể khởi động lại bước xác minh owner ban đầu vì flow đã terminated! | `app/src/main/java/com/example/foodapp/domain/usecase/ObserveActiveGuestCartUseCase.kt`: `TaggedCartState` (L98), `OwnerVerificationReadFailedException` (L100), `observeCartStateVerifiedOnStart` (L133), `createTaggedCartStateFlow` (L206), `MappedStateFlow` (L284) | Bọc `observeCartStateVerifiedOnStart()` bằng `retryTrigger.flatMapLatest { triggerSeq -> flow { ... } }`. Khi `retry()` phát `triggerSeq` mới, `flatMapLatest` hủy nhánh cũ và chạy lại đầy đủ từ `getActiveGuestOwner()` trên cùng màn hình. Dùng chung một `taggedCartState` (`ResettingOnUnsubscribeStateFlow<TaggedCartState>`) kèm `MappedStateFlow` cho `cartState` (không nhân thêm Room listener), bỏ qua mọi cache có `tagged.triggerSeq < triggerSeq`, dùng ngoại lệ nội bộ `OwnerVerificationReadFailedException` để dừng ngay nhánh collect khi re-verify lỗi trong khi vẫn truyền nguyên `CancellationException` từ bên ngoài. | Độc lập hoàn toàn với `retryMenuSync()` và `retryStoreSettings()`; nhiều collector cùng nhận trạng thái phục hồi mà không tạo thêm collector Room. |
| **P3-02** | Low | Codex từng ghi nhận 1 lần FAIL tại dòng 761 (`expected:<2> but was:<1>`) trên API 36; 3/3 chạy lẻ & 1/1 full suite của Codex đạt. Trước sửa chúng tôi chạy 5/5 lẻ + 3/3 cả lớp đều PASS (không tái hiện nguyên lỗi `1 vs 2` trong 8 lượt đầu), nhưng đo trực tiếp chứng minh được 2 vấn đề đồng bộ thật. | (1) **Đo `android layout` + ảnh trên API 36:** `performTextInput("PRIVATE_A")` mở Gboard bất đồng bộ (`~312 ms`), làm `FooterSection.imePadding()` tăng `936 px` và `BringIntoView` đẩy nút `+` (`84 px / 28 dp`) dịch thẳng lên **263 px** (`y: 1242..1326 → 979..1063`), tạo cửa sổ race khiến `performClick()` trượt khi click ngay sau nhập text mà chưa đóng IME / chưa `performScrollTo()`. (2) **Lỗi ứng dụng + test phát hiện ở đợt trung gian (`run_05`, `run_08`):** `FoodDetailRoute` dùng `viewModel.note.collectAsStateWithLifecycle()` (chạy bất đồng bộ theo frame của `AndroidUiDispatcher.Main`) cấp cho `OutlinedTextField(value = note)`. Khi xóa focus ngay sau `performTextInput`, `OutlinedTextField` có thể chưa recompose xong `"PRIVATE_A"` và `onBlur` gọi `onValueChange("")` xóa ngược `detailVm.note` về `""`! | `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailScreen.kt` (L82); `app/src/androidTest/java/com/example/foodapp/feature/CartScreenAndNavigationComposeTest.kt`: `task412_p202` (L715), `task413_p201` (L925), `dismissImeAndWaitHidden` (L1173) | (1) **Sửa ở ứng dụng (`FoodDetailScreen.kt` L82):** đổi `viewModel.note.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)` để đồng bộ tức thì `StateFlow -> State<String>` trên Main thread (chống race khi `focusManager.clearFocus()` ở nút `Thêm vào giỏ` hoặc IME recompose). (2) **Sửa đồng bộ trong test (`CartScreenAndNavigationComposeTest.kt`):** chờ cả `detailVm.note.value` lẫn node UI `hasText(...)` + `waitForIdle()`, sau đó dùng `runOnIdle` + `WindowInsetsControllerCompat.hide(ime())` và chờ `WindowInsetsCompat.Type.ime()` ẩn hẳn (`!isVisible && bottom == 0`) + `waitForIdle()`, rồi `performScrollTo()` + `assertIsDisplayed()` + `assertIsEnabled()` + `performClick()` thật (không sleep, không retry click, không hạ assertion). | Vì lỗi gốc `expected:<2> but was:<1>` mang tính không xác định theo timing Gboard nên không tái hiện được lỗi đúng `2 vs 1` trong 8 lượt chẩn đoán trước sửa; tuy nhiên bằng chứng hình học (`263 px` shift) + lỗi trung gian `run_05`/`run_08` (2/10 FAIL) và kết quả cuối **10/10 PASS (API 36)** + **5/5 PASS (API 35)** chứng minh cả hai nguồn race đã được loại bỏ. |

---

## 2. Trình tự trạng thái chi tiết cho từng vấn đề (Nhánh từ chối & Nhánh hợp lệ sau đó)

### 2.1. P2-01 — Cô lập bản nháp guest qua `SavedStateHandle` & `FoodDetailViewModel`

#### A. Nhánh từ chối / dọn bản nháp cũ (Chiều 1: A có `PRIVATE_A`, B chỉ tăng số lượng trước khi owner xác nhận)

| Bước | Thao tác | Active Owner (Room) | `hasConfirmedInitialOwner` | UI State (`qty`, `note`) | `SavedStateHandle` (`qty`, `note`, `foodId`, `ownerKey`) | Room DB / Event |
|---:|---|---|---|---|---|---|
| 1 | Guest A mở Detail (`food_001`), nhập `"PRIVATE_A"` | `guest:A` | `true` | `(1, "PRIVATE_A")` | `(1, "PRIVATE_A", "food_001", "guest:A")` | Chưa ghi Room |
| 2 | Room đổi phiên `A → B` (`startNewGuestSession`); chụp handle của A để khôi phục Detail với emission owner bị trì hoãn | `guest:B` (chưa emit) | `false` | `(1, "")` (chưa lộ `PRIVATE_A` khi chưa xác nhận owner) | `(1, "PRIVATE_A", "food_001", "guest:A")` | `pendingRestoredDraft = (A, food_001, 1, "PRIVATE_A")` |
| 3 | B nhấn `+` (`incrementQuantity()`) trước khi owner B về | `guest:B` (chưa emit) | `false` | `(2, "")` | `(2, "", "food_001", <removed>)` — **`PRIVATE_A` bị xóa sạch ngay lập tức!** | `pendingRestoredDraft = null`, `userEditedBeforeOwnerResolved = true` |
| 4 | Emission đầu tiên `guest:B` về (`onActiveGuestOwnerObserved`) | `guest:B` | `false → true` | `(2, "")` | `(2, "", "food_001", "guest:B")` | Không có dữ liệu A trong handle |
| 5 | Tạo lại `FoodDetailViewModel` từ bản sao `SavedStateHandle` của bước 4 | `guest:B` | `true` | `(2, "")` | `(2, "", "food_001", "guest:B")` | Khôi phục đúng bản nháp hợp lệ của B |
| 6 | B nhấn `Thêm vào giỏ` | `guest:B` | `true` | `(2, "")` | `(2, "", "food_001", "guest:B")` | Room của B nhận đúng `("" to 2)`; phát đúng 1 `AddedToCart`; **0 rò rỉ `PRIVATE_A`** |

#### B. Nhánh chiều ngược & các biến thể đã kiểm chứng (Chiều 2 + Marker lỗi + Cùng owner + A → None → B)

| Kịch bản | Đầu vào handle / chuỗi sự kiện | Hành vi sau sửa | Kết quả Room / Handle |
|---|---|---|---|
| **Chiều 2 (A từng chọn `qty=5, note="PRIVATE_A_5"`, B chỉ nhập `"B_ONLY"` khi owner trễ)** | `updateNote("B_ONLY")` trước khi owner B về | Hủy `pendingRestoredDraft`, `syncDraftToSavedState` ghi `qty=1, note="B_ONLY"`, bỏ marker cũ; khi B về gắn `ownerKey=guest:B` | Sau recreation: `(1, "B_ONLY")`, Room B nhận `("B_ONLY" to 1)` (không lấy `qty=5` của A) |
| **No-op `updateNote("")` trước khi owner về** | Handle cũ có `note="PRIVATE_A"` | `updateNote("")` vẫn đánh dấu `userEditedBeforeOwnerResolved=true` và gọi `syncDraftToSavedState` xóa `KEY_NOTE` cũ | Handle sạch `""`, không gán `PRIVATE_A` cho B |
| **Marker thiếu / `foodId` sai** | `KEY_DRAFT_OWNER_KEY` bị thiếu hoặc `KEY_DRAFT_FOOD_ID != foodId` | `extractPendingRestoredDraft()` gọi `scrubInvalidSavedDraft()` ngay trong init | UI `(1, "")`, handle bị xóa sạch về mặc định |
| **Cùng owner A xoay màn hình (hợp lệ)** | `ownerKey == guest:A` và `foodId == "food_001"` | Khi emission đầu `guest:A` về và chưa chỉnh sửa mới, khôi phục đầy đủ `(qty, note)` của A | Giữ đúng bản nháp A |
| **A → không có phiên (`null`) → B** | Phiên A kết thúc (`null`), rồi tạo phiên B đầu tiên | Chuyển `A → null` reset bản nháp về `(1, "")` với `OWNER_NONE_MARKER`; sau đó `null → B` tiếp tục cô lập và xóa job/event/notice cũ | Zero rò rỉ xuyên chuỗi `A → null → B` |

---

### 2.2. P2-02 — Chặn yêu cầu ghi giỏ hàng cũ sau chu kỳ Background / Disconnect / Reconnect

#### A. Nhánh từ chối (Yêu cầu bị chặn trước `verifyOrderableFoodForCart` hoặc xếp hàng ở `verifyMutex`)

| Bước | Thao tác | Kết nối & `menuSyncState` | `verificationEpoch` / `foodMutationEpoch` | Số lần verify / ghi Room | Trạng thái bận & Notice UI | Room DB & Event |
|---:|---|---|---|---|---|---|
| 1 | Người dùng nhấn `Thêm vào giỏ` (`PRE_VERIFY`) / `+` / `Cập nhật giá` | Foreground, Connected, `Verified(gen=1)` | `reqEpoch=0`, `reqFoodEpoch=0` (chụp đồng bộ lúc nhấn) | `verify=0`, `write=0` | `isVerifying=true` | Đang dừng ở `getActiveGuestOwner()` (trước verify) hoặc xếp hàng tại `verifyMutex` |
| 2 | App vào background → ngắt mạng → quay lại foreground → RTDB đồng bộ lại `Verified(gen=2)` | `Verified(gen=1)` → `Unverified` → `Syncing` → `Verified(gen=2)` | `epoch: 0 → 3` (tăng ở background, disconnect, resync) | `verify=0`, `write=0` | Yêu cầu cũ vẫn đang treo | Giỏ Room hiện có `[Ít cay]` |
| 3 | Mở chặn `getActiveGuestOwner()` hoặc mở khóa `verifyMutex` | Foreground, Connected, `Verified(gen=2)` | So sánh `currentEpoch (3) != reqEpoch (0)` | **`verify=0` (nhánh pre-verify)** hoặc **hủy ngay trong mutex không mở resync mới**; **`write=0`** | `isVerifying=false`; hiển thị notice `detail_cart_blocked_unverified` (hoặc tương đương ở Cart) | **Room giữ nguyên `[Ít cay]`, KHÔNG có `PRE_VERIFY`**, 0 `AddedToCart`, không tự retry |

#### B. Nhánh thao tác hợp lệ sau đó & đồng thời trên hai món khác nhau

| Bước | Thao tác | `menuSyncState` & Epoch | Số lần verify / ghi Room | Room DB & Event |
|---:|---|---|---|---|
| 4 | Người dùng chủ động nhấn lại `Thêm vào giỏ` (`FRESH_RETRY`) / `+` / `Cập nhật giá` | Foreground, Connected, `Verified(gen=2)`, `reqEpoch=3` | `verify=1` (khớp `epoch=3`), `write=1` (kiểm tra `writeStillValid` ngay trong transaction Room) | Room cập nhật thành công đúng 1 lần (`[Ít cay, FRESH_RETRY]`); phát đúng 1 event thành công |
| 5 | Hai thao tác hợp lệ đồng thời trên `food_001` và `food_002` trong `CartViewModel` / `FoodRepositoryImpl` | `epoch` ổn định; mutation `food_001` không vô hiệu hóa `food_002` | Cả 2 verify qua `verifyMutex` tuần tự, cả 2 ghi Room đúng | Cả 2 dòng giỏ cập nhật độc lập và chính xác |

---

### 2.3. P3-01 — Khôi phục đọc owner khi bấm nút `Thử lại` sau lỗi lần đọc đầu

| Bước | Thao tác | `retryTrigger` (`triggerSeq`) | Số lần gọi `getActiveGuestOwner()` | `CartContentState` & Badge Home/Detail | Dữ liệu hiển thị & Room Listener |
|---:|---|---:|---:|---|---|
| 1 | Mở Cart / Home / Detail khi `getActiveGuestOwner()` ném `IllegalStateException` | `seq=0` | `1` (lỗi) | `ReadError`, `badge=0`, `dialogState=None` | Chỉ hiển thị trạng thái lỗi an toàn, không lộ dữ liệu guest cũ |
| 2 | Trigger recomposition trên UI ở trạng thái `ReadError` | `seq=0` | Vẫn **`1`** (không auto-retry) | `ReadError`, `badge=0` | Ổn định hoàn toàn |
| 3 | Người dùng bấm nút `Thử lại` (`retryCartRead()`) khi lỗi liên tiếp vẫn còn (test lỗi kép) | `seq=1` | `2` (vẫn lỗi) | Vẫn `ReadError`, `badge=0` | Không crash, sẵn sàng cho lượt thử tiếp theo |
| 4 | Người dùng bấm `Thử lại` lần tiếp theo (lúc này DB đã sẵn sàng, guest B có 2 món) | `seq=2` | `3` (hoặc `2` ở kịch bản 1 lỗi) — trả `guest:B` | `Content(guest:B)`, **`badge=2`** đồng bộ cả Cart, Home, Detail | Hiển thị giỏ B ngay trên màn hình hiện tại; số collector Room không tăng (nhờ dùng chung `taggedCartState` + `MappedStateFlow`); cache `triggerSeq` cũ bị loại bỏ |
| 5 | Thêm mới `B_LIVE_UPDATE` vào Room cho B (hoặc đổi owner `B → C` giữa hai lượt retry) | giữ nguyên | Cập nhật realtime qua Room Flow | `badge=3`, hiển thị `"Ghi chú: B_LIVE_UPDATE"` (hoặc chuyển sạch sang C) | Luồng Room sống liên tục sau phục hồi; hủy collector từ ngoài truyền nguyên `CancellationException` |

---

### 2.4. P3-02 — Ổn định kiểm thử Compose `task412_p202` trên API 36 & sửa đồng bộ `NoteInputSection`

| Giai đoạn | Trình tự sự kiện | Quan sát thực tế | Kết quả |
|---|---|---|---|
| **Trước sửa (Codex)** | `performTextInput("PRIVATE_A")` → `waitUntil { note == "PRIVATE_A" }` → `onNodeWithContentDescription("+").performClick()` | Gboard mở bất đồng bộ (~`312 ms`) làm `FooterSection.imePadding()` dịch lên `936 px` và đẩy nút `+` (`84 px` cao) lên **263 px** (`y: 1242..1326 → 979..1063`) | Codex ghi nhận 1 lần FAIL `expected:<2> but was:<1>` trên API 36 |
| **Thử nghiệm trung gian (Attempt 1)** | Thêm `runOnUiThread { currentFocus?.clearFocus() }; Espresso.closeSoftKeyboard()` ngay sau `waitUntil { detailVm.note.value == "PRIVATE_A" }` | `collectAsStateWithLifecycle()` mặc định chạy theo frame nên `clearFocus()` có thể kích `onBlur` trước khi `OutlinedTextField` recompose `"PRIVATE_A"`, gọi `onValueChange("")` xóa ngược `note` | **8/10 PASS, 2/10 FAIL** (`run_05`, `run_08`: `expected:<[PRIVATE_A]> but was:<[]>`) — XML giữ tại `xml/intermediate_p302_api36_attempt1/` |
| **Bản cuối (Final)** | (1) `FoodDetailScreen.kt` L82 dùng `collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)`; (2) Test chờ cả `detailVm.note.value` & `noteNode.assert(hasText(...))` + `waitForIdle()`, sau đó `runOnIdle` xóa focus & `WindowInsetsControllerCompat.hide(ime())`, chờ IME ẩn hẳn (`!isVisible && bottom == 0`) + `waitForIdle()`, kiểm tra note còn nguyên rồi `performScrollTo()` + `performClick()` trên nút `+` | Không còn race `OutlinedTextField` lẫn race dịch chuyển `263 px` bởi IME | **10/10 PASS trên API 36 (`Pixel_8_Pro`)** và **5/5 PASS trên API 35 (`Pixel_7a`)**, cùng **47/47 PASS** toàn suite trên cả hai AVD |

---

## 3. Công cụ, phiên bản, Android Skills & CodeGraph đã sử dụng thực tế

### 3.1. Phiên bản công cụ đã xác minh

| Công cụ | Phiên bản / Đường dẫn thực tế |
|---|---|
| Android CLI (`android`) | `version: 1.1.17123800`, `launcher_version: 1.0.16625370`, SDK `C:\Users\<redacted>\AppData\Local\Android\Sdk` |
| CodeGraph (`codegraph`) | `1.6.7` (index `125` files, `3,153` nodes, `8,685` edges; `0` circular imports) |
| JDK / Gradle / AGP / Kotlin | JDK `25.0.3` (Android Studio JBR), Gradle `9.6.0`, AGP `9.4.1`, Kotlin `2.2.10` |
| Compose BOM / Hilt / KSP / Room | Compose BOM `2026.09.00`, Hilt `2.59.2`, KSP `2.3.15`, Room `2.8.5` |
| Node.js / npm / Firebase CLI | Node `v24.22.2`, npm `11.19.1`, Firebase CLI `15.39.0` |
| Formatter (`ktfmt`) | `ktfmt 0.54` (`--kotlinlang-style`) |
| Git | `2.56.0.windows.2` |
| Android Emulator | `37.2.12.0` (`Pixel_7a` API 35 `1080×2400 @ 420dpi`, `Pixel_8_Pro` API 36 `1344×2992 @ 480dpi`) |

### 3.2. Android Skills đã đọc & áp dụng thực tế

| Skill | Đường dẫn `SKILL.md` | Quyết định kỹ thuật áp dụng trực tiếp |
|---|---|---|
| `android-cli` | `C:\Users\<redacted>\.gemini\config\skills\android-cli\SKILL.md` | Dùng `android info`, `android skills list/find`, `android sdk list`, `android emulator list`, `android install`, `android layout --flat --full`, `android screen capture`, `android analyze --analysis=basic,optimization`, `android docs search/fetch` và kiểm tra trực quan toàn bộ 16 ảnh PNG bằng `read_file`. |
| `testing-setup` | `C:\Users\<redacted>\.gemini\config\skills\testing-setup\SKILL.md` | Phân tầng đúng giữa JVM unit tests (fake + virtual time + `CompletableDeferred`), Room SQLite instrumented tests, RTDB Emulator SDK tests và Compose UI tests; không dùng `Thread.sleep` để che race condition. |
| `edge-to-edge` | `C:\Users\<redacted>\.gemini\config\skills\edge-to-edge\SKILL.md` | Phân tích chính xác cơ chế `WindowInsets.ime` / `FooterSection.imePadding()` trên API 35–36 và đồng bộ đóng bàn phím qua `WindowInsetsControllerCompat` + `ViewCompat.getRootWindowInsets`. |
| `adaptive` | `C:\Users\<redacted>\.gemini\config\skills\adaptive\SKILL.md` | Xác minh giao diện dọc/ngang với `font_scale` `1.0` và `1.5` trên hai mật độ màn hình khác nhau (`Pixel_7a` & `Pixel_8_Pro`), đảm bảo inline `CartSummaryBar` và dialog ghi chú đều thao tác được. |
| `jetpack-compose-performance` | `C:\Users\<redacted>\.gemini\config\skills\jetpack-compose-performance\SKILL.md` | Tra cứu kèm tài liệu chính thức `kb://android/develop/ui/compose/text/migrate-state-based` & `user-input` qua `android docs fetch`, từ đó phát hiện và xử lý độ trễ 1-frame của `collectAsStateWithLifecycle()` với `OutlinedTextField(value = note)` bằng `Dispatchers.Main.immediate`. |

### 3.3. CodeGraph & Android CLI thực chạy

- **CodeGraph (truyền đường dẫn tuyệt đối `C:/BACKUP/IdeaProjects/UILoveFoodApp` trước khi đọc source):**
  - `codegraph status "C:/BACKUP/IdeaProjects/UILoveFoodApp"` (`exit=0`)
  - `codegraph explore` khảo sát 10 symbol cốt lõi xuyên `FoodDetailRoute → FoodDetailViewModel → CartViewModel → ObserveActiveGuestCartUseCase → FoodRepositoryImpl → CartRepositoryImpl` (`exit=0`, `125` symbols across `8` files)
  - `codegraph sync "C:/BACKUP/IdeaProjects/UILoveFoodApp"` (`exit=0`)
  - `codegraph cycles "C:/BACKUP/IdeaProjects/UILoveFoodApp"` (`exit=0`, `[OK] No circular imports found`)
- **Android CLI thực chạy:** `android info`, `android skills list`, `android skills find testing`, `android skills find compose`, `android skills find room`, `android sdk list`, `android emulator list`, `android docs search`, `android docs fetch`, `android install`, `android layout --flat --full`, `android screen capture`, `android analyze --analysis=basic,optimization` (tất cả xác minh thực tế).

---

## 4. Danh sách file thay đổi, Diff riêng 4.1.3, SHA-256, Format, Lint & Release Audit

- **Diff riêng Task 4.1.3 so với snapshot đầu task:** [`docs/asset-review/task-04-1-3/task-04-1-3-diff.patch`](asset-review/task-04-1-3/task-04-1-3-diff.patch) (`127,799` bytes)
- **Bảng đối chiếu SHA-256 đầy đủ (`542` file baseline, `19/19` file được bảo vệ `MATCH`, `0` thay đổi ngoài dự kiến):** [`docs/asset-review/task-04-1-3/task-04-1-3-sha256-audit.md`](asset-review/task-04-1-3/task-04-1-3-sha256-audit.md)

### 4.1. Danh sách 11 file Kotlin đã sửa trong Task 4.1.3

| # | File | Vai trò | SHA-256 trước → sau (rút gọn 12 ký tự) |
|---:|---|---|---|
| 1 | `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt` | P2-01 + P2-02 | `9740558DBE52` → `9B12885EEDE0` |
| 2 | `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailScreen.kt` | P3-02 (`Dispatchers.Main.immediate` cho `note`) | `9F846758CC8C` → `CA0F0841DDCA` |
| 3 | `app/src/main/java/com/example/foodapp/data/repository/FoodRepositoryImpl.kt` | P2-02 (`epochAtRequest` trước `verifyMutex`) | `CB18AFC35AE2` → `618B025324F3` |
| 4 | `app/src/main/java/com/example/foodapp/feature/cart/CartViewModel.kt` | P2-02 (`incrementQuantity`, `confirmUpdateItemPrice`) | `5DE725B323CC` → `B30AC8681A1A` |
| 5 | `app/src/main/java/com/example/foodapp/domain/usecase/ObserveActiveGuestCartUseCase.kt` | P3-01 (`retryTrigger.flatMapLatest` + `TaggedCartState`) | `89D343BFFBF7` → `95F2123F2424` |
| 6 | `app/src/test/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModelTest.kt` | Regression P2-01 + P2-02 (JVM) | `968DEC7B106D` → `DB51CC23E9BD` |
| 7 | `app/src/test/java/com/example/foodapp/feature/cart/CartViewModelTest.kt` | Regression P2-02 + P3-01 (JVM) | `C0143DCF8113` → `F1119291F001` |
| 8 | `app/src/test/java/com/example/foodapp/data/repository/FoodRepositoryImplTest.kt` | Regression P2-02 mutex (JVM) | `4DBC1467E7A2` → `0A66F6F3CDC5` |
| 9 | `app/src/androidTest/java/com/example/foodapp/data/local/RoomCartInstrumentedTest.kt` | Siết rollback sau tạo phiên (callback `{ ++checkCount == 1 }`) | `A1CB32AF333D` → `F4286F8D8AA8` |
| 10 | `app/src/androidTest/java/com/example/foodapp/data/FirebaseSdkEmulatorIntegrationTest.kt` | Regression P2-02 trên Firebase SDK + RTDB Emulator thật | `75AF173B863F` → `0F367A1E1EAB` |
| 11 | `app/src/androidTest/java/com/example/foodapp/feature/CartScreenAndNavigationComposeTest.kt` | Sửa đồng bộ P3-02 + thêm Compose/Room regression P2-01 & P3-01 | `8E7B9ABDE493` → `2CD9B4C90B63` |

### 4.2. Format, Lint, Whitespace & Release APK Audit

- **Format (`ktfmt 0.54 --kotlinlang-style`):** chạy format và xác minh `--dry-run --set-exit-if-changed` trên đủ 11 file Kotlin ở trên → `exit=0`.
- **Lint (`:app:lintDebug`):** **0 errors / 36 warnings** (giữ nguyên mốc Task 4.1.2 `0/36`, không thêm cảnh báo mới).
- **Release APK Audit:**
  - Artifact: `app/build/outputs/apk/release/app-release-unsigned.apk` (`12,625,083` bytes), `mapping.txt` (`37,094,886` bytes).
  - `android analyze --analysis=basic,optimization`: `exit=0` (`Uncompressed Dex Size: 6.57 MB`, `Dex Heuristic Obfuscation: 66.44%`).
  - `BuildConfig` bản release chỉ chứa URL production (`FIREBASE_REALTIME_DATABASE_URL` production), **không** chứa `10.0.2.2`, `demo-uilovefoodapp`, `networkSecurityConfig` hay `usesCleartextTraffic` (`RELEASE_MANIFEST_FORBIDDEN_HITS=0`, DEX checks = `0`).

---

## 5. Tổng hợp kiểm thử (Trước sửa / Trung gian / Sau format cuối cùng)

Chi tiết từng tệp XML đã lọc và trích đoạn log nằm tại [`task-04-1-3-verification-evidence.md`](asset-review/task-04-1-3/task-04-1-3-verification-evidence.md).

| Giai đoạn | Lệnh / Bộ kiểm thử | Môi trường | Exit | Kết quả (Pass/Fail/Skip) | Ghi chú |
|---|---|---|---:|---|---|
| **Trước sửa** | `CodexGuest412` | JVM | `1` | 1 / 3 / 0 | Tái hiện đúng P2-01, P2-02, P3-01 |
| **Trước sửa** | `CodexRoom412` | `Pixel_8_Pro` API 36 | `1` | 0 / 2 / 0 | Tái hiện đúng P2-01 & P3-01 trên Room thật |
| **Trước sửa** | `CodexPreVerify412` | `Pixel_8_Pro` API 36 | `1` | 1 / 1 / 0 | Tái hiện đúng P2-02 (`PRE_VERIFY`, epoch `0→3`) |
| **Trung gian** | P3-02 Attempt 1 (10 lượt `--rerun`) | `Pixel_8_Pro` API 36 | `0`/`1` | **8 / 2 / 0** | `run_05` & `run_08` FAIL (`expected:<[PRIVATE_A]> but was:<[]>`) — giữ XML riêng tại `xml/intermediate_p302_api36_attempt1/` |
| **Cuối cùng** | `validate-seed.mjs --self-test` | Node (`v24.22.2`) | `0` | **23 / 0 / 0** | Khớp mốc 4.1.2 (`23`) |
| **Cuối cùng** | `verify-emulator-acceptance.mjs` | RTDB Emu `127.0.0.1:9120` | `0` | **18 / 0 / 0** | Khớp mốc 4.1.2 (`18`) |
| **Cuối cùng** | `node --test scripts/firebase/tests/*.test.mjs` (Lượt 1 & 2) | Cùng instance `9120` | `0` / `0` | **57 / 0 / 0** (×2) | Khớp mốc 4.1.2 (`57 × 2`) |
| **Cuối cùng** | `verify-review-findings.mjs` | Harness instance `63289` | `0` | **8 / 0 / 0** | Khớp mốc 4.1.2 (`8`) |
| **Cuối cùng** | `:app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebugAndroidTest` | Windows + JBR 25 | `0` | **113 / 0 / 0** | `+6` JVM tests mới so với mốc `107`; Lint `0` lỗi / `36` cảnh báo |
| **Cuối cùng** | `CodexGuest412` (ngoài repo) | JVM | `0` | **4 / 0 / 0** | Tất cả 4 probe đạt 100% |
| **Cuối cùng** | `CodexGuest41` (ngoài repo) | JVM | `0` | **3 / 0 / 0** | Giữ nguyên 3/3 đạt |
| **Cuối cùng** | `CodexGuest411Extra` (ngoài repo) | JVM | `1` | **3 / 1 / 0** | 3 test hợp lệ PASS; 1 test kỳ vọng lỗi điểm chặn cũ `getOrCreateActiveGuestOwner` (đã thay bằng `CodexGuest412`) |
| **Cuối cùng** | `CodexRoom412` / `CodexPreVerify412` / `Review411Stress` | `Pixel_7a` API 35 | `0` / `0` / `0` | **2/0**, **2/0**, **1/0 (`0/30` missed)** | Toàn bộ probe Android đạt 100% |
| **Cuối cùng** | P3-02 (`--rerun` × 5 lượt liên tiếp) | `Pixel_7a` API 35 | `0` × 5 | **5 / 5 PASS** | 5 XML mới với timestamp khác nhau |
| **Cuối cùng** | `:app:connectedDebugAndroidTest --rerun` | `Pixel_7a` API 35 | `0` | **47 / 0 / 0** | `+3` instrumented tests so với mốc `44` |
| **Cuối cùng** | Live E2E (Room + RTDB `10.0.2.2:9000` + TC18 + TC05 + TC28) | `Pixel_7a` API 35 | `0` | **PASS** (7 ảnh PNG) | TC18 `PID 9009 → '' → 9665`, TC05 `PID 9728`, TC28 `NETWORK https://www.gstatic.com` |
| **Cuối cùng** | `CodexRoom412` / `CodexPreVerify412` / `Review411Stress` | `Pixel_8_Pro` API 36 | `0` / `0` / `0` | **2/0**, **2/0**, **1/0 (`0/30` missed)** | Toàn bộ probe Android đạt 100% |
| **Cuối cùng** | P3-02 (`--rerun` × 10 lượt liên tiếp) | `Pixel_8_Pro` API 36 | `0` × 10 | **10 / 10 PASS** | 10 XML mới với timestamp khác nhau |
| **Cuối cùng** | `:app:connectedDebugAndroidTest --rerun` | `Pixel_8_Pro` API 36 | `0` | **47 / 0 / 0** | `+3` instrumented tests so với mốc `44` |
| **Cuối cùng** | Live E2E (Room + RTDB `10.0.2.2:9000` + TC18 + TC05 + TC28) | `Pixel_8_Pro` API 36 | `0` | **PASS** (7 ảnh PNG) | TC18 `PID 7405 → '' → 8038`, TC05 `PID 8088`, TC28 `NETWORK https://www.gstatic.com` |

### Giải thích chênh lệch số lượng test so với mốc Task 4.1.2

- **JVM Unit Tests (`107 → 113`, tăng `+6`):**
  - `FoodDetailViewModelTest` (`+2`): `task413_p201_delayedOwnerEditBeforeConfirmation_scrubsStaleSavedDraftBothDirectionsAndHandlesMalformedMarkers`, `task413_p202_addToCart_backgroundReconnectOrFoodBounceBeforeVerify_abortsWithoutVerifyAndAllowsFreshRetry`.
  - `CartViewModelTest` (`+3`): `task413_p202_incrementAndPriceUpdate_invalidatedBeforeOrDuringVerify_abortCleanlyAndAllowConcurrentDistinctFoods`, `task413_p301_initialOwnerReadError_retriesCleanlyAcrossConsecutiveErrorsOwnerSwitchAndMultipleCollectors`, `task413_p301_observeCartStateVerifiedOnStart_propagatesCancellationWithoutEmittingReadError`.
  - `FoodRepositoryImplTest` (`+1`): `task413_p202_verifyOrderableFoodForCart_invalidatedWhileQueuedOnMutex_abortsWithoutStartingNewResync_whileDistinctValidRequestsSucceed`.
- **Android Instrumented Tests (`44 → 47`, tăng `+3`):**
  - `FirebaseSdkEmulatorIntegrationTest` (`+1`): `task413_p202_realFirebaseSdk_backgroundReconnectBeforeVerify_abortsStaleAddAndAllowsFreshRetry`.
  - `CartScreenAndNavigationComposeTest` (`+2`): `task413_p201_realRoomCompose_rotatedDraftWithDelayedOwner_preservesGuestBEditWithoutLeakingGuestA`, `task413_p301_realRoomCompose_retryAfterInitialOwnerReadError_recoversCartBAndBadgeWithoutAutoRetry`.
  - Đồng thời tăng cường `RoomCartInstrumentedTest::task412_p201_...` (bổ sung nhánh rollback sau khi tạo phiên guest bằng callback `{ ++checkCount == 1 }`, xác minh `checks == 2`, `WriteAborted`, không có guest mồ côi và lần thêm mới `FRESH_AFTER_ROLLBACK` thành công).
- **Test ngoài repo (Codex probes):** tách riêng hoàn toàn khỏi số test cố định của repo; APK test cuối cùng được build lại sạch không gắn `--init-script`.

### Kiểm tra trực quan 16 ảnh bằng chứng

- Toàn bộ **16 ảnh PNG** (`2` ảnh chẩn đoán IME P3-02 + `7` ảnh E2E `Pixel_7a` API 35 + `7` ảnh E2E `Pixel_8_Pro` API 36) đã được mở xem trực tiếp: hiển thị rõ ràng, tiếng Việt có dấu chuẩn, không vỡ bố cục, `CartSummaryBar` cuộn nội tuyến đầy đủ ở ngang `font_scale=1.5`, dialog `Ghi chú cho món ăn` hiển thị đầy đủ ô nhập `It cay` và nút `Lưu ghi chú`.

---

## 6. Đánh giá sẵn sàng: Chuyển sang Authentication vs Phát hành Production

### 6.1. Điều kiện chuyển sang Task tiếp theo (Authentication — Task 5): **ĐẠT (READY)**

- Toàn bộ 4 vấn đề sau review 4.1.2 (`P2-01`, `P2-02`, `P3-01`, `P3-02`) đều có sửa nguyên nhân gốc, regression test cố định và bằng chứng PASS trên JVM + Room SQLite + RTDB Emulator + cả hai AVD API 35 & API 36.
- Cô lập dữ liệu guest qua `SavedStateHandle`, Room v2 (`MIGRATION_1_2`, `guest_sessions`, `cart_merge_receipts`), `ObserveActiveGuestCartUseCase` (reset-on-stop, retry phục hồi) và kiểm tra liên tục `verificationEpoch`/`foodMutationEpoch` đều vững vàng, sẵn sàng làm nền để tích hợp Firebase Authentication và merge giỏ hàng guest → user.
- Lưu ý: **không** suy diễn E2E Authentication/merge user thật từ bộ test guest hiện tại — các luồng đăng nhập, phân quyền và merge tài khoản sẽ cần bộ kiểm thử riêng ở Task 5.

### 6.2. Khả năng phát hành Production hiện tại: **CHƯA SẴN SÀNG (NOT READY FOR PRODUCTION)**

- Chưa triển khai Authentication, quản lý địa chỉ, Checkout/Order, lịch sử đơn hàng và vai trò quản trị theo kế hoạch tổng thể.
- Chưa deploy Firebase Security Rules mới và dữ liệu menu tiếng Việt lên môi trường production (đúng ràng buộc phạm vi Task 4.1.3).
- Bản release hiện ký `unsigned` phục vụ kiểm toán R8/BuildConfig/manifest; chưa ký keystore phát hành và chưa chạy kiểm thử thiết bị vật lý thật.
