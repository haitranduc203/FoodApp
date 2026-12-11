# FoodApp — Phản hồi kỹ thuật Vòng 2 & Tổng hợp phương án chốt

> **Ngày cập nhật:** 11/12/2026  
> **Tài liệu tham chiếu:**  
> - Kế hoạch gốc: [foodapp-development-plan.md](./foodapp-development-plan.md)  
> - Phản hồi vòng 1: [foodapp-development-plan-feedback.md](./foodapp-development-plan-feedback.md)  
> - Đánh giá phản hồi: [foodapp-development-plan-feedback-review.md](./foodapp-development-plan-feedback-review.md)

---

## 1. Đánh giá tổng quan về bản Review

Bản đánh giá [foodapp-development-plan-feedback-review.md](./foodapp-development-plan-feedback-review.md) đã giải quyết rất chặt chẽ các bài toán về tính nhất quán dữ liệu trên Firebase Realtime Database trong bối cảnh không có backend riêng. Cụ thể:

- **Đồng thuận hoàn toàn** với 4 cải tiến kỹ thuật của bản review tại các mục **A1** (`PublicStats/BestSelling`), **A3** (`Orders/{orderId}/statusHistory` + `NotificationReads`), **Mục 4** (đổi sang listener thời gian thực liên tục), và **Mục 5** (lộ trình 8 giai đoạn, tách riêng Tuần 4 và Tuần 5–6 để chốt MVP cuối Tuần 6).
- **Bổ sung 1 bản vá quan trọng tại mục A2 + A4 (`TC09`, `TC10`)**: Cần xử lý trường hợp `!data.exists()` trong Security Rules của `Orders/$orderId` để khách hàng có thể kiểm tra/khôi phục đơn chờ sau khi mất mạng mà không bị lỗi `Permission Denied`.
- **Cung cấp dữ kiện thực tế từ dự án** để đóng các câu hỏi mở về giỏ cũ `TinyDB`, hiện trạng dữ liệu Firebase trực tuyến trên vùng `asia-southeast1` và cấu hình Kotlin/AGP 9.4.1.

---

## 2. Phân tích chi tiết từng hạng mục kỹ thuật

### A1. Món bán chạy trên Trang chủ (`PublicStats/BestSelling`) — Đồng thuận
- **Lý do chọn phương án của bản review:** Việc tách 2 thao tác rời (`soldCount` và cờ `soldCountUpdated`) trên client đúng là có khe hở gây cộng trùng hoặc bỏ sót nếu ứng dụng tắt đột ngột giữa chừng. Phương án máy `ADMIN` tính lại toàn phần (idempotent recomputation) từ tập đơn `COMPLETED` (đã thu COD) đảm bảo chạy lại bao nhiêu lần trên cùng tập đơn vẫn cho kết quả giống hệt nhau, đồng thời tách biệt hẳn quyền ghi thống kê khỏi quyền sửa thực đơn `/Foods`.
- **Chi tiết triển khai cần ghi vào kế hoạch:**
  1. Khi ghi kết quả tổng hợp, máy `ADMIN` dùng **một lệnh `setValue(fullBestSellingMap)` duy nhất** ghi đè tại `PublicStats/BestSelling` (thay vì cập nhật lẻ từng `foodId`). Cách này tự động loại bỏ các món không còn nằm trong bảng xếp hạng sau khi tính lại.
  2. Security Rules tại `PublicStats/BestSelling`: mở `.read: true` (để cả khách vãng lai chưa đăng nhập vẫn xem được Trang chủ theo Mục 3 của kế hoạch gốc), và `.write` chỉ cho phép `ADMIN`.
  3. Độ trễ khi máy quản lý ngoại tuyến là hoàn toàn chấp nhận được vì bản chất đơn COD chỉ chuyển sang `COMPLETED` khi chính máy quản lý đang trực tuyến thực hiện xác nhận thu tiền.

