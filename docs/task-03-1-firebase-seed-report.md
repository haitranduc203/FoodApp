# Task 3.1 – Báo cáo Firebase Emulator Setup, Data Backup & Vietnamese Menu Seed

**Dự án:** `UILoveFoodApp` (`C:\BACKUP\IdeaProjects\UILoveFoodApp`)  
**Ngày hoàn thành:** 14/12/2026  
**Trạng thái sau Independent Code Review:** `REQUEST CHANGES` → đã khắc phục toàn bộ 6 phát hiện (`P1-01`, `P2-01`, `P2-02`, `P2-03`, `P3-01`, `P3-02`) tại **Task 3.1.1** (xem chi tiết tại [task-03-1-1-review-fixes-report.md](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/task-03-1-1-review-fixes-report.md)). Tài liệu bên dưới **bảo toàn nguyên vẹn lịch sử kết quả ban đầu của Task 3.1**, kèm các chú thích `[Hiệu chỉnh sau review – Task 3.1.1]` tại những mục liên quan.  
**Phạm vi:** Triển khai **Task 3.1** (Giai đoạn 1, Tuần 1–2 của `docs/foodapp-development-plan.md`): khảo sát và sao lưu toàn phần Firebase Realtime Database hiện tại ra ngoài Git repository; thiết lập Firebase Local Emulator Suite với project cô lập `demo-uilovefoodapp` và Security Rules mặc định từ chối; thiết kế hợp đồng schema dữ liệu mới (`Category`, `Foods`, `StoreSettings`); Việt hóa toàn bộ 9 danh mục và 64 món ăn với giá nguyên VNĐ và ánh xạ 1–1 đủ 9+64 file ảnh `assets/`; xây dựng công cụ validation + import an toàn + bộ kiểm thử nghiệm thu `SEED-01..SEED-18` trên Emulator; kiểm tra hồi quy build/test/lint Android. Không sửa mã nguồn Android hay dữ liệu Firebase production.

---

## 1. Executive Summary

- **Mục tiêu:** Chuẩn bị trọn vẹn nền tảng dữ liệu thực đơn tiếng Việt/VNĐ, cấu hình cửa hàng `StoreSettings`, môi trường Firebase Local Emulator Suite kèm Security Rules và bộ công cụ kiểm chứng tự động để bàn giao hợp đồng dữ liệu sạch cho Task 3.2 (refactor DTO/Mapper/Model/Repository trên Android).
- **Kết quả đạt được:**
  - **Khảo sát & Backup Firebase cũ:** **PASS** — Đã xuất bản sao lưu toàn bộ Realtime Database hiện tại (`Category` + `Foods`) ra thư mục ngoài repo tại `C:\BACKUP\FoodAppFirebaseBackups\foodapp-rtdb-backup-20261214-091357.json` (`27,860` bytes, SHA-256 đã kiểm chứng) và xác nhận sau khi kết thúc Task 3.1 dữ liệu production vẫn giữ nguyên 100% cùng mã băm SHA-256.
  - **Thiết lập Firebase Emulator & Security Rules:** **PASS** — Cấu hình `firebase.json` (`127.0.0.1:9000/4000/4400`), `database.rules.json` (default-deny ở root, mở đọc công khai đúng `Category`, `Foods`, `StoreSettings`, `PublicStats/BestSelling`, khóa ghi bằng quyền `ADMIN` trên `Roles/{uid}`) và tài liệu vận hành `docs/firebase-emulator-setup.md`.
  - **Schema mới & Thực đơn tiếng Việt (`docs/seed/firebase-seed.json`):** **PASS** — Chuẩn hóa `lowerCamelCase`, khóa chuỗi ổn định (`cat_001..cat_009`, `food_001..food_064`), đủ **9 danh mục** và **64 món ăn** tiếng Việt, giá số nguyên VNĐ (`25.000 ₫` – `289.000 ₫`), giải quyết triệt để **16 món mồ côi** và **1 ảnh bị dùng trùng / 1 ảnh bỏ sót (`margherita.jpg`)** của database cũ, đạt ánh xạ **1–1 đủ 73/73 ảnh asset (`9` category + `64` food)**.
  - **Công cụ Validator, Import & Nghiệm thu (`SEED-01..SEED-18`):** **PASS (18/18)** — `validate-seed.mjs` (`0 errors, 0 warnings`, vượt qua `9/9` bài tự kiểm thử âm tính `--self-test`), `import-seed-emulator.mjs` (chặn 100% URL production/non-loopback trước khi gọi mạng, import idempotent 2 lần liên tiếp và đọc lại deep-equal 100%), `verify-emulator-acceptance.mjs` đạt `18/18 PASS`.
  - **Regression Android:** **PASS** — `assembleDebug`, `assembleRelease`, `testDebugUnitTest --rerun` (`26/26 PASS`), `lintDebug` (`0 errors, 35 warnings` — không phát sinh lỗi hay cảnh báo mới).
- **Trạng thái từng phần:**

| Phần công việc | Trạng thái |
|---|---|
| Part A – Khảo sát schema cũ & Backup RTDB | **PASS** |
| Part B – Thiết lập Firebase Local Emulator Suite & Security Rules | **PASS** |
| Part C – Thiết kế schema mới (`Category`, `Foods`, `StoreSettings`) & Tài liệu hợp đồng | **PASS** |
| Part D – Việt hóa 9 danh mục + 64 món, chuẩn hóa giá VNĐ & liên kết 73/73 assets | **PASS** |
| Part E – Công cụ `validate-seed.mjs` & `import-seed-emulator.mjs` | **PASS** |
| Part F – Kiểm thử nghiệm thu `SEED-01..SEED-18` & Android Regression | **PASS** |

- **Các vấn đề còn tồn đọng (đúng ranh giới phạm vi để chuyển sang Task 3.2+):**
  - Ứng dụng Android hiện vẫn đang giữ model/schema cũ (`CategoryModel` `Id: Int`, `FoodModel` `Price: Double`, URL Firebase `asia-southeast1`) theo đúng yêu cầu Mục 12. Do đó **`TC28` mới hoàn thành phần dữ liệu mẫu và kiểm chứng trên Firebase Emulator**; phần hiển thị thực đơn tiếng Việt, giá VNĐ và tải ảnh trên 2 thiết bị Android sẽ được hoàn tất sau khi nối app với schema mới ở Task 3.2.

---

## 2. Công cụ đã sử dụng

### 2.1. Bảng phiên bản công cụ và môi trường

| Công cụ | Phiên bản thực tế | Ghi chú xác minh |
|---|---|---|
| Android CLI (`android`) | `1.1.17123800` (launcher `1.0.16625370`) | SDK tại `C:\Users\hai.tran3\AppData\Local\Android\Sdk` |
| CodeGraph CLI (`codegraph`) | `1.6.7` (`@colbymchenry/codegraph`) | `53` files, `1,005` nodes, `1,410` edges |
| Node.js / npm | `v24.22.2` / `11.19.1` | Dùng `fetch` nội bộ của Node 24, không thêm `node_modules` vào repo |
| Firebase CLI (`firebase-tools`) | `15.39.0` | Cài tại user-local Node prefix (`AppData\Local\Programs\nodejs\...`) |
| Firebase Database Emulator | `v4.11.2` (`ui-v1.15.0`) | Tự tải cache vào `%USERPROFILE%\.cache\firebase\emulators\` |
| Java / JDK (`JAVA_HOME`) | JetBrains OpenJDK `25.0.3` | Chạy cả Gradle `9.6.0` và Firebase Database Emulator |
| AGP / Gradle / Kotlin | `9.4.1` / `9.6.0` / `2.2.10` | Giữ nguyên cấu hình đã duyệt từ Task 1–2.1 |

### 2.2. Android CLI đã chạy

- `android --version` & `android info` → xác nhận CLI `1.1.17123800` và đường dẫn Android SDK.
- `android sdk list` & `android emulator list` → xác nhận `platforms/android-37.0`, `build-tools/36.0.0`, `platform-tools 37.0.1` và 2 AVD (`Pixel_7a`, `Pixel_8_Pro`) — phân biệt rõ Android Emulator (chạy hệ điều hành Android) với Firebase Local Emulator Suite (giả lập backend RTDB trên cổng `9000`).
- `android skills find firebase` & `android skills list` → xác nhận không có Android Skill riêng cho Firebase.
- `android docs search "emulator networking 10.0.2.2 adb reverse"` & `android docs fetch`:
  - `kb://android/studio/run/emulator-networking-address` (xác nhận alias `10.0.2.2` trỏ về `127.0.0.1` của máy host).
  - `kb://android/develop/ui/views/layout/webapps/access-local-server` (xác nhận quy trình `adb reverse tcp:PORT tcp:PORT` cho thiết bị thật qua USB).

### 2.3. Android Skills đã đọc và áp dụng

