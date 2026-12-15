# Task 3.1.1 — Firebase Seed Review Fixes Report

**Dự án:** `UILoveFoodApp` (`C:\BACKUP\IdeaProjects\UILoveFoodApp`)  
**Ngày hoàn thành:** 14/12/2026  
**Phạm vi:** Khắc phục trọn vẹn **6/6 phát hiện** từ independent code review của Task 3.1 (`P1-01`, `P2-01`, `P2-02`, `P2-03`, `P3-01`, `P3-02`), bổ sung bộ regression test tự động trên Firebase Local Emulator Suite và xác minh hồi quy đầy đủ trên Android (Debug/Release build, unit test, instrumented test, lint, kiểm tra APK và smoke test `Pixel_7a`). Không triển khai Task 3.2, không thay đổi Firebase production hay bản backup hiện có.

---

## 1. Executive Summary

- **Kết quả chung:** **PASS — Toàn bộ 6/6 phát hiện review đã được khắc phục triệt để và xác minh bằng kiểm thử thực tế.**
- **Tổng số vấn đề cần xử lý:** `6` (`1` High, `3` Medium, `2` Low).
- **Số vấn đề đã sửa & xác minh PASS:** `6/6` (`P1-01`, `P2-01`, `P2-02`, `P2-03`, `P3-01`, `P3-02`).
- **Số vấn đề chưa hoàn thành:** `0`.
- **Những phần bị chặn (`BLOCKED`):** `0`.
- **Điểm nhấn kết quả kiểm chứng:**
  - **Bảo toàn dữ liệu Emulator (`P1-01`):** Loại bỏ hoàn toàn `DELETE /.json` ở root; tách biệt development namespace (`demo-uilovefoodapp-default-rtdb`) với các test namespace cô lập (`demo-uilovefoodapp-test-*`); regression test chứng minh 100% 8 node ngoài phạm vi seed (`Users`, `Roles`, `Orders`, `Addresses`, `Favorites`, `NotificationReads`, `PublicStats/BestSelling`, `ReviewProbe`) và sentinel của dev namespace được bảo toàn nguyên vẹn qua Import #1, Import #2, `--reset` và toàn bộ Acceptance Suite (`SEED-01..SEED-18`).
  - **Atomic Import (`P2-02`):** Thay 3 request `PUT` tuần tự bằng **đúng 1 request `PATCH /.json`** nguyên tử trên đúng snapshot đã validate/chuẩn hóa (`writeRequestCount = 1`, `0` request `DELETE`); thử nghiệm trực tiếp ở ranh giới Emulator (`ATOMIC-02`) xác nhận payload chứa key lỗi bị trả `HTTP 400` và **0% cập nhật nửa vời**.
  - **Validator & Nullable (`P2-03`):** Tách tầng validation Firebase tổng quát (`strictDemoCatalog: false`) khỏi quy tắc bộ seed demo cố định (`cat_001..cat_009`, `food_001..food_064`); kiểm tra chặt ký tự Firebase key cấm (`.`, `$`, `#`, `[`, `]`, `/`, ASCII `0x00–0x1F, 0x7F`, khoảng trắng thừa); chuẩn hóa thuần `normalizeSeedForRtdb` lược bỏ trường tùy chọn `rating`/`calories` khi là `null` mà không mutate object đầu vào và giữ nguyên `0`, `false`. Đạt **`23/23` kiểm thử `NEG-01..NEG-23`**.
  - **10 ảnh thay thế (`P2-01`):** Tạo mới, xử lý nền trong suốt/tối ưu dung lượng và kiểm tra trực quan toàn bộ **10/10 ảnh** (2 icon danh mục `188x136` PNG nền trong suốt + 8 ảnh món `900x600` JPG); cập nhật `docs/seed/firebase-seed.json`; bảo toàn 10 file gốc trong `assets/` để duy trì tương thích ngược 100% với app Android hiện tại; lập bảng đối chiếu trực quan kèm contact sheet tại [task-03-1-1-image-comparison.md](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-03-1-1-image-comparison.md).
  - **Security Rules & Import Safety (`P3-01`):** Bắt buộc tồn tại, parse JSON, kiểm tra cấu trúc an toàn tối thiểu và áp dụng thành công `database.rules.json` trước khi ghi dữ liệu; chặn redirect HTTP `3xx`; kiểm tra chặt tham số CLI (từ chối `--skip-validation`, cờ lạ/thiếu giá trị); xác minh đầy đủ **`RULE-01..RULE-10`** bằng client đúng vai trò không dùng quyền owner (`Guest`, `Customer`, `Admin`).
  - **Hướng dẫn dừng Emulator an toàn (`P3-02`):** Loại bỏ lệnh `Stop-Process -Force` mù theo cổng trong `docs/firebase-emulator-setup.md`, thay bằng quy trình ưu tiên `Ctrl + C`, xác minh `PID`/`ExecutablePath`/`CommandLine` bằng `Get-CimInstance Win32_Process`, phân biệt xung đột cổng với ứng dụng bên thứ ba và hướng dẫn đổi cổng an toàn.
  - **Kiểm thử tổng hợp:** `18/18` Acceptance (`SEED-01..SEED-18`) **PASS**, `21/21` Node Regression Test (`node --test`, lặp lại 2 lần) **PASS**, `26/26` Android JVM Unit Test **PASS**, `4/4` Android Instrumented Test + Smoke test trên `Pixel_7a` **PASS**, `lintDebug` `0` errors / `35` warnings, Debug & Release APK đóng gói và giải mã thành công `73/73` ảnh seed + `10/10` ảnh legacy. Firebase production & file backup giữ nguyên SHA-256 `9fdb17a6829332d2bf9f345e12796a40daeb1076712299c2ee4e4b8c44864804`.

---

## 2. Công cụ đã sử dụng

### 2.1. Bảng phiên bản công cụ

| Công cụ | Phiên bản thực tế | Mục đích & Kết quả |
|---|---|---|
| Android CLI (`android`) | `1.1.17123800` (launcher `1.0.16625370`) | Xác minh môi trường/SDK/AVD, tra cứu tài liệu tối ưu ảnh Compose, phân tích APK Debug & Release (`android analyze`) |
| Android SDK / AVD | `platforms/android-37.0`, `build-tools/36.0.0`, `platform-tools 37.0.1`, AVD `Pixel_7a`, `Pixel_8_Pro` | Chạy `connectedDebugAndroidTest` (`4/4`) và smoke test runtime trên `Pixel_7a(AVD) - 15` |
| CodeGraph CLI (`codegraph`) | `1.6.7` (`@colbymchenry/codegraph`) | Đồng bộ index (`56` files, `1,066` nodes, `1,596` edges), truy vết caller/dependency bằng đường dẫn tuyệt đối trước khi sửa và kiểm tra `0` circular imports |
| Firebase CLI (`firebase-tools`) | `15.39.0` (Database Emulator `v4.11.2`, UI `v1.15.0`) | Vận hành Firebase Local Emulator Suite (`127.0.0.1:9000/4000/4400`) cho kiểm thử thực tế |
| Node.js / npm | `v24.22.2` / `11.19.1` | Chạy `validate-seed.mjs`, `import-seed-emulator.mjs`, `verify-emulator-acceptance.mjs` và built-in `node --test` (không thêm `node_modules`) |
| Java / JDK (`JAVA_HOME`) | JetBrains OpenJDK `25.0.3` (`C:\Program Files\Android\Android Studio\jbr`) | Chạy Firebase Database Emulator và Gradle `9.6.0` (AGP `9.4.1`, Kotlin `2.2.10`) |
| Công cụ tạo & xử lý ảnh | Antigravity `image-generator` (Nano Banana) + .NET `System.Drawing` (`Format32bppArgb` BFS border flood-fill alpha & bicubic resize) | Tạo mới 10 ảnh thay thế, tách nền trong suốt cho 2 icon PNG (`188x136`), chuẩn hóa 8 ảnh JPG (`900x600`, Q84) và xuất contact sheet so sánh |

### 2.2. Các lệnh Android CLI thực tế đã chạy

| Lệnh | Exit code | Kết quả tóm tắt |
|---|---:|---|
| `android --version` | `0` | `1.1.17123800` |
| `android info` | `0` | SDK `C:\Users\hai.tran3\AppData\Local\Android\Sdk`, cấu hình hợp lệ |
| `android skills list` & `android skills find image` / `asset` | `0` | Xác nhận các skill hiện có (`android-cli`, `testing-setup`, ...); không có skill chuyên biệt về image asset hay Firebase |
| `android sdk list` & `android emulator list` | `0` | Xác nhận SDK packages và 2 AVD (`Pixel_7a`, `Pixel_8_Pro`) |
| `android docs search "image optimization assets compose"` & `android docs fetch "kb://android/develop/ui/compose/graphics/images/optimization"` | `0` *(khi chạy đầy đủ)* | Tham khảo hướng dẫn kích thước ảnh, tỷ lệ khung hình `ContentScale.Crop` và tối ưu bộ nhớ/APK cho Jetpack Compose |
| `android analyze --analysis=basic,optimization app\build\outputs\apk\debug\app-debug.apk` | `0` | Package `com.example.foodapp`, AGP `9.4.1`, Uncompressed Dex `39,872,764` bytes (`38.03 MB`) |
| `android analyze --analysis=basic,optimization app\build\outputs\apk\release\app-release-unsigned.apk` | `0` | Package `com.example.foodapp`, AGP `9.4.1`, Uncompressed Dex `6,253,812` bytes (`5.96 MB`), Heuristic Obfuscation `64.62%` |

### 2.3. Android Skills đã áp dụng & Công cụ không khả dụng

| Tên Skill | Đường dẫn `SKILL.md` | Nội dung hướng dẫn đã áp dụng |
|---|---|---|
| `android-cli` | `C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md` | Dùng `android info`, `android sdk list`, `android emulator list`, `android docs search/fetch` và `android analyze` để kiểm tra môi trường, tối ưu tài nguyên ảnh và phân tích APK sau build. |
| `testing-setup` | `C:\Users\hai.tran3\.gemini\config\skills\testing-setup\SKILL.md` | Tổ chức regression test phân tầng rõ ràng, cô lập dữ liệu từng test case, xác minh thực tế không hardcode kết quả và chạy lại đầy đủ JVM unit test (`26/26`), instrumented test (`4/4`) và lint. |

- **Công cụ / Skill không khả dụng:**
  - MCP tool `codegraph_explore` không xuất hiện trong toolset phiên này → sử dụng CLI `codegraph explore -p "C:\BACKUP\IdeaProjects\UILoveFoodApp"` theo đúng fallback quy định tại `AGENTS.md`.
  - Không tồn tại Android Skill riêng về Firebase hay image assets trong kho Antigravity (`android skills find firebase` / `image` / `asset` trả rỗng) → kết hợp tài liệu chính thức Firebase Realtime Database REST API / Local Emulator Suite và tài liệu tối ưu ảnh Compose từ `android docs fetch`.

### 2.4. CodeGraph đã chạy (truyền đường dẫn tuyệt đối theo `AGENTS.md`)

