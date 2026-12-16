# Task 4.1.2 — Cô lập dữ liệu guest và hủy thao tác giỏ đã mất hiệu lực

Bạn là Antigravity. Hãy trực tiếp sửa **4 phát hiện sau review Task 4.1.1** trong `C:\BACKUP\IdeaProjects\UILoveFoodApp`. Viết test hồi quy cố định, format, chạy kiểm thử độc lập trên Firebase Emulator và hai AVD, rồi bàn giao báo cáo tiếng Việt UTF-8 tại **`docs/task-04-1-2-review-fixes-report.md`**. Dừng để Codex review. Chưa triển khai Authentication, Checkout hoặc chức năng mới.

## 1. Chuẩn bị và giới hạn

- Đọc `AGENTS.md`. Trước khi khám phá source, gọi CodeGraph `codegraph_explore` với `projectPath` tuyệt đối `C:/BACKUP/IdeaProjects/UILoveFoodApp`. Rà caller, đường gọi, phụ thuộc và test của `FoodDetailViewModel`, `CartViewModel`, `HomeViewModel`, `ObserveActiveGuestCartUseCase`, `stateInResettingOnStop`, `FoodRepositoryImpl`, `CartRepositoryImpl` và DAO. Nếu CodeGraph không khả dụng hoặc truy vấn thất bại, báo lỗi và hỏi người dùng trước khi tiếp tục phân tích source mà không có CodeGraph.
- Đọc `docs/foodapp-development-plan.md`, prompt và báo cáo Task 4.1, `docs/task-04-1-1-antigravity-prompt.md`, `docs/task-04-1-1-review-fixes-report.md`, bằng chứng trong `docs/asset-review/task-04-1-1/` và `docs/firebase-emulator-setup.md`.
- **Mốc đầu là toàn bộ working tree 4.1.1**, gồm cả thay đổi 4.1 và file untracked trên HEAD `d7fa55f`. Ghi HEAD thực tế, `git status --short -uall`, snapshot và SHA-256 trước sửa. Giữ nguyên thay đổi và bằng chứng có sẵn. Không reset, stash, clean, checkout đè file, commit hoặc push.
- **Bắt buộc sử dụng Android CLI và Android Skills thực tế.** Chạy `android info`, `android skills list`, `android skills find testing`, `android skills find compose`, `android skills find room`, `android sdk list`, `android emulator list`. Đọc và áp dụng `SKILL.md` của `android-cli`, `testing-setup` và skill liên quan. Dùng CLI để kiểm tra layout, chạy app hoặc chụp ảnh trên thiết bị. Có thể bổ sung ADB và Gradle. Ghi phiên bản, lệnh và cách từng skill được áp dụng.
- Chỉ dùng dữ liệu giả, emulator RTDB loopback project demo và AVD tạm `Pixel_7a` API 35, `Pixel_8_Pro` API 36. Không chạm production, deploy, sửa seed chuẩn, Rules, backup, `google-services.json` hoặc hạ bảo vệ mạng. Không đưa TinyDB trở lại. Giữ migration Room 1 → 2, dữ liệu tài khoản và biên nhận merge. Ưu tiên giữ schema v2. Nếu thực sự cần đổi schema, giải thích và bổ sung migration tường minh, schema export và test nâng cấp. Không xóa DB để qua test.

## 2. Tái hiện trước sửa

Hai bộ test có sẵn trong repo. Đọc README của từng gói. Dùng đường dẫn giải nén dưới đây thay cho đường dẫn máy reviewer. Chạy hai init script trong **hai lượt Gradle riêng**. Lưu XML và log từng lượt trước khi bị ghi đè.

```powershell
$oldZip = 'docs/asset-review/task-04-1-codex-review.zip'
$newZip = 'docs/asset-review/task-04-1-1-codex-review.zip'
if ((Get-FileHash -LiteralPath $oldZip).Hash -ne '66EC3308AB96F2E4710982702CFDD2FCAC273AA14592B7D03112D7EE8D73AF9B') { throw 'Sai hash gói 4.1' }
if ((Get-FileHash -LiteralPath $newZip).Hash -ne '5C443857C89B5A8E279CAC9027FE9CE87562F92033BD2A15EA0E0964CF89348A') { throw 'Sai hash gói 4.1.1' }
$work = Join-Path $env:TEMP ("foodapp-412-" + [guid]::NewGuid().ToString('N'))
Expand-Archive -LiteralPath $oldZip -DestinationPath "$work/old"
Expand-Archive -LiteralPath $newZip -DestinationPath "$work/new"
$old = Join-Path $work 'old/task-4-1-review'
$new = Join-Path $work 'new/review-411'
.\gradlew.bat --max-workers=2 --no-configuration-cache --init-script "$old/probe.gradle" :app:testDebugUnitTest --tests "*CodexGuest41"
# Ghi exit code và lưu XML trước khi chạy bộ tiếp theo.
.\gradlew.bat --max-workers=2 --no-configuration-cache --init-script "$new/probe.gradle" :app:testDebugUnitTest --tests "*CodexGuest411Extra"
```

