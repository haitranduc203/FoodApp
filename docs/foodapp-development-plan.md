# Kế hoạch phát triển hoàn thiện FoodApp

**Cập nhật ngày 11/12/2026** theo [các quyết định vòng 2](./foodapp-development-plan-feedback-round2.md). Mốc nghiệm thu MVP là **cuối tuần 6**, khi khách và quản lý hoàn tất cùng một đơn COD trên hai thiết bị.

## 1. Mục tiêu dự án

Phát triển FoodApp thành ứng dụng đặt đồ ăn phục vụ đồ án và portfolio Android Developer, bao quát quy trình từ lúc khách đặt món đến khi cửa hàng giao hàng và xác nhận thu tiền. Cùng một APK phục vụ hai vai trò. Tiêu chí nghiệm thu chính là khách đặt món trên thiết bị Android thứ nhất, quản lý xử lý trên thiết bị thứ hai và khách thấy tiến trình thay đổi theo thời gian thực.

| Hạng mục | Định hướng |
|---|---|
| Mô hình | Một cửa hàng tự điều phối giao hàng |
| Nền tảng | Android Native, Kotlin |
| Giao diện | Jetpack Compose, Material 3, Navigation Compose |
| Kiến trúc | MVVM, Repository, tổ chức theo tính năng |
| Dữ liệu từ xa | Firebase Authentication và Realtime Database |
| Lưu trữ cục bộ | Room và DataStore |
| Thanh toán | COD, thanh toán khi nhận hàng |
| Giao diện và tiền tệ | Tiếng Việt, VNĐ |
| Vai trò | Khách hàng và quản lý cửa hàng |

## 2. Hiện trạng mã nguồn

CodeGraph xác nhận ứng dụng đã có trang chủ, danh mục, danh sách món, chi tiết món và logic thêm món vào giỏ cục bộ. Ô tìm kiếm, biểu tượng yêu thích và thanh điều hướng dưới mới có phần giao diện hoặc trạng thái lựa chọn. Các luồng xác thực, địa chỉ, checkout, theo dõi đơn và quản lý quán cần được xây dựng. Hai bài kiểm thử hiện tại là bài mẫu.

- Tách trách nhiệm của `MainViewModel` theo tính năng. Phân biệt lỗi tải với danh sách rỗng trong `MainRepository`.
- Xây giỏ hàng Room theo mã món ổn định và ghi chú. Sau khi chuyển các màn hình sang Room, xóa `TinyDB.java`, `ManagmentCart.kt` và `ChangeNumberItemsListener.kt`. Giỏ thử nghiệm cũ trong `CartList` được bỏ qua. Lần đầu dùng phiên bản Room, người dùng bắt đầu với giỏ trống.
- Tách số lượng trong giỏ khỏi `FoodModel`. Điều hướng chi tiết bằng mã món để có thể khôi phục khi hệ điều hành khởi tạo lại tiến trình.
- Chuẩn hóa định dạng tiền để tránh hành vi cắt phần thập phân trong `FooterSection`. Chuyển chuỗi giao diện vào tài nguyên tiếng Việt và thống nhất Material 3.
- Tận dụng 9 ảnh danh mục và 64 ảnh món có sẵn để chuẩn bị dữ liệu demo.

## 3. Thiết kế tổng thể và phân quyền

```mermaid
flowchart TD
    A[Khởi động FoodApp] --> B{Kiểm tra phiên đăng nhập}
    B -->|Khách vãng lai| C[Khám phá thực đơn và thêm vào giỏ]
    C --> D[Đăng nhập hoặc đăng ký để đặt hàng]
    B -->|Đã đăng nhập| E{Kiểm tra vai trò}
    D --> E
    E -->|CUSTOMER| F[Trang chủ, Giỏ hàng, Yêu thích, Đơn hàng, Tài khoản]
    E -->|ADMIN| G[Tổng quan, Đơn hàng, Thực đơn, Thống kê, Cài đặt]
    F --> H[Xác nhận đặt hàng COD]
    H --> I[(Firebase Realtime Database)]
    G <--> I
    I --> F
```

- Khách vãng lai xem, tìm kiếm và thêm món vào giỏ. Đăng nhập để đặt hàng, lưu yêu thích và quản lý địa chỉ.
- Tài khoản đăng ký mới có vai trò `CUSTOMER`. Cấp quyền `ADMIN` thủ công trong môi trường quản trị Firebase. Sau khi xác thực, đọc `Roles/{uid}` và đưa `ADMIN` thẳng vào khu vực quản lý. Dùng tài khoản `CUSTOMER` trên thiết bị còn lại để xem giao diện khách.
- Firebase Security Rules kiểm soát quyền theo vai trò và quyền sở hữu dữ liệu.

