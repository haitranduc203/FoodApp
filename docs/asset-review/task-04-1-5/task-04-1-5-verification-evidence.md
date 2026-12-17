# Task 4.1.5 — Bằng chứng kiểm chứng & Nhật ký thực thi

Tài liệu này tổng hợp đầy đủ nhật ký lệnh, phiên bản công cụ, danh mục XML/log đã lọc thông tin máy cá nhân, lỗi trung gian và kết quả kiểm chứng cuối cùng sau lượt format cuối (`ktfmt 0.54`) cho **Task 4.1.5**.

- **Mốc Git HEAD:** `d7fa55f939b163c3d87953b2dee49a4fd277b8a4` (giữ nguyên toàn bộ thay đổi chưa commit tới Task 4.1.4).
- **Patch tương đối riêng Task 4.1.5:** [task-04-1-5-diff.patch](task-04-1-5-diff.patch) (`4 files changed, 1082 insertions(+), 168 deletions(-)`, `git apply --reverse --check` = `exit=0`).
- **Kiểm toán SHA-256 trước/sau:** [task-04-1-5-sha256-audit.md](task-04-1-5-sha256-audit.md) (`707` file baseline: `703` khớp tuyệt đối, `4/4` file sửa đúng phạm vi, `0` drift ngoài dự kiến).

---

## 1. Công cụ, Phiên bản & Android Skills đã sử dụng

| Công cụ / Skill | Phiên bản / Kết quả thực tế |
|---|---|
| Android CLI (`android`) | `1.1.17123800` (launcher `1.0.16625370`) — chạy `android --version`, `android info`, `android skills list`, `android sdk list`, `android emulator list`, `android analyze`, `android install`, `android layout --flat --full`, `android screen capture` |
| Android Skills đã đọc & áp dụng | `android-cli` (`SKILL.md`), `testing-setup` (`SKILL.md`) |
| CodeGraph CLI (`codegraph`) | `1.6.7` — `status` (`exit=0`, 245 files / 3,360 nodes / 9,378 edges), `explore` (`exit=0`, 76 symbols trên `FoodDetailViewModel` / `FoodDetailScreen` / `ObserveActiveGuestCartUseCase`), final `sync` (`exit=0`, 49 files), final `cycles` (`exit=0`, 0 circular imports) |
| JDK / Gradle / AGP / Kotlin / Room / Hilt | OpenJDK `25.0.3` / Gradle `9.6.0` / AGP `9.4.1` / Kotlin `2.2.10` / Room `2.8.5` / Hilt `2.59.2` / KSP `2.3.15` |
| Node.js / Firebase CLI | Node `v24.22.2` / Firebase CLI `15.39.0` |
| ktfmt | `0.54` (`--kotlinlang-style`, `--dry-run --set-exit-if-changed` `exit=0` trên cả 4 file `.kt`) |
| AVD đã kiểm thử | `Pixel_7a` (API 35) và `Pixel_8_Pro` (API 36) — luôn chạy riêng từng máy ảo |

---

## 2. Tái hiện lỗi TRƯỚC khi sửa (Before-Fix Evidence)

| Lượt chạy | Môi trường | Exit | Pass/Total | Kết quả tái hiện & Bằng chứng |
|---|---|---|---|---|
| `CodexGuest414` | JVM (`probe.gradle`) | `1` | `2/4` (`2 fail`) | `oneTimeDetailReadDelay` & `oneTimeDetailReadError` FAIL tại assertion: `Private text visible alongside B badge` (`reads=2 badge=1 text=PRIVATE_A_READ qty=2`). `sharedFlowDelayed` & `sharedFlowError` PASS ([before/CodexGuest414_before.xml](xml/before/CodexGuest414_before.xml)) |
| `CodexRoom414` | `Pixel_7a` API 35 (`room.gradle`) | `1` | `2/4` (`2 fail`) | `delayedDetailRead` & `failedDetailRead` FAIL tại `CodexRoom414.kt:301`: `before recovery badge=1 note=PRIVATE_A visible=true qty=2 reads=2 subscriptions=1 blockedRows=[(B, 1)] recoveredRows=[(B, 1), (B_VALID, 1)]` ([XML](xml/before/CodexRoom414_api35_before.xml) / [Logcat](xml/before/CodexRoom414_api35_before.log)) |
| `CodexRoom414` | `Pixel_8_Pro` API 36 (`room.gradle`) | `1` | `2/4` (`2 fail`) | Tái hiện giống hệt API 35 (`badge=1 note=PRIVATE_A visible=true qty=2 reads=2 subscriptions=1`) ([XML](xml/before/CodexRoom414_api36_before.xml) / [Logcat](xml/before/CodexRoom414_api36_before.log)) |

