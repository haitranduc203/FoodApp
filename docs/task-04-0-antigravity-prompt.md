# Task 4.0 — Sửa 4 phát hiện sau review 3.2.4, hoàn thiện TC28 và xây nền tảng Room Cart

Bạn là Antigravity. Hãy trực tiếp triển khai, format, kiểm thử và viết báo cáo bằng tiếng Việt trong dự án `C:\BACKUP\IdeaProjects\UILoveFoodApp`. Làm cả hai phần trong cùng nhiệm vụ. Phần A xử lý các phát hiện và TC28. Phần B xây nền tảng giỏ hàng Room. Không dừng sau khi viết kế hoạch. Nếu một môi trường kiểm thử bị chặn, tiếp tục các phần độc lập và ghi phần chưa xác minh.

**Đầu ra bắt buộc**

- Code, regression test, schema Room v1 và cấu hình cần thiết trong repo.
- Báo cáo chính tại `docs/task-04-0-room-cart-foundation-report.md`, UTF-8. Ảnh và bằng chứng bổ sung tại `docs/asset-review/task-04-0/`. Liên kết tương đối từ báo cáo.
- Chưa làm Task 4.1. Không commit, push, reset, clean, stash, xóa hoặc ghi đè thay đổi sẵn có của người dùng. Không ghi đè báo cáo cũ.

## 1. Chuẩn bị và công cụ bắt buộc

1. Đọc `AGENTS.md`. Trước khi khám phá hoặc phân tích source, gọi CodeGraph `codegraph_explore` với `projectPath` tuyệt đối `C:/BACKUP/IdeaProjects/UILoveFoodApp`. Luôn truyền đường dẫn này khi dùng CodeGraph. Nếu công cụ lỗi, báo cho người dùng và hỏi trước khi tiếp tục không có CodeGraph. Tra callers, dependencies, đường gọi thực tế và test liên quan trước khi sửa.
2. Đọc `docs/foodapp-development-plan.md`, đặc biệt mục giỏ hàng, kiến trúc, TC03–05, TC17–18, TC27–28. Đọc `docs/firebase-data-schema.md`, `docs/firebase-emulator-setup.md`, `docs/task-03-2-4-antigravity-prompt.md`, `docs/task-03-2-4-review-fixes-report.md`. Dùng kết quả review độc lập bên dưới làm tiêu chí bổ sung. Các mã P2/P3 thuộc vòng review sau 3.2.4.
3. Ghi HEAD, `git status --short -uall` và SHA-256 trước sửa cho code, test, cấu hình, seed, Rules và các file sẽ sửa, bao gồm untracked. Nhiều task cũ chưa commit. Giữ bản đối chiếu trước/sau đủ để Codex phân biệt thay đổi Task 4.0, kể cả file untracked. Lưu bảng đường dẫn, trạng thái và hash trong báo cáo hoặc file kèm theo. Với file source đã tồn tại, cung cấp diff riêng Task 4.0 nếu có thể. Không đưa bí mật, dữ liệu cá nhân hoặc bản sao cấu hình nhạy cảm vào tài liệu.
4. **Bắt buộc dùng Android CLI và Android Skills thực tế.** Chạy các lệnh sau, đọc `SKILL.md` của `android-cli`, `testing-setup` và skill liên quan nếu có. Ghi phiên bản, đường dẫn skill và cách áp dụng. Dùng `android layout`, `android screen capture` trên cả hai AVD, `android analyze` để kiểm tra APK theo cú pháp CLI đã cài. Có thể dùng ADB và Gradle bổ trợ. Mở xem ảnh đã chụp.

```powershell
android info
android skills list
android skills find testing
android skills find firebase
android skills find room
android sdk list
android emulator list
```

