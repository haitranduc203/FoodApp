# Task 3.2.1 — Sửa lỗi dữ liệu Android và kiểm tra quyền sở hữu Firebase Emulator

Bạn là Antigravity, trực tiếp triển khai trong `C:\BACKUP\IdeaProjects\UILoveFoodApp`. Hãy sửa đủ 4 phát hiện của independent review Task 3.2, bổ sung regression tests, format code, chạy lại kiểm thử sau format và viết báo cáo tiếng Việt. Không dừng ở bước lập kế hoạch. Chưa triển khai Task 4.

**Báo cáo bắt buộc** tại `docs/task-03-2-1-review-fixes-report.md`. Không ghi đè báo cáo cũ.

## 1. Chuẩn bị và giới hạn

- Đọc `AGENTS.md`. Trước khi khám phá source, dùng CodeGraph `codegraph_explore` với `projectPath` tuyệt đối là `C:\BACKUP\IdeaProjects\UILoveFoodApp`. Kiểm tra callers, luồng dữ liệu và ảnh hưởng đến tests. Nếu CodeGraph lỗi, tuân thủ AGENTS.md.
- Đọc `docs/task-03-2-antigravity-prompt.md`, `docs/task-03-2-android-firebase-integration-report.md`, `docs/firebase-data-schema.md`, `docs/firebase-emulator-setup.md`, `docs/foodapp-development-plan.md` và seed hiện hành. Các lỗi dưới đây đã được reviewer tái hiện sau khi Task 3.2 báo PASS.
- Ghi HEAD, Git status và danh sách file liên quan ban đầu, kể cả untracked. Lưu mốc so sánh nội dung các file cần chỉnh để phân biệt thay đổi của task này. Giữ nguyên phần người dùng đã sửa và phần format trước đó.
- **Bắt buộc dùng Android CLI và Android Skills.** Chạy `android info`, `android skills list`, `android skills find testing`, `android skills find firebase`, `android sdk list`, `android emulator list`. Đọc và áp dụng SKILL.md của `android-cli`, `testing-setup` nếu có và các skill phù hợp. Dùng `android layout`, `android screen capture` và `android analyze` theo cú pháp phiên bản cài đặt. Xem trực tiếp ảnh chụp. Ghi lại skill, đường dẫn, cách áp dụng, lệnh và kết quả. Nếu công cụ bắt buộc bị thiếu, ghi rõ giới hạn và tiếp tục phần độc lập.
- Dùng Firebase CLI, Node.js, Java, Gradle Wrapper, ADB và RTDB Emulator thật. Chỉ thử trên instance tạm do phiên này sở hữu, dùng dữ liệu giả. Dành instance riêng cho Android debug và tách biệt với harness. Không ghi vào development Emulator có sẵn, không kết nối production khi test, không deploy, không đổi Rules chính thức, seed, schema, ảnh, `google-services.json` hay backup.
- Không thay TinyDB bằng Room, không triển khai checkout, Auth hoặc Admin. Không tự commit, push, xóa thay đổi người dùng hoặc dừng tiến trình theo cổng. Không lưu token hay thông tin cá nhân trong report.

## 2. Sửa đủ 4 vấn đề

Với mỗi vấn đề, viết test phát hiện đúng lỗi trước khi sửa nếu có thể tái hiện an toàn. Sau khi sửa, chứng minh test qua và kiểm tra hành vi ở lớp gọi thực tế. Không làm yếu assertion, không sửa seed chuẩn để che lỗi.

### P2-01 — Firebase SDK cắt phần lẻ của giá trước khi mapper kiểm tra

Xem `FoodRepositoryImpl.parseFoodsSnapshot`, `parseStoreSettingsSnapshot`, `FoodDto`, `StoreSettingsDto`, `FoodMenuMapper` và đường thêm giỏ từ Food Detail tới `ManagmentCart`.

**Tái hiện** trên RTDB riêng bằng cách đặt `Foods/food_001/priceVnd = 81234.75`. Cả Pixel 7a và Pixel 8 Pro hiển thị 81.234 ₫. Reviewer nhấn thêm giỏ và đọc được `unitPriceVnd = 81234` trong `CartList_v2`.