- `codegraph sync "C:\BACKUP\IdeaProjects\UILoveFoodApp"` & `codegraph status "C:\BACKUP\IdeaProjects\UILoveFoodApp"` → `56` files, `1,066` nodes, `1,596` edges, index up to date.
- `codegraph explore -p "C:\BACKUP\IdeaProjects\UILoveFoodApp"` đã khảo sát toàn bộ symbol yêu cầu: `validateSeedFile`, `validateSeedObject`, `runNegativeSelfTests`, `assertSafeEmulatorTarget`, `importSeedToEmulator`, `deepEqualNormalized`, `checkEmulatorReachable`, `runSuite`, `FoodRepositoryImpl`, `FirebaseModule`, `FoodModel`, `CategoryModel`.
- `codegraph cycles "C:\BACKUP\IdeaProjects\UILoveFoodApp"` → `[OK] No circular imports found`.

### 2.5. Tài liệu chính thức đã tham khảo

- Firebase Realtime Database REST API (Atomic multi-location `PATCH` updates tại root, hành vi xóa trường mang giá trị `null`).
- Firebase Realtime Database Structure Data (các ký tự khóa bị cấm `.`, `$`, `#`, `[`, `]`, `/`, ký tự điều khiển ASCII `0–31`, `127`, giới hạn 768 bytes).
- Firebase Local Emulator Suite & Realtime Database Security Rules.
- Android Knowledge Base: `kb://android/develop/ui/compose/graphics/images/optimization`.

---

## 3. Bảng tổng hợp xử lý review

| ID | Mức độ | Nguyên nhân | Cách sửa | Test xác minh | Trạng thái |
|---|---|---|---|---|---|
| **P1-01** | **High** | `verify-emulator-acceptance.mjs` gọi `importSeedToEmulator({ reset: true })` trên namespace phát triển; `--reset` chạy `DELETE /.json` xóa toàn bộ database kể cả node ngoài seed (`ReviewProbe`, `Users`, `Orders`...). | Loại bỏ hoàn toàn `DELETE /.json` khỏi importer và acceptance suite; tách development namespace (`demo-uilovefoodapp-default-rtdb`) khỏi test namespace (`demo-uilovefoodapp-test-*`); giới hạn làm mới dữ liệu trong đúng 3 node `{ Category, Foods, StoreSettings }` kể cả khi truyền `--reset`. | `tests/import-safety.test.mjs` (`P1-01`), `verify-emulator-acceptance.mjs` (`SEED-09..11`) | **PASS** |
| **P2-01** | **Medium** | 2 icon danh mục (`cat4.png`, `cat9.png`) và 8 ảnh món ăn (`food_008`, `food_022`, `food_024`, `food_031`, `food_034`, `food_043`, `food_046`, `food_064`) không khớp nội dung món/danh mục khi kiểm tra trực quan. | Tạo mới 10 ảnh bằng `image-generator` (Nano Banana), tách nền trong suốt `188x136` PNG cho 2 icon, tối ưu `900x600` JPG Q84 cho 8 ảnh món, kiểm tra trực quan từng ảnh & contact sheet, cập nhật `firebase-seed.json`, bảo toàn 10 ảnh gốc trong `assets/` (tương thích ngược RTDB cũ) kèm allowlist đúng 10 file trong validator. | `validate-seed.mjs`, `tests/validation.test.mjs`, kiểm tra trực quan contact sheet, kiểm tra đóng gói & decode 10/10 ảnh trong cả 2 APK, smoke test `Pixel_7a` | **PASS** |
| **P2-02** | **Medium** | `import-seed-emulator.mjs` gửi 3 request `PUT` tuần tự (`Category`, `Foods`, `StoreSettings`) và đọc lại JSON sau validation, gây cập nhật một phần khi request thứ 2 thất bại. | Thay bằng **1 request duy nhất `PATCH /.json`** chứa `{ Category, Foods, StoreSettings }` lấy trực tiếp từ snapshot đã validate & chuẩn hóa; phân loại mã lỗi `ImportError` (`VALIDATION_ERROR`, `WRITE_ERROR`, `CONNECTION_ERROR`, `UNCERTAIN_WRITE_ERROR`, `READBACK_MISMATCH_ERROR`); kiểm tra lại DB khi đứt kết nối giữa chừng. | `tests/atomic-import.test.mjs` (`ATOMIC-01..04`, `ATOMIC-NULLABLE`), `tests/import-safety.test.mjs` (`UNCERTAIN_WRITE_ERROR`) | **PASS** |
| **P2-03** | **Medium** | `validate-seed.mjs` chưa kiểm tra ký tự Firebase key cấm (`. $ # [ ] /`, ký tự điều khiển, khoảng trắng thừa), chưa khóa chặt tập ID `cat_001..cat_009`/`food_001..food_064` cho bộ seed demo, và chưa chuẩn hóa nhất quán field optional `rating`/`calories` khi mang `null`. | Bổ sung `validateFirebaseKey`, tách 2 lớp (`validateGenericFirebaseData` mở rộng được >64 món vs `validateDemoSeedCatalog` cho bộ 9/64), bổ sung hàm thuần `normalizeSeedForRtdb` lược bỏ optional `null` không mutate đầu vào, giữ nguyên `0` & `false`, từ chối `null` ở field bắt buộc. | `validate-seed.mjs --self-test` (`NEG-01..NEG-23`), `tests/validation.test.mjs`, `tests/atomic-import.test.mjs` (`ATOMIC-NULLABLE`) | **PASS** |
| **P3-01** | **Low** | `import-seed-emulator.mjs` kiểm tra `if (fs.existsSync(DEFAULT_RULES_PATH))` nên vẫn tiếp tục import nếu thiếu file Rules; thiếu kiểm tra cấu trúc tối thiểu Rules, chặn redirect `3xx` và kiểm tra tham số CLI. | Bắt buộc kiểm tra tồn tại file Rules → parse JSON → kiểm tra cấu trúc default-deny & không mở `.write: true` → áp dụng thành công lên Emulator trước khi gửi `PATCH`; bổ sung `safeEmulatorFetch` chặn mọi HTTP `3xx` redirect và `parseCliArgs` từ chối cờ lạ/thiếu giá trị. | `tests/security-rules.test.mjs` (`RULE-01..RULE-10`), `tests/import-safety.test.mjs` (`SEED-16`, redirect & CLI tests), chạy CLI trực tiếp | **PASS** |
| **P3-02** | **Low** | `docs/firebase-emulator-setup.md` Mục 3.4 dùng `Get-NetTCPConnection ... | Stop-Process -Force` trên cổng `9000/4000/4400`, có nguy cơ dừng nhầm dịch vụ khác dùng cùng cổng. | Viết lại Mục 3.4 & Mục 5.1 ưu tiên `Ctrl + C`, hướng dẫn kiểm tra `PID`/`Name`/`ExecutablePath`/`CommandLine` qua `Get-CimInstance Win32_Process`, chỉ dừng đúng PID đã xác minh là Firebase Emulator với `-Confirm`, phân biệt xung đột ứng dụng bên thứ ba và hướng dẫn đổi cổng an toàn; bổ sung đầy đủ tài liệu về namespace, atomic import, `--reset`, regression test và xử lý lỗi. | Kiểm tra trực tiếp nội dung `docs/firebase-emulator-setup.md` và chạy thực tế câu lệnh kiểm tra tiến trình PowerShell khi dọn Emulator | **PASS** |

---

## 4. Chi tiết từng vấn đề

### 4.1. P1-01 — Acceptance test và `--reset` xóa dữ liệu ngoài phạm vi seed

- **File & dòng trước khi sửa:**
  - `scripts/firebase/verify-emulator-acceptance.mjs` (trước: dòng 18 nhập `DEFAULT_NAMESPACE`, dòng 140 gọi `importSeedToEmulator({ reset: true })`).
  - `scripts/firebase/import-seed-emulator.mjs` (trước: nhánh `if (reset)` thực hiện `DELETE /.json?ns=...` ở root database).
- **File & dòng sau khi sửa:**
  - `scripts/firebase/import-seed-emulator.mjs`: dòng 16–17 (khai báo `DEFAULT_NAMESPACE` & `DEFAULT_TEST_NAMESPACE`), dòng 333–348 (ghi nguyên tử `PATCH /.json` chỉ trên 3 node, loại bỏ hoàn toàn `DELETE /.json`).
  - `scripts/firebase/verify-emulator-acceptance.mjs`: dòng 20 (nhập `DEFAULT_TEST_NAMESPACE`), dòng 41–44 (mặc định chạy trên `demo-uilovefoodapp-test-default-rtdb`), dòng 143–149 (`SEED-09` gọi `importSeedToEmulator({ emulatorUrl, namespace, seedPath, reset: false })`).
- **Nguyên nhân gốc:** `verify-emulator-acceptance.mjs` dùng chung namespace phát triển và truyền `reset: true` vốn gửi `DELETE /.json` ở root, quét sạch toàn bộ sibling node không thuộc thực đơn.
- **Cách tái hiện:** Ghi `ReviewProbe = { preserved: true }` lên Emulator → chạy `verify-emulator-acceptance.mjs` bản cũ → `ReviewProbe` bị biến mất (`null`).
- **Giải pháp & lý do lựa chọn:** Tách namespace phát triển (`demo-uilovefoodapp-default-rtdb`) khỏi namespace kiểm thử (`demo-uilovefoodapp-test-default-rtdb`, `...-test-atomic-rtdb`, `...-test-rules-rtdb`) phù hợp `singleProjectMode: true`, đồng thời loại bỏ hoàn toàn thao tác `DELETE /.json` khỏi importer. Khi gửi `PATCH /.json` với payload `{ Category, Foods, StoreSettings }`, Firebase RTDB thay thế toàn bộ 3 cây con này (dọn luôn bản ghi thực đơn dư thừa) nhưng giữ nguyên tuyệt đối mọi khóa cấp root khác.
- **Code quan trọng trước và sau:**
  ```javascript
  // TRƯỚC (import-seed-emulator.mjs & verify-emulator-acceptance.mjs)
  if (reset) {
    await fetch(`${target.origin}/.json?ns=${ns}`, { method: "DELETE", headers: adminHeaders });
  }
  firstImport = await importSeedToEmulator({ reset: true }); // chạy trên DEFAULT_NAMESPACE

  // SAU (import-seed-emulator.mjs:337-348 & verify-emulator-acceptance.mjs:143-149)
  // Không bao giờ DELETE root; PATCH nguyên tử chỉ thay 3 nhánh Category, Foods, StoreSettings
  patchRes = await safeEmulatorFetch(patchUrl, {
    method: "PATCH",
    headers: adminHeaders,
    body: JSON.stringify(normalizedPayload),
  }, { expectedOrigin: target.origin, fetchImpl });

  firstImport = await importSeedToEmulator({
    emulatorUrl: target.origin,
    namespace: target.namespace, // mặc định DEFAULT_TEST_NAMESPACE
    seedPath,
    reset: false,
  });
  ```
- **Regression test & kết quả thực tế:** `scripts/firebase/tests/import-safety.test.mjs` (`P1-01`) **PASS** (`1,316ms` lần 1 / `1,208ms` lần 2) — xác minh `8/8` node ngoài seed + `DevSentinel` khớp deep-equal 100%, còn 2 bản ghi thực đơn dư thừa (`cat_stale_999`, `food_stale_999`) được dọn sạch.
- **Rủi ro còn lại:** Không còn rủi ro xóa nhầm từ script. Nếu dev cố ý muốn xóa trắng toàn bộ dữ liệu kể cả `Users`/`Orders` trên máy cục bộ, cần khởi động lại Emulator theo hướng dẫn ở Mục 4.3 của `docs/firebase-emulator-setup.md`.