## 4. Chức năng khách hàng

### Tài khoản và địa chỉ

- [ ] Kiểm tra phiên khi khởi động, đăng ký và đăng nhập bằng email, duy trì phiên và đăng xuất.
- [ ] Đặt lại mật khẩu qua email và đổi mật khẩu trong tài khoản.
- [ ] Xem và cập nhật họ tên, số điện thoại. Thêm, sửa, xóa và chọn địa chỉ mặc định.

### Trang chủ, tìm kiếm và chi tiết món

- [ ] Hiển thị địa chỉ nhận, trạng thái mở cửa, banner, danh mục, món nổi bật và món mới. Hiển thị món bán chạy cho cả khách vãng lai bằng cách ghép `PublicStats/BestSelling` với thực đơn đang hiển thị theo mã món.
- [ ] Hiển thị số lượng trên biểu tượng giỏ và các cập nhật đơn hàng trong ứng dụng.
- [ ] Tìm theo tên món, hỗ trợ tiếng Việt không dấu, lưu và xóa lịch sử tìm kiếm. Lọc theo danh mục, khoảng giá và tình trạng bán. Sắp xếp theo giá hoặc độ phổ biến. Hiển thị trạng thái không có kết quả.
- [ ] Tải thực đơn và xử lý tìm kiếm, lọc, sắp xếp cục bộ bằng Kotlin Flow.
- [ ] Hiển thị ảnh, mô tả, giá, thời gian chuẩn bị, calories, đánh giá khi có dữ liệu và tình trạng món.
- [ ] Chọn số lượng, nhập ghi chú, xem tổng tiền, thêm vào giỏ, bật hoặc tắt yêu thích và xem gợi ý cùng danh mục.

### Giỏ hàng

- [ ] Hiển thị các dòng món, chỉnh số lượng và ghi chú, xóa từng dòng hoặc xác nhận xóa cả giỏ.
- [ ] Tính lại số lượng và tiền hàng. Khôi phục giỏ sau khi đóng ứng dụng, báo món hết hàng hoặc đổi giá và chuyển sang checkout.

Cùng mã món và ghi chú thì cộng dồn. Ghi chú khác tạo dòng riêng. Mỗi dòng có từ 1 đến 99 món. Room lưu riêng giỏ của từng tài khoản và giỏ vãng lai. Khi khách đăng nhập, gộp giỏ vãng lai vào giỏ của khách và đánh dấu đã gộp trong cùng một giao dịch Room để tránh nhập trùng.

### Xác nhận đặt hàng

Checkout hiển thị người nhận, số điện thoại, địa chỉ, từng món kèm số lượng và đơn giá, ghi chú chung, phương thức COD, tạm tính, phí giao và tổng thanh toán.

```text
Tạm tính = Σ (Đơn giá × Số lượng)
Phí giao mặc định = 15.000 ₫
Miễn phí giao khi tạm tính ≥ 150.000 ₫
Tổng thanh toán = Tạm tính + Phí giao
```

Quán có thể đổi phí và ngưỡng miễn phí giao. Trước khi tạo đơn, kiểm tra phiên đăng nhập, thông tin người nhận, giờ hoạt động và trạng thái nhận đơn, giỏ có món, tình trạng món, giá trị đơn tối thiểu, giá và phí hiện tại. Nếu báo giá đổi, hiển thị lại để khách xác nhận.

### Chống đặt trùng và khôi phục checkout (TC09–TC10)

