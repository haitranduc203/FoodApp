# Task 4.1.1 — Sửa bốn lỗi sau review Room Cart UI

Bạn là Antigravity. Hãy trực tiếp sửa ba lỗi P2 và một lỗi P3 trong `C:\BACKUP\IdeaProjects\UILoveFoodApp`, thêm test hồi quy cố định, format, kiểm thử và viết báo cáo tiếng Việt UTF-8 tại **`docs/task-04-1-1-review-fixes-report.md`**. Dừng để Codex review độc lập. Chưa triển khai Auth, Checkout hoặc task tiếp theo.

## 1. Phạm vi và chuẩn bị

- Đọc `AGENTS.md`. Trước khi khám phá source, gọi CodeGraph `codegraph_explore` với `projectPath` tuyệt đối `C:/BACKUP/IdeaProjects/UILoveFoodApp`. Nếu MCP lỗi, dùng `codegraph explore -p "C:/BACKUP/IdeaProjects/UILoveFoodApp" "CartViewModel FoodDetailViewModel ObserveActiveGuestCartUseCase CartRepositoryImpl FoodRepositoryImpl CartSummaryBar"`. Dùng CodeGraph rà callers, luồng dữ liệu, tác động, các test liên quan. Nếu cả hai cách đều không dùng được, báo lỗi và hỏi trước khi tiếp tục phân tích source.
- Đọc `docs/foodapp-development-plan.md`, `docs/task-04-1-antigravity-prompt.md`, `docs/task-04-1-room-cart-ui-report.md`, `docs/task-04-0-1-review-fixes-report.md` và `docs/firebase-emulator-setup.md`.
- **Task 4.1 đang nằm trong working tree, gồm cả file untracked.** Mốc review là HEAD `d7fa55f` cộng toàn bộ thay đổi 4.1. Ghi HEAD thực tế, `git status --short -uall`, snapshot và SHA-256 trước khi sửa. So sánh với snapshot này để tạo diff riêng 4.1.1. Không reset, stash, clean, checkout đè file, commit, push hoặc sửa báo cáo và bằng chứng cũ.
- **Bắt buộc sử dụng Android CLI và Android Skills thực tế.** Chạy `android info`, `android skills list`, `android skills find testing`, `android skills find compose`, `android skills find room`, `android sdk list`, `android emulator list`. Đọc và áp dụng `SKILL.md` của `android-cli`, `testing-setup` và skill phù hợp về Compose hoặc edge-to-edge. Dùng CLI để chạy app, kiểm tra layout hoặc chụp màn hình thật, bổ sung ADB và Gradle khi cần. Báo cáo phiên bản, lệnh và cách áp dụng.
- Chỉ dùng Firebase RTDB Emulator với project demo trên loopback và hai AVD tạm `Pixel_7a` API 35, `Pixel_8_Pro` API 36. Không chạm Firebase production, deploy, sửa seed chuẩn, Rules, backup, `google-services.json` hoặc hạ bảo vệ mạng. Giữ Room v2, migration 1 → 2, cách ly guest, merge receipt và quy tắc hiện có. Không đưa TinyDB trở lại.

## 2. Tái hiện trước khi sửa

Gói [bằng chứng Codex](asset-review/task-04-1-codex-review.zip) gồm ba test JVM, Gradle init script, README và ảnh gốc trên hai AVD. Chạy từ thư mục gốc dự án bằng PowerShell. Ưu tiên đường dẫn giải nén dưới đây thay cho đường dẫn máy reviewer trong README.

```powershell
$zip = 'docs/asset-review/task-04-1-codex-review.zip'
if ((Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash -ne '66EC3308AB96F2E4710982702CFDD2FCAC273AA14592B7D03112D7EE8D73AF9B') { throw 'Sai hash bằng chứng review' }
$work = Join-Path $env:TEMP ("foodapp-411-" + [guid]::NewGuid().ToString('N'))
Expand-Archive -LiteralPath $zip -DestinationPath $work
$reviewDir = Join-Path $work 'task-4-1-review'
.\gradlew.bat --max-workers=2 --no-configuration-cache --init-script "$reviewDir/probe.gradle" :app:testDebugUnitTest --tests "*CodexGuest41"
```