Mốc Codex trước sửa là **3/3 test cũ đạt, 4/4 test mới thất bại tại assertion**. Bốn phát hiện mới dùng ViewModel thật với fake repository và thời gian ảo. Chưa có bằng chứng đăng nhập chéo tài khoản Firebase thật. Nếu kết quả khác, điều tra và ghi rõ. Lỗi biên dịch hoặc không tìm thấy test không được tính là đã tái hiện.

Chuyển bốn tình huống thành test cố định trong repo. Dùng `CompletableDeferred`, điểm chặn xác định và thời gian ảo. Không sửa ZIP gốc, xóa assertion, thêm sleep để né race, tắt chức năng hoặc đổi thứ tự test để che lỗi. Nếu refactor làm điểm chặn cũ không còn được gọi, tạo test tương đương, chứng minh nó thực sự đi qua cửa sổ lỗi và báo riêng kết quả probe gốc. Không đưa init script tạm vào build thường xuyên.

## 3. Bốn lỗi cần sửa

### P2-01 — Phiên khác xuất hiện trong lúc thêm món đầu tiên

Rà `FoodDetailViewModel.requestAddToCart()` và `CartRepositoryImpl.getOrCreateActiveGuestOwner()`. Test `guestAppearsWhileQueuedForFirstOwner` đã đọc hai lần đều chưa có owner. Trong lúc chờ lấy hoặc tạo owner, guest B xuất hiện với `OTHER × 2`. Khi mở chặn, giỏ B nhận thêm `ORIGINAL_REQUEST × 1`.

- Gắn yêu cầu với phiên ổn định từ đầu hoặc dùng thao tác tạo có điều kiện trong transaction. Khi phiên khác đã xuất hiện, yêu cầu cũ phải bị từ chối. Tránh khoảng trống giữa kiểm tra và tạo chủ. Không tự chuyển yêu cầu sang owner mới, kể cả sau retry.
- Bảo vệ cả lúc đang chờ Room và lúc xác minh Firebase. Không chờ mạng trong transaction. Không gọi `startNewGuestSession()` khi recompose, resume hoặc để xử lý lỗi.
- Chứng minh với Room thật rằng B chỉ còn `OTHER × 2`, badge và tổng đúng, không có snackbar thành công giả. Kiểm tra hai yêu cầu tạo guest đồng thời, guest đầu tiên hợp lệ thêm đúng một lần, cùng phiên cộng dồn đúng, đổi phiên trong lúc chờ và giỏ mới sau khi mở lại DB.

### P2-02 — Bản nháp Detail đi theo guest cũ sang guest mới

Rà `FoodDetailViewModel`, `SavedStateHandle`, route Detail và back stack. Test `detailNoteAfterSwitch` cho A nhập `PRIVATE_A`, chọn số lượng 2 rồi chuyển sang B. Badge đã về 1 nhưng Detail còn bản nháp A. Khi B nhấn thêm, giỏ B nhận `PRIVATE_A × 2`.

- Ràng buộc bản nháp với đúng owner và foodId. Khi đổi chủ, đưa số lượng về 1, ghi chú về rỗng, xóa trạng thái xác nhận giá, thông báo, sự kiện thành công đang chờ và hủy thao tác thuộc chủ cũ. Cập nhật cả dữ liệu lưu để không hồi sinh bản nháp A sau process death.
- Không phụ thuộc riêng vào việc badge có collector. Tránh hiển thị hoặc gửi bản nháp cũ trong khi chưa xác định chủ. Phân biệt Loading tạm thời với phiên thực sự kết thúc.
- Giữ bản nháp hợp lệ lúc xoay máy, quay lại cùng món và cùng chủ, đặc biệt khi khách chưa có owner nhập ghi chú rồi tạo giỏ lần đầu. Test A → B, A → không có phiên → B, Detail ở nền hoặc trên back stack, tạo lại ViewModel từ state đã lưu. Xác nhận cả UI lẫn dữ liệu thực sự ghi vào Room sau khi B nhấn thêm.

