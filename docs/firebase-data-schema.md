# Hợp đồng cấu trúc dữ liệu Firebase Realtime Database (`Task 3.1 → Task 3.2`)

Tài liệu này định nghĩa cấu trúc dữ liệu chính thức của bộ thực đơn tiếng Việt và cấu hình cửa hàng trong `docs/seed/firebase-seed.json`, làm **hợp đồng dữ liệu (data contract)** cho quá trình refactor DTO, Mapper, Domain Model và Repository ở **Task 3.2**.

---

## 1. Cây dữ liệu tổng thể

Trong phạm vi thực đơn và cấu hình công khai (Task 3.1), Realtime Database gồm 3 nhánh gốc trong file seed (và chuẩn bị nhánh `PublicStats/BestSelling` trong Security Rules cho giai đoạn thống kê đơn hàng):

```text
/ (root — mặc định từ chối đọc/ghi)
├── Category/
│   ├── cat_001/
│   │   ├── id: "cat_001"
│   │   ├── name: "Pizza"
│   │   └── imagePath: "file:///android_asset/category/cat1.png"
│   └── ... (cat_001 .. cat_009)
│
├── Foods/
│   ├── food_001/
│   │   ├── id: "food_001"
│   │   ├── categoryId: "cat_001"
│   │   ├── name: "Pizza phô mai Margherita"
│   │   ├── description: "..."
│   │   ├── priceVnd: 89000
│   │   ├── imagePath: "file:///android_asset/food/margherita.jpg"
│   │   ├── rating: 4.5
│   │   ├── preparationTimeMinutes: 15
│   │   ├── calories: 550
│   │   ├── isActive: true
│   │   ├── isAvailable: true
│   │   ├── isFeatured: true
│   │   ├── createdAt: 1794704400000
│   │   └── updatedAt: 1797159600000
│   └── ... (food_001 .. food_064)
│
├── StoreSettings/
│   ├── storeName: "Love Food Kitchen"
│   ├── address: "125 Nguyễn Thị Minh Khai, Phường Bến Thành, Quận 1, TP. Hồ Chí Minh"
│   ├── phone: "0901234567"
│   ├── isAcceptingOrders: true
│   ├── openingTime: "08:00"
│   ├── closingTime: "22:00"
│   ├── timezone: "Asia/Ho_Chi_Minh"
│   ├── shippingFeeVnd: 15000
│   ├── freeShippingThresholdVnd: 150000
│   ├── minimumOrderVnd: 30000
│   ├── estimatedPreparationMinutes: 20
│   └── updatedAt: 1797210000000
│
└── PublicStats/                   # Khai báo sẵn quyền đọc công khai trong database.rules.json
    └── BestSelling/               # Sẽ do máy ADMIN tổng hợp từ tập đơn COMPLETED + PAID ở giai đoạn sau
        └── {foodId}/
            └── soldCount: 0
```

> **Nguyên tắc khóa lưu trữ:** `Category` và `Foods` sử dụng **JSON Object theo khóa chuỗi ổn định** (`cat_001`..`cat_009`, `food_001`..`food_064`), tuyệt đối không sử dụng khóa số tuần tự `0..N` (tránh việc Firebase RTDB tự ép kiểu thành JSON Array gây lệch chỉ mục khi ẩn/xóa/thêm bản ghi).

---

## 2. Đặc tả chi tiết từng Node

### 2.1. Node `Category/{categoryId}`

| Tên field | Kiểu JSON | Kiểu Kotlin dự kiến (DTO / Domain) | Bắt buộc | Giá trị mặc định (DTO) | Ý nghĩa nghiệp vụ & ràng buộc |
|---|---|---|---|---|---|
| `id` | `string` | `String?` / `String` | Có | `""` (fallback về `snapshot.key`) | Định danh danh mục, bắt buộc trùng khớp 100% với Firebase key `{categoryId}` (định dạng `cat_001`..`cat_009`). |
| `name` | `string` | `String?` / `String` | Có | `""` | Tên hiển thị tiếng Việt tự nhiên của danh mục (không rỗng, đã trim). |
| `imagePath` | `string` | `String?` / `String` | Có | `""` | Đường dẫn ảnh danh mục (`file:///android_asset/category/...` hoặc URL `https://...`). |

