# Prompt Antigravity — Task 3.2 | Sửa lỗi Emulator và tích hợp thực đơn Android

Bạn là kỹ sư phụ trách triển khai trong `C:\BACKUP\IdeaProjects\UILoveFoodApp`. Hãy thực sự sửa code, chạy kiểm thử, tự review diff và viết báo cáo tiếng Việt. Hoàn thành lần lượt A, B, C dưới đây trong cùng task. Không dừng sau khi lập kế hoạch. Không tự commit, push, deploy hay triển khai Task 4.

**Đầu ra bắt buộc** gồm source, automated tests, hướng dẫn chạy cập nhật và file mới `docs/task-03-2-android-firebase-integration-report.md`. Giữ nguyên các báo cáo lịch sử.

## 0. Công cụ và phạm vi

1. Đọc `AGENTS.md`. Trước khi khám phá hoặc phân tích source, gọi CodeGraph `codegraph_explore` với `projectPath` tuyệt đối là `C:\BACKUP\IdeaProjects\UILoveFoodApp`. Dùng CodeGraph kiểm tra callers, đường gọi và phạm vi ảnh hưởng trước khi sửa. Nếu CodeGraph lỗi, làm theo AGENTS.md. Ghi lại Git HEAD, trạng thái ban đầu và các file untracked có liên quan. Bảo toàn thay đổi của người dùng, kể cả file chưa track.
2. Đọc `docs/foodapp-development-plan.md` (mục 2, 7–11), `docs/firebase-data-schema.md`, `docs/firebase-emulator-setup.md`, `docs/seed/firebase-seed.json`, `docs/task-03-1-2-emulator-safety-fixes-report.md`, phần bàn giao Task 3.2 trong các báo cáo 3.1 và 3.1.1, cùng các yêu cầu hồi quy trong báo cáo 2.1. Đối chiếu với implementation hiện hành.
3. **Bắt buộc dùng Android CLI và Android Skills.** Chạy `android info`, `android skills list`, `android skills find testing`, `android skills find firebase`, `android sdk list`, `android emulator list`. Đọc và áp dụng SKILL.md của `android-cli`, `testing-setup` nếu có và skill liên quan phù hợp. Dùng `android --help` hoặc help từng lệnh để xác minh cú pháp. Dùng Android CLI kiểm tra APK, layout và chụp màn hình trên AVD. Mở xem từng ảnh chụp để kiểm tra trực quan. Ghi tên, đường dẫn skill, nội dung đã áp dụng và bằng chứng thực thi. Thiếu skill chuyên biệt thì dùng công cụ và tài liệu chính thức phù hợp. Nếu không dùng được công cụ bắt buộc, nêu rõ lý do và phần chưa xác minh.
4. Dùng Node.js, Firebase CLI, Firebase RTDB Emulator thật, Gradle Wrapper và ADB khi cần. Chỉ dùng dữ liệu giả trên Emulator riêng. Không kết nối hoặc ghi production trong quá trình thử, không deploy Rules, không sửa `google-services.json`, không đụng backup, không xóa root DB, không kill tiến trình theo port, không xóa dữ liệu trên thiết bị cá nhân. Không đưa token, thông tin nhạy cảm vào log, ảnh hoặc báo cáo.
5. Giữ nguyên schema, seed 9 danh mục và 64 món, 73 ảnh đang dùng, 10 ảnh legacy và chính sách phân quyền hiện tại. Dùng fixture riêng cho các tình huống biên. Giữ MVVM, Hilt, Compose, kiến trúc theo feature và giao diện hiện có. Chưa làm Room, Auth, checkout, Admin, màn tìm kiếm, thống kê hay migration production.

## A. Sửa ba phát hiện của review Task 3.1.2 trước khi chạy harness trên máy dùng chung

Viết regression test tái hiện từng lỗi trong môi trường cô lập. Ghi bằng chứng trước và sau khi sửa. Tiếp tục sang B khi A đã được kiểm chứng. Nếu một kiểm tra bị chặn bởi môi trường, tiếp tục phần độc lập có thể làm an toàn, ghi rõ blocker.

### A1 · P2 — Harness nhận nhầm Emulator đã chạy sẵn