- Trước sửa, Codex tái hiện cả ba assertion thất bại. Lưu XML, log và trạng thái thực tế trước khi chạy lệnh tiếp theo. Lỗi biên dịch hay không tìm thấy test không chứng minh đã tái hiện lỗi. Nếu khác kết quả, điều tra và ghi rõ lý do.
- Chuyển ba kịch bản vào bộ test chính thức, dùng tên test mô tả hành vi và assertion trên trường dữ liệu cụ thể. Giữ nguyên gói gốc, không đưa init script vào build thường xuyên. Nếu thay API hoặc thứ tự đọc DB, cập nhật điểm chặn trong test cố định và chứng minh nhánh đổi trạng thái thực sự chạy. Tránh trường hợp test xanh chỉ vì không còn lần đọc thứ hai.
- Dùng `runTest`, thời gian ảo, `CompletableDeferred` hoặc cơ chế đồng bộ xác định. Không chữa race bằng tăng delay, debounce tùy ý, nuốt lỗi, bỏ assertion hay luôn từ chối thao tác hợp lệ.

## 3. P2-01 — Tăng số lượng từ trạng thái món đã cũ

Rà `CartViewModel.incrementQuantity()` tại dòng 132–155 của bản bàn giao, `CartUiState`, `FoodRepository.verifyOrderableFoodForCart()`, `CartRepositoryImpl.updateItemQuantity()` và các caller.

**Tái hiện `staleIncrement()`** — Guest có 1 Pizza. Phát `Unverified(DISCONNECTED)` và `isAvailable=false`, nhấn tăng trước khi `combine` cập nhật UI. Codex ghi nhận `qty=2 verifyCalls=0`. Kết quả đúng là 1.

- Dòng UI được phép tăng chỉ là điều kiện hiển thị. Trước khi ghi, xác minh món hiện hành, foodId, đơn giá đã được chấp nhận, owner và ID dòng. Nếu đã biết dữ liệu không hợp lệ, có thể từ chối ngay. Nếu giá đổi, hiển thị giá cần xác nhận và giữ nguyên số lượng.
- Bảo vệ khi hai thao tác sát nhau, dữ liệu Room về chậm hoặc dòng bị sửa, gộp, xóa trong lúc chờ. Tránh ghi số lượng tuyệt đối tính từ UI cũ đè lên thay đổi mới. Dùng transaction kiểm tra điều kiện hoặc cập nhật tương đối an toàn theo owner và dòng. Không chờ Firebase bên trong transaction Room.
- Test riêng mất kết nối, hết hàng, ẩn/xóa, giá đổi, 98 → 99, chặn vượt 99, nhấn liên tiếp, đổi phiên và hồi phục. Khi offline hoặc hết hàng vẫn cho giảm hợp lệ và xóa. Kiểm tra trực tiếp Room, badge, tổng tiền và thông báo.

## 4. P2-02 — Kết quả xác minh hết hiệu lực trong lúc chờ ghi

Rà `FoodDetailViewModel.requestAddToCart()` dòng 290–475, `CartViewModel.confirmUpdateItemPrice()` dòng 340–419 và luồng tăng vừa sửa. Xem cách repository phát trạng thái kết nối, phiên đồng bộ và trạng thái foreground.

**Tái hiện `detailLostVerificationAfterAwait()`** — Firebase trả `Orderable`. Trong lúc đọc lại owner, phát mất kết nối và món hết hàng. Codex ghi nhận `reads=2 gen=Unverified(reason=DISCONNECTED) qty=1`. Giỏ phải trống.

- Chỉ dùng kết quả còn hiệu lực cho đúng món, giá, phiên guest và lần đồng bộ đã xác minh. Rà tất cả điểm chờ sau verify, gồm đọc hoặc tạo owner, chờ khóa và xếp hàng ghi Room. Đặt kiểm tra cuối sát thao tác ghi, dùng nguồn trạng thái hiện hành. Lưu ý chính thao tác verify có thể tạo lần đồng bộ mới. Không so sánh máy móc với generation trước khi bắt đầu verify.
- Khi biết đã mất kết nối, đang đồng bộ lại, app xuống nền, món đổi giá/hết hàng, chuyển món hoặc đổi phiên trước khi ghi, dừng yêu cầu cũ. Không áp dụng kết quả cho phiên mới. Kiểm tra cả trường hợp ban đầu chưa có owner. Không phát snackbar thành công, không tự ghi lại khi resume hoặc khi mạng phục hồi. Giữ lựa chọn hợp lệ để khách chủ động thử lại.
- Thêm test xác định cho cả thêm món, tăng số lượng và cập nhật giá. Gồm giá đổi lần hai khi đang xác nhận, mất xác minh trong lúc chờ, trở về foreground và nhấn lại thành công đúng một lần. Chứng minh dữ liệu Room không đổi khi thao tác bị từ chối. Nêu rõ giới hạn giữa dữ liệu Firebase quan sát được và transaction cục bộ, không tuyên bố hai hệ thống có tính nguyên tử chung.