### 2.2. Node `Foods/{foodId}`

| Tên field | Kiểu JSON | Kiểu Kotlin dự kiến (DTO / Domain) | Bắt buộc | Giá trị mặc định (DTO) | Ý nghĩa nghiệp vụ & ràng buộc |
|---|---|---|---|---|---|
| `id` | `string` | `String?` / `String` | Có | `""` (fallback về `snapshot.key`) | Định danh món ăn ổn định, trùng khớp 100% với Firebase key `{foodId}` (`food_001`..`food_064`). Dùng cho route `detail/{foodId}` và khóa ngoại giỏ hàng Room. |
| `categoryId` | `string` | `String?` / `String` | Có | `""` | Khóa ngoại tham chiếu tới `Category/{categoryId}`. Mọi `categoryId` phải tồn tại trong `Category`. |
| `name` | `string` | `String?` / `String` | Có | `""` | Tên món ăn tiếng Việt (giữ danh từ riêng ẩm thực quốc tế khi phù hợp). |
| `description` | `string` | `String?` / `String` | Có | `""` | Mô tả thành phần và hương vị món ăn bằng tiếng Việt. |
| `priceVnd` | `number` (integer) | `Long?` / `Long` | Có | `0L` | Đơn giá bán hiện hành tính bằng **đồng nguyên (VNĐ)**, `> 0`, không lưu chuỗi hay ký hiệu `₫`. |
| `imagePath` | `string` | `String?` / `String` | Có | `""` | URI RFC 3986 tới ảnh trong APK (`file:///android_asset/food/<percent-encoded-name>`) hoặc URL `https://...`. |
| `rating` | `number` (float) | `Double?` / `Double` | Không (optional/nullable) | `0.0` | Điểm đánh giá trung bình trong đoạn `[0.0, 5.0]`. Nếu không có dữ liệu (`null`), lược bỏ khóa khỏi JSON RTDB; giá trị `0` hợp lệ được bảo toàn nguyên vẹn. |
| `preparationTimeMinutes` | `number` (integer) | `Int?` / `Int` | Có | `15` | Thời gian chế biến dự kiến của riêng món đó (phút, số nguyên `> 0`). |
| `calories` | `number` (integer) | `Int?` / `Int` | Không (optional/nullable) | `0` | Năng lượng ước tính (kcal, số nguyên `>= 0`). Nếu không có dữ liệu (`null`), lược bỏ khóa khỏi JSON RTDB; giá trị `0` hợp lệ được bảo toàn nguyên vẹn. |
| `isActive` | `boolean` | `Boolean?` / `Boolean` | Có | `true` | `true`: hiển thị trên thực đơn khách hàng; `false`: ẩn khỏi thực đơn khách (vẫn giữ bản ghi cho lịch sử đơn & màn hình Admin). |
| `isAvailable` | `boolean` | `Boolean?` / `Boolean` | Có | `true` | `true`: món hiện còn bán; `false`: tạm hết hàng (vẫn hiển thị nếu `isActive == true` kèm nhãn hết hàng, chặn đặt ở checkout `TC07`). |
| `isFeatured` | `boolean` | `Boolean?` / `Boolean` | Có | `false` | `true`: món được quán chọn làm nổi bật trên Trang chủ. Quy ước seed: món nổi bật luôn có `isActive == true && isAvailable == true`. |
| `createdAt` | `number` (integer) | `Long?` / `Long` | Có | `0L` | Thời điểm tạo món (Unix epoch milliseconds `> 0`). Dùng để sắp xếp nhóm **Món mới** trên Trang chủ. |
| `updatedAt` | `number` (integer) | `Long?` / `Long` | Có | `0L` | Thời điểm cập nhật gần nhất (Unix epoch milliseconds, `updatedAt >= createdAt`). |

### 2.3. Node `StoreSettings`

