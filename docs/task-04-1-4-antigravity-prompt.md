# Task 4.1.4 — Ngăn ghi bản nháp của guest A vào giỏ guest B

Bạn là **Senior Android Engineer** chuyên Kotlin, Jetpack Compose, MVVM/Hilt, Coroutines/Flow, Room và Firebase RTDB. Hãy trực tiếp sửa lỗi P2 mức cao trong `C:\BACKUP\IdeaProjects\UILoveFoodApp`. Tái hiện trước khi sửa, bổ sung test hồi quy cố định, format, kiểm thử và bàn giao báo cáo tiếng Việt UTF-8 tại **`docs/task-04-1-4-review-fixes-report.md`**. Lưu bằng chứng tại `docs/asset-review/task-04-1-4/`.

Chỉ xử lý lỗi cô lập bản nháp mới nhập ở Food Detail khi chờ xác nhận phiên hoặc khi quan sát phiên gặp lỗi. Giữ nguyên các chức năng đã đạt ở Task 4.1.3. Chưa làm Authentication, Checkout, thay đổi schema, refactor diện rộng, commit, push hoặc deploy.

## 1. Chuẩn bị

1. Đọc `AGENTS.md`. Trước khi khám phá source, gọi `codegraph_explore` với `projectPath` tuyệt đối `C:/BACKUP/IdeaProjects/UILoveFoodApp`. Dùng CodeGraph xác định đường gọi từ `FoodDetailRoute` tới `FoodDetailViewModel`, `ObserveActiveGuestCartUseCase`, `CartRepositoryImpl`, DAO và test liên quan. Nếu CodeGraph không khả dụng hoặc lỗi, báo và hỏi trước khi tiếp tục phân tích source mà không có CodeGraph.
2. Đọc `docs/foodapp-development-plan.md`, `docs/task-04-1-3-antigravity-prompt.md`, `docs/task-04-1-3-review-fixes-report.md`, `docs/firebase-emulator-setup.md` và README của gói Codex bên dưới. Ghi HEAD, `git status --short -uall`, snapshot và SHA-256 trước sửa. Mốc review là HEAD `d7fa55f` cộng toàn bộ thay đổi chưa commit tới 4.1.3, gồm file untracked. Giữ nguyên công việc và bằng chứng cũ. Không reset, stash, clean hoặc checkout đè file.
3. **Bắt buộc sử dụng Android CLI và Android Skills thực tế.** Chạy `android info`, `android skills list`, `android skills find testing`, `android skills find compose`, `android skills find room`, `android sdk list`, `android emulator list`. Đọc và áp dụng `SKILL.md` của `android-cli`, `testing-setup` và skill phù hợp có sẵn. Dùng CLI kiểm tra layout, cài/chạy ứng dụng hoặc chụp ảnh trên cả hai AVD. Mở xem ảnh trước khi kết luận. Bổ sung ADB, logcat và Gradle. Ghi phiên bản, đường dẫn skill và cách áp dụng.

## 2. Chạy test gốc trước và sau sửa

Dùng PowerShell tại root dự án. Kiểm tra hash và đọc init script trước khi chạy. File `task-04-1-3-relative.patch` trong ZIP chỉ để đối chiếu, **không áp vào working tree**.

```powershell
$zip = 'docs/asset-review/task-04-1-3-codex-review.zip'
$sha = '6BFC4863BEDD2DCFE501AFA15DFEF672F7F7266FB6599C2155B7A96130A18F9A'
if ((Get-FileHash -LiteralPath $zip -ErrorAction Stop).Hash -ne $sha) { throw 'Sai SHA-256' }
$work = Join-Path $env:TEMP ("foodapp-414-" + [guid]::NewGuid().ToString('N'))
Expand-Archive -LiteralPath $zip -DestinationPath $work -ErrorAction Stop
$r = Join-Path $work 'review-413'
Get-Content "$r/README.md","$r/probe.gradle","$r/room.gradle" -Encoding UTF8
```

Chạy riêng JVM và Android. Mỗi lượt Android chỉ dùng một AVD tạm, lần lượt `Pixel_7a` API 35 và `Pixel_8_Pro` API 36, với Firebase Emulator demo đã chuẩn bị theo mục 5. Lưu exit code, XML và log của từng lượt trước khi bị ghi đè.

