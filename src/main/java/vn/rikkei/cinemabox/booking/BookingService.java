package vn.rikkei.cinemabox.booking;

import java.util.concurrent.locks.ReentrantLock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.rikkei.cinemabox.common.ResourceNotFoundException;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.payment.PaymentFailedException;
import vn.rikkei.cinemabox.payment.PaymentGateway;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

@Service
public class BookingService {

    private static final int LOCK_STRIPES = 256;
    private static final String GOLD_MEMBER_LEVEL = "GOLD";
    private static final String STATUS_CONFIRMED = "CONFIRMED";

    private final BookingRepository bookingRepository;
    private final CustomerRepository customerRepository;
    private final ShowtimeRepository showtimeRepository;
    private final PaymentGateway paymentGateway;
    private final TransactionTemplate transactionTemplate;
    private final ReentrantLock[] showtimeLocks;

    public BookingService(
            BookingRepository bookingRepository,
            CustomerRepository customerRepository,
            ShowtimeRepository showtimeRepository,
            PaymentGateway paymentGateway,
            PlatformTransactionManager transactionManager) {
        this.bookingRepository = bookingRepository;
        this.customerRepository = customerRepository;
        this.showtimeRepository = showtimeRepository;
        this.paymentGateway = paymentGateway;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.showtimeLocks = new ReentrantLock[LOCK_STRIPES];
        for (int i = 0; i < LOCK_STRIPES; i++) {
            this.showtimeLocks[i] = new ReentrantLock(true);
        }
    }

    @Transactional(readOnly = true)
    public BookingDetailResponse getById(Long id) {
        Booking booking = bookingRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy vé id=" + id));
        return BookingDetailResponse.from(booking);
    }

    public BookingResponse createBooking(CreateBookingRequest request) {
        ReentrantLock lock = showtimeLocks[Math.floorMod(request.showtimeId().hashCode(), LOCK_STRIPES)];
        lock.lock();
        try {
            return transactionTemplate.execute(status -> createBookingInTransaction(request));
        } finally {
            lock.unlock();
        }
    }

    private BookingResponse createBookingInTransaction(CreateBookingRequest request) {
        Customer customer = customerRepository.findById(request.customerId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy khách hàng id=" + request.customerId()));

        Showtime showtime = showtimeRepository.findByIdForUpdate(request.showtimeId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy suất chiếu id=" + request.showtimeId()));

        int quantity = request.quantity();
        if (showtime.getAvailableSeats() < quantity) {
            throw new NotEnoughSeatsException(
                    "Suất chiếu id=" + showtime.getId() + " chỉ còn " + showtime.getAvailableSeats()
                            + " ghế, không đủ cho " + quantity + " vé");
        }

        long totalAmount = calculateTotalAmount(showtime.getPrice(), quantity, customer.getMemberLevel());

        String paymentRef = paymentGateway.charge(customer.getId(), totalAmount);
        if (paymentRef == null || paymentRef.isBlank()) {
            throw new PaymentFailedException("Cổng thanh toán không trả về mã giao dịch");
        }

        showtime.setAvailableSeats(showtime.getAvailableSeats() - quantity);
        showtimeRepository.save(showtime);

        Booking booking = new Booking();
        booking.setCustomer(customer);
        booking.setShowtime(showtime);
        booking.setQuantity(quantity);
        booking.setTotalAmount(totalAmount);
        booking.setStatus(STATUS_CONFIRMED);
        booking.setPaymentRef(paymentRef);

        Booking saved = bookingRepository.saveAndFlush(booking);
        return BookingResponse.from(saved);
    }

    static long calculateTotalAmount(long price, int quantity, String memberLevel) {
        long rawAmount = price * (long) quantity;
        if (GOLD_MEMBER_LEVEL.equalsIgnoreCase(memberLevel)) {
            return (rawAmount * 85L) / 100L;
        }
        return rawAmount;
    }
}