| Tên field | Kiểu JSON | Kiểu Kotlin dự kiến (DTO / Domain) | Bắt buộc | Giá trị mặc định (DTO) | Ý nghĩa nghiệp vụ & ràng buộc |
|---|---|---|---|---|---|
| `storeName` | `string` | `String?` / `String` | Có | `"Love Food"` | Tên hiển thị của cửa hàng. |
| `address` | `string` | `String?` / `String` | Có | `""` | Địa chỉ cửa hàng hiển thị cho khách. |
| `phone` | `string` | `String?` / `String` | Có | `""` | Số điện thoại liên hệ của quán (phục vụ nút gọi quán ở chi tiết đơn). |
| `isAcceptingOrders` | `boolean` | `Boolean?` / `Boolean` | Có | `true` | Công tắc nhận đơn khẩn cấp của quản lý (`false` → tạm ngừng nhận đơn `TC06`). |
| `openingTime` | `string` | `String?` / `String` | Có | `"08:00"` | Giờ mở cửa định dạng 24h `HH:mm`. |
| `closingTime` | `string` | `String?` / `String` | Có | `"22:00"` | Giờ đóng cửa định dạng 24h `HH:mm`. |
| `timezone` | `string` | `String?` / `String` | Có | `"Asia/Ho_Chi_Minh"` | Định danh múi giờ IANA dùng để đối chiếu giờ mở/đóng cửa cùng `.info/serverTimeOffset`. |
| `shippingFeeVnd` | `number` (integer) | `Long?` / `Long` | Có | `15000L` | Phí giao hàng tiêu chuẩn khi đơn dưới ngưỡng miễn phí (`15.000 ₫` theo plan). |
| `freeShippingThresholdVnd` | `number` (integer) | `Long?` / `Long` | Có | `150000L` | Ngưỡng tạm tính được miễn phí giao hàng (`tạm tính >= 150.000 ₫` → phí giao `= 0`, `TC14`). |
| `minimumOrderVnd` | `number` (integer) | `Long?` / `Long` | Có | `0L` | Giá trị tạm tính tối thiểu để được phép đặt đơn (`>= 0`; seed demo đặt `30000`). |
| `estimatedPreparationMinutes` | `number` (integer) | `Int?` / `Int` | Có | `20` | Thời gian chuẩn bị đơn mặc định của cửa hàng (phút, `> 0`). |
| `updatedAt` | `number` (integer) | `Long?` / `Long` | Có | `0L` | Mốc cập nhật cấu hình cửa hàng gần nhất (Unix epoch milliseconds). |

---

## 3. Quan hệ giữa `Category` và `Foods`

- Quan hệ **1 – N** (`Category (1) ───< (N) Foods`):
  - `Foods/{foodId}.categoryId` tham chiếu tới `Category/{categoryId}.id` (đồng thời là khóa `{categoryId}`).
  - Cả hai phía đều dùng kiểu **`String`** đồng nhất (`"cat_001"`..`"cat_009"`), khắc phục triệt để lỗi lệch kiểu `Category.Id: Int` với `Foods.CategoryId: String` của schema cũ.
- Quy tắc hiển thị phía khách hàng (Task 3.2):
  - Chỉ hiển thị trên thực đơn khách các món có `isActive == true`.
  - Món có `isActive == true && isAvailable == false` vẫn hiển thị với trạng thái **Hết hàng**, không cho đặt khi checkout.
  - Món có `isActive == false` bị ẩn khỏi toàn bộ danh sách thực đơn khách (nhưng vẫn tra cứu được khi hiển thị lại thông tin hoặc quản trị trên Admin).

---

## 4. Bảng ánh xạ Schema cũ sang Schema mới

### 4.1. Ánh xạ `Category`

