# Task 3.2.3 — Khôi phục kết nối Firebase, bảo vệ giỏ hàng và dọn Emulator khi có lỗi

Bạn là Antigravity. Hãy trực tiếp triển khai ba bản sửa dưới đây trong `C:\BACKUP\IdeaProjects\UILoveFoodApp`. Bổ sung regression test, format code, chạy kiểm thử sau format và viết báo cáo tiếng Việt tại **`docs/task-03-2-3-review-fixes-report.md`**. Các mã lỗi trong tài liệu này thuộc vòng review Task 3.2.2. Chưa triển khai Task 4.

## 1. Chuẩn bị và giới hạn

- Đọc `AGENTS.md`. Trước khi khám phá source, dùng CodeGraph `codegraph_explore` với `projectPath` tuyệt đối là `C:/BACKUP/IdeaProjects/UILoveFoodApp`. Kiểm tra callers, luồng dữ liệu và ảnh hưởng đến test. Nếu CodeGraph lỗi, tuân thủ AGENTS.md.
- Đọc `docs/task-03-2-2-antigravity-prompt.md`, `docs/task-03-2-2-review-fixes-report.md` (đặc biệt mục 9–10), `docs/task-03-2-antigravity-prompt.md`, `docs/firebase-emulator-setup.md`, `docs/firebase-data-schema.md` và `docs/foodapp-development-plan.md`. Ghi HEAD, Git status và mốc nội dung file trước sửa, gồm cả untracked. Bảo toàn thay đổi có sẵn.
- **Bắt buộc dùng Android CLI và Android Skills.** Chạy `android info`, `android skills list`, `android skills find testing`, `android skills find firebase`, `android sdk list`, `android emulator list`. Đọc và áp dụng SKILL.md của `android-cli`, `testing-setup` nếu có và các skill phù hợp. Dùng `android layout`, `android screen capture`, `android analyze` theo phiên bản cài đặt. Mở xem ảnh. Ghi rõ công cụ, skill và cách áp dụng.
- Dùng RTDB Emulator thật trên loopback, dữ liệu giả và hai AVD tạm. Tách instance Android đã seed khỏi bộ Node và harness. Chỉ thay đổi tài nguyên do phiên này tạo. Không ghi vào Emulator sẵn có, không thay mạng máy chủ, không kết nối Firebase production, không deploy, không đổi seed chuẩn, Rules chính thức, schema, backup hoặc `google-services.json`.
- Giữ MVVM/Hilt và giỏ tạm `CartList_v2`. Chưa làm Room, Auth, Checkout hoặc Admin. Không tự commit, push, reset hay xóa thay đổi của người dùng.

## 2. P2-01 — Chặn thêm món bằng dữ liệu cũ và phục hồi realtime

Xem `FoodRepositoryImpl.observeNode`, `FoodRepository`, cấu hình Firebase, lifecycle, `HomeViewModel`, `FoodDetailViewModel.currentOrderableFood`, `FoodDetailRoute`, `ManagmentCart.insertItem` và mọi đường thêm món. Xác định nguyên nhân bằng log trước khi chọn giải pháp. Chưa có đủ bằng chứng để quy mọi trường hợp cho hệ điều hành.

### Kịch bản reviewer đã tái hiện trên Pixel_7a API 35 và Pixel_8_Pro API 36

1. Mở Pizza → Margherita (`food_001`), chọn 2 phần, giá 89.000 ₫, tổng 178.000 ₫. Ghi PID và nội dung giỏ ban đầu.
2. Đặt `StoreSettings/isAcceptingOrders=false`, đợi cảnh báo, rồi đặt `shippingFeeVnd="oops"`. Đưa app xuống nền bằng HOME trong 8 giây và mở lại, giữ nguyên PID. Đo thời gian riêng cho mỗi máy.
3. Khôi phục cấu hình hợp lệ với phí 15000 và quán mở. Nếu còn lỗi, bấm Thử lại. Reviewer ghi nhận timeout tại `/StoreSettings` sau 10000 ms.
4. Đặt `Foods/food_001/isAvailable=false`, đọc lại trực tiếp từ RTDB, chờ trên 10 giây rồi thử thêm món. Trước sửa, cả hai máy vẫn ghi `food_001`, `unitPriceVnd=89000`, `quantity=2` vào giỏ trống trong khi máy chủ vẫn trả false.
5. Lặp lại với giỏ đã có món. Thử thêm lúc vừa trở lại foreground, trong khi đồng bộ, sau timeout và sau khi phục hồi. Tách ca mất kết nối khỏi ca chỉ sai schema StoreSettings.

### Yêu cầu triển khai và nghiệm thu