### 4.2. P2-01 — Thay thế 10 ảnh chưa phù hợp với món ăn và danh mục

- **File & dòng trước/sau khi sửa:**
  - `docs/seed/firebase-seed.json`: cập nhật đúng 10 dòng `imagePath` (`cat_004` dòng 21, `cat_009` dòng 46, `food_008` dòng 167, `food_022` dòng 391, `food_024` dòng 423, `food_031` dòng 535, `food_034` dòng 583, `food_043` dòng 727, `food_046` dòng 775, `food_064` dòng 1063).
  - Thêm mới 10 file ảnh trong `app/src/main/assets/category/` (2 file) và `app/src/main/assets/food/` (8 file); bảo toàn 10 file ảnh gốc tại chỗ.
  - `scripts/firebase/validate-seed.mjs`: dòng 28–39 (`LEGACY_REPLACED_ASSETS`), dòng 768–795 (theo dõi `preservedLegacyAssets` riêng và vẫn cảnh báo mọi file thừa khác).
  - Tạo mới `docs/asset-review/task-03-1-1-image-comparison.md` và `docs/asset-review/task-03-1-1-before-after-contact-sheet.jpg`.
- **Nguyên nhân gốc:** Bộ asset gốc của repo khởi đầu chứa 2 icon (`cat4.png` hộp mì, `cat9.png` khoai chiên) và 8 ảnh stock không khớp với tên món tương ứng trong Firebase cũ; ở Task 3.1 đã giữ nguyên ảnh cũ thay vì tạo ảnh mới.
- **Cách tái hiện:** Kiểm tra trực quan bảng ảnh đối chiếu của reviewer (`foodapp-task31-asset-review.jpg`) và mở trực tiếp 10 file gốc trong `app/src/main/assets/` → xác nhận 10/10 nhận định của reviewer chính xác hoàn toàn.
- **Giải pháp & lý do lựa chọn:**
  - Dùng `image-generator` (Nano Banana) tạo 10 ảnh đúng chủ thể món/danh mục, không chữ/logo/watermark.
  - Xử lý 2 icon danh mục bằng thuật toán BFS border flood-fill alpha (`Format32bppArgb`) để tách sạch nền trắng bên ngoài (`TL_A=0, BR_A=0`) mà vẫn bảo toàn 100% độ đục của hạt cơm trắng và tô sứ bên trong (`CTR_A=255`), resize đúng `188x136` đồng nhất với `cat1.png..cat8.png`.
  - Chuẩn hóa 8 ảnh món về `900x600` (tỷ lệ 3:2, JPEG Q84, `99–148 KB`), chủ thể nằm cân giữa tương thích `ContentScale.Crop`.
  - Đặt tên file mới rõ nghĩa và **bảo toàn 10 file cũ trong `assets/`** để bản app Android hiện tại (đang đọc Firebase RTDB cũ trước Task 3.2) tiếp tục tải ảnh không lỗi.
- **Regression test & kết quả thực tế:** `validate-seed.mjs` xác nhận `73` ảnh seed hợp lệ + `10` ảnh legacy hợp lệ (`0` errors, `0` warnings); `tests/validation.test.mjs` xác minh bất kỳ file ảnh thừa thứ 11 nào ngoài allowlist lập tức sinh cảnh báo; kiểm tra trực tiếp 2 file APK xác nhận `73/73` ảnh seed + `10/10` ảnh legacy đóng gói đúng case-sensitive và `10/10` ảnh mới giải mã thành công; smoke test `Pixel_7a` mở `Sushi` (`cat4.png`) → `Spicy Tuna Roll` (`Spicy Tuna Roll.jpg`) mượt mà, 0 crash.
- **Rủi ro còn lại:** APK tăng tạm thời `+0.99 MB` (`+1,039,139` bytes) do giữ song song 10 ảnh cũ và 10 ảnh mới; sẽ dọn 10 ảnh cũ (giảm lại `~0.90 MB`) ngay sau khi Task 3.2 chuyển xong app sang schema mới.

### 4.3. P2-02 — Bảo đảm import nguyên tử (Atomic Import)

- **File & dòng trước/sau khi sửa:**
  - `scripts/firebase/import-seed-emulator.mjs`: trước thực hiện vòng lặp 3 request `PUT` tuần tự (`Category`, `Foods`, `StoreSettings`) và đọc lại file seed từ đĩa; sau thực hiện tại dòng 282–295 (dùng đúng `validation.normalizedData` một lần duy nhất) và dòng 337–373 (đúng 1 request `PATCH /.json?ns=<namespace>` với payload `{ Category, Foods, StoreSettings }`).
- **Nguyên nhân gốc:** 3 request HTTP `PUT` rời rạc không có tính nguyên tử — khi node `Foods` bị Emulator trả `HTTP 400`, `Category` đã bị ghi đè xong còn `StoreSettings` chưa ghi.
- **Cách tái hiện:** Thử gửi dữ liệu có `Category` thay đổi + `Foods` chứa key không hợp lệ `food.001` → bản cũ cập nhật xong `Category` rồi lỗi giữa chừng ở `Foods`.
- **Giải pháp & lý do lựa chọn:** Sử dụng tính năng atomic multi-location `PATCH` chính thức của Firebase RTDB REST API tại root (`/.json?ns=<namespace>`) chỉ mang 3 khóa `{ Category, Foods, StoreSettings }`, lấy trực tiếp từ snapshot bất biến do `validateSeedFile` trả về. Phân tách rõ mã lỗi (`VALIDATION_ERROR`, `RULES_ERROR`, `CONNECTION_ERROR`, `WRITE_ERROR`, `UNCERTAIN_WRITE_ERROR`, `READBACK_MISMATCH_ERROR`) và tự động đọc thăm dò DB nếu kết nối đứt giữa chừng.
- **Code quan trọng trước và sau:**
  ```javascript
  // TRƯỚC: 3 PUT tuần tự (có thể cập nhật nửa vời)
  for (const nodeName of ["Category", "Foods", "StoreSettings"]) {
    await fetch(`${target.origin}/${nodeName}.json?ns=${ns}`, { method: "PUT", body: JSON.stringify(seed[nodeName]) });
  }

  // SAU (scripts/firebase/import-seed-emulator.mjs:291-295 & 337-348): 1 PATCH nguyên tử duy nhất
  const normalizedPayload = {
    Category: validation.normalizedData.Category,
    Foods: validation.normalizedData.Foods,
    StoreSettings: validation.normalizedData.StoreSettings,
  };
  patchRes = await safeEmulatorFetch(`${target.origin}/.json?ns=${encodeURIComponent(target.namespace)}`, {
    method: "PATCH",
    headers: adminHeaders,
    body: JSON.stringify(normalizedPayload),
  }, { expectedOrigin: target.origin, fetchImpl });
  ```
- **Regression test & kết quả thực tế:** `scripts/firebase/tests/atomic-import.test.mjs` — cả 5 bài (`ATOMIC-01`, `ATOMIC-02`, `ATOMIC-03`, `ATOMIC-04`, `ATOMIC-NULLABLE`) đều **PASS**. Đặc biệt ở `ATOMIC-02`: lớp 1 (official importer) chặn tại `VALIDATION_ERROR` với `0` lời gọi mạng; lớp 2 (raw root `PATCH` gửi trực tiếp tới Emulator) bị trả `HTTP 400` và cả 3 node `Category`, `Foods`, `StoreSettings` giữ nguyên 100% baseline.
- **Rủi ro còn lại:** Nếu tiến trình mạng bị ngắt sau khi gói tin đã tới Emulator nhưng trước khi nhận phản hồi HTTP, script không thể biết chắc phía client nên chủ động đọc thăm dò lại DB và báo `UNCERTAIN_WRITE_ERROR` kèm `observedState` để người vận hành chạy lại import idempotent.

### 4.4. P2-03 — Hoàn thiện validator Firebase key và chuẩn hóa nullable

- **File & dòng trước/sau khi sửa:**
  - `scripts/firebase/validate-seed.mjs`: dòng 17–20 (regex & tập ký tự cấm), dòng 130–153 (`validateFirebaseKey`), dòng 161–198 (`normalizeSeedForRtdb`), dòng 308–695 (`validateGenericFirebaseData` tách biệt `enforceSeedIdFormat`), dòng 700–801 (`validateDemoSeedCatalog`), dòng 803–836 (`validateSeedObject`), dòng 877–1157 (`runNegativeSelfTests` đủ `NEG-01..NEG-23`).
- **Nguyên nhân gốc:** Validator cũ chỉ kiểm tra `id === key` là chuỗi không rỗng nên lọt `food.001`, `"0"`, `food_099` thay `food_001`, và chưa đồng bộ hóa quy tắc lược bỏ `null` của Firebase RTDB cho các field optional (`rating`, `calories`).
- **Cách tái hiện:** Thử chạy validator cũ với `food.001`, `"0"`, `food_099`, `rating = null`, `calories = null` → bản cũ trả `PASS` không nhất quán.
- **Giải pháp & lý do lựa chọn:**
  - Xây dựng `validateFirebaseKey(key, expectedRegex)` kiểm tra đầy đủ: kiểu `string` không rỗng, không khoảng trắng đầu/cuối, cấm `[.$#\[\]\/\x00-\x1f\x7f]`, `<= 768` UTF-8 bytes, khớp định dạng `^cat_[0-9]{3}$` / `^food_[0-9]{3}$` khi bật `enforceSeedIdFormat`.
  - Tách 2 lớp validation: Lớp 1 (`validateGenericFirebaseData`) kiểm tra ràng buộc Firebase RTDB chung (cho phép thực đơn tương lai vượt quá 64 món khi đặt `strictDemoCatalog: false`); Lớp 2 (`validateDemoSeedCatalog`) kiểm tra đúng tập ID `cat_001..cat_009` và `food_001..food_064` của bộ seed demo hiện tại.
  - Xây dựng hàm thuần `normalizeSeedForRtdb(seed)` tạo bản sao mới không mutate đầu vào: lược bỏ khóa `rating`/`calories` nếu giá trị là `null`/`undefined`, giữ nguyên giá trị `0` và `false`, còn các trường bắt buộc mang `null` bị từ chối ở bước validation.
- **Regression test & kết quả thực tế:** `node scripts/firebase/validate-seed.mjs --self-test` đạt **`23/23 PASS`** (`NEG-01..NEG-23`); `tests/validation.test.mjs` đạt **`7/7 PASS`** (bao gồm `$`, `id: 0` kiểu số, mở rộng >64 món ở chế độ generic, không mutate input và kiểm tra cảnh báo file ảnh thừa); `ATOMIC-NULLABLE` chứng minh `rating: null` / `calories: null` đi qua import + read-back khớp 100% trên Emulator.
- **Rủi ro còn lại:** Khi mở rộng thêm trường tùy chọn mới trong các giai đoạn sau (ví dụ `discountPriceVnd`), cần bổ sung tên trường vào `OPTIONAL_FOOD_KEYS` để đồng nhất quy tắc chuẩn hóa.

