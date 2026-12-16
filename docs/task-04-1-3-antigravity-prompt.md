# Task 4.1.3 — Cô lập bản nháp guest, hủy yêu cầu cũ và phục hồi giỏ hàng

Bạn là **Senior Android Engineer** phụ trách Kotlin, Jetpack Compose, MVVM/Hilt, Coroutines/Flow, Room và Firebase Realtime Database. Hãy trực tiếp triển khai Task 4.1.3 trong `C:\BACKUP\IdeaProjects\UILoveFoodApp`. Chịu trách nhiệm từ tái hiện, xác định nguyên nhân, sửa code, viết regression test, format đến kiểm chứng trên hai AVD. Viết báo cáo tiếng Việt UTF-8 tại **`docs/task-04-1-3-review-fixes-report.md`** và lưu bằng chứng tại `docs/asset-review/task-04-1-3/`.

Mục tiêu là xử lý **3 lỗi chức năng và 1 test thiếu ổn định** sau review 4.1.2. Giới hạn thay đổi trong phạm vi này. Chưa làm Authentication, Checkout hoặc tính năng mới. Không commit, push hay deploy. Dừng để Codex review độc lập sau bàn giao.

## 1. Chuẩn bị và công cụ bắt buộc

1. Đọc `AGENTS.md`. Trước khi khám phá source, gọi CodeGraph `codegraph_explore` với `projectPath` tuyệt đối `C:/BACKUP/IdeaProjects/UILoveFoodApp`. Dùng CodeGraph để xác định caller, đường gọi, phụ thuộc và phạm vi ảnh hưởng từ route Compose qua ViewModel, use case, repository đến Room và Firebase. Nếu CodeGraph lỗi hoặc không khả dụng, báo lỗi và hỏi trước khi tiếp tục phân tích source mà không có CodeGraph.
2. Đọc `docs/foodapp-development-plan.md`, `docs/task-04-1-2-antigravity-prompt.md`, `docs/task-04-1-2-review-fixes-report.md`, bằng chứng 4.1.2, `docs/firebase-emulator-setup.md` và README trong các ZIP bên dưới. Ưu tiên kết quả tái hiện độc lập khi báo cáo cũ và hành vi thực tế khác nhau.
3. Ghi HEAD thực tế, `git status --short -uall` và chụp mốc toàn bộ working tree trước sửa, gồm tracked và untracked. Khi Codex review, HEAD là `d7fa55f` cộng thay đổi chưa commit của 4.1–4.1.2. Lưu danh sách và SHA-256 để tách diff riêng 4.1.3. Không reset, clean, stash, checkout đè file hoặc làm mất thay đổi có sẵn.
4. **Bắt buộc sử dụng Android Skills và Android CLI thực tế.** Kiểm tra công cụ bằng các lệnh dưới đây. Đọc và áp dụng `SKILL.md` của `android-cli`, `testing-setup` cùng skill phù hợp tìm được cho Compose, Room, IME hoặc adaptive UI. Nếu tên lệnh khác theo phiên bản, dùng `--help` để tìm lệnh tương ứng. Ghi rõ giới hạn nếu thiếu công cụ.

```powershell
android info
android skills list
android skills find testing
android skills find compose
android skills find room
android sdk list
android emulator list
```

Dùng Android CLI để kiểm tra thiết bị, cài/chạy app, lấy `android layout` và ảnh trước/sau thao tác trên cả hai AVD. Xem trực tiếp từng ảnh dùng làm bằng chứng. Dùng Gradle, ADB, logcat và các công cụ chẩn đoán cần thiết để bổ sung. Báo cáo phải có phiên bản, đường dẫn skill, lệnh thực chạy và quyết định kỹ thuật dựa trên kết quả.

## 2. Tái hiện bằng bộ test Codex

Dùng PowerShell tại root dự án. Giải nén riêng dưới thư mục tạm, giữ nguyên ZIP gốc. Kiểm tra init script và nguồn test trước khi chạy. Không thêm các init script này vào build thường xuyên.