Trong `scripts/firebase/verify-review-findings.mjs`, kiểm tra `waitForIsolatedEmulator`, `main`, vòng đời tiến trình và các lệnh ghi fixture. Reviewer đã mô phỏng Firebase CLI khởi động thất bại khi cổng 9199 có RTDB khác với namespace dev rỗng. Harness vẫn báo 8/8 PASS và ghi 64 món vào instance có sẵn.

- Chọn cổng loopback khả dụng cho database, hub, logging và truyền nhất quán qua config, proxy, subprocess. Xử lý cả trường hợp cổng bị chiếm giữa lúc chọn và lúc bind.
- Xác minh tiến trình do harness khởi tạo thực sự sẵn sàng và sở hữu đúng endpoint. Có thể dùng tín hiệu sẵn sàng từ chính tiến trình cùng thông tin Hub/port và xác minh RTDB bằng `verifyFirebaseEmulator`. HTTP 200, DB trống hoặc chỉ kiểm tra cổng trống trước khi spawn đều chưa đủ.
- Theo dõi lỗi spawn, exit, close, timeout và tiến trình dừng giữa chừng. Khi mất bằng chứng sở hữu, hủy các bước phụ thuộc, thoát khác 0, không tiếp tục ghi hay tự nối sang instance khác. Dọn proxy, tiến trình con và thư mục tạm do chính phiên này tạo, kể cả khi lỗi. Không dừng dịch vụ có sẵn.
- Test trên instance giả lập riêng có sẵn với cả dev rỗng và có dữ liệu. Mô phỏng startup thất bại, tranh chấp cổng, process exit sớm, timeout và đường chạy thành công. Đo bằng proxy hoặc cơ chế độc lập, chứng minh **0 request ghi** tới instance có sẵn, kể cả Rules và namespace test. Đối chiếu snapshot dữ liệu và Rules, kiểm tra cả exit code. Không thử tình huống phá hủy trên môi trường người dùng.

### A2 · P3 — HTTP 502/503/504 sau khi ghi có thể bị báo chưa commit

Trong `scripts/firebase/import-seed-emulator.mjs`, xử lý cả PUT Rules và PATCH seed. Reviewer đã thấy giá thay đổi từ 777 thành 89000 sau PATCH nhưng proxy trả 504 khiến script báo `rejected_not_committed`. PUT Rules gặp lỗi tương tự.

- Phân biệt phản hồi từ chối rõ ràng như HTTP 400 hợp lệ từ Emulator với phản hồi trung gian chưa đủ kết luận. Với 502/503/504 không rõ kết quả, dùng `UNCERTAIN_WRITE_ERROR`, `seedWriteState=uncertain` và kiểm tra lại ba node khi có thể. Dữ liệu khớp seed chỉ chứng minh trạng thái hiện tại, không tự chứng minh request vừa rồi đã commit.
- Nếu PUT Rules chưa rõ kết quả, báo `rulesState=uncertain`, seed chưa gửi, dừng trước PATCH. Giữ đúng trạng thái khi PATCH thành công nhưng GET bị lỗi. Không tự rollback hoặc ghi lại mù quáng. Đồng bộ CLI và `docs/firebase-emulator-setup.md`.
- Dùng proxy với RTDB thật để kiểm tra cả hai khả năng cho từng mã lỗi và từng loại ghi, gồm lỗi trước khi chuyển tiếp và sau khi Emulator đã ghi. Đọc độc lập database và Rules để đối chiếu. Giữ test 400, socket drop, redirect, read-back lỗi hoặc sai JSON và import thành công.

### A3 · P3 — CLI subprocess bỏ qua URL kiểm thử

Sửa `scripts/firebase/tests/import-safety.test.mjs` và rà soát các subprocess tương tự. Truyền tường minh `--emulator-url TEST_EMULATOR_URL` hoặc URL proxy tương ứng cho acceptance CLI. Bảo đảm child process dùng đúng cấu hình `FOODAPP_TEST_EMULATOR_URL` và không tự quay về 9000.

