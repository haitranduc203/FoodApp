# Báo cáo bàn giao Task 4.1.4 — Ngăn ghi bản nháp của guest A vào giỏ guest B

- **Dự án:** `UILoveFoodApp` (`com.example.foodapp`)
- **Mốc mã nguồn:** Git `HEAD` `d7fa55f939b163c3d87953b2dee49a4fd277b8a4` + toàn bộ thay đổi chưa commit tới Task 4.1.3 (được bảo toàn nguyên vẹn; không commit, không push, không deploy).
- **Trạng thái tổng thể:** **PASS** (đã sửa tận gốc cả hai kịch bản P2 của Codex 4.1.3, xử lý thêm race đa luồng `retry()` phát hiện trong kiểm thử Android, bổ sung regression test cố định JVM + Compose/Room SQLite, format chuẩn `ktfmt 0.54`, kiểm chứng đầy đủ trên Firebase RTDB Emulator thật và hai AVD `Pixel_7a` API 35 & `Pixel_8_Pro` API 36).
- **Gói bằng chứng & Diff:**
  - Thư mục bằng chứng: [docs/asset-review/task-04-1-4/](asset-review/task-04-1-4/)
  - Nhật ký kiểm chứng chi tiết: [task-04-1-4-verification-evidence.md](asset-review/task-04-1-4/task-04-1-4-verification-evidence.md)
  - Kiểm toán SHA-256 trước/sau: [task-04-1-4-sha256-audit.md](asset-review/task-04-1-4/task-04-1-4-sha256-audit.md)
  - Patch tương đối riêng Task 4.1.4 (`git apply --reverse --check` = `exit=0`): [task-04-1-4-diff.patch](asset-review/task-04-1-4/task-04-1-4-diff.patch)

---

## 1. Tóm tắt kết quả Trước / Sau theo từng kịch bản

