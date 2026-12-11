# Đánh giá & Phản biện Kỹ thuật: Kế hoạch Phát triển FoodApp

> Tài liệu này đánh giá chi tiết bản kế hoạch [foodapp-development-plan.md](./foodapp-development-plan.md) dựa trên việc đối chiếu trực tiếp với mã nguồn hiện tại của dự án (`AGP 9.4.1`, `Kotlin 2.2.10`, `compileSdk 37`, `JDK 25`, `Firebase Realtime Database - asia-southeast1`) nhằm giải quyết dứt điểm các mâu thuẫn kiến trúc trước khi bắt tay vào code.

---

## 1. Tổng quan đánh giá

### Điểm mạnh của kế hoạch hiện tại
- **Mục tiêu nghiệm thu sắc nét, rất hợp với đồ án & portfolio:** Cùng 1 APK phục vụ 2 vai trò (`CUSTOMER` / `ADMIN`), lấy kịch bản **2 thiết bị Android tương tác đơn hàng COD theo thời gian thực** làm trung tâm trình diễn.
- **Chẩn đoán chính xác nợ kỹ thuật của code gốc:** Đã chỉ đúng các vấn đề cốt lõi cần xử lý như tách `numberInCart` khỏi `FoodModel`, bỏ nhận diện món theo `Title`, điều hướng màn chi tiết bằng `foodId` để khôi phục được khi Android kill process (process death), thống nhất Material 3 và chuẩn hóa tiền tệ VNĐ kiểu `Long`.
- **Thiết kế vòng đời đơn hàng chặt chẽ:** Có snapshot thông tin món/giá/địa chỉ tại thời điểm đặt, khóa trạng thái kết thúc, tách bạch rõ `COMPLETED` (đã giao & thu COD) với `DELIVERY_FAILED` / `CANCELLED` / `REJECTED`.

### Các điểm đã khớp với hiện trạng mới nhất
- Toàn bộ `LiveData` trong codebase hiện tại **đã được chuyển sang `StateFlow` + `callbackFlow`**, khớp với định hướng ở Mục 7.
- Thống nhất sử dụng **Room Database** cho giỏ hàng cục bộ và **xóa hẳn `TinyDB.java` / `ManagmentCart.kt`** (bỏ yêu cầu viết code migrate dữ liệu cũ từ TinyDB sang Room ở dòng 159 để tránh viết code thừa).

---

## 2. Nhóm A — Các mâu thuẫn thiết kế & bẫy Firebase bắt buộc phải chốt

Đây là 4 điểm nếu giữ nguyên như văn bản hiện tại sẽ gây lỗi `Permission Denied` hoặc thiếu dữ liệu khi triển khai thực tế:

### A1. Mâu thuẫn giữa "Món bán chạy" ở Trang chủ khách và Security Rules
- **Trong kế hoạch:**
  - Mục 4 (dòng 60): Trang chủ khách hàng hiển thị *"món bán chạy từ đơn đã hoàn thành"*.
  - Mục 8 (dòng 160): Security Rules quy định *"Khách chỉ quản lý dữ liệu cá nhân và đọc đơn của mình"*.
- **Vấn đề:** Dự án không có backend riêng hay Cloud Functions. Vì khách không được phép đọc node `/Orders` của người khác nên app phía khách **không thể tự tổng hợp** danh sách món bán chạy từ các đơn đã hoàn thành.
- **Đề xuất xử lý:**
  - **Phương án 1 (Khuyến nghị):** Bổ sung trường `soldCount: Long = 0` vào `Foods/{foodId}`. Mỗi khi Admin chuyển trạng thái đơn sang `COMPLETED`, app Admin cập nhật tăng `soldCount` cho các món trong đơn. Khách chỉ cần đọc `/Foods` là sắp xếp được món bán chạy mà vẫn bảo mật tuyệt đối `/Orders`.
  - **Phương án 2:** Bỏ mục *"Món bán chạy"* khỏi Trang chủ khách (chỉ giữ *Món nổi bật* và *Món mới*), dành riêng thống kê *Top bán chạy* cho khu vực Admin.