1. Khi khách xác nhận, khóa nút đặt hàng, tạo một `orderId` bằng UUID v4 và lưu yêu cầu chờ vào Room trước khi gửi. Lưu cả `uid`, mã đơn, nội dung đã xác nhận và số lượng từng dòng giỏ để có thể đối chiếu sau khi mở lại ứng dụng.
2. Gửi tới `Orders/{orderId}` với điều kiện chỉ tạo khi đơn chưa tồn tại. Đơn mới có `status = PENDING`, `paymentStatus = UNPAID` và sự kiện đầu tiên trong lịch sử.
3. Nếu mất mạng hoặc ứng dụng bị đóng, khi đúng tài khoản đăng nhập lại và có kết nối, đối chiếu mã đơn với máy chủ. Nếu đơn đã tồn tại và khớp yêu cầu, hoàn tất xử lý tại máy khách. Nếu máy chủ xác nhận đường dẫn trống, kiểm tra lại báo giá và gửi lại với cùng mã đơn.
4. Khi chỉ có dữ liệu bộ nhớ đệm, bị từ chối quyền hoặc chưa xác định được kết quả, giữ yêu cầu chờ và giỏ hàng. Hiển thị trạng thái cho khách và cho phép kiểm tra lại.
5. Sau khi máy chủ xác nhận, dùng một giao dịch Room để trừ đúng số lượng đã đặt và kết thúc yêu cầu chờ. Bảo toàn các món khách thêm sau khi gửi. Mở chi tiết đơn đã tạo.

### Đơn hàng, yêu thích và thông báo

- [ ] Xem đơn đang xử lý, lịch sử, chi tiết và tiến trình theo thời gian thực.
- [ ] Hủy đơn đang chờ xác nhận, xem lý do quán từ chối, gọi quán và đặt lại với giá và tình trạng món hiện tại.
- [ ] Đồng bộ danh sách yêu thích theo tài khoản.
- [ ] Tạo thông báo từ `Orders/{orderId}/statusHistory/{eventId}`. Chỉ hiển thị và đếm chưa đọc với sự kiện có `actorUid != currentUid`. Các thao tác khách tự tạo hoặc hủy đơn vẫn xuất hiện trong lịch sử đơn.
- [ ] Khi khách đánh dấu đã đọc, ghi `true` vào `NotificationReads/{uid}/{orderId}/{eventId}`. Khi nhấn thông báo, mở đúng đơn liên quan.

## 5. Chức năng quản lý cửa hàng

- [ ] **Tổng quan** — Doanh thu và tổng đơn hôm nay, số đơn theo trạng thái, số món hết hàng và 5 món bán chạy.
- [ ] **Xử lý đơn** — Nhận đơn thời gian thực, lọc trạng thái, tìm theo mã hoặc số điện thoại, xem thông tin người nhận, món và ghi chú. Xác nhận, từ chối, chuyển chế biến, chuyển giao, xác nhận giao thành công đã thu COD hoặc ghi nhận giao thất bại.
- [ ] **Thực đơn** — Thêm, sửa và ẩn món, đổi giá, bật hoặc tắt còn hàng và món nổi bật, quản lý danh mục, tìm kiếm và lọc. Chọn ảnh từ bảng chọn ở cạnh dưới màn hình hoặc nhập URL HTTPS. Ẩn món để giữ dữ liệu lịch sử.
- [ ] **Cài đặt** — Tên, địa chỉ, số điện thoại, giờ mở và đóng cửa, tạm ngừng nhận đơn, phí giao, ngưỡng miễn phí giao, mức đơn tối thiểu và thời gian chuẩn bị dự kiến.
- [ ] **Thống kê** — Doanh thu theo ngày, tuần và tháng, biểu đồ 7 ngày, số đơn theo trạng thái, món bán chạy theo số lượng, giá trị đơn trung bình, tỷ lệ hủy và lọc theo khoảng thời gian.

### Doanh thu và món bán chạy

- Chỉ tính đơn có `status = COMPLETED` và `paymentStatus = PAID`. Mỗi đơn đóng góp `totalAmount` một lần vào doanh thu theo `completedAt` ở múi giờ Việt Nam. Bộ lọc thời gian trên màn hình quản lý chỉ áp dụng cho báo cáo đang xem.
- Sau khi máy chủ xác nhận thu COD và khi mở lại khu vực quản lý, máy `ADMIN` lấy toàn bộ tập đơn đủ điều kiện và cộng số lượng theo `foodId` trên tất cả các dòng, kể cả các dòng khác ghi chú.
- Ghi toàn bộ bảng công khai bằng một lần gọi `setValue(fullBestSellingMap)` tại `PublicStats/BestSelling`. Thay cả bảng giúp loại bỏ món đã rời bảng xếp hạng. Chỉ công bố mã món và `soldCount`.
- Với kịch bản một máy quản lý, chấp nhận bảng xếp hạng cập nhật trễ khi mất kết nối. Giữ bảng cũ nếu tải dữ liệu thất bại hoặc chưa đủ dữ liệu, tính lại sau khi kết nối trở lại. Nếu máy chủ xác nhận tập đơn hợp lệ rỗng, xóa bảng cũ bằng kết quả rỗng.

