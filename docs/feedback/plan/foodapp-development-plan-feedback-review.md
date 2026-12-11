# FoodApp — Đánh giá phản hồi kỹ thuật và các điểm cần thảo luận

**Trạng thái bản thảo · 11/12/2026.** Các phương án dưới đây đang được đề xuất để trao đổi trước khi cập nhật kế hoạch. Mã A1–A4, B1–B3 và C tương ứng với các mục trong [bản phản hồi](./foodapp-development-plan-feedback.md). Các mã kiểm thử TC01–TC20 lấy từ [kế hoạch phát triển](./foodapp-development-plan.md).

**Đánh giá tổng thể 8,5/10.** Phản hồi xác định đúng rủi ro phân quyền khi truy vấn đơn và đề xuất đưa luồng COD trên hai thiết bị lên sớm. Ba điểm cần làm rõ nhất là cách tránh cộng trùng số món đã bán, cách tạo thông báo từ lịch sử đơn và cách khôi phục một lần đặt hàng khi mất kết nối.

## 1. Các quyết định còn mở

| # | Chủ đề | Phương án đề xuất | Câu hỏi cần trao đổi |
|---|---|---|---|
| 1 | Món bán chạy | Giữ trên trang chủ. Quản lý tính lại số lượng từ đơn hoàn thành và ghi vào `PublicStats/BestSelling`. | Có chấp nhận bảng xếp hạng cập nhật trễ khi máy quản lý ngoại tuyến không? Nếu cần giảm phạm vi, có thể chỉ hiển thị ở khu vực quản lý. |
| 2 | Thông báo | Dùng `statusHistory` làm nguồn sự kiện và `NotificationReads` để lưu dấu đã đọc. | MVP có cần thông báo độc lập với đơn hàng, chẳng hạn khuyến mãi hoặc tin từ quán, để dùng `UserNotifications` ngay từ đầu không? |
| 3 | Thực đơn | Tạo bộ dữ liệu mẫu tiếng Việt, giá VNĐ và ID dạng chuỗi. Thử trên Emulator trước. | Những món, ID và dữ liệu hiện tại nào cần giữ khi chuyển đổi? |
| 4 | Dependency injection | Giữ Hilt + KSP theo định hướng ban đầu và kiểm tra bằng bản build thực tế. | Có ràng buộc về môi trường build khiến nhóm muốn cân nhắc Koin không? |
| 5 | Tài khoản quản lý | Sau đăng nhập, `ADMIN` vào thẳng khu vực quản lý. Dùng tài khoản khách trên thiết bị thứ hai. | Quản lý có cần xem trước thực đơn dưới góc nhìn khách ngay trong phiên đăng nhập không? |
| 6 | Lộ trình | Ưu tiên đặt, xử lý và theo dõi đơn trên hai thiết bị. Đặt mục tiêu MVP vào cuối tuần 6. | Nếu thiếu thời gian, có thể dời tìm kiếm nâng cao, yêu thích và biểu đồ sang sau buổi demo đầu tiên không? |

**Quyết định riêng về giỏ cũ.** Kế hoạch gốc yêu cầu chuyển dữ liệu TinyDB sang Room một lần. Bản phản hồi đề xuất bỏ bước này. Cần xác nhận có chấp nhận mất giỏ trên các thiết bị đang dùng bản cũ hay không. Trong lúc chờ quyết định, giữ yêu cầu chuyển giỏ trong kế hoạch.

## 2. Firebase và tính nhất quán dữ liệu

### A1. Món bán chạy trên trang chủ

Khách chỉ được đọc đơn của mình. Để hiển thị món bán chạy toàn quán, ứng dụng cần công bố số liệu tổng hợp mà khách có quyền đọc. Dữ liệu công khai chỉ cần mã món và số lượng đã bán.

Rủi ro nằm ở việc tăng `soldCount` và ghi cờ `soldCountUpdated` bằng hai thao tác riêng. Ví dụ, một đơn có 2 món làm bộ đếm tăng từ 10 lên 12. Nếu ứng dụng đóng trước khi ghi cờ, lần thử lại có thể tăng thành 14. Ghi cờ trước cũng có thể làm thiếu lượt bán nếu cập nhật bộ đếm thất bại.

**Phương án cho đồ án một quán**

1. Khi đơn chuyển sang `COMPLETED`, ứng dụng quản lý tính lại tổng số lượng theo mã món từ các đơn đã hoàn thành và thu COD. Cộng số lượng từng dòng, kể cả khi cùng một món có nhiều ghi chú.
2. Ghi kết quả theo đường dẫn `PublicStats/BestSelling/{foodId}/soldCount`. Chỉ quản lý được ghi. Khách đọc bảng này và ghép với thực đơn đang hiển thị.
3. Tính lại khi mở khu vực quản lý để khôi phục sau gián đoạn. Kiểm tra trường hợp một món biến mất khỏi bảng xếp hạng sau khi tính lại.

