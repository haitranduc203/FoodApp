# Task 3.1.2 — Firebase Emulator Safety & Regression Test Fixes Report

**Dự án:** `UILoveFoodApp` (`C:\BACKUP\IdeaProjects\UILoveFoodApp`)  
**Ngày hoàn thành:** 14/12/2026  
**Phạm vi:** Khắc phục trọn vẹn **5 vấn đề** từ independent code review của Task 3.1.1 (**3 P2**: `P2-01`, `P2-02`, `P2-03`; **2 P3**: `P3-01`, `P3-02`), bổ sung đầy đủ bộ automated regression tests và harness kiểm chứng độc lập trên Firebase RTDB Emulator cô lập, cập nhật tài liệu vận hành `docs/firebase-emulator-setup.md` và xác minh hồi quy Android. Không thay đổi schema, 9 danh mục, 64 món ăn, 73 ảnh seed, 10 ảnh legacy, mã nguồn Android hay Firebase production; chưa triển khai Task 3.2.

---

## 1. Executive Summary

- **Mục tiêu Task 3.1.2:** Đảm bảo an toàn tuyệt đối cho development namespace khi chạy test (`P2-01`, `P2-02`), bịt lỗ hổng bỏ lọt Security Rules ghi công khai dạng chuỗi/biểu thức/node con/wildcard (`P2-03`), xác minh chặt dịch vụ Firebase RTDB Emulator trước khi gửi bất kỳ request ghi nào (`P3-01`), và phân loại chính xác mã lỗi theo từng giai đoạn ghi/đọc ngược (`P3-02`).
- **Tổng số vấn đề cần xử lý:** `5` (`P2-01`, `P2-02`, `P2-03`, `P3-01`, `P3-02`).
- **Số vấn đề đã sửa:** `5/5`.
- **Trạng thái tổng thể:** **PASS** (`0 FAIL`, `0 BLOCKED`).
- **Tổng hợp số lượng test thực tế (không cộng trùng các scenario chia sẻ cùng test case):**

| Nhóm kiểm thử | Tổng số | PASS | FAIL | SKIPPED / NOT RUN | Ghi chú |
|---|---:|---:|---:|---:|---|
| Node Built-in Regression Suite (`node --test scripts/firebase/tests/*.test.mjs`) | **31** | **31** | 0 | 0 | Chạy 2 lần liên tiếp trên cùng Emulator đều `31/31 PASS` (`8.4s` / `8.3s`) |
| Seed Validator Self-Test (`validate-seed.mjs --self-test`, `NEG-01..NEG-23`) | **23** | **23** | 0 | 0 | `0` errors, `0` warnings; bảo toàn `9` danh mục, `64` món, `73+10` ảnh |
| Acceptance Suite (`verify-emulator-acceptance.mjs`, `SEED-01..SEED-18`) | **18** | **18** | 0 | 0 | Chạy cô lập trên `demo-uilovefoodapp-test-default-rtdb` |
| Independent Integration Harness (`verify-review-findings.mjs`, cổng `9199`) | **8** | **8** | 0 | 0 | Bao phủ đủ `REVIEW-01..REVIEW-05`, `DEV-01..DEV-04`, `NS-12 (LIVE)` qua HTTP recording proxy độc lập |
| Android JVM Unit Tests (`:app:testDebugUnitTest --rerun`) | **26** | **26** | 0 | 0 | Khớp baseline Task 3.1.1 (`26/26`) |
| Android Instrumented Tests (`:app:connectedDebugAndroidTest`) | 4 (baseline) | — | 0 | **NOT RUN** | Không có AVD/thiết bị đang chạy trong lượt này; `0` file dưới `app/` bị thay đổi kể từ lần chạy `4/4 PASS` ở Task 3.1.1 (Mục 8.5) |
| Android Build (`assembleDebug` & `assembleRelease`) + `lintDebug` | 3 tác vụ | **3** | 0 | 0 | `BUILD SUCCESSFUL in 14s`; `lintDebug` `0` errors, `35` warnings (khớp baseline) |

- **Đánh giá khả năng chuyển sang Task 3.2:** **SẴN SÀNG CHUYỂN SANG TASK 3.2** sau khi independent code review phê duyệt Task 3.1.2 (không còn vấn đề P0/P1/P2 nào tồn đọng).

---

## 2. Environment & Tools

| Thành phần | Phiên bản / Giá trị thực tế | Ghi chú xác minh |
|---|---|---|
| Operating System | Windows (Windows PowerShell 5.1) | Workspace `C:\BACKUP\IdeaProjects\UILoveFoodApp` |
| Node.js / npm | `v24.22.2` / `11.19.1` | Dùng `node:test`, `fetch`, `http`, `AbortSignal.timeout` nội bộ, không thêm `node_modules` |
| Java / JDK (`JAVA_HOME`) | JetBrains OpenJDK `25.0.3` (`C:\Program Files\Android\Android Studio\jbr`) | Chạy cả Gradle `9.6.0` và Firebase Database Emulator |
| Firebase CLI (`firebase-tools`) | `15.39.0` | Khởi động Emulator offline với `--project demo-uilovefoodapp` |
| Firebase RTDB Emulator | `v4.11.2` (`ui-v1.15.0`) | Kiểm thử thật trên cả cấu hình chuẩn (`9000`) và cấu hình tạm cô lập (`9199`) |
| Android CLI (`android`) | `1.1.17123800` (launcher `1.0.16625370`) | Đã chạy đủ `info`, `skills list`, `skills find testing/firebase`, `sdk list`, `emulator list`, `analyze` |
| Android SDK / AVDs | `platforms/android-36`, `platforms/android-37.0`, `build-tools/36.0.0`, `platform-tools 37.0.1`; AVDs `Pixel_7a`, `Pixel_8_Pro` | Phân biệt rõ Android Emulator (AVD chạy APK) với Firebase RTDB Emulator (backend DB trên localhost) |
| Gradle / AGP / Kotlin | Gradle `9.6.0` / AGP `9.4.1` / Kotlin `2.2.10` | Giữ nguyên cấu hình đã duyệt |
| CodeGraph CLI (`codegraph`) | `1.6.7` (`@colbymchenry/codegraph`) | `65` files (`48` kotlin, `12` javascript, `3` properties, `1` java, `1` xml), `1,245` nodes, `2,341` edges, `0` cycles *(MCP `codegraph_explore` không có trong toolset → dùng CLI `codegraph explore -p "C:\BACKUP\IdeaProjects\UILoveFoodApp"` theo `AGENTS.md`)* |

### Android Skills đã đọc và áp dụng

| Tên Skill | Đường dẫn `SKILL.md` | Nội dung hướng dẫn đã áp dụng | Công việc thực tế & Kết quả |
|---|---|---|---|
| `android-cli` | `C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md` | Sử dụng `android info`, `android skills list/find`, `android sdk list`, `android emulator list` và `android analyze --analysis=basic,optimization` để kiểm tra môi trường Android và phân tích APK Debug/Release sau build. | Chạy toàn bộ 6 lệnh kiểm tra môi trường + phân tích 2 APK (`EXIT=0`), xác nhận không có regression đóng gói hay cấu hình optimization. |
| `testing-setup` | `C:\Users\hai.tran3\.gemini\config\skills\testing-setup\SKILL.md` | Áp dụng nguyên tắc phân tách tầng kiểm thử rõ ràng, dùng test double/harness cô lập cho tình huống lỗi hạ tầng (mất kết nối, server giả, timeout) song song với kiểm thử thực tế, duy trì bộ unit test Android không regression. | Thiết kế bộ regression test cô lập theo từng namespace + HTTP recording proxy + duy trì `26/26` JVM unit tests PASS và `0` lint error. |

- **Ghi nhận skill không khả dụng:** `android skills find firebase` trả về `No skills found matching 'firebase'` (không có Android Skill chuyên biệt cho Firebase Emulator hoặc Node.js testing) → đối chiếu trực tiếp hành vi thực tế của Firebase RTDB Emulator `v4.11.2` và tài liệu Firebase Realtime Database REST API / Security Rules.

### Port và Namespace thực tế sử dụng theo từng nhóm kiểm thử

| Nhóm kiểm thử | Host & Port | Namespace sử dụng |
|---|---|---|
| Acceptance Suite (`verify-emulator-acceptance.mjs`) | `127.0.0.1:9000` (Hub `4400`, UI `4000`) | `demo-uilovefoodapp-test-default-rtdb` |
| `tests/import-safety.test.mjs` | `127.0.0.1:9000` (và proxy → `9199` trong harness) | Ghi chỉ trên `demo-uilovefoodapp-test-default-rtdb`, `demo-uilovefoodapp-test-dev05-rtdb`; **chỉ đọc (GET)** trên `demo-uilovefoodapp-default-rtdb` |
| `tests/atomic-import.test.mjs` | `127.0.0.1:9000` (và proxy → `9199`) | `demo-uilovefoodapp-test-atomic-rtdb` |
| `tests/security-rules.test.mjs` | `127.0.0.1:9000` (và proxy → `9199`) | `demo-uilovefoodapp-test-rules-rtdb` |
| `tests/emulator-verification.test.mjs` | `127.0.0.1:9000` + ephemeral `127.0.0.1:0` local HTTP servers | `demo-uilovefoodapp-test-emuverify-rtdb` |
| `tests/error-classification.test.mjs` | `127.0.0.1:9000` (và proxy → `9199`) | `demo-uilovefoodapp-test-errors-rtdb` |
| Independent Verification Harness (`verify-review-findings.mjs`) | Emulator tạm cô lập `127.0.0.1:9199` (Hub `4599`, Logging `4699`, UI tắt) + recording proxy `127.0.0.1:<ephemeral>` | `demo-uilovefoodapp-default-rtdb` (chỉ trong Emulator tạm `9199`), `demo-uilovefoodapp-test-review03-rtdb`, `...-vulnproof-rtdb`, `...-review04-rtdb`, `...-review05-rtdb` |