- Kiểm tra argv thực tế của subprocess, chạy CLI hợp lệ qua proxy cổng khác 9000 và xác minh proxy thấy request. CLI/API nhận namespace dev phải bị chặn trước network với `TEST_NAMESPACE_GUARD_ERROR`. Chỉ đo 0 request ở ca bị chặn chưa chứng minh URL đúng.
- Chạy lại các test cũ và harness sau khi đã cô lập an toàn. Giữ atomic PATCH đúng ba node, giữ dữ liệu ngoài seed và quyền Guest/Customer/Admin.

## B. Triển khai Android theo schema mới

### B1. DTO, mapper và domain

- Dùng CodeGraph rà soát `FoodModel`, `CategoryModel`, `FoodRepositoryImpl`, `FoodRepository`, `FirebaseModule`, `RepositoryModule`, các ViewModel, `AppNavHost`, `Screen`, `FoodSelectionViewModel`, `ManagmentCart`, `TinyDB`, fake và test. Thay đổi đồng bộ tất cả caller.
- Tạo `CategoryDto`, `FoodDto`, `StoreSettingsDto` ở data layer. Map đầy đủ field đúng tên, kiểu, đơn vị và quy tắc trong schema. DTO phải deserialize được bằng Firebase Android SDK, kể cả release có R8. Đặc biệt xác minh `isActive`, `isAvailable`, `isFeatured`, `isAcceptingOrders` bằng snapshot thật có cả true và false, tránh sai tên getter/setter Kotlin.
- Tách mapper thuần có unit test và domain model bất biến. Domain không phụ thuộc Firebase, Android hoặc Compose. Dùng String cho id/categoryId, khớp key. Fallback về snapshot.key khi id thiếu hoặc trống. Xử lý tường minh id mâu thuẫn, category mồ côi, field sai kiểu hoặc thiếu bắt buộc. Không tạo món giá 0 hoặc có thể đặt sai, không để một bản ghi lỗi làm ứng dụng crash. Phân biệt dữ liệu rỗng với lỗi đọc hoặc toàn bộ dữ liệu sai schema.
- Dùng Long cho tiền VNĐ và timestamp mili giây. DTO giữ `rating: Double? = null`, `calories: Int? = null`. Phân biệt thiếu field với giá trị 0 hợp lệ, bảo toàn false. Không để field cũ như BestFood, Price USD, Title, Star, LocationsId hoặc numberInCart làm nguồn dữ liệu thực đơn mới.

### B2. Repository, listener và trạng thái

- Thay các truy vấn một lần trên field cũ bằng luồng dùng chung cho `Category`, `Foods`, `StoreSettings`. Theo plan, với `PublicStats/BestSelling` chỉ chuẩn bị luồng đọc dùng chung khi có consumer, chấp nhận node trống, không tự tạo số liệu hoặc triển khai nghiệp vụ thống kê. Không đồng nhất món nổi bật với bán chạy.
- Dùng `callbackFlow`, `addValueEventListener`, tháo đúng listener trong `awaitClose`, chia sẻ bằng `stateIn` và `SharingStarted.WhileSubscribed(5_000)` với scope Hilt phù hợp. Mỗi path tối đa một listener đang hoạt động giữa các consumer. Xử lý onCancelled, lỗi chuyển đổi, retry thực sự subscribe lại và hủy collector. Không dùng GlobalScope.
- Dùng combine và lọc cục bộ cho Home, danh mục, chi tiết và gợi ý. Hiển thị loading, empty, error, retry hợp lý. Không để dữ liệu món trước hiện nhầm khi đổi ID. Thu thập Flow theo lifecycle.
- Với seed chuẩn, xác minh 9 danh mục, 64 món gốc, 61 món hiển thị gồm 56 còn bán và 5 hết hàng, 3 món ẩn, 12 món nổi bật. Món ẩn không xuất hiện ở danh sách, gợi ý hay khi mở trực tiếp bằng id. Món hết hàng hiển thị nhãn “Hết hàng”, chặn thêm giỏ ở cả UI và logic. Món nổi bật phải active, available và featured. Gợi ý loại trừ món hiện tại. Không hardcode số lượng trong code nghiệp vụ.

### B3. UI, điều hướng và giỏ tạm

