# Task 3.2.2 — Sửa cleanup của Firebase harness và cảnh báo StoreSettings khi quay lại màn hình

Bạn là Antigravity. Hãy trực tiếp sửa hai phát hiện từ review độc lập Task 3.2.1 trong `C:\BACKUP\IdeaProjects\UILoveFoodApp`, bổ sung regression test, format code, kiểm thử lại và viết báo cáo tiếng Việt tại **`docs/task-03-2-2-review-fixes-report.md`**. Các mã P2-01 và P3-01 dưới đây thuộc vòng review mới. Chưa triển khai Task 4.

**Ưu tiên an toàn. Trước khi cô lập đường dừng tiến trình, không chạy bộ Node test hiện tại, test harness-isolation hay verify-review-findings.mjs.** Harness có thể chạy lại chính các test dùng PID giả. Chỉ tái hiện lỗi cũ bằng cơ chế chặn lệnh hệ điều hành trước khi nạp module. Nếu chưa bảo đảm chặn được, dùng phân tích tĩnh cho bước trước sửa.

## 1. Chuẩn bị

- Đọc `AGENTS.md`. Dùng CodeGraph `codegraph_explore` trước khi khám phá source, luôn truyền `projectPath` tuyệt đối là `C:/BACKUP/IdeaProjects/UILoveFoodApp`. Kiểm tra callers và ảnh hưởng tới test. Nếu CodeGraph lỗi, tuân thủ AGENTS.md.
- Đọc `docs/task-03-2-1-antigravity-prompt.md`, `docs/task-03-2-1-review-fixes-report.md`, `docs/firebase-emulator-setup.md` và `docs/foodapp-development-plan.md`. Ghi HEAD, Git status và mốc nội dung trước sửa, gồm cả file untracked. Bảo toàn thay đổi có sẵn.
- **Bắt buộc dùng Android CLI và Android Skills.** Chạy `android info`, `android skills list`, `android skills find testing`, `android skills find firebase`, `android sdk list`, `android emulator list`. Đọc và áp dụng SKILL.md của `android-cli`, `testing-setup` nếu có và các skill phù hợp. Dùng `android layout` và `android screen capture` để kiểm tra UI, mở xem ảnh. Ghi công cụ, skill và cách áp dụng trong báo cáo.
- Chỉ dùng RTDB Emulator thật do phiên này tạo trên loopback, dữ liệu giả và AVD tạm. Tách instance Android đã seed khỏi harness và bộ Node. Không ghi vào Emulator có sẵn, không kết nối production, deploy, đổi Rules chính thức, seed, schema, backup hay google-services.json. Không tự commit, push hoặc xóa thay đổi của người dùng.

## 2. P2-01 — Ngăn test giả dừng tiến trình thật

Kiểm tra `scripts/firebase/harness-lifecycle.mjs`, `scripts/firebase/tests/harness-isolation.test.mjs`, `scripts/firebase/verify-review-findings.mjs` và mọi caller truyền `spawnImpl`.

Reviewer chặn lời gọi hệ điều hành và ghi nhận cả 7 test vẫn PASS dù cleanup định chạy `taskkill /PID ... /T /F` với PID 55502, 55503, 55601, 55602, 55603 và hai lần với 55604. Các PID này chỉ thuộc EventEmitter giả. Tuyệt đối không chạy các lệnh đó để tái hiện.

### Yêu cầu sửa

- Ghép logic tạo process với logic dừng process tương ứng. Có thể inject `killProcessTreeImpl` hoặc dùng một adapter quản lý cả hai thao tác. Khi dùng fake spawn mà quên truyền fake cleanup, phải chặn an toàn trước khi có thể gọi lệnh thật. Không dựa vào danh sách PID cố định, chọn PID lớn hơn hoặc giả định PID đang trống.
- Rà toàn bộ test cũ và mới. Test giả phải dùng spy ghi nhận cleanup. Che phủ startup lỗi, timeout, mất quyền sở hữu sau startup, dừng bình thường, gọi stop hai lần, child đã exit và ngoại lệ giữa phiên. Kiểm tra dọn thư mục tạm, đúng đối tượng và số lần dừng.
- Bổ sung test có thể chạy lại, chặn và đếm tại ranh giới gọi hệ điều hành. Xác nhận **0 lần yêu cầu dừng process thật** từ các ca mock, bao gồm đường Windows và POSIX. Test phải phát hiện nếu ai đó nối lại cleanup thật. Không để spy nuốt lỗi rồi vẫn báo PASS.
- Chạy riêng vòng đời Emulator thật với cơ chế mặc định. Chứng minh chỉ dừng tiến trình do phiên tạo, tài nguyên đã giải phóng. Giữ guard Hub, port, DB PID ban đầu, quan hệ tiến trình trước ghi/handoff và 0 request ghi sau khi mất quyền sở hữu. Không dừng tiến trình dựa riêng vào số cổng.

## 3. P3-01 — Giữ cảnh báo tạm ngừng khi collector đăng ký lại

Kiểm tra `StoreSettingsUiState.kt`, `HomeViewModel.kt`, `FoodDetailViewModel.kt`, `FoodRepository.kt` và `FoodRepositoryImpl.kt`. Hiện hai ViewModel đọc `lastKnownStoreSettings` khi khởi tạo. Sau khi `WhileSubscribed(5000)` dừng upstream, `runningFold` có thể bắt đầu lại bằng giá trị cũ.

