package kr.hhplus.be.server.usecase.payment.manager;

import kr.hhplus.be.server.common.event.EventPublisher;
import kr.hhplus.be.server.common.exception.CustomException;
import kr.hhplus.be.server.common.exception.ErrorCode;
import kr.hhplus.be.server.concert.domain.ConcertDate;
import kr.hhplus.be.server.concert.domain.Seat;
import kr.hhplus.be.server.concert.domain.enums.SeatGrade;
import kr.hhplus.be.server.concert.domain.enums.SeatStatus;
import kr.hhplus.be.server.concert.port.out.ConcertDateRepository;
import kr.hhplus.be.server.concert.port.out.SeatRepository;
import kr.hhplus.be.server.external.UserApiClient;
import kr.hhplus.be.server.payment.domain.Payment;
import kr.hhplus.be.server.payment.domain.PaymentFailedEvent;
import kr.hhplus.be.server.payment.domain.enums.PaymentStatus;
import kr.hhplus.be.server.payment.port.in.dto.PaymentCommand;
import kr.hhplus.be.server.payment.port.in.dto.PaymentDomainResult;
import kr.hhplus.be.server.payment.port.in.dto.PaymentTransactionResult;
import kr.hhplus.be.server.payment.port.out.PaymentRepository;
import kr.hhplus.be.server.payment.usecase.PaymentDomainService;
import kr.hhplus.be.server.payment.usecase.PaymentManager;
import kr.hhplus.be.server.queue.domain.QueueToken;
import kr.hhplus.be.server.queue.port.out.QueueTokenRepository;
import kr.hhplus.be.server.reservation.domain.Reservation;
import kr.hhplus.be.server.reservation.domain.enums.ReservationStatus;
import kr.hhplus.be.server.reservation.port.out.ReservationRepository;
import kr.hhplus.be.server.reservation.port.out.SeatHoldRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentManagerTest {

    @InjectMocks
    private PaymentManager paymentManager;

    @Mock
    private QueueTokenRepository queueTokenRepository;
    @Mock
    private ReservationRepository reservationRepository;
    @Mock
    private UserApiClient userApiClient;
    @Mock
    private SeatRepository seatRepository;
    @Mock
    private PaymentRepository paymentRepository;
    @Mock
    private ConcertDateRepository concertDateRepository;
    @Mock
    private SeatHoldRepository seatHoldRepository;
    @Mock
    private PaymentDomainService paymentDomainService;
    @Mock
    private EventPublisher eventPublisher;

    private UUID reservationId;
    private UUID queueTokenId;
    private UUID userId;
    private UUID concertId;
    private UUID seatId;
    private UUID paymentId;
    private UUID concertDateId;
    private BigDecimal userBalance;
    private PaymentCommand paymentCommand;
    private QueueToken queueToken;
    private Reservation reservation;
    private Payment payment;
    private Seat seat;
    private ConcertDate concertDate;

    @BeforeEach
    void beforeEach() {
        reservationId = UUID.randomUUID();
        queueTokenId = UUID.randomUUID();
        userId = UUID.randomUUID();
        concertId = UUID.randomUUID();
        seatId = UUID.randomUUID();
        paymentId = UUID.randomUUID();
        concertDateId = UUID.randomUUID();
        userBalance = BigDecimal.valueOf(100000);

        LocalDateTime now = LocalDateTime.now();
        paymentCommand = new PaymentCommand(reservationId, queueTokenId.toString());
        queueToken = QueueToken.activeTokenOf(queueTokenId, userId, concertId, 1000000);
        reservation = new Reservation(reservationId, userId, seatId, ReservationStatus.PENDING, now, now, now.plusMinutes(5));
        payment = new Payment(paymentId, userId, reservationId, BigDecimal.valueOf(10000), PaymentStatus.PENDING, null, now, now);
        seat = new Seat(seatId, concertDateId, 10, BigDecimal.valueOf(10000), SeatGrade.VIP, SeatStatus.RESERVED, now, now);
        concertDate = ConcertDate.builder()
                .id(concertDateId)
                .concertId(concertId)
                .date(now.plusDays(7))
                .deadline(now.plusDays(5))
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    // 사용자 잔액 조회는 항상 가장 먼저 호출됨
    private void stubUserBalance() {
        when(userApiClient.getUserBalance(userId)).thenReturn(Mono.just(userBalance));
    }

    @Test
    @DisplayName("결제_성공")
    void processPayment_Success() throws Exception {
        LocalDateTime now = LocalDateTime.now();
        Payment successPayment = new Payment(paymentId, userId, reservationId, BigDecimal.valueOf(10000),
                PaymentStatus.SUCCESS, null, now, now);
        Reservation successReservation = new Reservation(reservationId, userId, seatId, ReservationStatus.SUCCESS, now, now, now.plusMinutes(5));
        Seat successSeat = new Seat(seatId, concertDateId, 10, BigDecimal.valueOf(10000), SeatGrade.VIP, SeatStatus.ASSIGNED, now, now);
        PaymentDomainResult domainResult = new PaymentDomainResult(queueToken, userId, successReservation, successPayment, successSeat);

        stubUserBalance();
        when(reservationRepository.findById(reservationId)).thenReturn(Optional.of(reservation));
        when(seatRepository.findById(seatId)).thenReturn(Optional.of(seat));
        when(paymentRepository.findByReservationId(reservationId)).thenReturn(Optional.of(payment));
        when(concertDateRepository.findById(concertDateId)).thenReturn(Optional.of(concertDate));
        when(seatHoldRepository.isHoldSeat(seatId, userId)).thenReturn(true);
        when(paymentRepository.updateStatusIfExpected(paymentId, PaymentStatus.PROCESSING, PaymentStatus.PENDING)).thenReturn(1);
        when(paymentRepository.updateStatusIfExpected(paymentId, PaymentStatus.SUCCESS, PaymentStatus.PROCESSING)).thenReturn(1);
        when(paymentDomainService.processPayment(eq(reservation), any(Payment.class), eq(seat), eq(userId), eq(userBalance), eq(queueToken)))
                .thenReturn(domainResult);
        when(paymentRepository.save(successPayment)).thenReturn(successPayment);
        when(userApiClient.useUserBalance(userId, successPayment.amount())).thenReturn(Mono.just(BigDecimal.valueOf(90000)));
        when(reservationRepository.save(successReservation)).thenReturn(successReservation);
        when(seatRepository.save(successSeat)).thenReturn(successSeat);

        PaymentTransactionResult result = paymentManager.processPayment(paymentCommand, queueToken);

        verify(userApiClient, times(1)).useUserBalance(userId, successPayment.amount()); // 유저 서비스에서 잔액 차감
        verify(paymentRepository, times(1)).save(successPayment);
        verify(reservationRepository, times(1)).save(successReservation);
        verify(seatRepository, times(1)).save(successSeat);
        verify(eventPublisher, never()).publish(any(PaymentFailedEvent.class));

        assertThat(result.payment().status()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(result.reservation().status()).isEqualTo(ReservationStatus.SUCCESS);
        assertThat(result.seat().status()).isEqualTo(SeatStatus.ASSIGNED);
        assertThat(result.userId()).isEqualTo(userId);
    }

    @Test
    @DisplayName("결제_실패_예약정보찾지못함")
    void processPayment_Failure_ReservationNotFound() {
        stubUserBalance();
        when(reservationRepository.findById(reservationId)).thenReturn(Optional.empty());

        CustomException customException = assertThrows(CustomException.class,
                () -> paymentManager.processPayment(paymentCommand, queueToken));

        verify(seatRepository, never()).findById(any());
        verify(paymentRepository, never()).findByReservationId(any());
        verify(paymentDomainService, never()).processPayment(any(), any(), any(), any(), any(), any());
        verify(eventPublisher, never()).publish(any(PaymentFailedEvent.class));

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.RESERVATION_NOT_FOUND);
    }

    @Test
    @DisplayName("결제_실패_좌석정보찾지못함")
    void processPayment_Failure_SeatNotFound() {
        stubUserBalance();
        when(reservationRepository.findById(reservationId)).thenReturn(Optional.of(reservation));
        when(seatRepository.findById(seatId)).thenReturn(Optional.empty());

        CustomException customException = assertThrows(CustomException.class,
                () -> paymentManager.processPayment(paymentCommand, queueToken));

        verify(paymentRepository, never()).findByReservationId(any());
        verify(paymentDomainService, never()).processPayment(any(), any(), any(), any(), any(), any());
        verify(eventPublisher, never()).publish(any(PaymentFailedEvent.class));

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.SEAT_NOT_FOUND);
    }

    @Test
    @DisplayName("결제_실패_결제정보찾지못함")
    void processPayment_Failure_PaymentNotFound() {
        stubUserBalance();
        when(reservationRepository.findById(reservationId)).thenReturn(Optional.of(reservation));
        when(seatRepository.findById(seatId)).thenReturn(Optional.of(seat));
        when(paymentRepository.findByReservationId(reservationId)).thenReturn(Optional.empty());

        CustomException customException = assertThrows(CustomException.class,
                () -> paymentManager.processPayment(paymentCommand, queueToken));

        verify(concertDateRepository, never()).findById(any());
        verify(paymentDomainService, never()).processPayment(any(), any(), any(), any(), any(), any());
        verify(eventPublisher, never()).publish(any(PaymentFailedEvent.class));

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.PAYMENT_NOT_FOUND);
    }

    @Test
    @DisplayName("결제_실패_콘서트날짜찾지못함")
    void processPayment_Failure_ConcertDateNotFound() {
        stubUserBalance();
        when(reservationRepository.findById(reservationId)).thenReturn(Optional.of(reservation));
        when(seatRepository.findById(seatId)).thenReturn(Optional.of(seat));
        when(paymentRepository.findByReservationId(reservationId)).thenReturn(Optional.of(payment));
        when(concertDateRepository.findById(concertDateId)).thenReturn(Optional.empty());

        CustomException customException = assertThrows(CustomException.class,
                () -> paymentManager.processPayment(paymentCommand, queueToken));

        verify(seatHoldRepository, never()).isHoldSeat(any(), any());
        verify(paymentDomainService, never()).processPayment(any(), any(), any(), any(), any(), any());
        verify(eventPublisher, never()).publish(any(PaymentFailedEvent.class));

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.CONCERT_DATE_NOT_FOUND);
    }

    @Test
    @DisplayName("결제_실패_임시배정끝남")
    void processPayment_Failure_ExpiredSeatHold() {
        stubUserBalance();
        when(reservationRepository.findById(reservationId)).thenReturn(Optional.of(reservation));
        when(seatRepository.findById(seatId)).thenReturn(Optional.of(seat));
        when(paymentRepository.findByReservationId(reservationId)).thenReturn(Optional.of(payment));
        when(concertDateRepository.findById(concertDateId)).thenReturn(Optional.of(concertDate));
        when(seatHoldRepository.isHoldSeat(seatId, userId)).thenReturn(false);

        CustomException customException = assertThrows(CustomException.class,
                () -> paymentManager.processPayment(paymentCommand, queueToken));

        verify(paymentRepository, never()).updateStatusIfExpected(any(), any(), any());
        verify(paymentDomainService, never()).processPayment(any(), any(), any(), any(), any(), any());
        verify(userApiClient, never()).useUserBalance(any(), any());

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.SEAT_NOT_HOLD);
    }

    @Test
    @DisplayName("결제_실패_이미처리중(낙관적락선점실패)")
    void processPayment_Failure_AlreadyProcessed() {
        stubUserBalance();
        when(reservationRepository.findById(reservationId)).thenReturn(Optional.of(reservation));
        when(seatRepository.findById(seatId)).thenReturn(Optional.of(seat));
        when(paymentRepository.findByReservationId(reservationId)).thenReturn(Optional.of(payment));
        when(concertDateRepository.findById(concertDateId)).thenReturn(Optional.of(concertDate));
        when(seatHoldRepository.isHoldSeat(seatId, userId)).thenReturn(true);
        when(paymentRepository.updateStatusIfExpected(paymentId, PaymentStatus.PROCESSING, PaymentStatus.PENDING)).thenReturn(0);

        CustomException customException = assertThrows(CustomException.class,
                () -> paymentManager.processPayment(paymentCommand, queueToken));

        verify(paymentDomainService, never()).processPayment(any(), any(), any(), any(), any(), any());
        verify(userApiClient, never()).useUserBalance(any(), any());
        verify(eventPublisher, times(1)).publish(any(PaymentFailedEvent.class)); // 보상 처리를 위해 실패 이벤트 발행

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.ALREADY_PROCESSED);
    }

    @Test
    @DisplayName("결제_실패_잔액부족")
    void processPayment_Failure_InsufficientBalance() {
        stubUserBalance();
        when(reservationRepository.findById(reservationId)).thenReturn(Optional.of(reservation));
        when(seatRepository.findById(seatId)).thenReturn(Optional.of(seat));
        when(paymentRepository.findByReservationId(reservationId)).thenReturn(Optional.of(payment));
        when(concertDateRepository.findById(concertDateId)).thenReturn(Optional.of(concertDate));
        when(seatHoldRepository.isHoldSeat(seatId, userId)).thenReturn(true);
        when(paymentRepository.updateStatusIfExpected(paymentId, PaymentStatus.PROCESSING, PaymentStatus.PENDING)).thenReturn(1);
        when(paymentDomainService.processPayment(eq(reservation), any(Payment.class), eq(seat), eq(userId), eq(userBalance), eq(queueToken)))
                .thenThrow(new CustomException(ErrorCode.INSUFFICIENT_BALANCE));

        CustomException customException = assertThrows(CustomException.class,
                () -> paymentManager.processPayment(paymentCommand, queueToken));

        verify(paymentRepository, never()).save(any());
        verify(userApiClient, never()).useUserBalance(any(), any());
        verify(eventPublisher, times(1)).publish(any(PaymentFailedEvent.class));

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_BALANCE);
    }
}