5. Chỉ dùng Firebase RTDB Emulator thật do phiên tạo trên loopback, project demo và AVD tạm `Pixel_7a` API 35, `Pixel_8_Pro` API 36. Tách instance Android, instance Node và harness. Kiểm tra quyền sở hữu trước khi ghi, handoff và dọn. Không chạm Firebase production, deploy, thay đổi seed chuẩn, Rules chính thức, backup hay `google-services.json`. Không dừng tiến trình hoặc xóa dữ liệu ngoài phiên.

## 2. Phần A — Sửa bốn phát hiện

Viết test tái hiện trước khi sửa nếu khả thi. Ghi kết quả trước/sau. Không làm yếu assertion, bỏ test cũ, tăng timeout để che lỗi hoặc chỉ chạy lại đến khi xanh.

### A1 · P2-01 — Không báo cleanup thành công khi danh tính thiếu hoặc DB đổi PID cha

Xem `scripts/firebase/harness-lifecycle.mjs`, nhất là `queryProcessIdentity`, hai parser Windows/POSIX, `isProcessIdentityMatch`, `verifyOwnedProcessState` và `cleanupAttempt`. Xem `scripts/firebase/tests/harness-isolation.test.mjs`.

- Windows đang chuyển CIM `CommandLine = null` thành chuỗi rỗng. Nếu baseline có command line nhưng lần sau bị trống, cùng PID, tên và thời điểm tạo vẫn bị coi là PID đổi chủ. Reviewer mô phỏng sau khi dừng owner, DB mất command line và thấy `isStopped() == true`, `tmpDir` đã bị xóa. Trường định danh bắt buộc thiếu, rỗng hoặc hỏng phải là `unknown`. Phân biệt ngay từ truy vấn, cả lúc lấy baseline lẫn trước/sau dừng. Không lấy lại danh tính mới làm mốc khi retry.
- POSIX đang so sánh toàn bộ `rawLine` của `ps`, bao gồm PPID. Tái hiện owner `55789` thoát, DB `52525` giữ nguyên PID, thời gian tạo và lệnh chạy nhưng PPID đổi từ `55789` sang `1`. Reviewer nhận `stopped=true`, `tmpDir` bị xóa và DB vẫn sống. Dùng trường định danh ổn định, tách phép kiểm tra quan hệ cha con lúc startup và trước ghi khỏi kiểm tra danh tính lúc cleanup. Không bỏ guard Hub, port, PID, ancestry trước ghi hoặc handoff.
- Qua `handle.stop()`, nếu DB còn sống đúng danh tính sau khi owner thoát, xác minh ngay trước khi dừng riêng DB và xác nhận lại sau dừng. Nếu chưa đủ bằng chứng, không dừng mù, không báo sạch, giữ `tmpDir` và cho retry an toàn. Nếu PID thực sự đổi chủ, số lệnh dừng tới PID thay thế phải bằng 0. Giữ gộp stop đồng thời, gọi lại an toàn, bảo toàn lỗi gốc, lỗi cleanup và metadata đã loại dữ liệu nhạy cảm.
- Test cả hai tình huống trên qua adapter mặc định, gồm lỗi trước và sau lệnh dừng, retry khi truy vấn phục hồi, DB đã thoát, DB còn sống và PID thay thế. Chặn `taskkill`, `process.kill` và mọi đường dừng OS thật **trước khi import module** trong test giả. Không tạo PID reuse thật.

### A2 · P3-01 — Giới hạn toàn bộ thời gian cleanup

