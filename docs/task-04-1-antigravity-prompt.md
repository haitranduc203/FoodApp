# Task 4.1 — Nối Room vào giao diện và hoàn thiện giỏ hàng khách vãng lai

Bạn là Antigravity. Hãy trực tiếp triển khai, format, kiểm thử và viết báo cáo tiếng Việt UTF-8 tại `docs/task-04-1-room-cart-ui-report.md` trong repo `C:\BACKUP\IdeaProjects\UILoveFoodApp`. Task 4.0.1 đã được Codex review và duyệt. Mốc đã push là `d7fa55f`. Kiểm tra HEAD thực tế trước khi làm. Dừng sau Task 4.1 để Codex review độc lập.

**Kết quả cần đạt** — Khách chọn số lượng và ghi chú ở Chi tiết món, thêm vào Room, thấy tổng số lượng trên biểu tượng giỏ, mở giỏ để chỉnh sửa và xem chi phí dự kiến. Giỏ còn nguyên sau khi mở lại app. Thay đổi giá, tình trạng món hoặc cấu hình quán được phản ánh rõ ràng. Không còn luồng ứng dụng đọc hoặc ghi giỏ qua TinyDB.

## 1. Chuẩn bị bắt buộc

- Đọc `AGENTS.md`. Trước khi khám phá source, gọi CodeGraph `codegraph_explore` với `projectPath` là `C:/BACKUP/IdeaProjects/UILoveFoodApp`. Rà đường gọi và ảnh hưởng từ `FoodDetailRoute`, `FoodDetailViewModel`, `MyBottomBar`, `AppNavHost`, `Screen`, `ManagmentCart`, `TinyDB`, `CartRepository`, `CartRepositoryImpl`, `CartRules`, `CalculateCartTotalUseCase`, `FoodRepository` và các test. Nếu MCP lỗi, dùng CodeGraph CLI tương đương với `-p` là đường dẫn tuyệt đối. Nếu không thể dùng CodeGraph, thông báo và hỏi trước khi phân tích source theo AGENTS.md.
- Đọc `docs/foodapp-development-plan.md`, `docs/task-04-0-room-cart-foundation-report.md`, `docs/task-04-0-1-antigravity-prompt.md`, `docs/task-04-0-1-review-fixes-report.md`, `docs/firebase-data-schema.md` và `docs/firebase-emulator-setup.md`. Ghi HEAD, trạng thái Git, bản sao và SHA-256 trước sửa của các file liên quan, kể cả untracked. Giữ nguyên công việc có sẵn.
- **Bắt buộc dùng Android CLI và Android Skills thực tế.** Chạy các lệnh dưới đây, đọc và áp dụng `SKILL.md` của `android-cli`, `testing-setup` cùng skill phù hợp với Compose và kiểm thử. Dùng CLI để thực hiện thao tác thật trên thiết bị như kiểm tra UI, chụp ảnh hoặc chạy app. Tra `--help` theo phiên bản đã cài. Có thể bổ sung ADB và Gradle. Báo cáo lệnh, phiên bản, đầu ra chính và cách áp dụng skill. Nếu thiếu công cụ, ghi rõ lỗi và phần chưa xác minh.

```powershell
android info
android skills list
android skills find testing
android skills find room
android skills find compose
android skills find firebase
android sdk list
android emulator list
```

- Chỉ dùng dữ liệu giả, AVD tạm `Pixel_7a` API 35 và `Pixel_8_Pro` API 36, Firebase RTDB Emulator thật trên loopback với project demo. Cô lập instance cho Node, harness và Android. Xác minh quyền sở hữu tiến trình trước khi ghi hay dọn. Không chạm production, deploy, đổi Rules, seed chuẩn, backup, `google-services.json` hoặc hạ bảo vệ mạng. Không chạy bản release kết nối production.
- Chưa triển khai Auth, lưu đơn, checkout COD, thanh toán, yêu thích, địa chỉ, đồng bộ giỏ lên Firebase hoặc chức năng quản trị. Không tự commit, push, reset, stash, clean, sửa báo cáo cũ hay thay đổi ngoài phạm vi.

## 2. Tích hợp Room và vòng đời phiên

