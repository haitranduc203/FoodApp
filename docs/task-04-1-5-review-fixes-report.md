# Báo cáo bàn giao Task 4.1.5 — Cô lập bản nháp guest trên Food Detail khi truy vấn phiên bị chậm hoặc lỗi

- **Dự án:** `UILoveFoodApp` (`com.example.foodapp`)
- **Mốc mã nguồn:** Git `HEAD` `d7fa55f939b163c3d87953b2dee49a4fd277b8a4` + toàn bộ thay đổi chưa commit tới Task 4.1.4 (bảo toàn nguyên vẹn; không commit, không push, không deploy Firebase production, chưa tích hợp Authentication).
- **Trạng thái tổng thể:** **PASS** (đã tái hiện và xử lý triệt để lỗi P2-01 mà Codex phát hiện trong review Task 4.1.4, bổ sung 3 regression test JVM và 2 regression test Compose + Room SQLite thật, format chuẩn `ktfmt 0.54`, kiểm chứng đầy đủ trên Firebase RTDB Emulator thật và hai AVD `Pixel_7a` API 35 & `Pixel_8_Pro` API 36).
- **Gói bằng chứng & Diff:**
  - Thư mục bằng chứng: [docs/asset-review/task-04-1-5/](asset-review/task-04-1-5/)
  - Nhật ký kiểm chứng & XML đã lọc: [task-04-1-5-verification-evidence.md](asset-review/task-04-1-5/task-04-1-5-verification-evidence.md)
  - Kiểm toán SHA-256 trước/sau (`703` khớp, `4/4` file trong phạm vi, `0` drift): [task-04-1-5-sha256-audit.md](asset-review/task-04-1-5/task-04-1-5-sha256-audit.md)
  - Patch tương đối riêng Task 4.1.5 (`git apply --reverse --check` = `exit=0`): [task-04-1-5-diff.patch](asset-review/task-04-1-5/task-04-1-5-diff.patch)

---

## 1. Phân tích nguyên nhân gốc (Root Cause) & Bằng chứng tái hiện trước khi sửa

### 1.1. Nguyên nhân gốc của P2-01
Mặc dù Task 4.1.4 đã gom listener Room về `ObserveActiveGuestCartUseCase`, hai lỗ hổng phối hợp tạo ra P2-01:
1. **Gọi `observeCartStateVerifiedOnStart()` hai lần độc lập trong `FoodDetailViewModel` (`FoodDetailViewModel.kt` cũ dòng 144–160):**
   - Collector #1 trong `init` cập nhật trạng thái bản nháp (`draftOwnerStateRef`, `_isCartSessionError`, `_note`, `_quantity`).
   - Collector #2 trong `cartBadgeCount` tính số lượng badge độc lập.
   - Mỗi lần gọi `observeCartStateVerifiedOnStart()` mở một `channelFlow` riêng và thực hiện một truy vấn `cartRepository.getActiveGuestOwner()` riêng (`reads = 2`, `subscriptions = 1`). Khi truy vấn đầu tiên bị trễ hoặc ném ngoại lệ một lần, collector #1 kẹt ở `Pending`/`ReadError` trong khi collector #2 vẫn thành công và đẩy `cartBadgeCount` từ `2` (guest A) sang `1` (guest B).
2. **Vẫn cho phép nhập và lưu tạm bản nháp chưa xác minh (`FoodDetailViewModel.kt` cũ dòng 310–359 & `FoodDetailScreen.kt` cũ dòng 275, 372):**
   - Khi `DraftOwnerState` là `Pending` hoặc `ReadError`, `TitleNumberRow` (`+`/`-`) và `NoteInputSection` vẫn bật (`enabled = true`), còn `updateNote()` và `applyQuantityEdit()` vẫn lưu `"PRIVATE_A"` và `qty = 2` vào `_note`, `_quantity` và `SavedStateHandle` (dù đã xóa `KEY_DRAFT_OWNER_KEY`).
   - Kết quả: dù thao tác ghi vào Room đã bị chặn đúng, ghi chú riêng tư `"PRIVATE_A"` và số lượng `2` vẫn hiển thị ngay trên giao diện cùng lúc với `badge = 1` của guest B.