### P2-03 — Thao tác cũ được ghi sau một chu kỳ mất kết nối và phục hồi

Rà `FoodRepository.validateLiveFoodForCartWrite()`, `FoodRepositoryImpl`, `FoodVerificationResult.Orderable`, các ViewModel và điều kiện ghi trong transaction. Test `queuedWritesAfterFullReconnect` lần lượt chặn ba thao tác trước ghi, chuyển app xuống nền, mất kết nối, rồi trở lại với generation mới và cùng giá. Cả ba yêu cầu cũ vẫn ghi dù người dùng chưa nhấn lại.

- Gắn từng yêu cầu với lần xác minh còn hiệu lực. Một khi đã mất hiệu lực do background, mất kết nối, đổi phiên hoặc thay đổi liên quan đến món, yêu cầu cũ phải bị hủy kể cả khi trạng thái sau đó lại hợp lệ. Rà cả chênh lệch thời điểm giữa trạng thái nội bộ của repository và StateFlow công khai.
- Phân biệt lần đồng bộ do chính verify tạo ra với thay đổi sau khi verify đã hoàn thành. Không chỉ thay toán tử so sánh generation. Kiểm tra sát thao tác ghi bằng dữ liệu hiện hành, tránh chặn nhầm hai yêu cầu độc lập hợp lệ.
- Tách test cho **thêm món, tăng số lượng và cập nhật giá**. Sau chu kỳ mất hiệu lực, dòng ban đầu vẫn là 1 × 89.000 ₫ và không có `prior_request`. Không phát thành công giả, không tự ghi khi resume. Sau khi người dùng chủ động thử lại với xác minh mới, thao tác thành công đúng một lần. Kiểm tra cả đổi giá lần hai, hết hàng rồi phục hồi và đổi phiên lúc chờ. Nêu giới hạn đồng bộ giữa RTDB và Room.

### P3-01 — Phát state A khi B quay lại trước timeout

Rà `stateInResettingOnStop`, `ObserveActiveGuestCartUseCase`, `CartViewModel.uiState`, badge ở Home/Detail và state Compose. Test `resumeBeforeTimeoutWithoutWaitingForUi` ngừng collect 1 giây, chuyển A sang B rồi gọi `first()` ngay. Kết quả đầu vẫn có badge 2, dialog và `PRIVATE_A`. Sau đó badge mới về 1.

- Giá trị đầu và toàn bộ chuỗi sau khi quay lại phải an toàn, chỉ được là Loading không mang thông tin cá nhân hoặc dữ liệu của chủ hiện tại. Không phát owner, dòng món, ghi chú, tổng tiền, badge, dialog hoặc thông báo của A.
- Không gọi `runCurrent()`, `advanceUntilIdle()` hay chờ UI ổn định giữa đổi owner và assertion giá trị đầu trong test tái hiện. Sau assertion đầu, thu tiếp chuỗi và kiểm tra B thật sự nhận đúng dữ liệu. Không giải quyết bằng cách luôn trả giỏ trống.
- Kiểm tra trước, sát và sau timeout 5 giây, khi màn khác còn collect và khi không còn collector. Kiểm tra cùng owner quay lại, xoay máy, A → B và A → không có phiên → B. Bổ sung Compose với Room thật, phân biệt state phát ra và khung hình quan sát được trên thiết bị.

## 4. Format và nghiệm thu

