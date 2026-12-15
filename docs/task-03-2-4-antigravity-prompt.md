# Task 3.2.4 — Xác minh PID trước khi dừng Emulator và sửa retry thực đơn

Bạn là Antigravity. Hãy trực tiếp triển khai ba bản sửa từ review độc lập Task 3.2.3 trong `C:\BACKUP\IdeaProjects\UILoveFoodApp`. Viết regression test, format code, kiểm thử lại và bàn giao báo cáo tiếng Việt tại **`docs/task-03-2-4-review-fixes-report.md`**. Các mã bên dưới thuộc vòng review mới. Chưa triển khai Task 4.

## 1. Chuẩn bị và phạm vi

- Đọc `AGENTS.md`. Trước khi khám phá source, dùng CodeGraph `codegraph_explore` với `projectPath` tuyệt đối là `C:/BACKUP/IdeaProjects/UILoveFoodApp`. Kiểm tra callers, luồng xử lý và ảnh hưởng đến test. Nếu CodeGraph lỗi, tuân thủ AGENTS.md.
- Đọc `docs/task-03-2-3-antigravity-prompt.md`, `docs/task-03-2-3-review-fixes-report.md`, `docs/firebase-emulator-setup.md` và `docs/foodapp-development-plan.md`. Ghi HEAD, Git status và mốc nội dung file trước sửa, kể cả untracked. Bảo toàn thay đổi sẵn có.
- **Bắt buộc sử dụng Android CLI và Android Skills.** Chạy `android info`, `android skills list`, `android skills find testing`, `android skills find firebase`, `android sdk list`, `android emulator list`. Đọc và áp dụng SKILL.md của `android-cli`, `testing-setup` nếu có và các skill phù hợp. Dùng `android layout`, `android screen capture` và `android analyze` theo phiên bản cài đặt. Mở xem ảnh và ghi cách sử dụng công cụ trong báo cáo.
- Chỉ sửa code và test cần thiết cho ba phát hiện. Không refactor toàn bộ Repository, thêm Room, Auth, Checkout hay thay đổi chính sách giỏ hàng. Không tự commit, push, reset hoặc xóa thay đổi người dùng.
- Chỉ dùng RTDB Emulator thật do phiên tạo trên loopback, dữ liệu giả và AVD tạm. Tách instance Android đã seed khỏi instance chạy Node và harness. Không dùng Firebase production, không deploy, không sửa seed chuẩn, Rules chính thức, schema, backup hoặc `google-services.json`.

## 2. P2-01 — Kiểm tra danh tính trước mọi lần dừng tiến trình

Xem `scripts/firebase/harness-lifecycle.mjs`, nhất là `cleanupAttempt`, `checkOwnerAlive`, `checkDbAlive`, `killProcessTree` và đường gọi `handle.stop()`. Đối chiếu `scripts/firebase/tests/harness-isolation.test.mjs` và `scripts/firebase/verify-review-findings.mjs`.

Reviewer mô phỏng lần dừng đầu gặp EACCES, sau đó PID đã thuộc tiến trình khác nhưng callback exit của child cũ chưa chạy. Thứ tự ghi nhận khi retry là `kill 55789 → identity check 55789 → identity check 52525`. Đây là PID giả. Mọi thao tác dừng trong mô phỏng phải bị chặn trước khi nạp module.

- Xác minh danh tính tiến trình với mốc đã lưu khi tạo phiên **ngay trước lần dừng đầu và từng lần retry**, cho cả tiến trình gốc và DB con nếu cần dừng riêng. Không chỉ dựa vào cờ `exited`, PID số, tên tiến trình hay cổng. Không lấy lại danh tính mới làm mốc thay thế khi retry.
- Nếu PID đã được tái sử dụng, không gửi lệnh dừng tới tiến trình mới. Nếu chưa xác minh được, dừng thao tác có rủi ro và trả lỗi rõ ràng. Xác minh DB con độc lập nếu tiến trình gốc đã thoát. Không suy diễn toàn bộ tài nguyên đã sạch chỉ vì PID gốc biến mất.
- Giữ khả năng gộp các lần stop đồng thời, gọi stop nhiều lần an toàn, timeout có giới hạn, retry sau khi lỗi được khắc phục và bảo toàn cả lỗi gốc lẫn lỗi cleanup.
- Bổ sung regression test đi xuyên qua **`handle.stop()` với đường adapter mặc định được chặn ở ranh giới OS**. Ghi thứ tự sự kiện, PID và số lần yêu cầu dừng. Bao phủ PID đổi trước lần đầu, EACCES rồi đổi PID trước retry khi chưa có callback exit, DB con bị thay thế, và retry hợp lệ khi danh tính vẫn khớp. Phải có 0 yêu cầu dừng tới PID thay thế. Test riêng hàm so sánh danh tính chưa đủ.
- Không tạo tình huống PID tái sử dụng thật, không dừng tiến trình ngoài phiên. Giữ guard chặn `taskkill` và `process.kill` thật cho toàn bộ test giả. Không nới guard Hub, port, DB PID và quan hệ tiến trình trước ghi hoặc handoff.

