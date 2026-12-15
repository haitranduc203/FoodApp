# Báo cáo Triển khai & Kiểm chứng Task 3.2.4 — Xác minh PID trước khi dừng Emulator, Phân biệt Lỗi Truy vấn Tiến trình và Sửa Đồng bộ Retry Thực đơn

- **Dự án:** UILoveFoodApp (`C:\BACKUP\IdeaProjects\UILoveFoodApp`)
- **Phạm vi:** Sửa triệt để 3 phát hiện của vòng independent code review Task 3.2.3 (`P2-01`, `P3-01`, `P3-02`), bổ sung automated regression tests (Node/Firebase Harness với đường `DEFAULT_PROCESS_ADAPTER` chặn ở ranh giới OS, JVM Repository + ViewModels, Compose UI, và Firebase Android SDK thật), format toàn bộ file chỉnh sửa, chạy lại toàn bộ bộ kiểm thử sau format, kiểm thử trực tiếp trên hai máy ảo `Pixel_7a` (API 35) và `Pixel_8_Pro` (API 36), khôi phục dữ liệu seed chuẩn và dọn sạch tài nguyên phiên.
- **Mốc Git (`HEAD`):** `0fc547ff8dbd4750ad060224cbd7d36773a8521c` (không commit, không push, không reset/clean/restore; bảo toàn 100% thay đổi có sẵn từ Task 1 → 3.2.3).
- **Trạng thái tổng thể:** **3/3 phát hiện (`P2-01`, `P3-01`, `P3-02`) ĐÃ KHẮC PHỤC & KIỂM CHỨNG ĐẦY ĐỦ** (chưa triển khai Task 4; sẵn sàng gửi Codex independent code review).

---

## 1. Kết quả từng phát hiện, nguyên nhân gốc, thay đổi sau format và ảnh hưởng qua CodeGraph

### 1.1. Bảng tổng hợp kết quả 3 phát hiện

| Mã lỗi | Mức độ | Trạng thái | Nguyên nhân gốc đã xác minh | Giải pháp đã triển khai |
|---|---|---|---|---|
| **P2-01** | Medium/High (P2) | **PASS** | (1) Trong `scripts/firebase/harness-lifecycle.mjs`, `cleanupAttempt` trước đây chỉ kiểm tra `if (!exited && emuProc?.pid)` rồi gọi ngay `activeKillProcessTree(emuProc.pid, ...)` mà **không đối chiếu lại danh tính OS hiện tại của `emuProc.pid` với mốc danh tính lúc khởi tạo** (`ownerIdentity`). Khi lần `stop()` đầu gặp `EACCES` và trước lần retry thì tiến trình cũ đã thoát nhưng callback `exit` của Node chưa chạy và OS đã tái cấp `ownerPid` (`55789`) cho tiến trình khác, lần retry gửi thẳng lệnh dừng tới PID thay thế (`kill 55789 → identity check 55789 → identity check 52525`).<br>(2) Nhánh kiểm tra tiến trình DB con (`verifiedDbPid`) lại bị khóa sau điều kiện `if (exited && ...)`, nên khi `ownerPid` đã đổi chủ mà `exited` vẫn `false`, DB con chưa được kiểm tra/dừng độc lập.<br>(3) Các mock test cũ truyền `processAdapter` giả (`isDefaultAdapter = false`), nên đường `DEFAULT_PROCESS_ADAPTER` (`isDefaultAdapter = true`) chỉ chạy ở happy-path Emulator thật. | • Chốt mốc danh tính bất biến (`Object.freeze`) ngay khi khởi tạo cho cả `ownerIdentity` (`L1025–L1034`, `L1414–L1436`) và `verifiedDbIdentity` (`L1437–L1457`); tuyệt đối không ghi đè mốc danh tính khi retry.<br>• Trong `cleanupAttempt` (`L1078–L1289`), gọi `verifyOwnedProcessState(ownerPid, ownerIdentity)` **ngay trước lần dừng đầu và trước mọi lần retry** (`L1099–L1132`): chỉ gọi `activeKillProcessTree` khi `status === "alive_owned"`; nếu `"exited_confirmed"` hoặc `"reused_foreign"` thì gửi **0** lệnh dừng tới `ownerPid` và chuyển sang kiểm tra độc lập `verifiedDbPid` (`L1137–L1185`); nếu `"unknown"` thì từ chối dừng và giữ nguyên `tmpDir`.<br>• Bổ sung `withDefaultAdapterOsSimulation` (`harness-isolation.test.mjs:1681–1840`) chặn ở ranh giới `node:child_process` trước khi nạp module để test xuyên qua `handle.stop()` với `DEFAULT_PROCESS_ADAPTER` (`0` lời gọi OS thật, `0` lệnh kill tới PID thay thế). |
| **P3-02** | Low (P3) | **PASS** | (1) `captureProcessIdentity` trước đây dùng `-ErrorAction SilentlyContinue` trong PowerShell (`Get-CimInstance`), biến lỗi quyền/CIM thành `$null` → `'NONE'`, đồng thời trả `null` cho cả lỗi thực thi, JSON hỏng hoặc thiếu trường định danh. `isOwnedProcessAlive` coi `null` là tiến trình đã thoát, khiến kịch bản `taskkill` trả `0` nhưng truy vấn sau dừng gặp `EACCES` vẫn đặt `isStopped() == true` và xóa sớm `tmpDir`.<br>(2) `cleanupAttempt` gọi `activeKillProcessTree(pid, emuProc, options)` (3 tham số) trong khi `killProcessTree(pid, options)` mặc định đọc `options` ở tham số thứ 2, làm rơi `childExited` và `ownerContext` (`ownerPid`, `dbPid`, `dbPort`, `hubPort`, `tmpDir`, `stage`). | • Tách `queryProcessIdentity` (`L222–L345`) và `verifyOwnedProcessState` (`L399–L438`) phân biệt 4 trạng thái rõ ràng: `alive_owned`, `exited_confirmed`, `reused_foreign`, `unknown`. Bỏ `-ErrorAction SilentlyContinue`, dùng `$ErrorActionPreference = 'Stop'` + `try/catch { exit 2 }` trên Windows và kiểm tra `status`/`signal`/`error`/`stderr` + đủ trường (`pid`, `parentPid`, `name`, `creationDate`, `commandLine` / `lstart`) trên cả Windows & POSIX.<br>• Khi truy vấn trước hoặc sau lệnh dừng trả `unknown` mà chưa có bằng chứng độc lập xác nhận thoát, ném `ImportError("HARNESS_CLEANUP_ERROR")`, giữ `isStopped() === false` và bảo toàn `tmpDir` để retry.<br>• Sửa hợp đồng `killProcessTree(pid, procOrOptions, maybeOptions)` qua `normalizeKillProcessTreeArgs` (`L486–L509`), truyền đầy đủ `childExited` + `ownerContext` ở tất cả nhánh lỗi (`res.error`, `res.signal`, `res.status !== 0`, POSIX `catch`) và ẩn token nhạy cảm qua `redactSensitiveText` (`L97–L125`). |
| **P3-01** | Low (P3) | **PASS** | Khi cả `/Category` và `/Foods` cùng rơi vào `DataStreamState.Error` (`Category=false`, `Foods="invalid schema"`), `lastValidCategories` và `lastValidFoods` đều về `null`. Khi bấm `"Thử lại"` 1 lần:<br>• `FoodDetailViewModel.retryUpstreamStreams()` và `ItemListViewModel.retry()` gọi `retryFoods()` (`gen = 2`) rồi gọi tiếp `retryCategories()` (`gen = 3`).<br>• Trong `FoodRepositoryImpl.retryCategories()`, nhánh cũ chỉ đẩy `foodsRequest` lên `gen = 3` khi `lastValidFoods != null`. Vì `lastValidFoods == null`, listener `/Foods` bị bỏ lại ở `syncGeneration = 2 < syncGenerationCounter (3)`, nên mọi snapshot `/Foods` hợp lệ về sau đều bị `observeNode` loại bỏ là callback cũ (`request.syncGeneration < syncGenerationCounter.get()`), dẫn tới `Timed out waiting for Firebase snapshot at /Foods after 10000ms` và kẹt ở màn hình lỗi cho tới lần bấm thứ 2.<br>• Trên `HomeViewModel.retryFeaturedFoods()`, khi cả hai luồng lỗi, nút Thử lại của mục Món nổi bật trước đây chỉ gọi `retryFoods()`. | • Hợp nhất `retryCategories()`, `retryFoods()`, và `retryMenuSync()` trong `FoodRepositoryImpl.kt` (`L245–L280`) đi qua `startBoundedMenuResync(..., forceReloadCategories, forceReloadFoods)` (`L458–L561`), luôn cấp **cùng một `syncGeneration = nextGen`** cho cả `categoriesRequest` và `foodsRequest`. Khi luồng còn lại đang lành (`Success`), `preserveLastSuccessOnReload = true` giữ nguyên dữ liệu hiển thị không nháy `Loading`; khi luồng còn lại cũng đang `Error`, cả hai cùng tải lại sạch trên cùng thế hệ `nextGen`.<br>• Cập nhật `FoodDetailViewModel.retryUpstreamStreams()` (`L291–L301`), `ItemListViewModel.retry()` (`L96–L105`), và `HomeViewModel.retryFeaturedFoods()` (`L97–L106`): khi `foodsFailed && categoriesFailed` chỉ gọi **`foodRepository.retryMenuSync()` đúng 1 lần**. `retryStoreSettings()` giữ nguyên độc lập (`syncGeneration = 0L`). |