- Kiểm tra giá trị gốc từ snapshot trước khi SDK ép kiểu mất dữ liệu. Không chỉ kiểm tra DTO đã có kiểu Long/Int. Ưu tiên helper dùng chung có thể unit test.
- Kiểm tra các trường tiền `priceVnd`, `shippingFeeVnd`, `freeShippingThresholdVnd`, `minimumOrderVnd` và các số nguyên `preparationTimeMinutes`, `calories`, `estimatedPreparationMinutes`, `createdAt`, `updatedAt` theo schema. Kiểm tra đúng kiểu, hữu hạn, nguyên chính xác và phạm vi đích trước khi chuyển đổi. Không làm tròn, cắt, ép chuỗi số, clamp hay tự gán giá mặc định. Không chuyển mọi Long qua Double làm mất độ chính xác.
- Giá món phải dương. Giữ các giá trị 0 hợp lệ của phí, ngưỡng, calories và rating. Cho phép rating hợp lệ có phần lẻ. Giữ phân biệt trường optional bị thiếu với số 0 và Boolean false. Ghi rõ chính sách đối với số thực biểu diễn chính xác giá trị nguyên.
- Bỏ qua riêng món sai trong tập còn bản ghi tốt. Nếu tất cả sai, trả Error. Khi giá món đang mở chuyển từ hợp lệ sang sai, không cho thêm bằng giá cũ hoặc giá đã bị cắt. Khi sửa dữ liệu hợp lệ, UI tự phục hồi mà không tạo listener trùng.
- Unit test các biên kiểu số, số lẻ, chuỗi, Boolean, null, âm, 0, ngoài phạm vi. Integration test qua **Firebase Android SDK thật** với 81234.75 và ít nhất một trường tiền StoreSettings sai. Kiểm tra UI và đọc giỏ trước/sau để chứng minh không thêm mới hoặc tăng số lượng món sai. Khôi phục 89000 và kiểm tra thêm giỏ bình thường. Không sửa hoặc xóa giỏ cũ chỉ để test đạt.

### P3-01 — Nhầm node sai cấu trúc với thực đơn rỗng

Xem `FoodRepositoryImpl.parseCategoriesSnapshot` và `parseFoodsSnapshot`. Khi reviewer đặt `Foods` thành chuỗi `invalid schema`, Home hiển thị “Hiện chưa có món nổi bật”.

| Dữ liệu thực tế | Kết quả mong đợi |
|---|---|
| Node không tồn tại, RTDB trả null | Success danh sách rỗng, UI Empty |
| Node tồn tại nhưng là chuỗi, số hoặc Boolean | SchemaMappingException hoặc lỗi tương đương, UI Error và Thử lại |
| Có child hợp lệ lẫn child sai | Chỉ hiển thị child hợp lệ |
| Tất cả child sai | Error |
| Dữ liệu được sửa hợp lệ trên cùng listener | UI trở lại Success |

Kiểm tra cả Category và Foods, cả unit test và snapshot thật. Giữ thông báo tiếng Việt, không đưa stack trace ra UI. Không giả định RTDB lưu được object rỗng khác với null.

### P3-02 — StoreSettings lỗi bị chuyển thành null và mất retry

Xem `HomeViewModel`, `FoodDetailViewModel`, Home, TopBar, Food Detail và `FoodRepository.retryStoreSettings()`. Reviewer đặt `isAcceptingOrders=false`, sau đó đổi `shippingFeeVnd` thành chuỗi `oops`. Banner Home và cảnh báo tạm ngừng ở Detail biến mất, không có cách thử lại.

- Giữ riêng Loading, Success, Empty và Error cho StoreSettings tới UI. Không dùng một giá trị null đại diện cả bốn trạng thái.
- Home và Detail vẫn cho xem thực đơn khi cấu hình lỗi. Hiển thị thông báo tiếng Việt và nút thử lại độc lập khi lỗi. Không tự suy diễn quán đang nhận đơn, không hiển thị phí hoặc ưu đãi chưa xác minh. Nếu giữ dữ liệu tốt gần nhất, đánh dấu có thể đã cũ và giữ rõ trạng thái tạm ngừng trước đó.
- Retry riêng chỉ gọi `retryStoreSettings()`, không tải lại Foods, Category hoặc reset món, số lượng, back stack. Không tự retry khi recompose. Không thay đổi chính sách cho khách chuẩn bị giỏ khi quán tạm đóng. Món ẩn, hết hàng hoặc sai giá vẫn phải bị chặn.
- Test ViewModel, Compose và Emulator cho các trạng thái trên, bao gồm lỗi riêng StoreSettings khi menu vẫn tốt, lỗi kết nối cần đăng ký lại listener, sửa dữ liệu khi đang mở, chuyển false → lỗi → false → true, kiểm tra không nhân đôi listener. Kiểm tra thông báo và retry trên cả hai màn hình.

### P3-03 — Harness chưa xác minh lại quyền sở hữu DB giữa phiên

Xem `scripts/firebase/harness-lifecycle.mjs`, `verify-review-findings.mjs`, `tests/harness-isolation.test.mjs`. Reviewer mô phỏng Firebase CLI còn sống nhưng database PID mất quyền sở hữu. `assertStillOwned()` mặc định vẫn thành công với 0 lần gọi Hub. Khi bật `verifyHub: true`, lệnh trả `HARNESS_OWNERSHIP_ERROR`.