### A2 & A4. Security Rules cho `/Orders` và bẫy `!data.exists()` khi khôi phục đơn (`TC09`, `TC10`) — Cần bổ sung bản vá
- **Điểm cần bổ sung vào rule mẫu của bản review (dòng 48–50):**
  Trong bản review, quyền đọc một đơn cụ thể đang viết là:
  ```json
  "$orderId": {
    ".read": "auth != null && data.child('userId').val() === auth.uid"
  }
  ```
- **Vấn đề phát sinh khi chạy `TC09` và `TC10`:**
  - Ở `TC10` (mất mạng hoặc tắt app ngay sau khi nhấn đặt): Khi mở lại app, máy khách đọc `Orders/{orderId}` để đối chiếu xem đơn đã lên máy chủ hay chưa. Nếu lần gửi trước **chưa tới được máy chủ** (`!data.exists()`), thì `data.child('userId').val()` có giá trị `null` → điều kiện `null === auth.uid` trả về `false` → Firebase trả về lỗi **`Permission Denied`** thay vì trả về snapshot rỗng (`snapshot.exists() == false`), khiến app không phân biệt được "đơn chưa tạo" với "lỗi phân quyền".
  - Tương tự, trên Android SDK, `runTransaction()` tại `Orders/{orderId}` bắt buộc người gọi phải có quyền `.read` tại đường dẫn đó ngay cả khi node chưa tồn tại.
- **Phương án vá chuẩn cho `Orders` trong Security Rules:**
  ```json
  "Orders": {
    ".indexOn": ["userId", "status", "createdAt"],
    ".read": "auth != null && (root.child('Roles').child(auth.uid).val() === 'ADMIN' || (query.orderByChild === 'userId' && query.equalTo === auth.uid))",
    "$orderId": {
      ".read": "auth != null && (root.child('Roles').child(auth.uid).val() === 'ADMIN' || !data.exists() || data.child('userId').val() === auth.uid)",
      ".write": "auth != null && (
        root.child('Roles').child(auth.uid).val() === 'ADMIN' ||
        (!data.exists() && newData.child('userId').val() === auth.uid && newData.child('status').val() === 'PENDING') ||
        (data.exists() && data.child('userId').val() === auth.uid && data.child('status').val() === 'PENDING' && newData.child('status').val() === 'CANCELLED')
      )"
    }
  }
  ```
  *(Khi triển khai thực tế sẽ kèm thêm `.validate` khóa các trường bất biến như `userId`, `items`, `subtotal`, `shippingFee`, `totalAmount`, `createdAt` khi cập nhật trạng thái).*
- **Đánh giá an toàn bảo mật của `!data.exists()`:**
  - Nếu `$orderId` chưa tồn tại, máy chủ chỉ trả về `null` — không rò rỉ bất kỳ dữ liệu nào.
  - Nếu `$orderId` đã tồn tại và thuộc về khách hàng khác, `data.exists()` là `true` và `data.child('userId').val() === auth.uid` là `false` → vẫn bị chặn `Permission Denied` tuyệt đối.
  - Sinh `orderId` bằng UUID v4 (hoặc có tiền tố ngày + chuỗi ngẫu nhiên độ entropy cao) đảm bảo không xung đột khóa giữa các khách hàng.

### A3. Nguồn sự kiện thông báo (`statusHistory` + `NotificationReads`) — Đồng thuận
- **Lý do chọn phương án của bản review:** Trong phạm vi MVP chưa có thông báo khuyến mãi chung, việc tận dụng `Orders/{orderId}/statusHistory/{eventId}` làm nguồn sự kiện duy nhất kết hợp `NotificationReads/{uid}/{orderId}/{eventId} = true` giúp trạng thái đơn và sự kiện thông báo được ghi **nguyên tử trong cùng một `runTransaction`** trên `Orders/{orderId}`, loại bỏ hoàn toàn nguy cơ lệch dữ liệu giữa trạng thái đơn và hộp thư thông báo.
- **2 quy tắc nhỏ cần ghi rõ khi triển khai:**
  1. **Tránh tự thông báo thao tác của chính mình:** Mỗi bản ghi `statusHistory/{eventId}` lưu `status`, `timestamp`, `actorUid`, `actorRole`, `reason`. Khi hiển thị danh sách thông báo và đếm badge chưa đọc cho khách hàng, chỉ tính các sự kiện có `actorUid != currentUid` (bỏ qua sự kiện `PENDING` lúc khách vừa tạo đơn và sự kiện `CANCELLED` do chính khách bấm hủy).
  2. **Phân quyền `NotificationReads`:** Chỉ cho phép `auth != null && auth.uid === $uid` đọc và ghi dưới `NotificationReads/$uid`.