## 6. Vòng đời đơn hàng

```mermaid
stateDiagram-v2
    [*] --> PENDING: Khách đặt hàng
    PENDING --> CONFIRMED: Quán xác nhận
    PENDING --> CANCELLED: Khách hủy
    PENDING --> REJECTED: Quán từ chối
    CONFIRMED --> PREPARING: Bắt đầu chế biến
    CONFIRMED --> CANCELLED: Quán hủy
    PREPARING --> DELIVERING: Bàn giao giao hàng
    PREPARING --> CANCELLED: Quán hủy
    DELIVERING --> COMPLETED: Giao xong và thu COD
    DELIVERING --> DELIVERY_FAILED: Giao thất bại
    COMPLETED --> [*]
    CANCELLED --> [*]
    REJECTED --> [*]
    DELIVERY_FAILED --> [*]
```

- Lưu mã đơn duy nhất, bản sao tên món, đơn giá, số lượng, ghi chú, địa chỉ và thông tin người nhận tại thời điểm đặt.
- Dùng `runTransaction()` tại `Orders/{orderId}` để kiểm tra trạng thái hiện tại và ghi đồng thời trạng thái mới cùng sự kiện `statusHistory/{eventId}`. Mỗi sự kiện có `status`, `timestamp`, `actorUid`, `actorRole` và `reason`. Bắt buộc có lý do khi hủy, từ chối hoặc giao thất bại.
- Tách `status` khỏi `paymentStatus`. Khi quản lý xác nhận giao thành công và thu COD, ghi `COMPLETED`, `PAID`, `paidAt`, `completedAt` và sự kiện hoàn thành trong cùng giao dịch. Đơn hủy, bị từ chối hoặc giao thất bại giữ `UNPAID`.
- Khách chỉ hủy được khi đơn ở `PENDING`. Khóa trạng thái sau khi đơn kết thúc.
- Khi khách hủy và quán xác nhận đồng thời, chỉ một thao tác được chấp nhận. Hàm xử lý transaction cần xử lý được cả lần gọi lại và giá trị `null` ban đầu khi bộ nhớ đệm chưa có đơn. Chỉ tính lại bảng bán chạy sau khi máy chủ xác nhận đơn đã hoàn thành.

## 7. Kiến trúc Android

Giữ một module `app` và refactor dần theo từng tính năng. Compose gửi hành động cho ViewModel, nhận trạng thái bằng `StateFlow`. ViewModel gọi nghiệp vụ và Repository, Repository phối hợp Firebase với Room hoặc DataStore. Dùng Hilt cho dependency injection, Coil để tải ảnh và JUnit cùng Compose UI Test để kiểm thử.

| Khu vực | Trách nhiệm |
|---|---|
| `core` | Điều hướng, giao diện dùng chung và tiện ích |
| `domain` | Model, hợp đồng Repository, nghiệp vụ tính tiền, kiểm tra checkout, đặt đơn và chuyển trạng thái |
| `data` | Firebase DTO, Room entity và DAO, chuyển đổi dữ liệu, triển khai Repository |
| `feature` | Auth, Home, Search, Food Detail, Cart, Checkout, Favorite, Order, Profile, Address, Notification và Admin |
| `di` | Cấu hình Hilt |

Các Repository chính gồm `AuthRepository`, `UserRepository`, `FoodRepository`, `CartRepository`, `FavoriteRepository`, `OrderRepository`, `StoreRepository` và `StatisticsRepository`. Room lưu giỏ và yêu cầu checkout đang chờ theo tài khoản. DataStore lưu tùy chọn và lịch sử tìm kiếm. Các nghiệp vụ trọng tâm gồm `CalculateCartTotalUseCase`, `ValidateCheckoutUseCase`, `PlaceOrderUseCase` và `UpdateOrderStatusUseCase`.

### Kiểm tra tương thích đầu giai đoạn 1

1. Xác định phiên bản Kotlin tích hợp thực tế của AGP `9.4.1`. Đồng bộ phiên bản plugin Kotlin Compose đang khai báo `2.2.10` trong `gradle/libs.versions.toml` với phiên bản Kotlin tích hợp.
2. Tích hợp Hilt từ `2.59.2` và KSP từ `2.3.6`. Dùng KSP cho cả Hilt và Room. Ghi cố định các phiên bản đã kiểm chứng trong version catalog.
3. Chạy `./gradlew.bat :app:assembleDebug :app:assembleRelease` trên Windows trước khi refactor sâu. Kiểm tra cả cấu hình tối ưu hóa R8 của bản release.

