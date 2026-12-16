# Task 4.1.3 — Verification Evidence Index & Execution Ledger

Tài liệu này tổng hợp danh mục bằng chứng kiểm thử đã lọc thông tin máy (hostname/đường dẫn người dùng cục bộ đã được ẩn thành `redacted-host` / `<redacted>`), tách bạch **trước sửa**, **lỗi trung gian** và **kết quả cuối cùng sau format**.

## 1. Tài liệu & công cụ kiểm toán

- Diff riêng Task 4.1.3 (11 file Kotlin so với snapshot đầu task): [task-04-1-3-diff.patch](task-04-1-3-diff.patch) (`127,799` bytes)
- Đối chiếu SHA-256 toàn working tree (`542` file baseline, `19/19` protected `MATCH`, `11/11` modified, `0` drift ngoài phạm vi): [task-04-1-3-sha256-audit.md](task-04-1-3-sha256-audit.md)
- `HEAD` cơ sở bảo toàn: `d7fa55f939b163c3d87953b2dee49a4fd277b8a4`

## 2. Kết quả tái hiện TRƯỚC KHI SỬA (Before-Fix)

Thư mục XML đã lọc: `xml/before/`

| Bộ kiểm thử | Môi trường | Exit | Kết quả | Chi tiết lỗi tái hiện | XML |
|---|---|---:|---|---|---|
| `CodexGuest412` | JVM | `1` | 1/4 PASS, 3/4 FAIL | `staleSavedNoteReassignedToB`: `expected:<[]> but was:<[PRIVATE_A]>`; `backgroundBeforeVerify`: `verifyCount=1 rows=[PRE_VERIFY]`; `retryInitialRead`: `Retry reads=1 state=ReadError expected:<2> but was:<0>`; `guestAppearsWhileQueuedForFirstOwner`: PASS | [TEST-com.example.foodapp.feature.CodexGuest412.xml](xml/before/TEST-com.example.foodapp.feature.CodexGuest412.xml) |
| `CodexRoom412` | `Pixel_8_Pro` API 36 | `1` | 0/2 PASS, 2/2 FAIL | `rotatedDraftCrossesGuest`: `expected:<[(, 2)]> but was:<[(PRIVATE_A, 2)]>`; `retryAfterFirstReadError`: `owner reads=1 after retry=ReadError expected:<2> but was:<0>` | [CodexRoom412_api36_before.xml](xml/before/CodexRoom412_api36_before.xml) |
| `CodexPreVerify412` | `Pixel_8_Pro` API 36 | `1` | 1/2 PASS, 1/2 FAIL | `beforeVerify`: `old epoch=0 vs new=3 expected:<[Ít cay]> but was:<[Ít cay, PRE_VERIFY]>`; `rollbackAfterCreation`: PASS | [CodexPreVerify412_api36_before.xml](xml/before/CodexPreVerify412_api36_before.xml) |
| Chẩn đoán P3-02 trước sửa | `Pixel_8_Pro` API 36 | `0` | 5/5 lẻ + 3/3 cả lớp PASS; đo `android layout` & ảnh trước/sau IME | Nút `+` (`84 px / 28 dp`) dịch lên **263 px** (`[1206,1242][1290,1326]` → `[1206,979][1290,1063]`) khi IME (`[0,1984][1344,2992]`) mở và `FooterSection.imePadding()` dịch lên `936 px` | [Pixel_8_Pro_detail_before_ime.png](screenshots/p302_diag/Pixel_8_Pro_detail_before_ime.png), [Pixel_8_Pro_detail_with_ime.png](screenshots/p302_diag/Pixel_8_Pro_detail_with_ime.png) |

## 3. Lỗi TRUNG GIAN đã quan sát & lưu bằng chứng (Intermediate Failure — Tách khỏi kết quả cuối)

Thư mục XML đã lọc: `xml/intermediate_p302_api36_attempt1/`