## 3. P3-02 — Phân biệt lỗi truy vấn tiến trình với đã thoát

Làm cùng P2-01 vì dùng chung đường cleanup. Xem `captureProcessIdentity`, `isOwnedProcessAlive`, `resolveProcessAdapter` và cách truyền tham số cho `activeKillProcessTree`.

Reviewer mô phỏng `taskkill` trả 0 nhưng truy vấn danh tính gặp EACCES. Kết quả cũ là `isStopped() == true` và thư mục tạm đã bị xóa dù chưa đủ bằng chứng tiến trình kết thúc.

| Kết quả xác minh | Hành vi bắt buộc |
|---|---|
| Còn sống, đúng danh tính | Chỉ dừng tài nguyên thuộc phiên, xác minh lại sau khi dừng |
| Đã thoát có bằng chứng | Không gửi thêm lệnh dừng, kiểm tra các tài nguyên còn lại |
| PID đã đổi chủ | Không dừng tiến trình thay thế, kiểm tra riêng các tiến trình còn thuộc phiên |
| Không xác minh được | Không coi là đã thoát, không báo thành công, giữ thông tin và thư mục tạm để retry |

- Phân biệt truy vấn không tìm thấy PID với lỗi quyền, lỗi công cụ, timeout, output hỏng hoặc thiếu trường định danh. Kiểm tra cả cách gọi PowerShell/CIM và POSIX. Tránh biến lỗi truy vấn thành kết quả không tìm thấy ngay trong lệnh shell.
- Nếu truy vấn sau lệnh dừng thất bại và chưa có bằng chứng độc lập xác nhận đã thoát, trả lỗi cleanup, giữ `isStopped() == false`, không xóa `tmpDir` sớm. Khi cleanup bắt buộc thất bại, CLI phải thoát khác 0.
- Sửa hợp đồng adapter. Hiện caller truyền `(pid, emuProc, options)` trong khi `killProcessTree` mặc định nhận options ở tham số thứ hai. Xác nhận `childExited` và `ownerContext` tới đúng nơi, lỗi có `ownerPid`, `dbPid` nếu có, cổng, `tmpDir`, mã lỗi và giai đoạn. Không ghi token hoặc thông tin nhạy cảm.
- Test đường thực thi trước và sau lệnh dừng, gồm status 0 rồi truy vấn EACCES, status khác 0, signal, output hỏng, child đã thoát và kiểm tra metadata lỗi. Chạy vòng đời Emulator thật cả khi thành công lẫn khi assertion sau startup thất bại. Đối chiếu PID, cổng, thư mục tạm và instance khác được bảo toàn.

## 4. P3-01 — Một lần Thử lại phải phục hồi cả Category và Foods

Xem `FoodRepositoryImpl.retryCategories()`, `retryFoods()`, `retryMenuSync()`, `observeNode()`, `FoodDetailViewModel.retryUpstreamStreams()`, `ItemListViewModel.retry()` và các nút retry của Home.

### Tái hiện trên RTDB Emulator thật

1. Mở Home → Pizza → Margherita (`food_001`), tăng số lượng lên 2. Ghi PID, màn hình và trạng thái giỏ.
2. Dùng một PATCH trên instance tạm để đặt `Category=false` và `Foods="invalid schema"`. Đợi cả hai luồng báo lỗi.
3. Bấm **Thử lại đúng một lần** trong khi dữ liệu vẫn sai. Sau đó khôi phục cả hai node từ seed trên cùng instance, không restart app, không thoát màn hình, không bấm lần hai.
4. Trước sửa, reviewer thấy `Timed out waiting for Firebase snapshot at /Foods after 10000ms`. Sau 11 giây màn hình vẫn báo lỗi. Lần nhấn thứ hai mới phục hồi.

### Tiêu chí nghiệm thu

- Khi cả hai luồng lỗi, dùng một lần đồng bộ chung, ưu tiên `retryMenuSync()` nếu đáp ứng yêu cầu. Hai listener phải thuộc cùng thế hệ. Rà cả Home, ItemList và Detail. Không vô hiệu hóa cơ chế loại callback cũ, không tăng timeout để che lỗi.
- Giữ hành vi retry khi chỉ một node lỗi. Retry riêng StoreSettings vẫn độc lập. Không tự retry khi recompose, không nhân đôi listener, không để callback cũ ghi đè dữ liệu mới.
- Thử khôi phục đồng thời, Category trước và Foods trước. UI tự trở lại đúng trạng thái sau khi dữ liệu hợp lệ, giữ món, số lượng 2, tổng 178.000 ₫, back stack và giỏ. Theo dõi qua mốc 10 giây để phát hiện timeout muộn. Chặn thêm giỏ trong lúc menu chưa được xác minh.
- Bổ sung JVM test cho Repository và các ViewModel bị ảnh hưởng, Compose test cho thao tác retry, và kiểm thử qua Firebase Android SDK thật trên `Pixel_7a` API 35 và `Pixel_8_Pro` API 36. Báo cáo số lần retry, thế hệ đồng bộ và số listener theo đúng nguồn đo.