### Đồng bộ dữ liệu theo thời gian thực

- Trong `MainRepository`, thay lượt đọc một lần của `loadBestFood()` và `loadFiltered()` bằng dữ liệu từ luồng thực đơn dùng chung. Dùng một `addValueEventListener` cho mỗi đường dẫn `Category`, `Foods`, `StoreSettings` và `PublicStats/BestSelling`.
- Bọc listener bằng `callbackFlow`, chia sẻ bằng `stateIn` với `SharingStarted.WhileSubscribed(5_000)` và gỡ listener trong `awaitClose`. Dùng `combine` để lọc danh mục, món nổi bật, tìm kiếm không dấu và sắp xếp cục bộ.
- Dùng `ServerValue.TIMESTAMP` cho thời điểm tạo đơn, sự kiện, thu tiền và hoàn thành. Đọc `.info/serverTimeOffset` để ước tính giờ máy chủ khi kiểm tra giờ mở cửa theo múi giờ Việt Nam.

## 8. Firebase và dữ liệu

### Cấu trúc Realtime Database

| Node | Dữ liệu |
|---|---|
| `Users/{uid}` | Hồ sơ khách, email, số điện thoại, thời điểm tạo |
| `Roles/{uid}` | Vai trò tài khoản do quản trị cấp |
| `Addresses/{uid}/{addressId}` | Người nhận, điện thoại, địa chỉ và lựa chọn mặc định |
| `Category/{categoryId}` | `id`, tên danh mục tiếng Việt và đường dẫn ảnh |
| `Foods/{foodId}` | `id`, `categoryId`, tên, mô tả, `priceVnd`, ảnh, `isActive`, `isAvailable`, `isFeatured` và thời điểm tạo, cập nhật |
| `PublicStats/BestSelling/{foodId}/soldCount` | Tổng số lượng món đã bán từ các đơn hoàn thành và thu COD |
| `Favorites/{uid}/{foodId}` | Món yêu thích của tài khoản |
| `Orders/{orderId}` | `userId`, `items`, `deliveryAddress`, ghi chú, `subtotal`, `shippingFee`, `totalAmount`, `status`, `paymentStatus`, `createdAt`, `paidAt`, `completedAt` |
| `Orders/{orderId}/statusHistory/{eventId}` | Lịch sử chuyển trạng thái và nguồn sự kiện thông báo theo mục 6 |
| `NotificationReads/{uid}/{orderId}/{eventId}` | Giá trị `true` khi người dùng đã đọc sự kiện |
| `StoreSettings` | Thông tin quán, giờ hoạt động, trạng thái nhận đơn và cấu hình phí |

### Chuẩn hóa thực đơn và dữ liệu mẫu

1. Xuất bản sao JSON của database hiện tại trước khi thay dữ liệu. Lưu bản sao ở nơi riêng, ngoài bộ dữ liệu demo và kho mã nguồn.
2. Soạn `docs/seed/firebase-seed.json` gồm `Category`, `Foods` và `StoreSettings`. Việt hóa tên danh mục, tên và mô tả món. Dùng `String` cho `id` và `categoryId`, đồng nhất với khóa Firebase. Thay `Price` theo USD bằng `priceVnd` nguyên kiểu `Long` trong Kotlin, hiển thị dạng **35.000 ₫**.
3. Phân biệt hiển thị trên thực đơn (`isActive`), tình trạng còn bán (`isAvailable`) và món nổi bật (`isFeatured`). Giữ liên kết tới 9 ảnh trong `assets/category/` và 64 ảnh trong `assets/food/`. Hỗ trợ cả `file:///android_asset/...` và URL HTTPS.
4. Nhập thử vào Firebase Emulator. Kiểm tra ID, liên kết món với danh mục, tên tiếng Việt, giá, ảnh, cờ trạng thái và cấu hình quán. Sau khi đạt kiểm thử, nhập các nhánh đã kiểm tra vào instance `asia-southeast1` và đối chiếu lại trên hai thiết bị.

### Phân quyền và toàn vẹn đơn

Áp dụng nguyên tắc mặc định từ chối trong Firebase Security Rules. Kiểm thử từng quyền trên Emulator ngay khi triển khai tính năng tương ứng.