- `taskkill` đang chạy bằng `spawnSync` thiếu timeout. Deadline chỉ bắt đầu sau lệnh dừng. Reviewer đặt `cleanupTimeoutMs=100`, mô phỏng kill chậm 250 ms và nhận thành công sau 263 ms.
- Tạo một deadline cho mỗi lần cleanup từ trước truy vấn đầu. Truyền thời gian còn lại cho truy vấn OS, lệnh dừng, probe sau status khác 0, polling và hậu kiểm cả owner lẫn DB. Không cấp lại toàn bộ ngân sách cho từng bước. Hết hạn phải dừng khởi tạo thao tác mới, tránh truyền timeout 0 có nghĩa vô hạn. Kiểm tra lại deadline sau thao tác chậm. Với công cụ có thể treo, chọn cơ chế giới hạn thực sự phù hợp nền tảng.
- Khi hết hạn mà chưa xác nhận xong, trả lỗi timeout rõ ràng, giữ trạng thái retry được, `isStopped() == false`, giữ thư mục tạm, CLI phải thoát khác 0 khi cleanup bắt buộc thất bại. Báo PID, vai trò, port, giai đoạn và thời gian. Retry riêng được cấp deadline mới.
- Dùng clock giả hoặc spy kiểm chứng ngân sách truyền xuống OS giảm dần, cả trường hợp OS trả status 0 quá muộn. Kiểm tra tình huống thành công trong hạn và vòng đời Emulator thật trên Windows. Không khẳng định mock đồng bộ có thể bị ngắt nếu chỉ kiểm tra kết quả lúc nó trả về.

### A3 · P3-02 — Hai test mock mới phải chạy được trên Windows và POSIX

- `withDefaultAdapterOsSimulation` hiện trả JSON kiểu CIM cho cả `ps`. Reviewer chạy riêng hai test Task 3.2.4 với platform Linux mô phỏng và nhận 0/2, lỗi ownership trước khi tới assertion chính.
- Mô phỏng đúng giao thức từng hệ điều hành, gồm truy vấn `ps -o ppid=`, `ps -o pid=,ppid=,lstart=,args=`, status khi PID mất, PowerShell/CIM, `taskkill` và `SIGTERM`. Bao phủ đường gọi thực qua `handle.stop()` với cả hai platform, không bỏ kiểm tra quan hệ tiến trình. Các lệnh không dự kiến phải bị chặn. Cô lập mock và khôi phục trong finally.
- Báo cáo riêng kết quả hai test cũ và test mới theo platform. Nếu chỉ có Windows, ghi rõ POSIX là mô phỏng, Linux/macOS thật là NOT RUN. Chạy vòng đời Emulator thật tách biệt với mock, cả khi thành công và khi assertion sau startup thất bại. Xác nhận PID, port, thư mục tạm đã sạch và instance khác không bị ảnh hưởng.

### A4 · P3-03 — Loại bỏ race khi kiểm tra giá lẻ qua Firebase Android SDK

Xem `FirebaseSdkEmulatorIntegrationTest.kt`, test `p201_realFirebaseSdk_rejectsFractionalFoodPriceAndStoreSettingsFeeBlocksCartAndRecovers` và `readSingleSnapshot`. Khi hai AVD chạy đồng thời, API 36 từng nhận `expected 81234.75, actual 89000`. Chạy riêng lại đạt. Đây là giả thuyết về callback cũ, cần xác minh.

- Sau REST PUT, đợi snapshot thật đúng kiểu và giá trị `Double(81234.75)` bằng listener có điều kiện và timeout hữu hạn. Bỏ qua callback đầu nếu còn là `89000L`. Không ép kiểu mất phần lẻ. Gỡ listener khi thành công, lỗi, timeout hoặc coroutine bị hủy. Tránh resume hai lần. Giữ nguyên ngữ nghĩa helper đọc một lần cho caller khác nếu cần.
- Test xác định chuỗi callback cũ → mới, không bao giờ có giá trị mong đợi, onCancelled và cancellation. Giữ assertion món bị loại, giỏ không đổi, phí lẻ bị từ chối và khôi phục giá hợp lệ trên cùng luồng.
- Chạy lại test mục tiêu ít nhất ba lượt đồng thời trên cả hai AVD, namespace ngẫu nhiên riêng mỗi lượt. Sau đó chạy trọn bộ instrumented test trên cả hai máy, có ít nhất một lượt song song. Xác nhận bằng XML và tên thiết bị. Nếu thiếu tài nguyên, ghi kết quả từng lần và phần chưa kiểm chứng, không dùng kết quả chạy riêng thay cho song song.

## 3. Hoàn thiện TC28 trên hai AVD