- **Bối cảnh:** Sau bản thử đầu tiên cho P3-02 (chỉ thêm `runOnUiThread { currentFocus?.clearFocus() }; Espresso.closeSoftKeyboard()` ngay sau `waitUntil { detailVm.note.value == "PRIVATE_A" }`, chưa chờ Compose commit `EditableText == "PRIVATE_A"` và chưa dùng `Dispatchers.Main.immediate` cho `viewModel.note.collectAsStateWithLifecycle()`), chạy 10 lượt liên tiếp trên `Pixel_8_Pro` API 36 cho kết quả **8/10 PASS, 2/10 FAIL** (`run_05` và `run_08`).
- **Lỗi quan sát được:** `org.junit.ComparisonFailure: expected:<[PRIVATE_A]> but was:<[]>` tại dòng 787 (`assertEquals("PRIVATE_A", detailVm.note.value)`).
- **Nguyên nhân đã xác định:** `collectAsStateWithLifecycle()` mặc định dùng `AndroidUiDispatcher.Main` (bất đồng bộ theo frame), nên khi `runOnUiThread { currentFocus?.clearFocus() }` chạy trước lúc `OutlinedTextField(value = note)` recompose với `"PRIVATE_A"`, `CoreTextField.onBlur` / `EditProcessor` xử lý trên bộ đệm cũ `""` và gọi `onValueChange("")` xóa ngược `detailVm.note` về `""`.
- **XML thất bại được giữ nguyên làm bằng chứng trung gian:**
  - [run_05.xml](xml/intermediate_p302_api36_attempt1/run_05.xml) (`timestamp=2026-12-16T07:14:09`, `failures=1`)
  - [run_08.xml](xml/intermediate_p302_api36_attempt1/run_08.xml) (`timestamp=2026-12-16T07:14:44`, `failures=1`)
  - Các lượt còn lại cùng đợt: `run_01..04, 06..07, 09..10` (`failures=0`)

## 4. Kết quả CUỐI CÙNG sau format (`ktfmt 0.54`)

### 4.1. Build, JVM Official, Lint, Release Audit & Codex JVM Probes

- `ktfmt 0.54 --kotlinlang-style --dry-run --set-exit-if-changed` (11/11 file `.kt`): `exit=0`
- `.\gradlew.bat --max-workers=2 :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebugAndroidTest --continue`: `exit=0`
  - JVM official: **113/113 PASS** (`0` fail, `0` error, `0` skip) — XML tại `xml/final_jvm_official/` (12 file XML).
  - Lint debug: **0 errors / 36 warnings** (không tăng so với mốc Task 4.1.2 `0/36`).
  - Release APK: `app-release-unsigned.apk` (`12,625,083` bytes), `mapping.txt` (`37,094,886` bytes), `android analyze --analysis=basic,optimization` `exit=0` (`Uncompressed Dex Size: 6.57 MB`, `Dex Heuristic Obfuscation: 66.44%`), `RELEASE_MANIFEST_FORBIDDEN_HITS=0`, `BuildConfig` release chỉ chứa URL production.
- Codex JVM Probes (`xml/final_codex_jvm/`):
  - `CodexGuest412`: `exit=0`, **4/4 PASS** — [CodexGuest412 XML](xml/final_codex_jvm/CodexGuest412_TEST-com.example.foodapp.feature.CodexGuest412.xml)
  - `CodexGuest41`: `exit=0`, **3/3 PASS** — [CodexGuest41 XML](xml/final_codex_jvm/CodexGuest41_TEST-com.example.foodapp.feature.CodexGuest41.xml)
  - `CodexGuest411Extra`: `exit=1`, **3/4 PASS, 1/4 FAIL kỳ vọng** (`guestAppearsWhileQueuedForFirstOwner` lỗi tại `CodexGuest411Extra.kt:83` vì điểm chặn cũ `getOrCreateActiveGuestOwner` đã chuyển sang `addItemToNewFirstGuestIfNone` từ 4.1.2 và được kiểm chứng PASS trong `CodexGuest412`) — [CodexGuest411Extra XML](xml/final_codex_jvm/CodexGuest411Extra_TEST-com.example.foodapp.feature.CodexGuest411Extra.xml)

### 4.2. Firebase & Node Suite (Instance cô lập `127.0.0.1:9120`, Hub `4420`)