---

## 3. Danh sách file thay đổi

### 3.1. Thay đổi do Task 3.1.2 (12 file: 5 tạo mới + 7 chỉnh sửa trong `scripts/firebase/` và `docs/`)

| File | Added/Modified | Nội dung thay đổi | Lý do | Vấn đề liên quan |
|---|---|---|---|---|
| `scripts/firebase/emulator-safety.mjs` | **Added** *(untracked, 511 dòng)* | Module dùng chung chứa hằng số, `ImportError`, `assertSafeEmulatorTarget`, `assertSafeTestNamespace`, `assertSafeTestEmulatorTarget`, `safeEmulatorFetch` (timeout + chặn `3xx` kèm trạng thái giai đoạn), `validateRulesPolicy` / `loadAndValidateRulesFile` (allowlist đệ quy không dùng `eval`), `verifyFirebaseEmulator`. | Giảm trùng lặp code giữa importer, acceptance và tests; tập trung toàn bộ guard an toàn. | `P2-02`, `P2-03`, `P3-01`, `P3-02` |
| `scripts/firebase/import-seed-emulator.mjs` | **Modified** *(untracked từ 3.1, 550 dòng)* | Tích hợp `emulator-safety.mjs`; xác minh Emulator trước khi ghi; tách đầy đủ mã lỗi theo giai đoạn (`RULES_CONNECTION_ERROR`, `READBACK_CONNECTION_ERROR`, `READBACK_PARSE_ERROR`, `READBACK_MISMATCH_ERROR`, `EMULATOR_VERIFICATION_ERROR`, `REDIRECT_BLOCKED_ERROR` kèm `stage`/`seedWriteState`/`rulesState`); in rõ trạng thái ra CLI. | Chặn server giả, chặn Rules không an toàn, báo chính xác trạng thái DB khi lỗi sau PATCH. | `P2-03`, `P3-01`, `P3-02` |
| `scripts/firebase/verify-emulator-acceptance.mjs` | **Modified** *(untracked từ 3.1, 526 dòng)* | Áp dụng `assertSafeTestEmulatorTarget` tại cả `parseArgs()` (CLI) lẫn `runSuite()`; từ chối cờ lạ/thiếu giá trị (`CLI_ARGUMENT_ERROR`); chuyển toàn bộ request trong `runSuite()` qua `safeEmulatorFetch`. | Ngăn tuyệt đối chạy acceptance test trên development namespace qua CLI hoặc JS API. | `P2-02` |
| `scripts/firebase/tests/test-helpers.mjs` | **Modified** *(untracked từ 3.1.1, 233 dòng)* | Hỗ trợ `FOODAPP_TEST_EMULATOR_URL`; áp dụng centralized write guard `assertSafeTestNamespace` cho mọi non-GET trong `adminRequest`; bổ sung `readDevelopmentNamespaceSnapshotReadOnly`, `readNamespaceRulesReadOnly`, `withLocalHttpServer`. | Đảm bảo không có helper kiểm thử nào có thể vô tình ghi vào development namespace. | `P2-01`, `P2-02`, `P3-01` |
| `scripts/firebase/tests/import-safety.test.mjs` | **Modified** *(untracked từ 3.1.1, 318 dòng)* | Xóa bỏ hoàn toàn thao tác `PUT`/`DELETE` vào `DEFAULT_NAMESPACE`; thay bằng snapshot read-only + spy kiểm chứng `0` request ghi lên dev; bổ sung đầy đủ `DEV-01..DEV-06`, `NS-01..NS-12`. | Khắc phục false positive xóa `Task311IsolationProbe` và xác minh chặt namespace guard. | `P2-01`, `P2-02` |
| `scripts/firebase/tests/security-rules.test.mjs` | **Modified** *(untracked từ 3.1.1, 361 dòng)* | Giữ nguyên `RULE-01..RULE-10` (cập nhật `RULE-03` dùng `.validate` lỗi để kiểm chứng Emulator HTTP 400 thật); bổ sung `RULE-11..RULE-23` và ma trận phân quyền đầy đủ 3 vai trò × 7 node trên Emulator thật. | Xác minh chặn mọi biến thể `.write` công khai & giữ nguyên Rules/data của namespace đích. | `P2-03` |
| `scripts/firebase/tests/atomic-import.test.mjs` | **Modified** *(untracked từ 3.1.1, 200 dòng)* | Đồng bộ dùng `TEST_EMULATOR_URL` từ `test-helpers.mjs` để chạy được cả trên cổng `9000` lẫn proxy/Emulator cô lập `9199` (giữ nguyên toàn bộ `ATOMIC-01..04`, `ATOMIC-NULLABLE`). | Tương thích harness cô lập và không giảm mức nghiêm ngặt assertion. | `P2-01`, `P2-02` |
| `scripts/firebase/tests/emulator-verification.test.mjs` | **Added** *(untracked, 202 dòng)* | Bộ regression test `EMU-01..EMU-11` dùng kết hợp Firebase Emulator thật và các local HTTP server thật (`text/html`, `text/plain`, JSON sai schema, JSON vỡ, `404`/`500`, `301`/`302`/`307`/`308`, connection refused, timeout). | Xác minh `0` write request đối với mọi dịch vụ không phải Firebase RTDB Emulator. | `P3-01` |
| `scripts/firebase/tests/error-classification.test.mjs` | **Added** *(untracked, 293 dòng)* | Bộ regression test `ERR-01..ERR-12` trên Firebase Emulator thật kèm fault injection và independent `GET` xác minh trạng thái commit thực tế sau `PATCH`. | Xác minh phân loại lỗi chính xác ở từng giai đoạn. | `P3-02` |
| `scripts/firebase/verify-review-findings.mjs` | **Added** *(untracked, 466 dòng)* | Independent verification harness tự khởi động Emulator tạm cô lập (cổng `9199`) sau một HTTP recording & fault-injecting proxy độc lập để kiểm chứng `REVIEW-01..REVIEW-05`, `DEV-01..DEV-04`, `NS-12 (LIVE)`. | Cung cấp bằng chứng độc lập về HTTP traffic và trạng thái DB bên ngoài implementation. | `P2-01..P3-02` |
| `docs/firebase-emulator-setup.md` | **Modified** *(untracked từ 3.1, 291 dòng)* | Cập nhật đầy đủ 16 nội dung yêu cầu: chính sách namespace, bảo toàn dev data, cơ chế verify Emulator, chính sách Rules allowlist, đầy đủ 14 mã lỗi kèm `seedWriteState`/`rulesState`, xử lý read-back fail / uncertain PATCH, và mục giới hạn kỹ thuật trung thực. | Đồng bộ tài liệu vận hành với implementation mới. | `P2-01..P3-02` |
| `docs/task-03-1-2-emulator-safety-fixes-report.md` | **Added** *(untracked, báo cáo này)* | Báo cáo kỹ thuật đầy đủ phục vụ independent code review. | Yêu cầu Mục 10. | Tất cả |

### 3.2. Thay đổi đã tồn tại trước Task 3.1.2 (bảo toàn nguyên vẹn 100%)

- **32 file tracked** (`10 M`, `22 D`, `63+ / 1654-`) từ Task 1, Task 2, Task 2.1 và `.gitignore` của Task 3.1: **0 dòng thay đổi mới**.
- **0 thay đổi** trên `app/` (Kotlin, Compose, Hilt, Gradle, `google-services.json`, 73 ảnh seed, 10 ảnh legacy), `docs/seed/firebase-seed.json`, `database.rules.json`, `firebase.json`, `scripts/firebase/validate-seed.mjs`, `scripts/firebase/tests/validation.test.mjs`, `docs/firebase-data-schema.md`, hay các báo cáo task trước (`task-03-1-firebase-seed-report.md`, `task-03-1-1-review-fixes-report.md`).

---

## 4. Chi tiết từng vấn đề

### 4.1. P2-01 — Regression test có thể ghi đè và xóa dữ liệu development

