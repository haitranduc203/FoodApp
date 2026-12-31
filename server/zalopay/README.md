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
   - FoodApp Debug ưu tiên mở ví Sandbox qua `payOrder` của [SDK Android chính thức](https://docs.zalopay.vn/docs/sdk/intro/). App ID mặc định là 2554. Nếu đổi merchant, đặt `-PzaloPaySandboxAppId=<ID>` khi build Debug để khớp với `ZLP_APP_ID` của backend. Không đặt Key1 hay Key2 trong APK.
   - Thư viện [zpdk-release-v3.1.aar](https://github.com/Zalopay-samples/Zalopay-zpdk/blob/3bcd28f7596245c4fff30f785fa5a5820b35eead/zpdk-release-v3.1.aar) nằm tại `app/libs`, chỉ dùng trong Debug, SHA-256 `5BF7AFCABC36DA97E5EB1C446A47C6FB2B9657D77BD3813B892012E018D8CA37`.
   - Nếu không mở được ví, dùng **Xem mã QR ZaloPay**. Khi đơn đang chờ, FoodApp Debug tạo mã QR ngay trên thiết bị từ `order_url` của chính đơn đó. Quét mã bằng ZaloPay Sandbox (`vn.com.vng.zalopay.sb1`). Nếu dùng cùng một điện thoại, có thể chụp màn hình và chọn ảnh từ mục Quét mã. Xóa ảnh sau khi thử và không đưa mã đang hoạt động vào báo cáo.
   - Nút **Mở trang thanh toán** là lựa chọn phụ. Nếu trình duyệt trả 404, quay lại FoodApp và chọn **Xem mã QR ZaloPay**. Không tạo đơn khác. Chọn **Xác minh trạng thái** sau khi thanh toán. Khi quay lại FoodApp (`foodapp://zalopay/return` hoặc `ON_RESUME`), ứng dụng gọi `POST /check` để backend truy vấn `/v2/query`. Chỉ kết quả được máy chủ xác nhận mới được dùng để hoàn tất đơn.
   - Chỉ sau khi ZaloPay xác nhận `return_code == 1` khớp đúng `amount` và `zp_trans_id`, backend mới ghi `Orders/{orderId}` (`PENDING + ZALOPAY + PAID`), sau đó app xác minh đơn trên RTDB và trừ giỏ Room đúng 1 lần trước khi mở màn `OrderSuccess`.
   - Khi đơn `ZALOPAY + PAID` bị hủy, từ chối hoặc giao thất bại, đơn **không cộng vào doanh thu/BestSelling**; Admin có thể gửi `POST /refund` và `POST /query-refund` (xác thực Admin ID token). Backend sinh và lưu bền vững `m_refund_id` bằng ETag CAS (`REQUESTING`) **trước khi** gọi ZaloPay `/v2/refund`; trong thời gian lease `REQUESTING` đang hoạt động, cả `/refund` lẫn `/query-refund` (và UI Android) đều không gọi lại provider hay làm mất hiệu lực claim. Phản hồi ZaloPay được phân loại nghiêm ngặt theo tài liệu API v2 (`return_code = 1` của `/refund` → `PROCESSING`, chỉ `/query_refund` xác minh thành công mới chuyển `REFUNDED`, `3` hoặc `2` với `sub_return_code` `-1`/`-16` → `PROCESSING`; JSON sai/thiếu schema, mã lạ, `-429`/`-500`/`-999`, HTTP `408`/`429`/`5xx`, hoặc `-101`/`-401`/`-402` trên `query_refund` → `VERIFICATION_REQUIRED` giữ nguyên `m_refund_id`; chỉ chuyển `FAILED` khi có bằng chứng thất bại xác định). Trạng thái `REFUNDED` là terminal bất biến trên cả `SandboxPayments/{orderId}/refund` và `OrderRefunds/{orderId}`; `reconcile()` tự phục hồi bản ghi công khai `OrderRefunds/{orderId}` bị thiếu/lỗi thời cho mọi trạng thái (kể cả `REFUNDED` và `FAILED`) mà không ghi thừa hay gọi lại `refund`.
   - Giao dịch hết hạn (`EXPIRED`) hoặc thất bại (`FAILED`) được lưu bền vững vào `SandboxPayments/{orderId}` (xóa `url`/`zpTransToken`/`cashierUrl`) để dừng polling tự động. Nếu callback hợp lệ ký `Key2` đến muộn **sau khi khách đã hủy (`CANCELLED`)**, backend đối soát trực tiếp qua ZaloPay `/v2/query` (`Key1`), **tuyệt đối không hồi sinh `Orders/{orderId}` hay trừ giỏ**, mà lưu bền vững giao dịch cần bồi hoàn vào `SandboxPayments/{orderId}/latePayment` và mirror `SandboxLatePayments/{orderId}` (tự phục hồi sau restart và hỗ trợ hoàn tiền bồi hoàn một lần duy nhất qua `/refund`).

## Kiểm thử

- Unit test backend (không cần Emulator):
  ```powershell
  node --test server/zalopay/payment.test.mjs
  ```
- Integration test backend với Auth (`29499`) + RTDB (`29400`) Emulator riêng (nên nạp seed trước; ngoài ra bộ test cũng tự khởi tạo & dọn dữ liệu tối thiểu nếu chạy trên checkout mới chưa seed):
  ```powershell
  node scripts/firebase/import-seed-emulator.mjs --emulator-url http://127.0.0.1:29400 --reset
  $env:ZLP_EMULATOR_TEST = "1"
  node --test server/zalopay/payment.test.mjs
  ```
- Kiểm tra định dạng bằng Prettier 3.6.2:
  ```powershell
  npx -y prettier@3.6.2 --check server/zalopay/gateway.mjs server/zalopay/server.mjs server/zalopay/payment.test.mjs
  ```

### Đối soát và khôi phục sau gián đoạn (10.5.3)

- Theo [API Refund](https://docs.zalopay.vn/vi/docs/specs/order-refund/), phản hồi tiếp nhận chỉ đưa yêu cầu vào `PROCESSING`. [Query Refund Status](https://docs.zalopay.vn/vi/docs/specs/order-query-refund/) quyết định kết quả cuối cùng. Phần mô tả đã bao gồm tiền tố và được giới hạn 100 ký tự Unicode trước khi ký.
- `awaitingDispatch=true` chỉ tồn tại trước lần ghi có điều kiện cho phép gửi. Khi hết hạn, tiến trình thu hồi và tiến trình gửi cạnh tranh trên cùng ETag. Nếu thu hồi thắng, mã cũ chưa thể được gửi. Nếu bước cho phép gửi đã hoàn tất hoặc thiếu dấu này trên bản ghi cũ, cần đối soát mã hiện có. Lỗi tra cứu `-101` không cho phép tạo mã thay thế. Nếu trạng thái vẫn chưa rõ, liên hệ merchant để đối soát thủ công.
- `pendingConfirmation` trong `SandboxPayments/{orderId}` lưu mã tham chiếu từ callback hợp lệ, thời điểm nhận và lịch thử lại. Sau khi khởi động lại, backend truy vấn ZaloPay với khoảng chờ tăng từ 30 giây tới 15 phút. Giao dịch đã hủy được xác nhận có tiền sẽ chuyển sang quy trình bồi hoàn, giữ nguyên trạng thái hủy.
- Với bản ghi `REFUNDED` trước 10.5.3, cần đối chiếu `m_refund_id` với kết quả truy vấn tại merchant trước khi dùng cho báo cáo tài chính. Bản sửa này giữ nguyên lịch sử và không tự gửi lại yêu cầu cho các giao dịch đó.