## 5. P2-03 — Phát lại dữ liệu guest cũ khi quay về màn hình

Rà `ObserveActiveGuestCartUseCase.cartState` dòng 94–100, `CartViewModel.uiState` dòng 104–112, state tương tác, badge Home và Detail, các collector Compose và back stack.

**Tái hiện `replayAfterOwnerSwitch()`** — A có 2 món, mở dialog ghi chú `OLD_PRIVATE`. Ngừng collect 15 giây mô phỏng rồi đổi sang B có 1 món. Khi collect lại, giá trị đầu vẫn là badge 2 và dialog của A, sau đó mới về 1. Đây là lỗi phát lại state UI. Chưa có bằng chứng Room ghi chéo giỏ.

- Giá trị đầu tiên và mọi giá trị tiếp theo khi quay lại phải an toàn. Có thể là Loading không chứa dữ liệu cá nhân hoặc dữ liệu đúng B. Không được phát lại owner, món, ghi chú, tổng tiền, badge, thông báo, dialog hoặc tác vụ đang chờ của A.
- Xử lý cache ở cả use case, ViewModel và Compose, kể cả khi use case vẫn được màn khác collect. Rà `SharingStarted.WhileSubscribed`, thời hạn replay và state cục bộ. Tránh xóa giỏ, tạo phiên mới hoặc mất dữ liệu hợp lệ mỗi lần xoay máy. Giữ đúng hành vi khi cùng owner trở lại.
- Kiểm tra khi collector hoạt động, ngừng rồi trở lại trước và sau timeout, đổi A → B, A → không có phiên → B, dialog sửa ghi chú và xác nhận xóa, tác vụ đang chờ. Kiểm tra giá trị đầu cùng toàn bộ chuỗi phát, không chỉ chờ đến trạng thái cuối. Dùng guest có số lượng và ghi chú khác nhau. Có test Compose/Room thật và kiểm tra badge Home, Detail. Không tạo nút đổi guest cho bản phát hành.

## 6. P3-01 — Thanh tổng tiền che danh sách khi xoay ngang

Rà `CartScreen.kt` tại `Scaffold`, `LazyColumn` và `CartSummaryBar`. Xem `landscape.jpg` và bốn PNG trong gói review.

- Trên cả hai AVD, thêm 2 `food_001` đơn giá 89.000 ₫ rồi đổi giá trên emulator thành 97.000 ₫. Kiểm tra tổng đã lưu 178.000 ₫ và dự toán 194.000 ₫. Xoay ngang, thử font 1.0 và 1.5. Trước sửa thanh tổng tiền chiếm gần hết chiều cao, font 1.5 che dòng món và nút cập nhật giá.
- Dùng bố cục thích ứng theo không gian khả dụng. Có thể đưa phần tổng tiền vào cùng danh sách cuộn khi chiều cao hạn chế. Giữ trải nghiệm dọc khi đủ chỗ. Không ép giảm font, khóa xoay, cắt nội dung hoặc ẩn cảnh báo để vượt test.
- Viết test Compose cố định cho chiều cao hạn chế. Trên mỗi AVD kiểm tra dọc/ngang × font 1.0/1.5, danh sách dài, giá đổi, cảnh báo, IME và system bars. Thực sự cuộn, bấm cập nhật giá, tăng/giảm, sửa ghi chú, truy cập dòng cuối và xem tổng tiền. Đối chiếu lại Room sau thao tác. Lưu ảnh trước/sau cùng điều kiện, tự mở xem và khôi phục settings ban đầu.

## 7. Format và kiểm thử sau sửa