---

### 1.2. Phân tích ảnh hưởng qua CodeGraph

- Trước khi đọc và sửa mã nguồn, đã chạy `codegraph explore -p "C:/BACKUP/IdeaProjects/UILoveFoodApp"` theo đúng `AGENTS.md` để khảo sát callers, luồng dữ liệu và phạm vi ảnh hưởng của:
  - Chuỗi Node/Firebase Harness: `cleanupAttempt`, `killProcessTree`, `captureProcessIdentity`, `isOwnedProcessAlive`, `resolveProcessAdapter`, `startOwnedIsolatedEmulator`, `withOwnedIsolatedEmulator`, `harness-isolation.test.mjs`, `verify-review-findings.mjs`.
  - Chuỗi Android Menu Retry: `retryCategories`, `retryFoods`, `retryMenuSync`, `observeNode`, `startBoundedMenuResync`, `FoodDetailViewModel.retryUpstreamStreams`, `ItemListViewModel.retry`, `HomeViewModel.retryCategories` / `retryFeaturedFoods`.
- Sau khi hoàn tất chỉnh sửa và format, đã chạy lại:
  - `codegraph sync "C:/BACKUP/IdeaProjects/UILoveFoodApp"` → `exit=0`
  - `codegraph cycles "C:/BACKUP/IdeaProjects/UILoveFoodApp"` → `[OK] No circular imports found` (`exit=0`)
- Kiểm tra phạm vi ảnh hưởng xác nhận:
  - Không thay đổi chữ ký interface công khai `FoodRepository` hay bất kỳ model/DTO/mapper nào.
  - `StoreSettings` (`storeSettingsRetryTrigger`, `syncGeneration = 0L`) hoàn toàn độc lập với `syncGenerationCounter` của thực đơn.
  - Cơ chế lọc callback thế hệ cũ (`request.syncGeneration < syncGenerationCounter.get()` tại `FoodRepositoryImpl.kt:687-695`) và `DEFAULT_INITIAL_CONNECT_TIMEOUT_MILLIS = 10_000L` (`L874`) được giữ nguyên, không bị nới hay tắt.

---

### 1.3. Danh sách file thay đổi so với mốc đầu phiên Task 3.2.4 (hàm & số dòng sau format)

- **Mốc đầu phiên Task 3.2.4:** `HEAD = 0fc547ff8dbd4750ad060224cbd7d36773a8521c`, `git status --short -uall` gồm **196** mục (lưu tại `scratch/baseline-324-git-status.txt` và `scratch/baseline-324-hashes.txt` gồm 174 file).
- **So với mốc đầu phiên Task 3.2.4:**
  - **0** file mã nguồn mới được tạo; **0** file cũ bị xóa; **0** file `.java` bị sửa; **0** file bảo vệ bị chạm tới.
  - Đúng **12** file mã nguồn/test hiện có được chỉnh sửa (`10` file `.kt` + `2` file `.mjs`).
  - Thêm mới **16** ảnh bằng chứng PNG tại `docs/asset-review/task-03-2-4/` và **1** file báo cáo này (`docs/task-03-2-4-review-fixes-report.md`).

| STT | Đường dẫn file | Các hàm / test & phạm vi dòng chính xác sau format (`ktfmt 0.54` / `Prettier 3.6.2`) |
|---|---|---|
| 1 | `scripts/firebase/harness-lifecycle.mjs` | `redactSensitiveText` (`L104–L111`), `sanitizeQueryDiagnostic` (`L113–L125`), `parseWindowsProcessIdentityOutput` (`L127–L183`), `parsePosixProcessIdentityOutput` (`L185–L213`), `queryProcessIdentity` (`L222–L345`), `captureProcessIdentity` (`L347–L361`), `isProcessIdentityMatch` (`L363–L390`), `verifyOwnedProcessState` (`L399–L438`), `isOwnedProcessAlive` (`L440–L484`), `normalizeKillProcessTreeArgs` (`L486–L498`), `killProcessTree` (`L500–L688`), chốt `ownerIdentity` & `verifiedDbIdentity` (`L1025–L1034`, `L1413–L1458`), `cleanupAttempt` (`L1064–L1357`). |
| 2 | `scripts/firebase/tests/harness-isolation.test.mjs` | Guard ranh giới OS trước dynamic import (`L16–L71`), `withDefaultAdapterOsSimulation` (`L1681–L1840`), `Task 3.2.4 P2-01` (`L1842–L2023`), `Task 3.2.4 P3-02` (`L2025–L2306`). |
| 3 | `app/src/main/java/com/example/foodapp/data/repository/FoodRepositoryImpl.kt` | `retryCategories` (`L245–L253`), `retryFoods` (`L255–L263`), `retryMenuSync` (`L272–L280`), `handleConnectionStateChanged` (`L396–L456`), `startBoundedMenuResync` (`L458–L561`), `recomputeVerifiedIfReady` (`L634–L644`), hằng số timeout/cooldown giữ nguyên (`L868–L879`). |
| 4 | `app/src/main/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModel.kt` | `retryUpstreamStreams` (`L291–L301`). |
| 5 | `app/src/main/java/com/example/foodapp/feature/itemlist/ItemListViewModel.kt` | `retry` (`L96–L105`). |
| 6 | `app/src/main/java/com/example/foodapp/feature/home/HomeViewModel.kt` | `retryCategories` (`L93–L95`), `retryFeaturedFoods` (`L97–L106`). |
| 7 | `app/src/test/java/com/example/foodapp/data/repository/FoodRepositoryImplTest.kt` | `p301_dualCategoryAndFoodsError_singleRetryWhileStillInvalid_keepsSameGenerationRecoversInAllOrdersAndSurvivesPast10s` (`L1221–L1431`). |
| 8 | `app/src/test/java/com/example/foodapp/feature/fooddetail/FoodDetailViewModelTest.kt` | `p301_dualCategoryAndFoodsError_singleRetryCallsRetryMenuSyncOnce_blocksCartUntilBothRecover_andPreservesQuantity2` (`L796–L885`). |
| 9 | `app/src/test/java/com/example/foodapp/feature/itemlist/ItemListViewModelTest.kt` | `p301_dualCategoryAndFoodsError_singleRetryCallsRetryMenuSyncOnce_andCategoryOnlyErrorCallsRetryCategories` (`L201–L250`). |
| 10 | `app/src/test/java/com/example/foodapp/feature/home/HomeViewModelTest.kt` | `p301_dualCategoryAndFoodsError_retryFeaturedFoodsCallsRetryMenuSyncOnce_andRecoversBothSections` (`L450–L501`). |
| 11 | `app/src/androidTest/java/com/example/foodapp/feature/ReviewFixesComposeTest.kt` | `p301_detailItemListAndHomeRoutes_dualCategoryAndFoodsError_singleRetryTapRecoversPreservingQuantity2Total178kAndCart` (`L944–L1116`). |
| 12 | `app/src/androidTest/java/com/example/foodapp/data/FirebaseSdkEmulatorIntegrationTest.kt` | `p301_realFirebaseSdk_dualCategoryAndFoodsError_singleRetryWhileInvalidRecoversInAllOrdersAndSurvivesPast11Seconds` (`L657–L825`). |