### A2. Bẫy truy vấn Firebase Realtime Database ("Rules are not filters") trên `/Orders`
- **Trong kế hoạch:** Lưu phẳng toàn bộ đơn tại `Orders/{orderId}` (dòng 153) và khóa quyền để khách chỉ đọc đơn của mình (dòng 160).
- **Vấn đề:** Trong Firebase RTDB, Security Rules **không hoạt động như bộ lọc**. Nếu `/Orders` có `.read: false` đối với khách và chỉ mở `.read` ở từng con `/Orders/$orderId`, thì truy vấn `ref("Orders").orderByChild("userId").equalTo(uid)` của khách sẽ bị Firebase từ chối ngay lập tức (`Permission Denied`).
- **Đề xuất xử lý (Khuyến nghị):**
  - Sử dụng **Query-based Security Rules** tại node `/Orders` kết hợp đánh chỉ mục `.indexOn`:
    ```json
    "Orders": {
      ".indexOn": ["userId", "status", "createdAt"],
      ".read": "auth != null && (root.child('Roles').child(auth.uid).val() === 'ADMIN' || (query.orderByChild === 'userId' && query.equalTo === auth.uid))"
    }
    ```
  - Đồng thời phía Android luôn truy vấn đơn của khách bằng đúng cặp `.orderByChild("userId").equalTo(currentUid)`.

### A3. Thiếu node nguồn sự kiện cho Thông báo (`NotificationReads`)
- **Trong kế hoạch:** Mục 8 (dòng 154) khai báo `NotificationReads/{uid}/{eventId}` để lưu trạng thái đã đọc, nhưng toàn bộ bảng schema **không có node nào lưu nội dung thông báo** hay định nghĩa `eventId` được sinh ra từ đâu.
- **Đề xuất xử lý (Khuyến nghị):**
  - Thay `NotificationReads/{uid}/{eventId}` bằng node đầy đủ **`UserNotifications/{uid}/{notificationId}`** chứa: `orderId`, `orderCode`, `status`, `message`, `createdAt`, `isRead: Boolean`.
  - Mỗi khi trạng thái đơn thay đổi, ghi đồng thời (multi-path `updateChildren`) vào `Orders/{orderId}` và tạo 1 thông báo mới tại `UserNotifications/{customerUid}/{notificationId}`.
  - **Lợi ích:** Đếm số thông báo chưa đọc (badge), đánh dấu đã đọc (`isRead = true`) và bấm mở chi tiết đơn liên quan đều cực kỳ đơn giản, không cần join 2 nhánh dữ liệu.

### A4. Giới hạn `runTransaction` của Firebase RTDB khi xử lý đồng thời (`TC09`, `TC11`, `TC20`)
- **Trong kế hoạch:** Yêu cầu chống xung đột khi *Khách hủy cùng lúc Quán xác nhận* (`TC11`), *Nhấn đặt nhiều lần* (`TC09`) và *Xác nhận thu tiền hai lần chỉ ghi nhận doanh thu một lần* (`TC20`).
- **Vấn đề kỹ thuật cần lưu ý trên Android:**
  1. `runTransaction` của Firebase RTDB chỉ nên đặt trên **1 node đơn lẻ** (`/Orders/{orderId}`), không thể gom chung cập nhật nhiều nhánh rời rạc (`/Orders`, `/Foods`, `/UserNotifications`) vào 1 transaction ở root vì khách không có quyền đọc root.
  2. Trên Android SDK, lần callback đầu tiên của `runTransaction` thường nhận `currentData.value == null` (do cache cục bộ chưa có), bắt buộc phải xử lý đúng hoặc đảm bảo dữ liệu đã đồng bộ.