### 1.2. Bằng chứng tái hiện TRƯỚC khi sửa (khớp 100% mốc Codex)
- **JVM (`CodexGuest414`):** `exit=1`, `2/4 PASS`, `2/4 FAIL` — cả `oneTimeDetailReadDelay` và `oneTimeDetailReadError` thất bại tại assertion `Private text visible alongside B badge` với `reads=2 badge=1 text=PRIVATE_A_READ qty=2` ([XML](asset-review/task-04-1-5/xml/before/CodexGuest414_before.xml)).
- **`Pixel_7a` API 35 (`CodexRoom414`):** `exit=1`, `2/4 PASS`, `2/4 FAIL` — cả `delayedDetailRead` và `failedDetailRead` thất bại tại `CodexRoom414.kt:301` với log `before recovery badge=1 note=PRIVATE_A visible=true qty=2 reads=2 subscriptions=1 blockedRows=[(B, 1)] recoveredRows=[(B, 1), (B_VALID, 1)]` ([XML](asset-review/task-04-1-5/xml/before/CodexRoom414_api35_before.xml) / [Logcat](asset-review/task-04-1-5/xml/before/CodexRoom414_api35_before.log)).
- **`Pixel_8_Pro` API 36 (`CodexRoom414`):** `exit=1`, `2/4 PASS`, `2/4 FAIL` — tái hiện y hệt API 35 (`badge=1 note=PRIVATE_A visible=true qty=2 reads=2 subscriptions=1`) ([XML](asset-review/task-04-1-5/xml/before/CodexRoom414_api36_before.xml) / [Logcat](asset-review/task-04-1-5/xml/before/CodexRoom414_api36_before.log)).

---

## 2. Giải pháp kiến trúc & Danh sách file/dòng đã thay đổi

Giải pháp giới hạn đúng phạm vi Food Detail (không sửa `HomeViewModel`, `CartViewModel`, `ObserveActiveGuestCartUseCase`, schema Room hay Firebase Rules):

1. **Một luồng xác minh duy nhất trong `FoodDetailViewModel` cho draft, badge, lỗi và quyền ghi:**
   - Hợp nhất `init` và `cartBadgeCount` trên cùng một collector duy nhất gọi `observeActiveGuestCartUseCase.observeCartStateVerifiedOnStart()` (`reads = 1`, `subscriptions = 1`).
   - `applyObservedCartState(state)` cập nhật đồng bộ `verifiedBadgeBacking.value = state.badgeQuantity` và `onCartSessionStateObserved(state)` từ cùng một phát xạ `ActiveGuestCartState`, loại bỏ hoàn toàn khả năng badge và draft lệch chủ phiên.
   - Bảo toàn cơ chế lifecycle `ON_STOP` / `ON_START` của `cartBadgeCount`: khi tất cả UI collector dừng (`activeBadgeCollectors: 1 -> 0`), đồng bộ đưa `cartBadgeCount` về `0`, ẩn bản nháp hiện tại về `("", 1)` và tạm lưu bản nháp đã xác nhận vào `pendingRestoredDraftRef` (gắn `ownerMarker` + `foodId`, không hiển thị ra UI). Khi UI quay lại (`0 -> 1`), khởi chạy một lượt `observeCartStateVerifiedOnStart()` mới: nếu cùng chủ (kể cả khi giữ nguyên hoặc xoay màn hình) thì khôi phục đúng bản nháp; nếu đã đổi chủ (kể cả trùng badge hoặc `A -> null -> B`) thì xóa sạch `pendingRestoredDraftRef` và dọn `SavedStateHandle` mà không để lộ dù chỉ 1 frame.
2. **Bảo vệ tuyệt đối thao tác chỉnh sửa và thêm giỏ khi `Pending` hoặc `ReadError`, tách biệt rõ với `Confirmed(null)`:**
   - Expose `isDraftSessionReady: StateFlow<Boolean>` (`false` ở `Pending` & `ReadError`; `true` ở `Confirmed(null)` & `Confirmed(guest)`).
   - `FoodDetailScreen` tính `canEditDraft = item.canBeOrdered && isDraftSessionReady && !isVerifyingAddToCart` và `canOrderNow = item.canBeOrdered && menuSyncState is MenuSyncState.Verified && isDraftSessionReady && !isVerifyingAddToCart`, vô hiệu hóa `TitleNumberRow`, `NoteInputSection` và `FooterSection` trong lúc `Pending`/`ReadError` trong khi vẫn cho xem đầy đủ thông tin món và nhấn **Thử lại** trên `CartSessionErrorBanner`.
   - `FoodDetailViewModel` khóa chặt ở tầng logic (`updateNote`, `applyQuantityEdit`, `currentOrderableFood`/`canAddCurrentFoodToCart`, `requestAddToCart`): mọi lời gọi trực tiếp khi `Pending`/`ReadError` bị từ chối, không bao giờ ghi nháp chưa xác minh vào `_note`, `_quantity` hay `SavedStateHandle`.
   - `Confirmed(null)` (chưa có guest trong Room) có `isDraftSessionReady = true` và `canAddCurrentFoodToCart() = true`, giữ nguyên khả năng nhập ghi chú/số lượng và tạo giỏ đầu tiên nguyên tử (`addItemToNewFirstGuestIfNone`).
   - Dùng `AtomicReference` cho `pendingRestoredDraftRef` và `@Volatile` cho `confirmedCartLinePrice` / `activeAddToCartJob` để an toàn đa luồng.