---

## 2. Bằng chứng xác minh danh tính PID, thứ tự dừng và xử lý lỗi truy vấn (`P2-01` & `P3-02`)

Toàn bộ kịch bản mô phỏng ở bảng dưới đi xuyên qua `startOwnedIsolatedEmulator()` + `handle.stop()` trên **đường `DEFAULT_PROCESS_ADAPTER` (`isDefault === true`)** với `node:child_process` và `process.kill` bị chặn ngay từ trước khi dynamic-import module (`0` lời gọi dừng tiến trình OS thật). Các kịch bản thực thi thật được đánh dấu rõ **`[THỰC THI THẬT]`**.

### 2.1. Bảng thứ tự `kiểm tra danh tính → quyết định dừng → xác minh sau dừng`

| Kịch bản / Mã test | Loại chạy | Thứ tự sự kiện thực tế ghi nhận | Số lần kill PID thuộc phiên | Số lần kill PID thay thế | Lỗi truy vấn / Mã lỗi & Metadata chính | Trạng thái `isStopped()` & `tmpDir` |
|---|---|---|---|---|---|---|
| **P2-01 Subcase 1 (Kịch bản reviewer)** — Lần `stop()` 1 gặp `EACCES` trên `55789`; trước khi retry, `55789` đã đổi sang `notepad.exe` khi callback `exit` chưa chạy, còn DB con `52525` vẫn sống | Mô phỏng OS boundary (`DEFAULT_PROCESS_ADAPTER`, `0` OS calls) | • **Lần 1:** `identity_check:55789 → kill:55789` (lỗi `EACCES`)<br>• **Retry:** `identity_check:55789` *(phát hiện `reused_foreign` → bỏ qua kill `55789`)* `→ identity_check:52525 → kill:52525 → identity_check:52525` *(xác nhận `NOT_FOUND`)* | `55789`: **1** (ở lần 1 khi còn thuộc phiên)<br>`52525`: **1** (ở lần retry) | **`0`** (tiến trình `notepad.exe` trên PID `55789` sống nguyên vẹn) | Lần 1: `HARNESS_CLEANUP_ERROR`, `stage="harness_cleanup_kill"`, `ownerPid=55789`, `dbPid=52525`, `dbPort`, `hubPort`, `tmpDir`, `childExited=false`.<br>Retry: Thành công. | Lần 1: `isStopped()=false`, `tmpDir` **còn nguyên**.<br>Retry: `isStopped()=true`, `tmpDir` **đã xóa**. |
| **P2-01 Subcase 2** — Cả `ownerPid=55789` (trùng tên `cmd.exe`, khác `creationDate`/`commandLine`) và `dbPid=52525` (trùng tên `java.exe`, khác `creationDate`/`commandLine`) đều bị tái sử dụng **trước lần `stop()` đầu tiên** khi chưa có callback `exit` | Mô phỏng OS boundary (`DEFAULT_PROCESS_ADAPTER`, `0` OS calls) | `identity_check:55789 → identity_check:52525` *(cả 2 đều `reused_foreign` → không gọi `kill`)* | `0` | **`0`** (`0` kill tới `55789`, `0` kill tới `52525`) | Không phát sinh lỗi; xác nhận phiên cũ không còn giữ hai PID đó. | `isStopped()=true`, `tmpDir` **đã xóa**. |
| **P2-01 Subcase 3** — Lần `stop()` 1 gặp `EACCES`, danh tính `55789` vẫn khớp mốc khởi tạo khi retry | Mô phỏng OS boundary (`DEFAULT_PROCESS_ADAPTER`, `0` OS calls) | • **Lần 1:** `identity_check:55789 → kill:55789`<br>• **Retry:** `identity_check:55789 → kill:55789 → identity_check:55789 → identity_check:52525` | `55789`: **2** (1 lần lỗi + 1 lần thành công) | **`0`** | Lần 1: `HARNESS_CLEANUP_ERROR` (`EACCES`).<br>Retry: Thành công. | Lần 1: `isStopped()=false`, `tmpDir` **còn nguyên**.<br>Retry: `isStopped()=true`, `tmpDir` **đã xóa**. |
| **P3-02 (a)** — Truy vấn danh tính **trước khi dừng** gặp `EACCES` | Mô phỏng OS boundary (`DEFAULT_PROCESS_ADAPTER`, `0` OS calls) | `identity_check:55789` *(dừng ngay, không gọi `taskkill`)* | **`0`** | **`0`** | `HARNESS_CLEANUP_ERROR`, `stage="harness_cleanup_precheck"`, `targetRole="owner"`, `ownerPid=55789`, `dbPid=52525`, `dbPort`, `hubPort`, `tmpDir`, `queryFailure.errorCode="EACCES"`. | `isStopped()=false`, `tmpDir` **còn nguyên**. |
| **P3-02 (b) & (c) (Kịch bản reviewer)** — Pre-check khớp, `taskkill` trả `status=0`, nhưng truy vấn **sau khi dừng** gặp `EACCES`; sau đó truy vấn hồi phục trả `NOT_FOUND` | Mô phỏng OS boundary (`DEFAULT_PROCESS_ADAPTER`, `0` OS calls) | • **Lần dừng (b):** `identity_check:55789 → kill:55789 → identity_check:55789` *(gặp `EACCES` → reject)*<br>• **Retry (c):** `identity_check:55789 → identity_check:52525` *(cả 2 `NOT_FOUND`, 0 kill thêm)* | `55789`: **1** (ở bước b; bước c gọi **0** kill) | **`0`** | Bước (b): `HARNESS_CLEANUP_ERROR`, `stage="harness_cleanup_verify"`, `ownerPid=55789`, `dbPid=52525`, `tmpDir`, `queryFailure.errorCode="EACCES"`. | Bước (b): **`isStopped()=false`**, **`tmpDir` còn nguyên**.<br>Bước (c): `isStopped()=true`, `tmpDir` **đã xóa**. |
| **P3-02 Unit Matrix & 3-Arg Adapter Metadata** (`57001..57004`) | Mô phỏng unit (`win32` & `linux`, `0` OS calls) | Kiểm tra `NOT_FOUND`, `EACCES`, `status=2` CIM error, `SIGKILL`, JSON hỏng `{corrupted json`, thiếu `creationDate`, thiếu mốc baseline, POSIX `ps` `status=1` rỗng vs `stderr="ps: permission denied"`, và gọi 3 tham số `killProcessTree(pid, fakeChild, options)` | Theo từng ca unit (`0` OS thật) | **`0`** | Xác nhận `childExited` và `ownerContext` (`ownerPid=57003`, `dbPid=57004`, `dbPort=49100`, `hubPort=49101`, `tmpDir`, `stage="harness_cleanup_kill"`) tới đúng `err.details`; chuỗi `Bearer ...`, `access_token=...`, `--token ...`, `FIREBASE_TOKEN=...` bị thay bằng `[REDACTED]`. | Theo từng ca unit; CLI / `withOwnedIsolatedEmulator` reject khác 0 khi cleanup bắt buộc thất bại. |
| **`P2-01-04` — Vòng đời thành công** | **`[THỰC THI THẬT]`** Firebase RTDB Emulator thật | Khởi tạo → chốt `ownerIdentity` & `verifiedDbIdentity` → `assertStillOwned()` → `stop()` (`identity_check → taskkill → post-kill verify NOT_FOUND`) → `stop()` lần 2 idempotent | `1` (chỉ cây tiến trình thuộc phiên) | **`0`** | Không có lỗi. Instance Emulator bên ngoài (`127.0.0.1:9110`) không bị ảnh hưởng. | `isStopped()=true`, `dbPid` thoát thật, cổng DB/Hub `FREE`, `tmpDir` **đã xóa**. |
| **`P3-01-02` — Assertion thất bại sau startup** | **`[THỰC THI THẬT]`** Firebase RTDB Emulator thật | Khởi tạo → `assertStillOwned()` → ném `SIMULATED_POST_STARTUP_ASSERTION_FAILURE` → `finally` tự gọi `handle.stop()` (`identity_check → taskkill → post-kill verify`) | `1` (chỉ cây tiến trình thuộc phiên) | **`0`** | Bảo toàn nguyên vẹn mã lỗi gốc `SIMULATED_POST_STARTUP_ASSERTION_FAILURE`; Emulator ngoài (`9110`) nguyên vẹn. | `dbPid` thoát thật, cổng DB/Hub `FREE`, `tmpDir` **đã xóa**. |
| **`verify-review-findings.mjs` (8 kịch bản)** | **`[THỰC THI THẬT]`** Firebase RTDB Emulator thật (`dbPort=65180`, `hubPort=65181`, `dbPid=3092`) | 8/8 kịch bản chạy trên Emulator sở hữu riêng → `finally` gọi `stop()` qua đường xác minh danh tính mới | `1` (`dbPid=3092` thoát sạch) | **`0`** | `8/8 PASS`, `exit=0`. | Cổng `65180`/`65181` `FREE`, `tmpDir` & `fixtureDir` **đã xóa**. |