- Phân biệt khả năng kết nối RTDB, dữ liệu menu đã xác minh và lỗi cấu hình riêng. Khi mất kết nối hoặc cần đồng bộ lại, vẫn cho xem dữ liệu cũ nếu phù hợp, hiện thông báo tiếng Việt và cho thử lại. Chặn thêm giỏ ở UI và tại đường xử lý trước khi ghi nếu chưa xác minh được món. Chứng minh cách phân biệt dữ liệu từ cache với dữ liệu mới. Chỉ thấy mạng hoạt động, `.info/connected=true`, snapshot cache hoặc `StateFlow.Success` cũ đều chưa đủ làm bằng chứng món còn bán.
- Xử lý cả trường hợp socket không còn cập nhật nhưng UI vẫn giữ Success. Khi mạng và RTDB hoạt động trở lại, phải nhận được các thay đổi mới trên cùng PID. Giới hạn thời gian chờ, tránh retry vô hạn, reconnect khi recompose, nhân đôi listener hoặc để callback cũ ghi đè phiên mới. Nếu can thiệp kết nối Firebase dùng chung, giải thích ảnh hưởng lên các listener khác.
- Không ghi giỏ khi món hết hàng, bị ẩn, bị xóa hoặc giá sai kiểu. Nếu giá thay đổi, cập nhật giá và tổng tiền trước khi người dùng thêm. Không tự thực hiện lại cú nhấn đã bị chặn khi kết nối phục hồi. Tránh ghi trùng khi nhấn nhanh giữa lúc xác minh.
- Giữ nguyên hành vi cho phép chuẩn bị giỏ khi quán tạm đóng hoặc chỉ StoreSettings lỗi mà menu vẫn được xác minh. Retry cấu hình riêng không làm mất món, số lượng, back stack hay cảnh báo tạm ngừng gần nhất.
- Thêm test JVM, Compose và Firebase Android SDK thật. Kiểm tra nền 8 giây, nền trên 10 giây, mất kết nối có kiểm soát rồi nối lại, và tình huống không có thay đổi dữ liệu khi reconnect. Nếu AVD không tái hiện tự nhiên, tạo điều kiện ngắt kết nối xác định trên môi trường test riêng và ghi rõ cách làm. Không dùng restart app, xóa giỏ hay seed lại giữa ca làm bằng chứng phục hồi.
- Đối chiếu trước/sau qua giá trị RTDB, UI, log, PID và `CartList_v2`. Kiểm tra cả giỏ trống lẫn giỏ đã có món, không thêm hoặc tăng số lượng sai. Sau khi khôi phục món hợp lệ, bấm thêm một lần và xác nhận chỉ ghi đúng một lần. Không đánh dấu PASS chỉ vì cảnh báo cũ còn hiển thị.

## 3. P3-01 — Dọn Emulator thật khi test thất bại

Xem test `P2-01-04` tại `scripts/firebase/tests/harness-isolation.test.mjs` khoảng dòng 972–986. Reviewer mô phỏng `handle.assertStillOwned()` ném lỗi sau startup và ghi nhận `stop calls = 0`.

- Đăng ký cleanup ngay sau khi nhận handle bằng `try/finally` hoặc cơ chế tương đương. Bảo đảm mọi assertion, lỗi Hub, ngoại lệ giữa phiên đều đi qua cleanup. Giữ kiểm tra stop hai lần an toàn và giữ nguyên nguyên nhân ban đầu nếu cleanup cũng lỗi.
- Bổ sung regression test chạy qua chính đường xử lý này. Chủ động làm assertion hoặc kiểm tra ownership thất bại sau startup, ghi số lần cleanup và xác nhận tài nguyên được giải phóng. Không để test cố ý thất bại làm hỏng suite.
- Chạy riêng với Emulator thật do phiên tạo. Kiểm tra PID đã thoát, cổng DB/Hub được giải phóng, thư mục tạm được dọn và instance khác không bị ảnh hưởng. Không dừng tiến trình dựa riêng vào số cổng hoặc PID do Hub thay thế báo về.

## 4. P3-02 — Xử lý lỗi dừng tiến trình và cấu hình adapter

Xem `killProcessTree`, `resolveProcessAdapter`, `cleanupAttempt` trong `scripts/firebase/harness-lifecycle.mjs`. Khi giả lập `taskkill` trả status 1 và EACCES, reviewer thấy `stop()` vẫn resolve hai lần, thư mục bị xóa và dịch vụ giả còn lắng nghe.