### 4.5. P3-01 — Dừng import khi thiếu/lỗi Security Rules & tăng cường an toàn mạng/CLI

- **File & dòng trước/sau khi sửa:**
  - `scripts/firebase/import-seed-emulator.mjs`: dòng 96–122 (`safeEmulatorFetch` kiểm tra lại origin & chặn mọi HTTP `3xx`), dòng 127–179 (`loadAndValidateRulesFile` bắt buộc file tồn tại, parse JSON, default-deny ở root, không mở `.write: true` cho `Category`/`Foods`/`StoreSettings`/`Roles`), dòng 297–331 (áp dụng Rules bắt buộc thành công trước `PATCH`), dòng 412–470 (`parseCliArgs` kiểm tra chặt mọi cờ CLI, không có cờ `--skip-validation`).
- **Nguyên nhân gốc:** Bản cũ bọc việc nạp Rules trong `if (fs.existsSync(DEFAULT_RULES_PATH))` nên khi thiếu file Rules vẫn âm thầm chạy tiếp với rules mặc định của Emulator; cũng chưa chặn HTTP redirect hay tham số CLI sai.
- **Cách tái hiện:** Xóa/truyền sai `--rules non-existent.json` → bản cũ bỏ qua bước Rules; bản mới lập tức dừng với `[IMPORT FAILED:RULES_ERROR]` và exit code `1`.
- **Giải pháp & lý do lựa chọn:** Áp dụng đúng quy trình 10 bước tuần tự có fail-fast: bất kỳ lỗi nào ở Rules (thiếu file, JSON hỏng, thiếu default-deny, mở `.write: true`, hoặc bị Emulator trả HTTP `400` khi biên dịch biểu thức Rules) đều dừng ngay trước bước `PATCH` và giữ nguyên dữ liệu hiện có.
- **Regression test & kết quả thực tế:** `scripts/firebase/tests/security-rules.test.mjs` (`RULE-01..RULE-10`) **PASS** hoàn toàn — gồm cả `RULE-03` dùng biểu thức Rules lỗi gửi thật lên Emulator nhận `HTTP 400` và `RULE-05..RULE-10` kiểm thử bằng client Guest (không token), Customer (`?auth=<customerJwt>`) và Admin (`?auth=<adminJwt>` đối chiếu `Roles/admin_test_01 == 'ADMIN'`), tuyệt đối không dùng `Bearer owner` để thay thế assertion phân quyền.
- **Rủi ro còn lại:** Cơ chế unsigned JWT (`alg: "none"`) chỉ dùng cho kiểm thử phân quyền trên Firebase Emulator cục bộ; trên production ở giai đoạn Auth (Tuần 3) Firebase sẽ xác thực chữ ký ID token thật của Firebase Auth.

### 4.6. P3-02 — Sửa hướng dẫn dừng Emulator an toàn

- **File & dòng trước/sau khi sửa:**
  - `docs/firebase-emulator-setup.md`: trước dòng 87–96 (chỉ có 1 đoạn ngắn và pipeline `Get-NetTCPConnection ... | Stop-Process -Force`); sau toàn bộ file được mở rộng gọn gàng lên `297` dòng, đặc biệt Mục 2 (tách dev/test namespace), Mục 3.4 (dừng an toàn: `Ctrl + C` → tra cứu `PID`/`Name`/`ExecutablePath`/`CommandLine` qua `Get-CimInstance Win32_Process` → xác minh chuỗi lệnh Firebase Emulator → `Stop-Process -Id <VERIFIED_PID> -Confirm`), Mục 4.2–4.6 (atomic import, phạm vi `--reset`, lệnh chạy regression test, bảng mã lỗi & khôi phục) và Mục 5.1 (xử lý xung đột cổng với ứng dụng bên thứ ba và đổi sang cổng `9100/4100/4500`).
- **Nguyên nhân gốc:** Lệnh PowerShell cũ dừng cưỡng bức mọi tiến trình đang lắng nghe trên cổng `9000`/`4000`/`4400` mà không kiểm tra tiến trình đó có phải Firebase Emulator hay không.
- **Giải pháp & kết quả thực tế:** Loại bỏ hoàn toàn pipeline `Stop-Process -Force` mù theo cổng; đã xác minh thực tế truy vấn `Get-CimInstance Win32_Process` trên Windows PowerShell 5.1 khi kiểm tra và dọn tiến trình Emulator sau phiên test.
- **Rủi ro còn lại:** Không.

---

## 5. Bảo toàn dữ liệu Emulator

- **Development namespace:** `demo-uilovefoodapp-default-rtdb` (mặc định của `import-seed-emulator.mjs`, dùng khi phát triển & kết nối Android Emulator).
- **Test namespaces cô lập:**
  - `demo-uilovefoodapp-test-default-rtdb` (mặc định của `verify-emulator-acceptance.mjs` và `tests/import-safety.test.mjs`).
  - `demo-uilovefoodapp-test-atomic-rtdb` (dùng cho `tests/atomic-import.test.mjs`).
  - `demo-uilovefoodapp-test-rules-rtdb` (dùng cho `tests/security-rules.test.mjs`).
- **Phương án cô lập test:** Mỗi suite chạy trên namespace `demo-uilovefoodapp-test-*` riêng biệt (tương thích `singleProjectMode: true` của `firebase.json`), tránh xung đột ngay cả khi `node --test` chạy song song nhiều file test, và **không bao giờ** ghi vào development namespace.
- **Snapshot trước khi chạy test (`tests/import-safety.test.mjs`):**
  - Trên development namespace (`demo-uilovefoodapp-default-rtdb`): đặt sentinel `Task311IsolationProbe = { source: "dev_namespace_must_not_be_touched", timestamp: 1797200000000 }`.
  - Trên test namespace (`demo-uilovefoodapp-test-default-rtdb`): khởi tạo đủ 8 node ngoài phạm vi seed (`Users/review_user`, `Roles/{review_user, admin_test_01}`, `Orders/review_order`, `Addresses/review_user/addr_01`, `Favorites/review_user/food_001`, `NotificationReads/review_user/notif_01`, `PublicStats/BestSelling/food_001`, `ReviewProbe: { preserved: true }`) cộng thêm 2 bản ghi thực đơn dư thừa (`Category/cat_stale_999`, `Foods/food_stale_999`).
- **Chuỗi thao tác thực thi liên tiếp:** Import #1 (`reset: false`) → Import #2 (`reset: false`) → Import `--reset` (`reset: true`) → toàn bộ Acceptance Suite (`SEED-01..SEED-18`).
- **Snapshot sau khi chạy & kết quả deep equality:**
  - `deepEqualNormalized(snapshotBefore, snapshotAfter).equal === true` trên toàn bộ **8/8 node ngoài phạm vi seed** (`ReviewProbe` giữ nguyên `{ preserved: true }`).
  - `Category/cat_stale_999` → `null`, `Foods/food_stale_999` → `null` (dữ liệu thực đơn dư thừa được dọn đúng phạm vi 3 node).
  - Development namespace `Task311IsolationProbe` khớp `100%` giá trị ban đầu (và được dọn sạch trong `finally`).
- **Phạm vi thực tế của `--reset`:** Chỉ làm mới nguyên tử đúng 3 nhánh `{ Category, Foods, StoreSettings }` bằng 1 `PATCH /.json`, **không bao giờ** thực hiện `DELETE /.json` ở root.

---

## 6. Atomic Import

- **Cơ chế ghi dữ liệu mới:** Đúng **1 request HTTP `PATCH /.json?ns=<namespace>`** gửi payload `{ Category, Foods, StoreSettings }` lấy trực tiếp từ snapshot bất biến `validation.normalizedData` (không đọc lại file sau validation).
- **Số request ghi dữ liệu:** `1` (đã xác minh trực tiếp bằng spy `fetchImpl` trong `ATOMIC-01`: đúng `1` request `PATCH /.json`, `0` request `PUT` dữ liệu, `0` request `DELETE`; bước `PUT /.settings/rules.json` là bước cấu hình Security Rules riêng biệt trước đó).
- **Phạm vi node được cập nhật:** Chính xác 3 khóa cấp root: `Category`, `Foods`, `StoreSettings`.
- **Kết quả thử nghiệm ghi thất bại (`ATOMIC-02`):**
  - *Lớp 1 (Official Importer):* Payload có `Category.cat_001.name` bị sửa + `Foods["food.001"]` key lỗi + `StoreSettings.storeName` bị sửa bị từ chối ngay tại `VALIDATION_ERROR` với **`0` request mạng**.
  - *Lớp 2 (Raw Emulator Write Boundary):* Gửi thẳng 1 request `PATCH /.json` mang payload lỗi trên tới Emulator test namespace → Emulator từ chối với **`HTTP 400`**; đọc lại toàn bộ `Category`, `Foods`, `StoreSettings` đều khớp `deepEqualNormalized === true` so với baseline trước khi gửi → **bằng chứng 0% cập nhật một phần**.
- **Kết quả import lặp lại & dọn dữ liệu dư:**
  - `ATOMIC-03`: 3 lần import liên tiếp đều trả `{ categories: 9, foods: 64, storeSettingsKeys: 12 }`, không sinh bản ghi trùng, `ReviewProbe` nguyên vẹn.
  - `ATOMIC-04`: Thêm `Category/cat_099` và `Foods/food_099` rồi chạy lại import → cả 2 bản ghi dư biến mất (`null`), 3 node khớp chính xác seed, `ReviewProbe` nguyên vẹn.
  - `ATOMIC-NULLABLE`: Seed tạm chứa `food_001.rating = null`, `food_002.calories = null`, `food_003.rating = 0`, `food_004.calories = 0` nạp qua official importer và read-back khớp 100% (`rating`/`calories` bị lược bỏ ở nơi là `null`, giá trị `0` giữ nguyên).

---

## 7. Validation và Nullable

- **Quy tắc Firebase key (`validateFirebaseKey`):**
  - Bắt buộc `typeof key === "string"` và `key.length > 0`.
  - Cấm khoảng trắng đầu/cuối (`key !== key.trim()`).
  - Cấm mọi ký tự đặc biệt Firebase RTDB & điều khiển ASCII: `/[.$#\[\]\/\x00-\x1f\x7f]/`.
  - Kích thước UTF-8 `<= 768` bytes.
  - Bắt buộc `item.id === firebaseKey` và `food.categoryId` phải tồn tại trong `Category`.
- **Quy tắc ID seed & khả năng mở rộng tương lai:**
  - Bộ seed demo mặc định (`strictDemoCatalog: true`, `enforceSeedIdFormat: true`): `Category` khớp `^cat_[0-9]{3}$` và phải có đủ chính xác `cat_001..cat_009`; `Foods` khớp `^food_[0-9]{3}$` và phải có đủ chính xác `food_001..food_064`.
  - Tầng tổng quát (`strictDemoCatalog: false`): cho phép danh mục vượt quá 64 món (đã kiểm chứng với `food_065` và `food_1000_promo` khi `enforceSeedIdFormat: false`) trong khi **vẫn luôn chặn** mọi ký tự Firebase key bất hợp lệ (như `food.illegal`).