### Danh sách 4 file Kotlin đã thay đổi (xác minh `0` drift trên `707` file baseline)

| File | Vị trí chính (sau `ktfmt 0.54`) | Thay đổi |
|---|---|---|
| [FoodDetailViewModel.kt](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt) | `isDraftSessionReady` (`L133-L134`); `cartBadgeCount` & `init` đơn-collector (`L165-L234`); `updateNote` & `applyQuantityEdit` (`L364-L430`); `currentOrderableFood` (`L432-L439`); `requestAddToCart` (`L459-L756`); `applyObservedCartState`, `parkDraftForPendingVerification`, `onCartSessionStateObserved`, `onConfirmedOwnerObserved` (`L891-L1002`) | Hợp nhất 1 lần gọi `observeCartStateVerifiedOnStart()`; đồng bộ badge/draft/error/write; ẩn & tạm giữ nháp theo owner khi dừng UI hoặc `Loading(null)`; khóa chỉnh sửa và `canAddCurrentFoodToCart()` khi `Pending`/`ReadError`; giữ nguyên `Confirmed(null)` và kiểm tra owner trong transaction. |
| [FoodDetailScreen.kt](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailScreen.kt) | `FoodDetailRoute` (`L87`, `L143`); `FoodDetailScreen` (`L172`, `L231-L236`, `L256`, `L277-L280`, `L375-L377`) | Thu thập `isDraftSessionReady` và vô hiệu hóa `+`/`-`, ô ghi chú và nút Thêm khi phiên chưa xác nhận; giữ màn hình món và banner Thử lại hoạt động bình thường. |
| [FoodDetailViewModelTest.kt](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/test/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModelTest.kt) | Cập nhật `task414_*` (`L1987-L2278`) theo invariant khóa chỉnh sửa chặt hơn; thêm 3 test mới `task415_oneTimeInitialOwnerReadDelay_*` (`L2389`), `task415_oneTimeInitialOwnerReadError_*` (`L2513`), `task415_backgroundForegroundResumeAndProcessDeath_*` (`L2672`) | Phủ đủ: delay/error chỉ ở `getActiveGuestOwner()` đầu tiên (`reads=1`, `subscriptions=1`), `Confirmed(null)` tạo giỏ lần đầu, `A -> null -> B`, trùng badge, background/foreground (cùng chủ khôi phục, đổi chủ ẩn tuyệt đối), process death. |
| [CartScreenAndNavigationComposeTest.kt](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/androidTest/java/com/example/foodapp/feature/CartScreenAndNavigationComposeTest.kt) | Cập nhật `task414_realRoomCompose_*` (`L1174-L1515`); thêm 2 test mới `task415_realRoomCompose_oneTimeInitialOwnerReadDelayAndError_neverSplitsBadgeAndDraft` (`L1518`) và `task415_realRoomCompose_confirmedNullFirstGuest_backgroundSwitchAndProcessDeathIsolation` (`L1757`) | Kiểm chứng thực tế qua Compose UI + Room SQLite cho delay/error ở lần đọc đầu tiên (listener Room không bị chặn), khóa UI control (`assertIsNotEnabled`), phục hồi qua nút Thử lại, `Confirmed(null)`, rời/quay lại màn hình đổi chủ trùng badge và process death. |

---

## 3. Kết quả kiểm thử Trước / Sau & Giải thích các probe Codex

### 3.1. Bảng tổng hợp kiểm chứng cuối (sau lượt `ktfmt 0.54` cuối)

