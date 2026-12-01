# Bài làm CinemaBox – Database + Backend

Họ tên: Bàng Trọng Tú
Mã sinh viên: HN-PTIT-258
Lớp: CNTT3

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [x] I1  - [x] I2  - [x] I3  - [x] Endpoint GET /api/bookings/{id}
- [x] F1  - [x] F2  - [x] F3  - [ ] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có): Sau khi push P1 lên git em mới thấy trong file BookingDetailReponse dòng 25 đoạn báo đỏ là b.getStatus().name() nên em đã xóa đoạn .name() và đẩy lại code cùng P2

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

(2–5 câu: chọn cách nào, vì sao, đã kiểm chứng bằng gì)

### Cách bạn hoàn tác khi thanh toán lỗi
- Cách hoàn tác khi thanh toán lỗi: Đặt toàn bộ luồng đặt vé vào một Transaction và chỉ thực hiện trừ tiền cùng lưu vé sau khi thành công. Nếu thất bại thì Transaction sẽ tự động rollback và trả về thông báo thanh toán thất bại

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | Tôi muốn viết api đặt vé với POST /api/bookings có các trường customerId, showtimeId, quantity tạo thành công phải trả về 201 và thông tin đặt bao gồm id, customerId, showtimeId, quantity, totalAmount, status, paymentRef, createdAt với nghiệp vụ Cả 3 trường bắt buộc; quantity từ 1 đến 8. Sai: 400 VALIDATION_FAILED
Khách hoặc suất chiếu không tồn tại: 404 NOT_FOUND
Suất chiếu không còn đủ ghế: 409 NOT_ENOUGH_SEATS, không thay đổi dữ liệu nào
totalAmount = giá vé × số vé; khách hạng GOLD được giảm 15% (làm tròn xuống tới đồng)
Thanh toán bằng PaymentGateway.charge(customerId, totalAmount). Thành công: lưu vé 
CONFIRMED với payment_ref là mã trả về, trừ available_seats của suất chiếu, trả 201 như 
ví dụ
Cổng thanh toán từ chối (ném PaymentFailedException): trả 402 PAYMENT_FAILED; số ghế của 
suất chiếu giữ nguyên và không còn vé CONFIRMED nào của lần đặt này. Mỗi lần gọi mất khoảng 80ms; số tiền lớn hơn 1.000.000 thì bị từ chối. Đồng thời  không bao giờ bán vượt số ghế còn trống; available_seats không bao 
giờ âm; sau mọi tình huống, số ghế ban đầu của một suất luôn bằng số ghế còn lại 
cộng tổng số vé CONFIRMED đã bán thêm; vé CONFIRMED nào cũng có 
payment_ref.
• Khi suất chiếu còn đủ ghế thì request hợp lệ phải đặt được; chỉ từ chối bằng 409 
NOT_ENOUGH_SEATS khi thật sự không còn đủ ghế | AI đã gợi ý sửa lỗi cú pháp ở BookingRepository, thêm truy vấn khóa dòng findByIdForUpdate trong ShowtimeRepository và ràng buộc available_seats >= 0 trong schema.sql. Tiếp theo sẽ tạo các DTO đặt vé, ngoại lệ NotEnoughSeatsException và bổ sung bộ xử lý lỗi trong GlobalExceptionHandler. Tạo CreateBookingRequest, BookingResponse, NotEnoughSeatsException và bổ sung các handler cho lỗi 400 (VALIDATION_FAILED), 409 (NOT_ENOUGH_SEATS) và 402 (PAYMENT_FAILED) trong GlobalExceptionHandler. Tiếp theo sẽ triển khai logic đặt vé an toàn đồng thời trong BookingService và endpoint POST /api/bookings trong BookingController | Em giữ vì hệ thống sau khi làm theo gợi ý của AI đã hoạt động đúng mong muón |
| 2 |  |  |  |
| 3 |  |  |  |
