# Task 4.0.1 — Cô lập phiên giỏ vãng lai và lọc thông tin URL trong log

Bạn là Antigravity. Hãy trực tiếp sửa hai lỗi sau review độc lập Task 4.0 trong `C:\BACKUP\IdeaProjects\UILoveFoodApp`, viết test hồi quy cố định, format, chạy kiểm thử và bàn giao báo cáo tiếng Việt UTF-8 tại **`docs/task-04-0-1-review-fixes-report.md`**. Hoàn thành cả hai phần trong cùng nhiệm vụ. Chưa triển khai Task 4.1.

## 1. Chuẩn bị và giới hạn phạm vi

1. Đọc `AGENTS.md`. Trước khi khám phá source, gọi CodeGraph `codegraph_explore` với `projectPath` tuyệt đối `C:/BACKUP/IdeaProjects/UILoveFoodApp`. Dùng CodeGraph kiểm tra callers, đường gọi, phụ thuộc và test của cả hai lỗi. Tuân thủ hướng dẫn trong AGENTS.md nếu CodeGraph lỗi. Đọc `docs/foodapp-development-plan.md`, `docs/task-04-0-antigravity-prompt.md`, `docs/task-04-0-room-cart-foundation-report.md`, `docs/firebase-data-schema.md` và `docs/firebase-emulator-setup.md`.
2. Ghi HEAD, `git status --short -uall`, snapshot và SHA-256 trước sửa của file liên quan, kể cả untracked. Giữ nguyên thay đổi từ các task trước. Không tự commit, push, reset, stash, clean hoặc ghi đè báo cáo cũ.
3. **Bắt buộc sử dụng Android CLI và Android Skills thực tế.** Chạy các lệnh bên dưới. Đọc và áp dụng `SKILL.md` của `android-cli`, `testing-setup` và skill liên quan nếu có. Dùng `android layout` và `android screen capture` trên cả hai AVD, mở xem ảnh, dùng `android analyze` kiểm tra APK theo cú pháp phiên bản đã cài. Ghi lại lệnh, phiên bản, skill và cách áp dụng. Có thể dùng Gradle và ADB bổ trợ.

```powershell
android info
android skills list
android skills find testing
android skills find room
android skills find firebase
android sdk list
android emulator list
```

4. Giữ kiến trúc MVVM, Hilt, Room và KSP. Chỉ sửa code, schema, cấu hình và test liên quan hai phát hiện. Giữ UI hiện tại dùng TinyDB, không dual-write, không nhập hoặc xóa `CartList` hay `CartList_v2`. Chưa làm màn hình giỏ, badge, Auth, checkout hoặc chuyển UI sang Room. Không đổi quy tắc giá, ghi chú, giới hạn 1–99 hoặc bước xác minh realtime trước khi thêm món.
5. Dùng AVD tạm `Pixel_7a` API 35 và `Pixel_8_Pro` API 36, dữ liệu giả và Firebase RTDB Emulator thật do phiên tạo trên loopback. Tách instance Node, harness và Android. Không chạm production, deploy, sửa seed chuẩn, Rules chính thức, backup hoặc `google-services.json`. Không ghi bí mật vào log, ảnh, diff hay báo cáo.

## 2. P2-01 — Retry cũ lấy nhầm giỏ guest mới sau khi gộp thất bại

Rà `CartOwner.kt`, `CartItem.kt`, `CartEntity.kt`, `GuestCartMergeEntity.kt`, `CartDao.kt`, `CartEntityMapper.kt`, `CartRepository.kt`, `CartRepositoryImpl.mergeGuestCartToAccount()`, `AppDatabase.kt`, DI và các test liên quan.

Hiện mọi guest dùng chung `owner_key = "guest"`. `guestSessionId` chỉ dùng tra biên nhận đã gộp. Một lần gộp bị rollback chưa có biên nhận, nên lần retry có thể đọc và xóa toàn bộ giỏ guest hiện tại. Test cũ chỉ bảo vệ được retry sau khi đã ghi biên nhận thành công.