| Schema cũ (`Category[index]`) | Kiểu cũ | Schema mới (`Category/{cat_xxx}`) | Kiểu mới | Ghi chú chuyển đổi |
|---|---|---|---|---|
| Index mảng `0..5` | Array index | Firebase key `cat_001`..`cat_009` | Object key (`String`) | Bỏ cấu trúc mảng; bổ sung đủ 3 danh mục còn thiếu (`cat_007`, `cat_008`, `cat_009`). |
| `Id` | `Int` (`0..5`) | `id` | `String` (`"cat_001"`..`"cat_009"`) | Đồng bộ kiểu `String` với `Foods.categoryId` và trùng Firebase key. |
| `Name` | `String` (tiếng Anh) | `name` | `String` (tiếng Việt) | Đổi sang `lowerCamelCase` và Việt hóa tự nhiên. |
| `ImagePath` | `String` | `imagePath` | `String` | `cat1..cat3, cat5..cat8` giữ nguyên; cập nhật `cat_004 → cat_004_sushi.png` và `cat_009 → cat_009_pasta_asian_salad.png` ở Task 3.1.1 (10 file gốc vẫn được bảo toàn tạm trong `assets/` cho tới Task 3.2). |

### 4.2. Ánh xạ `Foods`

| Schema cũ (`Foods[index]`) | Kiểu cũ | Schema mới (`Foods/{food_xxx}`) | Kiểu mới | Ghi chú chuyển đổi |
|---|---|---|---|---|
| Index mảng `0..63` | Array index | Firebase key `food_001`..`food_064` | Object key (`String`) | `foodId = "food_" + String(oldId + 1).padStart(3, '0')`. |
| `Id` | `Int` (`0..63`) | `id` | `String` | Trùng Firebase key. |
| `CategoryId` | `String` (`"0"`..`"7"`) | `categoryId` | `String` (`"cat_001"`..`"cat_009"`) | Xóa 16 món mồ côi bằng cách ánh xạ `"6"` → `cat_007`/`cat_008` và `"7"` → `cat_009`. |
| `Title` | `String` (tiếng Anh) | `name` | `String` (tiếng Việt) | Việt hóa 100% cho 64 món. |
| `Description` | `String` (tiếng Anh) | `description` | `String` (tiếng Việt) | Biên soạn mô tả tiếng Việt riêng biệt cho từng món, bỏ khoảng trắng thừa đầu chuỗi. |
| `Price` | `Double` (USD `2.99..36.99`) | `priceVnd` | `Long` (VNĐ nguyên `25000..289000`) | Chuẩn hóa sang số nguyên VNĐ theo mặt bằng giá thực tế tại Việt Nam; bỏ hoàn toàn giá USD. |
| `ImagePath` | `String` | `imagePath` | `String` | Sửa `Id=0` sang `margherita.jpg` và thay 8 ảnh chưa khớp nội dung ở Task 3.1.1 (`food_008`, `food_022`, `food_024`, `food_031`, `food_034`, `food_043`, `food_046`, `food_064`); đạt ánh xạ 1-1 đủ 64 ảnh chính xác. |
| `Star` | `Double` (`4.2..5.0`) | `rating` | `Double` | Bảo toàn nguyên giá trị đánh giá hợp lệ từ DB cũ. |
| `TimeValue` | `Int` (`2..60`) | `preparationTimeMinutes` | `Int` | Bảo toàn nguyên số phút chế biến từ DB cũ. |
| `Calorie` | `Int` (`60..750`) | `calories` | `Int` | Bảo toàn nguyên thông số kcal từ DB cũ. |
| `BestFood` | `Boolean` | `isFeatured` | `Boolean` | Giữ 4 món nổi bật gốc và mở rộng thành 12 món phủ đều 9 danh mục. |
| *(chưa có)* | — | `isActive` | `Boolean` | Thêm mới (56 món đang bán + 5 món hết hàng có `true`, 3 món ẩn có `false`). |
| *(chưa có)* | — | `isAvailable` | `Boolean` | Thêm mới (56 món `true`, 5 món hết hàng `false`, 3 món ẩn `false`). |
| *(chưa có)* | — | `createdAt`, `updatedAt` | `Long` | Thêm mới (Unix epoch ms, có 8 món mới tháng 12/2026 phục vụ lọc "Món mới"). |
| `LocationId` / `LocationsId` | `Int` | *(Loại bỏ)* | — | Trường lọc cũ không dùng, từng gây warning `ClassMapper` do lệch tên `LocationId` vs `LocationsId`. |
| `PriceId`, `TimeId` | `Int` | *(Loại bỏ)* | — | Trường lọc hạng mục giá/giờ cũ không dùng trong kiến trúc Flow mới. |
| `numberInCart` (chỉ có ở `FoodModel.kt`) | `Int` | *(Loại bỏ khỏi Firebase & Domain Food)* | — | Số lượng trong giỏ thuộc về bảng `cart_items` của Room ở Task 4, không thuộc dữ liệu thực đơn. |

