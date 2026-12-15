# Hướng dẫn thiết lập và vận hành Firebase Local Emulator Suite

Tài liệu này hướng dẫn cách khởi động, xác minh dịch vụ, áp dụng chính sách Security Rules, bảo toàn dữ liệu development, import dữ liệu thực đơn mẫu (`docs/seed/firebase-seed.json`), chạy acceptance/regression tests, xử lý lỗi theo từng giai đoạn và dừng an toàn **Firebase Local Emulator Suite** trên Windows PowerShell cho dự án `UILoveFoodApp`.

> **Phân biệt hai loại Emulator:**
> - **Firebase Local Emulator Suite** chạy trên máy phát triển (PC Windows, cổng `9000`/`4000`/`4400`), giả lập máy chủ Firebase Realtime Database cục bộ để kiểm thử dữ liệu và Security Rules mà không chạm tới database thật (`asia-southeast1`).
> - **Android Emulator (AVD)** là máy ảo hệ điều hành Android (ví dụ `Pixel_7a`, quản lý qua `android emulator` / Android SDK) dùng để chạy APK ứng dụng `com.example.foodapp`.

---

## 1. Yêu cầu môi trường và phiên bản đã kiểm chứng

| Thành phần | Yêu cầu tối thiểu | Phiên bản đã kiểm chứng trên máy |
|---|---|---|
| Hệ điều hành | Windows 10/11 (PowerShell 5.1+) | Windows PowerShell 5.1 |
| Java / JDK (`JAVA_HOME`) | JDK 17 trở lên (Firebase Database Emulator chạy trên JVM) | JetBrains OpenJDK `25.0.3` (`C:\Program Files\Android\Android Studio\jbr`) |
| Node.js | Node.js 20 LTS trở lên (có sẵn `fetch`, `AbortSignal.timeout`, `node:test`) | `v24.22.2` |
| npm | npm 10+ | `11.19.1` |
| Firebase CLI (`firebase-tools`) | `13.x` trở lên | `15.39.0` (Database Emulator `v4.11.2`, UI `v1.15.0`) |
| Android CLI (`android`) | `1.1+` | `1.1.17123800` (SDK `C:\Users\hai.tran3\AppData\Local\Android\Sdk`) |

Kiểm tra nhanh môi trường trên PowerShell:

```powershell
node --version
npm --version
& "$env:JAVA_HOME\bin\java.exe" -version
firebase --version
android info
```

> **Lưu ý an toàn:** Dự án cố tình **không** tạo file `.firebaserc` trỏ tới project thật (`foodapp-6ac14`) và luôn sử dụng demo project ID `demo-uilovefoodapp` (chạy ngoại tuyến, không cần `firebase login`, giảm tối đa rủi ro chạy nhầm lệnh lên production).

---

## 2. Cấu hình cổng, chính sách Namespace & bảo toàn dữ liệu Development

Được khai báo tại `firebase.json` (kèm `"singleProjectMode": true`) và `database.rules.json`:

| Dịch vụ | Host | Port | URL truy cập cục bộ |
|---|---|---:|---|
| Realtime Database Emulator | `127.0.0.1` | `9000` | `http://127.0.0.1:9000/?ns=demo-uilovefoodapp-default-rtdb` |
| Emulator UI | `127.0.0.1` | `4000` | `http://127.0.0.1:4000` |
| Emulator Hub | `127.0.0.1` | `4400` | `http://127.0.0.1:4400` |

### 2.1. Phân biệt Development Namespace và Test Namespace

| Loại Namespace | Mẫu hợp lệ | Namespace cụ thể | Được phép dùng cho |
|---|---|---|---|
| **Development Namespace** | `demo-uilovefoodapp-default-rtdb` | `demo-uilovefoodapp-default-rtdb` | Import seed chủ động qua `import-seed-emulator.mjs`; kết nối app Android (`debug` build ở Task 3.2+). **Bị từ chối tuyệt đối** ở acceptance test và các helper ghi của regression test. |
| **Test Namespaces (cô lập)** | `^demo-uilovefoodapp-test-[a-z0-9]+(?:-[a-z0-9]+)*$` | `demo-uilovefoodapp-test-default-rtdb` (acceptance & `import-safety`), `demo-uilovefoodapp-test-atomic-rtdb`, `demo-uilovefoodapp-test-rules-rtdb`, `demo-uilovefoodapp-test-emuverify-rtdb`, `demo-uilovefoodapp-test-errors-rtdb` | `verify-emulator-acceptance.mjs` (`assertSafeTestNamespace`) và toàn bộ `scripts/firebase/tests/*.test.mjs`. |