```powershell
.\gradlew.bat --max-workers=2 --no-configuration-cache --init-script "$r/probe.gradle" :app:testDebugUnitTest --tests "*CodexGuest413" --rerun
.\gradlew.bat --max-workers=2 --no-configuration-cache --init-script "$r/room.gradle" :app:connectedDebugAndroidTest --rerun "-Pandroid.testInstrumentationRunnerArguments.class=com.example.foodapp.feature.CodexRoom413"
```

Mốc Codex là **0/2 JVM và 0/2 trên từng AVD**, đều thất bại tại assertion kiểm tra dữ liệu giỏ. Không tính lỗi build, timeout, thiếu test hoặc không đi qua điểm chặn là tái hiện thành công.

| Kịch bản | JVM | Compose + Room | Dữ liệu sai thực tế trong giỏ B |
|---|---|---|---|
| Trì hoãn lần quan sát owner đầu tiên ở Detail | `editWhileOwnerPendingThenOwnerSwitches` | `freshEditWithDelayedFirstOwner` | `[(B, 1), (PRIVATE_A_LIVE, 2)]` |
| Lần quan sát đầu tiên ném ngoại lệ, các lần sau hoạt động | `firstDetailObservationFailsThenOwnerSwitches` | `freshEditWithFailedFirstObservation` | `[(B, 1), (PRIVATE_A_ERROR, 2)]` |

Cả hai bắt đầu với **bản nháp trống**. A có badge 2, tăng số lượng Detail lên 2 và nhập ghi chú riêng. Đổi Room sang B với dòng `B × 1`. Badge đã về 1. Trong ca trì hoãn, mở chặn lúc này. B nhấn Thêm vào giỏ và nhận dữ liệu của A. Đây là dữ liệu mới nhập trong phiên đang chạy, khác với lỗi đọc lại ghi chú cũ từ `SavedStateHandle` đã sửa ở 4.1.3.

## 3. Yêu cầu sửa tận gốc

Rà `FoodDetailViewModel.kt` quanh dòng 126–143, 265–304, 331–396, 709–739 và 792–800. Kiểm tra cả route, luồng badge và transaction nếu liên quan. Tự chọn thiết kế nhỏ nhất đáp ứng các điều kiện sau.

- **Cùng danh tính phiên.** Bản nháp, badge và thao tác ghi phải nhất quán về owner. Không suy ra owner từ số lượng badge. Phân biệt đang xác định, lỗi đọc, đã xác nhận chưa có guest và đã xác nhận guest cụ thể.
- **Chỉnh sửa sớm.** Không gán mù quáng dữ liệu đang nhập cho owner đầu tiên trả về. Chỉ giữ chỉnh sửa khi chứng minh được đúng phiên và đúng món. Nếu chưa thể xác minh, ngăn gửi hoặc loại bỏ dữ liệu không rõ chủ. Giữ khả năng B chỉnh sửa hợp lệ khi đã xác định B từ nguồn tin cậy dù một luồng khác còn chậm. Không vô hiệu hóa toàn bộ Detail để né race.
- **Đổi phiên.** Xóa cả dữ liệu bộ nhớ và trạng thái đã lưu của A, đặt note rỗng và quantity 1, xóa xác nhận giá, notice, sự kiện chờ và hủy job cũ. Không hiển thị dữ liệu A khi UI đã chuyển sang B. Chặn cả emission cũ trả muộn và trường hợp đổi phiên giữa lúc nhấn thêm, xác minh và ghi Room.
- **Lỗi quan sát.** Rà `observeActiveGuestOwner().catch { ... }`. Không để luồng kết thúc âm thầm khiến badge và Detail khác phiên. Có đường phục hồi tại màn hình hiện tại. Không nuốt `CancellationException`, không lặp vô hạn, không nhân listener khi retry hoặc recompose. Không gọi `startNewGuestSession()` để chữa lỗi.
- **Trước khi ghi.** Đối chiếu phiên của thao tác và bản nháp với owner hiện hành. Chỉ so note và quantity là chưa đủ. Giữ transaction tạo giỏ đầu tiên, rollback, kiểm tra hiệu lực khi mất kết nối và thay đổi món. Không giữ transaction Room trong lúc chờ mạng.

## 4. Test hồi quy bắt buộc