### 2.1. Tái hiện trước khi sửa

Đưa test `staleSessionCannotMoveNewGuestCart` vào bộ instrumented test của repo. Dùng Room in-memory thật và repository thật. Codex đã tái hiện trên cả hai AVD.

| Bước | Dữ liệu hoặc thao tác |
|---|---|
| 1 | Tài khoản A có 99 `food_001`, ghi chú rỗng. |
| 2 | Phiên guest `old` thêm 1 `food_001` cùng ghi chú. |
| 3 | Gộp `old` vào A. Phải nhận `QuantityLimitExceeded`, không thay đổi dữ liệu hai bên và chưa ghi biên nhận thành công. |
| 4 | Xóa giỏ cũ, kết thúc phiên `old` và bắt đầu phiên `new`. Trước sửa, mô phỏng bằng `clearCart(CartOwner.Guest)` rồi thêm lại như API hiện tại. |
| 5 | Phiên `new` thêm 2 `food_016` với ghi chú `new guest`. Lưu snapshot A, B, guest mới và biên nhận. |
| 6 | Retry yêu cầu cũ `mergeGuestCartToAccount("old", A)`. |

**Trước sửa**, reviewer nhận `Merged(mergedLineCount=1, mergedTotalQuantity=2)`, A có cả `food_001` lẫn `food_016` và guest mới trống.

**Sau sửa**, retry cũ phải bị từ chối hoặc trả kết quả an toàn có ý nghĩa rõ ràng. A vẫn chỉ có 99 Pizza, guest mới vẫn có 2 Burger đúng ghi chú, B không đổi. Không ghi nhận gộp thành công giả. Gộp hợp lệ của `new` vào B sau đó phải thành công đúng một lần.

### 2.2. Yêu cầu thiết kế

- Gắn dữ liệu guest với phiên ổn định từ lúc tạo giỏ. Có thể dùng khóa chủ giỏ theo phiên, ví dụ `guest:<sessionId>` tách biệt `user:<uid>`, hoặc mô hình tương đương có thể kiểm tra tại DB. Xác định nguồn tạo, lưu, đọc lại, kết thúc và đổi phiên. Mở lại DB hay khởi tạo lại tiến trình phải nhận đúng phiên còn hiệu lực. Không suy ra phiên từ nội dung giỏ, không tạo ID mới mỗi lần retry và không cho tái sử dụng ID đã kết thúc.
- Phân biệt xóa hết món và kết thúc phiên. Rà toàn bộ observe, snapshot, thêm, sửa số lượng, đổi ghi chú, xóa dòng, xóa giỏ và gộp. Yêu cầu giữ ID cũ không được đọc, ghi hoặc xóa dữ liệu phiên mới. Không giữ đường gọi dự phòng biến một ID cũ thành guest hiện tại.
- Kiểm tra biên nhận, phiên nguồn hợp lệ, tài khoản đích, dữ liệu được gộp, xóa đúng dòng nguồn và ghi biên nhận trong cùng transaction Room. Nếu có trạng thái ngoài Room, giải thích và chứng minh cách tránh race/gián đoạn giữa hai nơi lưu. Không chỉ kiểm tra ở ViewModel hoặc bằng biến trong bộ nhớ.
- Giữ retry sau thành công trả `AlreadyMerged` và trường hợp cùng phiên đã gộp vào chủ khác trả `SessionConflict` hoặc kết quả tương đương. Sau thất bại, cho retry hợp lệ khi phiên chưa đổi và nguyên nhân đã được khắc phục. Khi lỗi hoặc vượt 99, rollback toàn bộ. Không đánh dấu thành công trước khi hoàn tất.
- Rà schema v1 và dữ liệu guest cũ dùng khóa `guest`. Nêu chính sách nâng cấp để dữ liệu còn lại không tự chuyển nhầm tài khoản. Nếu cấu trúc DB thay đổi, giữ file schema v1, tăng version, export schema mới bằng KSP, đăng ký migration tường minh và test nâng cấp từ v1. Nếu chỉ đổi cách mã hóa khóa, vẫn kiểm tra DB v1 có dữ liệu thật và chứng minh cách xử lý khóa cũ, tránh bỏ quên dữ liệu. Không dùng destructive migration hoặc xóa DB để qua test.

