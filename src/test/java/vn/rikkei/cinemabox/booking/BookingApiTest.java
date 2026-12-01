package vn.rikkei.cinemabox.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import vn.rikkei.cinemabox.common.ApiError;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Sql(scripts = {"/schema.sql", "/data.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(scripts = {"/schema.sql", "/data.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_CLASS)
class BookingApiTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void createBookingStandardSuccess() {
        CreateBookingRequest req = new CreateBookingRequest(2L, 9L, 2);

        ResponseEntity<String> rawResp = restTemplate.postForEntity("/api/bookings", req, String.class);
        assertThat(rawResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(rawResp.getBody()).isNotNull();
        assertThat(rawResp.getBody())
                .contains("\"id\":16")
                .contains("\"customerId\":2")
                .contains("\"showtimeId\":9")
                .contains("\"quantity\":2")
                .contains("\"totalAmount\":160000")
                .contains("\"status\":\"CONFIRMED\"")
                .containsPattern("\"paymentRef\":\"PAY-[0-9A-F]{8}\"")
                .containsPattern("\"createdAt\":\"\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\"");

        Integer remainingSeats = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = 9", Integer.class);
        assertThat(remainingSeats).isEqualTo(98);

        ResponseEntity<BookingDetailResponse> detailResp =
                restTemplate.getForEntity("/api/bookings/16", BookingDetailResponse.class);
        assertThat(detailResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(detailResp.getBody()).isNotNull();
        assertThat(detailResp.getBody().totalAmount()).isEqualTo(160_000L);
        assertThat(detailResp.getBody().status()).isEqualTo("CONFIRMED");
    }

    @Test
    void createBookingGoldDiscountAndFloorRounding() {
        // Customer 1 is GOLD, showtime 1 has price = 120000 -> 2 * 120000 * 85% = 204000
        ResponseEntity<BookingResponse> resp1 = restTemplate.postForEntity(
                "/api/bookings", new CreateBookingRequest(1L, 1L, 2), BookingResponse.class);
        assertThat(resp1.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(resp1.getBody()).isNotNull();
        assertThat(resp1.getBody().totalAmount()).isEqualTo(204_000L);

        // Odd price 75001 -> 75001 * 0.85 = 63750.85 -> floor = 63750
        jdbcTemplate.update(
                "INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) "
                        + "VALUES (1, 1, '2026-12-10 19:00:00', 75001, 10)");
        Long oddShowtimeId = jdbcTemplate.queryForObject("SELECT MAX(id) FROM showtimes", Long.class);

        ResponseEntity<BookingResponse> resp2 = restTemplate.postForEntity(
                "/api/bookings", new CreateBookingRequest(1L, oddShowtimeId, 1), BookingResponse.class);
        assertThat(resp2.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(resp2.getBody()).isNotNull();
        assertThat(resp2.getBody().totalAmount()).isEqualTo(63_750L);

        // Verify exact integer calculation avoids floating point inaccuracy (1140 * 0.85 == 969)
        assertThat(BookingService.calculateTotalAmount(1_140L, 1, "GOLD")).isEqualTo(969L);
        assertThat(BookingService.calculateTotalAmount(99_999L, 3, "GOLD")).isEqualTo(254_997L);
        assertThat(BookingService.calculateTotalAmount(99_999L, 3, "STANDARD")).isEqualTo(299_997L);
    }

    @Test
    void createBookingValidationErrors() {
        List<Map<String, Object>> invalidPayloads = List.of(
                Map.of("showtimeId", 9, "quantity", 2),
                Map.of("customerId", 2, "quantity", 2),
                Map.of("customerId", 2, "showtimeId", 9),
                Map.of("customerId", 2, "showtimeId", 9, "quantity", 0),
                Map.of("customerId", 2, "showtimeId", 9, "quantity", -3),
                Map.of("customerId", 2, "showtimeId", 9, "quantity", 9),
                Map.of());

        for (Map<String, Object> payload : invalidPayloads) {
            ResponseEntity<ApiError> resp = restTemplate.postForEntity("/api/bookings", payload, ApiError.class);
            assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(resp.getBody()).isNotNull();
            assertThat(resp.getBody().status()).isEqualTo(400);
            assertThat(resp.getBody().error()).isEqualTo("VALIDATION_FAILED");
            assertThat(resp.getBody().path()).isEqualTo("/api/bookings");
            assertThat(resp.getBody().details()).isNotEmpty();
        }

        // Malformed JSON
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<ApiError> malformedResp = restTemplate.postForEntity(
                "/api/bookings", new HttpEntity<>("{invalid-json", headers), ApiError.class);
        assertThat(malformedResp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(malformedResp.getBody()).isNotNull();
        assertThat(malformedResp.getBody().error()).isEqualTo("VALIDATION_FAILED");

        // Boundary quantities 1 and 8 are valid
        ResponseEntity<BookingResponse> qty1 = restTemplate.postForEntity(
                "/api/bookings", new CreateBookingRequest(2L, 9L, 1), BookingResponse.class);
        assertThat(qty1.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<BookingResponse> qty8 = restTemplate.postForEntity(
                "/api/bookings", new CreateBookingRequest(2L, 9L, 8), BookingResponse.class);
        assertThat(qty8.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    @Test
    void createBookingNotFound() {
        ResponseEntity<ApiError> missingCustomer = restTemplate.postForEntity(
                "/api/bookings", new CreateBookingRequest(9999L, 9L, 1), ApiError.class);
        assertThat(missingCustomer.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(missingCustomer.getBody()).isNotNull();
        assertThat(missingCustomer.getBody().error()).isEqualTo("NOT_FOUND");

        ResponseEntity<ApiError> missingShowtime = restTemplate.postForEntity(
                "/api/bookings", new CreateBookingRequest(2L, 9999L, 1), ApiError.class);
        assertThat(missingShowtime.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(missingShowtime.getBody()).isNotNull();
        assertThat(missingShowtime.getBody().error()).isEqualTo("NOT_FOUND");

        // Non-existent customer on sold-out showtime 10 (0 seats) must still return 404 NOT_FOUND
        ResponseEntity<ApiError> missingCustomerOnSoldOut = restTemplate.postForEntity(
                "/api/bookings", new CreateBookingRequest(9999L, 10L, 1), ApiError.class);
        assertThat(missingCustomerOnSoldOut.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(missingCustomerOnSoldOut.getBody()).isNotNull();
        assertThat(missingCustomerOnSoldOut.getBody().error()).isEqualTo("NOT_FOUND");
    }

    @Test
    void createBookingNotEnoughSeats() {
        Integer bookingCountBefore = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bookings", Integer.class);

        // Showtime 10 has 0 seats
        ResponseEntity<ApiError> soldOutResp = restTemplate.postForEntity(
                "/api/bookings", new CreateBookingRequest(2L, 10L, 1), ApiError.class);
        assertThat(soldOutResp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(soldOutResp.getBody()).isNotNull();
        assertThat(soldOutResp.getBody().status()).isEqualTo(409);
        assertThat(soldOutResp.getBody().error()).isEqualTo("NOT_ENOUGH_SEATS");

        // Showtime 7 has 8 seats; buy 6 -> 2 left; then try to buy 3 -> 409 and seats stay 2
        ResponseEntity<BookingResponse> ok = restTemplate.postForEntity(
                "/api/bookings", new CreateBookingRequest(2L, 7L, 6), BookingResponse.class);
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<ApiError> notEnough = restTemplate.postForEntity(
                "/api/bookings", new CreateBookingRequest(2L, 7L, 3), ApiError.class);
        assertThat(notEnough.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(notEnough.getBody()).isNotNull();
        assertThat(notEnough.getBody().error()).isEqualTo("NOT_ENOUGH_SEATS");

        Integer seatsLeft = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = 7", Integer.class);
        assertThat(seatsLeft).isEqualTo(2);

        Integer bookingCountAfter = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bookings", Integer.class);
        assertThat(bookingCountAfter).isEqualTo(bookingCountBefore + 1);

        // Sold-out showtime with high totalAmount (> 1M) must return 409 NOT_ENOUGH_SEATS, not 402
        jdbcTemplate.update(
                "INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) "
                        + "VALUES (2, 4, '2026-12-14 20:00:00', 250000, 0)");
        Long soldOutExpensiveId = jdbcTemplate.queryForObject("SELECT MAX(id) FROM showtimes", Long.class);
        ResponseEntity<ApiError> soldOutExpensive = restTemplate.postForEntity(
                "/api/bookings", new CreateBookingRequest(2L, soldOutExpensiveId, 5), ApiError.class);
        assertThat(soldOutExpensive.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(soldOutExpensive.getBody()).isNotNull();
        assertThat(soldOutExpensive.getBody().error()).isEqualTo("NOT_ENOUGH_SEATS");
    }

    @Test
    void createBookingPaymentFailedRollsBackCleanly() {
        // Showtime 14: price = 250000, available_seats = 40
        // Customer 2 (STANDARD), qty 5 -> 1,250,000 > 1,000,000 -> PaymentFailedException
        Integer confirmedBefore = countConfirmedQuantity(14L);

        ResponseEntity<ApiError> failedResp = restTemplate.postForEntity(
                "/api/bookings", new CreateBookingRequest(2L, 14L, 5), ApiError.class);
        assertThat(failedResp.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
        assertThat(failedResp.getBody()).isNotNull();
        assertThat(failedResp.getBody().status()).isEqualTo(402);
        assertThat(failedResp.getBody().error()).isEqualTo("PAYMENT_FAILED");
        assertThat(failedResp.getBody().path()).isEqualTo("/api/bookings");

        Integer seatsAfter = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = 14", Integer.class);
        assertThat(seatsAfter).isEqualTo(40);
        assertThat(countConfirmedQuantity(14L)).isEqualTo(confirmedBefore);

        // Customer 1 (GOLD), qty 4 -> 250000 * 4 * 85% = 850000 <= 1,000,000 -> succeeds
        ResponseEntity<BookingResponse> goldOk = restTemplate.postForEntity(
                "/api/bookings", new CreateBookingRequest(1L, 14L, 4), BookingResponse.class);
        assertThat(goldOk.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(goldOk.getBody()).isNotNull();
        assertThat(goldOk.getBody().totalAmount()).isEqualTo(850_000L);

        // Customer 1 (GOLD), qty 5 -> 250000 * 5 * 85% = 1,062,500 > 1,000,000 -> 402
        ResponseEntity<ApiError> goldFail = restTemplate.postForEntity(
                "/api/bookings", new CreateBookingRequest(1L, 14L, 5), ApiError.class);
        assertThat(goldFail.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
        assertThat(goldFail.getBody()).isNotNull();
        assertThat(goldFail.getBody().error()).isEqualTo("PAYMENT_FAILED");

        Integer seatsFinal = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = 14", Integer.class);
        assertThat(seatsFinal).isEqualTo(36);
    }

    @Test
    void concurrentBookingsNeverOversellLimitedSeats() throws Exception {
        // Showtime 7: available_seats = 8, price = 90000
        long showtimeId = 7L;
        int initialSeats = getAvailableSeats(showtimeId);
        int confirmedBefore = countConfirmedQuantity(showtimeId);
        assertThat(initialSeats).isEqualTo(8);

        int totalRequests = 20;
        List<CreateBookingRequest> requests = new ArrayList<>();
        for (int i = 0; i < totalRequests; i++) {
            requests.add(new CreateBookingRequest(2L, showtimeId, 1));
        }

        List<ResponseEntity<String>> responses = runConcurrently(requests);

        long createdCount = responses.stream()
                .filter(r -> r.getStatusCode().value() == 201)
                .count();
        long conflictCount = responses.stream()
                .filter(r -> r.getStatusCode().value() == 409 && r.getBody() != null
                        && r.getBody().contains("\"NOT_ENOUGH_SEATS\""))
                .count();

        assertThat(createdCount).isEqualTo(8);
        assertThat(conflictCount).isEqualTo(12);
        assertThat(createdCount + conflictCount).isEqualTo(totalRequests);

        int finalSeats = getAvailableSeats(showtimeId);
        int newlySold = countConfirmedQuantity(showtimeId) - confirmedBefore;
        assertThat(finalSeats).isZero();
        assertThat(finalSeats + newlySold).isEqualTo(initialSeats);
        assertThat(countConfirmedWithoutPaymentRef(showtimeId)).isZero();
    }

    @Test
    void concurrentBookingsAllSucceedWhenEnoughSeats() throws Exception {
        // Showtime 9: available_seats = 100, price = 80000
        long showtimeId = 9L;
        int initialSeats = getAvailableSeats(showtimeId);
        int confirmedBefore = countConfirmedQuantity(showtimeId);
        assertThat(initialSeats).isEqualTo(100);

        int totalRequests = 25;
        List<CreateBookingRequest> requests = new ArrayList<>();
        for (int i = 0; i < totalRequests; i++) {
            requests.add(new CreateBookingRequest((i % 2 == 0) ? 1L : 2L, showtimeId, 2));
        }

        List<ResponseEntity<String>> responses = runConcurrently(requests);

        long createdCount = responses.stream()
                .filter(r -> r.getStatusCode().value() == 201)
                .count();
        assertThat(createdCount).isEqualTo(totalRequests);

        int finalSeats = getAvailableSeats(showtimeId);
        int newlySold = countConfirmedQuantity(showtimeId) - confirmedBefore;
        assertThat(finalSeats).isEqualTo(50);
        assertThat(newlySold).isEqualTo(50);
        assertThat(finalSeats + newlySold).isEqualTo(initialSeats);
        assertThat(countConfirmedWithoutPaymentRef(showtimeId)).isZero();
    }

    @Test
    void concurrentMixedValidAndPaymentFailedNeverRejectsValidWhenSeatsExist() throws Exception {
        // Create tight showtime: price = 250000, available_seats = 6
        // 4 payment-failing requests (qty=5 -> 1,250,000 > 1,000,000)
        // + 3 valid requests (qty=2 -> 500,000, total = 6 seats = exact capacity)
        jdbcTemplate.update(
                "INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) "
                        + "VALUES (2, 4, '2026-12-12 20:00:00', 250000, 6)");
        long showtimeId = jdbcTemplate.queryForObject("SELECT MAX(id) FROM showtimes", Long.class);

        List<CreateBookingRequest> requests = List.of(
                new CreateBookingRequest(2L, showtimeId, 5),
                new CreateBookingRequest(2L, showtimeId, 5),
                new CreateBookingRequest(2L, showtimeId, 2),
                new CreateBookingRequest(2L, showtimeId, 5),
                new CreateBookingRequest(2L, showtimeId, 2),
                new CreateBookingRequest(2L, showtimeId, 5),
                new CreateBookingRequest(2L, showtimeId, 2));

        List<ResponseEntity<String>> responses = runConcurrently(requests);

        long createdCount = responses.stream()
                .filter(r -> r.getStatusCode().value() == 201)
                .count();
        long paymentFailedCount = responses.stream()
                .filter(r -> r.getStatusCode().value() == 402 && r.getBody() != null
                        && r.getBody().contains("\"PAYMENT_FAILED\""))
                .count();
        long conflictCount = responses.stream()
                .filter(r -> r.getStatusCode().value() == 409 && r.getBody() != null
                        && r.getBody().contains("\"NOT_ENOUGH_SEATS\""))
                .count();

        // All 3 valid requests MUST succeed (6 seats sold), failing requests get 402 or 409
        assertThat(createdCount).isEqualTo(3);
        assertThat(createdCount + paymentFailedCount + conflictCount).isEqualTo(requests.size());

        int finalSeats = getAvailableSeats(showtimeId);
        int newlySold = countConfirmedQuantity(showtimeId);
        assertThat(finalSeats).isZero();
        assertThat(newlySold).isEqualTo(6);
        assertThat(finalSeats + newlySold).isEqualTo(6);
        assertThat(countConfirmedWithoutPaymentRef(showtimeId)).isZero();
    }

    @Test
    void concurrentMixedValidExceedingCapacityAndPaymentFailed() throws Exception {
        // Showtime: price = 250000, available_seats = 10
        // 8 valid requests (qty=2 each -> 16 seats demanded, only 5 can succeed = 10 seats)
        // + 6 payment-failing requests (qty=5 each -> 1,250,000 > 1M)
        jdbcTemplate.update(
                "INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) "
                        + "VALUES (2, 4, '2026-12-13 20:00:00', 250000, 10)");
        long showtimeId = jdbcTemplate.queryForObject("SELECT MAX(id) FROM showtimes", Long.class);

        List<CreateBookingRequest> requests = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            requests.add(new CreateBookingRequest(2L, showtimeId, 5)); // payment fails
        }
        for (int i = 0; i < 8; i++) {
            requests.add(new CreateBookingRequest(2L, showtimeId, 2)); // valid
        }

        List<ResponseEntity<String>> responses = runConcurrently(requests);

        long createdCount = responses.stream().filter(r -> r.getStatusCode().value() == 201).count();
        long paymentFailedCount = responses.stream()
                .filter(r -> r.getStatusCode().value() == 402 && r.getBody() != null
                        && r.getBody().contains("\"PAYMENT_FAILED\""))
                .count();
        long conflictCount = responses.stream()
                .filter(r -> r.getStatusCode().value() == 409 && r.getBody() != null
                        && r.getBody().contains("\"NOT_ENOUGH_SEATS\""))
                .count();

        assertThat(createdCount).isEqualTo(5);
        assertThat(createdCount + paymentFailedCount + conflictCount).isEqualTo(requests.size());

        int finalSeats = getAvailableSeats(showtimeId);
        int newlySold = countConfirmedQuantity(showtimeId);
        assertThat(finalSeats).isZero();
        assertThat(newlySold).isEqualTo(10);
        assertThat(finalSeats + newlySold).isEqualTo(10);
        assertThat(countConfirmedWithoutPaymentRef(showtimeId)).isZero();
    }

    private List<ResponseEntity<String>> runConcurrently(List<CreateBookingRequest> requests) throws Exception {
        int n = requests.size();
        ExecutorService executor = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Callable<ResponseEntity<String>>> tasks = new ArrayList<>(n);
            for (CreateBookingRequest req : requests) {
                tasks.add(() -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    return restTemplate.postForEntity("/api/bookings", req, String.class);
                });
            }
            List<Future<ResponseEntity<String>>> futures = new ArrayList<>(n);
            for (Callable<ResponseEntity<String>> task : tasks) {
                futures.add(executor.submit(task));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<ResponseEntity<String>> results = new ArrayList<>(n);
            for (Future<ResponseEntity<String>> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    private int getAvailableSeats(long showtimeId) {
        Integer seats = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = ?", Integer.class, showtimeId);
        return seats == null ? -1 : seats;
    }

    private int countConfirmedQuantity(long showtimeId) {
        Integer total = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(quantity), 0) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED'",
                Integer.class, showtimeId);
        return total == null ? 0 : total;
    }

    private int countConfirmedWithoutPaymentRef(long showtimeId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED' "
                        + "AND (payment_ref IS NULL OR TRIM(payment_ref) = '')",
                Integer.class, showtimeId);
        return count == null ? 0 : count;
    }
}