| Hạng mục kiểm thử | Môi trường | Trước sửa (4.1.4) | Sau sửa (4.1.5) | Trạng thái |
|---|---|---|---|---|
| `ktfmt 0.54 --dry-run --set-exit-if-changed` (4 file) | Static format check | — | `exit=0` (4/4 đạt chuẩn) | **PASS** |
| `:app:assembleDebug` & `:app:assembleRelease` | Gradle + R8 | PASS | `exit=0`; APK Release `12.63 MB`, `mapping.txt` `37.09 MB`, `android analyze` `exit=0`, `0` cấu hình emulator trong manifest release | **PASS** |
| `:app:testDebugUnitTest --rerun` | JVM Unit (Fake + TestDispatcher) | 116/116 | **119/119 PASS** (`0` fail/err/skip, `+3` test Task 4.1.5) | **PASS** |
| `:app:lintDebug` | Android Lint | 0 lỗi / 36 cảnh báo | **0 lỗi / 36 cảnh báo** | **PASS** |
| Firebase/Node cô lập (port `9120` & `63565`) | RTDB Emulator thật + Node | PASS | Validator **23/23**, Acceptance **18/18**, Node **57/57 × 2**, Harness **8/8** | **PASS** |
| Full Instrumented (`Pixel_7a` API 35, không init script) | Room SQLite + Compose + RTDB Emulator thật | 49/49 | **51/51 PASS** (`6` suites, `0` fail/err/skip, `+2` test Task 4.1.5) | **PASS** |
| Full Instrumented (`Pixel_8_Pro` API 36, không init script) | Room SQLite + Compose + RTDB Emulator thật | 49/49 | **51/51 PASS** (`6` suites, `0` fail/err/skip, `+2` test Task 4.1.5) | **PASS** |
| Lặp `task412_p202` (`--rerun`) | Room SQLite + Compose + IME thật | 5/5 & 10/10 | **5/5 PASS** (API 35) & **10/10 PASS** liên tiếp (API 36) | **PASS** |
| Live E2E (TC05, TC18, TC28 + Ngang/Font 1.5x) | Ứng dụng thật + RTDB Emulator + Android CLI | PASS | **PASS** cả 2 AVD; đã mở xem trực tiếp toàn bộ **14 PNG** (7 API 35 + 7 API 36), không cắt chữ/chồng lấn; TC18 bảo toàn Room qua kill PID (`6635->7278` & `7681->8326`); TC28 `NETWORK`/`DISK`/`MEMORY_CACHE` từ `https://www.gstatic.com` | **PASS** |
| `git diff --check`, `git apply --reverse --check`, CodeGraph | Git & Static | PASS | `git diff --check` `exit=0`; `git apply --reverse --check` `exit=0`; `codegraph sync/cycles` `exit=0` (`0` vòng phụ thuộc); `PORTS_LEFT=0`, `QEMU_LEFT=0` | **PASS** |
| Firebase Auth thật / Checkout / Production deploy | Ngoài phạm vi Task 4.1.5 | NOT RUN | Chưa triển khai & không chạy | **NOT RUN** |

### 3.2. Kết quả gốc của `CodexGuest414`, `CodexRoom414` và các bộ Codex trước đây

Theo đúng yêu cầu nghiệm thu (giữ nguyên kết quả gốc, không sửa test Codex, không nới assertion, giải thích nguyên nhân và đối chiếu test tương đương):

- **`CodexGuest414` (JVM):** `exit=1`, **0/4** ([XML](asset-review/task-04-1-5/xml/final_jvm/codex_jvm/CodexGuest414_TEST-CodexGuest414.xml)) — cả 4 test dừng ngay ở helper precondition `check(vm.canAddCurrentFoodToCart())` tại `CodexGuest414.kt:80` (và 2 ca `isolatedRead` cũng giả định `reads == 2 && vm.cartBadgeCount.value == 2` tại dòng 134). Điều này xác nhận chính xác hai thay đổi kiến trúc mong muốn: (1) chỉ còn `1` lần xác minh phiên duy nhất (`reads = 1`, `badge = 0`), và (2) không còn cho phép thêm giỏ (`canAddCurrentFoodToCart() == false`) khi phiên đang `Pending` hoặc `ReadError`.
- **`CodexRoom414` (`Pixel_7a` API 35 & `Pixel_8_Pro` API 36):** `exit=1`, **0/4 mỗi máy** ([API 35](asset-review/task-04-1-5/xml/final_api35/codex/CodexRoom414.xml) / [API 36](asset-review/task-04-1-5/xml/final_api36/codex/CodexRoom414.xml)) — cả 4 test dừng tại precondition `waitUntil(8000) { vm.canAddCurrentFoodToCart() && vm.isCartSessionError.value == throwOnce && vm.cartBadgeCount.value == (if (readFault) 2 else 0) }` (`CodexRoom414.kt:252`), vì nút Thêm & ô nhập nháp bị khóa và badge giữ nhất quán ở `0` trong trạng thái `Pending`/`ReadError`.
- **Bộ test tương đương cố định đã kiểm chứng đầy đủ điểm chặn mới:** Cả 4 kịch bản (`delayedSharedObservation`, `failedSharedObservation`, `delayedDetailRead`, `failedDetailRead`) cùng các ca mở rộng (đổi chủ trùng badge, `A -> null -> B`, `Confirmed(null)`, background/foreground, process death, đổi phiên giữa lúc chờ ghi) đều **PASS 100%** trên cả JVM (`FoodDetailViewModelTest`: `task414_*`, `task415_*`) và Compose + Room SQLite thật (`CartScreenAndNavigationComposeTest`: `task414_*`, `task415_*`) ở cả API 35 và API 36.
- **Các bộ Codex cũ:** `CodexGuest41` **3/3 PASS**, `CodexGuest412` **4/4 PASS**, `CodexRoom412` **2/2 PASS** (cả 2 AVD), `CodexPreVerify412` **2/2 PASS** (cả 2 AVD), `Review411Stress` **1/1 PASS** (30/30 cập nhật giá trên cả 2 AVD). Hai ca đã biết thuộc kiến trúc cũ giữ nguyên kết quả gốc: `CodexGuest413` **1/2 PASS** (ca `firstDetailObservationFailsThenOwnerSwitches` thực tế thất bại tại precondition `check(vm.canAddCurrentFoodToCart())` ở `CodexGuest413.kt:80` do phiên chưa xác minh nên quyền thêm giỏ bị khóa; giữ nguyên kết quả 1/2 và XML gốc) và `CodexGuest411Extra` **3/4 PASS** (ca hook `getOrCreateActiveGuestOwner` đã lỗi thời từ 4.1.2).

