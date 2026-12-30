# ZaloPay Sandbox cho FoodApp (Task 10.5)

Chỉ dùng APK **Debug** và dữ liệu thử nghiệm. Backend Node.js 24 dùng thư viện chuẩn, chạy cục bộ trên máy phát triển (không cần `npm install`). Bản **Release** loại bỏ hoàn toàn client Sandbox (`SandboxGateway.enabled = false`, không có deep link Sandbox, không có địa chỉ localhost/emulator). **COD vẫn là phương thức mặc định.**

## Chạy từ thư mục gốc dự án

1. Tạo tài khoản merchant Sandbox theo [tài liệu ZaloPay](https://docs.zalopay.vn/). Sao chép `server/zalopay/.env.example` thành `server/zalopay/.env` và điền `ZLP_APP_ID`, `ZLP_KEY1`, `ZLP_KEY2` **của Sandbox**. Không đưa khóa vào Gradle, APK, Git hoặc log.
2. Trong terminal thứ nhất, chạy Firebase Emulator (`auth` 9099 + `database` 9000):

```powershell
firebase emulators:start --only auth,database --project demo-uilovefoodapp
```

3. Trong terminal thứ hai, nạp seed và chạy backend ZaloPay Sandbox (`127.0.0.1:8787`):

```powershell
node scripts/firebase/import-seed-emulator.mjs --emulator-url http://127.0.0.1:9000 --reset
node --env-file=server/zalopay/.env server/zalopay/server.mjs
```

4. Cài đặt APK Debug:
   - **Trên AVD (Admin hoặc Customer):** `.\gradlew.bat :app:installDebug` (mặc định dùng `10.0.2.2`).
   - **Trên thiết bị thật Android qua ADB (ví dụ Realme RMX3350 đã cài `vn.com.vng.zalopay.sb1`):**
     ```powershell
     adb -s <SERIAL> reverse tcp:9000 tcp:9000
     adb -s <SERIAL> reverse tcp:9099 tcp:9099
     adb -s <SERIAL> reverse tcp:8787 tcp:8787
     .\gradlew.bat :app:assembleDebug -PfirebaseEmulatorHost=127.0.0.1
     adb -s <SERIAL> install -r app/build/outputs/apk/debug/app-debug.apk
     ```

5. Luồng thanh toán & hoàn tiền Sandbox:
   - Khách chọn **ZaloPay Sandbox** tại Checkout → backend xác thực Firebase ID token, tính lại báo giá độc lập từ `Foods`/`Category`/`StoreSettings`, ký `/v2/create` bằng `Key1` và trả về `order_url` + `zp_trans_token` + `expiresAt`.
   - Ứng dụng mở ZaloPay Sandbox (`vn.com.vng.zalopay.sb1`) hoặc trình duyệt / QR dự phòng (`order_url`). Khi quay lại FoodApp (`foodapp://zalopay/return` hoặc `ON_RESUME`), app **không bao giờ tin kết quả phía client** mà gọi `POST /check` để backend truy vấn `/v2/query` từ ZaloPay.
   - Chỉ sau khi ZaloPay xác nhận `return_code == 1` khớp đúng `amount` và `zp_trans_id`, backend mới ghi `Orders/{orderId}` (`PENDING + ZALOPAY + PAID`), sau đó app xác minh đơn trên RTDB và trừ giỏ Room đúng 1 lần trước khi mở màn `OrderSuccess`.
   - Khi đơn `ZALOPAY + PAID` bị hủy, từ chối hoặc giao thất bại, đơn **không cộng vào doanh thu/BestSelling**; Admin có thể gửi `POST /refund` và `POST /query-refund` (xác thực Admin ID token). Backend gọi `/v2/refund` & `/v2/query_refund` của ZaloPay và đồng bộ trung thực trạng thái (`PROCESSING` / `REFUNDED` / `FAILED`) lên node read-only `OrderRefunds/{orderId}` — không bao giờ giả lập `REFUNDED`.

## Kiểm thử

- Unit test backend (không cần Emulator):
  ```powershell
  node --test server/zalopay/payment.test.mjs
  ```
- Integration test backend với Auth (`29499`) + RTDB (`29400`) Emulator riêng:
  ```powershell
  $env:ZLP_EMULATOR_TEST = "1"
  node --test server/zalopay/payment.test.mjs
  ```