## 5. Format và kiểm thử sau khi sửa

**Bắt buộc format sau khi sửa xong** trong phạm vi task. Dùng ktfmt 0.54 Kotlin language style, Prettier 3.6.2 với print width 110 và trailing comma es5, google-java-format AOSP nếu sửa Java. Kiểm tra dry-run/check cả file untracked. Không thêm plugin chỉ để format. Nếu sửa tiếp, format và kiểm thử lại phần bị ảnh hưởng.

Sau khi xác minh các test giả đã chặn thao tác dừng OS thật, chạy tối thiểu các lệnh dưới đây. Thay placeholder bằng URL test đã xác minh. Seed riêng instance Android và truyền `-PfirebaseEmulatorPort=<PORT_ANDROID>` cho Gradle nếu khác 9000.

```powershell
$env:FOODAPP_TEST_EMULATOR_URL = "<URL_TEST>"
node scripts/firebase/validate-seed.mjs --self-test
node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url $env:FOODAPP_TEST_EMULATOR_URL
node --test scripts/firebase/tests/*.test.mjs
node --test scripts/firebase/tests/*.test.mjs
node scripts/firebase/verify-review-findings.mjs
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue
.\gradlew.bat :app:connectedDebugAndroidTest
git diff --check
```

- Baseline Task 3.2.3 gồm 23 validator, 18 acceptance, 49 Node mỗi lượt, 8 harness, 53 JVM, 16 instrumented mỗi AVD, lint 0 errors và 35 warnings. Giữ coverage cũ, bổ sung test mới và ghi số thực tế. Nếu thiếu tài nguyên, chạy tuần tự harness và AVD, ghi cả lần lỗi lẫn lần chạy lại.
- Kiểm tra hồi quy P2-01 cũ trên hai AVD. Thử nền 8 giây với giỏ trống và 12 giây với giỏ có sẵn, đổi món thành hết hàng khi đang nền, thử nhấn thêm ngay khi trở lại, so sánh `CartList_v2` và PID. Kiểm tra reconnect khi dữ liệu không đổi, không tự thêm lại, giá lẻ 81234.75, thay đổi giá, ẩn món, lỗi riêng StoreSettings và TC28. TC18 qua HOME → am kill → Recents phải đổi PID, ca reconnect phải giữ PID.
- Điều phối fixture để hai máy không tranh chấp. Khôi phục trong finally, so sánh deep-equal với seed chuẩn, xác nhận dọn đúng tài nguyên. Lưu ảnh liên quan tại `docs/asset-review/task-03-2-4/`.

## 6. Báo cáo bàn giao

Viết **`docs/task-03-2-4-review-fixes-report.md`** bằng tiếng Việt UTF-8. Không ghi đè báo cáo cũ. Nội dung cần có các mục sau.

1. Kết quả từng mã, nguyên nhân, file/hàm/dòng sau format, ảnh hưởng qua CodeGraph và danh sách file thay đổi so với đầu phiên.
2. Bảng thứ tự kiểm tra danh tính → quyết định dừng → xác minh sau dừng. Ghi số lần yêu cầu dừng với PID cũ và PID thay thế, lỗi truy vấn, metadata và trạng thái thư mục tạm. Phân biệt mock với thực thi thật.
3. Bằng chứng retry một lần trên từng màn hình và AVD, dữ liệu RTDB, listener, PID, thời gian phục hồi, log sau 10 giây, giỏ trước/sau và liên kết ảnh.
4. Android CLI, Android Skills, lệnh thực tế, exit code, format, kết quả từng bộ test, giới hạn và hướng dẫn chạy lại. Đối chiếu timeout xác minh giỏ và cooldown reconnect với source hiện tại. Tại mốc review là 4.000 ms và 1.500 ms. Không đổi hằng số chỉ để khớp báo cáo cũ.
5. Ghi PARTIAL, BLOCKED hoặc NOT RUN cho phần chưa xác minh. Nêu rủi ro còn lại, kết quả dọn tài nguyên và đánh giá riêng khả năng bắt đầu Task 4 với khả năng phát hành production.

Trả lời cuối ngắn gọn bằng tiếng Việt kèm đường dẫn tuyệt đối tới báo cáo. Dừng để Codex review độc lập trước Task 4.