---

## 3. Lỗi trung gian đã phát hiện & xử lý (Không gộp vào kết quả cuối)

1. **Assertion sai trong test mới `task415_realRoomCompose_oneTimeInitialOwnerReadDelayAndError_neverSplitsBadgeAndDraft` (`50/51` trên `Pixel_7a` API 35):**
   - **XML trung gian:** [intermediate/api35_test_assertion_typo.xml](xml/intermediate/api35_test_assertion_typo.xml)
   - **Lỗi thực tế:** `java.lang.AssertionError: expected:<[(A2, 2)]> but was:<[]>`.
   - **Nguyên nhân:** Trong test mới, lệnh `cartRepo.startNewGuestSession(clearPreviousItems = true)` được gọi trước câu `assertEquals(listOf("A2" to 2), cartRepo.getCartSnapshot(guestA2))` khiến giỏ `guestA2` bị xóa đúng như cờ `clearPreviousItems = true`.
   - **Khắc phục:** Kiểm tra `guestA2` (`[("A2", 2)]`) ngay sau `requestAddToCart()` trước khi gọi `startNewGuestSession`, và kiểm tra `guestB2` (`[("B2_EQ", 2)]`) sau khi tạo phiên `guestB2`. Format lại bằng `ktfmt 0.54`, chạy lại toàn bộ Gradle build, JVM, Lint, và toàn bộ Android suite trên cả 2 AVD (`51/51` mỗi máy).
2. **Sai tên package khi chạy thủ công 2 probe cũ ở lần đầu trên `Pixel_7a`:**
   - `CodexPreVerify412` và `Review411Stress` thuộc package `com.example.foodapp.data` (không phải `com.example.foodapp.feature`). Ở lượt chạy cuối đã gọi đúng FQCN và đạt `2/2 PASS` (`CodexPreVerify412`) và `1/1 PASS` (`Review411Stress`) trên cả API 35 và API 36.
3. **Lệnh `verify-emulator-acceptance.mjs` trên cổng cô lập `9120`:**
   - Lượt đầu chạy khi Hub `4420` vừa lên nhưng RTDB `9120` chưa mở cổng (`fetch failed`). Đã chạy lại sau khi chờ cả `4420/emulators` và `9120/.json` sẵn sàng, đạt **18/18 PASS** (`ACCEPTANCE_CLEAN_EXIT=0`, `PORTS_9120_ACC_LEFT=0`).

---

## 4. Kết quả kiểm chứng CUỐI CÙNG sau lần format cuối (`ktfmt 0.54`)

### 4.1. Format, Build, JVM Unit Test, Lint & Release APK

| Hạng mục | Lệnh thực tế | Exit | Kết quả | Bằng chứng |
|---|---|---|---|---|
| Format check | `java -jar ktfmt-0.54-jar-with-dependencies.jar --kotlinlang-style --dry-run --set-exit-if-changed <4 files>` | `0` | 4/4 file đạt chuẩn | `FINAL_KTFMT_DRYRUN_EXIT=0` |
| Build + JVM + Lint + Clean AndroidTest APK | `.\gradlew.bat --max-workers=2 :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebugAndroidTest --continue` | `0` | Debug & Release OK; **JVM 119/119 PASS** (`0` fail/err/skip; `+3` vs 4.1.4); **Lint 0 lỗi / 36 cảnh báo**; Clean AndroidTest APK OK | [xml/final_jvm/jvm_official/](xml/final_jvm/jvm_official/) |
| Release APK & R8 & Manifest | `android analyze --analysis=basic,optimization app\build\outputs\apk\release\app-release-unsigned.apk` | `0` | APK `12,625,083` bytes; `mapping.txt` `37,090,567` bytes; DEX `6.59 MB`; heuristic obfuscation `66.46%`; `0` forbidden emulator/cleartext hits trong merged release manifest | Release build output |
| CodeGraph Sync & Cycles | `codegraph sync "C:/BACKUP/IdeaProjects/UILoveFoodApp"` & `codegraph cycles "C:/BACKUP/IdeaProjects/UILoveFoodApp"` | `0` / `0` | Synced 49 files, `0` circular imports | `CODEGRAPH_SYNC_EXIT=0`, `CODEGRAPH_CYCLES_EXIT=0` |