| Mã / Kịch bản | Môi trường | Trước khi sửa (Baseline 4.1.3) | Sau khi sửa (Final 4.1.4) | Trạng thái |
|---|---|---|---|---|
| **Kịch bản 1:** Trì hoãn lần quan sát owner đầu tiên ở Food Detail (`PRIVATE_A_LIVE`, `qty=2`) | JVM (`CodexGuest413::editWhileOwnerPendingThenOwnerSwitches`) | **FAIL** tại assertion: giỏ B nhận `[(B, 1), (PRIVATE_A_LIVE, 2)]` ([before XML](asset-review/task-04-1-4/xml/before/TEST-com.example.foodapp.feature.cart.CodexGuest413.xml)) | **PASS** nguyên bản (`CodexGuest413` 1/2 PASS) + test cố định `FoodDetailViewModelTest#task414_delayedFirstOwnerObservation_*` **PASS** ([final XML](asset-review/task-04-1-4/xml/final_jvm/codex_jvm/CodexGuest413_TEST-com.example.foodapp.feature.cart.CodexGuest413.xml)) | **PASS** |
| **Kịch bản 1 (Compose + Room SQLite thật):** Nhập sớm khi chờ owner đầu tiên, đổi A → B và đổi B → C cùng badge (`3 == 3`) | `Pixel_7a` API 35 & `Pixel_8_Pro` API 36 | `CodexRoom413::freshEditWithDelayedFirstOwner` **FAIL** tại L271: `rows=[(B, 1), (PRIVATE_A_LIVE, 2)]` ([API 35](asset-review/task-04-1-4/xml/before/CodexRoom413_api35_before.xml) / [API 36](asset-review/task-04-1-4/xml/before/CodexRoom413_api36_before.xml)) | Test cố định `CartScreenAndNavigationComposeTest#task414_realRoomCompose_delayedFirstOwnerAndSameBadgeSwitch_neverLeaksDraftToNextGuest` **PASS** trên cả API 35 & API 36 (chặn ghi khi Pending, xóa sạch khi B xác nhận, reset đúng khi cùng badge `3 -> 3`). *(Kết quả gốc `CodexRoom413` xem mục 5)* | **PASS** |
| **Kịch bản 2:** Lần quan sát owner đầu tiên ném ngoại lệ (`PRIVATE_A_ERROR`, `qty=2`) rồi đổi A → B | JVM (`FoodDetailViewModelTest#task414_failedFirstOwnerObservation_*`) | `CodexGuest413::firstDetailObservationFailsThenOwnerSwitches` **FAIL** tại assertion: `rows=[(B, 1), (PRIVATE_A_ERROR, 2)]` | Test cố định JVM **PASS** (đồng bộ `ReadError` cho cả Detail và collector thứ 2, chặn ghi, không gọi `startNewGuestSession()`, phục hồi sạch sau `retryCartSession()` với đúng `2` subscription, không nuốt `CancellationException`). *(Kết quả gốc `CodexGuest413` xem mục 5)* | **PASS** |
| **Kịch bản 2 (Compose + Room SQLite thật):** Lỗi quan sát đầu tiên, recomposition không auto-retry, nhấn Thử lại trên Detail để phục hồi B | `Pixel_7a` API 35 & `Pixel_8_Pro` API 36 | `CodexRoom413::freshEditWithFailedFirstObservation` **FAIL** tại L271: `rows=[(B, 1), (PRIVATE_A_ERROR, 2)]` | Test cố định `CartScreenAndNavigationComposeTest#task414_realRoomCompose_failedFirstObservation_blocksWriteAndRecoversOnDetailRetryWithoutMultiplyingListeners` **PASS** trên cả API 35 & API 36 (`subscriptions: 1 -> 2`, `0` rò rỉ, B thêm `B_RECOVERED` thành công). | **PASS** |
| **Race đa luồng phát hiện thêm:** `retry()` làm `activeCollectors` rơi `2 -> 0 -> 1` và nhân đôi subscription Room (`2 -> 3`) | `Pixel_7a` API 35 & `Pixel_8_Pro` API 36 | Lỗi trung gian `expected:<2> but was:<3>` ([intermediate XML](asset-review/task-04-1-4/xml/intermediate/api35_retry_bounce.xml)) | Đã sửa tận gốc trong `ObserveActiveGuestCartUseCase.observeCartStateVerifiedOnStart()` bằng `channelFlow` + `bridgeJob` liên tục; xác minh `subscriptions == 2` trên JVM, API 35 và API 36. | **PASS** |

---

## 2. Phân tích nguyên nhân gốc & Quyết định thiết kế

### 2.1. Hai nguyên nhân gốc trong Task 4.1.3

1. **Hai nguồn quan sát owner tách biệt + nuốt lỗi âm thầm (`FoodDetailViewModel.kt` cũ dòng 126–143):**
   - `cartBadgeCount` đọc từ `@Singleton ObserveActiveGuestCartUseCase.observeCartStateVerifiedOnStart()`, nhưng `init` của `FoodDetailViewModel` lại mở thêm một luồng `cartRepository.observeActiveGuestOwner()` thứ hai kèm `.catch { /* swallow */ }`.
   - Khi luồng thứ hai chậm hơn luồng badge, hoặc ném ngoại lệ một lần rồi kết thúc âm thầm, badge đã phản ánh guest B (`badge = 1`) nhưng Detail không hề nhận biết việc chuyển phiên A → B.
2. **Gán mù quáng dữ liệu nhập sớm cho owner đầu tiên trả về (`FoodDetailViewModel.kt` cũ dòng 265–304, 709–739):**
   - Biến `userEditedBeforeOwnerResolved = true` cho phép bản nháp mới nhập khi `hasResolvedInitialOwner == false` (chưa xác định được owner) được giữ lại và gắn nhãn `ownerMarker` của **bất kỳ owner đầu tiên nào** trả về sau đó (trong cả hai kịch bản là guest B), khiến thao tác nhấn Thêm vào giỏ của B ghi thẳng `PRIVATE_A_LIVE × 2` hoặc `PRIVATE_A_ERROR × 2` vào Room của B.
   - Đồng thời, `requestAddToCart()` chỉ dựa vào lần đọc đơn lẻ `getActiveGuestOwner()` mà không đối chiếu quyền sở hữu đã xác minh của bản nháp (`DraftOwnership`).