- **Đề xuất thiết kế chuẩn:**
  - **Chống đặt trùng (`TC09`):** Client sinh trước `orderId` (hoặc `idempotencyKey` gắn với phiên checkout) trước khi gửi. Khi retry mạng (`TC10`), ghi vào đúng `Orders/{orderId}` với điều kiện chỉ tạo mới nếu chưa tồn tại.
  - **Chống xung đột trạng thái (`TC11`):** Chạy `runTransaction` trực tiếp trên `/Orders/{orderId}` kiểm tra trạng thái hiện tại hợp lệ mới cho chuyển, kết hợp `.validate` trong Security Rules khóa chặt ma trận trạng thái (ví dụ: `CUSTOMER` chỉ được ghi `status = 'CANCELLED'` khi `data.child('status').val() === 'PENDING'`).
  - **Chống tính trùng doanh thu (`TC20`):** Màn Tổng quan & Thống kê tính doanh thu trực tiếp bằng tổng `totalAmount` của các đơn có `status == "COMPLETED"` theo `completedAt` (và thêm cờ boolean `soldCountUpdated: true` trong đơn để chỉ cộng `soldCount` của món đúng 1 lần). Nhờ vậy dù có gọi xác nhận 2 lần cũng không bao giờ nhân đôi doanh thu.

---

## 3. Nhóm B — Ràng buộc kỹ thuật từ Codebase & Môi trường hiện tại

### B1. Tương thích AGP `9.4.1` + JDK `25` khi thêm Hilt và Room
- Dự án đang chạy trên **AGP `9.4.1`** (sử dụng Built-in Kotlin mới, không còn plugin `kotlin-android` truyền thống) và **JDK `25`**.
- **Ràng buộc bắt buộc:**
  - Không sử dụng `kapt` (gây lỗi trên AGP 9).
  - Bắt buộc dùng **KSP `>= 2.3.6`** cho Room (`androidx.room:room-compiler`).
  - Nếu dùng **Hilt**, bắt buộc dùng bản **`>= 2.59.2`** tương thích AGP 9. *(Phương án dự phòng nhẹ hơn nếu muốn build nhanh và tránh hoàn toàn rủi ro xung đột annotation processor trên AGP 9: dùng **Koin Compose** cho DI, vẫn dùng Room + KSP bình thường).*

### B2. Cấu hình Region Firebase & Cơ chế lưu đường dẫn ảnh (`ImagePath`)
- **Region Database:** Instance thực tế đang đặt tại Singapore (`https://foodapp-6ac14-default-rtdb.asia-southeast1.firebasedatabase.app`). Module DI cung cấp `FirebaseDatabase` phải truyền cố định URL này (hoặc đọc từ `strings.xml` sinh bởi `google-services.json` đã có `firebase_url`).
- **Quản lý ảnh thực đơn của Admin (Mục 5 dòng 98):**
  - Việc kế hoạch chọn **"ảnh có sẵn trong assets hoặc URL HTTPS"** (không upload file lên Firebase Storage) là quyết định **rất thực tế** vì Firebase Storage hiện yêu cầu thẻ thanh toán (gói Blaze).
  - Hiện app đã có sẵn **9 ảnh `assets/category/`** và **64 ảnh `assets/food/`** dạng `file:///android_asset/...`. Coil 3 tải được trực tiếp cả `file:///android_asset/...` lẫn `https://...`. Khi làm màn Admin thêm/sửa món, nên cung cấp **BottomSheet chọn nhanh từ kho 64 ảnh có sẵn trong app** kèm ô nhập link HTTPS — trải nghiệm demo trên máy thứ 2 sẽ rất mượt.