### Mục 4 (Review). Đồng bộ thực đơn thời gian thực & Thời gian máy chủ — Đồng thuận
- **Đối chiếu mã nguồn hiện tại:** `MainRepository.kt` hiện đã chuyển sang `callbackFlow` + `awaitClose { removeEventListener(listener) }`, nhưng `loadBestFood()` và `loadFiltered()` vẫn đang gọi `addListenerForSingleValueEvent()`.
- **Hướng cập nhật:**
  - Chuyển sang một luồng lắng nghe liên tục `addValueEventListener` cho `/Category`, `/Foods`, `/StoreSettings` và `/PublicStats/BestSelling`, tự động gỡ listener khi `WhileSubscribed(5_000)` hết hiệu lực. Toàn bộ việc lọc theo danh mục, nổi bật, tìm kiếm không dấu, sắp xếp được thực hiện cục bộ qua Kotlin `Flow` (`combine`).
  - Dùng `ServerValue.TIMESTAMP` khi ghi mốc thời gian đơn hàng/lịch sử và đọc `.info/serverTimeOffset` của Firebase để hiệu chỉnh đồng hồ thiết bị khi kiểm tra giờ đóng/mở cửa của quán.
  - Tách rõ trường `status` (tiến trình vận chuyển) và `paymentStatus` (`UNPAID` / `PAID` kèm `paidAt`) trong `Orders/{orderId}`.

---

## 3. Dữ kiện thực tế từ dự án để đóng các câu hỏi mở

### B1. Môi trường Build, Hilt và KSP trên AGP `9.4.1`
- **Lưu ý kỹ thuật từ codebase:** Hiện tại `gradle/libs.versions.toml` đang khai báo `agp = "9.4.1"` và `kotlin = "2.2.10"` (dùng cho plugin `kotlin-compose`), trong khi AGP `9.4.1` chạy Built-in Kotlin thuộc nhánh Kotlin `2.3.x` và `app/build.gradle.kts` đang bật sẵn R8 `optimization` cho bản `release`.
- **Hành động ở đầu Giai đoạn 1:** Đồng bộ phiên bản `kotlin` trong `libs.versions.toml` khớp với Built-in Kotlin của AGP `9.4.1`, tích hợp **KSP `>= 2.3.6`** + **Hilt `>= 2.59.2`** + **Room KSP**, và chạy kiểm chứng ngay cả 2 lệnh `assembleDebug` và `assembleRelease` trước khi refactor sâu.