### 2.2. Lựa chọn thiết kế: Hợp nhất một nguồn sự thật + Máy trạng thái sở hữu bản nháp

Thay vì giữ listener thứ hai hoặc chắp vá theo thứ tự subscription, giải pháp nhỏ gọn và chặt chẽ nhất gồm 3 điểm:

1. **Một nguồn sự thật duy nhất cho phiên guest (`ObserveActiveGuestCartUseCase`):**
   - Xóa hoàn toàn lời gọi `cartRepository.observeActiveGuestOwner().catch { }` trong `FoodDetailViewModel.init`.
   - `FoodDetailViewModel.init` thu thập trực tiếp `observeActiveGuestCartUseCase.observeCartStateVerifiedOnStart()` (đã có sẵn `@Singleton` + xác minh owner sống bằng `getActiveGuestOwner()` + phát `Loading(newOwner)` ngay khi đổi phiên).
   - `cartBadgeCount` vẫn map từ chính `observeActiveGuestCartUseCase.observeCartStateVerifiedOnStart().map { it.badgeQuantity }.stateInResettingOnStop(...)` để bảo toàn hành vi reset badge khi stop collector và không phát lại giá trị cũ; cả hai cùng chia sẻ một subscription Room duy nhất qua `taggedCartState`.
   - Trong `ObserveActiveGuestCartUseCase.observeCartStateVerifiedOnStart()`, thay `retryTrigger.flatMapLatest { flow { ... taggedCartState.collect ... } }` bằng `channelFlow` giữ một `bridgeJob` duy nhất gắn liên tục với `taggedCartState` trong suốt `retryTrigger.collectLatest`, ngăn hiện tượng `activeCollectors` rơi tạm về `0` khi `retry()` trên nhiều luồng.
2. **Tách rõ 4 trạng thái phiên và 2 trạng thái quyền sở hữu bản nháp trong `FoodDetailViewModel`:**
   - `DraftOwnerState`: `Pending` (đang xác định), `ReadError` (lỗi đọc Room), `Confirmed(null)` (đã xác nhận chưa có guest nào), `Confirmed(guest)` (đã xác nhận guest cụ thể). Không bao giờ suy diễn owner từ số badge.
   - `DraftOwnership`: `Unconfirmed` vs `Confirmed(owner)`.
   - Khi đang `Pending` hoặc `ReadError`: người dùng vẫn thao tác bình thường (không khóa toàn bộ màn hình Detail), nhưng mọi chỉnh sửa chỉ lưu tạm với `DraftOwnership.Unconfirmed` và xóa `KEY_DRAFT_OWNER_KEY` khỏi `SavedStateHandle`.
   - Khi `requestAddToCart()` được gọi:
     - Nếu `ReadError` → chặn ghi, hiện `R.string.detail_cart_storage_error`.
     - Nếu `Pending` → chặn ghi, dọn sạch bản nháp `Unconfirmed`, hiện `R.string.detail_cart_session_changed`.
     - Nếu `Confirmed(owner)` nhưng `draftOwnershipRef != Confirmed(owner)` → chặn ghi, reset về mặc định cho `owner`.
     - Đối chiếu `expectedOwner == ownerBeforeVerify == ownerAfterVerify`, `isCurrentConfirmedOwner(expectedOwner)` và `draftOwnershipRef == Confirmed(expectedOwner)` ở trước verify, sau verify và bên trong lambda `writeStillValid` truyền vào transaction Room (không giữ transaction Room khi chờ mạng Firebase).
   - Khi owner đầu tiên xác nhận (`onConfirmedOwnerObserved`): nếu `userEditedWhileUnconfirmed` hoặc bản nháp đang `Unconfirmed` với `qty != 1 || note.isNotEmpty()`, bản nháp chưa xác minh bị **loại bỏ sạch** (không bao giờ gán mù quáng cho owner đầu tiên). Ngược lại, nếu chỉ có bản nháp hợp lệ từ `SavedStateHandle` khớp đúng `(ownerMarker, foodId)` (vd. xoay màn hình cùng owner) thì vẫn khôi phục nguyên vẹn.
   - Khi `previousOwner != incomingOwner` (kể cả hai guest có badge bằng nhau, hay `A -> null -> B`): hủy `activeAddToCartJob`, rút sạch `_events`, xóa `confirmedCartLinePrice`, `_addToCartNotice`, reset in-memory (`qty=1`, `note=""`) và ghi đè `SavedStateHandle` với `incomingOwner`.