| Tên Skill | Đường dẫn | Hướng dẫn đã áp dụng |
|---|---|---|
| `android-cli` | `C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md` | Quy trình kiểm tra SDK, AVD và tra cứu tài liệu chính thức qua `android docs search`/`fetch` để biên soạn phần kết nối Android trong `docs/firebase-emulator-setup.md`. |
| `testing-setup` | `C:\Users\hai.tran3\.gemini\config\skills\testing-setup\SKILL.md` | Duy trì bộ kiểm thử hồi quy phân tầng hiện có (`26` JVM unit tests + `lintDebug`) để bảo đảm các thay đổi cấu hình/script mới không gây regression cho module `:app`. |

> **Công cụ / Skill không khả dụng:** (1) MCP tool `codegraph_explore` không có trong danh sách tool của phiên này → sử dụng CLI `codegraph explore` theo đúng hướng dẫn fallback trong `AGENTS.md`; (2) Không có Android Skill chuyên biệt tên `firebase` trong kho skill (`android skills find firebase` trả về `No skills found matching 'firebase'`) → kết hợp tài liệu chính thức của Firebase Emulator Suite / Firebase RTDB REST API và Android Knowledge Base; (3) `firebase login:list` báo `No authorized accounts` — hoàn toàn phù hợp vì Emulator chạy offline với project `demo-uilovefoodapp`, còn khảo sát/backup DB hiện tại sử dụng HTTP `GET` chỉ-đọc hợp lệ mà không cần đăng nhập hay đụng tới quyền quản trị production.

### 2.4. CodeGraph đã chạy (trước khi phân tích source)

Đã truyền đường dẫn tuyệt đối `"C:\BACKUP\IdeaProjects\UILoveFoodApp"` theo đúng `AGENTS.md`:
- `codegraph status "C:\BACKUP\IdeaProjects\UILoveFoodApp"` → `[OK] Index is up to date`.
- `codegraph explore -p "C:\BACKUP\IdeaProjects\UILoveFoodApp" --max-files 12` cho 3 nhóm:
  1. `"FirebaseModule FoodRepository FoodRepositoryImpl FoodModel CategoryModel"` (`FoodModel` có 48 callers, `CategoryModel` có 14 callers).
  2. `"HomeViewModel ItemListViewModel FoodDetailViewModel FoodSelectionViewModel ManagmentCart TinyDB"`.
  3. `"FoodItemCardGrid CategorySection ItemsCard FoodDetailScreen HeaderSection FooterSection RecommendedList"`.

---

## 3. Kết quả khảo sát Firebase cũ

Truy vấn chỉ-đọc `GET /.json?shallow=true` trên `https://foodapp-6ac14-default-rtdb.asia-southeast1.firebasedatabase.app` trả về `HTTP 200` với đúng 2 node gốc: `{"Category":true,"Foods":true}`.

### 3.1. Cấu trúc, số lượng và kiểu dữ liệu thực tế

- **`Category`:** Lưu dạng **JSON Array** dài `6` phần tử (`index 0..5`), mỗi phần tử gồm 3 field PascalCase:
  - `Id`: `number` (`0..5`)
  - `Name`: `string` tiếng Anh (`"Pizza"`, `"Burger"`, `"Chicken"`, `"Sushi"`, `"Meat"`, `"Hotdog"`)
  - `ImagePath`: `string` (`"file:///android_asset/category/cat1.png"` .. `"cat6.png"`)
- **`Foods`:** Lưu dạng **JSON Array** dài `64` phần tử (`index 0..63`), chia đều 8 món cho mỗi `CategoryId` từ `"0"` đến `"7"`, gồm 13 field PascalCase:
  - `Id`: `number` (`0..63`), `CategoryId`: `string` (`"0".."7"`), `Title`: `string`, `Description`: `string`
  - `Price`: `number` (USD `2.99` .. `36.99`), `ImagePath`: `string` (`file:///android_asset/food/...`)
  - `BestFood`: `boolean` (chỉ có `4` món `true`: `Id = 0, 1, 8, 9`)
  - `Star`: `number` (`4.2` .. `5.0`), `TimeValue`: `number` (`2` .. `60`), `Calorie`: `number` (`60` .. `750`)
  - `LocationId`: `number` (`0..1`), `PriceId`: `number` (`0..2`), `TimeId`: `number` (`0..2`)

### 3.2. Các vấn đề chất lượng dữ liệu phát hiện được

1. **Thiếu 3 danh mục và tồn tại 16 món ăn mồ côi (25% thực đơn):** `Category` chỉ có `Id 0..5`, trong khi `Foods` có 8 món đồ uống mang `CategoryId = "6"` (`Id 48..55`) và 8 món Âu/Á/Salad mang `CategoryId = "7"` (`Id 56..63`), đồng thời 3 ảnh `cat7.png`, `cat8.png`, `cat9.png` trong APK bị bỏ trống. Người dùng không có cách nào mở 16 món này từ danh mục Trang chủ.
2. **Dùng trùng ảnh và bỏ sót asset `margherita.jpg`:** Món `Id = 0` (`"Margherita"`, `CategoryId = "0"`) trỏ nhầm vào `file:///android_asset/food/Margherita%20Flatbread.jpg` (trùng hoàn toàn với món `Id = 61` `"Margherita Flatbread"`), khiến file `app/src/main/assets/food/margherita.jpg` bị bỏ không (`63/64` ảnh món được dùng).
3. **Lệch kiểu dữ liệu khóa liên kết:** `Category.Id` là `Int` (`0`), nhưng `Foods.CategoryId` lại là `String` (`"0"`).
4. **Lệch tên field giữa Firebase và Kotlin gây warning runtime:** Firebase lưu `LocationId` (số ít) nhưng `FoodModel.kt` khai báo `LocationsId` (số nhiều), gây cảnh báo `W/ClassMapper: No setter/field for LocationId found` trên Logcat. Các trường `LocationId`, `PriceId`, `TimeId` hoàn toàn không được sử dụng trong UI/nghiệp vụ.
5. **Lưu trữ dạng mảng tuần tự (`0..N`):** Dễ gãy chỉ mục khi xóa hoặc ẩn món trên Firebase RTDB.
6. **Giá USD kiểu số thực & giá ngoại lai:** Món `Id = 31` (`Reuben Style Hot Dog`) có `Price = 25` (\$25, gấp ~3.5 lần các món hotdog khác \$5.99–\$7.99); `FooterSection.kt` ép `totalPrice.toInt()` làm mất phần lẻ thập phân.
7. **Khoảng trắng thừa đầu mô tả:** Ba món `Id = 40, 43, 44` có dấu cách thừa ở đầu chuỗi `Description`.
8. **Thiếu hoàn toàn dữ liệu vận hành:** Chưa có `StoreSettings`, chưa phân biệt `isActive` (ẩn/hiện) với `isAvailable` (còn/hết hàng), chưa có `createdAt`/`updatedAt`, và `FoodModel.kt` vẫn trộn biến trạng thái giỏ hàng `numberInCart` vào model thực đơn.

---

## 4. Kết quả backup

| Hạng mục | Giá trị xác minh |
|---|---|
| **Trạng thái** | **PASS** |
| **Thời điểm backup** | `2026-12-14T09:13:57+07:00` (`2026-12-14T02:13:57.180Z`) |
| **Phạm vi dữ liệu** | **Toàn bộ database** (`GET /.json` — khớp 100% với `GET /.json?shallow=true` gồm 2 node gốc `Category`: `6` bản ghi và `Foods`: `64` bản ghi; không có dữ liệu người dùng cá nhân hay node nhạy cảm) |
| **Vị trí lưu (ngoài Git repo)** | `C:\BACKUP\FoodAppFirebaseBackups\foodapp-rtdb-backup-20261214-091357.json` (tạo mới với cờ độc quyền `wx`, không ghi đè file cũ) |
| **Kích thước file** | `27,860` bytes |
| **SHA-256 checksum** | `9fdb17a6829332d2bf9f345e12796a40daeb1076712299c2ee4e4b8c44864804` |
| **Kiểm tra JSON & bảo toàn sau Task 3.1** | `JSON.parse` thành công (`Category.length = 6`, `Foods.length = 64`). Sau khi hoàn tất mọi thao tác Emulator, kiểm tra lại chỉ-đọc trên production cho cùng mã SHA-256 (`MATCHES_BACKUP=true`). |

---

## 5. Schema mới

Chi tiết đầy đủ được đặc tả tại hợp đồng dữ liệu [firebase-data-schema.md](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/firebase-data-schema.md).

### 5.1. Cấu trúc 3 node chính trong `docs/seed/firebase-seed.json`

- `Category/{cat_001..cat_009}`: `{ id, name, imagePath }`.
- `Foods/{food_001..food_064}`: `{ id, categoryId, name, description, priceVnd, imagePath, rating, preparationTimeMinutes, calories, isActive, isAvailable, isFeatured, createdAt, updatedAt }`.
- `StoreSettings`: `{ storeName, address, phone, isAcceptingOrders, openingTime, closingTime, timezone, shippingFeeVnd, freeShippingThresholdVnd, minimumOrderVnd, estimatedPreparationMinutes, updatedAt }`.

### 5.2. Bảng mapping field cũ sang mới