---

## 3. Bằng chứng một lần `"Thử lại"` phục hồi cả `Category` và `Foods` (`P3-01`) và kiểm tra hồi quy trên 2 AVD

### 3.1. Kết quả P3-01 theo từng màn hình và từng AVD (`Pixel_7a` API 35 & `Pixel_8_Pro` API 36)

Quy trình kiểm thử trực tiếp trên RTDB Emulator thật (`http://127.0.0.1:9000`, namespace `demo-uilovefoodapp-default-rtdb`) đã chuẩn bị sẵn giỏ hàng `CartList_v2` chứa `food_002` (`quantity=1`, `unitPriceVnd=119000`), dùng `PATCH /` đặt đồng thời `{"Category": false, "Foods": "invalid schema"}`, đợi cả hai luồng báo lỗi, **bấm `"Thử lại"` đúng 1 lần trong khi dữ liệu trên máy chủ vẫn đang sai**, sau đó mới khôi phục dữ liệu trên máy chủ mà **không bấm lần 2, không thoát màn hình, không restart app**, rồi tiếp tục theo dõi qua mốc **>11,5 giây** kể từ lúc bấm `"Thử lại"`:

| Màn hình & Thứ tự khôi phục RTDB | Số lần bấm `"Thử lại"` | Thế hệ đồng bộ (`syncGeneration`) & Listener | `Pixel_7a` (API 35, `emulator-5554`) | `Pixel_8_Pro` (API 36, `emulator-5556`) | Trạng thái sau >11 giây & Giỏ hàng |
|---|---|---|---|---|---|
| **1. `FoodDetailScreen` (`food_001` Margherita, `qty=2`, `178.000 ₫`) — Khôi phục `Category` trước, `Foods` sau (+1,2s)** | **1 lần** (khi RTDB vẫn là `false` & `"invalid schema"`) | `gen=2 → gen=3` (`reason=manual_retry_menu_sync`); 1 listener `/Category` + 1 listener `/Foods` cùng `gen=3` | `PID=7079` (giữ nguyên); phục hồi UI đầy đủ sau **`5.044 ms`** (gồm `1.200 ms` trễ chủ đích giữa 2 PUT); giữ `food_001`, `qty=2`, `178.000 ₫`, nút `Thêm vào giỏ` bật | `PID=5088` (giữ nguyên); phục hồi UI đầy đủ sau **`5.074 ms`** (gồm `1.200 ms` trễ chủ đích); giữ `food_001`, `qty=2`, `178.000 ₫`, nút `Thêm vào giỏ` bật | Sau **>11,5s**: **0** log timeout `/Foods`, màn hình khỏe mạnh, `CartList_v2` giữ nguyên `food_002 (qty=1)` |
| **2. `FoodDetailScreen` (`food_001`, `qty=2`) — Khôi phục `Foods` trước, `Category` sau (+1,0s)** | **1 lần** (khi RTDB vẫn đang sai) | `gen=3 → gen=4` (`reason=manual_retry_menu_sync`); cả 2 listener cùng `gen=4` | `PID=7079` (giữ nguyên); phục hồi sau **`2.546 ms`**, giữ `qty=2`, `178.000 ₫` | `PID=5088` (giữ nguyên); phục hồi sau **`2.325 ms`**, giữ `qty=2`, `178.000 ₫` | Sau **>11,0s**: **0** log timeout, giữ nguyên món & giỏ |
| **3. `FoodDetailScreen` (`food_001`, `qty=2`) — Khôi phục đồng thời (`PATCH /`)** | **1 lần** (khi RTDB vẫn đang sai) | `gen=4 → gen=5` (`reason=manual_retry_menu_sync`); cả 2 listener cùng `gen=5` | `PID=7079` (giữ nguyên); phục hồi sau **`1.262 ms`**, giữ `qty=2`, `178.000 ₫` | `PID=5088` (giữ nguyên); phục hồi sau **`1.365 ms`**, giữ `qty=2`, `178.000 ₫` | Sau **>11,0s**: **0** log timeout, Back về `ItemList ("Pizza")` đúng back stack |
| **4. `ItemListScreen` (`cat_001` — `"Pizza"`) — Khôi phục đồng thời (`PATCH /`)** | **1 lần** (khi RTDB vẫn đang sai) | `gen=5 → gen=6` (`reason=manual_retry_menu_sync`); cả 2 listener cùng `gen=6` | `PID=7079` (giữ nguyên); phục hồi danh sách Pizza sau **`1.249 ms`** | `PID=5088` (giữ nguyên); phục hồi danh sách Pizza sau **`1.503 ms`** | Sau **>11,0s**: **0** log timeout, Back về `Home` đúng back stack |
| **5. `HomeScreen` — Bấm 1 lần nút `"Thử lại"` trên (`CategorySection`) khi cả 2 lỗi** | **1 lần** (nút trên) | `gen=6 → gen=7` (`reason=retry_categories`, `preserveCategories=false`, `preserveFoods=false`); cả 2 listener cùng `gen=7` | `PID=7079` (giữ nguyên); **cả Danh mục lẫn Món nổi bật** cùng tự phục hồi sau **`2.507 ms`** | `PID=5088` (giữ nguyên); **cả Danh mục lẫn Món nổi bật** cùng tự phục hồi sau **`2.733 ms`** | Không cần bấm lần 2 ở mục Món nổi bật |
| **6. `HomeScreen` — Bấm 1 lần nút `"Thử lại"` dưới (`FeaturedFoods`) khi cả 2 lỗi** | **1 lần** (nút dưới) | `gen=7 → gen=8` (`reason=manual_retry_menu_sync`, `preserveCategories=false`, `preserveFoods=false`); cả 2 listener cùng `gen=8` | `PID=7079` (giữ nguyên); **cả Danh mục lẫn Món nổi bật** cùng tự phục hồi sau **`2.567 ms`** | `PID=5088` (giữ nguyên); **cả Danh mục lẫn Món nổi bật** cùng tự phục hồi sau **`2.615 ms`** | Sau **>11,0s**: **0** log timeout; `CartList_v2` trước & sau khớp tuyệt đối |