Seed chuẩn có 9 danh mục, 64 món và không có URL ảnh HTTPS. Chỉ hiển thị placeholder hoặc xác thực cú pháp URL chưa đủ để kết luận PASS.

1. Nạp seed chuẩn vào instance Android riêng. Đối chiếu ID, liên kết danh mục, tên tiếng Việt, giá VNĐ và khả năng mở các asset trên hai máy. Kiểm tra trực quan món có ký tự đặc biệt như `Spicy Jalapeño Burger.jpg` và asset có khoảng trắng hoặc dấu câu.
2. Lưu dữ liệu gốc. Trên Emulator tạm, thay riêng `imagePath` của một món bằng URL HTTPS trỏ đến ảnh thử nghiệm có quyền sử dụng, dễ phân biệt với ảnh cũ, ảnh mặc định và ảnh lỗi. Ưu tiên fixture HTTPS kiểm soát được, có chứng chỉ hợp lệ hoặc trust chỉ trong môi trường test, không đổi cấu hình tin cậy của app phát hành. Không tắt kiểm tra TLS/hostname, không dùng dịch vụ Firebase production, không upload tài sản dự án.
3. Chứng minh mỗi AVD tải và hiển thị ảnh qua Coil trong UI ứng dụng với lượt tải mới, bằng URL riêng hoặc cache key mới, bằng chứng request thành công và kết quả giải mã/hiển thị. Chụp trước và sau, ghi món, URL đã loại bí mật, thời điểm và bằng chứng tương ứng. Chỉ HTTP 200 trên PC hoặc ảnh lấy từ cache không đủ. Thử thêm URL lỗi để kiểm tra fallback và phục hồi khi URL hợp lệ trở lại.
4. Điều phối ghi fixture để hai máy không ghi đè nhau. Khôi phục trong finally, kiểm tra deep-equal với seed đã chuẩn hóa. Nếu không chứng minh được HTTPS trên cả hai máy, đánh dấu TC28 PARTIAL và ghi nguyên nhân.

## 4. Phần B — Nền tảng Room Cart

### B1. Phạm vi và kiến trúc

- Kiểm tra `gradle/libs.versions.toml` và `app/build.gradle.kts`. Hiện có Room 2.8.5, KSP 2.3.15, Hilt 2.59.2, minSdk 24. Tận dụng các dependency hiện có, thêm dependency test cần thiết qua version catalog. Không nâng cấp hàng loạt, thêm module hoặc đổi kiến trúc.
- Dùng CodeGraph rà `CartItem`, `Food`, `ManagmentCart`, `TinyDB`, `FoodDetailRoute`, `FoodDetailViewModel`, `verifyOrderableFoodForCart` và test hiện tại. Giữ kiến trúc một module, domain độc lập với Android/Room, data triển khai repository, Hilt cung cấp DB singleton bằng application context, DAO và repository.
- Triển khai `AppDatabase` phiên bản 1, `CartEntity`, `CartDao`, mapper, `CartRepository` và `CartRepositoryImpl`, model nghiệp vụ phù hợp, `CalculateCartTotalUseCase`. Có thể đặt tên theo convention hiện tại. Xuất schema JSON v1 vào repo, kiểm tra file thật sinh từ Room/KSP. Không dùng destructive migration, allowMainThreadQueries trong app hoặc thao tác DB đồng bộ trên main thread.
- **Giới hạn Task 4.0 ở nền tảng.** Chưa chuyển UI Detail/Home sang Room, chưa tạo màn giỏ, badge, checkout, đơn hàng, Auth hoặc luồng đăng nhập. Không dual-write. Không xóa hay thay đổi dữ liệu `CartList` và `CartList_v2`, không tự nhập dữ liệu thử nghiệm cũ vào Room. DB Room mới bắt đầu trống. Giữ luồng hiện tại và kiểm tra realtime trước khi thêm giỏ. Không đổi giới hạn cũ trong TinyDB để ép test qua. Báo cáo rõ UI nào vẫn dùng TinyDB, phần nào đã thử trực tiếp trên Room. Việc xóa lớp cũ chỉ thực hiện khi đã chuyển hết caller trong task sau.