1. Dùng MVVM theo tính năng, Hilt, Coroutines, Flow và Compose theo cấu trúc hiện có. Tạo `feature/cart` gồm route, màn hình, ViewModel, trạng thái và các thành phần cần thiết. Dùng repository và use case qua DI. Composable nhận state và callback, thu thập theo lifecycle. Không gọi DAO, khởi tạo DB, ghi giỏ hay tạo phiên trực tiếp trong composable.
2. Room là nguồn dữ liệu duy nhất cho giỏ, badge và tổng tiền. Tái sử dụng `getOrCreateActiveGuestOwner()`, `observeActiveGuestOwner()` và `observeCart(owner)`. Dùng chung nguồn phiên giữa các màn hình. Khi đổi chủ, hủy theo dõi chủ cũ, gỡ ngay dữ liệu, badge, hộp thoại và thao tác chờ của chủ cũ trước khi hiện dữ liệu mới. Tránh tạo nhiều collector hoặc listener Firebase theo từng dòng.
3. **Không gọi `startNewGuestSession()` khi mở màn, recompose, xoay máy, resume, khôi phục tiến trình hoặc xóa giỏ.** Hàm này tác động đến phiên đang hoạt động. Dùng `clearCart(owner)` để xóa giỏ, giữ nguyên phiên. Không thêm nút đổi phiên cho khách. Nếu thực sự cần đổi phiên, kiểm tra phiên mong đợi ngay trong transaction để sự kiện muộn không xóa nhầm phiên mới.
4. Mỗi thao tác phải giữ đúng owner và ID dòng lúc người dùng thao tác. Nếu phiên đổi trong lúc xác minh món hoặc chờ ghi, hủy hoặc để repository từ chối. Không tự phát lại yêu cầu cũ trên phiên mới. Xử lý `SessionInactive`, `NotFound`, lỗi lưu trữ, giới hạn số lượng, dữ liệu lỗi và cancellation. Không báo thành công trước khi Room ghi xong.
5. Giữ schema Room v2, `MIGRATION_1_2`, biên nhận gộp và cách ly `legacy-v1-*`. Không cần thay schema cho UI. Nếu phát hiện bắt buộc phải đổi, giải thích lý do, tăng version, export schema mới và kiểm thử migration tường minh. Không sửa schema lịch sử hoặc dùng destructive migration.

## 3. Chi tiết món và loại bỏ TinyDB

- Thay đường gọi `remember(context) { ManagmentCart(context) }` trong `FoodDetailRoute` bằng sự kiện ViewModel ghi qua `CartRepository.addItem`. Giữ `verifyOrderableFoodForCart(foodId)` và các kiểm tra realtime, lifecycle, thế hệ đồng bộ, đúng món đang xem và đúng phiên trước khi ghi. Không dùng giá từ snapshot UI cũ. Không giữ transaction Room trong thời gian chờ mạng.
- Giới hạn số lượng 1–99 theo `CartRules`, bỏ giới hạn 999 cũ. Thêm ô ghi chú tiếng Việt, giữ số lượng và ghi chú khi xoay máy, quay lại hoặc phục hồi cùng món. Không mang nhầm dữ liệu sang món gợi ý khác. Tính thành tiền theo số lượng. Nếu giá thay đổi trong lúc xác minh, hiển thị giá mới và yêu cầu người dùng xác nhận lại trước khi ghi.
- Khóa thao tác trong lúc xác minh và ghi, tránh một lần bấm tạo hai lần thêm. Hai lần thêm có chủ ý sau khi thao tác trước hoàn tất vẫn cộng dồn. Chỉ thông báo thành công một lần sau khi ghi xong, cho phép mở giỏ. Khi thất bại giữ lựa chọn để thử lại, không tự ghi khi recompose hoặc mở lại app.
- Dùng `CartRules.normalizeNote`. Cùng owner, foodId và ghi chú sau trim thì cộng số lượng. Khác ghi chú tạo dòng riêng. Vượt 99 phải từ chối toàn bộ và thông báo rõ. Không tự cắt số lượng hoặc tách thành dòng trùng.
- Rà mọi caller và test, thay toàn bộ đường dùng giỏ cũ rồi xóa `TinyDB.java`, `ManagmentCart.kt`, `ChangeNumberItemsListener.kt` nếu còn và chỉ phục vụ giỏ. Loại interface, import và dependency chỉ khi đã xác nhận hết nơi dùng. Chuyển các assertion còn giá trị trong `ManagmentCartTest`, `FirebaseSdkEmulatorIntegrationTest`, Compose test và test liên quan sang Room thật hoặc fake phù hợp. Không xóa coverage để build xanh.
- Theo kế hoạch, **bỏ qua cả `CartList` và `CartList_v2`**. Nếu chỉ có hai khóa thử nghiệm cũ thì lần đầu dùng Room giỏ trống. Không import, không ghi trở lại, không xóa toàn bộ SharedPreferences. Nếu đã có giỏ Room hợp lệ phải giữ nguyên. Có thể tạo fixture legacy trong androidTest để chứng minh điều này.