- Format mọi file sửa/thêm trong 4.1.1 kể cả untracked. Kotlin dùng ktfmt 0.54 `--kotlinlang-style` và kiểm tra `--dry-run --set-exit-if-changed`. Nếu sửa MJS dùng Prettier 3.6.2 `--print-width 110 --trailing-comma es5 --check` sau format. Giữ quy ước XML, KTS, TOML. Không format toàn repo, thêm plugin chỉ để format hoặc sửa file sinh tự động.
- Chạy lại test tái hiện và test cố định sau sửa. Không chạy trùng class giữa probe và test chính thức. Chạy test đích trên từng AVD, sau đó chạy toàn bộ trên hai AVD. Lưu XML từng lượt trước khi bị ghi đè. Nếu còn sửa, format lại và chạy lại kiểm tra bị ảnh hưởng.
- Tách RTDB Node khỏi RTDB Android. Đặt `FOODAPP_TEST_EMULATOR_URL` trỏ đến instance Node loopback do phiên tạo và giữ nó chạy suốt hai lượt Node. Harness tự tạo instance riêng. Chạy tuần tự nếu máy thiếu tài nguyên. Chỉ nhập seed vào instance Android đã xác minh và bảo đảm app debug trỏ đúng instance đó. Không chạy lệnh ghi nếu URL rỗng hoặc chưa xác minh quyền sở hữu.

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

- Baseline Task 4.1 gồm 23 validator, 18 acceptance, 57 Node mỗi lượt, 8 harness, 92 JVM, 39 instrumented mỗi AVD, lint 0 lỗi và 36 cảnh báo. Ba probe của Codex chưa tính trong baseline. Ghi rõ số mới và giải thích chênh lệch. Không bỏ qua lượt lỗi trung gian.
- Hồi quy TC03–05, TC06–08 và TC25 ở tầng giỏ, TC14, TC17/27 ở tầng dữ liệu và guest UI, TC18 process death thực với PID trước/sau, TC28 ảnh asset và HTTPS. Kiểm tra rollback, merge đúng một lần, giá lẻ, mất mạng, phục hồi, phí giao, ghi chú, badge, ngưỡng 99 và 99+, không quay lại TinyDB. Không đánh dấu PASS cho Auth hoặc Checkout E2E.
- Kiểm tra whitespace riêng cho untracked, CodeGraph sync/cycles với đường dẫn tuyệt đối, release không có cấu hình emulator từ app. Khôi phục seed đúng 9 danh mục, 64 món và StoreSettings, đối chiếu dữ liệu đầy đủ. Xác thực hash file được bảo vệ. Chỉ dọn tài nguyên do phiên tạo sau khi xác minh PID, cổng và đường dẫn.

## 8. Bàn giao

Viết **`docs/task-04-1-1-review-fixes-report.md`**. Đặt ảnh, bảng SHA-256, diff riêng so với snapshot đầu Task 4.1.1 và bằng chứng đã lọc dữ liệu nhạy cảm tại `docs/asset-review/task-04-1-1/`. Dùng liên kết tương đối.

1. Với từng ID, ghi nguyên nhân, file/hàm/dòng sau format, cách sửa, tên test cố định, kết quả trước và sau. Tách kết quả JVM mô phỏng khỏi Room thật, Firebase Emulator và thao tác trên từng AVD.
2. Đưa bảng thời điểm verify, thay đổi menu hoặc owner, quyết định ghi, số lượng trong Room và badge. Ghi giá trị đầu sau khi collect lại và ảnh ngang trước/sau theo máy, font và hướng.
3. Ghi HEAD, Git status, danh sách file, Android CLI và Skills đã áp dụng, lệnh tái hiện, exit code, pass/fail/skip, XML, lint, format, lỗi trung gian và khôi phục tài nguyên.
4. Phân biệt PASS, PARTIAL, FAIL, BLOCKED và NOT RUN. Nếu thiếu bằng chứng, nêu giới hạn và tiếp tục các phần độc lập. Đánh giá riêng điều kiện chuyển sang Authentication và khả năng phát hành production.

Trả lời cuối ngắn gọn bằng tiếng Việt kèm đường dẫn tuyệt đối đến báo cáo, kết quả từng lỗi, test và blocker còn lại. Chưa commit hoặc push. Dừng để Codex review.