### B3 & Giỏ hàng cũ `TinyDB`
1. **Về giỏ cũ `TinyDB`:** Chủ dự án đã xác nhận bỏ hẳn `TinyDB` để chuyển sang `Room Database`. Ứng dụng hiện mới ở giai đoạn phát triển trên máy cục bộ/máy ảo, chưa phát hành cho người dùng cuối, nên **chốt xóa hoàn toàn `TinyDB.java`, `ManagmentCart.kt`, `ChangeNumberItemsListener.kt`** và bỏ bước migrate dữ liệu một lần từ `CartList` sang Room.
2. **Về dữ liệu Firebase trực tuyến hiện tại:** Qua kiểm thử thực tế trên máy ảo kết nối trực tiếp tới `https://foodapp-6ac14-default-rtdb.asia-southeast1.firebasedatabase.app`, cấu trúc đang chạy trên cloud hiện là:
   - `Category`: `Id` kiểu `Int` (`0..8`), tên tiếng Anh (`Pizza`, `Burger`, `Chicken`, `Sushi`, `Meat`, `Hotdog`...), ảnh `file:///android_asset/category/cat*.png`.
   - `Foods`: `Id` kiểu `Int`, `CategoryId` kiểu `String` (`"0"`), tên và mô tả hoàn toàn bằng tiếng Anh (`Margherita`, `Pepperoni Lovers`, `Classic Beef Burger`...), `Price` kiểu `Double` theo USD (`10.99`, `12.99`, `8.99`), và `ImagePath` đang trỏ trực tiếp tới kho 64 ảnh có sẵn trong APK dạng `file:///android_asset/food/Pepperoni%20Lovers.jpg`.
   - **Phương án chốt:** Xuất 1 file backup JSON của database hiện tại để lưu trữ an toàn, sau đó biên soạn mới `docs/seed/firebase-seed.json` hoàn toàn bằng tiếng Việt, giá `priceVnd: Long`, đồng bộ `id` & `categoryId` kiểu `String`, có đầy đủ `isActive`, `isAvailable`, `isFeatured`, `StoreSettings`, giữ nguyên liên kết tới 9 ảnh `assets/category/` và 64 ảnh `assets/food/`. Kiểm thử trên Firebase Emulator trước rồi nhập lên instance `asia-southeast1`.

---

## 4. Bảng tổng hợp phương án chốt cuối cùng (đề xuất cập nhật vào Kế hoạch chính)

| # | Hạng mục | Phương án chốt đề xuất |
|---|---|---|
| **1** | **Món bán chạy** | Giữ trên Trang chủ khách. Máy `ADMIN` tính lại toàn phần từ tập đơn `COMPLETED` (đã thu COD) và ghi đè nguyên bảng vào `PublicStats/BestSelling` (`setValue`). |
| **2** | **Thông báo trong app** | Dùng `Orders/{orderId}/statusHistory/{eventId}` làm nguồn sự kiện (chỉ thông báo sự kiện có `actorUid != currentUid`) + `NotificationReads/{uid}/{orderId}/{eventId} = true`. |
| **3** | **Thực đơn & Dữ liệu mẫu** | Xuất backup dữ liệu USD hiện tại; tạo mới `docs/seed/firebase-seed.json` Tiếng Việt + giá `priceVnd: Long` + ID `String` + 3 cờ `isActive` / `isAvailable` / `isFeatured`; tận dụng 9 ảnh category & 64 ảnh food trong `assets` + hỗ trợ URL HTTPS. |
| **4** | **Giỏ hàng cục bộ** | Dùng **Room Database** theo tài khoản (+ gộp giỏ vãng lai khi đăng nhập) và lưu yêu cầu đặt đơn chờ khôi phục (`TC10`). Xóa bỏ hoàn toàn `TinyDB.java`, không làm bước migrate giỏ cũ. |
| **5** | **Kiến trúc & DI** | MVVM theo feature trong 1 module `app`, `StateFlow` + listener Firebase thời gian thực liên tục, **Hilt (`>= 2.59.2`) + Room qua KSP (`>= 2.3.6`)** đồng bộ Built-in Kotlin của AGP `9.4.1`. |
| **6** | **Security Rules & Đơn hàng** | Áp dụng Query-based rules trên `/Orders`, bổ sung điều kiện `!data.exists()` trên `/Orders/$orderId` cho `TC09`/`TC10`, chạy `runTransaction` cho chuyển trạng thái đơn và tách rõ `status` với `paymentStatus`. |
| **7** | **Phân quyền UI & Lộ trình** | `ADMIN` đăng nhập vào thẳng khu vực quản lý (dùng thiết bị thứ 2 cho tài khoản `CUSTOMER`). Áp dụng **lộ trình 8 giai đoạn của bản review**, chốt nghiệm thu **MVP đặt & xử lý đơn COD trên 2 thiết bị vào cuối Tuần 6** (nếu thiếu thời gian có thể dời Tìm kiếm nâng cao/Biểu đồ sang sau mốc demo MVP đầu tiên). |