---

## 4. Lỗi trung gian, Giới hạn & Đánh giá sẵn sàng sang Task 5

### 4.1. Lỗi trung gian đã ghi nhận & sửa minh bạch
- **Trung gian #1 (Test assertion trên `Pixel_7a` API 35 — `50/51`):** Trong test mới `task415_realRoomCompose_oneTimeInitialOwnerReadDelayAndError_neverSplitsBadgeAndDraft`, câu kiểm tra `guestA2` bị đặt sau `startNewGuestSession(clearPreviousItems = true)` dẫn đến `expected:<[(A2, 2)]> but was:<[]>` ([intermediate XML](asset-review/task-04-1-5/xml/intermediate/api35_test_assertion_typo.xml)). Đã sửa thứ tự kiểm tra (`guestA2` trước khi đổi phiên, `guestB2` sau khi đổi phiên), format lại bằng `ktfmt 0.54` và chạy lại sạch toàn bộ bộ kiểm thử (**51/51** trên cả 2 AVD).
- **Trung gian #2 (Lệnh chạy thủ công 2 probe cũ & cổng 9120):** Lượt đầu truyền nhầm package `feature` thay vì `data` cho `CodexPreVerify412`/`Review411Stress`, và chạy acceptance trước khi RTDB `9120` mở cổng. Cả hai đã được chạy lại sạch và đạt 100% PASS ở lượt cuối.

### 4.2. Giới hạn & Rủi ro còn lại
- Chưa chạy kiểm thử trên thiết bị vật lý thật (đã kiểm thử trên 2 AVD API 35 và API 36).
- Chưa tích hợp Firebase Authentication thật (chỉ kiểm thử cô lập phiên guest cục bộ trên Room SQLite + RTDB Emulator).
- Khi `FoodDetailViewModel` khởi tạo mà không có bất kỳ UI collector nào đăng ký `cartBadgeCount`, phiên vẫn chủ động xác minh 1 lần trong `init` để phục vụ các unit test gọi trực tiếp ViewModel; chỉ sau khi UI đã gắn rồi rời (`1 -> 0`) mới kích hoạt chu kỳ tạm dừng và xác minh lại khi quay lại (`0 -> 1`).

### 4.3. Đề xuất chuyển sang Task 5 (Authentication) & Production
- **Chuyển sang Task 5 (Authentication):** **SẴN SÀNG (READY)** — toàn bộ lỗ hổng cô lập bản nháp guest (lệch listener chung, lệch lần đọc đầu tiên `getActiveGuestOwner()`, trùng badge, `A -> null -> B`, background/foreground, process death, đổi phiên khi chờ ghi) đã được đóng kín bằng kiến trúc đơn luồng xác minh và kiểm chứng hồi quy hoàn chỉnh (`119/119` JVM, `51/51` × 2 AVD, `5/5` & `10/10` P3-02, Live E2E PASS cả 2 AVD, `0` lỗi lint, `0` drift).
- **Phát hành Production:** **CHƯA SẴN SÀNG (NOT READY)** — còn thiếu Authentication (Task 5), Checkout/COD, quản lý đơn hàng, phân quyền Admin & Firebase Security Rules cho production, ký bản release bằng keystore thật và kiểm thử trên thiết bị vật lý.