- **Hiện trạng trước khi sửa:** `scripts/firebase/tests/import-safety.test.mjs` (dòng 25–90 bản 3.1.1) ghi `PUT /Task311IsolationProbe` trực tiếp vào `DEFAULT_NAMESPACE` (`demo-uilovefoodapp-default-rtdb`) rồi gọi `DELETE /Task311IsolationProbe` trong `finally`. Nếu development namespace đã có sẵn `Task311IsolationProbe`, test ghi đè rồi xóa mất dữ liệu thật.
- **Root cause:** Kiểm tra cô lập bằng cách chủ động ghi/xóa một probe vào chính development namespace, đồng thời `adminRequest` trong `test-helpers.mjs` chỉ kiểm tra tiền tố `demo-` nên cho phép test ghi vào `demo-uilovefoodapp-default-rtdb`.
- **Cách tái hiện an toàn:** Trên Emulator tạm cô lập (cổng `9199`), ghi sẵn `{ "Task311IsolationProbe": { "existing": "must survive" } }` vào `demo-uilovefoodapp-default-rtdb` → chạy bản test cũ sẽ xóa mất key này; chạy bản mới sau sửa key được bảo toàn 100%.
- **File & function liên quan:** `scripts/firebase/tests/test-helpers.mjs` (`adminRequest`, `readDevelopmentNamespaceSnapshotReadOnly`, `readNamespaceRulesReadOnly`), `scripts/firebase/tests/import-safety.test.mjs`, `scripts/firebase/emulator-safety.mjs` (`assertSafeTestNamespace`), `scripts/firebase/verify-review-findings.mjs`.
- **Giải pháp đã triển khai:**
  1. Xóa toàn bộ `PUT`/`DELETE` vào `DEFAULT_NAMESPACE` khỏi `import-safety.test.mjs` (không dùng kiểu ghi rồi restore).
  2. Áp dụng centralized write guard `assertSafeTestNamespace(namespace)` trong `adminRequest` cho mọi phương thức khác `GET`.
  3. Dùng `readDevelopmentNamespaceSnapshotReadOnly()` (chỉ `GET`, tính SHA-256 + deep equality trong bộ nhớ, không in nội dung nhạy cảm) kết hợp `spyFetch` xác minh `0` request nhắm vào `DEFAULT_NAMESPACE`.
  4. Dùng `verify-review-findings.mjs` trên Emulator tạm cô lập (cổng `9199`) có HTTP recording proxy độc lập để kiểm chứng `DEV-01`, `DEV-02` (`REVIEW-01`), `DEV-03`, `DEV-04`, `DEV-06`.
- **Code trước và sau:**
  ```javascript
  // TRƯỚC (scripts/firebase/tests/import-safety.test.mjs)
  const devSentinelKey = "Task311IsolationProbe";
  await adminRequest(devNamespace, `/${devSentinelKey}`, "PUT", devSentinelValue);
  // ...
  finally { await adminRequest(devNamespace, `/${devSentinelKey}`, "DELETE"); }

  // SAU (scripts/firebase/tests/test-helpers.mjs + import-safety.test.mjs)
  // 1) Guard tập trung trong adminRequest:
  if (normalizedMethod !== "GET") {
    assertSafeTestNamespace(namespace); // chặn DEFAULT_NAMESPACE -> TEST_NAMESPACE_GUARD_ERROR
  }
  // 2) Trong import-safety.test.mjs (chỉ đọc, 0 ghi, 0 cleanup):
  const devDataBefore = await readDevelopmentNamespaceSnapshotReadOnly();
  const devRulesBefore = await readNamespaceRulesReadOnly(DEFAULT_NAMESPACE);
  // ... chạy toàn bộ import #1, #2, --reset, acceptance trên testNamespace ...
  assert.equal(devRequests.length, 0);
  const devDataAfter = await readDevelopmentNamespaceSnapshotReadOnly();
  assert.equal(devDataAfter.sha256, devDataBefore.sha256);
  assert.equal(deepEqualNormalized(devDataBefore.data, devDataAfter.data).equal, true);
  assert.equal((await readNamespaceRulesReadOnly(DEFAULT_NAMESPACE)).raw, devRulesBefore.raw);
  ```
- **Regression tests bổ sung & kết quả thực tế:** `DEV-01..DEV-06` + `REVIEW-01` đều **PASS** (`0 PUT / 0 PATCH / 0 POST / 0 DELETE / 0 rulesWrites` lên development namespace).
- **Rủi ro còn lại:** Nếu một tác giả sau này tự gọi `fetch(...)` thô trực tiếp tới `DEFAULT_NAMESPACE` trong test mới mà bỏ qua `adminRequest` và `assertSafeTestNamespace`, guard tập trung sẽ không chặn được — cần duy trì quy ước dùng `adminRequest` và chạy `verify-review-findings.mjs` định kỳ.

### 4.2. P2-02 — Acceptance test cho phép chạy trên development namespace

- **Hiện trạng trước khi sửa:** `verify-emulator-acceptance.mjs` chỉ kiểm tra `assertSafeEmulatorTarget` (chấp nhận mọi `demo-*`, bao gồm `demo-uilovefoodapp-default-rtdb`), `parseArgs` bỏ qua cờ lạ/thiếu giá trị, và các lời gọi HTTP trong `SEED-11..14` dùng `fetch` thô thay vì `safeEmulatorFetch`.
- **Root cause:** Thiếu phân tách chính sách namespace giữa importer phục vụ phát triển (cho phép `demo-uilovefoodapp-default-rtdb`) với acceptance/test runner (chỉ được phép chạy trên namespace test cô lập).
- **Cách tái hiện an toàn:** Chạy `node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url http://127.0.0.1:<proxy> --namespace demo-uilovefoodapp-default-rtdb` trên Emulator cô lập (`REVIEW-02`).
- **File & function liên quan:** `scripts/firebase/emulator-safety.mjs` (`assertSafeTestNamespace`, `assertSafeTestEmulatorTarget`), `scripts/firebase/verify-emulator-acceptance.mjs` (`parseArgs`, `runSuite`), `scripts/firebase/tests/import-safety.test.mjs` (`NS-01..NS-12`).
- **Giải pháp đã triển khai:** Bổ sung `assertSafeTestNamespace` khớp chặt `^demo-uilovefoodapp-test-[a-z0-9]+(?:-[a-z0-9]+)*$`, từ chối rõ `DEFAULT_NAMESPACE`, mọi `demo-*` ngoài test, prefix giả mạo (`demo-uilovefoodapp-testing`, `demo-uilovefoodapp-test`, `demo-uilovefoodapp-test-`), production, rỗng/hoa/ký tự đặc biệt bằng mã `TEST_NAMESPACE_GUARD_ERROR` trước mọi I/O; áp dụng cho cả `parseArgs()` (CLI), `runSuite()` (JS API) và `adminRequest()`; siết chặt CLI từ chối cờ lạ/thiếu giá trị (`CLI_ARGUMENT_ERROR`, exit `2`); định tuyến toàn bộ request trong `runSuite()` qua `safeEmulatorFetch`; giữ nguyên khả năng import chủ động vào `DEFAULT_NAMESPACE` của `import-seed-emulator.mjs`.
- **Code trước và sau:**
  ```javascript
  // TRƯỚC (verify-emulator-acceptance.mjs)
  const target = assertSafeEmulatorTarget(emulatorUrl, namespace); // cho phép demo-uilovefoodapp-default-rtdb!
  const catRes = await fetch(`${target.origin}/Category.json?${nsQuery}`);

  // SAU (emulator-safety.mjs + verify-emulator-acceptance.mjs)
  const TEST_NAMESPACE_REGEX = /^demo-uilovefoodapp-test-[a-z0-9]+(?:-[a-z0-9]+)*$/;
  export function assertSafeTestEmulatorTarget(rawUrl, namespace) {
    assertSafeTestNamespace(namespace); // ném TEST_NAMESPACE_GUARD_ERROR trước mọi I/O
    return assertSafeEmulatorTarget(rawUrl, namespace);
  }
  const target = assertSafeTestEmulatorTarget(emulatorUrl, namespace);
  const catRes = await safeGet(`/Category.json?${nsQuery}`); // bọc safeEmulatorFetch chặn redirect & kiểm origin
  ```
- **Regression tests bổ sung & kết quả thực tế:** `NS-01..NS-12` + `REVIEW-02` đều **PASS** (`CLI exit=1`, `TEST_NAMESPACE_GUARD_ERROR`, `0` proxy requests; `NS-12 LIVE` trên Emulator tạm `9199` đạt `exit=0`).
- **Rủi ro còn lại:** Không có đường dẫn nào từ acceptance CLI hay `runSuite()` ghi được vào `demo-uilovefoodapp-default-rtdb`.

### 4.3. P2-03 — Security Rules validator bỏ lọt quyền ghi công khai

- **Hiện trạng trước khi sửa:** `loadAndValidateRulesFile` chỉ kiểm tra `nodeRule[".write"] === true` (Boolean), nên `".write": "true"` (chuỗi), `"(true)"`, `"1 == 1"`, `"auth == null || true"`, node con `Foods/food_001/.write` hoặc wildcard `$foodId/.write` đều lọt qua và khi nạp vào Emulator cho phép Guest ghi `HTTP 200`.
- **Root cause:** Kiểm tra kiểu blacklist hẹp trên đúng 1 giá trị boolean ở cấp top-level thay vì kiểm toán toàn cây theo chính sách phân quyền allowlist.
- **Cách tái hiện an toàn:** Tạo file Rules tạm đặt `".write": "true"` (`REVIEW-03`): chứng minh trên namespace bỏ đi `demo-uilovefoodapp-test-vulnproof-rtdb` rằng Emulator thật cho Guest `PUT Foods = 200`, sau đó chạy importer chính thức với file Rules đó vào namespace đã bảo vệ → importer từ chối với `RULES_ERROR` (`0` request tới Emulator, Rules và data đích giữ nguyên, Guest `PUT` vẫn `401`).
- **File & function liên quan:** `scripts/firebase/emulator-safety.mjs` (`validateRulesPolicy`, `loadAndValidateRulesFile`, `AUTHORIZED_ADMIN_WRITE_EXPRESSIONS`), `scripts/firebase/tests/security-rules.test.mjs` (`RULE-01..RULE-23`).
- **Giải pháp đã triển khai:** Xây dựng `validateRulesPolicy` thuần cấu trúc + allowlist (không dùng `eval()`, không tự viết parser biểu thức phức tạp):
  - Bắt buộc `rules[".read"] === false && rules[".write"] === false` và có đủ `Category`, `Foods`, `StoreSettings`.
  - Duyệt đệ quy toàn bộ cây `rules` kể cả node con và mọi `$wildcard`:
    - Chỉ `PUBLIC_READ_PATHS` (`Category`, `Foods`, `StoreSettings`, `PublicStats/BestSelling`) được phép đặt `.read: true`; mọi node khác mở `.read !== false` bị từ chối.
    - Chỉ `ADMIN_WRITE_ALLOWED_PATHS` được phép đặt `.write` là `false` hoặc đúng biểu thức chuẩn `auth != null && root.child('Roles').child(auth.uid).val() === 'ADMIN'`; mọi biểu thức khác (boolean `true`, `"true"`, `"( true )"`, `"1 == 1"`, `"|| true"`, v.v.) và mọi `.write !== false` ở node con / `$wildcard` đều bị từ chối.
    - Mọi node dưới `Roles` bắt buộc `.write === false` (ngăn tuyệt đối tự cấp `ADMIN`).