Cách này cho cùng kết quả khi chạy lại trên cùng tập đơn. Chi phí đọc tăng theo số đơn. Nếu nhiều máy quản lý cùng ghi, kết quả tính từ dữ liệu cũ có thể ghi đè kết quả mới. Phương án trên giả định buổi demo có một máy quản lý. Khi cần nhiều máy quản lý hoặc số liệu cập nhật tức thời, cân nhắc chuyển tổng hợp sang backend.

### A2. Quyền đọc danh sách và chi tiết đơn

Nhận định về Firebase Realtime Database là đúng. Khi truy vấn danh sách tại `/Orders`, Firebase kiểm tra quyền của cả truy vấn. Quyền đọc từng đơn riêng lẻ chưa đủ để cấp quyền truy vấn danh sách. Ứng dụng khách cần dùng `orderByChild("userId").equalTo(currentUid)`. [Điều kiện truy vấn trong Security Rules](https://firebase.google.com/docs/database/security/rules-conditions)

Chiều ngược lại cũng quan trọng. Mở chi tiết trực tiếp hoặc chạy transaction trên `/Orders/{orderId}` cần quyền đọc đúng tại đường dẫn đó. Ví dụ dưới đây minh họa phần đọc và lập chỉ mục, giả định `Roles/{uid}` lưu chuỗi vai trò và các cấp cha không cấp quyền rộng hơn. [Quy tắc kế thừa quyền của Firebase](https://firebase.google.com/docs/database/security/core-syntax)

```json
{
  "rules": {
    "Orders": {
      ".indexOn": ["userId", "status", "createdAt"],
      ".read": "auth != null && (root.child('Roles').child(auth.uid).val() === 'ADMIN' || (query.orderByChild === 'userId' && query.equalTo === auth.uid))",
      "$orderId": {
        ".read": "auth != null && data.child('userId').val() === auth.uid"
      }
    }
  }
}
```

Khi triển khai, bổ sung quyền tạo, hủy và chuyển trạng thái. Ràng buộc chủ đơn, trạng thái ban đầu, các trường bất biến và người được phép cập nhật từng trường. Kiểm tra riêng thao tác tạo mới vì đường dẫn chưa tồn tại sẽ chưa có `data.child('userId')` để chứng minh quyền sở hữu.

### A3. Nguồn sự kiện thông báo

Kế hoạch gốc đã có lịch sử chuyển trạng thái. Phần cần bổ sung là cách nhận diện sự kiện và liên kết với dấu đã đọc. Mỗi lần chuyển hợp lệ tạo một bản ghi có ID ổn định, trạng thái, thời điểm, người thực hiện và lý do nếu có.

```text
Orders/{orderId}/statusHistory/{eventId}
NotificationReads/{uid}/{orderId}/{eventId} = true
```

Dùng cả mã đơn và mã sự kiện để tránh trùng khi ID sự kiện chỉ duy nhất trong một đơn. Ứng dụng tạo nội dung tiếng Việt từ trạng thái, đếm sự kiện chưa đọc và mở đúng đơn khi khách nhấn thông báo.

| Tiêu chí | Lịch sử đơn và dấu đã đọc | Hộp thư riêng UserNotifications |
|---|---|---|
| Đọc danh sách | Tổng hợp từ các đơn của khách | Đọc trực tiếp theo tài khoản |
| Đồng bộ trạng thái | Dùng chính sự kiện của đơn | Cần đồng bộ thêm bản ghi thông báo |
| Phục hồi sau lỗi | Có thể dựng lại từ lịch sử | Cần cơ chế tránh thiếu hoặc nhân đôi thông báo |
| Khuyến mãi, thông báo chung | Cần thêm nguồn sự kiện | Hỗ trợ thuận tiện |

Đề xuất dùng lịch sử đơn cho MVP. Nếu chọn hộp thư riêng, cần xử lý tình huống cập nhật trạng thái thành công nhưng tạo thông báo thất bại. Một lần gọi `updateChildren()` riêng sau transaction vẫn có thể bị gián đoạn.

### A4. Đặt đơn, tranh chấp trạng thái và thu COD

| Trường hợp | Cách xử lý đề xuất |
|---|---|
| TC09 · Nhấn đặt nhiều lần | Sinh một `orderId` cho phiên checkout, lưu trước khi gửi và khóa nút khi đang xử lý. Dùng điều kiện chỉ tạo mới nếu đơn chưa tồn tại. |
| TC10 · Mất mạng hoặc đóng app | Lưu yêu cầu đang chờ trong Room theo tài khoản. Khi mở lại, đối chiếu mã đơn với máy chủ. Nếu đã tạo, xác nhận và dọn đúng các dòng đã đặt. Nếu chưa xác định được kết quả, giữ yêu cầu và giỏ. Khi cần gửi lại, dùng cùng mã đơn. |
| TC11 · Khách hủy cùng lúc quán xác nhận | Chạy transaction trên đơn hiện có. Kiểm tra trạng thái hiện tại và vai trò, ghi trạng thái mới cùng lịch sử trong một lần. Security Rules kiểm tra lại quyền và bước chuyển. |
| TC20 · Xác nhận thu tiền hai lần | Chỉ cho chuyển từ `DELIVERING` sang `COMPLETED` một lần. Ghi `paymentStatus`, `paidAt` và `completedAt` cùng lần chuyển. Tính doanh thu từ từng đơn đã hoàn thành và đã thu tiền. |

Firebase có thể gọi lại `doTransaction()` nhiều lần và trả dữ liệu ban đầu là `null` khi bộ nhớ đệm chưa có bản ghi. Tránh thực hiện các thao tác phụ như tăng bộ đếm hoặc gửi thông báo trong callback. Transaction chờ xử lý cũng có thể mất khi khởi động lại ứng dụng. [Đọc và ghi trên Android](https://firebase.google.com/docs/database/android/read-and-write) · [Giới hạn lưu transaction ngoại tuyến](https://firebase.google.com/docs/database/android/offline-capabilities)

## 3. Công nghệ và chuyển đổi dữ liệu

### B1. Hilt, Room và KSP

Dự án khai báo AGP 9.4.1, Kotlin 2.2.10 trong version catalog, Gradle 9.6.0, Gradle Daemon JDK 25, Java source/target 11, compile SDK 37 và min SDK 24. Đây là thông tin cấu hình trong dự án. [Version catalog](../gradle/libs.versions.toml) · [Gradle của app](../app/build.gradle.kts) · [Gradle Daemon](../gradle/gradle-daemon-jvm.properties) · [Gradle Wrapper](../gradle/wrapper/gradle-wrapper.properties)

Đề xuất giữ Hilt, sử dụng KSP cho Hilt và Room. Hướng dẫn chuyển đổi AGP 9 của Android khuyến nghị KSP từ 2.3.6 và Hilt từ 2.59.2. Hilt Gradle Plugin bắt đầu hỗ trợ AGP 9 từ 2.59, các bản vá sau xử lý thêm lỗi tương thích. Cần xác nhận bộ phiên bản cụ thể bằng build debug, release và kiểm thử. [Hướng dẫn AGP 9](https://developer.android.com/agents/skills/build-system/agp/agp-9-upgrade/skill) · [Ghi chú phát hành Dagger và Hilt](https://github.com/google/dagger/releases)

### B2. Firebase và ảnh thực đơn

URL trong cấu hình Firebase và repository cùng trỏ tới vùng Singapore, `asia-southeast1`. Khi tách DI, dùng URL từ cấu hình theo môi trường để quản lý kết nối Firebase và Emulator. [MainRepository.kt](../app/src/main/java/com/example/foodapp/repository/MainRepository.kt)

Ứng dụng có 9 ảnh danh mục, 64 ảnh món và Coil 3.3.0. Đề xuất cho quản lý chọn ảnh từ bảng chọn ở cạnh dưới màn hình hoặc nhập URL HTTPS. Kiểm tra đường dẫn asset có khoảng trắng, dấu tiếng Việt, URL lỗi và hiển thị trên thiết bị thứ hai. Hướng này cũng giảm phụ thuộc vào Cloud Storage, dịch vụ yêu cầu dự án sử dụng gói Blaze. [Firebase Storage FAQ](https://firebase.google.com/docs/storage/faqs-storage-changes-announced-sept-2024)

### B3. Thực đơn tiếng Việt, giá VNĐ và giỏ cũ

Model hiện dùng `CategoryModel.Id` kiểu `Int`, `FoodModel.CategoryId` kiểu `String` và `Price` kiểu `Double`. Chưa kiểm tra trực tiếp dữ liệu Firebase trực tuyến, nên cần xác minh đơn vị tiền, ID và nội dung đang dùng trước khi chuyển đổi. [CategoryModel.kt](../app/src/main/java/com/example/foodapp/domain/CategoryModel.kt) · [FoodModel.kt](../app/src/main/java/com/example/foodapp/domain/FoodModel.kt)

- Chuẩn bị `docs/seed/firebase-seed.json` với tên và mô tả tiếng Việt, giá VNĐ, danh mục và cấu hình quán mẫu. Thử nhập vào Emulator và đối chiếu số món, ảnh, giá, liên kết danh mục.
- Dùng `String` cho `id`, `categoryId` và `Long` cho `priceVnd`, `createdAt`, `updatedAt`. Phân biệt `isActive` (hiển thị trên thực đơn), `isAvailable` (còn bán) và `isFeatured` (nổi bật).
- Sao lưu trước khi thay dữ liệu trực tuyến. Nếu cần giữ giỏ cũ, bảo toàn mã món hoặc có bảng ánh xạ ID và nhập giỏ từ `CartList` vào Room đúng một lần. Chỉ bỏ bước này khi đã thống nhất chấp nhận reset giỏ. [ManagmentCart.kt](../app/src/main/java/com/example/foodapp/Helper/ManagmentCart.kt)

## 4. Điểm cần bổ sung sau khi đối chiếu mã nguồn

**Thực đơn trên hai máy có thể lệch nhau.** Dự án đã dùng `StateFlow` và `callbackFlow`. Tuy vậy, `loadBestFood()` và `loadFiltered()` gọi `addListenerForSingleValueEvent()`, nên mỗi lượt đăng ký chỉ nhận dữ liệu một lần. Khi quản lý sửa giá hoặc ẩn món, màn hình đang mở trên máy khách có thể vẫn hiển thị dữ liệu cũ. [MainRepository.kt](../app/src/main/java/com/example/foodapp/repository/MainRepository.kt)

Đề xuất dùng listener liên tục cho màn hình cần cập nhật trực tiếp, tháo listener khi luồng kết thúc và kiểm tra lại báo giá trước khi đặt. Ứng dụng quản lý đối chiếu giá trước khi nhận đơn. Dùng thời gian máy chủ cho lịch sử và mốc thu tiền, phân biệt trạng thái thanh toán với trạng thái giao hàng.

**Các tình huống cần kiểm thử thêm**

- [ ] Khách đọc được danh sách và chi tiết đơn của mình. Đọc toàn bộ đơn, truy vấn bằng UID khác và mở đơn của khách khác đều bị từ chối.
- [ ] Khách không thể sửa giá, chủ đơn, trạng thái thanh toán hoặc tự cấp quyền quản lý.
- [ ] Tắt ứng dụng sau khi máy chủ nhận đơn nhưng trước khi máy khách nhận phản hồi. Mở lại chỉ có một đơn và giỏ được cập nhật đúng.
- [ ] Mở lại ứng dụng quản lý sau khi xác nhận COD. Doanh thu và số món bán ra khớp đơn gốc, kể cả khi chạy lại tổng hợp.
- [ ] Quản lý đổi giá, báo hết hoặc ẩn món khi khách đang xem danh sách và checkout. Máy khách phản ánh thay đổi và yêu cầu xác nhận lại khi cần.
- [ ] Mỗi lần chuyển trạng thái tạo đúng một sự kiện. Dấu đã đọc vẫn đúng khi mở lại app hoặc đổi tài khoản.

## 5. Lộ trình đề xuất sau phản hồi

Giữ giả định một lập trình viên làm 15–20 giờ mỗi tuần. Đưa mốc demo lên cuối tuần 6, tách riêng tuần làm giỏ và checkout với hai tuần xử lý đơn trên hai máy. Kiểm thử Security Rules ngay khi bổ sung từng quyền.

| Giai đoạn | Thời gian | Kết quả cần đạt |
|---|---|---|
| 1 | Tuần 1–2 | Ba màn hình hiện có chạy với giá VNĐ và điều hướng theo mã món. Chuẩn bị Hilt, Room, Material 3, dữ liệu mẫu và Emulator. |
| 2 | Tuần 3 | Hai tài khoản đăng nhập đúng vai trò, khách quản lý được địa chỉ. |
| 3 | Tuần 4 | Giỏ Room, checkout có kiểm tra cấu hình quán, tạo và khôi phục đơn COD khi gián đoạn. |
| 4 | Tuần 5–6 | Quản lý nhận đơn, cập nhật tiến trình và thu COD. Khách xem thay đổi, lịch sử và thông báo trên máy thứ nhất. |
| 5 | Tuần 7–8 | Quản lý thực đơn, giá, tình trạng món, giờ hoạt động và phí giao. Máy khách nhận cập nhật trực tiếp. |
| 6 | Tuần 9 | Tìm kiếm tiếng Việt, lọc, yêu thích, lịch sử tìm kiếm và đặt lại đơn. |
| 7 | Tuần 10 | Tổng quan, thống kê, biểu đồ và đối soát doanh thu với đơn mẫu. |
| 8 | Tuần 11–12 | Kiểm thử tích hợp, tối ưu, đóng gói APK và chuẩn bị tài liệu, kịch bản demo. |

**Nghiệm thu MVP cuối tuần 6** — Trên thiết bị thứ nhất, khách chọn món và đặt COD. Trên thiết bị thứ hai, quản lý xác nhận, chế biến, chuyển giao rồi xác nhận đã thu tiền. Thiết bị khách hiển thị tiến trình mà không cần mở lại màn hình. Hai máy cùng ghi nhận một đơn hoàn thành và cùng số tiền.