### B2. Hợp đồng nghiệp vụ

1. **Chủ giỏ.** Tách giỏ vãng lai và từng tài khoản bằng định danh rõ ràng, không để khóa guest va chạm UID thật. Mọi truy vấn, ghi, sửa, xóa, tổng và luồng quan sát phải giới hạn đúng chủ. Truyền thông tin chủ giỏ tường minh, chưa phụ thuộc Firebase Auth.
2. **Dòng giỏ.** Đảm bảo duy nhất ở cấp DB theo chủ giỏ, `foodId` ổn định và ghi chú chuẩn hóa. Không dùng tên món, URL ảnh, vị trí trong danh sách làm khóa. Lưu tên, ảnh và đơn giá VNĐ nguyên `Long` tại thời điểm thêm, số lượng, ghi chú và thông tin cần thiết. Không gắn số lượng vào `Food`. Tránh làm hỏng tương thích dữ liệu TinyDB cũ khi thay đổi domain model.
3. **Quy ước cho các điểm plan chưa quy định chi tiết.** Dùng ghi chú null/rỗng/toàn khoảng trắng như nhau, trim hai đầu, giữ tiếng Việt, hoa thường và khoảng trắng bên trong. Một dòng có 1–99 món. Nếu số lượng không hợp lệ hoặc phép cộng vượt 99, từ chối rõ ràng và giữ nguyên dữ liệu, tránh âm thầm cắt bớt. Áp dụng nhất quán khi thêm, sửa, đổi ghi chú trùng dòng và gộp giỏ. Xóa dùng thao tác riêng. Ghi rõ các quy ước này trong báo cáo.
4. **Thao tác.** Cung cấp Flow quan sát giỏ có thứ tự ổn định, lấy snapshot, thêm/cộng dồn, chỉnh số lượng, sửa ghi chú, xóa một dòng, xóa giỏ theo chủ. Cùng món và ghi chú cộng dồn, khác ghi chú tách dòng. Đổi ghi chú thành khóa đã có phải gộp nguyên tử. Chặn ID trống, giá không hợp lệ, món ẩn/hết hàng theo `Food.canBeOrdered`. Có kết quả phân biệt thành công, không tìm thấy, vượt giới hạn và lỗi lưu trữ. Không nuốt cancellation. Không gọi Toast hoặc phụ thuộc UI trong repository.
5. **Giá và tổng.** Lần thêm hợp lệ dùng thông tin món mới nhất được caller xác minh. Nêu rõ chính sách với hai snapshot khác giá khi gộp, không tự xác nhận báo giá checkout. Tính số dòng, tổng số lượng và tạm tính bằng VNĐ nguyên. Ví dụ 2 × 89.000 + 1 × 119.000 = 297.000 ₫. Xử lý tràn số phép cộng/nhân, không dùng Double hay Float cho tiền, chưa tính phí giao và giảm giá. Rà `CartItem.lineTotalVnd` hiện có nếu tái sử dụng.
6. **An toàn giao dịch.** Dùng transaction Room và ràng buộc DB để không mất cập nhật khi thêm đồng thời hoặc tạo dòng trùng. Không chỉ đọc rồi ghi lại ngoài transaction. Có test rollback khi lỗi giữa chừng.
7. **Gộp guest vào tài khoản ở tầng dữ liệu.** Viết API nhận định danh tường minh để kiểm thử với UID giả. Gộp đúng các dòng, đánh dấu đã gộp theo phiên giỏ guest và xử lý dòng nguồn trong cùng transaction. Gọi lại cùng lần gộp, kể cả sau khi mở lại DB, không cộng lần hai. Phiên guest mới vẫn gộp được. Không để một lần retry cũ lấy nhầm giỏ mới hoặc chuyển dữ liệu sang tài khoản khác. Khi lỗi hoặc vượt 99, giữ nguyên hai giỏ và trạng thái gộp. Chưa nối vào màn đăng nhập.

