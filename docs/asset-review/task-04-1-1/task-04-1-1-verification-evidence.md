# Task 4.1.1 — Bằng chứng kiểm chứng đã lọc dữ liệu nhạy cảm

Tài liệu này lưu trữ toàn bộ bằng chứng kiểm chứng trước/sau sửa cho Task 4.1.1 (tất cả dữ liệu nhạy cảm, token, APK nhị phân, DB cá nhân đã được loại bỏ).

## 1. Tái hiện bằng chứng Codex (`CodexGuest41`) trước và sau sửa

- Hash gói đầu vào `docs/asset-review/task-04-1-codex-review.zip`: `66EC3308AB96F2E4710982702CFDD2FCAC273AA14592B7D03112D7EE8D73AF9B` (**MATCH**).
- Lệnh chạy từ root repo:

```powershell
.\gradlew.bat --max-workers=2 --no-configuration-cache --init-script "$reviewDir/probe.gradle" :app:testDebugUnitTest --tests "*CodexGuest41" --rerun
```

| Test trong `CodexGuest41` | Trước khi sửa (mốc bàn giao 4.1) | Sau khi sửa & format (Task 4.1.1) |
|---|---|---|
| `staleIncrement` (P2-01) | **FAIL** (`AssertionError` L73) — `STALE qty=2 verifyCalls=0` | **PASS** — `STALE qty=1 verifyCalls=1` |
| `detailLostVerificationAfterAwait` (P2-02) | **FAIL** (`AssertionError` L114) — `DETAIL reads=2 gen=Unverified(reason=DISCONNECTED) qty=1` | **PASS** — `DETAIL reads=2 gen=Unverified(reason=DISCONNECTED) qty=0` |
| `replayAfterOwnerSwitch` (P2-03) | **FAIL** (`AssertionError` L90) — `FIRST badge=2 dialog=EditNote(ownerKey=guest:a, ..., draftNote=OLD_PRIVATE) settled=1` | **PASS** — `FIRST badge=0 dialog=None settled=1` |
| **Tổng kết XML & Exit code** | `tests=3 failures=3 errors=0 skipped=0`, `exit=1` | `tests=3 failures=0 errors=0 skipped=0`, `exit=0` |

## 2. Kết quả JVM Unit Tests (99/99 PASS) & Lint (0 errors, 36 warnings)