3. **Đường phục hồi lỗi đọc phiên ngay trên màn hình Food Detail:**
   - Khi `ActiveGuestCartState.ReadError` đến: `FoodDetailViewModel` đặt `_isCartSessionError = true`, chuyển `draftOwnerStateRef = ReadError`, hủy job ghi đang chạy, rút event, reset bản nháp và xóa `KEY_DRAFT_OWNER_KEY`.
   - `FoodDetailScreen` hiển thị `CartSessionErrorBanner` (không che nội dung món, dùng lại `R.string.cart_error_read_db` & `R.string.action_retry`, tag `"detail_retry_cart_session"`) nối tới `viewModel::retryCartSession()`, gọi thẳng `observeActiveGuestCartUseCase.retry()` mà không gọi `startNewGuestSession()`, không nuốt `CancellationException`, không auto-retry khi recompose.

---

## 3. Chi tiết file, hàm và dòng đã thay đổi

Toàn bộ Task 4.1.4 chỉ chỉnh đúng **5 file Kotlin** (xác minh `0` drift ngoài phạm vi trên `626` file baseline ở [task-04-1-4-sha256-audit.md](asset-review/task-04-1-4/task-04-1-4-sha256-audit.md)):

| File | Hàm / Thành phần & Dòng | Mục đích thay đổi |
|---|---|---|
| [FoodDetailViewModel.kt](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt) | `DraftOwnerState`, `DraftOwnership` (`L83-L95`); `isCartSessionError` & refs (`L127-L142`); `init` (`L144-L150`); `selectFoodId`, `updateNote`, `applyQuantityEdit` (`L270-L360`); `requestAddToCart` (`L388-L683`); `retryCartSession` (`L807-L810`); `onCartSessionStateObserved` & `onConfirmedOwnerObserved` (`L824-L919`); `syncUnconfirmedDraftToSavedState` (`L979-L984`) | Hợp nhất nguồn quan sát owner về `ObserveActiveGuestCartUseCase`; chặn ghi & loại bỏ bản nháp `Unconfirmed`; đối chiếu `DraftOwnership` trước và trong transaction ghi; xử lý `ReadError` + `retryCartSession()`; bảo toàn atomic first-guest add (`isExecutingAtomicFirstAdd` + `pendingCartStateDuringFirstAdd`). |
| [FoodDetailScreen.kt](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailScreen.kt) | `FoodDetailRoute` (`L86`, `L141-L143`); `FoodDetailScreen` (`L169-L171`, `L314-L319`); `CartSessionErrorBanner` (`L491-L526`) | Thu thập `isCartSessionError` và hiển thị banner kèm nút Thử lại độc lập ngay trên Food Detail. |
| [ObserveActiveGuestCartUseCase.kt](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/domain/usecase/ObserveActiveGuestCartUseCase.kt) | `observeCartStateVerifiedOnStart()` (`L135-L216`) | Giữ một `bridgeJob` liên tục nối tới `taggedCartState` qua `channelFlow` trong suốt `retryTrigger.collectLatest`, sửa lỗi đa luồng rơi `activeCollectors` về `0` làm nhân thêm listener Room khi retry. |
| [FoodDetailViewModelTest.kt](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/test/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModelTest.kt) | `createDetailViewModel` (thêm tham số `observeActiveGuestCartUseCase` tùy chọn); cập nhật `task413_p201_*` (`L1640-L1871`) truyền `sharedObserver` tin cậy; bổ sung 3 test cố định `task414_delayedFirstOwnerObservation_*` (`L1987-L2106`), `task414_failedFirstOwnerObservation_*` (`L2109-L2265`), `task414_sameBadgeGuestSwitch_andANullB_andLateSameOwnerEmission_andMidWriteSwitch` (`L2268-L2375`) | Phủ đầy đủ: chỉnh sửa sớm khi Pending, lỗi đầu tiên + retry + 2 collector + `CancellationException`, đổi guest cùng badge (`2 == 2`), `A -> null -> B`, re-emission muộn cùng owner, đổi phiên giữa lúc chờ ghi, tạo giỏ đầu tiên khi đã xác nhận `null`. |
| [CartScreenAndNavigationComposeTest.kt](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/androidTest/java/com/example/foodapp/feature/CartScreenAndNavigationComposeTest.kt) | `task414_realRoomCompose_delayedFirstOwnerAndSameBadgeSwitch_neverLeaksDraftToNextGuest` (`L1176-L1354`); `task414_realRoomCompose_failedFirstObservation_blocksWriteAndRecoversOnDetailRetryWithoutMultiplyingListeners` (`L1357-L1513`) | Kiểm thử thật qua Compose UI + Room SQLite cho cả 2 kịch bản Codex 4.1.3, thêm cùng badge `3 -> 3`, recomposition không auto-retry, và phục hồi sau nút Thử lại với đúng `2` subscription. |