- **Quy tắc optional field, `null`, `0` và `false`:**
  - Hai trường tùy chọn hiện tại: `Foods.rating` và `Foods.calories`.
  - Khi input có `rating: null` hoặc `calories: null` (hoặc `undefined`), `normalizeSeedForRtdb` trả về bản sao mới đã **lược bỏ khóa đó** (không mutate object gốc), đồng nhất 100% với hành vi Firebase RTDB khi lưu và read-back.
  - Trường bắt buộc mang `null` (`Foods.*.name`, `StoreSettings.storeName`, v.v.) bị **từ chối ngay** (`NEG-18`).
  - Giá trị biên hợp lệ `rating = 0`, `calories = 0`, `isAvailable = false` được **bảo toàn nguyên vẹn** — không biến `null` thành `0`.
- **Kết quả kiểm thử bổ sung (`NEG-01..NEG-23` + extended):** `23/23` built-in self-tests + `7/7` test trong `scripts/firebase/tests/validation.test.mjs` đạt **100% PASS** (chi tiết từng ID tại Mục 10).

---

## 8. Asset Review

### 8.1. Bảng đầy đủ 10 trường hợp thay thế

| ID | Tên | File cũ (bảo toàn) | File mới (trong seed) | Nguồn / Xử lý | Dung lượng (cũ → mới) | Trạng thái |
|---|---|---|---|---|---|---|
| `cat_004` | Sushi & Sashimi | `category/cat4.png` (`188x136`) | `category/cat_004_sushi.png` (`188x136`, PNG trong suốt) | Antigravity `image-generator` (Nano Banana) + BFS alpha `.NET System.Drawing` | `22,752` B → `33,905` B | **PASS** |
| `cat_009` | Mì Ý, Món Á & Salad | `category/cat9.png` (`188x136`) | `category/cat_009_pasta_asian_salad.png` (`188x136`, PNG trong suốt) | Antigravity `image-generator` (Nano Banana) + BFS alpha `.NET System.Drawing` | `18,067` B → `49,680` B | **PASS** |
| `food_008` | Pizza bốn loại phô mai | `food/Four Cheese Delight.jpg` (`900x600`) | `food/food_008_four_cheese_pizza.jpg` (`900x600`) | Antigravity `image-generator` (Nano Banana) + resize JPG Q84 | `90,887` B → `130,955` B | **PASS** |
| `food_022` | Gà giòn kẹp bánh quy bơ kiểu Mỹ | `food/Southern-Style Chicken Biscuit.jpg` (`900x600`) | `food/food_022_chicken_biscuit.jpg` (`900x600`) | Antigravity `image-generator` (Nano Banana) + resize JPG Q84 | `81,080` B → `113,675` B | **PASS** |
| `food_024` | Gà viên giòn phủ bơ tỏi Parmesan | `food/Garlic Parmesan Chicken.jpg` (`1060x606`) | `food/food_024_garlic_parmesan_chicken_bites.jpg` (`900x600`) | Antigravity `image-generator` (Nano Banana) + resize JPG Q84 | `92,400` B → `128,238` B | **PASS** |
| `food_031` | Hotdog bò kim chi cay Hàn Quốc | `food/Kimchi Hot Dog.jpg` (`900x600`) | `food/food_031_kimchi_hot_dog.jpg` (`900x600`) | Antigravity `image-generator` (Nano Banana) + resize JPG Q84 | `102,205` B → `115,399` B | **PASS** |
| `food_034` | Cơm cuộn cá ngừ sốt cay | `food/Spicy Tuna Roll.jpg` (`900x598`) | `food/food_034_spicy_tuna_roll.jpg` (`900x600`) | Antigravity `image-generator` (Nano Banana) + resize JPG Q84 | `107,849` B → `101,416` B | **PASS** |
| `food_043` | Ức bò xông khói hầm chậm sốt BBQ | `food/Smoked BBQ Brisket.jpg` (`900x629`) | `food/food_043_smoked_bbq_brisket.jpg` (`900x600`) | Antigravity `image-generator` (Nano Banana) + resize JPG Q84 | `197,078` B → `148,486` B | **PASS** |
| `food_046` | Thăn nội bò Filet Mignon cuộn ba rọi | `food/Bacon-Wrapped Filet Mignon.jpg` (`900x601`) | `food/food_046_bacon_wrapped_filet_mignon.jpg` (`900x600`) | Antigravity `image-generator` (Nano Banana) + resize JPG Q84 | `75,119` B → `99,933` B | **PASS** |
| `food_064` | Mì Ý tôm sú sốt bơ tỏi Scampi | `food/Shrimp Scampi.jpg` (`900x600`) | `food/food_064_shrimp_scampi_pasta.jpg` (`900x600`) | Antigravity `image-generator` (Nano Banana) + resize JPG Q84 | `156,098` B → `115,809` B | **PASS** |

### 8.2. Thống kê tồn kho ảnh & Ảnh hưởng dung lượng APK

- **Tổng số ảnh trong `app/src/main/assets/`:** trước `73` file → sau `83` file (`73` đang tham chiếu trong `firebase-seed.json` + `10` ảnh gốc bảo toàn tạm trong `LEGACY_REPLACED_ASSETS` để tương thích ngược RTDB cũ).
- **Số ảnh đang sử dụng:** `73/73` (`9` danh mục + `64` món ăn).
- **Số ảnh lưu trữ (legacy preserved):** `10` (đúng 10 file cũ được thay; validator cảnh báo ngay nếu xuất hiện file thứ 11 không tham chiếu).
- **Ảnh bị thiếu:** `0` | **Ảnh dùng trùng:** `0` | **Ảnh đã thay & kiểm tra trực quan thành công:** `10/10` | **Ảnh còn chưa xử lý:** `0`.
- **Link tài liệu đối chiếu trước và sau:** [task-03-1-1-image-comparison.md](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-03-1-1-image-comparison.md) (kèm contact sheet [task-03-1-1-before-after-contact-sheet.jpg](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-03-1-1-before-after-contact-sheet.jpg)).
- **Ảnh hưởng tới dung lượng APK & kiểm chứng đóng gói:**

| Biến thể APK | Trước Task 3.1.1 | Sau Task 3.1.1 | Chênh lệch | Đóng gói & Giải mã trong APK |
|---|---:|---:|---:|---|
| `app-debug.apk` | `24,458,462` B (`23.33 MB`) | `25,497,596` B (`24.32 MB`) | `+1,039,134` B (`+0.99 MB`) | `73/73` ảnh seed + `10/10` ảnh legacy có mặt chính xác UTF-8/case-sensitive (`0` thiếu); `10/10` ảnh mới giải mã thành công |
| `app-release-unsigned.apk` | `11,295,868` B (`10.77 MB`) | `12,335,007` B (`11.76 MB`) | `+1,039,139` B (`+0.99 MB`) | `73/73` ảnh seed + `10/10` ảnh legacy có mặt (`+2` file `dexopt/baseline.prof*`); `10/10` ảnh mới giải mã thành công |

*(Ghi chú: Sau khi Task 3.2 hoàn tất chuyển đổi sang schema mới và dọn 10 ảnh cũ `943,535` B, mức tăng ròng thực tế chỉ còn `~95 KB`.)*

---

## 9. Security Rules và Import Safety

- **Kiểm tra thiếu Rules file (`RULE-01`):** `importSeedToEmulator` ném `ImportError("RULES_ERROR")` trước bất kỳ request ghi nào (`0` PATCH, `RuleSentinel` bảo toàn); CLI `--rules non-existent-rules.json` trả exit code `1`.
- **Kiểm tra Rules JSON lỗi & cấu trúc không an toàn (`RULE-02`):** File JSON vỡ cú pháp và file đặt `".read": true, ".write": true` đều bị chặn tại `RULES_ERROR` với **`0` lời gọi `fetch`**.
- **Kiểm tra Rules bị Emulator từ chối (`RULE-03`):** File tạm hợp lệ JSON nhưng chứa biểu thức `".write": "invalid_expression((("` bị Emulator thật trả `HTTP 400` → importer ném `RULES_ERROR` trước khi gọi `PATCH`, dữ liệu cũ (`Category/cat_before_rule03`) giữ nguyên `100%`.
- **Kiểm thử phân quyền bằng client đúng vai trò (không dùng quyền owner cho assertion):**
  - `RULE-04`: Nạp `database.rules.json` chính thức + atomic import thành công (`9` Category, `64` Foods).
  - `RULE-05` (**Guest**, không token): `GET Category`, `Foods`, `StoreSettings`, `PublicStats/BestSelling` → đều `HTTP 200`.
  - `RULE-06` (**Guest**, không token): `PUT Foods/food_001/priceVnd` → `HTTP 401`, giá giữ nguyên `89000`.
  - `RULE-07` (**Customer**, `?auth=<customerJwt>`): `PUT StoreSettings/shippingFeeVnd` → `HTTP 401`, phí giao giữ nguyên `15000`.
  - `RULE-08` (**Customer**, `?auth=<customerJwt>`): `PUT Roles/customer_test_01 = "ADMIN"` → `HTTP 401`, role vẫn là `"CUSTOMER"`.
  - `RULE-09` (**Admin**, `?auth=<adminJwt>` với `Roles/admin_test_01 == "ADMIN"`): `PUT Foods/food_001/priceVnd = 95000` → `HTTP 200` (xác nhận đọc lại `95000`, rồi tự khôi phục về `89000` bằng chính `adminJwt` → `HTTP 200`).
  - `RULE-10` (**Guest**, không token): `GET Orders`, `GET /.json`, `GET Roles` → đều `HTTP 401`.
- **Cơ chế ngăn thao tác production, redirect & namespace:**
  - `assertSafeEmulatorTarget` chỉ chấp nhận giao thức `http:`, host thuộc `{127.0.0.1, localhost, ::1, [::1]}`, bắt buộc có port, chặn mọi domain `.firebaseio.com`/`.firebasedatabase.app`/`googleapis.com`, và bắt buộc namespace khớp `^demo-[a-z0-9-]+$`. Đã kiểm chứng `6/6` đích không an toàn bị chặn với `0` lời gọi `fetch` (`SEED-16`).
  - `safeEmulatorFetch` ép `redirect: "manual"`, đối chiếu lại `parsed.origin === expectedOrigin` và từ chối ngay mọi phản hồi `3xx` bằng `REDIRECT_BLOCKED_ERROR`.
  - `parseCliArgs` từ chối mọi cờ không hỗ trợ (bao gồm `--skip-validation`, exit code `2`) và cờ thiếu giá trị.

---

## 10. Kết quả kiểm thử chi tiết

### 10.1. Các lệnh thực tế đã chạy và Exit Code