## 4. Màn giỏ, điều hướng và badge

- Thêm `Screen.Cart`, route trong `AppNavHost` và kết nối nút giỏ ở Home, thanh điều hướng dưới cùng những điểm mở giỏ hiện hữu. Cho phép mở giỏ sau khi thêm từ Detail. Không tạo route trùng khi nhấn liên tục. Nút Back và cử chỉ hệ thống trở về đúng nơi, giữ danh mục, vị trí cuộn và state phù hợp.
- Badge là **tổng số lượng**, không phải số dòng. Ẩn khi 0, dùng `99+` khi cần và cung cấp số thật cho accessibility. Badge cập nhật theo Room trên mọi điểm hiển thị, kể cả sau sửa, xóa, khôi phục tiến trình hoặc đổi phiên. Không dùng biến đếm cập nhật thủ công.
- Thiết kế nhất quán với theme FoodApp, hỗ trợ tiếng Việt có dấu trong resources, định dạng `VndFormatter`, ảnh qua `FoodAsyncImage`, placeholder và fallback. Có Loading, Empty với nút quay lại thực đơn, Content, lỗi đọc có Thử lại và lỗi thao tác không làm mất giỏ. Phân biệt lỗi đọc DB với giỏ trống.
- Dùng danh sách cuộn có khóa ổn định theo dòng Room. Hiển thị ảnh, tên, đơn giá, ghi chú, số lượng, thành tiền và tình trạng món. Hỗ trợ tăng, giảm, sửa ghi chú, xóa từng dòng và xác nhận trước khi xóa cả giỏ. Ở số lượng 1 không ghi 0. Đổi ghi chú trùng dòng khác thì gộp đúng quy tắc trong repository, vượt 99 giữ nguyên cả hai dòng. Chặn mất cập nhật khi thao tác nhanh.
- Kiểm tra thanh tổng tiền, bàn phím khi sửa ghi chú, system bars, font lớn, chế độ sáng/tối hiện có, vùng chạm và nhãn trợ năng. Không để nội dung cuối bị che. Không thêm nút đặt đơn giả hay nút bấm không phản hồi. Nếu hiển thị bước thanh toán tương lai, để vô hiệu hóa và giải thích rõ.

## 5. Giá, phí và trạng thái realtime

1. Dùng `CalculateCartTotalUseCase` cho tiền hàng và số lượng. Tách phép tính phí dự kiến thành logic thuần có unit test. Dùng `Long` VND và kiểm tra tràn số khi nhân, cộng, cộng phí. Giỏ trống không tính phí. Không dùng Float, Double hoặc số tiền định dạng sẵn để tính.
2. Quan sát các luồng có sẵn của `FoodRepository`, gồm `foodsState`, `menuSyncState`, `storeSettingsState`. Đối chiếu theo foodId. Đọc `shippingFeeVnd`, `freeShippingThresholdVnd`, `minimumOrderVnd`, `isAcceptingOrders` từ cấu hình đã xác minh. Hiện tạm tính, phí dự kiến, tổng dự kiến, số tiền còn thiếu để miễn phí giao hoặc đạt đơn tối thiểu khi có ý nghĩa. Với seed mặc định, dưới 150.000 ₫ tính 15.000 ₫, từ 150.000 ₫ trở lên miễn phí. Không hardcode các giá trị này trong app.
3. Giá đổi phải hiển thị giá cũ và mới, phân biệt tiền theo giỏ đã lưu với dự toán theo giá hiện tại. Không âm thầm ghi đè giá chỉ vì nhận sự kiện realtime. Cho phép người dùng chủ động cập nhật giá sau khi xác minh lại, bảo toàn owner, số lượng, ghi chú và ID dòng. Nếu cần thêm API repository, cập nhật có điều kiện trong transaction, không xóa rồi thêm lại. Nếu giá lại đổi trong lúc xác nhận, yêu cầu xác nhận mới. Không cho thao tác thêm trùng hay gộp ghi chú bỏ qua cảnh báo đổi giá.
4. Phân biệt hết hàng, món bị ẩn hoặc xóa, dữ liệu lỗi và chưa xác minh do mất mạng. Không tự xóa món. Cho phép giảm hoặc xóa dòng không hợp lệ, chặn thêm hay tăng khi chưa xác minh được món. Không coi cache là giá hiện tại, không biến lỗi Firebase thành giỏ trống. Giữ khả năng xem giỏ Room khi offline. Nếu không đủ căn cứ báo giá thì ghi rõ chưa xác minh, không hiển thị phí 0 hay tổng cuối như đã xác nhận.
5. Quán tạm dừng nhận đơn phải hiện cảnh báo, vẫn xem và chỉnh giỏ được theo điều kiện từng món. Lỗi StoreSettings không làm mất menu hoặc giỏ. Thử lại đúng luồng, tự phục hồi khi dữ liệu hợp lệ trở lại. Không tạo vòng retry hoặc nhân đôi listener.