| Phạm vi | Quyền và điều kiện |
|---|---|
| Thực đơn, cấu hình công khai và `PublicStats/BestSelling` | Cho phép đọc cả khi chưa đăng nhập. Chỉ `ADMIN` được ghi. |
| Hồ sơ, địa chỉ, yêu thích và `NotificationReads/{uid}` | Chỉ tài khoản đã xác thực có `auth.uid === $uid` được đọc, ghi dữ liệu của mình. |
| `Roles/{uid}` | Cho phép đọc vai trò của chính mình. Việc cấp quyền quản lý thực hiện qua môi trường quản trị Firebase. |
| Danh sách `Orders` | `ADMIN` đọc toàn bộ. Khách đã đăng nhập chỉ được truy vấn với `query.orderByChild === 'userId' && query.equalTo === auth.uid`. Phía Android gọi `orderByChild("userId").equalTo(currentUid)`. Khai báo `.indexOn` cho `userId`, `status`, `createdAt`. |
| Đọc `Orders/{orderId}` | Yêu cầu đăng nhập và thỏa một trong ba điều kiện ở biểu thức bên dưới. Khi mã đơn chưa tồn tại, khách nhận kết quả rỗng để khôi phục checkout. Đơn đã tồn tại của khách khác bị từ chối. |
| Tạo đơn | Chỉ cho tạo tại mã trống với `userId === auth.uid`, `status = PENDING`, `paymentStatus = UNPAID` và sự kiện tạo đơn hợp lệ. |
| Cập nhật đơn | Chủ đơn chỉ được chuyển `PENDING` sang `CANCELLED`. Quản lý thực hiện các bước dành cho quán theo mục 6. Kiểm tra cả trạng thái cũ, trạng thái mới và người thực hiện. Chặn xóa đơn và sửa lịch sử cũ. |

Điều kiện `.read` tại `Orders/$orderId` cho thao tác đọc trực tiếp và transaction (TC09–TC10) là

```text
auth != null && (
  root.child('Roles').child(auth.uid).val() === 'ADMIN' ||
  !data.exists() ||
  data.child('userId').val() === auth.uid
)
```

Kết hợp `.write` và `.validate` để giữ nguyên `userId`, `items`, `deliveryAddress`, ghi chú, `subtotal`, `shippingFee`, `totalAmount` và `createdAt` sau khi tạo. Kiểm tra sự kiện mới khớp trạng thái, tài khoản và vai trò thực tế. Chỉ cho ghi nhận đã thu tiền cùng bước hoàn thành đơn.

Trong phạm vi đồ án, ứng dụng quản lý đối chiếu giá và tổng tiền trước khi xác nhận. Phương án thương mại cần backend đáng tin cậy để tính tiền và kiểm tra giờ hoạt động khi tạo đơn.

## 9. Giao diện và trải nghiệm

- Giữ nền xám đen, xanh lá chủ đạo, cam làm màu nhấn. Dùng Material 3, card bo 12–16 dp, khoảng cách 4, 8, 12, 16 và 24 dp, ảnh cắt đồng nhất và typography hỗ trợ tiếng Việt.
- Điều hướng khách gồm Trang chủ, Giỏ hàng, Yêu thích, Đơn hàng và Tài khoản. Điều hướng quản lý gồm Tổng quan, Đơn hàng, Thực đơn, Thống kê và Cài đặt.
- Dùng chung card món, danh mục, đơn và địa chỉ, nhãn trạng thái, định dạng giá, chọn số lượng, nút chính, ô tìm kiếm, hộp xác nhận và dòng thời gian đơn.
- Hỗ trợ trạng thái tải, dữ liệu, rỗng và lỗi có thử lại. Kiểm tra edge-to-edge, bàn phím, kích thước màn hình và khả năng truy cập.

## 10. Lộ trình triển khai

Lộ trình 12 tuần cho một lập trình viên làm 15–20 giờ mỗi tuần. Ưu tiên luồng đặt và xử lý đơn trên hai thiết bị trong 6 tuần đầu. Tìm kiếm nâng cao, yêu thích và biểu đồ được triển khai sau khi nghiệm thu MVP.