- **Nguồn đo listener & thế hệ đồng bộ:**
  1. *Tại JVM (`FoodRepositoryImplTest` L1221–L1431):* bắt trực tiếp `addValueEventListener` / `removeEventListener` bằng MockK — xác nhận số listener đang hoạt động luôn bằng **`1`** cho `/Category` (`categoryListeners.size - removedCategoryListeners.size == 1`), **`1`** cho `/Foods` (`foodsListeners.size - removedFoodsListeners.size == 1`), và **`1`** cho `/StoreSettings` (`settingsListeners.size == 1`, không bị nhân đôi hay gắn lại khi retry thực đơn).
  2. *Tại ViewModel & Compose (`FoodDetailViewModelTest`, `ItemListViewModelTest`, `HomeViewModelTest`, `ReviewFixesComposeTest`):* bộ đếm spy trên `FakeFoodRepository` / `FakeComposeFoodRepository` xác nhận mỗi cú nhấn `"Thử lại"` khi lỗi kép chỉ tăng `menuSyncRetryCount` đúng **`+1`** (`categoriesRetryCount == 0`, `foodsRetryCount == 0`, `storeSettingsRetryCount == 0`).
  3. *Tại Firebase Android SDK thật & Live AVDs (`FirebaseSdkEmulatorIntegrationTest` + `adb logcat`):* log `FoodRepositoryImpl` trên `Pixel_7a` (`PID 7079`) và `Pixel_8_Pro` (`PID 5088`) ghi nhận từng cặp `Menu resync gen=3..8` → `Menu sync verified gen=3..8` tương ứng 1-1 với từng lần nhấn `"Thử lại"`, và **`timeoutLogs = 0`** (`Timed out waiting for Firebase snapshot` xuất hiện **0** lần trên cả 2 thiết bị).

---

### 3.2. Kết quả kiểm tra hồi quy P2-01 cũ & TC18 Process Death trên cả 2 AVD

| Kịch bản hồi quy | `Pixel_7a` (API 35, `emulator-5554`) | `Pixel_8_Pro` (API 36, `emulator-5556`) | Kết quả |
|---|---|---|---|
| **Nền 8 giây với giỏ trống + đổi `food_001/isAvailable=false` khi đang nền + nhấn thêm ngay khi trở lại** | `PID=7656` (giữ nguyên); nền `8.367 ms`; cú nhấn ngay khi vừa foreground (`+250ms`) và sau khi hiện `Tạm hết hàng` đều bị chặn → `CartList_v2` giữ `null` | `PID=5605` (giữ nguyên); nền `8.419 ms`; cú nhấn ngay khi vừa foreground (`+250ms`) và sau khi hiện `Tạm hết hàng` đều bị chặn → `CartList_v2` giữ `null` | **PASS** |
| **Nền 12 giây với giỏ có sẵn `food_002 (qty=1)` + đổi `food_001/isAvailable=false` khi đang nền + nhấn thêm ngay khi trở lại** | `PID=7656` (giữ nguyên); nền `12.383 ms`; cú nhấn ngay khi vừa resume bị chặn, UI tự cập nhật `Tạm hết hàng`; `CartList_v2` giữ nguyên duy nhất `food_002 (119000, qty=1)` | `PID=5605` (giữ nguyên); nền `12.488 ms`; cú nhấn ngay khi vừa resume bị chặn, UI tự cập nhật `Tạm hết hàng`; `CartList_v2` giữ nguyên duy nhất `food_002 (119000, qty=1)` | **PASS** |
| **Reconnect sau >10s nền khi dữ liệu trên RTDB không đổi + Không tự thêm lại (0 auto-replay)** | `PID=7656` (giữ nguyên); thoát `Đang đồng bộ…`, trở về `Verified` (`Thêm vào giỏ` bật lại); **0** cú nhấn bị chặn trước đó tự ghi lại vào `CartList_v2` | `PID=5605` (giữ nguyên); thoát `Đang đồng bộ…`, trở về `Verified`; **0** cú nhấn bị chặn tự ghi lại vào `CartList_v2` | **PASS** |
| **Giá lẻ `81234.75`, đổi giá `89000 → 95000`, ẩn món `isActive=false`, ảnh HTTPS (`TC28`), lỗi riêng `StoreSettings` (`shippingFeeVnd="oops"`)** | Giá `81234.75` và `isActive=false` bị chặn (`Món ăn hiện không còn phục vụ…`); giá `95.000 ₫` cập nhật live; ảnh HTTPS an toàn; khi chỉ `StoreSettings` lỗi, bấm `Thêm vào giỏ` ghi đúng `food_001 (89000, qty=2)` cạnh `food_002 (119000, qty=1)` | Tương tự 100%: bảo toàn `food_002 (119000, qty=1)` và ghi thêm đúng `food_001 (89000, qty=2)` khi thực đơn đã `Verified` | **PASS** |
| **TC18 Process Death (`HOME → am kill → Recents`)** | **PID đổi:** `7656` → `null` → **`8199`**; khôi phục đúng `food_006 (Pizza đại tiệc thịt nướng)`, `qty=3`, tổng `477.000 ₫`, Back → `Pizza` → `Home` | **PID đổi:** `5605` → `null` → **`6033`**; khôi phục đúng `food_006 (Pizza đại tiệc thịt nướng)`, `qty=3`, tổng `477.000 ₫`, Back → `Pizza` → `Home` | **PASS** |
| **Kiểm tra logcat toàn phiên** | `timeoutLogs=0`, `ClassMapper=0`, `FATAL EXCEPTION=0`, `foodapp-6ac14=0` | `timeoutLogs=0`, `ClassMapper=0`, `FATAL EXCEPTION=0`, `foodapp-6ac14=0` | **PASS** |

---

### 3.3. Liên kết ảnh chụp màn hình (`android screen capture`, đã mở xem trực tiếp 16/16 ảnh)

Toàn bộ 16 ảnh lưu tại `docs/asset-review/task-03-2-4/` và đã được mở kiểm tra trực tiếp từng ảnh (tiếng Việt hiển thị rõ ràng, không lỗi bố cục, không trùng banner):

