-- I3. Danh sách vé đã huỷ (xem đề). Viết MỘT câu SELECT bên dưới, kết thúc bằng dấu ;
SELECT b.booking_id, c.full_name, c.email, m.title, b.created_at
FROM bookings b
JOIN customers c ON b.customer_id = c.customer_id
JOIN movies m ON b.movie_id = m.movie_id
WHERE b.status = 'CANCELLED'
ORDER BY b.created_at DESC;