| # | Lệnh thực tế | Exit code | Kết quả |
|---|---|---:|---|
| 1 | `node scripts/firebase/validate-seed.mjs --self-test` | `0` | Seed hợp lệ (`0` errors, `0` warnings, `73` active + `10` legacy), `23/23` `NEG-01..NEG-23` PASS |
| 2 | `node scripts/firebase/import-seed-emulator.mjs` | `0` | Import nguyên tử (`1` PATCH) vào `demo-uilovefoodapp-default-rtdb`, read-back khớp 100% |
| 3 | `node scripts/firebase/verify-emulator-acceptance.mjs` | `0` | **`18/18 PASS`** (`SEED-01..SEED-18`) trên `demo-uilovefoodapp-test-default-rtdb` |
| 4 | `node --test --test-reporter=spec scripts/firebase/tests/*.test.mjs` *(lần 1 & lần 2)* | `0` / `0` | **`21/21 PASS`** trên cả 2 lần chạy lặp lại (`0` fail, `0` skipped) |
| 5 | `node scripts/firebase/import-seed-emulator.mjs --emulator-url https://foodapp-6ac14-default-rtdb.asia-southeast1.firebasedatabase.app` | `1` | Bị chặn bởi `TARGET_GUARD_ERROR` trước khi gọi mạng |
| 6 | `node scripts/firebase/import-seed-emulator.mjs --rules non-existent-rules.json` | `1` | Bị chặn bởi `RULES_ERROR` trước khi gọi mạng |
| 7 | `node scripts/firebase/import-seed-emulator.mjs --skip-validation` | `2` | Bị chặn bởi `CLI_ARGUMENT_ERROR` |
| 8 | `node scripts/firebase/import-seed-emulator.mjs --reset` | `0` | Scoped reset nguyên tử 3 node, bảo toàn node ngoài seed |
| 9 | `node --test scripts/firebase/tests/atomic-import.test.mjs` *(khi tắt Emulator)* | `1` | Fail đúng kỳ vọng với `CONNECTION_ERROR` (chứng minh không giả PASS khi thiếu Emulator) |
| 10 | `.\gradlew.bat --stop; .\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue` | `0` | `BUILD SUCCESSFUL in 48s`; `26/26` unit test PASS; `lintDebug` `0` errors, `35` warnings |
| 11 | `.\gradlew.bat :app:connectedDebugAndroidTest` *(trên `Pixel_7a(AVD) - 15`)* | `0` | `BUILD SUCCESSFUL in 1m 32s`; `4/4` instrumented tests PASS |
| 12 | Smoke test `adb install` + mở `MainActivity` → `Sushi` → `Spicy Tuna Roll` trên `Pixel_7a` | `0` | Home, ItemList, Detail hiển thị đầy đủ dữ liệu RTDB cũ & ảnh legacy, `0` crash trong Logcat |
| 13 | Kiểm tra SHA-256 live Firebase production so với file backup | `0` | `LIVE_HTTP=200`, `MATCHES_BACKUP=true` (`9fdb17a6...864804`, `27,860` B) |

### 10.2. Nhóm Acceptance Test (`SEED-01` .. `SEED-18`)

| Test ID | Tình huống | Mong đợi | Thực tế | Exit code | Trạng thái |
|---|---|---|---|---:|---|
| `SEED-01` | Parse JSON | Thành công | `JSON.parse` thành công (`41,626` bytes UTF-8) | `0` | **PASS** |
| `SEED-02` | Kiểm tra danh mục | Đủ 9 danh mục | `9` danh mục (`cat_001..cat_009`), JSON Object | `0` | **PASS** |
| `SEED-03` | Kiểm tra món ăn | Đủ 64 món | `64` món (`food_001..food_064`), JSON Object | `0` | **PASS** |
| `SEED-04` | Kiểm tra quan hệ | 100% `categoryId` hợp lệ | `64/64` hợp lệ (`0` món mồ côi) | `0` | **PASS** |
| `SEED-05` | Kiểm tra giá | 100% giá nguyên VNĐ | `64/64` số nguyên dương (`25,000..289,000`), `0` field `Price` | `0` | **PASS** |
| `SEED-06` | Kiểm tra asset | Đủ 9 ảnh danh mục và 64 ảnh món | `9` + `64` khớp hoa/thường (`+10` ảnh legacy bảo toàn, `0` cảnh báo) | `0` | **PASS** |
| `SEED-07` | Kiểm tra trạng thái | Có nổi bật, hết hàng, bị ẩn | Đang bán=`56`, Nổi bật=`12`, Hết hàng=`5`, Bị ẩn=`3` | `0` | **PASS** |
| `SEED-08` | Kiểm tra `StoreSettings` | Đúng phí & ngưỡng miễn phí giao | `shippingFeeVnd=15000`, `freeShippingThresholdVnd=150000`, `Asia/Ho_Chi_Minh` | `0` | **PASS** |
| `SEED-09` | Import Emulator | Thành công | `1` PATCH nguyên tử vào `demo-uilovefoodapp-test-default-rtdb` (không `DELETE` root) | `0` | **PASS** |
| `SEED-10` | Import lần thứ hai | Không tạo dữ liệu trùng | Giữ nguyên đúng `9` Category, `64` Foods, `12` field StoreSettings | `0` | **PASS** |
| `SEED-11` | Đọc lại dữ liệu | Khớp seed sau chuẩn hóa | `deepEqualNormalized` khớp 100% | `0` | **PASS** |
| `SEED-12` | Khách đọc thực đơn | Được phép | Guest GET 4 nhánh công khai=`200`; GET root & Orders=`401/401` | `0` | **PASS** |
| `SEED-13` | Khách ghi thực đơn | Bị từ chối | Guest & Customer ghi Foods/Category/Roles đều `401`; `priceVnd=89000` | `0` | **PASS** |
| `SEED-14` | Khách sửa `StoreSettings` | Bị từ chối | Guest PUT & Customer PATCH đều `401`; `shippingFeeVnd=15000` | `0` | **PASS** |
| `SEED-15` | Dữ liệu sai schema | Validator phát hiện | Đạt `23/23` mẫu `NEG-01..NEG-23` | `0` | **PASS** |
| `SEED-16` | Script nhận URL production | Từ chối trước khi gửi request | Chặn `100%` đích không an toàn trước `fetch` | `0` | **PASS** |
| `SEED-17` | Tiếng Việt | Không lỗi encoding | Đọc ngược đúng dấu tiếng Việt & `Jalapeño`, `0` ký tự `U+FFFD` | `0` | **PASS** |
| `SEED-18` | Ảnh có ký tự đặc biệt | Đường dẫn trỏ đúng asset | Giải mã khớp file đĩa cho `ñ`, `%20`, `-`, chữ hoa/thường | `0` | **PASS** |

### 10.3. Nhóm Negative & Boundary Validation (`NEG-01` .. `NEG-23` + Extended)

| Test ID | Tình huống | Mong đợi | Thực tế | Exit code | Trạng thái |
|---|---|---|---|---:|---|
| `NEG-01` | `categoryId` không tồn tại (`cat_999`) | Validator từ chối | Bắt lỗi orphan `categoryId "cat_999"` | `0` | **PASS** |
| `NEG-02` | `priceVnd` âm (`-50000`) | Validator từ chối | Bắt lỗi positive integer VND | `0` | **PASS** |
| `NEG-03` | Boolean sai kiểu (`"true"`) | Validator từ chối | Bắt lỗi `"isAvailable" must be a boolean` | `0` | **PASS** |
| `NEG-04` | Ảnh không tồn tại | Validator từ chối | Bắt lỗi `Asset file does not exist` | `0` | **PASS** |
| `NEG-05` | Sai chữ hoa/thường tên ảnh | Validator từ chối | Bắt lỗi `Case mismatch` (`Meat Feast Pizza.jpg` vs `pizza.jpg`) | `0` | **PASS** |
| `NEG-06` | `id` lệch Firebase key | Validator từ chối | Bắt lỗi `"id" ("food_999") must match Firebase key "food_005"` | `0` | **PASS** |
| `NEG-07` | `StoreSettings` sai kiểu dữ liệu | Validator từ chối | Bắt lỗi `StoreSettings.isAcceptingOrders must be a boolean` | `0` | **PASS** |
| `NEG-08` | Sót field legacy (`Price` / `numberInCart`) | Validator từ chối | Bắt lỗi `forbidden legacy field "Price"` | `0` | **PASS** |
| `NEG-09` | Path traversal (`..%2F..%2FAndroidManifest.xml`) | Validator từ chối | Bắt lỗi `Path traversal or illegal separator` | `0` | **PASS** |
| `NEG-10` | Key chứa dấu chấm (`food.001`) | Validator từ chối | Bắt lỗi `illegal Firebase RTDB key` | `0` | **PASS** |
| `NEG-11` | Key chứa `#` (`food#001`) | Validator từ chối | Bắt lỗi `illegal Firebase RTDB key` | `0` | **PASS** |
| `NEG-12` | Key chứa `/` (`food/001`) | Validator từ chối | Bắt lỗi `illegal Firebase RTDB key` | `0` | **PASS** |
| `NEG-13` | Key chứa `[` `]` (`food[001]`) | Validator từ chối | Bắt lỗi `illegal Firebase RTDB key` | `0` | **PASS** |
| `NEG-14` | ID dạng chuỗi số (`"0"`) hoặc số (`0`) | Validator từ chối | Bắt lỗi định dạng `/^food_[0-9]{3}$/` & kiểu `string` | `0` | **PASS** |
| `NEG-15` | ID có khoảng trắng đầu/cuối (`" food_001 "`) | Validator từ chối | Bắt lỗi `leading or trailing whitespace` | `0` | **PASS** |
| `NEG-16` | `food_099` thay `food_001` | Validator từ chối | Bắt lỗi thiếu `food_001` & vượt phạm vi `food_001..food_064` | `0` | **PASS** |
| `NEG-17` | `cat_099` thay `cat_001` | Validator từ chối | Bắt lỗi thiếu `cat_001` & vượt phạm vi `cat_001..cat_009` | `0` | **PASS** |
| `NEG-18` | Field bắt buộc `null` (`name`, `storeName`) | Validator từ chối | Bắt lỗi `required field ... must not be null` | `0` | **PASS** |
| `NEG-19` | `rating = null` (optional) | Hợp lệ, lược bỏ khóa khi chuẩn hóa, không mutate input | `VALID & NORMALIZED`, khóa `rating` bị lược bỏ ở output, input giữ `null` | `0` | **PASS** |
| `NEG-20` | `calories = null` (optional) | Hợp lệ, lược bỏ khóa khi chuẩn hóa, không mutate input | `VALID & NORMALIZED`, khóa `calories` bị lược bỏ ở output, input giữ `null` | `0` | **PASS** |
| `NEG-21` | `rating = 0` và `calories = 0` | Hợp lệ và bảo toàn giá trị `0` | `VALID & NORMALIZED`, giữ nguyên `0` | `0` | **PASS** |
| `NEG-22` | `isAvailable = false` | Hợp lệ và bảo toàn `false` | `VALID & NORMALIZED`, giữ nguyên `false` | `0` | **PASS** |
| `NEG-23` | Key chứa ký tự điều khiển (`food_001\u0007`) | Validator từ chối | Bắt lỗi `illegal Firebase RTDB key or control character` | `0` | **PASS** |
| `VAL-EXT` | Key chứa `$`, mở rộng >64 món chế độ generic, cảnh báo ảnh thừa ngoài 10 file legacy | Hoạt động đúng | Chặn `$`, cho phép `food_065` & `food_1000_promo` khi `strictDemoCatalog: false`, cảnh báo `sneaky_unused.jpg` | `0` | **PASS** |

### 10.4. Nhóm Bảo toàn dữ liệu (`P1-01`), Atomic Import (`ATOMIC-01..04`) & Security Rules (`RULE-01..10`)

