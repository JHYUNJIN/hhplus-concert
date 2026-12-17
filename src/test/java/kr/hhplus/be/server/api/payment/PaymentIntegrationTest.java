package kr.hhplus.be.server.api.payment;

import kr.hhplus.be.server.api.TestDataFactory;
import kr.hhplus.be.server.common.exception.ErrorCode;
import kr.hhplus.be.server.concert.domain.Concert;
import kr.hhplus.be.server.concert.port.out.ConcertRepository;
import kr.hhplus.be.server.concert.domain.ConcertDate;
import kr.hhplus.be.server.concert.port.out.ConcertDateRepository;
import kr.hhplus.be.server.payment.domain.Payment;
import kr.hhplus.be.server.payment.port.out.PaymentRepository;
import kr.hhplus.be.server.payment.domain.enums.PaymentStatus;
import kr.hhplus.be.server.queue.domain.QueueStatus;
import kr.hhplus.be.server.queue.domain.QueueToken;
import kr.hhplus.be.server.queue.port.out.QueueTokenRepository;
import kr.hhplus.be.server.reservation.domain.Reservation;
import kr.hhplus.be.server.reservation.port.out.ReservationRepository;
import kr.hhplus.be.server.reservation.domain.enums.ReservationStatus;
import kr.hhplus.be.server.concert.domain.Seat;
import kr.hhplus.be.server.reservation.port.out.SeatHoldRepository;
import kr.hhplus.be.server.concert.port.out.SeatRepository;
import kr.hhplus.be.server.concert.domain.enums.SeatStatus;
import kr.hhplus.be.server.common.exception.CustomException;
import kr.hhplus.be.server.external.UserApiClient;
import kr.hhplus.be.server.queue.adapter.out.persistence.RedisAtomicQueueTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import reactor.core.publisher.Mono;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.utility.TestcontainersConfiguration;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class PaymentIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RedisTemplate<String, Object> redisTemplate;

    @Autowired
    private RedisAtomicQueueTokenRepository redisAtomicQueueTokenRepository;

    @Autowired
    private QueueTokenRepository queueTokenRepository;

    @Autowired
    private SeatHoldRepository seatHoldRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @MockBean
    private UserApiClient userApiClient; // user-service 호출은 목으로 대체

    @Autowired
    private SeatRepository seatRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private ConcertRepository concertRepository;

    @Autowired
    private ConcertDateRepository concertDateRepository;

    private UUID userId;
    private UUID concertId;
    private UUID concertDateId;
    private UUID seatId;
    private UUID reservationId;
    private UUID paymentId;
    private UUID activeTokenId;

    private Concert concert;
    private ConcertDate concertDate;
    private Seat seat;
    private Reservation reservation;
    private Payment payment;
    private QueueToken queueToken;

    @BeforeEach
    void beforeEach() {
        redisTemplate.getConnectionFactory().getConnection().flushAll();

        userId = UUID.randomUUID();
        when(userApiClient.getUserBalance(any())).thenReturn(Mono.just(TestDataFactory.INIT_USER_POINT));
        when(userApiClient.useUserBalance(any(), any())).thenReturn(Mono.just(TestDataFactory.INIT_USER_POINT));

        concert = TestDataFactory.createConcert();
        Concert savedConcert = concertRepository.save(concert);
        concertId = savedConcert.id();

        concertDate = TestDataFactory.createConcertDate(concertId);
        ConcertDate savedConcertDate = concertDateRepository.save(concertDate);
        concertDateId = savedConcertDate.id();

        seat = TestDataFactory.createSeat(concertDateId);
        Seat savedSeat = seatRepository.save(seat);
        seatId = savedSeat.id();

        reservation = TestDataFactory.createReservation(userId, seatId);
        Reservation savedReservation = reservationRepository.save(reservation);
        reservationId = savedReservation.id();

        payment = TestDataFactory.createPayment(userId, reservationId);
        Payment savedPayment = paymentRepository.save(payment);
        paymentId = savedPayment.id();

        // 큐 토큰 발급
        QueueToken queueToken = TestDataFactory.createQueueToken(userId, concertId);
        String issuedTokenIdString = redisAtomicQueueTokenRepository.issueTokenAtomic(userId, concertId, queueToken);
        activeTokenId = UUID.fromString(issuedTokenIdString);

        seatHoldRepository.hold(seatId, userId);
    }

    @Test
    @DisplayName("결제_성공")
    void payment_Success() throws Exception {
        mockMvc.perform(post("/api/v1/payments/{reservationId}", reservationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", activeTokenId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentId").exists())
                .andExpect(jsonPath("$.reservationId").value(reservationId.toString()))
                .andExpect(jsonPath("$.amount").value(50000))
                .andExpect(jsonPath("$.status").value(PaymentStatus.SUCCESS.toString()))
                .andReturn();


        Payment updatedPayment = paymentRepository.findByReservationId(reservationId).get();
        assertThat(updatedPayment.status()).isEqualTo(PaymentStatus.SUCCESS);

        Reservation updatedReservation = reservationRepository.findById(reservationId).get();
        assertThat(updatedReservation.status()).isEqualTo(ReservationStatus.SUCCESS);

        Seat updatedSeat = seatRepository.findById(seatId).get();
        assertThat(updatedSeat.status()).isEqualTo(SeatStatus.ASSIGNED);

        // 유저 서비스에 좌석 가격만큼 잔액 차감을 1번 요청했는지 확인
        verify(userApiClient, times(1)).useUserBalance(eq(userId), argThat(amount -> amount.compareTo(TestDataFactory.INIT_SEAT_PRICE) == 0));

//        assertThat(seatHoldRepository.hasHoldByUser(seatId, userId)).isFalse();

        // 대기열 토큰 만료와 좌석 홀드 해제는 payment.success 이벤트 컨슈머(PostPaymentRedisCleanupConsumer)가 비동기로 처리하므로
        // 이 테스트에서는 검증하지 않음
    }

    @Test
    @DisplayName("결제_실패_대기열토큰활성상태아님")
    void payment_Failure_InvalidQueueToken() throws Exception {
        UUID waitingTokenId = UUID.randomUUID();
        QueueToken waitingToken = QueueToken.waitingTokenOf(waitingTokenId, userId, concertId, 1, 300L);
        queueTokenRepository.save(waitingToken);

        mockMvc.perform(post("/api/v1/payments/{reservationId}", reservationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", waitingTokenId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_QUEUE_TOKEN.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.INVALID_QUEUE_TOKEN.getMessage()));

        Payment unchangedPayment = paymentRepository.findByReservationId(reservationId).get();
        assertThat(unchangedPayment.status()).isEqualTo(PaymentStatus.PENDING);
    }

    @Test
    @DisplayName("결제_실패_토큰없음")
    void payment_Failure_TokenNotFound() throws Exception {
        UUID nonExistentTokenId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/payments/{reservationId}", reservationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", nonExistentTokenId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_QUEUE_TOKEN.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.INVALID_QUEUE_TOKEN.getMessage()));
    }

    @Test
    @DisplayName("결제_실패_예약정보찾지못함")
    void payment_Failure_ReservationNotFound() throws Exception {
        UUID nonExistentReservationId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/payments/{reservationId}", nonExistentReservationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", activeTokenId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(ErrorCode.RESERVATION_NOT_FOUND.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.RESERVATION_NOT_FOUND.getMessage()));
    }

    @Test
    @DisplayName("결제_실패_결제정보찾지못함")
    void payment_Failure_PaymentNotFound() throws Exception {
        Reservation otherReservation = TestDataFactory.createReservation(userId, seatId);
        Reservation savedOtherReservation = reservationRepository.save(otherReservation);

        mockMvc.perform(post("/api/v1/payments/{reservationId}", savedOtherReservation.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", activeTokenId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(ErrorCode.PAYMENT_NOT_FOUND.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.PAYMENT_NOT_FOUND.getMessage()));
    }

    @Test
    @DisplayName("결제_실패_사용자잔액부족")
    void payment_Failure_InsufficientBalance() throws Exception {
        UUID poorUserId = UUID.randomUUID();
        when(userApiClient.getUserBalance(poorUserId)).thenReturn(Mono.just(TestDataFactory.INIT_POOR_USER_POINT));

        Reservation poorUserReservation = TestDataFactory.createReservation(poorUserId, seatId);
        Reservation savedPoorUserReservation = reservationRepository.save(poorUserReservation);

        Payment poorUserPayment = TestDataFactory.createPayment(poorUserId, savedPoorUserReservation.id());
        paymentRepository.save(poorUserPayment);

        // 큐 토큰 발급
        QueueToken poorUserToken = TestDataFactory.createQueueToken(poorUserId, concertId);
        String issuedTokenIdString = redisAtomicQueueTokenRepository.issueTokenAtomic(poorUserId, concertId, poorUserToken);
        activeTokenId = UUID.fromString(issuedTokenIdString);

        seatHoldRepository.hold(seatId, poorUserId);

        mockMvc.perform(post("/api/v1/payments/{reservationId}", savedPoorUserReservation.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", activeTokenId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.INSUFFICIENT_BALANCE.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.INSUFFICIENT_BALANCE.getMessage()));
    }

    @Test
    @DisplayName("결제_실패_좌석임시배정끝남")
    void payment_Failure_SeatNotHold() throws Exception {
        seatHoldRepository.deleteHold(seatId, userId);

        mockMvc.perform(post("/api/v1/payments/{reservationId}", reservationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", activeTokenId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(ErrorCode.SEAT_NOT_HOLD.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.SEAT_NOT_HOLD.getMessage()));
    }

    @Test
    @DisplayName("결제_실패_이미결제됨")
    void payment_Failure_AlreadyPaid() throws Exception {
        Payment existingPayment = paymentRepository.findByReservationId(reservationId).get();
        Payment paidPayment = existingPayment.success();
        paymentRepository.save(paidPayment);

        mockMvc.perform(post("/api/v1/payments/{reservationId}", reservationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", activeTokenId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.ALREADY_PROCESSED.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.ALREADY_PROCESSED.getMessage()));
    }

    @Test
    @DisplayName("결제_실패_유저정보찾지못함")
    void payment_Failure_UserNotFound() throws Exception {
        // 큐 토큰 발급
        UUID otherUserId = UUID.randomUUID();
        when(userApiClient.getUserBalance(otherUserId)).thenReturn(Mono.error(new CustomException(ErrorCode.USER_NOT_FOUND)));
        QueueToken otherUserToken = TestDataFactory.createQueueToken(otherUserId, concertId);
        String issuedTokenIdString = redisAtomicQueueTokenRepository.issueTokenAtomic(otherUserId, concertId, otherUserToken);
        UUID otherTokenId = UUID.fromString(issuedTokenIdString);

        Reservation otherReservation = TestDataFactory.createReservation(otherUserId, seatId);
        Reservation savedNonUserReservation = reservationRepository.save(otherReservation);

        Payment otherPayment = TestDataFactory.createPayment(otherUserId, savedNonUserReservation.id());
        paymentRepository.save(otherPayment);

        seatHoldRepository.hold(seatId, otherUserId);

        mockMvc.perform(post("/api/v1/payments/{reservationId}", savedNonUserReservation.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", otherTokenId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(ErrorCode.USER_NOT_FOUND.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.USER_NOT_FOUND.getMessage()));
    }

    @Test
    @DisplayName("결제_실패_좌석정보찾지못함")
    void payment_Failure_SeatNotFound() throws Exception {
        UUID otherSeatId = UUID.randomUUID();
        Reservation invalidSeatReservation = TestDataFactory.createReservation(userId, otherSeatId);
        Reservation savedInvalidSeatReservation = reservationRepository.save(invalidSeatReservation);

        Payment invalidSeatPayment = TestDataFactory.createPayment(otherSeatId, savedInvalidSeatReservation.id());
        paymentRepository.save(invalidSeatPayment);

        seatHoldRepository.hold(otherSeatId, userId);

        mockMvc.perform(post("/api/v1/payments/{reservationId}", savedInvalidSeatReservation.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", activeTokenId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(ErrorCode.SEAT_NOT_FOUND.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.SEAT_NOT_FOUND.getMessage()));
    }

    @Test
    @DisplayName("결제_실패_만료된토큰")
    void payment_Failure_cancelToken() throws Exception {
        UUID expiredTokenId = UUID.randomUUID();
        QueueToken expiredToken = QueueToken.builder()
                .tokenId(expiredTokenId)
                .userId(userId)
                .concertId(concertId)
                .status(QueueStatus.ACTIVE)
                .position(0)
                .issuedAt(LocalDateTime.now().minusHours(2))
                .enteredAt(LocalDateTime.now().minusHours(2))
                .expiresAt(LocalDateTime.now().minusHours(1)) // 1시간 전에 만료
                .build();
        queueTokenRepository.save(expiredToken);

        mockMvc.perform(post("/api/v1/payments/{reservationId}", reservationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", expiredTokenId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_QUEUE_TOKEN.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.INVALID_QUEUE_TOKEN.getMessage()));
    }

    @Test
    @DisplayName("결제_실패_0원결제")
    void payment_Failure_ZeroAmountPayment() throws Exception {
        Payment zeroPayment = Payment.builder()
                .id(paymentId)
                .userId(userId)
                .reservationId(reservationId)
                .amount(BigDecimal.ZERO)
                .status(PaymentStatus.PENDING)
                .build();
        paymentRepository.save(zeroPayment);

        mockMvc.perform(post("/api/v1/payments/{reservationId}", reservationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", activeTokenId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_PAYMENT_AMOUNT.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCode.INVALID_PAYMENT_AMOUNT.getMessage()));
    }
}