| Kịch bản kiểm chứng | `Pixel_7a` (API 35) | `Pixel_8_Pro` (API 36) |
|---|---|---|
| 1. `FoodDetailScreen` trước khi gây lỗi kép (`food_001`, `qty=2`, `178.000 ₫`) | [p7a-01-detail-before-dual-error.png](asset-review/task-03-2-4/p7a-01-detail-before-dual-error.png) | [p8p-01-detail-before-dual-error.png](asset-review/task-03-2-4/p8p-01-detail-before-dual-error.png) |
| 2. `FoodDetailScreen` khi `Category=false` & `Foods="invalid schema"` | [p7a-02-detail-dual-error.png](asset-review/task-03-2-4/p7a-02-detail-dual-error.png) | [p8p-02-detail-dual-error.png](asset-review/task-03-2-4/p8p-02-detail-dual-error.png) |
| 3. `FoodDetailScreen` tự phục hồi sau **1 lần bấm `"Thử lại"`** & ổn định qua mốc **>11,5 giây** (`qty=2`, `178.000 ₫`) | [p7a-03-detail-recovered-past11s.png](asset-review/task-03-2-4/p7a-03-detail-recovered-past11s.png) | [p8p-03-detail-recovered-past11s.png](asset-review/task-03-2-4/p8p-03-detail-recovered-past11s.png) |
| 4. `ItemListScreen` (`Pizza`) tự phục hồi sau **1 lần bấm `"Thử lại"`** & ổn định qua >11 giây | [p7a-04-itemlist-single-retry-recovered.png](asset-review/task-03-2-4/p7a-04-itemlist-single-retry-recovered.png) | [p8p-04-itemlist-single-retry-recovered.png](asset-review/task-03-2-4/p8p-04-itemlist-single-retry-recovered.png) |
| 5. `HomeScreen` khi cả Danh mục và Món nổi bật cùng lỗi (trong khi `StoreSettings` vẫn xanh) | [p7a-05-home-dual-error.png](asset-review/task-03-2-4/p7a-05-home-dual-error.png) | [p8p-05-home-dual-error.png](asset-review/task-03-2-4/p8p-05-home-dual-error.png) |
| 6. `HomeScreen` phục hồi cả 2 khu vực chỉ với **1 lần bấm `"Thử lại"`** & ổn định qua >11 giây | [p7a-06-home-single-retry-recovered.png](asset-review/task-03-2-4/p7a-06-home-single-retry-recovered.png) | [p8p-06-home-single-retry-recovered.png](asset-review/task-03-2-4/p8p-06-home-single-retry-recovered.png) |
| 7. Hồi quy P2-01 cũ: sau 12s nền trên cùng PID, món hết hàng bị chặn (`Tạm hết hàng`) | [p7a-07-bg12s-oos-blocked-same-pid.png](asset-review/task-03-2-4/p7a-07-bg12s-oos-blocked-same-pid.png) | [p8p-07-bg12s-oos-blocked-same-pid.png](asset-review/task-03-2-4/p8p-07-bg12s-oos-blocked-same-pid.png) |
| 8. Hồi quy TC18 Process Death (`am kill` → Recents, PID mới, khôi phục `food_006` `qty=3`, `477.000 ₫`) | [p7a-08-tc18-process-death-new-pid.png](asset-review/task-03-2-4/p7a-08-tc18-process-death-new-pid.png) | [p8p-08-tc18-process-death-new-pid.png](asset-review/task-03-2-4/p8p-08-tc18-process-death-new-pid.png) |

---

## 4. Công cụ Android CLI, Android Skills, Format, Kết quả Kiểm thử, Đối chiếu Hằng số và Hướng dẫn Chạy lại

### 4.1. Android CLI & Android Skills đã sử dụng thực tế

- **Android CLI:** phiên bản `1.1.17123800` (launcher `1.0.16625370`, `C:\Users\hai.tran3\AppData\AndroidCLI\android.exe`, SDK `C:\Users\hai.tran3\AppData\Local\Android\Sdk`).
  - Các lệnh đã chạy thực tế (tất cả `exit=0`):
    - `android info`
    - `android skills list`
    - `android skills find testing` → tìm thấy `appfunctions`, `testing-setup`
    - `android skills find firebase` → `No skills found matching 'firebase'` (ghi nhận không có skill Firebase riêng; sử dụng tài liệu Firebase RTDB chính thức + RTDB Emulator thật)
    - `android sdk list`
    - `android emulator list` → `Pixel_7a`, `Pixel_8_Pro`
    - `android emulator start --cold --headless Pixel_7a` & `Pixel_8_Pro`
    - `android layout --device=<serial> --flat --full` (dùng xuyên suốt script E2E để đọc cây UI và tọa độ nút thực tế trên cả 2 AVD)
    - `android screen capture --device=<serial> --output=<path>` (chụp toàn bộ 16 ảnh PNG trong `docs/asset-review/task-03-2-4/`)
    - `android analyze --analysis=basic,optimization app\build\outputs\apk\debug\app-debug.apk` → Uncompressed DEX `40,113,304` bytes (`38.25 MB`), `exit=0`
    - `android analyze --analysis=basic,optimization app\build\outputs\apk\release\app-release-unsigned.apk` → Uncompressed DEX `6,416,352` bytes (`6.12 MB`), Heuristic Obfuscation `64.40%`, `exit=0`
- **Android Skills đã đọc (`SKILL.md`) và áp dụng:**
  - `android-cli` (`C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md`): vận hành AVD headless, kiểm tra cây giao diện `android layout`, chụp ảnh `android screen capture`, và phân tích APK `android analyze`.
  - `testing-setup` (`C:\Users\hai.tran3\.gemini\config\skills\testing-setup\SKILL.md`): tổ chức kiểm thử nhiều lớp cho `P3-01` (JVM unit test cho Repository + 3 ViewModels, Compose UI test cho 3 Routes, và instrumented test qua Firebase Android SDK thật trên cả 2 mức API 35 & 36).
  - `systematic-debugging` (`C:\Users\hai.tran3\.gemini\config\plugins\superpowers\skills\systematic-debugging\SKILL.md`) & `verification-before-completion` (`C:\Users\hai.tran3\.gemini\config\plugins\superpowers\skills\verification-before-completion\SKILL.md`): phân tích chính xác nguyên nhân gốc trước khi sửa; format xong mới chạy lại toàn bộ các bộ kiểm thử để thu bằng chứng cuối cùng.

---

### 4.2. Đối chiếu hằng số timeout & cooldown với mã nguồn hiện tại

Theo mục 6.4 của prompt Task 3.2.4, đã đối chiếu trực tiếp các hằng số trong `app/src/main/java/com/example/foodapp/data/repository/FoodRepositoryImpl.kt` (`L61–L64`, `L873–L877`) và **giữ nguyên 100%, không sửa hằng số chỉ để khớp câu chữ báo cáo cũ**:

| Hằng số trong `FoodRepositoryImpl.kt` | Dòng sau format | Giá trị thực tế trong source | Vai trò thực tế |
|---|---|---|---|
| `DEFAULT_CART_VERIFY_TIMEOUT_MILLIS` | `L63`, `L876` | **`4_000L` (`4.000 ms`)** | Thời gian chờ tối đa của `verifyOrderableFoodForCart(foodId)` để nhận thế hệ `MenuSyncState.Verified(gen >= verifyGen)` từ máy chủ trước khi từ chối ghi giỏ với `Unverified(SYNC_TIMEOUT / DISCONNECTED)`. *(Lưu ý: mục 5.3 báo cáo Task 3.2.3 từng ghi nhầm trong lời văn là "10s" theo `initialConnectTimeoutMillis`, trong khi hằng số thực tế ở source tại mốc review là `4.000 ms`).* |
| `DEFAULT_RECONNECT_COOLDOWN_MILLIS` | `L64`, `L877` | **`1_500L` (`1.500 ms`)** | Khoảng thời gian gộp chống bão reconnect trong `performCoalescedReconnect(reason)` (`L563–L579`). *(Lưu ý: mục 1.2 báo cáo Task 3.2.3 từng ghi nhầm là `2_000L`, trong khi hằng số thực tế ở source tại mốc review là `1.500 ms`).* |
| `DEFAULT_INITIAL_CONNECT_TIMEOUT_MILLIS` | `L77`, `L874` | **`10_000L` (`10.000 ms`)** | Tổng thời gian chờ snapshot đầu tiên của `observeNode` và tổng hạn watchdog của `startBoundedMenuResync`. |
| `DEFAULT_HALF_OPEN_RECONNECT_THRESHOLD_MILLIS` | `L62`, `L875` | **`3_000L` (`3.000 ms`)** | Ngưỡng probe 3 giây trước khi thử tối đa 1 lần reconnect có kiểm soát cho kết nối half-open. |
| `DEFAULT_STOP_TIMEOUT_MILLIS` | `L76`, `L873` | **`5_000L` (`5.000 ms`)** | Thời gian giữ upstream của `SharingStarted.WhileSubscribed(5_000L)`. |