---

## 5. Bảng ánh xạ ID (`ID Mapping`)

### 5.1. Danh mục (`Category`)

| ID cũ (`Category.Id` / `Foods.CategoryId`) | Tên cũ | ID mới | Tên tiếng Việt mới | Ảnh asset | Nguồn dữ liệu |
|---|---|---|---|---|---|
| `0` / `"0"` | `Pizza` | `cat_001` | `Pizza` | `category/cat1.png` | Chuyển đổi trực tiếp |
| `1` / `"1"` | `Burger` | `cat_002` | `Burger` | `category/cat2.png` | Chuyển đổi trực tiếp |
| `2` / `"2"` | `Chicken` | `cat_003` | `Gà rán & Cánh gà` | `category/cat3.png` | Chuyển đổi trực tiếp |
| `3` / `"3"` | `Sushi` | `cat_004` | `Sushi & Sashimi` | `category/cat_004_sushi.png` *(thay `cat4.png` ở Task 3.1.1)* | Chuyển đổi trực tiếp |
| `4` / `"4"` | `Meat` | `cat_005` | `Bít tết & Thịt nướng` | `category/cat5.png` | Chuyển đổi trực tiếp |
| `5` / `"5"` | `Hotdog` | `cat_006` | `Hotdog` | `category/cat6.png` | Chuyển đổi trực tiếp |
| *(thiếu — món mồ côi `"6"` nhóm nước trái cây)* | *(missing)* | `cat_007` | `Nước ép & Sinh tố` | `category/cat7.png` | Bổ sung từ asset `cat7.png` + 5 món `"6"` (`Id 48, 49, 51, 52, 54`) |
| *(thiếu — món mồ côi `"6"` nhóm cà phê/trà)* | *(missing)* | `cat_008` | `Cà phê & Trà` | `category/cat8.png` | Bổ sung từ asset `cat8.png` + 3 món `"6"` (`Id 50, 53, 55`) |
| *(thiếu — món mồ côi `"7"`)* | *(missing)* | `cat_009` | `Mì Ý, Món Á & Salad` | `category/cat_009_pasta_asian_salad.png` *(thay `cat9.png` ở Task 3.1.1)* | Bổ sung từ 8 món `"7"` (`Id 56..63`) |

### 5.2. Quy tắc ánh xạ ID món ăn (`Foods`)

Toàn bộ 64 món giữ ánh xạ đơn điệu, tất định 1–1 theo công thức:

```text
newFoodId = "food_" + padStart(oldId + 1, 3, '0')
```

- `Id = 0` (`Margherita`) → `food_001`
- `Id = 1` (`Pepperoni Lovers`) → `food_002`
- ...
- `Id = 63` (`Shrimp Scampi`) → `food_064`

*(Bảng chi tiết toàn bộ 64 món kèm tên cũ/mới, danh mục, giá VNĐ, file ảnh và trạng thái xem tại `docs/task-03-1-firebase-seed-report.md` Mục 6.)*

---

## 6. Quy tắc chuẩn cho Ảnh, Giá tiền và Timestamp