- `node scripts/firebase/validate-seed.mjs --self-test`: `exit=0`, **23/23 PASS**
- `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9120`: `exit=0`, **18/18 PASS**
- `node --test scripts/firebase/tests/*.test.mjs` (Lượt 1 trên cùng instance `9120`): `exit=0`, **57/57 PASS**
- `node --test scripts/firebase/tests/*.test.mjs` (Lượt 2 trên cùng instance `9120`): `exit=0`, **57/57 PASS**
- `node scripts/firebase/verify-review-findings.mjs` (instance động riêng `dbPort=63289`): `exit=0`, **8/8 PASS**

### 4.3. Android Instrumented & Codex Android Probes — `Pixel_7a` (API 35)

| Hạng mục | Exit | Kết quả | Timestamp XML | Tệp XML |
|---|---:|---|---|---|
| `CodexRoom412` | `0` | 2/2 PASS | `2026-12-16T07:32:15` | [CodexRoom412.xml](xml/final_api35_codex/CodexRoom412.xml) |
| `CodexPreVerify412` | `0` | 2/2 PASS | `2026-12-16T07:32:26` | [CodexPreVerify412.xml](xml/final_api35_codex/CodexPreVerify412.xml) |
| `Review411Stress` | `0` | 1/1 PASS (`0/30` missed) | `2026-12-16T07:32:41` | [Review411Stress.xml](xml/final_api35_codex/Review411Stress.xml) |
| P3-02 Lượt 01–05 (`--rerun`) | `0` × 5 | **5/5 PASS** | `07:32:55`, `07:33:07`, `07:33:19`, `07:33:31`, `07:33:43` | `xml/final_api35_p302/run_01.xml` .. `run_05.xml` |
| Full Official Suite (`--rerun`) | `0` | **47/47 PASS** (6 suites, 0 skip) | `2026-12-16T07:35:06` | [full_api35.xml](xml/final_api35_full/full_api35.xml) |

### 4.4. Android Instrumented & Codex Android Probes — `Pixel_8_Pro` (API 36)

| Hạng mục | Exit | Kết quả | Timestamp XML | Tệp XML |
|---|---:|---|---|---|
| `CodexRoom412` | `0` | 2/2 PASS | `2026-12-16T07:38:50` | [CodexRoom412.xml](xml/final_api36_codex/CodexRoom412.xml) |
| `CodexPreVerify412` | `0` | 2/2 PASS | `2026-12-16T07:39:03` | [CodexPreVerify412.xml](xml/final_api36_codex/CodexPreVerify412.xml) |
| `Review411Stress` | `0` | 1/1 PASS (`0/30` missed) | `2026-12-16T07:39:21` | [Review411Stress.xml](xml/final_api36_codex/Review411Stress.xml) |
| P3-02 Lượt 01–10 (`--rerun`) | `0` × 10 | **10/10 PASS** | `07:39:41`, `07:39:59`, `07:40:17`, `07:40:34`, `07:40:52`, `07:41:11`, `07:41:29`, `07:41:47`, `07:42:08`, `07:42:27` | `xml/final_api36_p302/run_01.xml` .. `run_10.xml` |
| Full Official Suite (`--rerun`) | `0` | **47/47 PASS** (6 suites, 0 skip) | `2026-12-16T07:44:22` | [full_api36.xml](xml/final_api36_full/full_api36.xml) |

### 4.5. Live E2E (Room SQLite + RTDB Emulator `10.0.2.2:9000` + TC18 + TC05 + TC28)

#### `Pixel_7a` (API 35) — `EXIT=0`

- Ảnh bằng chứng đã kiểm tra trực quan (7/7):
  - [01_portrait_font10_price_changed.png](screenshots/Pixel_7a/01_portrait_font10_price_changed.png)
  - [02_portrait_font15_price_changed.png](screenshots/Pixel_7a/02_portrait_font15_price_changed.png)
  - [03_landscape_font10_top.png](screenshots/Pixel_7a/03_landscape_font10_top.png)
  - [04_landscape_font15_top.png](screenshots/Pixel_7a/04_landscape_font15_top.png)
  - [05_landscape_font15_summary.png](screenshots/Pixel_7a/05_landscape_font15_summary.png)
  - [06_landscape_font15_edit_note_dialog.png](screenshots/Pixel_7a/06_landscape_font15_edit_note_dialog.png)
  - [07_landscape_font15_after_actions.png](screenshots/Pixel_7a/07_landscape_font15_after_actions.png)