- Xác minh lại Hub, port, PID database ban đầu và quan hệ tiến trình trước mỗi thao tác ghi fixture hoặc Rules trực tiếp và trước khi giao endpoint cho bước có quyền ghi. Tập trung guard để tránh bỏ sót call site. Không chỉ kiểm tra tiến trình CLI còn sống.
- Nếu Hub mất kết nối, database biến mất, PID đổi hoặc không còn thuộc phiên, dừng các bước phụ thuộc, chặn request ghi tiếp theo, thoát khác 0. Không tự kết nối dịch vụ thay thế. Dọn đúng tài nguyên của phiên.
- Bổ sung regression test mô phỏng **sau khi startup đã thành công**, giữ CLI sống rồi thay đổi trạng thái DB hoặc Hub. Chạy qua đường ghi thực tế của harness trong môi trường giả lập có ghi nhận request. Chứng minh 0 request ghi tới instance thay thế, bao gồm PUT Rules và PUT fixture ở root. Test chỉ gọi trực tiếp guard chưa đủ. Giữ ca startup thất bại, tranh chấp cổng, CLI exit và đường thành công 8/8.
- Không tái hiện bằng cách chiếm cổng hay dừng Emulator của người dùng.

## 3. Format code và chạy kiểm thử cuối cùng

**Bắt buộc format sau khi sửa xong**, chỉ trong file hoặc phần code thuộc Task 3.2.1. Theo style hiện có của repo. Lần review trước đã dùng ktfmt Kotlin language style 4 spaces, google-java-format AOSP cho Java và Prettier cho MJS với print width 110, trailing comma es5. Ưu tiên công cụ có sẵn. Không đổi dependency hoặc đưa thêm plugin build chỉ để format. Kiểm tra dry-run/check sau format, xem diff để loại bỏ thay đổi ngoài phạm vi. Nếu sửa tiếp, format và kiểm thử lại phần bị ảnh hưởng.

Chạy lại tối thiểu các lệnh sau sau khi thay placeholder bằng URL thực tế của instance test đã xác minh. Với Android, dùng port riêng của instance đã seed và truyền `-PfirebaseEmulatorPort=<PORT_ANDROID>` nếu khác 9000.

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

- Baseline Task 3.2 gồm 23 validator, 18 acceptance, 36 Node tests mỗi lượt, 8 harness, 31 JVM, 8 instrumented tests mỗi AVD, lint 0 errors và 35 warnings. Giữ coverage cũ, bổ sung test mới và ghi số thực tế. Kiểm tra cả file untracked.
- Chạy trên Pixel 7a API 35 và Pixel 8 Pro API 36 nếu khả dụng. Dùng AVD tạm, không xóa dữ liệu người dùng. Các fixture thay đổi RTDB phải cô lập hoặc chạy tuần tự để hai thiết bị không tranh chấp. Khôi phục fixture trong finally và so sánh dữ liệu với seed chuẩn.
- Kiểm tra 9 danh mục, 64 món, 61 hiển thị, 56 còn bán, 5 hết hàng, 3 ẩn, 12 nổi bật. Thử lại TC18 qua HOME → am kill → Recents với PID thay đổi, đúng id, số lượng, tổng tiền và back stack. Thử TC28 trên hai AVD với đổi giá, hết hàng, ẩn món, StoreSettings và ảnh. Kiểm tra app debug chỉ dùng Emulator, release không mở cleartext debug.
- Chụp bằng chứng trạng thái lỗi và phục hồi tại `docs/asset-review/task-03-2-1/`. Chỉ lưu ảnh liên quan. Nếu không đủ thiết bị hoặc môi trường chặn, ghi đúng PARTIAL, NOT RUN hoặc BLOCKED. Không dùng kết quả cũ thay cho kết quả mới.

## 4. Báo cáo bàn giao

Tạo file Markdown tiếng Việt UTF-8 **`docs/task-03-2-1-review-fixes-report.md`** với nội dung sau.

1. Bảng kết quả từng mã P2-01, P3-01, P3-02, P3-03, nguyên nhân, file/function và dòng sau format, giải pháp, cách tái hiện trước và sau, test tương ứng.
2. Git HEAD, thay đổi có sẵn, danh sách file sửa/mới/xóa kể cả untracked, ảnh hưởng qua CodeGraph. Phân biệt chỉnh logic và format.
3. Bằng chứng giá gốc → kết quả mapping → UI → CartList_v2 trước/sau, bảng phân biệt Empty/Error, StoreSettings và số lần retry/listener, log xác minh PID cùng số request ghi sau khi mất quyền sở hữu.
4. Thiết bị, công cụ, Android CLI, Android Skills đã dùng, các lệnh thực tế, exit code, kết quả format check, test sau format, so sánh baseline, ảnh và liên kết tương đối. Phân biệt mock với RTDB thật, SDK thật và quan sát UI.
5. Hướng dẫn chạy lại, giới hạn chưa kiểm chứng, rủi ro còn lại, xác nhận dọn tài nguyên và bảo toàn seed. Đánh giá riêng khả năng bắt đầu Task 4 và khả năng phát hành. Production vẫn dùng schema cũ theo báo cáo trước, không tự migration.

Trả lời cuối ngắn gọn bằng tiếng Việt, nêu kết quả 4 lỗi, kiểm thử, format, blocker và đường dẫn tuyệt đối tới báo cáo. Dừng để reviewer độc lập kiểm tra trước Task 4.