### 2.2. Chính sách bảo toàn Development Data

1. **Import thủ công (`import-seed-emulator.mjs`):** chấp nhận mọi namespace `^demo-[a-z0-9]+(?:-[a-z0-9]+)*$` (mặc định `demo-uilovefoodapp-default-rtdb`), chỉ ghi nguyên tử 3 nhánh `{ Category, Foods, StoreSettings }` bằng 1 `PATCH /.json` và **không bao giờ** gọi `DELETE /.json` ở root — bảo toàn mọi node ngoài phạm vi seed (`Users`, `Roles`, `Orders`, `Addresses`, `Favorites`, `NotificationReads`, `PublicStats`, v.v.).
2. **Acceptance test (`verify-emulator-acceptance.mjs`):** chỉ chấp nhận namespace khớp `demo-uilovefoodapp-test-*` thông qua `assertSafeTestNamespace`. Truyền `--namespace demo-uilovefoodapp-default-rtdb`, namespace production, namespace rỗng hoặc tiền tố giả mạo (`demo-uilovefoodapp-testing`, `demo-uilovefoodapp-test`) sẽ bị từ chối ngay với mã `TEST_NAMESPACE_GUARD_ERROR` (exit code `1`) và **0 request mạng**.
3. **Automated Regression Tests (`scripts/firebase/tests/*.test.mjs`):**
   - **Không thực hiện bất kỳ thao tác ghi nào** (`PUT`, `PATCH`, `POST`, `DELETE`) hay cập nhật Security Rules lên `demo-uilovefoodapp-default-rtdb`.
   - Helper tập trung `adminRequest` trong `scripts/firebase/tests/test-helpers.mjs` bắt buộc kiểm tra `assertSafeTestNamespace` trước mọi thao tác ghi.
   - Khi cần xác minh tính cô lập, test chỉ gọi `readDevelopmentNamespaceSnapshotReadOnly()` (thuần `GET`, so sánh deep equality / SHA-256 trong bộ nhớ, không in nội dung riêng tư ra log).
   - Mọi kịch bản cần tạo dữ liệu giả trong development namespace để xác minh độc lập (như `DEV-01..DEV-04`, `REVIEW-01..05`) được chạy qua harness riêng `scripts/firebase/verify-review-findings.mjs` trên một **Firebase Emulator tạm thời cô lập** với **cổng loopback động ngẫu nhiên** (database, hub, logging cấp phát động qua `scripts/firebase/harness-lifecycle.mjs` và xác minh sở hữu 4 lớp: tiến trình còn sống + tín hiệu sẵn sàng trên stdout riêng + khớp Hub PID hậu duệ + `verifyFirebaseEmulator`), tuyệt đối không tự bám sang instance đang chạy sẵn.

---

## 3. Khởi động và dừng Firebase Emulator an toàn trên Windows PowerShell

### 3.1. Kiểm tra xung đột port trước khi chạy

```powershell
Get-NetTCPConnection -LocalPort 9000,4000,4400 -State Listen -ErrorAction SilentlyContinue |
    Select-Object LocalAddress, LocalPort, State, OwningProcess
```

Nếu không có dòng nào trả về, cả 3 cổng đều trống. Nếu có cổng đang bị chiếm, xem **Mục 3.4** và **Mục 6.1** trước khi dừng bất kỳ tiến trình nào.

### 3.2. Khởi động Emulator