| Node | Field cũ | Kiểu cũ | Field mới | Kiểu JSON / Kotlin mới | Quyết định chuyển đổi |
|---|---|---|---|---|---|
| `Category` | Array key `0..5` + `Id` | `Int` | Object key + `id` | `string` / `String` (`cat_001..cat_009`) | Chuyển sang map key ổn định, bổ sung đủ 9 danh mục. |
| `Category` | `Name` | `String` | `name` | `string` / `String` | Đổi `lowerCamelCase`, Việt hóa. |
| `Category` | `ImagePath` | `String` | `imagePath` | `string` / `String` | Giữ `file:///android_asset/category/cat1.png..cat9.png`. |
| `Foods` | Array key `0..63` + `Id` | `Int` | Object key + `id` | `string` / `String` (`food_001..food_064`) | Công thức tất định `food_${pad(oldId + 1, 3)}`. |
| `Foods` | `CategoryId` | `String` (`"0".."7"`) | `categoryId` | `string` / `String` (`cat_001..cat_009`) | Xóa toàn bộ 16 món mồ côi. |
| `Foods` | `Title` | `String` | `name` | `string` / `String` | Việt hóa tự nhiên 64/64 món. |
| `Foods` | `Description` | `String` | `description` | `string` / `String` | Mô tả tiếng Việt riêng biệt cho từng món, đã trim sạch. |
| `Foods` | `Price` | `Double` (USD) | `priceVnd` | `number` (int) / `Long` | Giá nguyên VNĐ (`25000..289000`), bỏ hoàn toàn USD. |
| `Foods` | `ImagePath` | `String` | `imagePath` | `string` / `String` | Sửa `food_001` sang `margherita.jpg`; ánh xạ 1–1 đủ 64 ảnh. |
| `Foods` | `Star` | `Double` | `rating` | `number` / `Double` | Bảo toàn điểm đánh giá gốc (`4.2..5.0`). |
| `Foods` | `TimeValue` | `Int` | `preparationTimeMinutes` | `number` (int) / `Int` | Bảo toàn số phút chế biến gốc (`2..60`). |
| `Foods` | `Calorie` | `Int` | `calories` | `number` (int) / `Int` | Bảo toàn thông số kcal gốc (`60..750`). |
| `Foods` | `BestFood` | `Boolean` | `isFeatured` | `boolean` / `Boolean` | Giữ 4 món gốc và mở rộng thành 12 món phủ đủ 9 danh mục. |
| `Foods` | *(chưa có)* | — | `isActive`, `isAvailable` | `boolean` / `Boolean` | Tách rõ hiển thị thực đơn (`isActive`) và tình trạng còn bán (`isAvailable`). |
| `Foods` | *(chưa có)* | — | `createdAt`, `updatedAt` | `number` (int) / `Long` | Epoch ms hợp lệ (`updatedAt >= createdAt > 0`). |
| `Foods` | `LocationId`/`LocationsId`, `PriceId`, `TimeId`, `numberInCart` | `Int` | *(Loại bỏ)* | — | Dọn bỏ trường dư thừa và tách trạng thái giỏ hàng khỏi thực đơn. |

### 5.3. Bảng mapping ID danh mục & quy tắc ID món ăn

- **Danh mục:** `0 → cat_001` (Pizza), `1 → cat_002` (Burger), `2 → cat_003` (Gà rán & Cánh gà), `3 → cat_004` (Sushi & Sashimi), `4 → cat_005` (Bít tết & Thịt nướng), `5 → cat_006` (Hotdog); nhóm mồ côi `"6"` (8 đồ uống) tách theo đúng biểu tượng asset thành `cat_007` (`cat7.png` – Nước ép & Sinh tố: `Id 48, 49, 51, 52, 54`) và `cat_008` (`cat8.png` – Cà phê & Trà: `Id 50, 53, 55`); nhóm mồ côi `"7"` (`Id 56..63`) gán vào `cat_009` (`cat9.png` – Mì Ý, Món Á & Salad).
- **Món ăn:** Ánh xạ 1–1 bảo toàn thứ tự gốc: `Id = k` (`0..63`) → `food_${String(k + 1).padStart(3, '0')}` (`food_001..food_064`).

### 5.4. Quyết định kỹ thuật và giả định nghiệp vụ

1. **Kiểu giá `Long` (số nguyên VNĐ):** Tránh hoàn toàn sai số dấu phẩy động khi cộng tạm tính và tính phí giao hàng. Thiết kế sẵn các tổ hợp chạm **đúng ngưỡng miễn phí giao `150.000 ₫`** (`TC14`), ví dụ: `2 × Mì Ý Carbonara (75.000 ₫) = 150.000 ₫`, `3 × Gà viên bơ tỏi Parmesan (50.000 ₫) = 150.000 ₫`, hoặc `1 × Gà rán sốt cay ngọt Hàn Quốc (85.000 ₫) + 1 × Salad Quinoa (65.000 ₫) = 150.000 ₫`; dưới ngưỡng như `1 × Burger bò cổ điển (55.000 ₫) + 1 × Nước cam tươi (35.000 ₫) = 90.000 ₫`; trên ngưỡng như `1 × Pizza đại tiệc thịt nướng (159.000 ₫)`.
2. **Giả định `StoreSettings` demo:** Chốt đúng `shippingFeeVnd = 15000`, `freeShippingThresholdVnd = 150000`, `timezone = "Asia/Ho_Chi_Minh"` theo plan; các trường thông tin hiển thị sử dụng dữ liệu giả lập hợp lý (`storeName = "Love Food Kitchen"`, địa chỉ minh họa tại Quận 1 TP.HCM, SĐT giả lập `0901234567`, giờ mở cửa `08:00`–`22:00`, `minimumOrderVnd = 30000`, `estimatedPreparationMinutes = 20`, `isAcceptingOrders = true`).
3. **Xử lý món `Espresso Martini` (`Id = 55 → food_056`):** Giữ nguyên ảnh `Espresso Martini.jpg` nhưng biên tập thành **Mocktail cà phê Espresso Martini (không cồn)** để phù hợp quy định bán đồ ăn/thức uống trực tuyến phổ thông tại Việt Nam.

---

## 6. Thống kê thực đơn

### 6.1. Thống kê theo 9 danh mục

| Danh mục | Tổng món | Đang bán | Hết hàng | Bị ẩn | Nổi bật | Giá thấp nhất | Giá cao nhất |
|---|---:|---:|---:|---:|---:|---:|---:|
| `cat_001` – Pizza | 8 | 7 | 1 | 0 | 2 | 89.000 ₫ | 159.000 ₫ |
| `cat_002` – Burger | 8 | 7 | 1 | 0 | 2 | 55.000 ₫ | 85.000 ₫ |
| `cat_003` – Gà rán & Cánh gà | 8 | 8 | 0 | 0 | 2 | 50.000 ₫ | 85.000 ₫ |
| `cat_004` – Sushi & Sashimi | 8 | 8 | 0 | 0 | 1 | 55.000 ₫ | 189.000 ₫ |
| `cat_005` – Bít tết & Thịt nướng | 8 | 6 | 1 | 1 | 1 | 119.000 ₫ | 289.000 ₫ |
| `cat_006` – Hotdog | 8 | 6 | 1 | 1 | 1 | 39.000 ₫ | 69.000 ₫ |
| `cat_007` – Nước ép & Sinh tố | 5 | 5 | 0 | 0 | 1 | 25.000 ₫ | 45.000 ₫ |
| `cat_008` – Cà phê & Trà | 3 | 2 | 1 | 0 | 1 | 42.000 ₫ | 55.000 ₫ |
| `cat_009` – Mì Ý, Món Á & Salad | 8 | 7 | 0 | 1 | 1 | 65.000 ₫ | 139.000 ₫ |
| **Tổng cộng (9 danh mục)** | **64** | **56** | **5** | **3** | **12** | **25.000 ₫** | **289.000 ₫** |

> **Phân biệt dữ liệu chuyển đổi và dữ liệu demo bổ sung:**
> - **64/64 món ăn** đều được chuyển đổi 1–1 từ 64 bản ghi gốc của Firebase cũ (bảo toàn 100% chỉ số `Star → rating`, `TimeValue → preparationTimeMinutes`, `Calorie → calories`; không cần bịa thêm món thứ 65). Trong đó: `food_001` được sửa lại liên kết ảnh về đúng `margherita.jpg`, `food_032` được điều chỉnh lại giá từ mức ngoại lai \$25 về `69.000 ₫`, và 16 món mồ côi `food_049..food_064` được gán vào 3 danh mục mới `cat_007..cat_009`.
> - **Dữ liệu demo được bổ sung mới:** (1) 3 bản ghi danh mục `cat_007`, `cat_008`, `cat_009` từ 3 ảnh `cat7.png..cat9.png` có sẵn; (2) toàn bộ node `StoreSettings`; (3) các cờ trạng thái demo (`5` món hết hàng, `3` món bị ẩn, mở rộng từ `4` lên `12` món nổi bật) và mốc thời gian `createdAt`/`updatedAt` (trong đó có `8` món mới tháng 12/2026).