- Format toàn bộ file thêm hoặc sửa trong 4.1.2, kể cả untracked. Dùng ktfmt 0.54 `--kotlinlang-style` rồi `--dry-run --set-exit-if-changed`. Nếu có MJS dùng Prettier 3.6.2 `--print-width 110 --trailing-comma es5` rồi `--check`. Không format toàn repo hoặc thêm plugin chỉ để format.
- Chạy lại riêng hai bộ probe, test cố định mới, full JVM, build Debug/Release, lint và toàn bộ instrumented test trên **cả hai AVD**. Có thể chạy tuần tự để tránh cạn bộ nhớ. Lưu XML từng lượt trước khi bị ghi đè. Chạy lại phần bị ảnh hưởng nếu có sửa sau format.
- Tách RTDB Node, harness và Android theo hướng dẫn repo. Chỉ chạy lệnh ghi sau khi xác minh URL loopback, project demo, namespace, PID và quyền sở hữu. Giữ instance Node chạy suốt hai lượt Node. Harness tự tạo instance riêng. Không tăng timeout hoặc sửa script Firebase ngoài phạm vi để làm xanh test.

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
codegraph cycles "C:/BACKUP/IdeaProjects/UILoveFoodApp"
```

- Baseline 4.1.1 gồm 23 validator, 18 acceptance, 57 Node mỗi lượt, 8 harness, 99 JVM, 41 instrumented mỗi AVD, lint 0 lỗi và 36 cảnh báo. Các probe ngoài repo tính riêng. Giải thích thay đổi số test.
- Vòng trước từng có timeout Node khi dọn emulator và một lần timeout `tc06_08_realFirebaseSdk_cartReconcilesPriceChangeOosHiddenPausedAndFeeChangesLive` trên API 36. Lượt chạy lại đạt. Lưu cả lỗi ban đầu, log theo từng bước và kết quả chạy lại nếu tái diễn. Không kết luận nguyên nhân khi thiếu bằng chứng.
- Chạy thêm `$new/stress.gradle` bằng `--init-script` trong lượt riêng, chọn `com.example.foodapp.data.Review411Stress` qua AndroidJUnitRunner. Test dùng Room và Firebase SDK thật trên namespace tạm, 30 lần cập nhật giá mỗi AVD. Ghi số lần bỏ sót, sau đó build lại APK test chuẩn không dùng script tạm.
- Kiểm tra lại TC03–05, TC06–08 và TC25 ở tầng giỏ, TC14, TC17/27 ở tầng dữ liệu và guest UI, TC18 process death có PID trước/sau, TC28. Giữ giới hạn 1–99, badge 99+, merge ghi chú, rollback, thao tác nhanh, giảm/xóa khi offline, giá lẻ, phí giao và migration. Thử dọc/ngang với font 1.0 và 1.5, IME, cuộn, xác nhận giá 89.000 → 97.000 ₫ và bấm tăng/giảm trên cả hai máy.
- Kiểm tra whitespace untracked, đồng bộ CodeGraph rồi kiểm tra cycles với đường dẫn tuyệt đối. Kiểm tra release không chứa cấu hình emulator của app và hash các file bảo vệ. Khôi phục seed đầy đủ, font và hướng màn hình. Chỉ dọn tiến trình, cổng, AVD và thư mục tạm do phiên tạo sau khi xác minh.

## 5. Báo cáo để Codex review

Viết **`docs/task-04-1-2-review-fixes-report.md`**. Đặt ảnh, XML đã lọc thông tin nhạy cảm, bảng SHA-256 và diff riêng so với snapshot đầu task tại `docs/asset-review/task-04-1-2/`. Dùng đường dẫn tương đối trong báo cáo và diff.

1. Ghi kết quả từng ID trước/sau, nguyên nhân, vị trí file/hàm/dòng, test cố định và giới hạn. Tách rõ JVM mô phỏng, Room thật, RTDB Emulator và UI từng AVD.
2. Lập bảng trình tự cho từng race gồm owner, foodId, generation, trạng thái kết nối/foreground, bản nháp, quyết định ghi, dữ liệu Room, badge và state đầu tiên. Đính kèm bằng chứng cả nhánh bị chặn và nhánh hợp lệ.
3. Ghi HEAD, trạng thái Git, file mới/sửa/xóa, công cụ, CLI, skills, lệnh tái hiện, exit code, số pass/fail/skip, format, lint, lỗi trung gian và dọn tài nguyên.
4. Phân biệt PASS, PARTIAL, FAIL, BLOCKED và NOT RUN. Khi gặp blocker tiếp tục các phần độc lập. Đánh giá riêng điều kiện chuyển sang Authentication và khả năng phát hành production. Chưa đánh dấu PASS cho E2E Auth hoặc Checkout.

Trả lời cuối ngắn gọn bằng tiếng Việt, kèm đường dẫn tuyệt đối đến báo cáo, kết quả từng lỗi, test và blocker. Không commit, không push. Dừng để Codex review độc lập.