### 4.2. Firebase RTDB Emulator & Node Suite cô lập (Không chạm Production)

| Bộ kiểm thử | Lệnh | Exit | Kết quả |
|---|---|---|---|
| Seed validator | `node scripts/firebase/validate-seed.mjs --self-test` | `0` | **23/23 PASS** |
| Emulator acceptance (`127.0.0.1:9120`) | `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9120` | `0` | **18/18 PASS** (`PORTS_9120_ACC_LEFT=0`) |
| Node test suite (Lượt 1 & Lượt 2 trên `9120`) | `node --test scripts/firebase/tests/*.test.mjs` | `0` / `0` | **57/57 PASS × 2** (`PORTS_9120_LEFT=0`) |
| Review findings harness | `node scripts/firebase/verify-review-findings.mjs` (`dbPort=63565`, `hubPort=63566`) | `0` | **8/8 PASS** |

### 4.3. Codex External Probes sau khi sửa (Tách riêng khỏi số test chính thức)

| Probe | Môi trường | Exit | Kết quả | Giải thích kỹ thuật | XML |
|---|---|---|---|---|---|
| `CodexGuest414` | JVM | `1` | **0/4** (cả 4 dừng tại precondition `check(vm.canAddCurrentFoodToCart())` tại `CodexGuest414.kt:80`) | Kiến trúc mới dùng 1 luồng xác minh duy nhất (`reads=1`, không có lần đọc thứ 2 để đẩy `badge=2`) và khóa `canAddCurrentFoodToCart() == false` + khóa chỉnh sửa khi `Pending`/`ReadError`. Cả 4 kịch bản (delay/error ở shared listener và ở lần đọc đầu tiên) được phủ đầy đủ bằng test cố định JVM `task414_*` & `task415_*` (`PASS`). | [CodexGuest414.xml](xml/final_jvm/codex_jvm/CodexGuest414_TEST-CodexGuest414.xml) |
| `CodexRoom414` | `Pixel_7a` API 35 & `Pixel_8_Pro` API 36 | `1` / `1` | **0/4 mỗi máy** (cả 4 dừng tại precondition `waitUntil { vm.canAddCurrentFoodToCart() && ... && vm.cartBadgeCount.value == (if (readFault) 2 else 0) }` tại `CodexRoom414.kt:252`) | Cùng nguyên nhân kiến trúc: không còn split read (`reads=1`, `badge=0`) và nút Thêm + ô chỉnh sửa bị vô hiệu hóa khi `Pending`/`ReadError`. Cả 4 kịch bản được phủ trực tiếp qua Compose + Room SQLite thật trong `CartScreenAndNavigationComposeTest` (`task414_*` & `task415_*`: **4/4 PASS** trên cả 2 AVD). | [API 35](xml/final_api35/codex/CodexRoom414.xml) / [API 36](xml/final_api36/codex/CodexRoom414.xml) |
| `CodexGuest41` | JVM | `0` | **3/3 PASS** | Tương thích 100%. | [CodexGuest41.xml](xml/final_jvm/codex_jvm/CodexGuest41_TEST-CodexGuest41.xml) |
| `CodexGuest412` | JVM | `0` | **4/4 PASS** | Tương thích 100%. | [CodexGuest412.xml](xml/final_jvm/codex_jvm/CodexGuest412_TEST-CodexGuest412.xml) |
| `CodexGuest413` | JVM | `1` | **1/2 PASS** (`editWhileOwnerPendingThenOwnerSwitches` **PASS**; `firstDetailObservationFailsThenOwnerSwitches` thất bại tại precondition `check(vm.canAddCurrentFoodToCart())` ở `CodexGuest413.kt:80`) | Do phiên chưa xác minh nên quyền thêm giỏ bị khóa (`canAddCurrentFoodToCart() == false`); giữ nguyên kết quả `1/2` và XML gốc. | [CodexGuest413.xml](xml/final_jvm/codex_jvm/CodexGuest413_TEST-CodexGuest413.xml) |
| `CodexGuest411Extra` | JVM | `1` | **3/4 PASS** (1 ca hook `getOrCreateActiveGuestOwner` đã lỗi thời từ 4.1.2) | Đã thay bằng ca trong `CodexGuest412` (`4/4 PASS`). | [CodexGuest411Extra.xml](xml/final_jvm/codex_jvm/CodexGuest411Extra_TEST-CodexGuest411Extra.xml) |
| `CodexRoom412` | API 35 & API 36 | `0` / `0` | **2/2 PASS** mỗi máy | Tương thích 100%. | [API 35](xml/final_api35/codex/CodexRoom412.xml) / [API 36](xml/final_api36/codex/CodexRoom412.xml) |
| `CodexPreVerify412` | API 35 & API 36 | `0` / `0` | **2/2 PASS** mỗi máy | Tương thích 100%. | [API 35](xml/final_api35/codex/CodexPreVerify412.xml) / [API 36](xml/final_api36/codex/CodexPreVerify412.xml) |
| `Review411Stress` | API 35 & API 36 | `0` / `0` | **1/1 PASS** mỗi máy (30/30 cập nhật giá) | Tương thích 100%. | [API 35](xml/final_api35/codex/Review411Stress.xml) / [API 36](xml/final_api36/codex/Review411Stress.xml) |