---

## 4. Trình tự trạng thái Owner, UI và Room trong các ca trọng tâm

### 4.1. Ca trì hoãn owner đầu tiên & đổi phiên A → B (kể cả cùng badge)
1. Mở Detail khi `observeActiveGuestOwner()` bị giữ trên `CompletableDeferred`: `draftOwnerState = Pending`, `draftOwnership = Unconfirmed`, `cartBadgeCount = 0`, `KEY_DRAFT_OWNER_KEY = null`.
2. Người dùng nhập `PRIVATE_A_LIVE`, tăng `qty = 2`: UI nhận thao tác, `userEditedWhileUnconfirmed = true`, `draftOwnership = Unconfirmed`, `KEY_DRAFT_OWNER_KEY` vẫn bị xóa.
3. Nếu nhấn Thêm khi còn `Pending`: `requestAddToCart()` chặn ngay, xóa nháp về `("", 1)`, hiện `detail_cart_session_changed`, **0 thao tác ghi Room**.
4. Room đổi `A (A × 2)` → `B (B × 1)` rồi mở chốt chặn: `ObserveActiveGuestCartUseCase` phát `Loading(B)` → `Ready(B, badge=1)`. `onConfirmedOwnerObserved(B)` thấy `userEditedWhileUnconfirmed == true` → **xóa sạch `PRIVATE_A_LIVE` và `qty=2`**, đặt `draftOwnerState = Confirmed(B)`, `draftOwnership = Confirmed(B)`, `KEY_DRAFT_OWNER_KEY = B`, UI hiển thị `("", 1)` và `badge = 1`. Room của B vẫn chỉ có `[(B, 1)]`.
5. B nhấn Thêm với nháp sạch → Room của B nhận `[("B", 1), ("", 1)]`. B nhập `"B_VALID_NOTE"` rồi Thêm → thành công đúng 1 lần.
6. Khi B (`badge=3`) đã nhập nháp mới và Room chuyển sang C cũng có `badge=3`: `previousOwner (B) != incomingOwner (C)` → reset sạch `("", 1)` dù `badge` giữ nguyên `3`, Room C chỉ nhận nháp mới của C.