```powershell
$work = Join-Path $env:TEMP ("foodapp-413-" + [guid]::NewGuid().ToString('N'))
$packs = @{
    '4-1' = @('task-04-1-codex-review.zip','66EC3308AB96F2E4710982702CFDD2FCAC273AA14592B7D03112D7EE8D73AF9B')
    '4-1-1' = @('task-04-1-1-codex-review.zip','5C443857C89B5A8E279CAC9027FE9CE87562F92033BD2A15EA0E0964CF89348A')
    '4-1-2' = @('task-04-1-2-codex-review.zip','C29CA57D343F76C85C8295FB33FD8350201350BC27F36ECDB73CF95062F63183')
}
foreach ($key in $packs.Keys) {
    $zip = Join-Path 'docs/asset-review' $packs[$key][0]
    if ((Get-FileHash -LiteralPath $zip -ErrorAction Stop).Hash -ne $packs[$key][1]) {
        throw "Sai SHA-256 $zip"
    }
    Expand-Archive -LiteralPath $zip -DestinationPath "$work/$key" -ErrorAction Stop
}
$old = "$work/4-1/task-4-1-review"
$prev = "$work/4-1-1/review-411"
$r = "$work/4-1-2/review-412"
Get-Content "$r/README.md" -Encoding UTF8
```

Chạy riêng từng lệnh. **Trước khi sửa**, ưu tiên ba lệnh của gói 4.1.2 trên JVM và AVD, tái hiện test P3-02 và lưu XML. **Sau khi format**, chạy lại tất cả các bộ. Lưu exit code, XML và log vào thư mục riêng cho từng lượt trước khi Gradle ghi đè. Xác minh XML có đúng tên và số test. Không gộp hai lớp Android vào cùng một tham số vì lần review trước runner chỉ chạy một lớp.

```powershell
.\gradlew.bat --max-workers=2 --no-configuration-cache --init-script "$r/probe.gradle" :app:testDebugUnitTest --tests "*CodexGuest412" --rerun
# Chỉ chạy các lệnh Android sau khi đã chuẩn bị emulator an toàn theo mục 4.
.\gradlew.bat --max-workers=2 --no-configuration-cache --init-script "$r/room.gradle" :app:connectedDebugAndroidTest --rerun "-Pandroid.testInstrumentationRunnerArguments.class=com.example.foodapp.feature.CodexRoom412"
.\gradlew.bat --max-workers=2 --no-configuration-cache --init-script "$r/room.gradle" :app:connectedDebugAndroidTest --rerun "-Pandroid.testInstrumentationRunnerArguments.class=com.example.foodapp.data.CodexPreVerify412"
.\gradlew.bat --max-workers=2 --no-configuration-cache --init-script "$old/probe.gradle" :app:testDebugUnitTest --tests "*CodexGuest41" --rerun
.\gradlew.bat --max-workers=2 --no-configuration-cache --init-script "$prev/probe.gradle" :app:testDebugUnitTest --tests "*CodexGuest411Extra" --rerun
.\gradlew.bat --max-workers=2 --no-configuration-cache --init-script "$prev/stress.gradle" :app:connectedDebugAndroidTest --rerun "-Pandroid.testInstrumentationRunnerArguments.class=com.example.foodapp.data.Review411Stress"
```

| Bộ kiểm thử | Mốc Codex trước sửa | Tiêu chí sau sửa |
|---|---|---|
| `CodexGuest412` | 1/4 đạt, 3 lỗi tại assertion | 4/4 |
| `CodexRoom412` | Lộ ghi chú trên cả hai AVD, lỗi retry trên API 36 | 2/2 trên từng AVD |
| `CodexPreVerify412` | API 36 thất bại `beforeVerify`, đạt `rollbackAfterCreation` | 2/2 trên từng AVD |
| `CodexGuest41` và `CodexGuest411Extra` | 3/3 và 3/4 | Giữ 6 test hợp lệ đạt, báo riêng test có điểm chặn cũ |
| `Review411Stress` | Không bỏ sót lần cập nhật nào | 0/30 bỏ sót trên từng AVD |

Test gốc `guestAppearsWhileQueuedForFirstOwner` trong `CodexGuest411Extra` dừng ở dòng 100 vì luồng tạo phiên đã chuyển sang `addItemToNewFirstGuestIfNone`. Test cùng tên trong `CodexGuest412` đã chuyển điểm chặn sang `onAddFirstGuestItemHook` và phải đạt. Không gọi lại API cũ để làm test xanh. Báo đúng kết quả gốc, kể cả exit 1. Nếu refactor làm thay đổi điểm chặn khác, chứng minh bằng test tương đương vẫn đi qua đúng thời điểm lỗi và giữ nguyên kỳ vọng nghiệp vụ. Lỗi biên dịch, chạy thiếu test hoặc không chạm điểm chặn không được tính là tái hiện thành công.