- Đưa cả hai ca mới vào bộ test cố định JVM và Android. Dùng `CompletableDeferred`, thời gian ảo và điều kiện chờ xác định. Trên Android phải có thao tác thật qua Compose và đọc lại Room SQLite. Chứng minh chốt chặn thực sự hoạt động.
- Kiểm tra UI, `SavedStateHandle`, badge, event và dữ liệu Room. Trước thao tác mới hợp lệ của B, giỏ B chỉ có `B × 1`. Khi B gửi bản nháp sạch, không được có ghi chú hoặc số lượng của A. Sau khi phục hồi, B nhập ghi chú riêng và thêm thành công đúng một lần.
- Thử A → B với **badge bằng nhau**, A → chưa có guest → B, đổi khi đang chờ ghi, cùng owner nhận kết quả muộn, lỗi rồi retry, nhiều collector, xoay màn hình và tạo lại ViewModel. Giữ khả năng tạo giỏ đầu tiên khi đã xác nhận chưa có owner. Không làm hỏng trường hợp B chỉnh sửa trước khi luồng riêng của Detail trả về trong các test 4.1.3.
- Mục tiêu `CodexGuest413` 2/2 và `CodexRoom413` 2/2 trên mỗi máy. Test gốc chặn lần đăng ký đầu tiên và có giả định về thứ tự listener. Nếu đổi kiến trúc làm điểm chặn hoặc điều kiện UI cũ không còn hợp lệ, chạy và báo riêng kết quả gốc, bổ sung test tương đương theo kiến trúc mới và chứng minh cả đường từ chối lẫn đường hợp lệ. Không sửa ZIP, đổi thứ tự listener chỉ để qua test, bỏ assertion, thêm sleep, tăng timeout hoặc gộp lần chạy lại thành PASS.

## 5. Kiểm chứng cuối và bàn giao

- Chỉ dùng dữ liệu giả, RTDB Emulator `demo-uilovefoodapp` cục bộ, instance Node, harness và Android tách riêng. Xác minh endpoint loopback, hub, PID, namespace và quyền sở hữu trước khi ghi. Không chạm production, Rules, seed chuẩn, backup, `google-services.json` hay cấu hình mạng release. Không xóa DB để qua test.
- Format toàn bộ file code thêm/sửa bằng ktfmt 0.54 `--kotlinlang-style`, kiểm tra `--dry-run --set-exit-if-changed`. Không format cả repo. Sau format chạy lại hai bộ mới cùng các lệnh hồi quy ở mục 2 và 4 của prompt 4.1.3. Dùng thư mục giải nén riêng hoặc đặt lại biến `$r` khi chuyển giữa các gói.
- Mốc so sánh gồm build Debug/Release, JVM 113/113, instrumented 47/47 mỗi AVD, lint 0 lỗi/36 cảnh báo, validator 23/23, acceptance 18/18, Node 57/57 hai lượt, harness 8/8. Chạy lại `CodexGuest41`, `CodexGuest411Extra`, `CodexGuest412`, `CodexRoom412`, `CodexPreVerify412` và `Review411Stress` với 30 cập nhật giá mỗi AVD. Phân biệt điểm chặn cũ ở `CodexGuest411Extra` với ca thay thế trong `CodexGuest412`. Lặp test IME `task412_p202` 10 lượt API 36 và 5 lượt API 35. Không tính probe ngoài repo vào số test chính thức.
- Kiểm tra `git diff --check`, whitespace untracked, CodeGraph sync/cycles với đường dẫn tuyệt đối và cấu hình release. Build lại APK test chuẩn không gắn init script. Khôi phục seed, font, hướng màn hình và chỉ dọn tài nguyên do phiên tạo.
- Viết **`docs/task-04-1-4-review-fixes-report.md`**. Kèm bảng trước/sau theo từng ca, nguyên nhân, file/hàm/dòng, trình tự owner và trạng thái UI/Room, lệnh, phiên bản, exit code, số pass/fail/skip, lỗi trung gian và giới hạn. Phân biệt fake, Room thật, RTDB Emulator và thao tác UI. Không suy diễn đã kiểm thử Firebase Auth thật.
- Lưu XML đã lọc thông tin máy, log, ảnh và SHA-256 trong `docs/asset-review/task-04-1-4/`. Tạo diff riêng từ snapshot đầu 4.1.4 với đường dẫn tương đối `a/app/...` và `b/app/...`, không lẫn cảnh báo Git hay đường dẫn máy cá nhân. Xác minh `git apply --reverse --check` trên bản cuối, không áp patch lên workspace.
- Nếu có blocker, tiếp tục phần độc lập. Báo rõ PASS, PARTIAL, FAIL, BLOCKED hoặc NOT RUN. Đánh giá riêng điều kiện sang Task 5 và phát hành production. Trả lời cuối bằng tiếng Việt, nêu đường dẫn báo cáo và dừng để Codex review độc lập.