### 4.2. Ca lỗi quan sát đầu tiên → Phục hồi qua nút Thử lại
1. Subscription #1 ném ngoại lệ: `ObserveActiveGuestCartUseCase` bắt lỗi (trừ `CancellationException`), phát `ReadError` đến cả `FoodDetailViewModel.init` và `cartBadgeCount` (cùng mọi collector khác).
2. `FoodDetailViewModel` đặt `isCartSessionError = true`, `draftOwnerState = ReadError`, `badge = 0`, hiển thị `CartSessionErrorBanner` có nút Thử lại. Recomposition không tăng `subscriptions` (giữ `1`), `startNewGuestSession()` = `0`.
3. Nhập `PRIVATE_A_ERROR`, `qty = 2` và nhấn Thêm: `requestAddToCart()` chặn ngay với `detail_cart_storage_error`, Room A giữ nguyên `[(A, 2)]`.
4. Room chuyển `A -> B (B × 1)`. Người dùng nhấn nút Thử lại (`detail_retry_cart_session`): `retryCartSession()` → `observeActiveGuestCartUseCase.retry()` tạo đúng 1 subscription mới (`subscriptions: 1 -> 2`), xác minh owner B, ẩn banner lỗi, xóa `PRIVATE_A_ERROR`, đặt `badge = 1`, `KEY_DRAFT_OWNER_KEY = B`.
5. B nhập `"B_RECOVERED"` và nhấn Thêm → Room B nhận `[("B", 1), ("B_RECOVERED", 1)]`, `subscriptions` giữ nguyên `2`.

---

## 5. Giải thích trung thực về kết quả gốc `CodexGuest413` và `CodexRoom413`

Theo đúng yêu cầu mục 4 của prompt Task 4.1.4 (không sửa ZIP, không đổi thứ tự listener chỉ để qua test, báo riêng kết quả gốc và bổ sung test tương đương theo kiến trúc mới):