## 3. Bốn vấn đề cần xử lý

### P2-01 — Ghi chú A được gắn lại cho B khi khôi phục Detail

Rà `FoodDetailViewModel.kt`, đặc biệt `incrementQuantity`, `decrementQuantity`, `updateNote`, `onActiveGuestOwnerObserved`, `extractPendingRestoredDraft`, `persistDraftOwnerMarker` và `SavedStateHandle`.

- Tái hiện `staleSavedNoteReassignedToB` và `rotatedDraftCrossesGuest`. A nhập `PRIVATE_A`. Khôi phục Detail khi B active, trì hoãn emission owner đầu tiên, B tăng số lượng lên 2, rồi cho Room xác nhận B. UI trống nhưng handle còn note A với marker B. Tạo lại ViewModel từ handle và thêm món khiến giỏ B chứa `PRIVATE_A × 2`.
- Bảo đảm owner, foodId, note và quantity luôn thuộc cùng một bản nháp hợp lệ. Khi có chỉnh sửa trước lúc xác nhận owner, loại dữ liệu chưa được phép khôi phục, đồng bộ đầy đủ cả các trường chưa chỉnh sửa. Không đổi riêng marker trên dữ liệu cũ. Không để UI lộ dữ liệu tạm thời trong lúc Loading.
- Giữ thao tác hợp lệ của B. Khi B chỉ tăng số lượng, note phải rỗng và quantity bằng 2 sau khi khôi phục lẫn trong Room. Kiểm tra chiều ngược lại khi B chỉ sửa note và A từng chọn số lượng lớn. Kiểm tra marker thiếu, foodId sai, cùng owner, chưa có owner tạo giỏ đầu tiên, A → B và A → không có phiên → B. Giữ cơ chế xóa notice, xác nhận giá, event và job cũ.
- Kiểm tra UI, handle và dữ liệu Room trước/sau khi tạo lại ViewModel. Phân biệt mô phỏng saved state, xoay màn hình và process death thật.

### P2-02 — Yêu cầu cũ vẫn ghi sau reconnect khi đang chờ đọc owner

Rà `FoodDetailViewModel.requestAddToCart`, `CartViewModel.incrementQuantity`, `confirmUpdateItemPrice`, `FoodRepositoryImpl.verifyOrderableFoodForCart`, `verifyMutex` và điều kiện ghi tại transaction Room.

- Tái hiện `backgroundBeforeVerify` và `beforeVerify`. Chặn lần đọc owner đầu tiên sau khi nhấn thêm, khi chưa verify. Gọi background, ngắt kết nối, phục hồi foreground và Verified rồi mở chặn. Trên RTDB Emulator + Room, epoch 0 → 3 nhưng giỏ từ `[Ít cay]` thành `[Ít cay, PRE_VERIFY]`.
- Gắn yêu cầu với trạng thái hiệu lực tại thời điểm nhận thao tác người dùng, trước khi chờ coroutine, đọc Room hoặc xếp hàng tại mutex. Xác minh lại sau các điểm chờ quan trọng và sát thao tác ghi. Không cấp hiệu lực mới cho yêu cầu cũ chỉ vì verify sau đó thành công. Giữ kiểm tra phiên, foreground, kết nối, giá, tồn kho, thay đổi món rồi phục hồi và bảo vệ trong transaction. Không giữ transaction khi gọi mạng.
- Viết test riêng cho thêm, tăng và cập nhật giá. Bao phủ chờ trước verify, chờ mutex và sau verify. Nếu thao tác cũ mất hiệu lực, không ghi, không phát thành công giả, giải phóng trạng thái bận và không tự retry khi resume. Người dùng nhấn lại phải thành công đúng một lần. Hai thao tác hợp lệ trên hai món khác nhau vẫn hoạt động. Không chỉ so sánh generation bằng phép bằng tuyệt đối.

### P3-01 — Nút Thử lại không đọc lại owner sau lần đọc đầu thất bại

Rà `ObserveActiveGuestCartUseCase.observeCartStateVerifiedOnStart`, `retryTrigger`, `CartViewModel.retryCartRead`, CartRoute và các collector badge Home/Detail.