- Cập nhật Home, ItemList, FoodDetail và các component liên quan sang tiếng Việt, dùng string resources. Giữ bố cục và hành vi đã nghiệm thu. Dùng formatter VNĐ dùng chung, ví dụ `35.000 ₫`. Tính đơn giá, số lượng và thành tiền bằng số nguyên, không dùng Double cho tiền. Kiểm tra khi đổi locale thiết bị.
- Hỗ trợ ảnh `file:///android_asset/...` và HTTPS theo schema, giữ đúng hoa thường và mã hóa URI. Kiểm tra tên có khoảng trắng, %20, ñ, %C3%B1, dấu gạch nối. Có placeholder và fallback khi tải lỗi. Không dùng ảnh HTTP hoặc đường dẫn thoát thư mục.
- Điều hướng bằng `detail/{foodId}`, đọc id từ SavedStateHandle và tra cứu theo luồng repository. Danh sách dùng categoryId String. Bỏ phụ thuộc vào object đang chọn trong bộ nhớ và workaround tạm khi không còn caller. Kiểm tra back stack Home → danh mục → chi tiết → món gợi ý, thao tác nhanh, đổi món, quay lại, xoay màn hình và khôi phục sau process death. Khi món bị xóa, bị ẩn hoặc hết hàng lúc đang mở, cập nhật UI và chặn thao tác sai.
- Tách số lượng khỏi FoodModel. Giữ luồng thêm giỏ hiện có hoạt động, gộp theo id ổn định, không theo tên. Kiểm tra mọi đường đọc và ghi `CartList`. Dùng cách tương thích tạm như key có phiên bản cho giỏ mới và bỏ qua dữ liệu thử nghiệm cũ không tương thích. Không diễn giải USD thành VNĐ, không xóa toàn bộ SharedPreferences, không crash khi JSON cũ/hỏng. Test mở lại app và thêm món sau nâng cấp. Chưa xóa TinyDB/ManagmentCart hoặc chuyển sang Room.

### B4. Kết nối Firebase Emulator cho Android

- Cấu hình qua Hilt ở `FirebaseModule`. Debug dùng đúng namespace `demo-uilovefoodapp-default-rtdb` trên Emulator dành riêng cho app, gọi `useEmulator` trước reference/listener đầu tiên. AVD dùng `10.0.2.2`, thiết bị USB có thể dùng `127.0.0.1` với adb reverse. Cho phép cấu hình port thực tế, mặc định 9000 khi khả dụng. Tách với cổng tạm của harness A.
- Chỉ cho phép cleartext tới địa chỉ local cần thiết trong debug. Không bật cleartext toàn app. Debug không fallback về production khi mất kết nối. Release giữ cấu hình Firebase hiện hành, không gọi useEmulator hay chứa cấu hình cleartext debug. Kiểm tra merged manifests và APK.
- Production vẫn dùng schema cũ. Không import, deploy hoặc chạy thử trên production. Ghi rõ điều kiện phát hành và kế hoạch chuyển schema đồng bộ sau này. Release build thành công không đồng nghĩa đã xác minh tương thích dữ liệu production.

## C. Kiểm thử, bằng chứng và báo cáo

### C1. Chạy thật và giữ coverage cũ

Chạy các lệnh dưới đây với URL, port và thiết bị phù hợp. Chỉ chạy harness sau khi đã sửa A1. Dùng namespace test riêng cho kiểm thử tự động. Seed app debug chủ động trên instance riêng, tránh đụng development hiện hữu.

```powershell
node scripts/firebase/validate-seed.mjs --self-test
node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url <URL_TEST>
node --test scripts/firebase/tests/*.test.mjs
node scripts/firebase/verify-review-findings.mjs
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue
.\gradlew.bat :app:connectedDebugAndroidTest
```