- **Code trước và sau:**
  ```javascript
  // TRƯỚC (import-seed-emulator.mjs bản 3.1.1)
  if (nodeRule[".write"] === true) {
    throw new ImportError("RULES_ERROR", ...); // bỏ lọt ".write": "true", "(true)", "1 == 1", child/wildcard!
  }

  // SAU (emulator-safety.mjs:249-350)
  function isAuthorizedAdminWriteRule(ruleValue) {
    if (ruleValue === false) return true;
    if (typeof ruleValue === "string") {
      return AUTHORIZED_ADMIN_WRITE_EXPRESSIONS.has(normalizeRuleExpression(ruleValue));
    }
    return false;
  }
  // auditNode(rules, []) duyệt đệ quy mọi nhánh & $wildcard: chặn mọi .write ngoài allowlist,
  // chặn mọi .write dưới Roles, và chặn mọi .read !== false ngoài PUBLIC_READ_PATHS.
  ```
- **Regression tests bổ sung & kết quả thực tế:** Toàn bộ `RULE-01..RULE-23` + `REVIEW-03` đều **PASS** (15 biến thể Rules không an toàn bị từ chối với `0` request mạng, Rules & data đích giữ nguyên 100%, ma trận 3 vai trò × 7 node trên Emulator thật khớp 100%).
- **Rủi ro còn lại:** Chính sách allowlist hiện khóa chặt theo schema giai đoạn 1–3.1; khi mở rộng thêm `Orders`/`Users`/`Favorites` ở các task sau cần cập nhật allowlist tương ứng kèm bộ test phân quyền (đã ghi rõ trong code và `docs/firebase-emulator-setup.md`).

### 4.4. P3-01 — Chưa xác minh đầy đủ dịch vụ Firebase Emulator

- **Hiện trạng trước khi sửa:** `checkEmulatorReachable` chỉ gọi `GET /.inspect/databases.json` và kiểm tra `if (!res.ok)`, nên bất kỳ HTTP server nào trên `localhost` trả HTML `200 OK` đều vượt qua và nhận tiếp `PUT /.settings/rules.json` và `PATCH /.json`.
- **Root cause:** Coi HTTP `200` là bằng chứng đủ để khẳng định dịch vụ đích là Firebase RTDB Emulator.
- **Cách tái hiện an toàn:** Khởi tạo một `http.createServer` cục bộ trả `HTTP 200` + `text/html` (`REVIEW-04` / `EMU-03`) và gọi `importSeedToEmulator` tới cổng đó.
- **File & function liên quan:** `scripts/firebase/emulator-safety.mjs` (`verifyFirebaseEmulator`), `scripts/firebase/import-seed-emulator.mjs` (`checkEmulatorReachable` alias, `importSeedToEmulator`), `scripts/firebase/tests/emulator-verification.test.mjs` (`EMU-01..EMU-11`).
- **Giải pháp đã triển khai:** Khảo sát thực tế endpoint của Firebase RTDB Emulator `v4.11.2`: `GET /.inspect/databases.json` không tạo side-effect khởi tạo namespace (khác với `GET /.settings/rules.json?ns=...`) và luôn trả `HTTP 200`, `Content-Type: application/json; charset=utf-8`, header `x-firebase-project-id` + `x-firebase-uuid`, cùng mảng JSON `[{ "name": "..." }]`. `verifyFirebaseEmulator` kiểm tra đầy đủ cả 4 dấu hiệu trên cộng timeout `AbortSignal.timeout` và chặn redirect `3xx`, ném `EMULATOR_VERIFICATION_ERROR` / `REDIRECT_BLOCKED_ERROR` / `CONNECTION_ERROR` trước mọi thao tác ghi.
- **Code trước và sau:**
  ```javascript
  // TRƯỚC (import-seed-emulator.mjs bản 3.1.1)
  if (!res.ok) {
    throw new ImportError("CONNECTION_ERROR", ...); // HTTP 200 text/html lọt qua!
  }

  // SAU (emulator-safety.mjs:400-511)
  if (res.status !== 200) throw new ImportError("EMULATOR_VERIFICATION_ERROR", ...);
  if (!/^application\/json(?:\s*;|$)/i.test(contentType.trim())) throw new ImportError("EMULATOR_VERIFICATION_ERROR", ...);
  if (!firebaseProjectHeader && !firebaseUuidHeader) throw new ImportError("EMULATOR_VERIFICATION_ERROR", ...);
  // JSON.parse + xác minh Array các object { name: "<non-empty string>" } -> hỗ trợ cả Emulator mới khởi tạo lẫn đã có DB
  ```
- **Regression tests bổ sung & kết quả thực tế:** `EMU-01..EMU-11` + `REVIEW-04` đều **PASS** (`0` write requests trên toàn bộ server giả HTML, plain text, JSON sai schema, JSON vỡ, `404`/`500`, `301`/`302`/`307`/`308`, connection refused và timeout).
- **Rủi ro còn lại:** Một server ác ý trên cùng `localhost` cố tình giả mạo header `x-firebase-project-id` + `application/json` + mảng `[{ "name": "..." }]` vẫn có thể vượt qua kiểm tra bề mặt (đã ghi rõ tại Mục 13 và `docs/firebase-emulator-setup.md`).

### 4.5. P3-02 — Phân loại sai trạng thái database khi mất kết nối sau PATCH

- **Hiện trạng trước khi sửa:** `readThreeNodes()` ném `CONNECTION_ERROR` khi `GET` đọc ngược thất bại sau khi `PATCH` đã thành công, gây mâu thuẫn trực tiếp với tài liệu khẳng định `CONNECTION_ERROR` là chưa ghi dữ liệu; đồng thời gọi `await getRes.json()` không bắt `SyntaxError` nên có thể để lộ lỗi thô khi body không phải JSON.
- **Root cause:** Dùng chung một mã `CONNECTION_ERROR` cho cả kết nối trước ghi lẫn đọc ngược sau ghi, không gắn ngữ cảnh `stage`/`seedWriteState`/`rulesState` vào `ImportError` và `safeEmulatorFetch`.
- **Cách tái hiện an toàn:** `REVIEW-05` (proxy cho `PATCH /.json` trả `200` trên Emulator thật rồi ngắt kết nối TCP ngay ở `GET /Category.json`) và `ERR-05..ERR-12`.
- **File & function liên quan:** `scripts/firebase/emulator-safety.mjs` (`safeEmulatorFetch`), `scripts/firebase/import-seed-emulator.mjs` (`readThreeNodes`, `importSeedToEmulator`, `main`), `scripts/firebase/tests/error-classification.test.mjs` (`ERR-01..ERR-12`), `docs/firebase-emulator-setup.md` (Mục 5).
- **Giải pháp đã triển khai:** Tách rõ toàn bộ 14 mã lỗi theo giai đoạn (`CONNECTION_ERROR` trước PATCH, `RULES_CONNECTION_ERROR` lúc nạp Rules, `WRITE_ERROR` khi PATCH bị từ chối, `UNCERTAIN_WRITE_ERROR` khi đứt lúc PATCH kèm thăm dò `observedState`, `READBACK_CONNECTION_ERROR` / `READBACK_PARSE_ERROR` / `READBACK_MISMATCH_ERROR` khi lỗi xảy ra sau PATCH thành công, và `REDIRECT_BLOCKED_ERROR` mang đủ `stage` & `seedWriteState`); bắt `JSON.parse` trong `readThreeNodes` không để thoát `SyntaxError`; cập nhật CLI stderr và bảng mã lỗi trong `docs/firebase-emulator-setup.md`.
- **Code trước và sau:**
  ```javascript
  // TRƯỚC (import-seed-emulator.mjs bản 3.1.1)
  catch (err) {
    throw new ImportError("CONNECTION_ERROR", ...); // mâu thuẫn vì PATCH đã thành công!
  }
  readBack[nodeName] = await getRes.json(); // có thể ném SyntaxError thô!

  // SAU (import-seed-emulator.mjs:109-189)
  // catch lỗi mạng -> READBACK_CONNECTION_ERROR (stage="readback", seedWriteState="committed_patch_succeeded", failedNode)
  // JSON.parse(rawBody) lỗi -> READBACK_PARSE_ERROR (stage="readback", seedWriteState="committed_patch_succeeded", failedNode)
  // HTTP 3xx ở readback -> REDIRECT_BLOCKED_ERROR (stage="readback", seedWriteState="committed_patch_succeeded")
  ```