- **Vì sao thay đổi kiến trúc:** Các probe `CodexGuest413` và `CodexRoom413` giả định `FoodDetailViewModel` tạo **2 subscription `observeActiveGuestOwner()` riêng biệt** (subscription #1 là listener riêng của Detail bị chặn hoặc ném lỗi; subscription #2 là `ObserveActiveGuestCartUseCase` vẫn chạy ngầm để đẩy `cartBadgeCount == 2`). Việc giữ 2 listener tách biệt chính là nguyên nhân gốc gây lệch pha owner giữa Detail và badge.
- **Kết quả chạy nguyên bản các probe Codex 4.1.3 sau sửa:**
  - `CodexGuest413`: `exit=1`, **1/2 PASS** — `editWhileOwnerPendingThenOwnerSwitches` **PASS** (hết hoàn toàn rò rỉ); `firstDetailObservationFailsThenOwnerSwitches` dừng ở dòng precondition `check(vm.cartBadgeCount.value == 2)` (`CodexGuest413.kt:121`) trước khi tới bước nhập ghi chú, bởi vì subscription #1 duy nhất bị lỗi đã đưa cả `cartBadgeCount` về `0` (`ReadError`) một cách nhất quán thay vì hiển thị `badge = 2` giả tạo.
  - `CodexRoom413` (`Pixel_7a` API 35 & `Pixel_8_Pro` API 36): `exit=1`, **0/2 mỗi máy** — cả hai test dừng ở dòng precondition `waitUntil(8000) { vm.cartBadgeCount.value == 2 }` (`CodexRoom413.kt:244`) vì cùng lý do đơn-listener: chặn hoặc ném lỗi ở subscription #1 duy nhất làm badge giữ an toàn ở `0` (không bao giờ để badge trôi sang trạng thái khác với Detail).
- **Chứng minh đầy đủ đường từ chối lẫn đường hợp lệ:** Cả hai đường (từ chối ghi & xóa nháp `Unconfirmed`, đồng thời cho phép B chỉnh sửa hợp lệ khi nguồn tin cậy xác nhận B kể cả khi một luồng phụ khác bị chậm, cũng như phục hồi qua nút Thử lại sau lỗi) đều đã được kiểm chứng **PASS 100%** trong `FoodDetailViewModelTest` (`task413_p201_*`, `task414_*`) và `CartScreenAndNavigationComposeTest` (`task413_p201_*`, `task414_*`) trên Room SQLite + Compose thật ở cả API 35 và API 36.
- **Tương thích với các bộ Codex cũ:** `CodexGuest41` **3/3 PASS**, `CodexGuest412` **4/4 PASS**, `CodexRoom412` **2/2 PASS** (cả 2 AVD), `CodexPreVerify412` **2/2 PASS** (cả 2 AVD), `Review411Stress` **1/1 PASS** (30/30 cập nhật giá trên cả 2 AVD). Riêng `CodexGuest411Extra` đạt **3/4 PASS** (ca `guestAppearsWhileQueuedForFirstOwner` lỗi ở precondition hook `getOrCreateActiveGuestOwner` đã lỗi thời từ Task 4.1.2, được thay bằng `addItemToNewFirstGuestIfNone` đã PASS trong `CodexGuest412`).

---

## 6. Công cụ, Skills, CodeGraph & Tổng hợp kiểm chứng cuối

### 6.1. Công cụ bắt buộc đã sử dụng thực tế
- **CodeGraph (`1.6.7`):** Gọi `codegraph status`, `codegraph explore` với đường dẫn tuyệt đối `C:/BACKUP/IdeaProjects/UILoveFoodApp` trước khi đọc source (`84` symbols trên `FoodDetailRoute`/`FoodDetailViewModel`/`ObserveActiveGuestCartUseCase`/`CartRepositoryImpl`, `47` symbols trên `CartDao`); sau khi sửa chạy `codegraph sync` (`exit=0`) và `codegraph cycles` (`exit=0`, `0` vòng phụ thuộc).
- **Android CLI (`1.1.17123800`):** Thực thi `android info`, `android skills list`, `android skills find testing/compose/room`, `android sdk list`, `android emulator list`, `android analyze --analysis=basic,optimization` (`exit=0`), `android install`, `android layout --flat --full`, `android screen capture` trên cả `Pixel_7a` (API 35) và `Pixel_8_Pro` (API 36).
- **Android Skills:** Đã đọc trực tiếp và áp dụng `android-cli` (`SKILL.md`) và `testing-setup` (`SKILL.md`).

### 6.2. Bảng kết quả kiểm chứng cuối sau `ktfmt 0.54` (Tách biệt loại kiểm thử)

| Nhóm kiểm chứng | Loại môi trường | Số lượng & Kết quả | Trạng thái |
|---|---|---|---|
| `ktfmt 0.54 --dry-run --set-exit-if-changed` (5 file) | Static format check | `exit=0` (5/5) | **PASS** |
| `:app:assembleDebug` & `:app:assembleRelease` | Gradle build + R8 | `exit=0`, Release APK `12.63 MB`, `mapping.txt` `37.09 MB`, `0` forbidden manifest hits | **PASS** |
| `:app:testDebugUnitTest --rerun` | JVM Unit (Fake repos + TestDispatcher) | **116/116 PASS** (`0` fail/err/skip; tăng `+3` so với mốc `113/113`) | **PASS** |
| `:app:lintDebug` | Android Lint | **0 lỗi / 36 cảnh báo** (giữ nguyên mốc 4.1.3) | **PASS** |
| Firebase/Node suite cô lập (port `9120` & `55848`) | Firebase RTDB Emulator thật + Node | Validator **23/23**, Acceptance **18/18**, Node **57/57 × 2**, Harness **8/8** | **PASS** |
| `:app:connectedDebugAndroidTest --rerun` (`Pixel_7a` API 35) | Room SQLite thật + Compose + RTDB Emulator thật | **49/49 PASS** (`6` suites, `0` fail/err/skip; tăng `+2` so với mốc `47/47`) | **PASS** |
| `:app:connectedDebugAndroidTest --rerun` (`Pixel_8_Pro` API 36) | Room SQLite thật + Compose + RTDB Emulator thật | **49/49 PASS** (`6` suites, `0` fail/err/skip; tăng `+2` so với mốc `47/47`) | **PASS** |
| Lặp P3-02 (`task412_p202`, `--rerun`) | Room SQLite thật + Compose + IME thật | **5/5 PASS** trên API 35; **10/10 PASS** liên tục trên API 36 (sau khi tách riêng batch trung gian có 1 lỗi ADB daemon `tests=0`) | **PASS** |
| E2E thực tế + TC18 + TC05 + TC28 + Giao diện ngang/font 1.5x | Ứng dụng thật + RTDB Emulator thật + Android CLI (`install`, `layout`, `screen capture`) | **PASS** trên cả `Pixel_7a` (7 PNG) & `Pixel_8_Pro` (7 PNG); đã mở xem trực tiếp toàn bộ **14 ảnh**, không cắt chữ/chồng lấn; TC18 giữ nguyên Room qua process kill; TC28 log `NETWORK`/`DISK`/`MEMORY_CACHE` từ `https://www.gstatic.com` | **PASS** |
| Kiểm tra vệ sinh Git & Diff | `git diff --check` & `git apply --reverse --check` | `exit=0` cả hai; patch dùng đường dẫn tương đối `a/app/...`, `b/app/...`; `0` cảnh báo; `0` cổng/tiến trình sót (`PORTS_LEFT=0`, `QEMU_LEFT=0`) | **PASS** |
| Firebase Auth thật / Checkout / Production deploy | Ngoài phạm vi Task 4.1.4 | Chưa triển khai & không chạy trong Task 4.1.4 | **NOT RUN** (out of scope) |

---

## 7. Hạn chế, Lỗi trung gian & Đánh giá sẵn sàng

### 7.1. Lỗi trung gian đã ghi nhận trung thực
- **Trung gian #1:** Lần chạy instrumented đầu tiên trên `Pixel_7a` API 35 bắt được lỗi `expected:<2> but was:<3>` trong `task414_realRoomCompose_failedFirstObservation_*` do nhịp `activeCollectors` `2 -> 0 -> 1` khi `retry()`. Đã sửa tận gốc trong `ObserveActiveGuestCartUseCase` và lưu riêng XML lỗi tại [intermediate/api35_retry_bounce.xml](asset-review/task-04-1-4/xml/intermediate/api35_retry_bounce.xml).
- **Trung gian #2:** Lượt `run_05` của batch P3-02 đầu tiên trên `Pixel_8_Pro` API 36 bị `adb.exe: cannot connect to daemon at tcp:5037` (`tests=0`). Đã lưu riêng tại [intermediate/api36_p302_adb_hiccup/](asset-review/task-04-1-4/xml/intermediate/api36_p302_adb_hiccup/) và chạy lại một batch sạch hoàn toàn mới đạt **10/10** (`tests=1 fail=0`).

### 7.2. Hạn chế đã biết
- Không chạy kiểm thử trên thiết bị vật lý thật (chỉ chạy trên 2 AVD API 35 và API 36).
- Chưa có Firebase Authentication thật (chỉ kiểm thử cô lập phiên guest trên Room SQLite + RTDB Emulator).
- Khi `FoodDetailViewModel` chạy dưới kiến trúc đơn-listener, các test bên ngoài giả định 2 subscription tách biệt (`CodexGuest413::firstDetailObservationFailsThenOwnerSwitches` và `CodexRoom413`) sẽ không đạt precondition `badge == 2` trước bước nhập ghi chú (xem mục 5).

### 7.3. Đánh giá sẵn sàng
- **Sẵn sàng chuyển sang Task 5 (Authentication):** **ĐẠT (READY)** — toàn bộ nền tảng giỏ hàng Room, đồng bộ RTDB realtime, chống stale write khi nền/mất mạng, cô lập bản nháp theo danh tính phiên (kể cả khi trễ/lỗi quan sát đầu tiên và khi trùng badge), kiểm thử hồi quy JVM (116/116) & Android (49/49 × 2 AVD) đều ổn định và không có nợ P1/P2 mở.
- **Sẵn sàng phát hành Production:** **CHƯA ĐẠT (NOT READY)** — còn thiếu Authentication (Task 5), Checkout/COD, lịch sử đơn hàng, Admin/Security Rules sản phẩm, ký release bằng keystore thật và kiểm thử trên thiết bị vật lý.