- Đặt `FOODAPP_TEST_EMULATOR_URL` đúng URL trước khi chạy Node tests, chạy regression hai lần trên cùng Emulator. Baseline lần trước gồm 23 validator, 18 acceptance, 31 Node tests, 8 scenario harness, 26 JVM tests, 4 instrumented tests, lint 0 errors và 35 warnings. Giữ coverage tương đương khi thay test cũ gắn với API đã bỏ. Bổ sung test mới, giải thích thay đổi số lượng, không hạ assertion hoặc đếm trùng.
- Test mapper, Firebase SDK deserialization, các giá trị thiếu/0/false, id fallback và sai lệch, tiền VNĐ, lọc danh mục và trạng thái món, store settings, error/retry, số listener, hủy đăng ký, chi tiết theo id, giỏ legacy và các lỗi A1–A3. Có integration test đọc dữ liệu RTDB thật qua Android SDK. Không dùng toàn mock để kết luận tích hợp thành công.
- Chạy app debug trên hai AVD hoặc hai thiết bị thử nghiệm nếu môi trường hỗ trợ. Chủ động kiểm tra và khởi động AVD khả dụng bằng Android CLI. Thử TC28 với cùng instance app, đối chiếu tên, giá, ảnh asset đặc biệt và HTTPS bằng fixture an toàn. Thay đổi giá, cờ còn hàng, ẩn món và cấu hình quán trên dữ liệu tạm, xác minh tự cập nhật trên cả hai máy. Khôi phục fixture sau kiểm thử. Kiểm tra logcat cho lỗi ClassMapper, crash, permission denied bất thường.
- Thử TC18 với màn chi tiết đang mở, đưa app xuống nền, kết thúc tiến trình thử nghiệm rồi khôi phục qua Recents. Xác minh id, nội dung và back stack. Phân biệt process death với recreate Activity. Kiểm tra debug khi Emulator ngắt và kết nối lại.
- Lưu ảnh chụp các luồng chính trong `docs/asset-review/task-03-2/`, có tên file và chú thích thiết bị, tình huống. Nếu chỉ có một thiết bị hoặc thiếu điều kiện thử, ghi PARTIAL/BLOCKED cho phần còn thiếu. Không ghi PASS cho test chưa chạy.

### C2. File bàn giao bắt buộc

Tạo `docs/task-03-2-android-firebase-integration-report.md` bằng tiếng Việt UTF-8. Báo cáo phải đủ để reviewer có thể tái hiện độc lập.

1. Tóm tắt kết quả A1–A3, B1–B4, TC18, TC28. Ghi PASS, FAIL, PARTIAL, BLOCKED hoặc NOT RUN theo bằng chứng.
2. Git HEAD, phạm vi thay đổi, file mới/sửa/xóa kể cả untracked, function và dòng liên quan, callers từ CodeGraph, phân biệt thay đổi có sẵn. Không dựa riêng vào git diff khi file chưa track.
3. Mỗi lỗi A ghi nguyên nhân, cách tái hiện, bằng chứng trước/sau, URL/port, exit code, số request ghi, snapshot hoặc hash và trạng thái thực tế của Rules/seed. Liên kết đến regression test.
4. Sơ đồ luồng Firebase → DTO → mapper → domain → repository → ViewModel → UI. Bảng field cũ/mới, kiểu và fallback, xử lý giỏ cũ, listener, retry, điều hướng và khôi phục tiến trình.
5. Cách chạy lại từ máy sạch, cấu hình debug/release, cách seed đúng namespace và cách kiểm tra không truy cập production. Cập nhật `docs/firebase-emulator-setup.md` cho phù hợp.
6. Phiên bản môi trường, Android CLI, Android Skills đã thực sự dùng, lệnh thực tế, exit code, output chính, số lượng test theo nhóm, kiểm tra APK, lint và so sánh baseline. Ghi cả lỗi đã gặp và cách xử lý.
7. Bảng expected/actual trên từng thiết bị, ảnh minh chứng tương đối trong Markdown, kết quả kiểm thử đồng bộ và process death. Ghi rõ phần dùng mock, proxy, RTDB thật hoặc Android SDK thật.
8. Tồn đọng theo mức độ, rủi ro phát hành khi production còn schema cũ, các quyết định ngoài hướng dẫn và đề xuất bước tiếp theo. Không tự nghiệm thu khi thiếu bằng chứng.

Cuối cùng tự review toàn bộ thay đổi, chạy lại test bị ảnh hưởng sau lần sửa cuối, kiểm tra file tạm và dừng đúng tiến trình do mình tạo. Trả lời ngắn bằng tiếng Việt kèm kết quả, blocker và đường dẫn tuyệt đối đến báo cáo. Dừng để chờ independent code review.
