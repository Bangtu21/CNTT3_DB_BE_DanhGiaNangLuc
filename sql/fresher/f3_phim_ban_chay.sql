-- F3. Phim bán chạy (xem đề). Viết MỘT câu SELECT bên dưới, kết thúc bằng dấu ;
SELECT m.title, COUNT(b.booking_id) AS so_luot_dat, COALESCE(SUM(b.quantity), 0) AS tong_ve
FROM movies m
JOIN bookings b ON m.id = b.movie_id AND b.status = 'CONFIRMED'
GROUP BY m.id, m.title
HAVING COUNT(b.booking_id) >= 2
ORDER BY tong_ve DESC, m.title ASC;