- Room SQLite & hành vi xác minh:
  - Thêm `2× Pizza phô mai Margherita` (`89.000 ₫`) → `Foods/food_001` đổi `97.000 ₫` → UI tách rõ `178.000 ₫` vs `194.000 ₫` → ngang font 1.5 bấm `Cập nhật giá`, `+` (`2→3`), `-` (`3→2`), `Thêm ghi chú` (`"It cay"`) thành công và khớp Room.
  - OOS live (`isAvailable=false`): bấm `+` giữ nguyên `qty=2`, bấm `-` giảm về `qty=1`.
  - **TC18 Process Death:** `PID_BEFORE=9009` → `am kill` (`PID_DEAD=''`) → Recents reopen `PID_AFTER=9665`; bản ghi Room SQLite trước và sau trùng khớp 100% (`session_id=94e54041-a9b9-45d4-bc6a-9ed9ad03aa36`, `food_001`, `unit_price_vnd=97000`, `quantity=1`, `normalized_note="It cay"`).
  - **TC05 Cold Start + TC28 HTTPS:** `PID=9728`, Home hiển thị badge `1`, Logcat `FoodAsyncImage:D` ghi `onSuccess dataSource=NETWORK size=481x322 source=network scheme=https host=www.gstatic.com`.

#### `Pixel_8_Pro` (API 36) — `EXIT=0`

- Ảnh bằng chứng đã kiểm tra trực quan (7/7):
  - [01_portrait_font10_price_changed.png](screenshots/Pixel_8_Pro/01_portrait_font10_price_changed.png)
  - [02_portrait_font15_price_changed.png](screenshots/Pixel_8_Pro/02_portrait_font15_price_changed.png)
  - [03_landscape_font10_top.png](screenshots/Pixel_8_Pro/03_landscape_font10_top.png)
  - [04_landscape_font15_top.png](screenshots/Pixel_8_Pro/04_landscape_font15_top.png)
  - [05_landscape_font15_summary.png](screenshots/Pixel_8_Pro/05_landscape_font15_summary.png)
  - [06_landscape_font15_edit_note_dialog.png](screenshots/Pixel_8_Pro/06_landscape_font15_edit_note_dialog.png)
  - [07_landscape_font15_after_actions.png](screenshots/Pixel_8_Pro/07_landscape_font15_after_actions.png)
- Room SQLite & hành vi xác minh:
  - Đầy đủ chu trình giá `89.000 ₫ → 97.000 ₫` (`178.000 ₫` vs `194.000 ₫`), ngang font 1.5 `Cập nhật giá` / `+` / `-` / `Lưu ghi chú` (`"It cay"`), OOS live chặn `+` (`qty=2`) và cho `-` (`qty=1`).
  - **TC18 Process Death:** `PID_BEFORE=7405` → `am kill` (`PID_DEAD=''`) → Recents reopen `PID_AFTER=8038`; bản ghi Room SQLite trước và sau trùng khớp 100% (`session_id=ee5178f3-b6e6-492c-8038-37e9e3cc322d`, `food_001`, `unit_price_vnd=97000`, `quantity=1`, `normalized_note="It cay"`).
  - **TC05 Cold Start + TC28 HTTPS:** `PID=8088`, Home hiển thị badge `1`, Logcat `FoodAsyncImage:D` ghi `onSuccess dataSource=NETWORK size=550x368 source=network scheme=https host=www.gstatic.com`.

## 5. Dọn tài nguyên & trạng thái sau hoàn tất

- Seed `127.0.0.1:9000` khôi phục và đối chiếu deep-equal `9/64/12` (`exit=0`) trước khi dừng RTDB Emulator.
- `PORTS_LEFT=0` (cổng `9000/4000/4400/9120/4420`), `QEMU_LEFT=0`.
- Xóa `database-debug.log` phát sinh trong phiên và thư mục tạm giải nén ZIP Codex; 3 ZIP gốc trong `docs/asset-review/` giữ nguyên SHA-256.
- `app:assembleDebugAndroidTest` sạch (không gắn init script tạm): `exit=0`.
- `codegraph sync` (`exit=0`), `codegraph cycles` (`exit=0`, `0` vòng lặp).