## 6. Kiểm thử bắt buộc

Viết test hồi quy cố định trong repo cho logic, ViewModel, Room, Compose và luồng tích hợp. Dùng đồng bộ xác định cho race, tránh dựa vào sleep. Test độc lập phải tự chuẩn bị và dọn dữ liệu đúng namespace, không ghi đè seed của AVD còn lại.

| Kịch bản | Kết quả cần chứng minh |
|---|---|
| TC03–04 | Thêm `food_001` giá 89.000 ₫ hai lần cùng ghi chú sau trim và một lần khác ghi chú. Có 2 dòng, badge 3, tạm tính 267.000 ₫. Đổi ghi chú để gộp thành 1 dòng, badge vẫn 3. |
| Giới hạn và thao tác nhanh | 98 + 1 thành 99. Thêm 1 nữa bị chặn. Gộp 98 + 2 rollback. Kiểm tra bấm nhanh, nhấn lặp, hủy hộp thoại xóa, xóa dòng cuối và xóa hết không đổi phiên. |
| TC05, TC18 | Xoay màn hình, background, kill tiến trình khi ở nền và mở lại từ Recents. Ghi PID trước/sau, đối chiếu Room, badge, ghi chú, số lượng và back stack. Kiểm tra cold start riêng, không dùng clear data để mô phỏng. |
| TC17, TC27 | Fixture có cả hai khóa cũ, Room trống và Room có dữ liệu. Đổi guest khi đang quan sát, khi hộp thoại mở và khi verify đang chờ. Không hiển thị hoặc ghi nhầm giỏ. Chạy lại retry cũ sau rollback, gộp đúng một lần, hai tài khoản và migration v1 → v2. Chỉ đánh giá phần dữ liệu và guest UI đã triển khai. |
| TC14 | Test 149.999, 150.000 và 150.001 ₫, giỏ trống, phí 0, cấu hình đổi, minimum order, overflow, lỗi cấu hình và phục hồi. |
| TC06–08, TC25 ở màn giỏ | Trên RTDB Emulator thay giá, phí, tồn kho, ẩn/xóa món, tạm ngừng nhận đơn, giá lẻ `81234.75`, mất kết nối, khôi phục. Kiểm tra giá đổi lần hai khi xác nhận, chặn tăng sai và tự phục hồi. Không kết luận checkout đã PASS. |
| Hồi quy Task 3.2 và 4.0.1 | Cho app chạy nền, đổi món sang hết hàng, quay lại nhấn thêm ngay. Xác nhận trực tiếp Room và badge không tăng. Test mất quyền, retry, phiên cũ, mapper và log URL không lộ dữ liệu. |
| TC28 | Cả hai AVD mở đúng ảnh asset có dấu/khoảng trắng, tải HTTPS thật với bằng chứng NETWORK, fallback khi lỗi và phục hồi bằng URL mới. Chỉ dùng URL test an toàn. |
| UI và điều hướng | Mở giỏ từ Home và Detail, Back, badge đồng bộ, trạng thái rỗng, lỗi, sửa ghi chú với bàn phím, danh sách dài và font lớn. Chụp và tự mở kiểm tra ảnh trên cả hai máy. |

## 7. Format và chạy lại sau khi sửa xong