- **Regression tests bổ sung & kết quả thực tế:** `ERR-01..ERR-12` + `REVIEW-05` đều **PASS**; ở `ERR-05..08`, `ERR-11` và `REVIEW-05`, independent `GET` tới Emulator thật xác nhận `Foods.food_001.priceVnd === 89000` (PATCH thực sự đã commit).
- **Rủi ro còn lại:** Script cố ý không tự rollback khi xảy ra lỗi sau PATCH — người vận hành cần kiểm tra DB hoặc chạy lại import idempotent theo hướng dẫn Mục 5.1 của `docs/firebase-emulator-setup.md`.

---

## 5. CodeGraph Impact Analysis

Đã đồng bộ và truy vấn CodeGraph với đường dẫn tuyệt đối `"C:\BACKUP\IdeaProjects\UILoveFoodApp"` (`65` files, `1,245` nodes, `2,341` edges, `[OK] No circular imports found`).

- **Symbols liên quan & Callers xác minh qua `codegraph explore`:**
  - `assertSafeTestNamespace` (`scripts/firebase/emulator-safety.mjs:137`) — `8` callers tại `verify-emulator-acceptance.mjs`, `emulator-safety.mjs`, `import-seed-emulator.mjs`, `tests/import-safety.test.mjs`, `tests/test-helpers.mjs`.
  - `validateRulesPolicy` (`scripts/firebase/emulator-safety.mjs:249`) — `3` callers tại `emulator-safety.mjs`, `import-seed-emulator.mjs`, `tests/security-rules.test.mjs`.
  - `verifyFirebaseEmulator` (`scripts/firebase/emulator-safety.mjs:400`) — `6` callers tại `import-seed-emulator.mjs`, `tests/emulator-verification.test.mjs`, `tests/test-helpers.mjs`.
  - `importSeedToEmulator` (`scripts/firebase/import-seed-emulator.mjs:214`) — gọi bởi CLI `main`, `verify-emulator-acceptance.mjs`, `tests/atomic-import.test.mjs`, `tests/import-safety.test.mjs`, `tests/security-rules.test.mjs`, `tests/emulator-verification.test.mjs`, `tests/error-classification.test.mjs`.
  - `runSuite` & `parseArgs` (`scripts/firebase/verify-emulator-acceptance.mjs:128, 50`) — gọi bởi CLI `verify-emulator-acceptance.mjs`, `tests/import-safety.test.mjs`.
  - `adminRequest` (`scripts/firebase/tests/test-helpers.mjs:86`) — gọi bởi `tests/atomic-import.test.mjs`, `tests/import-safety.test.mjs`, `tests/security-rules.test.mjs`, `tests/error-classification.test.mjs`, `tests/test-helpers.mjs`.
- **Entry points đã kiểm tra:** (1) CLI `import-seed-emulator.mjs`; (2) JS API `importSeedToEmulator()`; (3) CLI `verify-emulator-acceptance.mjs`; (4) JS API `runSuite()` & `parseArgs()`; (5) CLI `validate-seed.mjs`; (6) Test helpers `adminRequest()` / `readNonSeedSnapshot()`; (7) Harness độc lập `verify-review-findings.mjs`.
- **Lý do thay đổi không ảnh hưởng tới Android application:** Toàn bộ 12 file JavaScript trong `scripts/firebase/` chỉ chạy trên Node.js tại máy phát triển; CodeGraph xác nhận **0 cạnh phụ thuộc (0 edges)** giữa `scripts/firebase/` và `app/src/` (48 file Kotlin + 1 file Java + 1 file XML). Module `:app`, APK assets và Gradle build hoàn toàn không bị thay đổi.

---

## 6. Development Namespace Protection

Kết quả đo đạc độc lập qua **HTTP recording proxy** trên Firebase Emulator tạm cô lập (cổng `9199`, `verify-review-findings.mjs`):

| Kịch bản | Trạng thái Dev DB trước | Thao tác chạy qua Proxy | Snapshot sau (Deep Equal) | `GET` | `PUT` | `PATCH` | `POST` | `DELETE` | Rules Write | Kết quả |
|---|---|---|---|---:|---:|---:|---:|---:|---:|---|
| `DEV-01` | Rỗng (`null`) | Toàn bộ `node --test` (31 tests) | Rỗng (`null`) — **Equal** | `8` | **`0`** | **`0`** | **`0`** | **`0`** | **`0`** | **PASS** |
| `REVIEW-01` / `DEV-02` | `{ Task311IsolationProbe: { existing: "must survive" } }` | `verify-emulator-acceptance.mjs` + toàn bộ `node --test` (31 tests) | Khớp 100% + Rules giữ nguyên — **Equal** | `8` | **`0`** | **`0`** | **`0`** | **`0`** | **`0`** | **PASS** |
| `DEV-03` & `DEV-04` | 6 node giả lập (`Task311IsolationProbe`, `Users`, `Roles`, `Orders`, `Category` tùy chỉnh, `CustomConfig`) | Chạy toàn bộ `node --test` **2 lần liên tiếp** | Khớp 100% — **Equal** | `16` | **`0`** | **`0`** | **`0`** | **`0`** | **`0`** | **PASS** |
| `DEV-05` | Snapshot read-only hiện có (SHA-256) | Throw exception giữa chừng sau partial test work (không có `finally` cleanup dev) | SHA-256 & Deep Equal 100% + Rules giữ nguyên | Read-only | **`0`** | **`0`** | **`0`** | **`0`** | **`0`** | **PASS** |
| `DEV-06` | `adminRequest(DEFAULT_NAMESPACE, ..., PUT/PATCH/POST/DELETE)` | Bị chặn ngay bởi `TEST_NAMESPACE_GUARD_ERROR` | `0` lời gọi `fetch` | `0` | **`0`** | **`0`** | **`0`** | **`0`** | **`0`** | **PASS** |

*(Lưu ý bảo mật: chỉ sử dụng fixture giả lập trên Emulator tạm thời hoặc SHA-256 digest; không ghi nội dung dữ liệu riêng tư thật vào log hay báo cáo.)*

---

## 7. Security Rules Verification

### 7.1. Ma trận phân quyền thực tế trên Firebase Emulator (`RULE-04..10`, `RULE-18..21`, `RULE-23`)

Tất cả các assertion phân quyền sử dụng client đúng vai trò (Guest không token, Customer `?auth=<customerJwt>`, Admin `?auth=<adminJwt>` đối chiếu `Roles/admin_test_01 === 'ADMIN'`) — **không dùng `Bearer owner`**.

| Operation | Guest | Customer | Admin | Expected (G / C / A) | Actual (HTTP) | Result |
|---|---|---|---|---|---|---|
| `GET /Category` | Allow (`200`) | Allow (`200`) | Allow (`200`) | `200 / 200 / 200` | `200 / 200 / 200` | **PASS** |
| `PUT /Category/cat_001/name` | Deny (`401`) | Deny (`401`) | Allow (`200`) | `401 / 401 / 200` | `401 / 401 / 200` | **PASS** |
| `GET /Foods` | Allow (`200`) | Allow (`200`) | Allow (`200`) | `200 / 200 / 200` | `200 / 200 / 200` | **PASS** |
| `PUT /Foods/food_001/priceVnd` | Deny (`401`) | Deny (`401`) | Allow (`200`) | `401 / 401 / 200` | `401 / 401 / 200` | **PASS** |
| `GET /StoreSettings` | Allow (`200`) | Allow (`200`) | Allow (`200`) | `200 / 200 / 200` | `200 / 200 / 200` | **PASS** |
| `PUT /StoreSettings/minimumOrderVnd` | Deny (`401`) | Deny (`401`) | Allow (`200`) | `401 / 401 / 200` | `401 / 401 / 200` | **PASS** |
| `GET /PublicStats/BestSelling` | Allow (`200`) | Allow (`200`) | Allow (`200`) | `200 / 200 / 200` | `200 / 200 / 200` | **PASS** |
| `PUT /PublicStats/BestSelling/food_001/soldCount` | Deny (`401`) | Deny (`401`) | Allow (`200`) | `401 / 401 / 200` | `401 / 401 / 200` | **PASS** |
| `GET /Roles` | Deny (`401`) | Deny (`401`) | Deny (`401`) | `401 / 401 / 401` | `401 / 401 / 401` | **PASS** |
| `PUT /Roles/*` (tự cấp `ADMIN`) | Deny (`401`) | Deny (`401`) | Deny (`401`) | `401 / 401 / 401` | `401 / 401 / 401` | **PASS** |
| `GET /Orders` | Deny (`401`) | Deny (`401`) | Deny (`401`) | `401 / 401 / 401` | `401 / 401 / 401` | **PASS** |
| `PUT /Orders/*` | Deny (`401`) | Deny (`401`) | Deny (`401`) | `401 / 401 / 401` | `401 / 401 / 401` | **PASS** |
| `GET /` (Root database) | Deny (`401`) | Deny (`401`) | Deny (`401`) | `401 / 401 / 401` | `401 / 401 / 401` | **PASS** |
| `PATCH /` (Root database) | Deny (`401`) | Deny (`401`) | Deny (`401`) | `401 / 401 / 401` | `401 / 401 / 401` | **PASS** |