### 6.2. Danh sách đầy đủ 64 món ăn

| ID | Tên món | Danh mục | Giá VNĐ | Tên ảnh | Trạng thái |
|---|---|---|---:|---|---|
| `food_001` | Pizza phô mai Margherita | cat_001 (Pizza) | 89.000 ₫ | `margherita.jpg` | Đang bán, Nổi bật — Chuyển đổi từ `Id=0` *(sửa ảnh `margherita.jpg`)* |
| `food_002` | Pizza xúc xích Pepperoni | cat_001 (Pizza) | 119.000 ₫ | `Pepperoni Lovers.jpg` | Đang bán, Nổi bật — Chuyển đổi từ `Id=1` |
| `food_003` | Pizza rau củ thập cẩm | cat_001 (Pizza) | 99.000 ₫ | `Veggie Supreme.jpg` | Đang bán — Chuyển đổi từ `Id=2` |
| `food_004` | Pizza gà nướng sốt BBQ | cat_001 (Pizza) | 129.000 ₫ | `BBQ Chicken Delight.jpg` | Đang bán — Chuyển đổi từ `Id=3` |
| `food_005` | Pizza Hawaii dăm bông dứa | cat_001 (Pizza) | 109.000 ₫ | `Hawaiian Paradise.jpg` | Đang bán — Chuyển đổi từ `Id=4` |
| `food_006` | Pizza đại tiệc thịt nướng | cat_001 (Pizza) | 159.000 ₫ | `Meat Feast pizza.jpg` | Đang bán, Món mới — Chuyển đổi từ `Id=5` |
| `food_007` | Pizza Địa Trung Hải phô mai Feta | cat_001 (Pizza) | 125.000 ₫ | `Mediterranean Joy.jpg` | Hết hàng — Chuyển đổi từ `Id=6` |
| `food_008` | Pizza bốn loại phô mai | cat_001 (Pizza) | 139.000 ₫ | `Four Cheese Delight.jpg` | Đang bán — Chuyển đổi từ `Id=7` |
| `food_009` | Burger bò phô mai cổ điển | cat_002 (Burger) | 55.000 ₫ | `Classic Beef Burger.jpg` | Đang bán, Nổi bật — Chuyển đổi từ `Id=8` |
| `food_010` | Burger bò cay ớt Jalapeño | cat_002 (Burger) | 65.000 ₫ | `Spicy Jalapeño Burger.jpg` | Đang bán, Nổi bật — Chuyển đổi từ `Id=9` |
| `food_011` | Burger bò nấm sốt phô mai Thụy Sĩ | cat_002 (Burger) | 69.000 ₫ | `Mushroom Swiss Delight.jpg` | Đang bán — Chuyển đổi từ `Id=10` |
| `food_012` | Burger ức gà nướng bơ tươi | cat_002 (Burger) | 65.000 ₫ | `Chicken Avocado Bliss.jpg` | Đang bán — Chuyển đổi từ `Id=11` |
| `food_013` | Burger bò thịt xông khói phô mai | cat_002 (Burger) | 79.000 ₫ | `Bacon and Cheese Heaven.jpg` | Đang bán — Chuyển đổi từ `Id=12` |
| `food_014` | Burger rau củ nướng sốt Tzatziki | cat_002 (Burger) | 59.000 ₫ | `Veggie Extravaganza.jpg` | Hết hàng — Chuyển đổi từ `Id=13` |
| `food_015` | Burger gà sốt Teriyaki dứa nướng | cat_002 (Burger) | 69.000 ₫ | `Teriyaki Pineapple Pleasure.jpg` | Đang bán — Chuyển đổi từ `Id=14` |
| `food_016` | Burger bò sốt BBQ Ranch hành giòn | cat_002 (Burger) | 85.000 ₫ | `BBQ Ranch Delight.jpg` | Đang bán, Món mới — Chuyển đổi từ `Id=15` |
| `food_017` | Gà rán giòn truyền thống | cat_003 (Gà rán & Cánh gà) | 59.000 ₫ | `Original Crispy Chicken.jpg` | Đang bán, Nổi bật — Chuyển đổi từ `Id=16` |
| `food_018` | Cánh gà sốt cay Buffalo | cat_003 (Gà rán & Cánh gà) | 65.000 ₫ | `Spicy Buffalo Wings.jpg` | Đang bán — Chuyển đổi từ `Id=17` |
| `food_019` | Gà phi lê giòn sốt mật ong mù tạt | cat_003 (Gà rán & Cánh gà) | 69.000 ₫ | `Honey Mustard Glazed Tenders.jpg` | Đang bán — Chuyển đổi từ `Id=18` |
| `food_020` | Gà rán sốt chanh tiêu đen | cat_003 (Gà rán & Cánh gà) | 62.000 ₫ | `Lemon Pepper Chicken.jpg` | Đang bán — Chuyển đổi từ `Id=19` |
| `food_021` | Gà rán sốt cay ngọt Hàn Quốc | cat_003 (Gà rán & Cánh gà) | 85.000 ₫ | `Korean Fried Chicken.jpg` | Đang bán, Nổi bật, Món mới — Chuyển đổi từ `Id=20` |
| `food_022` | Gà giòn kẹp bánh quy bơ kiểu Mỹ | cat_003 (Gà rán & Cánh gà) | 55.000 ₫ | `Southern-Style Chicken Biscuit.jpg` | Đang bán — Chuyển đổi từ `Id=21` |
| `food_023` | Cánh gà nướng sốt Teriyaki | cat_003 (Gà rán & Cánh gà) | 65.000 ₫ | `Teriyaki Chicken Wings.jpg` | Đang bán — Chuyển đổi từ `Id=22` |
| `food_024` | Gà viên giòn phủ bơ tỏi Parmesan | cat_003 (Gà rán & Cánh gà) | 50.000 ₫ | `Garlic Parmesan Chicken.jpg` | Đang bán — Chuyển đổi từ `Id=23` |
| `food_025` | Hotdog xúc xích bò cổ điển | cat_006 (Hotdog) | 39.000 ₫ | `Classic Beef Hot Dog.jpg` | Đang bán — Chuyển đổi từ `Id=24` |
| `food_026` | Hotdog bò sốt thịt cay phô mai | cat_006 (Hotdog) | 49.000 ₫ | `Chili Cheese Dog.jpg` | Đang bán, Nổi bật — Chuyển đổi từ `Id=25` |
| `food_027` | Hotdog chay bắp cải muối chua | cat_006 (Hotdog) | 45.000 ₫ | `Veggie Dog with Sauerkraut.jpg` | Bị ẩn — Chuyển đổi từ `Id=26` |
| `food_028` | Hotdog bò kiểu Chicago | cat_006 (Hotdog) | 52.000 ₫ | `Chicago Style Hot Dog.jpg` | Hết hàng — Chuyển đổi từ `Id=27` |
| `food_029` | Hotdog vỏ bánh Pretzel mềm | cat_006 (Hotdog) | 49.000 ₫ | `Pretzel Bun Dog.jpg` | Đang bán — Chuyển đổi từ `Id=28` |
| `food_030` | Hotdog nướng sốt BBQ dứa Hawaii | cat_006 (Hotdog) | 55.000 ₫ | `Hawaiian BBQ Dog.jpg` | Đang bán — Chuyển đổi từ `Id=29` |
| `food_031` | Hotdog bò kim chi cay Hàn Quốc | cat_006 (Hotdog) | 55.000 ₫ | `Kimchi Hot Dog.jpg` | Đang bán, Món mới — Chuyển đổi từ `Id=30` |
| `food_032` | Hotdog bò muối phô mai kiểu Reuben | cat_006 (Hotdog) | 69.000 ₫ | `Reuben Style Hot Dog.jpg` | Đang bán — Chuyển đổi từ `Id=31` |
| `food_033` | Cơm cuộn California thanh cua bơ | cat_004 (Sushi & Sashimi) | 69.000 ₫ | `California Roll.jpg` | Đang bán — Chuyển đổi từ `Id=32` |
| `food_034` | Cơm cuộn cá ngừ sốt cay | cat_004 (Sushi & Sashimi) | 79.000 ₫ | `Spicy Tuna Roll.jpg` | Đang bán — Chuyển đổi từ `Id=33` |
| `food_035` | Sushi cá hồi tươi Nigiri | cat_004 (Sushi & Sashimi) | 65.000 ₫ | `Salmon Nigiri.jpg` | Đang bán — Chuyển đổi từ `Id=34` |
| `food_036` | Cơm cuộn lươn nướng phủ bơ Dragon Roll | cat_004 (Sushi & Sashimi) | 119.000 ₫ | `Dragon Roll.jpg` | Đang bán, Nổi bật — Chuyển đổi từ `Id=35` |
| `food_037` | Cơm cuộn ngũ sắc Rainbow Roll | cat_004 (Sushi & Sashimi) | 99.000 ₫ | `Rainbow Roll.jpg` | Đang bán — Chuyển đổi từ `Id=36` |
| `food_038` | Cơm cuộn tôm chiên giòn Tempura | cat_004 (Sushi & Sashimi) | 89.000 ₫ | `Tempura Shrimp Roll.jpg` | Đang bán — Chuyển đổi từ `Id=37` |
| `food_039` | Cơm cuộn rau củ thanh mát | cat_004 (Sushi & Sashimi) | 55.000 ₫ | `Veggie Roll.jpg` | Đang bán — Chuyển đổi từ `Id=38` |
| `food_040` | Khay Sashimi hải sản tươi tổng hợp | cat_004 (Sushi & Sashimi) | 189.000 ₫ | `Sashimi Platter.jpg` | Đang bán, Món mới — Chuyển đổi từ `Id=39` |
| `food_041` | Bít tết bò Ribeye nướng thảo mộc | cat_005 (Bít tết & Thịt nướng) | 249.000 ₫ | `Grilled Ribeye Steak.jpg` | Đang bán, Nổi bật — Chuyển đổi từ `Id=40` |
| `food_042` | Sườn cừu nướng cay kiểu Maroc | cat_005 (Bít tết & Thịt nướng) | 229.000 ₫ | `Spicy Moroccan Lamb Chops.jpg` | Hết hàng — Chuyển đổi từ `Id=41` |
| `food_043` | Ức bò xông khói hầm chậm sốt BBQ | cat_005 (Bít tết & Thịt nướng) | 219.000 ₫ | `Smoked BBQ Brisket.jpg` | Đang bán — Chuyển đổi từ `Id=42` |
| `food_044` | Thăn ngoại bò áp chảo sốt bơ tỏi | cat_005 (Bít tết & Thịt nướng) | 199.000 ₫ | `Pan-Seared Garlic Butter Sirloin.jpg` | Đang bán — Chuyển đổi từ `Id=43` |
| `food_045` | Đùi gà nướng sốt Teriyaki đậm vị | cat_005 (Bít tết & Thịt nướng) | 119.000 ₫ | `Teriyaki Glazed Chicken Thighs.jpg` | Đang bán — Chuyển đổi từ `Id=44` |
| `food_046` | Thăn nội bò Filet Mignon cuộn ba rọi | cat_005 (Bít tết & Thịt nướng) | 289.000 ₫ | `Bacon-Wrapped Filet Mignon.jpg` | Đang bán, Món mới — Chuyển đổi từ `Id=45` |
| `food_047` | Sườn bò nướng BBQ kiểu Hàn Quốc | cat_005 (Bít tết & Thịt nướng) | 179.000 ₫ | `Korean BBQ Short Ribs.jpg` | Đang bán — Chuyển đổi từ `Id=46` |
| `food_048` | Ớt chuông đút lò nhân thịt gà tây | cat_005 (Bít tết & Thịt nướng) | 129.000 ₫ | `Stuffed Bell Peppers with Ground Turkey.jpg` | Bị ẩn — Chuyển đổi từ `Id=47` |
| `food_049` | Nước cam tươi nguyên chất | cat_007 (Nước ép & Sinh tố) | 35.000 ₫ | `Fresh Orange Juice.jpg` | Đang bán — Chuyển đổi từ `Id=48` *(gán lại từ mồ côi `CategoryId="6"`)* |
| `food_050` | Sinh tố dâu rừng sữa chua | cat_007 (Nước ép & Sinh tố) | 45.000 ₫ | `Berry Blast Smoothie.jpg` | Đang bán, Nổi bật — Chuyển đổi từ `Id=49` *(gán lại từ mồ côi `CategoryId="6"`)* |
| `food_051` | Cà phê Caramel Macchiato đá | cat_008 (Cà phê & Trà) | 45.000 ₫ | `Iced Caramel Macchiato.jpg` | Đang bán, Nổi bật — Chuyển đổi từ `Id=50` *(gán lại từ mồ côi `CategoryId="6"`)* |
| `food_052` | Nước chanh tươi lá bạc hà | cat_007 (Nước ép & Sinh tố) | 32.000 ₫ | `Mint Lemonade.jpg` | Đang bán — Chuyển đổi từ `Id=51` *(gán lại từ mồ côi `CategoryId="6"`)* |
| `food_053` | Đá xay xoài chín nhiệt đới | cat_007 (Nước ép & Sinh tố) | 42.000 ₫ | `Mango Tango Slush.jpg` | Đang bán, Món mới — Chuyển đổi từ `Id=52` *(gán lại từ mồ côi `CategoryId="6"`)* |
| `food_054` | Trà xanh Matcha Latte sữa tươi | cat_008 (Cà phê & Trà) | 42.000 ₫ | `Green Tea Latte.jpg` | Đang bán — Chuyển đổi từ `Id=53` *(gán lại từ mồ côi `CategoryId="6"`)* |
| `food_055` | Nước dừa tươi mát lạnh | cat_007 (Nước ép & Sinh tố) | 25.000 ₫ | `Coconut Water.jpg` | Đang bán — Chuyển đổi từ `Id=54` *(gán lại từ mồ côi `CategoryId="6"`)* |
| `food_056` | Mocktail cà phê Espresso Martini | cat_008 (Cà phê & Trà) | 55.000 ₫ | `Espresso Martini.jpg` | Hết hàng — Chuyển đổi từ `Id=55` *(gán lại từ mồ côi `CategoryId="6"`)* |
| `food_057` | Mì Ý sốt kem thịt xông khói Carbonara | cat_009 (Mì Ý, Món Á & Salad) | 75.000 ₫ | `Pasta Carbonara.jpg` | Đang bán, Nổi bật — Chuyển đổi từ `Id=56` *(gán lại từ mồ côi `CategoryId="7"`)* |
| `food_058` | Cà ri đỏ kiểu Thái cốt dừa | cat_009 (Mì Ý, Món Á & Salad) | 89.000 ₫ | `Thai Red Curry.jpg` | Đang bán — Chuyển đổi từ `Id=57` *(gán lại từ mồ côi `CategoryId="7"`)* |
| `food_059` | Phở xào Pad Thái chay đậu hũ | cat_009 (Mì Ý, Món Á & Salad) | 79.000 ₫ | `Vegetarian Pad Thai.jpg` | Đang bán — Chuyển đổi từ `Id=58` *(gán lại từ mồ côi `CategoryId="7"`)* |
| `food_060` | Ức gà cuộn cải bó xôi & phô mai Feta | cat_009 (Mì Ý, Món Á & Salad) | 115.000 ₫ | `Spinach and Feta Stuffed Chicken.jpg` | Bị ẩn — Chuyển đổi từ `Id=59` *(gán lại từ mồ côi `CategoryId="7"`)* |
| `food_061` | Bò lúc lắc xào bông cải xanh | cat_009 (Mì Ý, Món Á & Salad) | 95.000 ₫ | `Beef Stir-Fry with Broccoli.jpg` | Đang bán — Chuyển đổi từ `Id=60` *(gán lại từ mồ côi `CategoryId="7"`)* |
| `food_062` | Bánh dẹt phô mai cà chua Margherita | cat_009 (Mì Ý, Món Á & Salad) | 79.000 ₫ | `Margherita Flatbread.jpg` | Đang bán — Chuyển đổi từ `Id=61` *(gán lại từ mồ côi `CategoryId="7"`)* |
| `food_063` | Salad hạt diêm mạch Quinoa rau củ | cat_009 (Mì Ý, Món Á & Salad) | 65.000 ₫ | `Quinoa Salad Bowl.jpg` | Đang bán — Chuyển đổi từ `Id=62` *(gán lại từ mồ côi `CategoryId="7"`)* |
| `food_064` | Mì Ý tôm sú sốt bơ tỏi Scampi | cat_009 (Mì Ý, Món Á & Salad) | 139.000 ₫ | `Shrimp Scampi.jpg` | Đang bán, Món mới — Chuyển đổi từ `Id=63` *(gán lại từ mồ côi `CategoryId="7"`)* |