### 2.3. Test bổ sung bắt buộc

- Chạy lại kịch bản 2.1 sau khi đóng và mở lại DB file thật trước bước retry. Kiểm tra cả lần gộp đầu thất bại do lỗi ghi biên nhận giữa transaction.
- Cùng phiên còn hiệu lực, lần đầu vượt 99, sửa số lượng rồi retry thành công. Retry thêm lần nữa không cộng trùng. Giữ trường hợp guest rỗng, hai tài khoản A/B và các khóa không hợp lệ.
- Kiểm tra đua giữa retry cũ với đổi phiên hoặc gộp phiên mới, hai yêu cầu cùng phiên và hai tài khoản đích khác nhau. Điều phối thứ tự bằng cơ chế đồng bộ xác định, tránh phụ thuộc vào delay. Đối chiếu nội dung từng giỏ và biên nhận sau cùng.
- Kiểm tra CRUD và Flow qua hai phiên. Giữ collector hoạt động trong khi thay đổi dữ liệu để phát hiện phát nhầm dữ liệu giữa các chủ. Giữ test transaction, uniqueness, persistence, overflow, cancellation, Hilt và tương thích TinyDB.

## 3. P3-01 — Thông tin đăng nhập trong URL vẫn xuất hiện ở debug log

Rà `FoodMenuMapper.normalizeSafeImagePath()` và `FoodAsyncImage.kt`, gồm `sanitizeUriForDebugLog`, `onSuccess`, `onError` cùng caller hiển thị ảnh danh mục và món ăn.

Codex đã dùng chuỗi giả `https://demo:dummy@example.org/image.png?test=yes#preview`. Mapper hiện chấp nhận URL. Hàm lọc chỉ cắt query và fragment nên kết quả vẫn giữ `demo:dummy@`. Chỉ dùng chuỗi giả trong test cục bộ, không gửi URL chứa userinfo ra mạng.

- Viết regression test cố định cho cả mapper và hàm lọc log. Ưu tiên helper thuần có thể test trực tiếp. Rà các nhánh ghi log khác có thể in URL gốc hoặc thông báo exception chứa URL.
- Từ chối URL HTTPS có userinfo, kể cả username đơn, username/password, phần userinfo mã hóa và dạng authority bất thường. Giữ ảnh HTTPS hợp lệ và URI asset nội bộ có ký tự đặc biệt. Không nới TLS, cleartext, hostname verification hay điều kiện URL an toàn hiện có.
- Lọc độc lập ở nơi ghi log để vẫn an toàn nếu mapper thay đổi. Chỉ ghi các trường cần thiết như loại nguồn, scheme, host, kích thước và loại lỗi. Tránh in URL gốc, userinfo, path chứa token, query, fragment hay giá trị nhạy cảm khi parse lỗi. Giữ log chẩn đoán chỉ trong debug.
- Test input null, rỗng, lỗi cú pháp, URL có userinfo, query, fragment, path nhạy cảm, URL HTTPS hợp lệ và asset nội bộ. Kiểm tra cả thành công và lỗi. Dùng giá trị đánh dấu giả để khẳng định không lọt qua log. Không bỏ toàn bộ assertion bằng cách chỉ kiểm tra URL đã bị mapper chặn.
- Hồi quy TC28 trên cả hai AVD. Mở asset có `Jalapeño` và khoảng trắng, thử ảnh HTTPS mới dễ nhận biết, URL lỗi hiện placeholder và ảnh HTTPS hợp lệ phục hồi. Xác nhận Coil `dataSource=NETWORK` và ảnh thực tế bằng screenshot trên từng máy. Dùng fixture riêng, giữ log đã lọc, khôi phục dữ liệu trong finally và kiểm tra deep-equal seed chuẩn.

## 4. Format và kiểm thử sau lần sửa cuối