### 7.2. Phân tách kiểm tra Validator vs Firebase Emulator thật cho Rules không an toàn

- **Kiểm tra tại Policy Validator (`validateRulesPolicy` — chặn với `0` request mạng trước khi chạm Emulator):**
  - `RULE-01` (thiếu file), `RULE-02` (JSON vỡ / root `.write: true`), `RULE-11` (`.write: true`), `RULE-12` (`.write: "true"`), `RULE-13` (`"  true  "`, `" ( true ) "`), `RULE-14` (`"1 == 1"`, `"auth == null || true"`, `"<admin> || true"`), `RULE-15` (child `Foods/food_001/.write: "true"`), `RULE-16` (wildcard `Foods/$foodId/.write: "true"`, `$other/.write: true`, `$other/.read: true`), `RULE-17` (`Roles/$uid/.write: "auth.uid === $uid"`, `Roles/.write: "auth != null"`), `RULE-23` (`Orders/.read: true`, `Roles/.read: true`).
- **Kiểm tra trực tiếp trên Firebase Emulator thật:**
  - `RULE-03`: File Rules hợp lệ về policy `.read`/`.write` nhưng chứa `".validate": "invalid_syntax((("` → Emulator thật trả `HTTP 400`, importer ném `RULES_ERROR` và **không** gửi `PATCH`.
  - `RULE-22`: Sau khi chạy toàn bộ 15 fixture Rules không an toàn vào namespace đã được bảo vệ, `GET /.settings/rules.json` và `GET /Foods/food_001/priceVnd` trên Emulator thật chứng minh cả Rules lẫn dữ liệu đích không hề thay đổi.
  - `REVIEW-03`: Đã chứng minh trực tiếp trên namespace bỏ đi `demo-uilovefoodapp-test-vulnproof-rtdb` rằng Emulator thật cho phép Guest `PUT` `HTTP 200` khi nạp `.write: "true"`, trong khi importer chính thức từ chối với `exit=1` (`RULES_ERROR`, `0` requests tới proxy) và Guest `PUT` trên target vẫn `401`.

---

## 8. Emulator Target Verification

| Scenario | Dịch vụ / Phản hồi đích | Kết quả & Mã lỗi | Số request `GET` | Số request ghi (`PUT`/`PATCH`/`POST`/`DELETE`) | Result |
|---|---|---|---:|---:|---|
| `EMU-01` | Firebase RTDB Emulator thật (mới khởi tạo) | Verified (`HTTP 200`, `application/json`, `x-firebase-*`, array) | `1` | `0` *(riêng probe)* | **PASS** |
| `EMU-02` & `EMU-11` | Firebase RTDB Emulator thật (đã có DB + import) | Verified + Import thành công (`writeRequestCount=1`) | `1` probe + `3` read-back | `1` Rules PUT + `1` atomic PATCH | **PASS** |
| `EMU-03` & `REVIEW-04` | Local HTTP server trả `200 text/html` | Từ chối: `EMULATOR_VERIFICATION_ERROR` | `1` | **`0`** | **PASS** |
| `EMU-04` | Local HTTP server trả `200 text/plain` | Từ chối: `EMULATOR_VERIFICATION_ERROR` | `1` | **`0`** | **PASS** |
| `EMU-05` | Local HTTP server trả `200 application/json` sai schema (4 biến thể: object, primitive array, invalid item, thiếu header `x-firebase-*`) | Từ chối: `EMULATOR_VERIFICATION_ERROR` | `1` / case | **`0`** | **PASS** |
| `EMU-06` | Local HTTP server trả `200 application/json` + header Firebase nhưng JSON vỡ | Từ chối: `EMULATOR_VERIFICATION_ERROR` (không lộ `SyntaxError`) | `1` | **`0`** | **PASS** |
| `EMU-07` | Local HTTP server trả `HTTP 404` và `HTTP 500` | Từ chối: `EMULATOR_VERIFICATION_ERROR` | `1` / case | **`0`** | **PASS** |
| `EMU-08` | Local HTTP server trả redirect `301`, `302`, `307`, `308` | Từ chối: `REDIRECT_BLOCKED_ERROR` | `1` / case | **`0`** | **PASS** |
| `EMU-09a` | Cổng đóng (`ECONNREFUSED`) | Từ chối: `CONNECTION_ERROR` | `0` *(refused)* | **`0`** | **PASS** |
| `EMU-09b` | Local HTTP server treo vượt `timeoutMs=250ms` | Từ chối: `CONNECTION_ERROR` | `1` *(aborted)* | **`0`** | **PASS** |

---

## 9. Error Handling Matrix

| Scenario | HTTP / Network Result | Error Code | Seed Write State | Rules State | Verified Actual DB State | Result |
|---|---|---|---|---|---|---|
| `ERR-01` | Mất kết nối ở Emulator probe (trước PATCH) | `CONNECTION_ERROR` | `not_attempted` | `not_attempted` | Chưa chạm DB | **PASS** |
| `ERR-02` | Emulator trả `HTTP 400` cho `.validate` lỗi | `RULES_ERROR` | `not_attempted` | `rejected` | Chưa gửi PATCH | **PASS** |
| `ERR-12` | Đứt kết nối khi `PUT /.settings/rules.json` | `RULES_CONNECTION_ERROR` | `not_attempted` | `uncertain` | Chưa gửi PATCH (tách biệt rõ khỏi ghi seed) | **PASS** |
| `ERR-03` | `PATCH /.json` bị từ chối `HTTP 400` | `WRITE_ERROR` | `rejected_not_committed` | `applied` | Không cập nhật nửa vời | **PASS** |
| `ERR-04` | Đứt kết nối ngay lúc `PATCH /.json` | `UNCERTAIN_WRITE_ERROR` | `uncertain` (`observedState=not_matching_seed`) | `applied` | Đã tự chạy post-failure probe | **PASS** |
| `ERR-05` & `REVIEW-05` | `PATCH /.json` = `200`, `GET /Category.json` đứt kết nối | `READBACK_CONNECTION_ERROR` | `committed_patch_succeeded` | `applied` | Independent `GET` xác nhận `Foods.food_001.priceVnd = 89000` (đã commit thật) | **PASS** |
| `ERR-06` | `PATCH /.json` = `200`, `GET /Foods.json` đứt kết nối | `READBACK_CONNECTION_ERROR` | `committed_patch_succeeded` | `applied` | Independent `GET` xác nhận `89000` | **PASS** |
| `ERR-07` | `PATCH /.json` = `200`, `GET /StoreSettings.json` đứt kết nối | `READBACK_CONNECTION_ERROR` | `committed_patch_succeeded` | `applied` | Independent `GET` xác nhận `89000` | **PASS** |
| `ERR-08` | `PATCH /.json` = `200`, read-back trả `<html>502</html>` | `READBACK_PARSE_ERROR` | `committed_patch_succeeded` | `applied` | Independent `GET` xác nhận `89000` (không lộ `SyntaxError`) | **PASS** |
| `ERR-09` | `PATCH /.json` = `200`, read-back trả `shippingFeeVnd=99999` | `READBACK_MISMATCH_ERROR` | `committed_mismatch` | `applied` | Báo rõ `mismatchPath = $.StoreSettings.shippingFeeVnd` | **PASS** |
| `ERR-11` | `PATCH /.json` = `200`, read-back gặp redirect `302` | `REDIRECT_BLOCKED_ERROR` | `committed_patch_succeeded` | `applied` | Thông báo rõ `PATCH already succeeded`; independent `GET` xác nhận `89000` | **PASS** |
| `ERR-10` | Toàn bộ pipeline thành công | *(none — exit `0`)* | `committed_verified` | `applied` | `9` Category, `64` Foods, `12` StoreSettings khớp 100% | **PASS** |

---

## 10. Automated Regression Test Results

### 10.1. Mapping đầy đủ các nhóm scenario sang file & tên test thực tế