### 4.4. Bộ Instrumented chính thức, Lặp P3-02 & Live E2E trên 2 AVD

| Hạng mục | `Pixel_7a` (API 35) | `Pixel_8_Pro` (API 36) |
|---|---|---|
| Full Instrumented Suite (`--rerun`) | `exit=0`, **51/51 PASS** (`6` suites, `0` fail/err/skip; `+2` vs 4.1.4) ([full_api35.xml](xml/final_api35/full/full_api35.xml)) | `exit=0`, **51/51 PASS** (`6` suites, `0` fail/err/skip; `+2` vs 4.1.4) ([full_api36.xml](xml/final_api36/full/full_api36.xml)) |
| Lặp `task412_p202` (`--rerun`) | **5/5 PASS** liên tiếp (`09:52:57`..`09:53:45`, mỗi XML `tests=1 fail=0`) ([final_api35/p302/](xml/final_api35/p302/)) | **10/10 PASS** liên tiếp (`10:00:44`..`10:02:31`, mỗi XML `tests=1 fail=0`) ([final_api36/p302/](xml/final_api36/p302/)) |
| Live E2E (RTDB Emulator + Room + UI) | `exit=0`, **PASS** — 7 PNG ([screenshots/Pixel_7a/](screenshots/Pixel_7a/)) đã mở xem trực tiếp | `exit=0`, **PASS** — 7 PNG ([screenshots/Pixel_8_Pro/](screenshots/Pixel_8_Pro/)) đã mở xem trực tiếp |
| TC18 (Process kill + Room persistence) | `PID 6635 -> '' -> 7278`; Room khớp 100% (`food_001`, `97000`, `qty=1`, `note="It cay"`) | `PID 7681 -> '' -> 8326`; Room khớp 100% (`food_001`, `97000`, `qty=1`, `note="It cay"`) |
| TC05 + TC28 (Cold start + HTTPS Coil) | `PID 7344`; `FoodAsyncImage`: `dataSource=NETWORK` & `DISK`, `https://www.gstatic.com` | `PID 8388`; `FoodAsyncImage`: `dataSource=NETWORK` & `MEMORY_CACHE`, `https://www.gstatic.com` |

---

## 5. Khôi phục môi trường & Dọn tài nguyên sau kiểm thử

- Khôi phục seed chuẩn vào RTDB Emulator `demo-uilovefoodapp-default-rtdb` (`node scripts/firebase/import-seed-emulator.mjs`, `exit=0`, `9` danh mục / `64` món / `12` trường `StoreSettings`, deep-equal 100%).
- Dừng toàn bộ tiến trình do phiên mở: `QEMU_LEFT=0`, `PORTS_LEFT=0` (cổng `9000`, `4000`, `4400`, `9120`, `4420` đều trống).
- Xóa thư mục giải nén tạm trong `%TEMP%` và `database-debug.log` / `firebase-debug.log`; bảo toàn toàn bộ working tree và 4 file ZIP gốc.