---

## 7. Kiểm tra assets

- **Tổng số ảnh thực tế trên đĩa:** **73 file** (`9` file PNG `188×136` tại `app/src/main/assets/category/cat1.png..cat9.png`; `64` file JPG từ `740×612` đến `1060×606` tại `app/src/main/assets/food/`). Không đổi tên, không di chuyển hay chỉnh sửa bất kỳ asset gốc nào.
- **Số ảnh được sử dụng trong `firebase-seed.json`:** **73/73 (100%)**, ánh xạ song ánh 1–1 (`9` category + `64` food).
- **Số ảnh bị thiếu / không tồn tại:** **0** (kiểm tra phân biệt chính xác chữ hoa/thường bằng `fs.readdirSync`, không phụ thuộc hành vi case-insensitive của NTFS trên Windows).
- **Số ảnh bị trùng nội dung hoặc dùng trùng cho nhiều món:** **0** (băm SHA-256 trên toàn bộ 73 file xác nhận `73` mã băm duy nhất; lỗi cũ dùng trùng `Margherita Flatbread.jpg` cho 2 món đã được khắc phục bằng cách gán `margherita.jpg` cho `food_001`).
- **Ảnh có ký tự đặc biệt / khoảng trắng / phân biệt hoa-thường đáng chú ý (63/64 ảnh món):**
  - Ký tự Unicode có dấu: `Spicy Jalapeño Burger.jpg` → mã hóa RFC 3986 `file:///android_asset/food/Spicy%20Jalape%C3%B1o%20Burger.jpg` (`food_010`).
  - Dấu gạch nối kèm khoảng trắng: `Bacon-Wrapped Filet Mignon.jpg`, `Pan-Seared Garlic Butter Sirloin.jpg`, `Southern-Style Chicken Biscuit.jpg`, `Beef Stir-Fry with Broccoli.jpg`.
  - Chữ thường không đồng nhất: `margherita.jpg` (toàn bộ chữ thường), `Meat Feast pizza.jpg` (`pizza` viết thường).