---

### 4.3. Kết quả Format và Toàn bộ Bộ Kiểm thử sau Format (So sánh với Baseline Task 3.2.3)

*(Không có file `.java` nào bị chỉnh sửa trong Task 3.2.4 nên không phát sinh đối tượng chạy `google-java-format` AOSP; toàn bộ 10 file `.kt` và 2 file `.mjs` chỉnh sửa đều đã được format và kiểm tra dry-run/check đạt `exit=0`).*

| Bộ kiểm thử / Lệnh thực tế | Baseline Task 3.2.3 | Kết quả Task 3.2.4 (Sau Format) | Exit code | Trạng thái |
|---|---|---|---|---|
| `java -jar C:\Users\hai.tran3\AppData\Local\Temp\momentbox-ktfmt-0.54.jar --kotlinlang-style --dry-run --set-exit-if-changed <10 file .kt>` | PASS | **10/10 file `.kt` đạt chuẩn `ktfmt 0.54`** | `0` | **PASS** |
| `npx --yes prettier@3.6.2 --print-width 110 --trailing-comma es5 --check scripts/firebase/harness-lifecycle.mjs scripts/firebase/tests/harness-isolation.test.mjs` | PASS | **2/2 file `.mjs` đạt chuẩn `Prettier 3.6.2`** | `0` | **PASS** |
| `node scripts/firebase/validate-seed.mjs --self-test` | `23/23` | **`23/23` PASS** | `0` | **PASS** |
| `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9110` | `18/18` | **`18/18` PASS** | `0` | **PASS** |
| `node --test scripts/firebase/tests/*.test.mjs` — Lượt 1 (`FOODAPP_TEST_EMULATOR_URL=http://127.0.0.1:9110`) | `49/49` | **`51/51` PASS** *(+2 test tổng hợp mới cho `P2-01` & `P3-02` trên `DEFAULT_PROCESS_ADAPTER`)* | `0` | **PASS** |
| `node --test scripts/firebase/tests/*.test.mjs` — Lượt 2 liên tiếp (`http://127.0.0.1:9110`) | `49/49` | **`51/51` PASS** | `0` | **PASS** |
| `node scripts/firebase/verify-review-findings.mjs` | `8/8` | **`8/8` PASS** *(Emulator sở hữu riêng `dbPort=65180`, `hubPort=65181`, `dbPid=3092`)* | `0` | **PASS** |
| `.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue` | `53/53` JVM; Lint `0` errors / `35` warnings | Debug & Release APK build thành công; **`57/57` JVM unit tests PASS** *(+4 test mới cho `FoodRepositoryImpl`, `FoodDetailViewModel`, `ItemListViewModel`, `HomeViewModel`)*; Lint **`0` errors, `35` warnings** | `0` | **PASS** |
| `$env:ANDROID_SERIAL="emulator-5554"; .\gradlew.bat :app:connectedDebugAndroidTest` (`Pixel_7a` API 35) | `16/16` | **`18/18` PASS** *(+1 Compose test P3-01, +1 Real Firebase SDK test P3-01)* | `0` | **PASS** |
| `$env:ANDROID_SERIAL="emulator-5556"; .\gradlew.bat :app:connectedDebugAndroidTest` (`Pixel_8_Pro` API 36) | `16/16` | **`18/18` PASS** *(+1 Compose test P3-01, +1 Real Firebase SDK test P3-01; tổng **36/36** trên 2 AVD)* | `0` | **PASS** |
| Live dual-AVD E2E (`Pixel_7a` API 35 & `Pixel_8_Pro` API 36 trên RTDB Emulator `127.0.0.1:9000`) | PASS | **100% PASS** trên cả 2 AVD (`P3-01` trên Detail/ItemList/Home với 3 thứ tự khôi phục + theo dõi >11s, hồi quy nền 8s/12s, reconnect không đổi dữ liệu, giá lẻ, TC28, TC18); 16/16 ảnh chụp đã kiểm tra | `0` | **PASS** |
| `git diff --check` | PASS | **0 lỗi whitespace / conflict marker** | `0` | **PASS** |

---

### 4.4. Nhật ký các lần lỗi trung gian trong quá trình phát triển và cách khắc phục

1. **Lần chạy đầu `harness-isolation.test.mjs` thất bại 1 subcase (`Task 3.2.4 P2-01`):** Trong `killProcessTree` (`harness-lifecycle.mjs`), trường `childExited` đã được gắn vào `err.details` ở nhánh `res.status !== 0` nhưng thiếu ở hai nhánh `if (res.error)` và `if (res.signal)`. **Khắc phục:** bổ sung `childExited` vào cả hai nhánh (`L551`, `L568`), format lại và chạy lại đạt **51/51 PASS** cả 2 lượt liên tiếp.
2. **Lỗi biên dịch `FoodRepositoryImplTest.kt:1272` ở lần chạy Gradle sau format đầu tiên:** Dùng cú pháp SAM `FirebaseConnectionController { _, _ -> }` cho một Kotlin `interface` thông thường (không khai báo `fun interface`). **Khắc phục:** đổi sang `object : FirebaseConnectionController { override fun reconnect(...) {} }`, chạy lại `ktfmt 0.54` (`exit=0`) và chạy lại trọn bộ lệnh Gradle đạt **57/57 JVM PASS**, Lint **0 errors / 35 warnings**.

---

### 4.5. Hướng dẫn chạy lại kiểm chứng (Windows PowerShell)

1. **Bộ kiểm thử Node & Harness (dùng instance RTDB Emulator tách riêng, ví dụ cổng `9110`, không chạm instance Android cổng `9000`):**
   ```powershell
   $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
   $env:Path = "$env:JAVA_HOME\bin;$env:Path"
   $env:FOODAPP_TEST_EMULATOR_URL = "http://127.0.0.1:9110"
   # Khởi động một RTDB Emulator tạm trên 127.0.0.1:9110 ở cửa sổ riêng, sau đó chạy:
   node scripts/firebase/validate-seed.mjs --self-test
   node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url $env:FOODAPP_TEST_EMULATOR_URL
   node --test scripts/firebase/tests/*.test.mjs
   node --test scripts/firebase/tests/*.test.mjs
   node scripts/firebase/verify-review-findings.mjs
   ```