- Format tất cả file mới và sửa thuộc task, kể cả untracked. Kotlin dùng ktfmt 0.54 `--kotlinlang-style`, kiểm tra lại bằng `--dry-run --set-exit-if-changed`. Nếu có MJS dùng Prettier 3.6.2 `--print-width 110 --trailing-comma es5` và `--check`. Java dùng google-java-format AOSP. XML, Gradle và TOML theo quy ước dự án. Không format lại toàn repo, không sửa file sinh tự động và không thêm plugin chỉ để format.
- Chạy các lệnh dưới đây theo hướng dẫn emulator của repo. Thay biến môi trường bằng địa chỉ loopback đã xác minh của từng instance. Chỉ chạy connected tests trên đúng hai AVD tạm. Lưu XML từng lượt trước khi Gradle ghi đè. Nếu còn sửa code sau test thì format và chạy lại phần bị ảnh hưởng.

```powershell
node scripts/firebase/validate-seed.mjs --self-test
node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url $env:FOODAPP_TEST_EMULATOR_URL
node --test scripts/firebase/tests/*.test.mjs
node --test scripts/firebase/tests/*.test.mjs
node scripts/firebase/verify-review-findings.mjs
node scripts/firebase/import-seed-emulator.mjs --emulator-url $env:FOODAPP_ANDROID_EMULATOR_URL
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue
.\gradlew.bat :app:connectedDebugAndroidTest
git diff --check
git status --short -uall
```

- Chạy riêng các test mới trên từng AVD và chạy trọn bộ trên cả hai. So với baseline 4.0.1 gồm 23 validator, 18 acceptance, 57 Node mỗi lượt, 8 harness, 79 JVM, 35 instrumented mỗi AVD, lint 0 lỗi và 36 cảnh báo. Giải thích chênh lệch, nhất là test TinyDB thay thế. Không hạ assertion hoặc bỏ test lỗi để đạt số lượng. Hai test tạm của Codex vòng trước không thuộc baseline.
- Kiểm tra file untracked riêng vì `git diff --check` không bao phủ chúng. Xác nhận không còn đường gọi TinyDB trong app. Kiểm tra release không mang cấu hình cleartext, endpoint hay lệnh dùng emulator từ app. Chạy CodeGraph sync và cycles với đường dẫn tuyệt đối. Xác nhận seed đã khôi phục, hash file được bảo vệ, dọn đúng PID, cổng, file tạm và AVD do phiên tạo.

## 8. Báo cáo để Codex review

Tạo `docs/task-04-1-room-cart-ui-report.md`. Đặt ảnh, diff riêng Task 4.1 có cả file mới và file bị xóa, bảng hash cùng bằng chứng đã lọc dữ liệu nhạy cảm tại `docs/asset-review/task-04-1/`. Dùng liên kết tương đối. Không đưa APK, DB cá nhân, token hoặc log thô chứa thông tin nhạy cảm vào repo.

1. Ghi HEAD, Git status trước/sau, file thêm/sửa/xóa, đường gọi qua CodeGraph, quyết định kiến trúc và vị trí file/hàm/dòng sau format.
2. Lập bảng đối chiếu từng yêu cầu với implementation, test cố định, kết quả trên từng AVD và bằng chứng. Ghi rõ cách bỏ qua hai khóa cũ, bảo vệ phiên, xử lý race, xác nhận thay đổi giá, tính phí và phục hồi khi offline.
3. Đưa bảng đối chiếu UI, badge và Room theo từng bước thêm, sửa, xóa, đổi phiên và khôi phục tiến trình. Có ảnh giỏ trống, nhiều dòng, ghi chú, badge, giá đổi, món hết, lỗi và phục hồi.
4. Ghi Android CLI, Android Skills đã dùng, lệnh tái hiện, exit code, số pass/fail/skip, XML, lint, format, lỗi trung gian và cách xử lý. Phân biệt PASS, PARTIAL, FAIL, BLOCKED và NOT RUN. Nếu bị chặn, tiếp tục các phần độc lập và báo đúng giới hạn.
5. Nêu rủi ro còn lại và đánh giá riêng điều kiện chuyển task tiếp theo với khả năng phát hành production. Chưa đánh dấu PASS cho E2E Auth hoặc checkout.

Trả lời cuối ngắn gọn bằng tiếng Việt kèm đường dẫn tuyệt đối tới báo cáo, kết quả test, lỗi còn lại và trạng thái Git. Dừng để Codex review độc lập.