| Giai đoạn | Công việc | Nghiệm thu |
|---|---|---|
| 1 · Tuần 1–2 | Kiểm tra build debug và release với Kotlin, Hilt, KSP và Room. Thiết lập DataStore, Material 3, kiến trúc theo tính năng, dữ liệu mẫu, Emulator, listener liên tục và điều hướng bằng mã món | Ba màn hình hiện có hiển thị tiếng Việt, giá VNĐ và khôi phục được sau khi tiến trình khởi tạo lại |
| 2 · Tuần 3 | Firebase Auth, hồ sơ, sổ địa chỉ, vai trò, điều hướng và Security Rules | Hai tài khoản vào đúng khu vực trên hai máy. Khách chỉ truy cập dữ liệu được phép |
| 3 · Tuần 4 | Giỏ Room, gộp giỏ vãng lai, bỏ TinyDB, kiểm tra báo giá và cấu hình quán, checkout COD, lưu yêu cầu chờ và khôi phục đơn | Đặt được đơn, mở lại khi bị gián đoạn và xác nhận chỉ có một đơn |
| 4 · Tuần 5–6 | Hàng đợi quản lý, chi tiết và lịch sử đơn, chuyển trạng thái bằng transaction, thu COD, hủy, từ chối, giao thất bại và thông báo trong app | **MVP cuối tuần 6** đạt kịch bản hai thiết bị bên dưới |
| 5 · Tuần 7–8 | Quản lý danh mục, thực đơn, ảnh, giá, hết món, giờ hoạt động, phí giao và tạm ngừng nhận đơn | Thay đổi của quán xuất hiện trên máy khách và được áp dụng khi checkout |
| 6 · Tuần 9 | Tìm kiếm không dấu, lọc, sắp xếp, lịch sử tìm kiếm, yêu thích và đặt lại đơn | Khách tìm, lưu và đặt lại món theo giá và tình trạng hiện tại |
| 7 · Tuần 10 | Tổng quan, doanh thu, biểu đồ, lọc thời gian và bảng món bán chạy công khai | Số liệu khớp tập đơn mẫu và vẫn đúng khi chạy lại phép tổng hợp |
| 8 · Tuần 11–12 | Kiểm thử tích hợp, quyền, kết nối, màn hình, hiệu năng Compose và bản release. Chuẩn bị tài khoản, README, sơ đồ, APK và kịch bản demo | Trình diễn toàn bộ luồng chính và xử lý được các lỗi quan trọng |

**Kịch bản nghiệm thu MVP** — Trên máy thứ nhất, khách chọn món, nhập địa chỉ và đặt đơn COD. Trên máy thứ hai, quản lý nhận đơn, xác nhận, chuyển sang chế biến, giao hàng và xác nhận thu tiền. Máy khách tự cập nhật sau mỗi bước. Hai máy hiển thị cùng mã đơn, số tiền, trạng thái `COMPLETED` và `PAID`.

## 11. Kế hoạch kiểm thử

Viết kiểm thử nghiệp vụ theo từng giai đoạn. Kiểm tra quyền bằng Firebase Emulator Suite và chạy kịch bản đồng bộ trên hai thiết bị. Giai đoạn cuối tập trung vào tích hợp và hồi quy.