### Tái hiện trên cả Pixel_7a API 35 và Pixel_8_Pro API 36

1. Mở Home khi quán nhận đơn. Vào Pizza → Margherita, tăng số lượng lên 2, đợi trên 5 giây để Home ngừng collect. Giữ app ở foreground.
2. Đặt `isAcceptingOrders=false`, chờ thấy cảnh báo. Sau đó đặt `shippingFeeVnd="oops"`. Detail phải hiển thị trạng thái tạm ngừng có thể đã cũ, lỗi cấu hình và nút Thử lại.
3. Back hai lần về Home trong khi cấu hình vẫn sai. Lỗi hiện tại trên cả hai AVD là Home chỉ còn lỗi và nút Thử lại, mất cảnh báo tạm ngừng.
4. Thử thêm trên từng màn hình bằng cách đưa app xuống nền 8 giây, mở lại khi PID giữ nguyên. Ghi PID trước/sau. Tách trường hợp mất kết nối RTDB hoặc process death khỏi ca kiểm tra lifecycle.
5. Khôi phục phí 15000 khi quán vẫn đóng rồi chuyển sang mở. Kiểm tra cả trường hợp ngược lại khi trạng thái tốt gần nhất đã đổi từ đóng sang mở trong lúc màn hình ngừng collect.

### Tiêu chí nghiệm thu

- Khi đăng ký lại, đọc trạng thái tốt mới nhất từ repository, hoặc giữ thông tin này trong trạng thái dùng chung. Tránh chụp cố định giá trị lúc tạo ViewModel. Giữ chính sách dừng listener sau timeout, không chuyển sang thu thập vĩnh viễn.
- Khi lỗi và trạng thái tốt gần nhất là đóng, cả hai màn hình phải giữ cảnh báo có thể đã cũ. Nếu đã mở lại hoặc nhận Empty hợp lệ thì không hiện cảnh báo đóng cũ. Không suy diễn quán đang mở, không hiện phí hay ưu đãi chưa xác minh khi lỗi.
- Retry riêng chỉ gọi `retryStoreSettings()`. Không tự retry khi recompose, không nhân đôi listener, không reset món, số lượng hay back stack. Không thay đổi chính sách cho khách chuẩn bị giỏ khi quán tạm đóng.
- Thêm JVM test cho **cả hai ViewModel** với cùng instance, hủy collector cuối, dùng thời gian ảo vượt 5000 ms, thay đổi trạng thái khi ngừng collect rồi đăng ký lại. Bao phủ cả lỗi đã có trước lúc dừng và lỗi phát sinh khi màn hình vắng mặt. Thêm Compose/navigation test và đối chiếu UI thật trên hai AVD. Ghi nguồn bằng chứng khi đếm retry và listener.

## 4. Format và kiểm thử cuối

Sau khi sửa xong, **format đúng phạm vi thay đổi** bằng ktfmt 0.54 Kotlin language style, Prettier 3.6.2 với print width 110 và trailing comma es5, google-java-format AOSP nếu sửa Java. Kiểm tra dry-run/check từng file kể cả untracked. Không thêm plugin build chỉ để format. Nếu còn sửa tiếp, format và kiểm thử lại phần bị ảnh hưởng.

Chỉ sau khi xác minh test giả đã an toàn, chạy tối thiểu các lệnh dưới đây. Thay placeholder bằng URL instance test đã xác minh. Seed riêng instance Android, truyền `-PfirebaseEmulatorPort=<PORT_ANDROID>` cho các lệnh Gradle nếu dùng cổng khác 9000.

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

- Baseline gồm 23 validator, 18 acceptance, 40 Node mỗi lượt, 8 harness, 42 JVM, 12 instrumented mỗi AVD, lint 0 errors và 35 warnings. Giữ coverage cũ, thêm regression test và báo số thực tế.
- Kiểm tra lại giá lẻ 81234.75 bị chặn, giỏ không đổi, node scalar khác node thiếu, TC18 qua HOME → am kill → Recents và TC28 cập nhật realtime. Xác minh kết nối trước khi test. Nếu lỗi mạng, ghi rõ lần thất bại và kết quả chạy lại.
- Cô lập namespace hoặc điều phối fixture trên hai AVD. Khôi phục dữ liệu trong finally, đối chiếu deep-equal với seed gốc và dọn đúng tài nguyên của phiên. Lưu ảnh liên quan tại `docs/asset-review/task-03-2-2/`.

## 5. Bàn giao

Viết **`docs/task-03-2-2-review-fixes-report.md`** bằng tiếng Việt UTF-8. Ghi từng phát hiện, nguyên nhân, file/hàm/dòng sau format, thay đổi so với mốc đầu phiên, cách tái hiện và bằng chứng trước/sau. Đính kèm bảng cleanup giả và thật, số lần gọi dừng OS, PID, trạng thái UI từng bước, liên kết ảnh, test mới, lệnh thực tế, exit code, số test từng máy và kết quả format.

Phân biệt kết quả mock, SDK thật và quan sát UI. Ghi PARTIAL, BLOCKED hoặc NOT RUN cho phần chưa xác minh. Nêu rủi ro còn lại và đánh giá riêng khả năng chuyển sang Task 4 với khả năng phát hành production. Trả lời cuối ngắn gọn kèm đường dẫn tuyệt đối tới báo cáo. Dừng để Codex review độc lập.