1. **Đường dẫn ảnh (`imagePath`):**
   - Hỗ trợ hai scheme hợp lệ:
     - **Asset đóng gói trong APK:** `file:///android_asset/<subfolder>/<percent-encoded-filename>`, trong đó tên file sau khi `decodeURIComponent` phải khớp **chính xác từng ký tự hoa/thường** với file thực tế trong `app/src/main/assets/` (vì `AssetManager` trên Android phân biệt hoa/thường, ví dụ `Meat%20Feast%20pizza.jpg`, `margherita.jpg`, `Spicy%20Jalape%C3%B1o%20Burger.jpg`). Không cho phép `..` hoặc `\`.
     - **Ảnh từ xa:** URL `https://` hợp lệ (không chấp nhận `http://` không mã hóa cho dữ liệu thực đơn).
   - Coil 3 (`coil3.compose.AsyncImage`) tự động parse URI `file:///android_asset/...`, giải mã `%20` / `%C3%B1` và nạp trực tiếp qua `AssetUriFetcher` cũng như tải URL `https://` qua `coil-network-okhttp`.
2. **Giá tiền (`priceVnd`, `shippingFeeVnd`, `freeShippingThresholdVnd`, `minimumOrderVnd`):**
   - Lưu dưới dạng **số nguyên đồng (`Long` trong Kotlin, integer trong JSON)**, không có phần thập phân.
   - `priceVnd > 0`, làm tròn đến bội số `1.000` VNĐ trong bộ dữ liệu mẫu.
   - Phía UI Android định dạng hiển thị tập trung (ví dụ `89000L` → `"89.000 ₫"` theo locale `vi-VN`), tránh lỗi cắt phần thập phân như `totalPrice.toInt()` ở code cũ.
3. **Timestamp (`createdAt`, `updatedAt`):**
   - Lưu bằng **Unix epoch milliseconds (`Long`)** theo chuẩn UTC (`ServerValue.TIMESTAMP` tương thích trực tiếp khi Admin tạo/cập nhật món từ app ở các giai đoạn sau).
   - Bắt buộc `createdAt > 0` và `updatedAt >= createdAt`.
   - Khi quy đổi sang ngày/giờ nghiệp vụ của cửa hàng (kiểm tra giờ mở cửa, thống kê doanh thu theo ngày), luôn sử dụng múi giờ khai báo tại `StoreSettings.timezone` (`Asia/Ho_Chi_Minh`, UTC+7).

---

## 7. Quy tắc Firebase Key, Mở rộng danh mục và Xử lý `null` (Bổ sung Task 3.1.1)

1. **Ràng buộc Firebase Realtime Database Key (`Category` key, `Foods` key, `id`, `categoryId`):**
   - Phải là chuỗi UTF-8 không rỗng, kích thước `<= 768` bytes.
   - Không có khoảng trắng thừa ở đầu/cuối.
   - Tuyệt đối không chứa các ký tự bị Firebase RTDB cấm: `.`, `$`, `#`, `[`, `]`, `/` hoặc ký tự điều khiển ASCII (`0x00–0x1F`, `0x7F`).
   - `id` bên trong object bắt buộc trùng khớp 100% với Firebase key chứa nó.
2. **Tách quy tắc bộ seed demo khỏi giới hạn nghiệp vụ tương lai:**
   - Bộ seed demo chuẩn hiện tại áp dụng định dạng `^cat_[0-9]{3}$` (`cat_001..cat_009`, đúng `9` danh mục) và `^food_[0-9]{3}$` (`food_001..food_064`, đúng `64` món).
   - Quy tắc 9/64 là ràng buộc riêng của lớp kiểm tra bộ seed demo (`strictDemoCatalog: true`), **không** phải giới hạn cứng của kiến trúc nghiệp vụ. Tầng validation tổng quát (`strictDemoCatalog: false`) cho phép mở rộng thực đơn vượt quá 64 món ở các giai đoạn sau mà vẫn bắt buộc tuân thủ quy tắc Firebase key và kiểu dữ liệu.