- Tái hiện `retryInitialRead` và `retryAfterFirstReadError`. Chỉ lần đọc owner đầu tiên ném lỗi. B có 2 món tính theo tổng số lượng. Sau khi bấm Thử lại, mã hiện tại vẫn chỉ có 1 lần đọc và giữ `ReadError`, badge 0.
- Đảm bảo retry khởi động lại cả bước xác minh owner ban đầu dù flow cũ đã kết thúc. Khôi phục ngay trên màn hình hiện tại. Trong lúc đọc lại chỉ hiển thị trạng thái an toàn. Khi thành công, giỏ B và badge 2 phải đúng, tiếp tục nhận cập nhật Room.
- Kiểm tra lỗi liên tiếp, bấm nhanh, đổi owner giữa hai lượt và nhiều collector. Không nhân listener, không tự lặp retry khi recompose, không nuốt cancellation, không phát lại nội dung, dialog hoặc ghi chú A. Retry giỏ độc lập với retry menu và StoreSettings.

### P3-02 — Test Compose P2-02 không ổn định trên API 36

Test `CartScreenAndNavigationComposeTest.task412_p202_realRoomCompose_detailDraftResetsOnOwnerSwitch_andBAddsWithoutLeakingGuestA` từng thất bại tại dòng 761, kỳ vọng 2 nhưng nhận 1 ngay sau nhấn tăng, trước bước đổi guest. Ba lần chạy riêng và lần chạy lại toàn bộ đều đạt.

- Kiểm tra logcat, semantics, layout, vị trí nút, IME, focus, cuộn, trạng thái enabled và thời điểm nhận click. Phân biệt lỗi test với lỗi ứng dụng. Nếu không tái hiện, ghi giới hạn và bằng chứng, không khẳng định nguyên nhân chưa chứng minh.
- Giữ thao tác thật qua Compose và các assertion về số lượng, note, badge và Room. Đồng bộ theo điều kiện có ý nghĩa. Không thay click bằng gọi ViewModel trực tiếp trong test này, bỏ assertion, tăng timeout, thêm sleep, nhấn lặp đến khi đạt hoặc retry tự động để che lỗi.
- Sau format, chạy riêng test trên **10 lượt liên tiếp API 36 và 5 lượt API 35**, sau đó chạy full suite trên từng AVD. Xác nhận mỗi lượt thật sự chạy bằng `--rerun` và XML mới. Giữ bằng chứng mọi lần thất bại, kể cả khi lượt sau đạt. Báo tỉ lệ quan sát được.

## 4. Hồi quy và an toàn dữ liệu

- Chạy lần lượt trên bản tạm `Pixel_7a` API 35 và `Pixel_8_Pro` API 36. Chỉ dùng dữ liệu giả và RTDB Emulator project `demo-uilovefoodapp`. Tách instance Node, harness và Android. Android dùng cổng host 9000 qua `10.0.2.2`. Xác minh loopback, hub, PID, quyền sở hữu, namespace và project trước thao tác ghi. Test phá dữ liệu chỉ chạy trên namespace test cô lập. Duy trì cùng instance Node trong cả hai lượt Node. Harness tự tạo instance riêng.
- Không truy cập hoặc thay đổi production, không deploy Rules, không sửa seed chuẩn, backup, `google-services.json` hoặc hạ bảo vệ mạng. Giữ schema Room v2, migration 1 → 2, dữ liệu tài khoản và biên nhận merge. Không dùng destructive migration, xóa DB để qua test hoặc đưa TinyDB trở lại.
- Đưa các kịch bản hồi quy mới vào test cố định của dự án. Dùng fake và thời gian ảo với `CompletableDeferred` để kiểm soát thứ tự, kết hợp Compose, Room SQLite và RTDB Emulator thật. Giữ kiểm tra tạo phiên nguyên tử và rollback sau tạo bằng callback lần đầu true, lần hai false, không có guest mồ côi, lần thêm mới hợp lệ thành công.
- Format tất cả file code thêm/sửa, gồm untracked. Dùng ktfmt 0.54 `--kotlinlang-style`, xác nhận lại với `--dry-run --set-exit-if-changed`. Không format toàn repo hoặc thêm plugin. Sau format, chạy các probe mục 2 và lệnh dưới theo từng giai đoạn. Đặt hai biến URL rõ ràng sau khi kiểm tra instance tương ứng, không chạy với biến rỗng.