### B3. Chuẩn hóa dữ liệu thực đơn sang Tiếng Việt + VNĐ
- **Hiện trạng:** Dữ liệu trên Firebase hiện đang là tên/mô tả tiếng Anh (`Pepperoni Lovers`, `Margherita`...), giá USD kiểu `Double` (`12.99`), và kiểu dữ liệu ID chưa đồng nhất (`CategoryModel.Id` là `Int` nhưng `FoodModel.CategoryId` là `String`).
- **Nhận xét về dòng 158 trong kế hoạch:** Kế hoạch ghi *"bổ sung `priceVnd` và kiểm tra dữ liệu trước khi ngừng đọc `Price`"*. Vì đây là dự án đồ án đang phát triển mới (chưa có người dùng thật trên production), việc duy trì song song 2 trường giá USD và VNĐ chỉ làm phức tạp DTO và dễ sinh bug.
- **Đề xuất:** Biên soạn luôn **1 file seed JSON chuẩn (`docs/seed/firebase-seed.json`)** đã Việt hóa tên danh mục, tên món, mô tả, giá VNĐ kiểu `Long` (ví dụ `45000`, `129000`), `isAvailable: true`, `isHidden: false`, `soldCount: 0`, đồng bộ ID dạng `String`, kèm cấu hình mẫu `StoreSettings`. Import thẳng lên Firebase (và dùng lại chính file này cho Firebase Emulator + nộp kèm báo cáo đồ án).

---

## 4. Nhóm C — Đánh giá Lộ trình 12 tuần & Đề xuất sắp xếp lại

### Rủi ro của thứ tự triển khai hiện tại (Mục 10)
1. **Giai đoạn 1 (Tuần 1) ôm quá nhiều việc cùng lúc:** Vừa refactor kiến trúc theo feature, vừa cài Hilt + Room + DataStore + Material 3 + Việt hóa + đổi giá VNĐ + đổi Navigation + dựng Firebase Emulator chỉ trong 1 tuần (15–20 giờ).
2. **Mốc MVP cốt lõi xuất hiện quá muộn (Tuần 6–7):** Phải làm xong toàn bộ tìm kiếm không dấu, bộ lọc nâng cao, lịch sử tìm kiếm, yêu thích (Tuần 3) rồi mới bắt đầu làm giỏ hàng/đặt đơn (Tuần 4–5) và xử lý đơn bên Admin (Tuần 6–7). Nếu bị hụt thời gian ở cuối kỳ, rủi ro chưa nối thông được luồng 2 thiết bị là rất cao.

### Đề xuất lộ trình mới theo hướng "MVP 2 thiết bị trước — Tiện ích mở rộng sau"

| Giai đoạn | Trọng tâm | Kết quả nghiệm thu |
|---|---|---|
| **GĐ 1 · Nền tảng & Dữ liệu chuẩn** (Tuần 1–2) | Chuẩn hóa seed JSON Tiếng Việt/VNĐ lên Firebase; cài DI, Room, DataStore; thống nhất Material 3; refactor 3 màn hiện có sang cấu trúc `core/domain/data/feature` và điều hướng chi tiết theo `foodId`. | App chạy mượt 3 màn hình tiếng Việt, giá VNĐ, xoay màn hình / kill process không mất trạng thái. |
| **GĐ 2 · Auth, Phân quyền & Địa chỉ** (Tuần 3) | Firebase Auth (Đăng nhập/Đăng ký/Quên mật khẩu), đọc `Roles/{uid}`, tách luồng điều hướng `CUSTOMER` vs `ADMIN`, hồ sơ cá nhân, sổ địa chỉ khách, Security Rules cơ bản. | Đăng nhập 2 tài khoản trên 2 máy vào đúng giao diện Khách và Quản lý. |
| **GĐ 3 · Giỏ hàng Room & Vòng đời đơn COD 2 máy (MỐC MVP)** (Tuần 4–6) | Xóa `TinyDB`, xây Giỏ hàng Room (theo tài khoản + gộp giỏ vãng lai), Checkout COD, tạo đơn, theo dõi đơn phía Khách + Hàng đợi xử lý đơn thời gian thực phía Admin + Thông báo trong app. | **Đạt ngay tiêu chí nghiệm thu cốt lõi:** Máy 1 đặt đơn → Máy 2 xác nhận/chế biến/giao/thu COD → Máy 1 nhảy trạng thái realtime. |
| **GĐ 4 · Khám phá nâng cao & Vận hành quán** (Tuần 7–9) | Khách: Tìm kiếm tiếng Việt không dấu, lọc/sắp xếp, lịch sử tìm kiếm, Yêu thích. Admin: Thêm/sửa/ẩn món & danh mục (chọn ảnh asset/HTTPS), cài đặt giờ mở cửa, phí giao, tạm ngưng nhận đơn & chặn checkout theo cấu hình quán. | Thay đổi giá/tình trạng hết món/đóng cửa trên máy Admin đồng bộ tức thì sang máy Khách và bước Checkout. |
| **GĐ 5 · Thống kê & Đóng gói đồ án** (Tuần 10–12) | Admin Tổng quan & Thống kê doanh thu, biểu đồ 7 ngày, đặt lại đơn cũ (Reorder), kiểm thử toàn diện `TC01`–`TC20` trên Firebase Emulator & thiết bị thật, hoàn thiện edge-to-edge, README, sơ đồ và kịch bản demo. | Sẵn sàng bảo vệ đồ án và đưa vào portfolio. |