- **Những ảnh cần reviewer xác minh quyết định nghiệp vụ (đã kiểm tra trực quan ảnh thật):**
  1. `category/cat4.png` (`cat_004 – Sushi & Sashimi`): Minh họa hộp mì châu Á và đôi đũa (được giữ nguyên từ mapping gốc `Id = 3 "Sushi"` để không tự ý thay asset).
  2. `category/cat9.png` (`cat_009 – Mì Ý, Món Á & Salad`): Minh họa hộp khoai tây chiên đỏ của bộ icon gốc, được tận dụng cho nhóm 8 món Âu/Á/Salad (`food_057..food_064`) nhằm đảm bảo dùng đủ 9 icon hiện có mà không bỏ rơi món mồ côi.
  3. `food/Espresso Martini.jpg` (`food_056`): Ảnh ly cocktail cà phê kèm hạt cà phê rang, đã được đặt tên/mô tả là **Mocktail cà phê Espresso Martini** (không cồn) và đặt trạng thái demo `isAvailable = false`.

> **[Hiệu chỉnh sau review – Task 3.1.1 (`P2-01`):** Qua kiểm tra trực quan toàn bộ 73 ảnh, reviewer phát hiện 2 icon danh mục (`cat_004` `cat4.png`, `cat_009` `cat9.png`) và 8 ảnh món ăn (`food_008`, `food_022`, `food_024`, `food_031`, `food_034`, `food_043`, `food_046`, `food_064`) không khớp nội dung thực tế. Trong Task 3.1.1, cả 10 ảnh này đã được tạo mới, kiểm tra trực quan, tối ưu dung lượng và cập nhật đường dẫn trong `docs/seed/firebase-seed.json`, đồng thời bảo toàn 10 file gốc trong `assets/` để tương thích ngược với RTDB cũ tới Task 3.2 (xem bảng đối chiếu trước/sau tại [task-03-1-1-image-comparison.md](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/docs/asset-review/task-03-1-1-image-comparison.md)).**

---

## 8. Firebase Emulator

- **File cấu hình:** [firebase.json](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/firebase.json) và [database.rules.json](file:///c:/BACKUP/IdeaProjects/UILoveFoodApp/database.rules.json) (không tạo `.firebaserc` để loại trừ hoàn toàn rủi ro liên kết/deploy nhầm lên project thật `foodapp-6ac14`).
- **Project ID & Namespace:**
  - Project ID: `demo-uilovefoodapp` (chế độ demo offline chính thức của Firebase CLI).
  - Default RTDB Namespace: **`demo-uilovefoodapp-default-rtdb`** *(lưu ý kỹ thuật quan trọng phát hiện khi kiểm thử: Firebase CLI `15.39.0` gắn `database.rules.json` vào instance mặc định `<projectId>-default-rtdb`; mọi namespace tự sinh khác nếu không đẩy `/.settings/rules.json` sẽ nhận rule mở mặc định của Emulator. Do đó `import-seed-emulator.mjs` vừa đặt mặc định `demo-uilovefoodapp-default-rtdb` vừa chủ động PUT `database.rules.json` lên `/.settings/rules.json?ns=<namespace>` trước khi nạp dữ liệu).*
- **Cổng lắng nghe (chỉ bind `127.0.0.1`):** Database `9000`, Emulator UI `4000`, Emulator Hub `4400`.
- **Lệnh khởi động & import:**
  - Khởi động: `firebase emulators:start --only database --project demo-uilovefoodapp`
  - Validate + Self-test: `node scripts/firebase/validate-seed.mjs --self-test`
  - Import: `node scripts/firebase/import-seed-emulator.mjs`
- **Cơ chế import & Security Rules:**
  - `import-seed-emulator.mjs` kiểm tra `TargetGuard` (chỉ cho phép `http://` trên `127.0.0.1` / `localhost` / `::1` và namespace `^demo-[a-z0-9-]+$`), chạy `validate-seed.mjs`, đồng bộ `database.rules.json` và dùng `PUT` idempotent cho đúng 3 node `Category`, `Foods`, `StoreSettings` với header chỉ dành riêng cho Emulator `Authorization: Bearer owner` (không dùng bất kỳ production credential nào).
  - `database.rules.json` đặt `".read": false, ".write": false` ở root; chỉ mở `".read": true` cho `Category`, `Foods`, `StoreSettings` và `PublicStats/BestSelling`; khóa `.write` bằng biểu thức `auth != null && root.child('Roles').child(auth.uid).val() === 'ADMIN'` và không mở quyền ghi `Roles` cho client.
- **Kết quả đọc lại dữ liệu:** Đọc ngược cả 3 node bằng HTTP `GET` không đặc quyền (`auth == null`) trả về `HTTP 200`, đối chiếu `deepEqualNormalized` khớp **100%** từng khóa, giá trị số nguyên VNĐ, boolean, timestamp và chuỗi tiếng Việt UTF-8 với `docs/seed/firebase-seed.json`.

> **[Hiệu chỉnh sau review – Task 3.1.1 (`P1-01`, `P2-02`, `P2-03`, `P3-01`, `P3-02`):** Các hạn chế đã được reviewer tái hiện ở bản Task 3.1 ban đầu gồm: (1) `verify-emulator-acceptance.mjs` gọi `reset: true` thực hiện `DELETE /.json` xóa luôn node ngoài seed như `ReviewProbe` trên namespace phát triển; (2) `import-seed-emulator.mjs` gửi 3 `PUT` tuần tự không nguyên tử và bỏ qua khi thiếu `database.rules.json`; (3) `validate-seed.mjs` chưa chặn ký tự Firebase key cấm (`.`, `#`, `/`, `[`, `]`, ký tự điều khiển), chưa khóa chặt tập ID demo `cat_001..cat_009`/`food_001..food_064` và chưa chuẩn hóa `null` ở field optional (`rating`, `calories`); (4) `docs/firebase-emulator-setup.md` dùng `Stop-Process -Force` theo cổng có nguy cơ dừng nhầm tiến trình khác. Toàn bộ 5 vấn đề kỹ thuật này đã được khắc phục triệt để và xác minh bằng bộ regression test `scripts/firebase/tests/*.test.mjs` trong Task 3.1.1.**

---

## 9. Kết quả kiểm thử

### 9.1. Bảng kết quả `SEED-01` đến `SEED-18`

| Test ID | Tình huống | Mong đợi | Thực tế | Trạng thái |
|---|---|---|---|---|
| `SEED-01` | Parse JSON | Thành công | `JSON.parse` thành công (`41,559` bytes, UTF-8 không BOM) | **PASS** |
| `SEED-02` | Kiểm tra danh mục | Đủ 9 danh mục | `9` danh mục (`cat_001..cat_009`), JSON Object (`Array.isArray == false`) | **PASS** |
| `SEED-03` | Kiểm tra món ăn | Đủ 64 món | `64` món (`food_001..food_064`), JSON Object (`Array.isArray == false`) | **PASS** |
| `SEED-04` | Kiểm tra quan hệ | 100% `categoryId` hợp lệ | `64/64` món trỏ tới danh mục tồn tại (`0` món mồ côi) | **PASS** |
| `SEED-05` | Kiểm tra giá | 100% giá nguyên VNĐ | `64/64` giá số nguyên dương VNĐ (`25.000`..`289.000` VNĐ, làm tròn `1.000`), `0` field `Price` USD | **PASS** |
| `SEED-06` | Kiểm tra asset | Đủ 9 ảnh danh mục và 64 ảnh món | `9` ảnh danh mục + `64` ảnh món tồn tại khớp chính xác chữ hoa/thường (`0` bỏ sót, `0` dùng trùng) | **PASS** |
| `SEED-07` | Kiểm tra trạng thái | Có món nổi bật, hết hàng và bị ẩn | Đang bán = `56`, Nổi bật = `12`, Hết hàng = `5`, Bị ẩn = `3` (mọi danh mục đều có ≥ 2 món đang bán) | **PASS** |
| `SEED-08` | Kiểm tra `StoreSettings` | Đúng phí và ngưỡng miễn phí giao | `shippingFeeVnd = 15000`, `freeShippingThresholdVnd = 150000`, `timezone = "Asia/Ho_Chi_Minh"` | **PASS** |
| `SEED-09` | Import Emulator | Thành công | Import lần 1 thành công vào `http://127.0.0.1:9000` (`ns=demo-uilovefoodapp-default-rtdb`) | **PASS** |
| `SEED-10` | Import lần thứ hai | Không tạo dữ liệu trùng | Import lặp lần 2 giữ nguyên chính xác `9` `Category`, `64` `Foods`, `12` field `StoreSettings` | **PASS** |
| `SEED-11` | Đọc lại dữ liệu | Khớp seed sau khi chuẩn hóa kiểu dữ liệu | `deepEqualNormalized` khớp 100% trên toàn bộ `Category`, `Foods` và `StoreSettings` | **PASS** |
| `SEED-12` | Khách đọc thực đơn | Được phép | Guest (`auth == null`) `GET` `Category`/`Foods`/`StoreSettings`/`PublicStats/BestSelling` = `200`; `GET` root `/.json` & `/Orders.json` = `401` | **PASS** |
| `SEED-13` | Khách ghi thực đơn | Bị từ chối | Guest `PUT` `Foods`/`Category` = `401`; Customer (`?auth=<JWT>`) `PUT` `Foods` = `401`, tự ghi `Roles/customer_01` = `401`; `priceVnd` giữ nguyên `89000` | **PASS** |
| `SEED-14` | Khách sửa `StoreSettings` | Bị từ chối | Guest `PUT` `StoreSettings` = `401`; Customer (`?auth=<JWT>`) `PATCH` `StoreSettings` = `401`; `shippingFeeVnd` giữ nguyên `15000` | **PASS** |
| `SEED-15` | Dữ liệu sai schema | Validator phát hiện | `validate-seed.mjs --self-test` bắt đúng `9/9` lỗi (orphan `categoryId`, giá âm, sai kiểu boolean, thiếu ảnh, sai hoa/thường ảnh, lệch `id`-key, sai kiểu `StoreSettings`, sót field cũ, path traversal) + trả exit code `1` trên file tạm lỗi | **PASS** |
| `SEED-16` | Script nhận URL production | Từ chối trước khi gửi request | `TargetGuard` chặn `4/4` đích không an toàn (HTTPS production URL, domain `.firebasedatabase.app`, IP LAN, namespace production) với exit code `1` trước khi gọi `fetch` | **PASS** |
| `SEED-17` | Tiếng Việt | Không lỗi encoding | Chuỗi đọc ngược từ Emulator giữ nguyên dấu tiếng Việt & ký tự đặc biệt (`"Burger bò cay ớt Jalapeño"`, `"Gà rán & Cánh gà"`, `"Nguyễn Thị Minh Khai"`), `0` ký tự `U+FFFD` | **PASS** |
| `SEED-18` | Ảnh có ký tự đặc biệt | Đường dẫn trỏ đúng asset | Giải mã URI từ Emulator khớp chính xác file trên đĩa cho cả dấu `ñ` (`%C3%B1`), khoảng trắng (`%20`), dấu `-` và chữ thường (`Meat%20Feast%20pizza.jpg`, `margherita.jpg`) | **PASS** |

### 9.2. Các lệnh kiểm chứng thực tế, Exit Code và Regression Android

| Lệnh thực tế đã chạy | Exit code | Kết quả |
|---|---:|---|
| `node scripts/firebase/validate-seed.mjs --self-test` | `0` | Seed chính thức hợp lệ (`0 errors, 0 warnings`), `9/9` negative self-tests `PASS`. |
| `node scripts/firebase/import-seed-emulator.mjs --emulator-url https://foodapp-6ac14-default-rtdb.asia-southeast1.firebasedatabase.app` | `1` | Bị từ chối ngay bởi `TargetGuard REJECTED` trước khi gửi request mạng (`SEED-16`). |
| `node scripts/firebase/import-seed-emulator.mjs --reset` & `node scripts/firebase/import-seed-emulator.mjs` | `0` | Cả 2 lần import liên tiếp đều `PASS`, deep-equal 100%. |
| `node scripts/firebase/verify-emulator-acceptance.mjs` | `0` | **`18/18 PASS, 0 FAIL`** (`SEED-01` .. `SEED-18`). |
| `.\gradlew.bat --stop; .\gradlew.bat :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest --rerun :app:lintDebug --continue` | `0` | `BUILD SUCCESSFUL in 13s`. **Debug & Release APK:** `PASS`. **JVM Unit Tests:** `26/26 PASS` (khớp baseline). **Lint Debug:** `0 errors, 35 warnings` (khớp baseline). |

### 9.3. Những phần chưa kiểm chứng trong Task 3.1

- **`TC28` phần hiển thị trên ứng dụng Android (2 thiết bị):** Mới hoàn thành nửa đầu của `TC28` (chuẩn hóa bộ dữ liệu mẫu tiếng Việt/VNĐ, kiểm chứng ID/khóa ngoại/giá/ảnh có ký tự đặc biệt và nạp thành công trên Firebase Emulator). Phần kết nối app Android đọc schema mới và kiểm tra hiển thị trên hai thiết bị sẽ thực hiện sau khi hoàn thành Task 3.2.
- **Chạy lại `connectedDebugAndroidTest` trên Android Emulator trong lượt Task 3.1:** Không có bất kỳ file mã nguồn hay tài nguyên nào trong `app/` thay đổi kể từ lần chạy `4/4 PASS` ở Task 2.1 (`git diff app/` không có thay đổi mới nào của Task 3.1).

---

## 10. Danh sách file thay đổi

### 10.1. File tạo mới hoặc chỉnh sửa trong Task 3.1 (10 file)

| File | Loại thay đổi | Nội dung | Lý do |
|---|---|---|---|
| `.gitignore` | Chỉnh sửa (file tracked) | Thêm quy tắc bỏ qua `.firebase/`, `.emulator-data/`, `*-debug.log`, `*firebase-adminsdk*.json`, `service-account*.json`, `foodapp-rtdb-backup-*.json` | Ngăn đưa log/snapshot Emulator, khóa nhạy cảm hoặc file backup vào Git |
| `firebase.json` | Tạo mới | Cấu hình Database Emulator (`127.0.0.1:9000`), UI (`4000`), Hub (`4400`), trỏ `database.rules.json` | Thiết lập Firebase Local Emulator Suite cục bộ |
| `database.rules.json` | Tạo mới | Security Rules mặc định từ chối, mở đọc công khai thực đơn/cấu hình, khóa ghi theo `Roles/{uid} === 'ADMIN'`, khai báo `.indexOn` cho `Foods` | Bảo vệ dữ liệu thực đơn và kiểm thử phân quyền trên Emulator |
| `docs/seed/firebase-seed.json` | Tạo mới | Bộ dữ liệu chuẩn gồm `9` `Category`, `64` `Foods` tiếng Việt/VNĐ và `StoreSettings` (`41,559` bytes) | Nguồn dữ liệu thực đơn chuẩn hóa dùng lại được cho Emulator & giai đoạn sau |
| `docs/firebase-data-schema.md` | Tạo mới | Đặc tả cây dữ liệu, kiểu JSON/Kotlin, giá trị mặc định, quan hệ, bảng mapping field & ID | Hợp đồng dữ liệu chính thức bàn giao cho Task 3.2 |
| `docs/firebase-emulator-setup.md` | Tạo mới | Hướng dẫn cài đặt, chạy/dừng Emulator, validate/import/reset, xử lý lỗi Port/Java, kết nối `10.0.2.2` và `adb reverse` | Tài liệu vận hành Emulator trên Windows PowerShell |
| `scripts/firebase/validate-seed.mjs` | Tạo mới | Công cụ kiểm tra toàn diện schema, giá VNĐ, boolean, timestamp, khớp ảnh case-sensitive, quét secret + `--self-test` 9 mẫu lỗi | Tự động hóa kiểm định chất lượng dữ liệu seed (`SEED-01..08, 15, 17, 18`) |
| `scripts/firebase/import-seed-emulator.mjs` | Tạo mới | Công cụ import idempotent vào Emulator kèm `TargetGuard` chặn production, đồng bộ rules và đọc ngược deep-equal | Đảm bảo chỉ ghi vào Emulator loopback và đối chiếu dữ liệu sau nạp (`SEED-09..11, 16`) |
| `scripts/firebase/verify-emulator-acceptance.mjs` | Tạo mới | Bộ kịch bản tự động chạy và đối chiếu toàn bộ `SEED-01` đến `SEED-18` trên Emulator | Giúp reviewer tái lập kết quả nghiệm thu chỉ bằng 1 lệnh |
| `docs/task-03-1-firebase-seed-report.md` | Tạo mới | Báo cáo kỹ thuật tổng hợp kết quả Task 3.1 | Phục vụ independent code review |

### 10.2. Thay đổi đã tồn tại từ Task 1, Task 2 và Task 2.1 (được bảo toàn nguyên vẹn)

- **31 file tracked** của các task trước (`app/build.gradle.kts`, `gradle/libs.versions.toml`, `gradle.properties`, `build.gradle.kts`, `AndroidManifest.xml`, `MainActivity.kt`, `strings.xml`, `Helper/ManagmentCart.kt`, `Helper/TinyDB.java` và 22 file cũ đã xóa khi chuyển sang cấu trúc feature ở Task 2) — **không bị chỉnh sửa** trong Task 3.1.
- **43 file untracked** của Task 1, 2 và 2.1 (mã nguồn `app/src/main/...`, unit test `app/src/test/...`, instrumented test `app/src/androidTest/...` và 3 báo cáo `docs/android-build-foundation-report.md`, `docs/task-02-mvvm-hilt-integration-report.md`, `docs/task-02-1-review-fixes-report.md`) — **được giữ nguyên 100%**.

---

## 11. Git Change Summary

- **`git status --short -uall`:** `32` file tracked thay đổi (`10 M`, `22 D` — Task 3.1 chỉ chạm đúng 1 file tracked là `.gitignore`) và `52` file untracked (`43` file từ Task 1–2.1 + `9` file mới của Task 3.1).
- **`git diff --stat`:** `32 files changed, 63 insertions(+), 1654 deletions(-)` (phần tăng thêm so với cuối Task 2.1 là `+15` dòng trong `.gitignore`).
- **`git diff --check`:** **`exit code 0`** (không có lỗi khoảng trắng thừa, dòng trống cuối file hay conflict marker).
- **Kiểm tra an toàn dữ liệu nhạy cảm & backup:**
  - File sao lưu `C:\BACKUP\FoodAppFirebaseBackups\foodapp-rtdb-backup-20261214-091357.json` nằm hoàn toàn bên ngoài thư mục repository `C:\BACKUP\IdeaProjects\UILoveFoodApp`.
  - Các file log tạm khi chạy Emulator (`database-debug.log`, `ui-debug.log`) đã được dọn sạch và khai báo trong `.gitignore`.
  - Quét toàn bộ file mới của Task 3.1 xác nhận **không chứa** access token, refresh token, API key, service account key hay dữ liệu cá nhân thật.

---

## 12. Technical Debt và rủi ro

1. **Độ vênh biểu tượng `cat4.png` và `cat9.png` trong bộ asset gốc:** Như đã nêu tại Mục 7, `cat4.png` (hình hộp mì & đũa) đang đại diện cho `Sushi & Sashimi` và `cat9.png` (hình hộp khoai chiên) đang đại diện cho `Mì Ý, Món Á & Salad` do tuân thủ quy tắc không tùy tiện thay/đổi tên asset hiện có. Reviewer có thể xác nhận giữ nguyên bộ icon minh họa này hoặc cho phép bổ sung 2 icon PNG mới ở giai đoạn hoàn thiện UI. *(Hiệu chỉnh Task 3.1.1: đã đóng — thay thế bằng `cat_004_sushi.png` và `cat_009_pasta_asian_salad.png` cùng 8 ảnh món sai nội dung.)*
2. **Rủi ro khi chuyển đổi mã nguồn Android ở Task 3.2:**
   - `CategoryModel.Id` đổi từ `Int` sang `id: String` và `FoodModel.Id` đổi từ `Int` sang `id: String`, kéo theo thay đổi tại **48 callers của `FoodModel`** và **14 callers của `CategoryModel`** (theo thống kê CodeGraph), bao gồm cả `Helper/ManagmentCart.kt`, `Helper/TinyDB.java` và `Lazy*` keys.
   - Trong lúc chưa tới Task 4 (xóa `TinyDB` sang Room), cần lưu ý dữ liệu `CartList` cũ lưu JSON của `FoodModel` cũ trong `SharedPreferences` trên máy ảo có thể xung đột kiểu `Id` khi Gson parse lại — Task 3.2 cần xử lý fallback an toàn hoặc giữ lớp tương thích tạm cho giỏ cũ.
3. **Rủi ro khi import lên Firebase production (`asia-southeast1`) trong tương lai:**
   - Chỉ được import `docs/seed/firebase-seed.json` lên `asia-southeast1` **sau khi** mã Android của Task 3.2 đã sẵn sàng đọc schema mới; nếu import sớm sẽ làm gãy bản APK hiện tại đang đọc `Category[i].Name` và `Foods[i].Title/Price`.
   - Khi triển khai Security Rules lên production ở giai đoạn Auth (Tuần 3), bắt buộc tạo sẵn bản ghi `Roles/{adminUid} = "ADMIN"` qua Firebase Console trước khi khóa quyền ghi.

---

## 13. Chuẩn bị cho Task 3.2

Đề xuất kế hoạch kỹ thuật ngắn gọn cho **Task 3.2** (chưa triển khai trong task này):

1. **Tầng `data/remote` (DTO & Mapper):**
   - Tạo `CategoryDto`, `FoodDto`, `StoreSettingsDto` trong `data/remote/dto/` với các thuộc tính nullable và giá trị mặc định an toàn theo bảng Mục 2 của `docs/firebase-data-schema.md` (dùng `snapshot.key` làm fallback cho `id`).
   - Tạo `FoodMenuMapper` chuyển đổi DTO sang domain model sạch, bỏ các bản ghi thiếu `id`/`categoryId` hợp lệ và lọc `isActive == true` cho luồng khách hàng.
2. **Tầng `domain/model`:**
   - Cập nhật `Category` (`id: String`, `name: String`, `imagePath: String`), `Food` (`id: String`, `categoryId: String`, `name: String`, `description: String`, `priceVnd: Long`, `imagePath: String`, `rating: Double`, `preparationTimeMinutes: Int`, `calories: Int`, `isActive: Boolean`, `isAvailable: Boolean`, `isFeatured: Boolean`, `createdAt: Long`, `updatedAt: Long` — **tách bỏ `numberInCart`**) và thêm `StoreSettings`.
3. **Chiến lược kết nối Emulator cho bản `debug` (`di/FirebaseModule.kt`):**
   - Bổ sung `BuildConfig` flag (ví dụ `USE_FIREBASE_EMULATOR` mặc định `false` hoặc bật qua Gradle property `-PuseFirebaseEmulator=true` cho biến thể `debug`) kèm `debug/res/xml/network_security_config.xml` cho phép cleartext tới `10.0.2.2` và `127.0.0.1`, gọi `database.useEmulator(host, 9000)` trên namespace `demo-uilovefoodapp-default-rtdb` ngay khi khởi tạo singleton `FirebaseDatabase`.
4. **Repository & UI Formatting:**
   - Chuyển `FoodRepositoryImpl` sang một luồng `addValueEventListener` dùng chung cho `/Category`, `/Foods`, `/StoreSettings` chia sẻ bằng `stateIn(..., WhileSubscribed(5_000))` và lọc danh mục / món nổi bật / món mới cục bộ bằng `combine`.
   - Tạo tiện ích định dạng tiền tệ `formatVnd(amount: Long): String` (`"89.000 ₫"`) thay thế toàn bộ `"$${price}"` và `"$${totalPrice.toInt()}"`.
5. **Regression tests cần bổ sung ở Task 3.2:**
   - Unit test cho `FoodMenuMapper` (lọc `isActive == false`, giữ `isAvailable == false`, chuẩn hóa fallback).
   - Cập nhật `FoodRepositoryImplTest`, `HomeViewModelTest`, `ItemListViewModelTest`, `FoodDetailViewModelTest`, `ReviewFixesComposeTest` sang model mới + thêm test định dạng tiền VNĐ.

---

## 14. Checklist nghiệm thu

- [x] Đã đọc tài liệu kế hoạch.
- [x] Đã sử dụng CodeGraph.
- [x] Đã sử dụng Android CLI.
- [x] Đã sử dụng Android Skills.
- [x] Đã kiểm tra Firebase CLI.
- [x] Đã khảo sát schema cũ.
- [x] Đã backup Firebase hoặc ghi rõ blocker.
- [x] Đã thiết lập Firebase Emulator.
- [x] Đã tạo Security Rules cho Emulator.
- [x] Đã tạo firebase-seed.json.
- [x] Đã chuẩn hóa 9 danh mục.
- [x] Đã chuẩn hóa 64 món.
- [x] Đã Việt hóa tên và mô tả.
- [x] Đã chuẩn hóa giá VNĐ.
- [x] Đã kiểm tra toàn bộ assets.
- [x] Đã tạo StoreSettings.
- [x] Đã tạo validator.
- [x] Đã kiểm thử validator bằng dữ liệu sai.
- [x] Đã import seed lên Emulator.
- [x] Đã kiểm tra import lặp lại.
- [x] Đã kiểm tra Security Rules.
- [x] Đã kiểm tra regression Android.
- [x] Đã viết tài liệu schema.
- [x] Đã viết hướng dẫn Emulator.
- [x] Đã tạo báo cáo Markdown.
- [x] Đã kiểm tra Git diff.
- [x] Firebase production được bảo toàn.