| Nhóm Scenario | Test File | Tên Test thực tế | Expected | Actual | Trạng thái |
|---|---|---|---|---|---|
| `DEV-01`, `DEV-02` (`REVIEW-01`), `DEV-03`, `DEV-04`, `DEV-06` | `scripts/firebase/verify-review-findings.mjs` & `scripts/firebase/tests/import-safety.test.mjs` | `DEV-01`, `REVIEW-01 (DEV-02)`, `DEV-03 & DEV-04` + `P1-01 & P2-01 (DEV-01..DEV-04, DEV-06): ...` | 0 write/Rules requests tới dev; 100% deep-equal qua nhiều lần chạy | `PUT=0, PATCH=0, POST=0, DELETE=0, rulesWrites=0`; dev DB & Rules khớp 100% | **PASS** |
| `DEV-05`, `DEV-06` | `scripts/firebase/tests/import-safety.test.mjs` | `P2-01 (DEV-05 & DEV-06): Mid-test exception leaves development namespace untouched and test write helpers strictly refuse writing to development namespace` | Exception giữa chừng không đổi dev DB; `adminRequest` chặn ghi dev với `0` fetch | Đạt 100%, `writeFetchCalls=0`, SHA-256 & deep-equal giữ nguyên | **PASS** |
| `NS-01..NS-11` | `scripts/firebase/tests/import-safety.test.mjs` | `P2-02 (NS-01..NS-11): Acceptance namespace guard accepts only demo-uilovefoodapp-test-* and blocks development/production/malformed namespaces and bad CLI args with zero network calls` | Chỉ nhận `demo-uilovefoodapp-test-*`; chặn dev/prod/bad CLI với `0` network calls | Đạt đủ 11 scenario (`TEST_NAMESPACE_GUARD_ERROR`, `CLI_ARGUMENT_ERROR`, `networkCalls=0`) | **PASS** |
| `NS-12` | `scripts/firebase/tests/import-safety.test.mjs` & `scripts/firebase/verify-review-findings.mjs` | `P2-02 (NS-12): Standard importer still allows deliberate import to development namespace...` & `NS-12 (LIVE)` | Importer chuẩn vẫn nạp được vào `demo-uilovefoodapp-default-rtdb` trên Emulator cô lập | PASS cả in-memory lẫn live trên Emulator tạm cổng `9199` (`64` foods, `exit=0`) | **PASS** |
| `SEED-16`, Redirect, CLI (`import-seed-emulator`) | `scripts/firebase/tests/import-safety.test.mjs` | `SEED-16`, `Import safety: HTTP 3xx redirects...`, `Import safety: CLI parser rejects...` (3 tests) | Chặn URL prod (`0` fetch), chặn `302`, chặn `--skip-validation` | `3/3` PASS | **PASS** |
| `RULE-01..RULE-03` | `scripts/firebase/tests/security-rules.test.mjs` | `RULE-01`, `RULE-02`, `RULE-03` (3 tests) | Thiếu file / JSON lỗi / `.validate` lỗi bị Emulator trả `400` đều chặn trước PATCH | `3/3` PASS (`0` PATCH, dữ liệu cũ nguyên vẹn) | **PASS** |
| `RULE-11..RULE-17`, `RULE-22` | `scripts/firebase/tests/security-rules.test.mjs` | `P2-03 (RULE-11..RULE-17, RULE-22): Rules policy validator rejects...` | 15 fixture Rules không an toàn bị chặn với `0` request mạng; Rules & data đích giữ nguyên | PASS (`15/15` fixture rejected, `netCalls=0`, target Rules/data untouched) | **PASS** |
| `RULE-04..RULE-10`, `RULE-18..RULE-21`, `RULE-23` | `scripts/firebase/tests/security-rules.test.mjs` | `RULE-04..RULE-10 & RULE-18..RULE-21, RULE-23: Official database.rules.json enforces complete Guest, Customer, and Admin permission matrix across all 7 nodes on real Firebase Emulator` | Khớp toàn bộ ma trận 3 vai trò × 7 node trên Emulator thật | PASS 100% (`200`/`401` khớp đúng bảng Mục 7.1) | **PASS** |
| `EMU-01`, `EMU-02`, `EMU-11` | `scripts/firebase/tests/emulator-verification.test.mjs` | `EMU-01, EMU-02 & EMU-11: Real Firebase RTDB Emulator passes verification (initial & populated) and completes atomic import` | Xác minh thật trên Emulator mới & đã có DB + import thành công | PASS (`emulatorVerified=true`, `writeRequestCount=1`) | **PASS** |
| `EMU-03..EMU-10` | `scripts/firebase/tests/emulator-verification.test.mjs` | `EMU-03..EMU-10: Non-Emulator local HTTP servers...` | HTML 200, text 200, JSON sai, JSON vỡ, 404/500, 301/302/307/308, refused, timeout bị chặn với `0` write | PASS (`cumulativeWriteRequests=0`) | **PASS** |
| `ERR-01..ERR-12` | `scripts/firebase/tests/error-classification.test.mjs` | 5 test cases bao phủ đủ `ERR-01..ERR-12` | Phân loại chính xác mã lỗi & `seedWriteState`/`rulesState` + independent `GET` sau PATCH | `5/5` PASS | **PASS** |
| `ATOMIC-01..04`, `ATOMIC-NULLABLE` | `scripts/firebase/tests/atomic-import.test.mjs` | 5 test cases giữ nguyên từ Task 3.1.1 | `1` PATCH nguyên tử, `0` DELETE, HTTP 400 không cập nhật nửa vời, idempotent, nullable | `5/5` PASS | **PASS** |
| `NEG-01..NEG-23` + extended validation | `scripts/firebase/tests/validation.test.mjs` & `scripts/firebase/validate-seed.mjs --self-test` | 7 test cases trong `validation.test.mjs` + 23 self-tests | Seed chính thức `0` lỗi/`0` cảnh báo, `23/23` NEG, mở rộng >64 món, allowlist 10 ảnh cũ | `7/7` PASS (`23/23` NEG) | **PASS** |
| `SEED-01..SEED-18` | `scripts/firebase/verify-emulator-acceptance.mjs` | `runSuite()` (18 scenarios) | `18/18` PASS trên `demo-uilovefoodapp-test-default-rtdb` | `18/18` PASS, `0` FAIL | **PASS** |
| `REVIEW-01..REVIEW-05` | `scripts/firebase/verify-review-findings.mjs` | Harness độc lập trên Emulator tạm cô lập (cổng `9199`) | Tái hiện & xác minh độc lập 5 phát hiện reviewer | `8/8` scenarios PASS (`REVIEW-01..05` + `DEV-01`, `DEV-03/04`, `NS-12 LIVE`) | **PASS** |

*(Tổng số test thực tế trong `node --test scripts/firebase/tests/*.test.mjs`: `7 + 5 + 7 + 5 + 2 + 5 = 31` tests, không cộng trùng; chạy 2 lần liên tiếp đều đạt `31/31 PASS`.)*

---

## 11. Android Build Verification

| Hạng mục | Baseline Task 3.1.1 | Kết quả Task 3.1.2 | Chênh lệch / Ghi chú | Trạng thái |
|---|---|---|---|---|
| `:app:assembleDebug` | PASS (`25,497,596` B) | PASS (`25,497,596` B) | Không đổi (`0` file dưới `app/` bị sửa) | **PASS** |
| `:app:assembleRelease` | PASS (`12,335,007` B) | PASS (`12,335,007` B) | Không đổi | **PASS** |
| `:app:testDebugUnitTest --rerun` | `26/26 PASS` | **`26/26 PASS`** | Khớp baseline (`0` failures, `0` errors) | **PASS** |
| `:app:lintDebug --continue` | `0` errors, `35` warnings | **`0` errors, `35` warnings** | Không phát sinh lỗi hay cảnh báo mới | **PASS** |
| `android analyze --analysis=basic,optimization` (Debug) | AGP `9.4.1`, Dex `38.03 MB`, exit `0` | AGP `9.4.1`, Dex `38.03 MB`, exit `0` | Khớp baseline | **PASS** |
| `android analyze --analysis=basic,optimization` (Release) | AGP `9.4.1`, Dex `5.96 MB`, Obfuscation `64.62%`, exit `0` | AGP `9.4.1`, Dex `5.96 MB`, Obfuscation `64.62%`, exit `0` | Khớp baseline | **PASS** |
| `:app:connectedDebugAndroidTest` | `4/4 PASS` trên `Pixel_7a` | **NOT RUN** | `adb devices` không có AVD/thiết bị đang chạy; `0` file dưới `app/` thay đổi trong Task 3.1.2 (theo Mục 8.5) | **NOT RUN** |

---

## 12. Commands Executed

| STT | Command thực tế | Exit code | Kết quả | Ghi chú |
|---|---|---:|---|---|
| 1 | `codegraph status "C:\BACKUP\IdeaProjects\UILoveFoodApp"` & `codegraph explore -p "C:\BACKUP\IdeaProjects\UILoveFoodApp" ...` | `0` | `61` → `65` files sau sync; xác định đủ callers | Thực hiện trước khi sửa code theo `AGENTS.md` |
| 2 | `android info`, `android skills list`, `android skills find testing`, `android skills find firebase`, `android sdk list`, `android emulator list` | `0` | CLI `1.1.17123800`, SDK `android-36/37.0`, AVDs `Pixel_7a`/`Pixel_8_Pro` | Xác nhận `testing-setup` có sẵn, `firebase` không có |
| 3 | Probe trực tiếp `GET /.inspect/databases.json`, `GET /.settings/rules.json?ns=...`, `GET :4400/emulators` trên Emulator thật | `0` | Xác nhận `/.inspect/databases.json` không side-effect & có header `x-firebase-*`; `/.settings/rules.json` tự tạo namespace | Cơ sở kỹ thuật trực tiếp cho `P3-01` |
| 4 | `node scripts/firebase/validate-seed.mjs --self-test` | `0` | `0` errors, `0` warnings, `9` cat, `64` foods, `73+10` assets, `23/23` NEG PASS | Giữ nguyên 100% baseline seed |
| 5 | `node scripts/firebase/verify-review-findings.mjs` *(lần 1 — lỗi)* | `1` | Thiếu re-export `AUTHORIZED_ADMIN_WRITE_EXPRESSIONS` + `spawnSync` chặn event loop của recording proxy | Đã sửa re-export và chuyển sang async `spawn` |
| 6 | `node scripts/firebase/verify-review-findings.mjs` *(lần 2 — sau sửa)* | `0` | **`8/8 PASS`** (`DEV-01`, `REVIEW-01/DEV-02`, `DEV-03 & DEV-04`, `REVIEW-02..05`, `NS-12 LIVE`) | Proxy ghi nhận `0` writes lên dev namespace |
| 7 | `node scripts/firebase/verify-emulator-acceptance.mjs` (trên Emulator chuẩn cổng `9000`) | `0` | **`18/18 PASS`** (`SEED-01..SEED-18`) | Chạy trên `demo-uilovefoodapp-test-default-rtdb` |
| 8 | `node --test --test-reporter=spec scripts/firebase/tests/*.test.mjs` *(chạy 2 lần liên tiếp)* | `0` / `0` | **`31/31 PASS`** (Run 1: `8.4s`) & **`31/31 PASS`** (Run 2: `8.3s`) | `0` fail, `0` skipped, idempotent |
| 9 | Kiểm tra SHA-256 live production RTDB vs backup `foodapp-rtdb-backup-20261214-091357.json` | `0` | `LIVE_HTTP=200 MATCHES_BACKUP=true` (`9fdb17a6...864804`) | Firebase production & backup bảo toàn 100% |
| 10 | `.\gradlew.bat --stop; .\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue` | `0` | `BUILD SUCCESSFUL in 14s`, `26/26` unit tests PASS, `0` lint errors / `35` warnings | Không regression Android |
| 11 | `android analyze --analysis=basic,optimization` (Debug & Release APKs) | `0` / `0` | Xác nhận hợp lệ cả 2 APK | Khớp baseline Task 3.1.1 |
| 12 | `codegraph sync`, `codegraph cycles`, `git diff --check`, `git status --short -uall` | `0` | `0` circular imports, `git diff --check` exit `0`, `0` file tạm/credential trong repo | Working tree sạch sẽ, sẵn sàng review |