| Test ID | Tình huống | Mong đợi | Thực tế | Exit code | Trạng thái |
|---|---|---|---|---:|---|
| `P1-01` | Import #1, #2, `--reset` & Acceptance Suite cùng 8 node ngoài seed + `DevSentinel` | 100% node ngoài seed & dev namespace nguyên vẹn, xóa 2 món dư | Deep-equal 100% cả 8 node + `DevSentinel`; `cat_stale_999` & `food_stale_999` bị xóa | `0` | **PASS** |
| `SAFE-REDIR` | Phản hồi HTTP `302` chuyển hướng ra production | Bị chặn ngay | Ném `REDIRECT_BLOCKED_ERROR` | `0` | **PASS** |
| `SAFE-CLI` | Tham số CLI sai (`--skip-validation`, thiếu giá trị) | Bị từ chối | Ném `CLI_ARGUMENT_ERROR` (CLI exit `2`) | `0` | **PASS** |
| `SAFE-DROP` | Đứt kết nối khi gửi `PATCH` | Tự đọc thăm dò DB và báo trạng thái | Ném `UNCERTAIN_WRITE_ERROR` kèm `observedState="not_matching_seed"` | `0` | **PASS** |
| `ATOMIC-01` | Import hợp lệ | Đúng 1 `PATCH` nguyên tử (`0` DELETE), read-back khớp | Xác minh spy `dataWrites=1 (PATCH /.json)`, `deletes=0`, read-back khớp 100% | `0` | **PASS** |
| `ATOMIC-02` | Payload lỗi (mutated Cat + key lỗi `food.001` + mutated Store) | Importer chặn ở validation (`0` fetch); raw PATCH bị Emulator trả `400` không đổi node nào | Layer 1: `VALIDATION_ERROR` (`fetch=0`); Layer 2: Emulator `HTTP 400`, 3 node giữ nguyên 100% | `0` | **PASS** |
| `ATOMIC-03` | Import lặp 3 lần liên tiếp | Idempotent, không trùng, giữ node ngoài seed | Đúng `9`/`64`/`12`, `ReviewProbe` nguyên vẹn | `0` | **PASS** |
| `ATOMIC-04` | Dọn bản ghi dư (`cat_099`, `food_099`) trong 3 node seed | Bản ghi dư bị xóa, node ngoài seed giữ nguyên | `cat_099`/`food_099` = `null`, `ReviewProbe` nguyên vẹn | `0` | **PASS** |
| `ATOMIC-NULL` | Import seed tạm có `rating: null`, `calories: null`, `0` | Read-back lược bỏ `null`, giữ `0` | Đạt 100% trên Emulator thật | `0` | **PASS** |
| `RULE-01` | Thiếu Rules file | Import bị chặn trước khi ghi | `RULES_ERROR`, `0` PATCH, `RuleSentinel` nguyên vẹn | `0` | **PASS** |
| `RULE-02` | Rules JSON lỗi / `.write: true` | Import bị chặn trước khi gọi mạng | `RULES_ERROR`, `0` fetch | `0` | **PASS** |
| `RULE-03` | Rules biểu thức lỗi bị Emulator từ chối | Import bị chặn trước khi ghi | Emulator trả `HTTP 400` → `RULES_ERROR`, `0` PATCH, dữ liệu cũ nguyên vẹn | `0` | **PASS** |
| `RULE-04` | Rules hợp lệ | Import thành công | Áp dụng Rules & ghi 3 node thành công | `0` | **PASS** |
| `RULE-05` | Guest đọc thực đơn công khai | Cho phép (`200`) | 4 nhánh công khai đều `HTTP 200` | `0` | **PASS** |
| `RULE-06` | Guest sửa món | Từ chối (`401`) | `HTTP 401`, `priceVnd` giữ nguyên `89000` | `0` | **PASS** |
| `RULE-07` | Customer sửa `StoreSettings` | Từ chối (`401`) | `HTTP 401`, `shippingFeeVnd` giữ nguyên `15000` | `0` | **PASS** |
| `RULE-08` | Customer tự cấp `ADMIN` ở `Roles` | Từ chối (`401`) | `HTTP 401`, role vẫn `"CUSTOMER"` | `0` | **PASS** |
| `RULE-09` | Admin JWT sửa món (không dùng owner) | Cho phép (`200`) | `HTTP 200` (`89000 → 95000 → 89000`) | `0` | **PASS** |
| `RULE-10` | Guest đọc `Orders`, root, `Roles` | Từ chối (`401`) | Đều `HTTP 401` | `0` | **PASS** |

### 10.5. Nhóm kiểm tra hồi quy Android

| Test ID | Tình huống | Mong đợi | Thực tế | Exit code | Trạng thái |
|---|---|---|---|---:|---|
| `AND-DBG` | `:app:assembleDebug` | Build thành công, chứa đủ ảnh | `BUILD SUCCESSFUL`, `app-debug.apk` (`25,497,596` B), `73/73` seed + `10/10` legacy, `10/10` decode OK | `0` | **PASS** |
| `AND-REL` | `:app:assembleRelease` | Build thành công, chứa đủ ảnh | `BUILD SUCCESSFUL`, `app-release-unsigned.apk` (`12,335,007` B), `73/73` seed + `10/10` legacy, `10/10` decode OK | `0` | **PASS** |
| `AND-UT` | `:app:testDebugUnitTest --rerun` | `26/26` PASS (baseline) | `26/26` PASS (`0` failures, `0` errors) | `0` | **PASS** |
| `AND-LINT` | `:app:lintDebug --continue` | `0` errors, `35` warnings (baseline) | `0` errors, `35` warnings (không tăng cảnh báo hay lỗi mới) | `0` | **PASS** |
| `AND-INST` | `:app:connectedDebugAndroidTest` (`Pixel_7a`) | `4/4` PASS (baseline) | `4/4` PASS (`ExampleInstrumentedTest` 1 + `ReviewFixesComposeTest` 3) | `0` | **PASS** |
| `AND-SMOKE` | Smoke test Home → `Sushi` → `Spicy Tuna Roll` (`Pixel_7a`) | Tải RTDB cũ & ảnh legacy mượt, 0 crash | `HOME_HAS_PIZZA/SUSHI/MARGHERITA=True`, `LIST_HAS_SPICY_TUNA=True`, `DETAIL_HAS_ADD_TO_CART=True`, `0` crash | `0` | **PASS** |

*(Lưu ý phân tách phạm vi: `AND-SMOKE` xác minh ứng dụng hiện tại vẫn hoạt động ổn định với dữ liệu Firebase cũ và 10 ảnh legacy; việc ứng dụng Android đọc schema mới từ Firebase Emulator thuộc phạm vi Task 3.2.)*

---

## 11. Danh sách file thay đổi

### 11.1. File tạo mới trong Task 3.1.1 (18 file)

| File | Loại thay đổi | Dòng / Kích thước | Nội dung | Lý do |
|---|---|---:|---|---|
| `app/src/main/assets/category/cat_004_sushi.png` | Ảnh tạo mới | `33,905` B (`188x136`) | Icon PNG nền trong suốt Sushi (nigiri + maki) | Khắc phục `P2-01` cho `cat_004` |
| `app/src/main/assets/category/cat_009_pasta_asian_salad.png` | Ảnh tạo mới | `49,680` B (`188x136`) | Icon PNG nền trong suốt đĩa Mì Ý | Khắc phục `P2-01` cho `cat_009` |
| `app/src/main/assets/food/food_008_four_cheese_pizza.jpg` | Ảnh tạo mới | `130,955` B (`900x600`) | Ảnh Pizza bốn loại phô mai nguyên chiếc | Khắc phục `P2-01` cho `food_008` |
| `app/src/main/assets/food/food_022_chicken_biscuit.jpg` | Ảnh tạo mới | `113,675` B (`900x600`) | Ảnh Gà giòn kẹp bánh quy bơ kiểu Mỹ | Khắc phục `P2-01` cho `food_022` |
| `app/src/main/assets/food/food_024_garlic_parmesan_chicken_bites.jpg` | Ảnh tạo mới | `128,238` B (`900x600`) | Ảnh Gà viên giòn phủ bơ tỏi Parmesan | Khắc phục `P2-01` cho `food_024` |
| `app/src/main/assets/food/food_031_kimchi_hot_dog.jpg` | Ảnh tạo mới | `115,399` B (`900x600`) | Ảnh Hotdog bò kim chi cay Hàn Quốc | Khắc phục `P2-01` cho `food_031` |
| `app/src/main/assets/food/food_034_spicy_tuna_roll.jpg` | Ảnh tạo mới | `101,416` B (`900x600`) | Ảnh Cơm cuộn cá ngừ sốt cay (sushi roll) | Khắc phục `P2-01` cho `food_034` |
| `app/src/main/assets/food/food_043_smoked_bbq_brisket.jpg` | Ảnh tạo mới | `148,486` B (`900x600`) | Ảnh Ức bò xông khói thái lát sốt BBQ (không xương) | Khắc phục `P2-01` cho `food_043` |
| `app/src/main/assets/food/food_046_bacon_wrapped_filet_mignon.jpg` | Ảnh tạo mới | `99,933` B (`900x600`) | Ảnh Thăn nội bò Filet Mignon cuộn ba rọi | Khắc phục `P2-01` cho `food_046` |
| `app/src/main/assets/food/food_064_shrimp_scampi_pasta.jpg` | Ảnh tạo mới | `115,809` B (`900x600`) | Ảnh Mì Ý tôm sú sốt bơ tỏi Scampi | Khắc phục `P2-01` cho `food_064` |
| `docs/asset-review/task-03-1-1-before-after-contact-sheet.jpg` | Ảnh tạo mới | `530,458` B | Bảng contact sheet ghép 10 cặp ảnh trước & sau | Phục vụ reviewer đối chiếu trực quan (`P2-01`) |
| `docs/asset-review/task-03-1-1-image-comparison.md` | Tạo mới | `31` dòng | Tài liệu bảng so sánh chi tiết 10 ảnh trước/sau | Yêu cầu Mục 10.6 (`P2-01`) |
| `scripts/firebase/tests/test-helpers.mjs` | Tạo mới | `126` dòng | Helper chung (fixture 8 node ngoài seed, JWT giả lập Emulator, `adminRequest`, `withTempDir`) | Tránh trùng lặp code giữa 4 bộ test |
| `scripts/firebase/tests/validation.test.mjs` | Tạo mới | `145` dòng | Regression test validator, `NEG-01..23`, mở rộng >64 món, nullable & allowlist 10 ảnh cũ | Xác minh `P2-03` & `P2-01` |
| `scripts/firebase/tests/import-safety.test.mjs` | Tạo mới | `182` dòng | Regression test bảo toàn 8 node ngoài seed + cô lập dev namespace, `SEED-16`, redirect, CLI, drop | Xác minh `P1-01` & `P3-01` |
| `scripts/firebase/tests/atomic-import.test.mjs` | Tạo mới | `191` dòng | Regression test `ATOMIC-01..04` & `ATOMIC-NULLABLE` | Xác minh `P2-02` & `P2-03` |
| `scripts/firebase/tests/security-rules.test.mjs` | Tạo mới | `223` dòng | Regression test `RULE-01..RULE-10` với Guest/Customer/Admin thật trên Emulator | Xác minh `P3-01` |
| `docs/task-03-1-1-review-fixes-report.md` | Tạo mới | Báo cáo này | Báo cáo bàn giao phục vụ independent code review | Yêu cầu Mục 14 |