### B3. Kiểm thử bắt buộc cho Room

| Nhóm | Bằng chứng cần có |
|---|---|
| JVM | Test quy tắc ghi chú, giá, tổng, tràn số, số lượng 0/1/99/100, từ chối món không hợp lệ và kết quả lỗi. |
| Room thật trên cả hai AVD | Instrumented test với DB in-memory dùng SQLite thật cho DAO, mapper, repository, Flow, ràng buộc duy nhất, sửa/xóa đúng chủ, đổi ghi chú trùng, rollback và ghi đồng thời. Không chỉ mock DAO. |
| TC03, TC04 | Cộng dồn cùng món và ghi chú, tách dòng khi ghi chú khác. Kiểm tra chính xác dữ liệu và tổng. |
| TC05 | Dùng DB file test riêng. Đóng toàn bộ kết nối, tạo lại DB/repository và đọc lại đủ dòng, giá, ghi chú, số lượng. Không dùng in-memory để khẳng định persistence. |
| TC17, TC27 ở tầng dữ liệu | Guest, tài khoản A/B cô lập, giỏ Room mới trống dù có dữ liệu TinyDB giả. Gộp một lần, retry cùng phiên, mở lại DB, gộp phiên mới, hai yêu cầu đồng thời và rollback. |
| Tích hợp | Kiểm tra Hilt/KSP sinh code, schema v1 và đường khởi tạo thực. Kiểm tra luồng thêm giỏ cũ vẫn hoạt động. Không lấy test TinyDB làm bằng chứng Room. |

Dùng tên DB test và dữ liệu riêng, đóng DB và dọn sau test. Ghi rõ TC nào chỉ được kiểm tra ở tầng dữ liệu. Chưa tuyên bố hoàn thành E2E đăng nhập hoặc UI Room.

## 5. Format và kiểm thử cuối

**Bắt buộc format sau lần sửa cuối**, gồm file mới và untracked trong phạm vi task. Dùng ktfmt 0.54 `--kotlinlang-style` và kiểm tra `--dry-run --set-exit-if-changed`, Prettier 3.6.2 `--print-width 110 --trailing-comma es5 --check` cho MJS, google-java-format AOSP nếu sửa Java. Dùng quy ước dự án cho Gradle/KTS, TOML và Markdown. Không format lại JSON schema Room do công cụ sinh, không thêm plugin chỉ để format. Ghi danh sách file và exit code. Nếu sửa sau kiểm thử, format và chạy lại bộ test bị ảnh hưởng.

Sau khi kiểm tra guard OS của test mô phỏng, chạy tối thiểu các lệnh dưới đây. Thay placeholder bằng endpoint đã xác minh do phiên sở hữu. Import seed Android vào instance riêng. Nếu cổng Android khác 9000, truyền `-PfirebaseEmulatorPort=<PORT_ANDROID>` nhất quán cho build và test debug.

```powershell
$env:FOODAPP_TEST_EMULATOR_URL = "<URL_NODE_TEST>"
node scripts/firebase/validate-seed.mjs --self-test
node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url $env:FOODAPP_TEST_EMULATOR_URL
node --test scripts/firebase/tests/*.test.mjs
node --test scripts/firebase/tests/*.test.mjs
node scripts/firebase/verify-review-findings.mjs
node scripts/firebase/import-seed-emulator.mjs --emulator-url "<URL_ANDROID>"
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue
.\gradlew.bat :app:connectedDebugAndroidTest
git diff --check
```

