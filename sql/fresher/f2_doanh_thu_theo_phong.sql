-- F2. Doanh thu theo phòng chiếu (xem đề). Viết MỘT câu SELECT bên dưới, kết thúc bằng dấu ;
SELECT r.name AS room_name, COUNT(DISTINCT s.showtime_id) AS so_suat, COALESCE(SUM(b.total_amount), 0) AS doanh_thu
FROM rooms r
LEFT JOIN showtimes s ON r.id = s.room_id   
LEFT JOIN bookings b ON s.id = b.showtime_id AND b.status = 'CONFIRMED'
GROUP BY r.id, r.name
ORDER BY doanh_thu DESC, r.name ASC;