### Trích dẫn output quan trọng

```text
=== INDEPENDENT VERIFICATION HARNESS RESULTS (ISOLATED EMULATOR PORT 9199) ===
[PASS] DEV-01 => Empty dev DB stayed null; devRequests={"total":8,"GET":8,"PUT":0,"PATCH":0,"POST":0,"DELETE":0,"rulesWrites":0}
[PASS] REVIEW-01 (DEV-02) => Task311IsolationProbe survived untouched; devRequests={"total":8,"GET":8,"PUT":0,"PATCH":0,"POST":0,"DELETE":0,"rulesWrites":0}
[PASS] DEV-03 & DEV-04 => All 6 dev root nodes survived 2 consecutive full runs; devRequests={"total":16,"GET":16,"PUT":0,"PATCH":0,"POST":0,"DELETE":0,"rulesWrites":0}
[PASS] REVIEW-02 => CLI exit=1 (TEST_NAMESPACE_GUARD_ERROR), proxyRequests=0, dev data 100% intact
[PASS] REVIEW-03 => Confirmed Emulator honors string ".write":"true" (guest PUT=200 on proof ns), while importer rejected exit=1 (RULES_ERROR) with 0 requests and target guest PUT stayed 401
[PASS] REVIEW-04 => Fake HTML 200 rejected exit=1 (EMULATOR_VERIFICATION_ERROR); totalRequests=1 (GET only), writeRequests=0
[PASS] REVIEW-05 => Proxy observed PATCH=200 then dropped GET /Category.json; CLI exit=1 (READBACK_CONNECTION_ERROR, seedWriteState=committed_patch_succeeded); independent GET confirmed Foods.food_001.priceVnd=89000
[PASS] NS-12 (LIVE) => Standard importer deliberately imported 64 foods into demo-uilovefoodapp-default-rtdb (exit=0) while preserving Task311IsolationProbe

TOTAL: 8 | PASS: 8 | FAIL: 0
```

---

## 13. Remaining Risks & Limitations

1. **Giới hạn của cơ chế xác minh Firebase Emulator (`P3-01`):** `verifyFirebaseEmulator` xác minh `HTTP 200`, `Content-Type: application/json`, header `x-firebase-project-id`/`x-firebase-uuid` và mảng JSON `[{ name }]` trên `/.inspect/databases.json`. Mọi dịch vụ HTTP cục bộ thông thường (web server HTML, plain text, REST API JSON khác, 404/500, redirect, cổng đóng, server treo) đều bị từ chối với `0` write request; tuy nhiên một tiến trình ác ý chạy trên chính `localhost` cố tình giả mạo đúng header và payload này về lý thuyết vẫn có thể đánh lừa bước probe.
2. **Giới hạn của Security Rules Policy Validator (`P2-03`):** Chính sách allowlist hiện hành được khóa chặt cho tập node của Giai đoạn 1–3.1 (`Category`, `Foods`, `StoreSettings`, `PublicStats/BestSelling`, default-deny phần còn lại). Khi triển khai Auth, `Orders`, `Users`, `Addresses`, `Favorites` ở các task sau, cần mở rộng allowlist có kiểm soát và đi kèm permission tests tương ứng.
3. **Không tự động rollback khi lỗi sau `PATCH` (`P3-02`):** Khi xảy ra `READBACK_CONNECTION_ERROR`, `READBACK_PARSE_ERROR` hoặc `UNCERTAIN_WRITE_ERROR`, script báo chính xác trạng thái và không tự xóa/rollback dữ liệu; cần kiểm tra DB hoặc chạy lại import idempotent.
4. **Test chưa chạy trong lượt 3.1.2:** `:app:connectedDebugAndroidTest` được ghi nhận `NOT RUN` do không có AVD đang bật và không có file nào trong `app/` bị chỉnh sửa kể từ kết quả `4/4 PASS` ở Task 3.1.1.
5. **Phạm vi ngoài task:** Chưa triển khai Task 3.2 (DTO, Mapper, Domain Model mới, tích hợp `useEmulator` trong `FirebaseModule`, định dạng tiền VNĐ) và chưa dọn 10 file ảnh legacy (chỉ dọn sau khi app chuyển xong sang schema mới ở Task 3.2).

---

## 14. Checklist nghiệm thu

- [x] P2-01 đã xử lý.
- [x] P2-02 đã xử lý.
- [x] P2-03 đã xử lý.
- [x] P3-01 đã xử lý.
- [x] P3-02 đã xử lý.
- [x] Đã sử dụng CodeGraph.
- [x] Đã sử dụng Android CLI.
- [x] Đã đọc và áp dụng Android Skills.
- [x] Đã chạy Firebase Emulator thật.
- [x] Regression tests không ghi development namespace.
- [x] Acceptance từ chối development namespace.
- [x] Security Rules không an toàn bị từ chối.
- [x] HTTP server giả bị từ chối trước khi ghi.
- [x] Phân loại lỗi read-back chính xác.
- [x] 5 tình huống reviewer tái hiện đã được kiểm tra độc lập.
- [x] Giữ nguyên atomic import.
- [x] Giữ nguyên 9 danh mục và 64 món ăn.
- [x] Giữ nguyên 73 ảnh seed và 10 legacy assets.
- [x] Seed validator PASS.
- [x] Acceptance tests PASS.
- [x] Regression tests PASS.
- [x] Android build PASS.
- [x] Không phát sinh Android lint error.
- [x] Không thay đổi Firebase production.
- [x] Không thay đổi dữ liệu development ngoài dự kiến.
- [x] Đã cập nhật `firebase-emulator-setup.md`.
- [x] Đã tạo báo cáo Markdown.
- [x] Chưa triển khai Task 3.2.

---

## 15. Đánh giá khả năng chuyển sang Task 3.2

1. **Đã xử lý đủ 5 vấn đề chưa?** **Có** — cả 3 P2 (`P2-01`, `P2-02`, `P2-03`) và 2 P3 (`P3-01`, `P3-02`) đã được khắc phục và chứng minh bằng kiểm thử tự động lẫn harness độc lập.
2. **Có vấn đề P0, P1 hoặc P2 nào còn tồn tại không?** **Không.**
3. **Có thể sử dụng Firebase Emulator an toàn cho Android integration testing chưa?** **Có** — development namespace `demo-uilovefoodapp-default-rtdb` đã được tách biệt và bảo vệ khỏi acceptance/regression test; Security Rules và atomic import hoạt động ổn định.
4. **Có cần thay đổi schema hoặc seed data không?** **Không** — `docs/seed/firebase-seed.json` (`9` danh mục, `64` món, `73` ảnh seed, `StoreSettings`) đã ổn định và được nghiệm thu từ Task 3.1.1.
5. **Có thể chuyển sang Task 3.2 chưa?** **Có** — sẵn sàng chuyển sang Task 3.2 ngay sau khi independent code review phê duyệt Task 3.1.2.
6. **Lưu ý cho Task 3.2 về DTO, Mapper và Firebase Emulator integration:**
   - DTO (`CategoryDto`, `FoodDto`, `StoreSettingsDto`) cần khai báo nullable mặc định an toàn (`rating: Double? = null`, `calories: Int? = null`) để khớp quy ước lược bỏ field `null` của RTDB, và dùng `snapshot.key` làm fallback cho `id`.
   - Khi chuyển `FoodModel.Id` & `CategoryModel.Id` sang `String`, lưu ý tương thích dữ liệu `TinyDB` cũ còn trong `SharedPreferences` trên AVD trước khi chuyển sang Room ở Task 4.
   - Cấu hình `FirebaseDatabase.useEmulator("10.0.2.2", 9000)` cho biến thể `debug` kèm `debug/res/xml/network_security_config.xml` giới hạn cleartext cho `10.0.2.2` / `127.0.0.1`, kết nối đúng namespace `demo-uilovefoodapp-default-rtdb` mà không mở cleartext ở bản `release`.