| Mã | Tình huống | Kết quả mong đợi |
|---|---|---|
| TC01 | Đăng nhập bằng tài khoản quản lý | Mở tổng quan quản lý |
| TC02 | Khách truy cập dữ liệu quản trị | Firebase từ chối |
| TC03 | Thêm cùng món nhiều lần | Cộng dồn số lượng |
| TC04 | Cùng món có ghi chú khác | Hai dòng giỏ |
| TC05 | Đóng và mở lại app | Giỏ được khôi phục |
| TC06 | Đặt khi quán đóng | Chặn tạo đơn |
| TC07 | Món hết trong checkout | Yêu cầu cập nhật giỏ |
| TC08 | Giá hoặc phí đổi | Yêu cầu xác nhận lại |
| TC09 | Nhấn đặt nhiều lần hoặc gửi lại cùng yêu cầu | Dùng chung một `orderId`, chỉ tạo một đơn và một sự kiện ban đầu |
| TC10 | Tắt app trước khi máy chủ nhận đơn hoặc sau khi máy chủ lưu nhưng chưa trả kết quả | Khôi phục từ Room, đối chiếu đúng tài khoản và mã đơn. Chỉ gửi lại khi máy chủ xác nhận mã trống. Dọn đúng số lượng đã đặt một lần |
| TC11 | Khách hủy cùng lúc quán xác nhận | Chỉ một thao tác được chấp nhận |
| TC12 | Khách hủy lúc đang chế biến | Bị từ chối |
| TC13 | Quán cập nhật trạng thái | Khách thấy cập nhật theo thời gian thực |
| TC14 | Tạm tính đạt 150.000 ₫ | Miễn phí giao theo cấu hình mặc định |
| TC15 | Giao thất bại | Không ghi nhận doanh thu |
| TC16 | Giá món đổi sau khi hoàn tất đơn | Lịch sử giữ giá đã đặt |
| TC17 | Đăng xuất và đổi tài khoản | Giỏ và đơn được cô lập theo tài khoản |
| TC18 | Android khởi tạo lại tiến trình | Khôi phục màn hình và dữ liệu phù hợp |
| TC19 | Khách tự cấp quyền quản lý | Firebase từ chối |
| TC20 | Xác nhận thu tiền hai lần | Chỉ một sự kiện hoàn thành, một lần ghi nhận doanh thu và một bộ mốc `paidAt`, `completedAt` |
| TC21 | Khách truy vấn đơn theo UID, đọc trực tiếp và thử đọc ngoài phạm vi | Đọc được danh sách và chi tiết đơn của mình. Truy vấn toàn bộ, truy vấn UID khác và đọc đơn của khách khác đều bị từ chối |
| TC22 | Đọc mã đơn chưa tồn tại, mất kết nối hoặc bị từ chối quyền | Khách đã đăng nhập nhận kết quả rỗng khi máy chủ xác nhận mã chưa tồn tại. Lỗi quyền hoặc mất kết nối giữ nguyên yêu cầu chờ |
| TC23 | Khách cố sửa tiền, chủ đơn, địa chỉ, lịch sử hoặc tự đánh dấu đã thu COD khi hủy | Firebase từ chối toàn bộ cập nhật sai quy tắc |
| TC24 | Khách tự tạo, hủy đơn hoặc nhận cập nhật của quán | Lịch sử đủ sự kiện. Chỉ thao tác của người khác tạo thông báo. Dấu đã đọc lưu theo đúng người, đơn và sự kiện |
| TC25 | Quản lý đổi giá, ẩn món, báo hết hoặc đóng cửa khi khách đang xem | Màn hình khách tự cập nhật. Checkout kiểm tra lại giá và tình trạng nhận đơn |
| TC26 | Tính lại bảng bán chạy sau gián đoạn, có nhiều dòng cùng món và có món rời bảng | Số lượng khớp các đơn hoàn thành đã thu tiền, không cộng trùng. Khách vãng lai đọc được bảng, chỉ quản lý được ghi |
| TC27 | Bản cũ có `CartList`, sau đó khách thêm món vào giỏ vãng lai Room và đăng nhập nhiều lần | Giỏ Room bắt đầu trống, chỉ gộp các món mới từ giỏ vãng lai một lần |
| TC28 | Nhập dữ liệu mẫu trên Emulator và mở thực đơn ở cả hai máy | Mã món và danh mục liên kết đúng, tên và giá VNĐ nhất quán, ảnh asset có ký tự đặc biệt và ảnh HTTPS tải được |

## 12. Mở rộng sau phiên bản hoàn chỉnh

| Ưu tiên | Tính năng |
|---|---|
| P1 | Voucher, size và topping, đánh giá sau giao, Firebase Cloud Messaging |
| P2 | Tích điểm, VNPay hoặc MoMo sandbox, Google Maps, đặt trước theo giờ |
| P3 | Chat với quán, tài khoản tài xế, gợi ý cá nhân hóa, backend riêng |

## 13. Sản phẩm bàn giao

- APK Android với hai vai trò, đặt và xử lý đơn COD, quản lý thực đơn, vận hành quán và theo dõi doanh thu.
- Mã nguồn MVVM theo tính năng, Firebase Authentication, Realtime Database, Security Rules và giỏ hàng Room.
- Bộ kiểm thử nghiệp vụ, giao diện và Firebase Security Rules, bộ dữ liệu `docs/seed/firebase-seed.json` và hai tài khoản demo `CUSTOMER`, `ADMIN`.
- README, sơ đồ kiến trúc và nghiệp vụ, kịch bản trình diễn phục vụ báo cáo đồ án.

Ưu tiên hoàn thiện vòng đời đơn hàng trước, sau đó bổ sung công cụ vận hành quán và hoàn thiện trải nghiệm trình diễn.