---

## 5. Danh sách 6 điểm cần thảo luận & chốt quyết định

Bạn có thể xem qua và phản hồi theo từng số dưới đây (chốt xong tôi sẽ cập nhật lại hoàn chỉnh vào `docs/foodapp-development-plan.md`):

1. **Món bán chạy trên Trang chủ khách (Mục A1):**
   - `[Khuyến nghị]` Lưu `soldCount` trên `Foods/{foodId}` và tăng khi đơn `COMPLETED`, **hay** bỏ mục Bán chạy khỏi Trang chủ khách?
2. **Cấu trúc Thông báo trong ứng dụng (Mục A3):**
   - `[Khuyến nghị]` Dùng một node duy nhất `UserNotifications/{uid}/{notificationId}` (có sẵn `isRead`), **hay** muốn suy diễn thông báo từ lịch sử đơn hàng + `NotificationReads`?
3. **Chuyển đổi dữ liệu thực đơn Tiếng Việt & VNĐ (Mục B3):**
   - `[Khuyến nghị]` Tạo bộ dữ liệu seed JSON mới hoàn toàn bằng Tiếng Việt + giá VNĐ (`Long`) thay thế luôn dữ liệu USD hiện tại trên Firebase, **hay** cần giữ dữ liệu tiếng Anh hiện có?
4. **Dependency Injection trên AGP 9.4 (Mục B1):**
   - `[Khuyến nghị]` Dùng **Hilt (`>= 2.59.2`) + KSP (`>= 2.3.6`)** để làm đẹp CV/portfolio Android chuẩn doanh nghiệp, **hay** dùng **Koin** để gọn nhẹ, build nhanh?
5. **Trải nghiệm tài khoản `ADMIN` trên cùng 1 APK:**
   - `[Khuyến nghị]` Tài khoản `ADMIN` vào thẳng khu vực Quản lý (muốn đóng vai khách thì đăng xuất/dùng máy thứ 2), **hay** thêm nút *"Xem giao diện khách hàng (chế độ xem)"* ngay trong Cài đặt Admin?
6. **Thứ tự lộ trình triển khai (Mục C):**
   - `[Khuyến nghị]` Đảo luồng **Giỏ hàng Room + Đặt & Xử lý đơn 2 máy (MVP)** lên Giai đoạn 3 (trước khi làm Tìm kiếm nâng cao/Thống kê/Quản lý thực đơn), **hay** giữ nguyên thứ tự 8 giai đoạn như bản gốc?