**Bắt buộc format toàn bộ file sửa hoặc thêm trong phạm vi task, kể cả untracked.** Dùng ktfmt 0.54 `--kotlinlang-style` rồi `--dry-run --set-exit-if-changed`. Với MJS dùng Prettier 3.6.2 `--print-width 110 --trailing-comma es5` và `--check`. Nếu sửa Java dùng google-java-format AOSP. Giữ quy ước Gradle/KTS và TOML. Không format thủ công JSON schema sinh bởi Room, không thêm plugin chỉ để format. Nếu còn sửa, format và chạy lại test bị ảnh hưởng.

Kiểm tra guard OS trong test giả. Chạy harness riêng trước khi boot AVD để hạn chế tranh chấp tài nguyên. Thay các placeholder bằng URL loopback đã xác minh. Nếu Android dùng cổng khác 9000, truyền `-PfirebaseEmulatorPort=<PORT_ANDROID>` nhất quán.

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

- Chạy riêng test mới trên cả hai AVD và chạy trọn bộ instrumented test song song trên hai máy. Lưu XML từng lượt trước khi bị ghi đè. Kiểm tra TC03–05, TC17 và TC27 ở tầng dữ liệu, TC28 trên UI, cùng các test realtime, giá lẻ và chặn món hết hàng hiện có. Không hạ assertion, bỏ coverage hoặc chỉ báo cáo lượt chạy lại thành công.
- Baseline Task 4.0 gồm 23 validator, 18 acceptance, 57 Node mỗi lượt, 8 harness, 73 JVM, 29 instrumented mỗi AVD, lint 0 errors và 35 warnings. Ghi số thực tế sau khi thêm test. Phân biệt test của dự án với hai test tạm của reviewer đã được dọn ở vòng trước.
- Chạy CodeGraph sync và kiểm tra cycles với đường dẫn tuyệt đối. Xác nhận hash file được bảo vệ, seed, PID, cổng, thư mục tạm và AVD. Chỉ dọn tài nguyên do phiên tạo sau khi xác minh quyền sở hữu. Nếu bị chặn ở một phần, tiếp tục phần độc lập và báo rõ giới hạn.

## 5. Báo cáo gửi Codex review

Viết **`docs/task-04-0-1-review-fixes-report.md`**. Đặt ảnh, bảng hash trước/sau và diff riêng của Task 4.0.1 tại `docs/asset-review/task-04-0-1/`. Liên kết tương đối từ báo cáo.

1. Trạng thái từng lỗi, nguyên nhân, đường dẫn file/hàm/dòng sau format, ảnh hưởng qua CodeGraph, tên test cố định và bằng chứng trước/sau trên từng AVD.
2. Với P2-01, ghi bảng từng bước gồm phiên, chủ, món, số lượng, biên nhận, kết quả retry và trạng thái sau mở lại DB. Mô tả vòng đời phiên, transaction, concurrency, schema, migration và cách xử lý khóa guest cũ.
3. Với P3-01, ghi ma trận URL giả và kết quả mapper/log đã che thông tin. Đính kèm ảnh TC28 và bằng chứng NETWORK, fallback, phục hồi trên hai AVD.
4. Ghi HEAD, Git status, danh sách file chỉnh sửa/tạo mới kể cả untracked, Android CLI, Android Skills, format, lệnh tái hiện, exit code, số pass/fail/skip, kết quả XML, lint, lỗi trung gian, dọn tài nguyên và rủi ro còn lại.
5. Phân biệt PASS, PARTIAL, FAIL, BLOCKED, NOT RUN. Đánh giá riêng điều kiện chuyển sang Task 4.1 và khả năng phát hành production. Không kết luận PASS cho E2E đăng nhập hay UI Room khi chúng chưa được tích hợp.

Trả lời cuối ngắn gọn bằng tiếng Việt, kèm đường dẫn tuyệt đối tới báo cáo, kết quả hai lỗi, kiểm thử và blocker. Dừng để Codex review độc lập trước Task 4.1.