2. **Bộ kiểm thử Android Build, JVM, Lint và Instrumented Tests trên từng AVD (instance RTDB cổng `9000` đã seed riêng):**
   ```powershell
   # Khởi động RTDB Emulator trên 127.0.0.1:9000 ở cửa sổ riêng, sau đó seed và chạy tuần tự từng AVD:
   node scripts/firebase/import-seed-emulator.mjs --emulator-url http://127.0.0.1:9000
   .\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue

   $env:ANDROID_SERIAL = "emulator-5554"
   .\gradlew.bat :app:connectedDebugAndroidTest

   node scripts/firebase/import-seed-emulator.mjs --emulator-url http://127.0.0.1:9000
   $env:ANDROID_SERIAL = "emulator-5556"
   .\gradlew.bat :app:connectedDebugAndroidTest

   git diff --check
   ```

---

## 5. Phần chưa xác minh (`PARTIAL` / `BLOCKED` / `NOT RUN`), rủi ro còn lại, dọn tài nguyên và đánh giá sẵn sàng

### 5.1. Các hạng mục `PARTIAL` / `BLOCKED` / `NOT RUN`

| Hạng mục | Trạng thái | Ghi chú trung thực |
|---|---|---|
| Thực thi nhánh POSIX (`ps -p ... -o pid=,ppid=,lstart=,args=` & `process.kill(pid, "SIGTERM")`) trên kernel Linux/macOS thật | **`NOT RUN`** | Máy phát triển là Windows (`win32`); logic phân loại `ps` và `SIGTERM`/`ESRCH`/`EPERM` đã được kiểm thử qua unit matrix với `platform: "linux"`, chưa chạy trên máy Linux/macOS thật. |
| Kiểm thử chuyển mạng di động 4G/5G ↔ Wi-Fi trên thiết bị Android vật lý | **`NOT RUN`** | Đã kiểm chứng trên 2 AVD (`Pixel_7a` API 35 & `Pixel_8_Pro` API 36) với RTDB Emulator thật, nền >8s–12s và lỗi schema thực tế; chưa chạy trên điện thoại vật lý gắn SIM thật. |
| Tái hiện PID reuse của hệ điều hành trên tiến trình thật | **`PARTIAL`** *(theo đúng yêu cầu an toàn)* | Prompt yêu cầu rõ **không tạo tình huống PID tái sử dụng thật và không dừng tiến trình ngoài phiên**. Hành vi chống PID reuse đã được chứng minh xuyên qua `handle.stop()` trên `DEFAULT_PROCESS_ADAPTER` bằng mô phỏng bảng tiến trình ở ranh giới `node:child_process`, kết hợp chạy vòng đời thật của Firebase Emulator cho đường thành công và đường lỗi assertion sau startup. |

### 5.2. Rủi ro còn lại

1. **Khoảng thời gian cực ngắn giữa `verifyOwnedProcessState` và `taskkill` trên Windows:** Dù `cleanupAttempt` đã xác minh đầy đủ `pid + name + creationDate + commandLine` ngay sát trước mỗi lời gọi `taskkill` (loại bỏ hoàn toàn cửa sổ PID reuse giữa các lần retry và sau khi child đã thoát), các hệ điều hành phổ thông như Windows/POSIX không cung cấp syscall nguyên tử `kill-by-(pid, creationDate)` cho cây tiến trình từ Node.js thuần. Trên thực tế hệ điều hành chỉ xoay vòng PID sau hàng nghìn tiến trình mới, nên rủi ro trong vài mili-giây giữa hai lệnh liên tiếp là cực thấp.
2. **POSIX `killProcessTree` dùng `process.kill(pid, "SIGTERM")` đơn lẻ:** Khi chạy trên Linux/macOS trong tương lai, nếu CLI bọc tiến trình Java con không tự chuyển tiếp `SIGTERM`, vòng lặp hậu kiểm `verifyOwnedProcessState(verifiedDbPid, verifiedDbIdentity)` trong `cleanupAttempt` (`L1250–L1263`) sẽ phát hiện DB con còn sống và gửi lệnh dừng riêng cho `verifiedDbPid`, tuy nhiên nhánh này cần được xác minh thực tế nếu sau này chạy CI trên Linux/macOS.
3. **Reflection xóa `cachedHost` chỉ trong bản `debug` (`DebugEmulatorFirebaseConnectionController`):** Phụ thuộc tên trường nội bộ của `firebase-database:23.0.0` khi làm việc với RTDB Emulator qua `10.0.2.2`; bản `release` hoàn toàn không chứa reflection hay mã Emulator.

### 5.3. Kết quả khôi phục dữ liệu và dọn tài nguyên cuối phiên

- **Khôi phục seed chuẩn trước khi tắt Emulator:** Đã chạy `node scripts/firebase/import-seed-emulator.mjs --emulator-url http://127.0.0.1:9000` → `FINAL_RESEED_EXIT=0`, `[PASS]` 100% `deepEqualNormalized` với `docs/seed/firebase-seed.json` (9 danh mục, 64 món ăn, 12 trường `StoreSettings`).
- **Tài nguyên tiến trình, thiết bị và cổng mạng:**
  - Đã tắt sạch cả hai AVD (`emulator-5554`, `emulator-5556`) và dừng RTDB Emulator; `adb devices` trống (`0` thiết bị đang chạy).
  - Toàn bộ các cổng `9000`, `4000`, `4400`, `9110`, `4410` đều được xác nhận ở trạng thái **`FREE`**.
  - Đã dọn sạch `database-debug.log` và `firebase-debug.log` tạm thời tại thư mục gốc repo.
- **Toàn vẹn 5 file được bảo vệ (SHA-256 khớp 100% với mốc đầu phiên):**
  - `app/google-services.json`: `1949BE0E3FC0AF0559248FBEB4EC229ACA642627DE207A7018D66979EAD12C2C`
  - `firebase.json`: `477AD94730497B2135B2B04FF471351D7F6243058DE2A12B4527C59738E10266`
  - `database.rules.json`: `F43D1B5F42A8C89557D1CD45E94BB325C992B7FAA25FB2F2498C80118636A568`
  - `docs/seed/firebase-seed.json`: `259B43E8111E30C835EF65CB7C17CB65AA9B79C0525295016073B767FA8F12C3`
  - `C:\BACKUP\FoodAppFirebaseBackups\foodapp-rtdb-backup-20261214-091357.json`: `9FDB17A6829332D2BF9F345E12796A40DAEB1076712299C2EE4E4B8C44864804`

### 5.4. Đánh giá riêng biệt: Khả năng bắt đầu Task 4 vs Khả năng phát hành Production

- **Khả năng bắt đầu Task 4 (Room Cart & Migration khỏi TinyDB):** **SẴN SÀNG** (ngay sau khi Codex independent code review phê duyệt báo cáo này). Toàn bộ 3 phát hiện của vòng review Task 3.2.3 đã được xử lý tận gốc, không còn lỗ hổng dừng nhầm PID thay thế, không đánh dấu dừng giả khi truy vấn tiến trình lỗi, một lần `"Thử lại"` phục hồi đồng bộ cả `Category` và `Foods` trên mọi màn hình mà không bị timeout muộn sau 10 giây, và toàn bộ bộ test (`23` validator, `18` acceptance, `51x2` Node, `8` harness, `57` JVM, `18x2` instrumented, `lintDebug 0 errors`) đều xanh.
- **Khả năng phát hành Production:** **CHƯA SẴN SÀNG**. Ứng dụng hiện mới hoàn thiện tầng đọc thực đơn realtime và giỏ hàng tạm trên môi trường Emulator cục bộ; cần hoàn thành các giai đoạn tiếp theo trong kế hoạch phát triển gồm: Room Database cho giỏ hàng (Task 4), Firebase Authentication & phân quyền `Roles`, luồng đặt hàng/Checkout/COD, quản trị đơn hàng & thực đơn, kiểm thử trên thiết bị vật lý với mạng thực tế, cấu hình release signing và quy trình triển khai Security Rules lên môi trường thật có kiểm soát.