Mở cửa sổ PowerShell tại thư mục gốc dự án `C:\BACKUP\IdeaProjects\UILoveFoodApp` và chạy:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
firebase emulators:start --only database --project demo-uilovefoodapp
```

Lưu/khôi phục snapshot nội bộ của Emulator Suite (khác với file JSON seed thuần):

```powershell
firebase emulators:start --only database --project demo-uilovefoodapp --import=.emulator-data --export-on-exit=.emulator-data
```

*(Thư mục `.emulator-data/` đã nằm trong `.gitignore`.)*

### 3.3. Mở Emulator UI

- Tổng quan Emulator UI: http://127.0.0.1:4000
- Realtime Database viewer (Development): http://127.0.0.1:4000/database/demo-uilovefoodapp-default-rtdb/data
- Realtime Database viewer (Acceptance Test): http://127.0.0.1:4000/database/demo-uilovefoodapp-test-default-rtdb/data

### 3.4. Dừng Emulator an toàn (không dừng nhầm tiến trình khác)

1. **Cách ưu tiên (luôn dùng trước):** Trong cửa sổ PowerShell đang chạy `firebase emulators:start`, nhấn **`Ctrl + C`** và chờ tiến trình thoát gọn gàng (nhấn `Y` nếu được hỏi `Terminate batch job?`).
2. **Chỉ khi terminal bị mất/treo — xác minh PID, file thực thi và CommandLine trước khi dừng:**

   ```powershell
   $pids = Get-NetTCPConnection -LocalPort 9000,4000,4400 -State Listen -ErrorAction SilentlyContinue |
       Select-Object -ExpandProperty OwningProcess -Unique

   foreach ($pidItem in $pids) {
       Get-CimInstance Win32_Process -Filter "ProcessId = $pidItem" |
           Select-Object ProcessId, Name, ExecutablePath, CommandLine |
           Format-List
   }
   ```

3. **Phân biệt tiến trình Firebase Emulator với ứng dụng bên thứ ba:**
   - **Đúng là Firebase Emulator** khi `CommandLine` chứa `firebase-database-emulator-v*.jar` (trên `java.exe`, cổng `9000`) hoặc `firebase-tools` / `emulators:start` / `ui-v*` (trên `node.exe`, cổng `4000`/`4400`).
   - **Ứng dụng khác chiếm cổng** (MinIO, SonarQube, PHP-FPM, dev server khác...): **TUYỆT ĐỐI KHÔNG** dùng `Stop-Process`. Chuyển sang **Mục 6.1** để đổi cổng an toàn.
4. **Chỉ dừng đúng PID đã xác minh là Firebase Emulator:**

   ```powershell
   Stop-Process -Id <VERIFIED_PID> -Confirm
   ```

   *(Không dùng pipeline dừng hàng loạt theo cổng `Get-NetTCPConnection ... | Stop-Process -Force`.)*

---

## 4. Cơ chế xác minh Emulator, Chính sách Security Rules & Vận hành Script

### 4.1. Cách xác minh dịch vụ Firebase RTDB Emulator (`verifyFirebaseEmulator`)

Trước khi gửi bất kỳ request ghi nào (`PUT /.settings/rules.json` hoặc `PATCH /.json`), `import-seed-emulator.mjs` gọi `GET /.inspect/databases.json` (endpoint thuần đọc của RTDB Emulator, không tự tạo namespace mới) qua `safeEmulatorFetch` (chặn mọi HTTP `3xx` redirect, giới hạn timeout mặc định `5,000ms`) và xác minh đủ 4 điều kiện:
1. **HTTP status phải là `200`** (trả `404`/`500` → `EMULATOR_VERIFICATION_ERROR`; trả `3xx` → `REDIRECT_BLOCKED_ERROR`).
2. **`Content-Type` phải có media type `application/json`** (từ chối `text/html`, `text/plain` hoặc thiếu header).
3. **Header đặc trưng của Firebase RTDB Emulator:** bắt buộc có `x-firebase-project-id` hoặc `x-firebase-uuid`.
4. **Cấu trúc JSON hợp lệ:** `JSON.parse` thành công và phải là **JSON Array** các object `{ name: "<non-empty string>" }`. Hỗ trợ cả Emulator mới khởi tạo (chưa có target namespace) lẫn Emulator đã có dữ liệu.

Nếu bất kỳ bước xác minh nào thất bại, importer dừng ngay với **0 request ghi**.

### 4.2. Chính sách kiểm tra Security Rules (`validateRulesPolicy`)

Trước khi liên hệ Emulator, `loadAndValidateRulesFile` kiểm tra sự tồn tại của `database.rules.json`, parse JSON và kiểm toán đệ quy toàn bộ cây `rules` bằng **chính sách allowlist** (tuyệt đối không dùng `eval()`):
- Root `rules` bắt buộc khai báo rõ `".read": false` và `".write": false`.
- Bắt buộc có đủ 3 node `Category`, `Foods`, `StoreSettings`.
- **Quyền đọc công khai (`.read: true`):** chỉ cho phép trên danh sách tường minh `Category`, `Foods`, `StoreSettings`, `PublicStats/BestSelling`. Mọi node khác (như `Orders`, `Users`, `Roles`, `$other`) mở `.read !== false` đều bị từ chối.
- **Quyền ghi (`.write`):** trên các node quản trị được phép (`Category`, `Foods`, `StoreSettings`, `PublicStats/BestSelling`), chỉ chấp nhận `false` hoặc đúng biểu thức chuẩn `auth != null && root.child('Roles').child(auth.uid).val() === 'ADMIN'`.
  - Mọi giá trị boolean `true`, chuỗi `"true"`, chuỗi có khoảng trắng/ngoặc `"( true )"`, biểu thức luôn đúng (`"1 == 1"`, `"!false"`, `"auth == null || true"`, `"<admin> || true"`), node con mở quyền ghi (`Foods/food_001/.write`), hoặc wildcard mở quyền ghi/đọc (`Foods/$foodId/.write`, `$other/.write`) đều bị chặn bằng `RULES_ERROR` trước khi chạm tới namespace đích.
- **Node `Roles`:** cấm tuyệt đối mọi quyền ghi từ client (kể cả tại `Roles/$uid`) để ngăn tự cấp quyền `ADMIN`.
- **Cách mở rộng ở các giai đoạn sau (Auth, Orders, Favorites...):** khi bổ sung nghiệp vụ mới ở Tuần 3+, cập nhật tường minh danh sách đường dẫn/biểu thức được phép trong `scripts/firebase/emulator-safety.mjs` (`PUBLIC_READ_PATHS`, `ADMIN_WRITE_ALLOWED_PATHS`, `AUTHORIZED_ADMIN_WRITE_EXPRESSIONS` hoặc quy tắc theo từng node mới) đi kèm bộ test phân quyền thực tế trên Firebase Emulator trong `scripts/firebase/tests/security-rules.test.mjs`.

### 4.3. Các lệnh chạy Validator, Import, Acceptance & Regression Tests

```powershell
# 1. Kiểm tra bộ seed + 23 bài tự kiểm thử âm tính & biên (không cần bật Emulator)
node scripts/firebase/validate-seed.mjs --self-test