```powershell
node scripts/firebase/validate-seed.mjs --self-test
node scripts/firebase/verify-emulator-acceptance.mjs --emulator-url $env:FOODAPP_TEST_EMULATOR_URL
node --test scripts/firebase/tests/*.test.mjs
node --test scripts/firebase/tests/*.test.mjs
node scripts/firebase/verify-review-findings.mjs
node scripts/firebase/import-seed-emulator.mjs --emulator-url $env:FOODAPP_ANDROID_EMULATOR_URL
.\gradlew.bat --max-workers=2 :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebugAndroidTest --continue
.\gradlew.bat --max-workers=2 :app:connectedDebugAndroidTest --rerun "-Pandroid.testInstrumentationRunnerArguments.class=com.example.foodapp.feature.CartScreenAndNavigationComposeTest#task412_p202_realRoomCompose_detailDraftResetsOnOwnerSwitch_andBAddsWithoutLeakingGuestA"
.\gradlew.bat --max-workers=2 :app:connectedDebugAndroidTest --rerun
git diff --check
git status --short -uall
codegraph sync "C:/BACKUP/IdeaProjects/UILoveFoodApp"
codegraph cycles "C:/BACKUP/IdeaProjects/UILoveFoodApp"
```

- Mốc 4.1.2 gồm 23 validator, 18 acceptance, 57 Node mỗi lượt, 8 harness, 107 JVM, 44 instrumented mỗi AVD và lint 0 lỗi/36 cảnh báo. Giải thích thay đổi số lượng, tách test ngoài repo, không bỏ qua test. Kiểm tra cả whitespace untracked. Xác minh release không chứa cấu hình emulator của app.
- Rà lại resume trước/sát/sau 5 giây với và không có collector khác, badge 99+, giới hạn 1–99, merge ghi chú, giá và phí giao, hết hàng, giảm/xóa offline, thao tác nhanh, xoay màn hình, ngang/dọc font 1.0 và 1.5 có IME, TC18 với PID trước/sau và TC28. Kiểm tra Logcat. Không suy diễn E2E Auth từ kiểm thử guest.
- Kết thúc bằng APK test chuẩn không gắn init script tạm. Khôi phục seed và đối chiếu, khôi phục font/hướng màn hình, chỉ dọn tài nguyên do phiên tạo. Nếu có sửa code sau kiểm thử, format và chạy lại phần bị ảnh hưởng trên bản cuối.

## 5. Bàn giao

Viết `docs/task-04-1-3-review-fixes-report.md` để Codex có thể kiểm chứng độc lập. Dùng đường dẫn tương đối tới bằng chứng trong `docs/asset-review/task-04-1-3/`.

1. Bảng trước/sau theo 4 ID, mức độ, nguyên nhân đã xác minh, file/hàm/dòng và cách sửa. Ghi rõ phần còn chưa chắc chắn.
2. Với từng lỗi, ghi trình tự thao tác, owner, bản nháp UI/handle, epoch và trạng thái kết nối, số lần đọc/ghi, kết quả Room và event. Ghi cả nhánh từ chối và thao tác hợp lệ sau đó.
3. Danh sách file, diff riêng 4.1.3 so với snapshot đầu task, hash trước/sau, phiên bản công cụ, Android Skills đã áp dụng, lệnh, exit code, tên test, số pass/fail/skip. Đính kèm XML đã lọc thông tin máy, log cần thiết, ảnh Android CLI từng AVD, kết quả format, lint, release và dọn tài nguyên. Tách lỗi trung gian khỏi kết quả cuối.
4. Phân loại PASS, PARTIAL, FAIL, BLOCKED hoặc NOT RUN. Khi có blocker, tiếp tục phần độc lập. Đánh giá riêng điều kiện sang Authentication và khả năng phát hành production. Chưa xác nhận hoàn tất nếu còn lỗi cô lập dữ liệu, ghi yêu cầu cũ, retry hỏng hoặc thiếu bằng chứng quan trọng.

Trả lời cuối bằng tiếng Việt, ghi ngắn gọn kết quả từng ID, kiểm thử, giới hạn và đường dẫn báo cáo. Chưa commit, chưa push, chưa bắt đầu Authentication.