3. **Quy ước chuẩn hóa trường tùy chọn (`nullable`) & giá trị biên (`0`, `false`):**
   - Firebase Realtime Database tự động **xóa/lược bỏ khóa** khi giá trị được ghi là `null`. Để nhất quán giữa payload ghi và dữ liệu read-back:
     - **Trường tùy chọn (`Foods.rating`, `Foods.calories`):** nếu không có dữ liệu thì bỏ khóa khỏi JSON lưu RTDB. Nếu dữ liệu đầu vào hợp lệ có chứa `null` ở các trường này, hàm chuẩn hóa thuần `normalizeSeedForRtdb` (không mutate object gốc) tự động lược bỏ khóa đó trước khi gửi `PATCH` và trước khi so sánh read-back.
     - **Trường bắt buộc** (`id`, `categoryId`, `name`, `description`, `priceVnd`, `imagePath`, `preparationTimeMinutes`, `isActive`, `isAvailable`, `isFeatured`, `createdAt`, `updatedAt`, toàn bộ 12 trường của `StoreSettings`): `null` hoặc `undefined` bị **từ chối ngay** ở bước validation.
     - **Giá trị hợp lệ `0` và `false`** (`rating: 0`, `calories: 0`, `minimumOrderVnd: 0`, `isAvailable: false`, `isActive: false`): được **bảo toàn nguyên vẹn** — tuyệt đối không chuyển `null` thành `0` vì hai trạng thái mang ý nghĩa nghiệp vụ khác nhau (chưa có đánh giá vs điểm 0).


---

## 8. Schema Tài khoản, Phân quyền và Sổ địa chỉ (Bổ sung Task 5 / 5.1)

### 8.1. `Roles/{uid}`
- Giá trị chuỗi `"CUSTOMER"` hoặc `"ADMIN"` (mặc định nếu chưa tồn tại node được hiểu là `"CUSTOMER"`).
- **Security Rules:** Chỉ chính chủ (`auth != null && auth.uid === $uid`) được đọc; `.write: false` chặn hoàn toàn client tự cấp hoặc sửa vai trò.

### 8.2. `Users/{uid}`
- Các trường: `uid` (khớp `$uid`), `fullName` (`1..100` ký tự), `email` (`1..254` ký tự), `phone` (`<= 20` ký tự, tùy chọn), `createdAt` (số, bất biến sau khi tạo), `updatedAt` (số).
- Tạo hồ sơ lần đầu dùng RTDB `runTransaction` (`createUserProfileIfAbsent`) để không ghi đè dữ liệu đã có khi lỗi đọc mạng hoặc tạo đồng thời.

### 8.3. `Addresses/{uid}` (Nguồn chân lý địa chỉ mặc định duy nhất — Task 5.2)
- `Addresses/{uid}/defaultAddressId`: chuỗi scalar **duy nhất** trên server trỏ tới đúng một `$addressId` đang tồn tại dưới `Addresses/{uid}`.
- `Addresses/{uid}/{addressId}` (`$addressId !== "defaultAddressId"`): `{ id, recipientName, phone, addressLine, note, createdAt, updatedAt }` — **không lưu cờ `isDefault` trùng lặp trên server** (`$other: false` từ chối ghi `isDefault` vào bản ghi con); trạng thái `UserAddress.isDefault` được suy ra trực tiếp khi đọc từ `id == defaultAddressId`.
- **Ràng buộc ở cấp danh sách `Addresses/$uid/.validate`:**
  - Khi danh sách còn ít nhất một địa chỉ, `defaultAddressId` bắt buộc tồn tại và trỏ tới một `$addressId` thực sự tồn tại (`newData.hasChild(newData.child('defaultAddressId').val())`).
  - Chặn xóa riêng địa chỉ đang là mặc định (tránh dangling pointer) và chặn xóa riêng `defaultAddressId` khi danh sách còn địa chỉ. Khi xóa địa chỉ cuối cùng, toàn bộ node `Addresses/{uid}` bị xóa nguyên tử (`null`).
- Mọi thao tác thêm, sửa, đổi mặc định và xóa địa chỉ từ Android đều chạy trong RTDB `runTransaction(..., fireLocalEvents = false)` nguyên tử trên `Addresses/{uid}`. Dữ liệu cũ (nếu còn sót `isDefault` từ trước Task 5.2) vẫn được đọc an toàn qua `normalizeSingleDefault()` và tự chuẩn hóa khi ghi.