# 2. Import seed nguyên tử vào Development Namespace (cần Emulator đang chạy ở cổng 9000)
node scripts/firebase/import-seed-emulator.mjs

#    Làm mới nguyên tử đúng 3 node seed (vẫn bảo toàn mọi node ngoài seed như Users/Orders)
node scripts/firebase/import-seed-emulator.mjs --reset

# 3. Chạy Acceptance Suite (SEED-01..SEED-18) trên Test Namespace cô lập (mặc định demo-uilovefoodapp-test-default-rtdb)
#    Tự động tôn trọng biến môi trường FOODAPP_TEST_EMULATOR_URL nếu có; cờ --emulator-url có độ ưu tiên cao hơn.
node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9000

# 4. Chạy toàn bộ Regression Test Suite bằng Node.js built-in test runner
#    (36 tests: validation, atomic-import, import-safety, security-rules, emulator-verification, error-classification, harness-isolation)
$env:FOODAPP_TEST_EMULATOR_URL = "http://127.0.0.1:9000"
node --test scripts/firebase/tests/*.test.mjs

# 5. Chạy Independent Verification Harness trên Emulator tạm thời cô lập (cổng loopback động, xác minh sở hữu tiến trình & tự dọn sạch)
node scripts/firebase/verify-review-findings.mjs
```

> **Phân biệt file seed JSON với thư mục `--import` của Emulator:**
> `docs/seed/firebase-seed.json` là file JSON chuẩn của dự án, nạp qua `import-seed-emulator.mjs`. Cờ `firebase emulators:start --import <dir>` chỉ nhận thư mục export nội bộ của Firebase CLI (`firebase-export-metadata.json` + `database_export/*.json`).

Kiểm tra nhanh dữ liệu Development qua PowerShell (quyền khách vãng lai):

```powershell
Invoke-RestMethod -Uri "http://127.0.0.1:9000/Category.json?ns=demo-uilovefoodapp-default-rtdb"
Invoke-RestMethod -Uri "http://127.0.0.1:9000/StoreSettings.json?ns=demo-uilovefoodapp-default-rtdb"
```

---

## 5. Bảng mã lỗi, trạng thái Database & hướng dẫn xử lý sự cố Import

Khi thất bại, `import-seed-emulator.mjs` in rõ định dạng:
`[IMPORT FAILED:<ERROR_CODE>] (stage=<stage>, seedWriteState=<seedWriteState>, rulesState=<rulesState>) <message>`

| Mã lỗi | Giai đoạn (`stage`) | Trạng thái dữ liệu seed (`seedWriteState`) | Trạng thái Rules (`rulesState`) | Hướng dẫn xử lý |
|---|---|---|---|---|
| `CLI_ARGUMENT_ERROR` | `cli_parse` | `not_attempted` (chưa ghi) | `not_attempted` | Sửa tham số CLI không hợp lệ hoặc bị thiếu giá trị (exit `2`). |
| `TARGET_GUARD_ERROR` | `target_guard` | `not_attempted` (chưa ghi) | `not_attempted` | Dùng đúng `http://127.0.0.1:<port>` và namespace `demo-*`. |
| `TEST_NAMESPACE_GUARD_ERROR` | `test_namespace_guard` | `not_attempted` (chưa ghi) | `not_attempted` | Acceptance/test chỉ được dùng namespace `demo-uilovefoodapp-test-*`. |
| `VALIDATION_ERROR` | `validation` | `not_attempted` (chưa ghi) | `not_attempted` | Chạy `node scripts/firebase/validate-seed.mjs` để xem và sửa lỗi seed. |
| `RULES_ERROR` | `rules_validation` / `rules_apply` | `not_attempted` (chưa ghi) | `rejected_local_policy` hoặc `rejected` | Kiểm tra lại `database.rules.json` (cú pháp JSON, chính sách default-deny/admin-only, cú pháp biểu thức Firebase Rules). |
| `EMULATOR_VERIFICATION_ERROR` | `emulator_probe` | `not_attempted` (chưa ghi) | `not_attempted` | Cổng đích không phải Firebase RTDB Emulator thật (trả HTML/text/JSON sai/404/500). Kiểm tra dịch vụ đang chạy trên cổng đó (Mục 6.1). |
| `CONNECTION_ERROR` | `emulator_probe` | `not_attempted` (chưa ghi) | `not_attempted` | Không kết nối được hoặc timeout trước khi gửi Rules/PATCH. Khởi động lại Emulator rồi thử lại. |
| `RULES_CONNECTION_ERROR` | `rules_apply` | `not_attempted` (chưa gửi PATCH seed) | `uncertain` | Mất kết nối/timeout lúc `PUT /.settings/rules.json`. Seed chưa ghi, nhưng trạng thái Rules trên Emulator chưa chắc chắn — kiểm tra Emulator và chạy lại import. |
| `RULES_UNCERTAIN_ERROR` | `rules_apply` | `not_attempted` (dừng trước PATCH seed) | `uncertain` (kèm `observedRulesState`) | Proxy/gateway trung gian trả HTTP `502`/`503`/`504` cho `PUT /.settings/rules.json`; không thể kết luận Rules đã áp dụng hay chưa — dừng trước PATCH và cần kiểm tra lại Rules trên Emulator rồi chạy lại. |
| `WRITE_ERROR` | `seed_patch` | `rejected_not_committed` (Emulator từ chối rõ ràng, ví dụ HTTP `400`) | `applied` | Atomic `PATCH` bị Emulator từ chối rõ ràng. Dữ liệu 3 node không bị cập nhật một phần; xem chi tiết lỗi HTTP và sửa dữ liệu. |
| `UNCERTAIN_WRITE_ERROR` | `seed_patch` | `uncertain` (kèm `observedState`) | `applied` | Xảy ra khi mất kết nối/timeout HOẶC nhận HTTP trung gian `502`/`503`/`504` cho `PATCH /.json`. Xem mục **5.2** bên dưới. |
| `READBACK_CONNECTION_ERROR` | `readback` | `committed_patch_succeeded` (**PATCH đã thành công**) | `applied` | Xem mục **5.1** bên dưới. |
| `READBACK_PARSE_ERROR` | `readback` | `committed_patch_succeeded` (**PATCH đã thành công**) | `applied` | Xem mục **5.1** bên dưới. |
| `READBACK_MISMATCH_ERROR` | `readback` | `committed_mismatch` (**PATCH đã thành công nhưng đọc lại lệch**) | `applied` | Kiểm tra tiến trình ghi đồng thời trên cùng namespace rồi chạy lại import. |
| `REDIRECT_BLOCKED_ERROR` | Tùy `stage` (`emulator_probe` / `rules_apply` / `seed_patch` / `readback`) | Phụ thuộc `stage`: `not_attempted` trước PATCH, hoặc **`committed_patch_succeeded` nếu xảy ra ở `readback`** | Phụ thuộc `stage` | Kiểm tra proxy/cấu hình mạng cục bộ gây 3xx redirect; nếu xảy ra ở `readback`, xác minh trực tiếp DB trước khi thử lại. |

### 5.1. Xử lý khi PATCH thành công nhưng Read-back thất bại (`READBACK_CONNECTION_ERROR`, `READBACK_PARSE_ERROR`, `REDIRECT_BLOCKED_ERROR` ở `readback`)

- **Quan trọng:** Vì `PATCH /.json` đã trả HTTP `200` trước đó, **dữ liệu `Category`, `Foods`, `StoreSettings` trên Emulator nhiều khả năng đã được cập nhật**; script cố tình **không** tự động rollback hay xóa dữ liệu.
- **Các bước xử lý:**
  1. Kiểm tra Emulator còn hoạt động và không có proxy/redirect cục bộ can thiệp.
  2. Đọc kiểm tra trực tiếp trạng thái thực tế của 3 node (`Invoke-RestMethod` hoặc mở Emulator UI tại `http://127.0.0.1:4000`).
  3. Chạy lại `node scripts/firebase/import-seed-emulator.mjs` (thao tác `PATCH` có tính idempotent, an toàn khi chạy lại và sẽ thực hiện đọc ngược xác minh đầy đủ).

### 5.2. Xử lý khi kết quả ghi chưa xác định (`UNCERTAIN_WRITE_ERROR` & `RULES_UNCERTAIN_ERROR`)

- **`UNCERTAIN_WRITE_ERROR` (`seed_patch`):** xảy ra khi mất kết nối/timeout HOẶC nhận phản hồi HTTP trung gian `502`/`503`/`504` cho `PATCH /.json`, nên không thể kết luận chắc chắn request vừa rồi đã commit hay bị từ chối.
- Script tự thực hiện bước thăm dò đọc lại 3 node DB và báo `observedState`:
  - `current_matches_seed`: dữ liệu **hiện tại** trên DB đang khớp bộ seed chuẩn (lưu ý: chỉ phản ánh trạng thái hiện tại, **không** tự chứng minh request vừa lỗi là nguyên nhân commit).
  - `not_matching_seed`: dữ liệu hiện tại trên DB chưa khớp bộ seed chuẩn.
  - `unreachable_after_failure`: Emulator tạm không phản hồi nên không đọc được trạng thái hiện tại.
- **`RULES_UNCERTAIN_ERROR` (`rules_apply`):** xảy ra khi `PUT /.settings/rules.json` nhận HTTP `502`/`503`/`504`. Script dừng ngay trước bước `PATCH` (`seedWriteState=not_attempted`, `rulesState=uncertain`), đọc thăm dò `/.settings/rules.json` (`observedRulesState`: `current_matches_rules` / `not_matching_rules` / `unreachable_after_failure`) và không tự ghi dữ liệu hay rollback mù quáng.
- **Cách xử lý:** Xác nhận Emulator hoạt động ổn định, kiểm tra trạng thái thực tế trên Emulator UI rồi chạy lại `node scripts/firebase/import-seed-emulator.mjs` để đồng bộ chắc chắn.

---

## 6. Xử lý sự cố Port & Java

### 6.1. Khi port `9000` / `4000` / `4400` đang bị chiếm

1. Chạy lệnh kiểm tra ở **Mục 3.4** để xem chính xác `ProcessId`, `Name`, `ExecutablePath` và `CommandLine`.
2. Nếu là tiến trình Firebase Emulator cũ bị kẹt → dừng đúng PID đã xác minh bằng `Stop-Process -Id <VERIFIED_PID> -Confirm`.
3. Nếu cổng đang bị **một ứng dụng khác** sử dụng → **không dừng ứng dụng đó**; đổi sang bộ cổng trống khác (ví dụ `9100`, `4100`, `4500`):
   - Cập nhật tạm trong `firebase.json` (hoặc dùng bản sao `--config <custom-firebase.json>`):
     ```json
     "emulators": {
       "database": { "host": "127.0.0.1", "port": 9100 },
       "ui": { "enabled": true, "host": "127.0.0.1", "port": 4100 },
       "hub": { "host": "127.0.0.1", "port": 4500 },
       "singleProjectMode": true
     }
     ```
   - Truyền tường minh `--emulator-url http://127.0.0.1:9100` khi chạy script:
     ```powershell
     node scripts/firebase/import-seed-emulator.mjs --emulator-url http://127.0.0.1:9100
     node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:9100
     $env:FOODAPP_TEST_EMULATOR_URL = "http://127.0.0.1:9100"; node --test scripts/firebase/tests/*.test.mjs
     ```

### 6.2. Lỗi `java: command not found` hoặc sai phiên bản Java

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
java -version
```

### 6.3. Lỗi tải lần đầu file `.jar` của Database Emulator

Lần chạy đầu tiên cần kết nối Internet để Firebase CLI tải `firebase-database-emulator-v*.jar` vào `%USERPROFILE%\.cache\firebase\emulators\`. Các lần sau hoạt động hoàn toàn offline.

---

## 7. Cấu hình và chạy ứng dụng Android với Firebase Emulator (đã triển khai ở Task 3.2)

*(Dựa trên Android Knowledge Base `kb://android/studio/run/emulator-networking-address`, `kb://android/develop/ui/views/layout/webapps/access-local-server` và cấu hình tách source set `debug` / `release` trong `:app`.)*

### 7.1. Cách tách cấu hình `debug` và `release`

| Thành phần | Biến thể `debug` | Biến thể `release` |
|---|---|---|
| `FirebaseModule` | `app/src/debug/java/com/example/foodapp/di/FirebaseModule.kt` | `app/src/release/java/com/example/foodapp/di/FirebaseModule.kt` |
| `BuildConfig.FIREBASE_DATABASE_URL` | `https://demo-uilovefoodapp-default-rtdb.firebaseio.com` (namespace `demo-uilovefoodapp-default-rtdb`) | `https://foodapp-6ac14-default-rtdb.asia-southeast1.firebasedatabase.app` |
| `useEmulator(host, port)` | Gọi 1 lần trước mọi `getReference()` với `BuildConfig.FIREBASE_EMULATOR_HOST` / `FIREBASE_EMULATOR_PORT` (mặc định `10.0.2.2:9000`); cache instance cấu hình để tránh tạo kết nối mới thiếu `useEmulator` | **Không tồn tại** trong mã nguồn và bytecode DEX |
| Cleartext network config | `app/src/debug/res/xml/network_security_config.xml` (`base-config cleartextTrafficPermitted="false"`, chỉ mở cleartext cho `10.0.2.2`, `127.0.0.1`, `localhost`) gắn qua `app/src/debug/AndroidManifest.xml` | **Không có** `network_security_config.xml` và không bật cleartext |
| Fallback về production | **Không bao giờ fallback** — khi dừng Emulator, sau timeout kết nối ban đầu (`10s`), UI hiển thị lỗi tiếng Việt + nút `Thử lại` | Kết nối production khi triển khai thật *(cần đồng bộ schema production trước khi phát hành)* |

### 7.2. Chạy trên Android Emulator (AVD như `Pixel_7a`, `Pixel_8_Pro`) qua `10.0.2.2`

```powershell
# Terminal 1: Khởi động Firebase RTDB Emulator trên cổng 9000
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
firebase emulators:start --only database --project demo-uilovefoodapp

# Terminal 2: Seed dữ liệu tiếng Việt chuẩn vào namespace development
node scripts/firebase/import-seed-emulator.mjs --emulator-url http://127.0.0.1:9000

# Build & cài đặt bản debug mặc định (10.0.2.2:9000)
.\gradlew.bat :app:assembleDebug
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\debug\app-debug.apk

# Hoặc build với cổng Emulator tùy chỉnh (ví dụ 9100 nếu 9000 bị dịch vụ khác chiếm)
.\gradlew.bat :app:assembleDebug -PfirebaseEmulatorHost=10.0.2.2 -PfirebaseEmulatorPort=9100
```

### 7.3. Chạy trên thiết bị Android thật qua USB (`adb reverse`)

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb devices
& $adb reverse tcp:9000 tcp:9000
& $adb reverse --list

# Build bản debug trỏ về 127.0.0.1:9000 trên thiết bị thật
.\gradlew.bat :app:assembleDebug -PfirebaseEmulatorHost=127.0.0.1 -PfirebaseEmulatorPort=9000
& $adb install -r app\build\outputs\apk\debug\app-debug.apk
```

Khi kết thúc phiên kiểm thử trên máy thật, gỡ ánh xạ cổng bằng:

```powershell
& $adb reverse --remove tcp:9000
```

### 7.4. Cách xác minh bản `debug` không chạm production và bản `release` không chứa cấu hình debug

1. **Kiểm tra merged manifests:** `app/build/intermediates/merged_manifests/debug/processDebugManifest/AndroidManifest.xml` có `android:networkSecurityConfig="@xml/network_security_config"`; bản `release` không có thuộc tính này.
2. **Kiểm tra khi tắt Emulator:** Dừng Emulator, force-stop và mở lại app `debug` → chờ `> 10s`, app hiển thị `"Không thể tải danh mục món ăn"` / `"Không thể tải danh sách món ăn"` + `"Thử lại"`, kiểm tra `adb logcat -d | Select-String "foodapp-6ac14"` trả về **0 kết quả**.
3. **Kiểm tra DEX bản Release:** Giải nén `classes.dex` từ `app-release-unsigned.apk` và chạy `dexdump` xác nhận **0** chuỗi `demo-uilovefoodapp`, `10.0.2.2`, `FIREBASE_EMULATOR`, `network_security_config` và **0** lệnh gọi `useEmulator`.

---

## 8. Những giới hạn kỹ thuật còn tồn tại

1. **Giới hạn xác minh dịch vụ Emulator qua HTTP:** `verifyFirebaseEmulator` kiểm tra trạng thái `200`, `Content-Type: application/json`, header `x-firebase-project-id`/`x-firebase-uuid` và mảng JSON `[{ name }]` trên `/.inspect/databases.json`. Cơ chế này chặn hiệu quả mọi dịch vụ HTTP thông thường (HTML, text, JSON API khác, 404/500, redirect), nhưng một dịch vụ ác ý trên chính `localhost` cố tình giả mạo đúng bộ header và cấu trúc JSON trên vẫn có thể vượt qua bước nhận diện bề mặt.
2. **Phạm vi allowlist của Security Rules validator:** `validateRulesPolicy` được thiết kế chặt cho schema giai đoạn 1–3.1 (`Category`, `Foods`, `StoreSettings`, `PublicStats/BestSelling`, default-deny phần còn lại). Khi triển khai Auth, `Orders`, `Users`, `Addresses`, `Favorites` ở các task sau, bắt buộc cập nhật allowlist có kiểm soát kèm test phân quyền tương ứng — không nới lỏng thành quy tắc chung chung.
3. **Không tự động rollback khi lỗi sau `PATCH`:** Khi xảy ra `READBACK_CONNECTION_ERROR`, `READBACK_PARSE_ERROR` hoặc `UNCERTAIN_WRITE_ERROR`, script không tự động xóa/khôi phục ngược dữ liệu để tránh làm hỏng trạng thái ngoài ý muốn; người vận hành cần kiểm tra DB và chạy lại import idempotent.
4. **Unsigned JWT chỉ dùng cho kiểm thử cục bộ:** `makeEmulatorJwt` tạo JWT `alg: "none"` chỉ có hiệu lực với Firebase Emulator cục bộ để kiểm thử phân quyền không dùng `owner`; môi trường production sử dụng Firebase Auth ID token có chữ ký thật.