- Điều phối Firebase harness và hai AVD theo tài nguyên máy. Khi chạy song song, chọn đúng hai AVD tạm và xác nhận cả hai có chạy qua XML. Không tác động thiết bị khác. Lưu kết quả từng lượt trước khi Gradle ghi đè. Chạy thêm các test đích nêu ở phần A và B.
- Baseline 3.2.4 gồm 23 validator, 18 acceptance, 51 Node mỗi lượt trên Windows, 8 harness, 57 JVM, 18 instrumented mỗi AVD, lint 0 errors/35 warnings. Reviewer từng thấy API 36 đạt 17/18 khi chạy song song rồi 18/18 khi chạy riêng. Giữ coverage cũ, ghi số thật, test mới và mọi lần fail/skip. Kiểm tra release không chứa cấu hình kết nối Emulator hoặc ngoại lệ TLS phục vụ test.
- Hồi quy trên cả hai AVD với SDK thật. Thử lỗi kép `Category=false` và `Foods="invalid schema"`, bấm một lần khi dữ liệu vẫn sai, phục hồi trên Detail, ItemList và hai nút Home, theo dõi qua 10 giây. Kiểm tra nền 8 giây giỏ trống và 12 giây giỏ có sẵn, đổi món hết hàng, nhấn thêm ngay lúc quay lại, đối chiếu PID và `CartList_v2`. Kiểm tra reconnect dữ liệu không đổi, giá lẻ, giá thay đổi, món bị ẩn, lỗi riêng StoreSettings, TC18 qua HOME → am kill → Recents và TC28. Ca reconnect giữ PID, TC18 phải đổi PID và khôi phục màn hình, số lượng, back stack.
- Chạy CodeGraph sync và cycles với projectPath tuyệt đối, rà callers sau sửa. Khôi phục fixture trong finally. Kiểm tra seed deep-equal, hash file bảo vệ, PID, port, AVD và thư mục tạm trước/sau. Chỉ dọn đúng tài nguyên do phiên tạo. Nếu cleanup chưa xác minh được, báo chính xác phần còn lại.

## 6. Báo cáo bàn giao cho Codex

Viết `docs/task-04-0-room-cart-foundation-report.md` bằng tiếng Việt. Báo cáo phải đủ để reviewer chạy lại mà không cần lịch sử chat.

1. Bảng PASS / PARTIAL / FAIL / BLOCKED / NOT RUN riêng cho từng phát hiện, TC28, Room và hồi quy. Nêu kết quả thực tế, nguyên nhân, file/hàm/dòng sau format và test chứng minh. Không ghi PASS cho phần chưa chạy.
2. HEAD, phạm vi trước/sau, hash và diff riêng Task 4.0, đường dẫn file mới/untracked, thay đổi dependency và ảnh hưởng qua CodeGraph. Ghi Android CLI, Android Skills, phiên bản và cách áp dụng.
3. Bảng mô phỏng cleanup có trình tự check → kill → hậu kiểm, số lệnh dừng PID thay thế, PPID, timeout, metadata, trạng thái thư mục, retry. Phân biệt Windows thật, POSIX mô phỏng và Linux/macOS thật. Kèm kết quả test giá lẻ song song theo từng lượt và AVD.
4. TC28 có ảnh trước/sau, bằng chứng HTTPS tải mới trên từng AVD, ảnh fallback, kết quả phục hồi seed. Đính kèm log gọn và liên kết ảnh. Không ghi secret.
5. Mô tả schema Room, khóa và index, luồng Hilt → repository → DAO, API, transaction, cách cô lập chủ giỏ, quy ước ghi chú, giới hạn, giá và gộp một lần. Ghi kết quả test concurrency, rollback, mở lại file DB và ranh giới với TinyDB.
6. Lệnh tái hiện, exit code, số pass/fail/skip, XML theo thiết bị, lint, format, ảnh đã mở xem, sự cố trung gian và cách xử lý. Ghi kết quả dọn tài nguyên, rủi ro còn lại và đề xuất riêng cho Task 4.1 và production.

Trả lời cuối ngắn gọn bằng tiếng Việt, kèm đường dẫn tuyệt đối tới báo cáo, kết quả bốn phát hiện, TC28, Room, test và blocker nếu có. Dừng để Codex review độc lập trước khi tích hợp Room vào UI.