- Kiểm tra `error`, `status`, `signal` và xác nhận tiến trình sở hữu đã thoát với thời hạn rõ ràng. Phân biệt child đã thoát với lỗi dừng thật. Tránh coi chờ cố định 350 ms là bằng chứng thành công. Khi thất bại, trả lỗi rõ ràng, CLI thoát khác 0 và giữ thông tin cần thiết để xử lý tài nguyên còn lại.
- Xử lý stop đồng thời, stop lặp, lỗi cleanup và retry an toàn. Không đánh dấu đã dừng trước khi xác minh xong. Không thử dừng PID có thể đã được tái sử dụng nếu chưa xác minh quyền sở hữu.
- Kiểm tra kiểu và cặp spawn/cleanup trước khi tạo tài nguyên. Chặn cấu hình thiếu, sai kiểu, mâu thuẫn hoặc ghép spawn mặc định với cleanup giả và ngược lại. Rà cả `processAdapter`, `spawnImpl`, `killProcessTreeImpl`. Giữ adapter mặc định hoạt động.
- Giữ guard Hub, port, DB PID, quan hệ tiến trình và kiểm tra trước thao tác ghi/handoff. Test giả phải chặn tại ranh giới OS trước khi nạp code có thể gọi dừng thật. Tuyệt đối không dùng PID giả với lệnh dừng thật. Mô phỏng EACCES, status khác 0, child đã thoát, tiến trình chưa thoát sau timeout và cấu hình adapter sai. Xác nhận 0 lần gọi OS thật từ test giả và 0 lần spawn khi cấu hình sai.

## 5. Format và kiểm thử cuối

**Bắt buộc format sau khi sửa xong.** Chỉ format file hoặc phần thuộc task. Dùng ktfmt 0.54 Kotlin language style, Prettier 3.6.2 với print width 110 và trailing comma es5, google-java-format AOSP nếu sửa Java. Kiểm tra dry-run/check cả file untracked. Không thêm plugin build chỉ để format. Nếu sửa tiếp, format và test lại phần bị ảnh hưởng.

Sau khi xác minh cleanup giả an toàn, chạy tối thiểu các lệnh dưới đây. Thay placeholder bằng URL instance test đã xác minh. Seed riêng instance Android, truyền `-PfirebaseEmulatorPort=<PORT_ANDROID>` khi khác 9000.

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

- Baseline Task 3.2.2 gồm 23 validator, 18 acceptance, 44 Node mỗi lượt, 8 harness, 47 JVM, 13 instrumented mỗi AVD, lint 0 errors và 35 warnings. Giữ coverage cũ, bổ sung test mới và ghi số thực tế.
- Chạy lại Home → Detail → Home sau hơn 5 giây theo cả hai chiều đóng/mở quán. Kiểm tra giá lẻ 81234.75, node scalar và node thiếu, TC28 realtime giá/ảnh/hết hàng/ẩn món, TC18 process death qua HOME → am kill → Recents. TC18 phải đổi PID, ca reconnect phải giữ nguyên PID.
- Cô lập hoặc điều phối fixture giữa hai AVD. Khôi phục trong finally, so sánh deep-equal với seed chuẩn và dọn đúng tài nguyên do phiên tạo. Kiểm tra debug chỉ dùng Emulator, release không bật cleartext debug. Lưu ảnh liên quan tại `docs/asset-review/task-03-2-3/`.

## 6. Báo cáo bàn giao

Viết **`docs/task-03-2-3-review-fixes-report.md`** bằng tiếng Việt UTF-8. Không ghi đè báo cáo cũ. Báo cáo cần có các mục sau.

1. Kết quả từng mã P2-01, P3-01, P3-02, nguyên nhân, file/hàm/dòng sau format, thay đổi so với mốc đầu phiên và ảnh hưởng qua CodeGraph.
2. Bảng theo từng AVD với PID, thời gian nền, trạng thái kết nối, giá trị RTDB, UI, giỏ trước/sau, số lần retry/listener và bằng chứng nhận cập nhật mới trên cùng PID. Đính kèm ảnh bằng liên kết tương đối.
3. Bảng test cleanup giả và thật, lỗi giả lập, số lần gọi OS, trạng thái process/cổng/thư mục trước và sau. Ghi rõ phần mô phỏng và phần chạy thật.
4. Lệnh thực tế, Android CLI, Android Skills, exit code, kết quả format và từng bộ test sau format. Giữ thông tin các lần thất bại và cách khắc phục. Ghi PARTIAL, BLOCKED hoặc NOT RUN cho phần chưa xác minh.
5. Hướng dẫn chạy lại, rủi ro còn lại, xác nhận khôi phục seed và dọn tài nguyên. Đánh giá riêng khả năng bắt đầu Task 4 và phát hành production.

Trả lời cuối ngắn gọn bằng tiếng Việt, kèm đường dẫn tuyệt đối tới báo cáo. Dừng để Codex review độc lập trước Task 4.