Lệnh:

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue
```

- Trạng thái: **BUILD SUCCESSFUL**, `exit=0`.
- Lint Debug: **0 errors, 36 warnings** (khớp chính xác baseline Task 4.1: `0 errors, 36 warnings`).
- Tổng JVM Unit Tests: **99/99 PASS** (`+7` test hồi quy cố định so với baseline `92`).

| Suite XML (`app/build/test-results/testDebugUnitTest/`) | Baseline 4.1 | Task 4.1.1 | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|---:|
| `FoodImageDebugLogFormatterTest` | 3 | 3 | 0 | 0 | 0 |
| `VndFormatterTest` | 3 | 3 | 0 | 0 | 0 |
| `FoodMenuMapperTest` | 8 | 8 | 0 | 0 | 0 |
| `StrictSnapshotValueParserTest` | 5 | 5 | 0 | 0 | 0 |
| `CartRepositoryImplTest` | 7 | **8** (`+1`) | 0 | 0 | 0 |
| `FoodRepositoryImplTest` | 13 | 13 | 0 | 0 | 0 |
| `CartRulesAndOwnerTest` | 7 | 7 | 0 | 0 | 0 |
| `MenuFiltersTest` | 2 | 2 | 0 | 0 | 0 |
| `CalculateCartEstimateUseCaseTest` | 6 | 6 | 0 | 0 | 0 |
| `CalculateCartTotalUseCaseTest` | 5 | 5 | 0 | 0 | 0 |
| `ExampleUnitTest` | 1 | 1 | 0 | 0 | 0 |
| `CartViewModelTest` | 6 | **9** (`+3`) | 0 | 0 | 0 |
| `FoodDetailViewModelTest` | 14 | **16** (`+2`) | 0 | 0 | 0 |
| `HomeViewModelTest` | 8 | **9** (`+1`) | 0 | 0 | 0 |
| `ItemListViewModelTest` | 4 | 4 | 0 | 0 | 0 |
| **Tổng** | **92** | **99** | **0** | **0** | **0** |

## 3. Kết quả Instrumented Tests trên hai AVD (Targeted 4/4 & Full 41/41)

Chạy tuần tự từng AVD độc lập theo khuyến nghị tiết kiệm tài nguyên (sau khi chạy song song gặp lỗi hết pagefile Windows ở daemon cũ):

| Hạng mục | Pixel 7a (API 35 — `emulator-5554`) | Pixel 8 Pro (API 36 — `emulator-5556`) | Exit Code |
|---|---|---|---|
| Targeted `CartScreenAndNavigationComposeTest` | **4/4 PASS** (`0` fail/err/skip) | **4/4 PASS** (`0` fail/err/skip) | `0` / `0` |
| Full `:app:connectedDebugAndroidTest` | **41/41 PASS** (`0` fail/err/skip, 1m 24s) | **41/41 PASS** (`0` fail/err/skip, 1m 38s) | `0` / `0` |

So sánh baseline Task 4.1 (`39` mỗi AVD): tăng `+2` test cố định mới trong `CartScreenAndNavigationComposeTest`:
- `p301_constrainedLandscapeAndLargeFont_movesSummaryInline_allowsUpdatePriceStepNoteAndScrollToSummary`
- `p203_realRoomAndCompose_ownerSwitchWhileOffCart_neverReplaysOldGuestDataAndUpdatesHomeBadge`

## 4. Kết quả Firebase / Node.js (Loopback Emulator cô lập `127.0.0.1:9120`)

| Lệnh | Kết quả | Exit Code |
|---|---|---|
| `node scripts/firebase/validate-seed.mjs --self-test` | **23/23 PASS** | `0` |
| `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9120` | **18/18 PASS** | `0` |
| `node --test scripts/firebase/tests/*.test.mjs` (Lượt 1) | **57/57 PASS** | `0` |
| `node --test scripts/firebase/tests/*.test.mjs` (Lượt 2) | **57/57 PASS** | `0` |
| `node scripts/firebase/verify-review-findings.mjs` | **8/8 PASS** | `0` |
| Khôi phục seed Android Emulator (`127.0.0.1:9000`) | `SEED_DEEP_EQUAL={"equal":true,"categories":9,"foods":64,"storeSettingsKeys":12}` | `0` |

## 5. Vệ sinh Release APK / DEX / Manifest, Android CLI & CodeGraph

- `android analyze --analysis=basic,optimization`:
  - `app-debug.apk`: `40,459,416` bytes, `exit=0`.
  - `app-release-unsigned.apk`: `6,842,660` bytes, heuristic obfuscation `66.46%`, `exit=0`.
- Release Manifest cleartext check: `RELEASE_MANIFEST_CLEARTEXT_MATCHES=0`.
- Release DEX scan (`RELEASE_DEX_FILES=1`): `FORBIDDEN_HITS=0` (không có `TinyDB`, `ManagmentCart`, `ChangeNumberItemsListener`, `demo-uilovefoodapp`, `10.0.2.2`, `DebugEmulatorFirebaseConnectionController`, `CartFoundationDebugEntryPoint`).
- Format `ktfmt 0.54 --kotlinlang-style --dry-run --set-exit-if-changed` (18 file `.kt` của 4.1.1): `exit=0`.
- `git diff --check`: `exit=0`; `UNTRACKED_KT_WHITESPACE_ISSUES=0`.
- CodeGraph:
  - `codegraph sync "C:/BACKUP/IdeaProjects/UILoveFoodApp"`: `Synced 18 changed files (Modified: 18 - 1,021 nodes in 2.3s)`, `exit=0`.
  - `codegraph cycles "C:/BACKUP/IdeaProjects/UILoveFoodApp"`: `[OK] No circular imports found`, `exit=0`.

## 6. Bằng chứng E2E trực tiếp trên hai AVD (Room SQLite, Xoay ngang font 1.0/1.5, OOS, TC18, TC05, TC28)

### 6.1. Pixel 7a (API 35 — `emulator-5554`)

- **Thêm 2 × `food_001` (`89.000 ₫`):** Room `session_id=537f6c59-515e-427a-bfb7-ce308aa9a765` (`ACTIVE`), `id=1, unit_price_vnd=89000, quantity=2, normalized_note=""`, badge `2`.
- **Đổi giá RTDB `89.000 -> 97.000`:** UI xác nhận `178.000 ₫` (đã lưu) vs `194.000 ₫` (dự toán).
- **Xoay ngang font `1.5` (`04_landscape_font15_top.png`, `05_landscape_font15_summary.png`, `06_landscape_font15_edit_note_dialog.png`, `07_landscape_font15_after_actions.png`):**
  - Bấm `Cập nhật giá` -> Room tại chỗ: `id=1, unit_price_vnd=97000, quantity=2`.
  - Bấm `+` -> Room `quantity=3`; bấm `-` -> Room `quantity=2`.
  - Mở hộp thoại sửa ghi chú + nhập `"It cay"` -> bấm `"Lưu ghi chú"` -> Room `normalized_note="It cay"`.
- **Live OOS (`isAvailable=false`):** bấm `+` -> Room giữ nguyên `quantity=2`; bấm `-` -> Room giảm còn `quantity=1`.
- **TC18 Process Death:** `PID_BEFORE=9283`, `PID_DEAD=''`, `PID_AFTER=9878` -> Room nguyên vẹn (`session_id=537f6c59-...`, `quantity=1`, `"It cay"`).
- **TC05 Cold Start (`am force-stop`, không `pm clear`):** `PID=9940`, Home badge `1` giữ nguyên.
- **TC28 HTTPS log (`FoodAsyncImage:D`):** `onSuccess dataSource=NETWORK size=481x322 source=network scheme=https host=www.gstatic.com`.

### 6.2. Pixel 8 Pro (API 36 — `emulator-5556`)

- **Thêm 2 × `food_001` (`89.000 ₫`):** Room `session_id=a1a7551a-1490-4a58-9d97-9d77b08e461c` (`ACTIVE`), `id=1, unit_price_vnd=89000, quantity=2`, badge `2`.
- **Đổi giá RTDB `89.000 -> 97.000`:** UI xác nhận `178.000 ₫` vs `194.000 ₫`.
- **Xoay ngang font `1.5`:** bấm `Cập nhật giá` -> Room `id=1, unit_price_vnd=97000, quantity=2`; bấm `+` -> `3`; bấm `-` -> `2`; sửa ghi chú + IME -> `"Lưu ghi chú"` -> Room `normalized_note="It cay"`.
- **Live OOS (`isAvailable=false`):** bấm `+` -> Room giữ nguyên `quantity=2`; bấm `-` -> Room `quantity=1`.
- **TC18 Process Death:** `PID_BEFORE=6257`, `PID_DEAD=''`, `PID_AFTER=6859` -> Room nguyên vẹn (`session_id=a1a7551a-...`, `quantity=1`, `"It cay"`).
- **TC05 Cold Start:** `PID=6922`, Home badge `1` giữ nguyên.
- **TC28 HTTPS log (`FoodAsyncImage:D`):** `onSuccess dataSource=NETWORK size=550x368 source=network scheme=https host=www.gstatic.com`.

## 7. Dọn dẹp môi trường sau hoàn tất

- `QEMU_PROCESSES=0`
- `PORTS_STILL_LISTENING=0` (`9000, 9120, 4000, 4400, 4420`)
- Đã xóa `database-debug.log`, `firebase-debug.log` tại root repo và khôi phục `font_scale=1.0`, `user_rotation=0`, `accelerometer_rotation=1` trên cả hai AVD trước khi tắt.
- Toàn bộ 13 file bảo vệ trong [task-04-1-1-sha256-audit.md](task-04-1-1-sha256-audit.md): **13/13 MATCH**.