### 11.2. File chỉnh sửa từ Task 3.1 trong Task 3.1.1 (7 file)

| File | Loại thay đổi | Dòng cuối | Nội dung | Lý do |
|---|---|---:|---|---|
| `scripts/firebase/validate-seed.mjs` | Chỉnh sửa | `1,213` dòng | Tách 2 lớp validation, `validateFirebaseKey`, `normalizeSeedForRtdb`, `LEGACY_REPLACED_ASSETS` (10 file), `NEG-01..23` | Khắc phục `P2-03` & `P2-01` |
| `scripts/firebase/import-seed-emulator.mjs` | Chỉnh sửa | `510` dòng | Single atomic root `PATCH`, bỏ `DELETE` root, tách test namespace, bắt buộc Rules hợp lệ, `safeEmulatorFetch` chặn `3xx`, `parseCliArgs` | Khắc phục `P1-01`, `P2-02`, `P3-01` |
| `scripts/firebase/verify-emulator-acceptance.mjs` | Chỉnh sửa | `399` dòng | Mặc định chạy trên `DEFAULT_TEST_NAMESPACE`, bỏ `reset: true`, export `runSuite`, đồng bộ `normalizeSeedForRtdb` & `NEG-01..23` | Khắc phục `P1-01` |
| `docs/seed/firebase-seed.json` | Chỉnh sửa | `1,089` dòng | Cập nhật `imagePath` cho đúng 10 mục (`cat_004`, `cat_009` + 8 món ăn); giữ nguyên toàn bộ ID, giá, mô tả và nghiệp vụ | Khắc phục `P2-01` |
| `docs/firebase-emulator-setup.md` | Chỉnh sửa | `297` dòng | Viết lại quy trình dừng Emulator an toàn (`Ctrl+C`, `Get-CimInstance`), xung đột cổng & đổi cổng; bổ sung namespace, atomic import, `--reset`, regression test và xử lý lỗi | Khắc phục `P3-02` & cập nhật vận hành |
| `docs/firebase-data-schema.md` | Chỉnh sửa | `222` dòng | Bổ sung Mục 7 (quy tắc Firebase key, tách giới hạn demo 9/64, quy tắc optional `null` vs `0`/`false`) và cập nhật 10 tên ảnh mới | Đồng bộ hợp đồng dữ liệu với `P2-01` & `P2-03` |
| `docs/task-03-1-firebase-seed-report.md` | Chỉnh sửa | `435` dòng | Bảo toàn nguyên lịch sử Task 3.1, bổ sung 4 chú thích `[Hiệu chỉnh sau review – Task 3.1.1]` | Ghi nhận đầy đủ kết quả review |

### 11.3. Thay đổi đã tồn tại trước Task 3.1.1 (được bảo toàn nguyên vẹn)

- **32 file tracked** từ Task 1, Task 2, Task 2.1 và `.gitignore` của Task 3.1 (`10 M`, `22 D`, `63 insertions(+), 1654 deletions(-)`): **0 thay đổi mới** trong Task 3.1.1.
- **45 file untracked** còn lại của Task 1–3.1 (`app/src/main/...`, `app/src/test/...`, `app/src/androidTest/...`, `firebase.json`, `database.rules.json`, 3 báo cáo trước): **được bảo toàn nguyên vẹn 100%**.
- **0 file di chuyển, 0 file xóa** trong Task 3.1.1.

---

## 12. Git Change Summary

- **`git diff --check`:** **`exit code 0`** (không có lỗi khoảng trắng thừa, dòng trống cuối file hay conflict marker).
- **`git diff --stat` (các file tracked — giữ nguyên từ Task 1–3.1):**
  ```text
  32 files changed, 63 insertions(+), 1654 deletions(-)
  ```
- **`git diff --cached --stat`:** trống (`0` staged changes; chưa commit hay push).
- **`git status --short -uall`:**
  - `32` file tracked (`10 M`, `22 D`): không đổi so với trước Task 3.1.1.
  - `70` file untracked tổng cộng:
    - `52` file untracked có từ trước Task 3.1.1 (43 file Task 1–2.1 + 9 file Task 3.1 trong đó 7 file được cập nhật ở Task 3.1.1).
    - `18` file untracked tạo mới trong Task 3.1.1:
      - `app/src/main/assets/category/cat_004_sushi.png`
      - `app/src/main/assets/category/cat_009_pasta_asian_salad.png`
      - `app/src/main/assets/food/food_008_four_cheese_pizza.jpg`
      - `app/src/main/assets/food/food_022_chicken_biscuit.jpg`
      - `app/src/main/assets/food/food_024_garlic_parmesan_chicken_bites.jpg`
      - `app/src/main/assets/food/food_031_kimchi_hot_dog.jpg`
      - `app/src/main/assets/food/food_034_spicy_tuna_roll.jpg`
      - `app/src/main/assets/food/food_043_smoked_bbq_brisket.jpg`
      - `app/src/main/assets/food/food_046_bacon_wrapped_filet_mignon.jpg`
      - `app/src/main/assets/food/food_064_shrimp_scampi_pasta.jpg`
      - `docs/asset-review/task-03-1-1-before-after-contact-sheet.jpg`
      - `docs/asset-review/task-03-1-1-image-comparison.md`
      - `docs/task-03-1-1-review-fixes-report.md`
      - `scripts/firebase/tests/atomic-import.test.mjs`
      - `scripts/firebase/tests/import-safety.test.mjs`
      - `scripts/firebase/tests/security-rules.test.mjs`
      - `scripts/firebase/tests/test-helpers.mjs`
      - `scripts/firebase/tests/validation.test.mjs`
- **An toàn dữ liệu & sạch sẽ repository:** Không có file backup, không có `*-debug.log`, không có credential/token trong repo; bản backup `C:\BACKUP\FoodAppFirebaseBackups\foodapp-rtdb-backup-20261214-091357.json` (`27,860` B) hoàn toàn nguyên vẹn bên ngoài repo.

---

## 13. Technical Debt và giới hạn

1. **Tạm giữ 10 file ảnh cũ trong `app/src/main/assets/` (`+0.90 MB` APK):** Giữ có chủ đích để đảm bảo tương thích ngược 100% với Firebase RTDB cũ (`asia-southeast1`) cho đến khi Task 3.2 chuyển app sang schema mới. Sau Task 3.2 (hoặc sau khi dữ liệu production được chuyển đổi đồng bộ), cần xóa 10 file trong `LEGACY_REPLACED_ASSETS` và làm rỗng allowlist trong `validate-seed.mjs`.
2. **Giả định triển khai:** Các ảnh thay thế được sinh bằng AI (`image-generator` / Nano Banana) phục vụ mục đích portfolio/demo thực tế; không chứa logo, thương hiệu hay watermark.
3. **Điểm reviewer nên xác minh trực quan:** Mở [task-03-1-1-before-after-contact-sheet.jpg](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-03-1-1-before-after-contact-sheet.jpg) để đối chiếu nhanh chất lượng thẩm mỹ, độ khớp món ăn và nền trong suốt của cả 10 ảnh thay thế.
4. **Test chưa chạy:** Không có test nào trong phạm vi bị bỏ qua (`SEED`, `NEG`, `P1-01`, `ATOMIC`, `RULE`, JVM unit test, instrumented test, lint, APK decode và `Pixel_7a` smoke test đều đã chạy thật và PASS). Riêng phần app Android đọc trực tiếp schema mới từ Firebase Emulator nằm ngoài phạm vi Task 3.1.1 và sẽ được kiểm thử ở Task 3.2.
5. **Lưu ý rủi ro cho Task 3.2:** Khi đổi `FoodModel.Id` từ `Int` sang `id: String` (48 callers) và `CategoryModel.Id` từ `Int` sang `id: String` (14 callers), cần xử lý fallback an toàn khi đọc lại giỏ hàng `TinyDB` cũ còn lưu trên thiết bị trước khi chuyển sang Room ở Task 4; đồng thời DTO ở Task 3.2 nên khai báo `rating: Double? = null` và `calories: Int? = null` tương thích với quy ước lược bỏ field `null` của RTDB.

---

## 14. Checklist nghiệm thu

- [x] Đã sử dụng Android CLI.
- [x] Đã sử dụng Android Skills.
- [x] Đã sử dụng CodeGraph.
- [x] Đã sử dụng Firebase Emulator.
- [x] P1-01 đã xử lý.
- [x] P2-01 đã xử lý.
- [x] P2-02 đã xử lý.
- [x] P2-03 đã xử lý.
- [x] P3-01 đã xử lý.
- [x] P3-02 đã xử lý.
- [x] Dữ liệu ngoài seed được bảo toàn.
- [x] Import nguyên tử.
- [x] Validator phát hiện Firebase key sai.
- [x] Nullable được xử lý nhất quán.
- [x] Đã kiểm tra đủ 10 ảnh.
- [x] Đã kiểm tra Security Rules.
- [x] Toàn bộ regression test đạt.
- [x] Build Debug đạt.
- [x] Build Release đạt.
- [x] Unit test đạt.
- [x] Không phát sinh lint error.
- [x] Đã cập nhật tài liệu.
- [x] Đã tạo báo cáo Markdown.
- [x] Backup hiện tại được bảo toàn.
- [x] Firebase production được bảo toàn.

---

## 15. Đánh giá khả năng chuyển sang Task 3.2

- **Schema đã ổn định chưa?** **Sẵn sàng.** Cấu trúc 3 node (`Category`, `Foods`, `StoreSettings`), quy ước Firebase key, quy ước optional nullable (`rating`, `calories`) và kiểu dữ liệu JSON/Kotlin đã được chốt đầy đủ trong `docs/firebase-data-schema.md` và xác minh bằng 23 test biên/âm tính.
- **Importer đã an toàn chưa?** **Sẵn sàng.** Đảm bảo 10 bước kiểm soát chặt (TargetGuard, chặn redirect `3xx`, validate trước 1 lần duy nhất, bắt buộc Security Rules hợp lệ trước ghi, 1 `PATCH` nguyên tử, không `DELETE` root, tự kiểm tra read-back và tách namespace dev/test).
- **Emulator đã sẵn sàng cho Android chưa?** **Sẵn sàng.** `demo-uilovefoodapp-default-rtdb` đã được nạp sẵn dữ liệu sạch với Security Rules mặc định từ chối; tài liệu kết nối `10.0.2.2` và `adb reverse` đã hoàn chỉnh.
- **Asset đã sẵn sàng chưa?** **Sẵn sàng.** Toàn bộ `73/73` ảnh seed (bao gồm `10/10` ảnh thay mới đã kiểm tra trực quan) và `10/10` ảnh legacy đều đóng gói và giải mã thành công trong cả Debug & Release APK.
- **Còn vấn đề nào chặn việc tích hợp DTO và Mapper ở Task 3.2 không?** **Không còn blocker kỹ thuật nào.** Dự án đủ điều kiện chuyển sang **Task 3.2 — Android DTO, Mapper, Domain Model, VND Formatting & Emulator Integration** sau khi reviewer nghiệm thu Task 3.1.1.
