package kr.hhplus.be.server.usecase.payment.interactor;

import kr.hhplus.be.server.common.event.EventPublisher;
import kr.hhplus.be.server.common.exception.CustomException;
import kr.hhplus.be.server.common.exception.ErrorCode;
import kr.hhplus.be.server.concert.domain.Seat;
import kr.hhplus.be.server.concert.domain.enums.SeatGrade;
import kr.hhplus.be.server.concert.domain.enums.SeatStatus;
import kr.hhplus.be.server.payment.domain.Payment;
import kr.hhplus.be.server.payment.domain.PaymentSuccessEvent;
import kr.hhplus.be.server.payment.domain.enums.PaymentStatus;
import kr.hhplus.be.server.payment.port.in.dto.PaymentCommand;
import kr.hhplus.be.server.payment.port.in.dto.PaymentResult;
import kr.hhplus.be.server.payment.port.in.dto.PaymentTransactionResult;
import kr.hhplus.be.server.payment.port.out.PaymentAnalyticsPublisher;
import kr.hhplus.be.server.payment.usecase.PaymentInteractor;
import kr.hhplus.be.server.payment.usecase.PaymentManager;
import kr.hhplus.be.server.queue.adapter.out.persistence.QueueTokenManager;
import kr.hhplus.be.server.queue.domain.QueueToken;
import kr.hhplus.be.server.reservation.domain.Reservation;
import kr.hhplus.be.server.reservation.domain.enums.ReservationStatus;
import kr.hhplus.be.server.reservation.usecase.DistributedLockManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * PaymentInteractor는 토큰 검증, 분산락, 결제 트랜잭션 위임, 이벤트 발행만 담당함.
 * 결제 세부 단계(예약, 결제, 좌석 조회 등)는 PaymentManagerTest에서 검증함.
 */
@ExtendWith(MockitoExtension.class)
class PaymentInteractorTest {

    @InjectMocks
    private PaymentInteractor paymentInteractor;

    @Mock
    private EventPublisher eventPublisher;
    @Mock
    private PaymentAnalyticsPublisher paymentAnalyticsPublisher;
    @Mock
    private PaymentManager paymentManager;
    @Mock
    private QueueTokenManager queueTokenManager;
    @Mock
    private DistributedLockManager distributedLockManager;

    private UUID reservationId;
    private UUID queueTokenId;
    private UUID userId;
    private UUID concertId;
    private UUID seatId;
    private UUID paymentId;
    private UUID concertDateId;
    private PaymentCommand paymentCommand;
    private QueueToken queueToken;

    @BeforeEach
    void beforeEach() {
        reservationId = UUID.randomUUID();
        queueTokenId = UUID.randomUUID();
        userId = UUID.randomUUID();
        concertId = UUID.randomUUID();
        seatId = UUID.randomUUID();
        paymentId = UUID.randomUUID();
        concertDateId = UUID.randomUUID();

        paymentCommand = new PaymentCommand(reservationId, queueTokenId.toString());
        queueToken = QueueToken.activeTokenOf(queueTokenId, userId, concertId, 1000000);
    }

    // 분산락 매니저가 락 안의 로직을 그대로 실행하도록 설정
    private void stubLockExecutesTransaction() throws Exception {
        when(distributedLockManager.executeWithLockHasReturn(anyString(), any()))
                .thenAnswer(invocation -> ((Callable<?>) invocation.getArgument(1)).call());
    }

    @Test
    @DisplayName("결제_성공")
    void payment_Success() throws Exception {
        LocalDateTime now = LocalDateTime.now();
        PaymentTransactionResult transactionResult = new PaymentTransactionResult(
                new Payment(paymentId, userId, reservationId, BigDecimal.valueOf(10000), PaymentStatus.SUCCESS, null, now, now),
                new Reservation(reservationId, userId, seatId, ReservationStatus.SUCCESS, now, now, now.plusMinutes(5)),
                new Seat(seatId, concertDateId, 10, BigDecimal.valueOf(10000), SeatGrade.VIP, SeatStatus.ASSIGNED, now, now),
                userId,
                queueToken);

        stubLockExecutesTransaction();
        when(queueTokenManager.getQueueToken(paymentCommand.queueTokenId())).thenReturn(queueToken);
        when(paymentManager.processPayment(paymentCommand, queueToken)).thenReturn(transactionResult);

        PaymentResult result = paymentInteractor.payment(paymentCommand);

        verify(queueTokenManager, times(1)).getQueueToken(paymentCommand.queueTokenId());
        verify(distributedLockManager, times(2)).executeWithLockHasReturn(anyString(), any()); // 유저 락, 예약 락
        verify(paymentManager, times(1)).processPayment(paymentCommand, queueToken);
        verify(eventPublisher, times(1)).publish(any(PaymentSuccessEvent.class));
        verify(paymentAnalyticsPublisher, times(1)).publishPaymentSuccess(eq(transactionResult), any(Instant.class));

        assertThat(result.payment().status()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(result.reservation().status()).isEqualTo(ReservationStatus.SUCCESS);
        assertThat(result.seat().status()).isEqualTo(SeatStatus.ASSIGNED);
        assertThat(result.userId()).isEqualTo(userId);
    }

    @Test
    @DisplayName("결제_실패_대기열토큰유효하지않음")
    void payment_Failure_InvalidQueueToken() throws Exception {
        QueueToken waitingToken = QueueToken.waitingTokenOf(queueTokenId, userId, concertId, 10, 300L);

        when(queueTokenManager.getQueueToken(paymentCommand.queueTokenId())).thenReturn(waitingToken);

        CustomException customException = assertThrows(CustomException.class,
                () -> paymentInteractor.payment(paymentCommand));

        verify(queueTokenManager, times(1)).getQueueToken(paymentCommand.queueTokenId());
        verify(distributedLockManager, never()).executeWithLockHasReturn(anyString(), any());
        verify(paymentManager, never()).processPayment(any(), any());
        verify(eventPublisher, never()).publish(any(PaymentSuccessEvent.class));
        verify(paymentAnalyticsPublisher, never()).publishPaymentSuccess(any(), any());

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.INVALID_QUEUE_TOKEN);
    }

    @Test
    @DisplayName("결제_실패_토큰없음")
    void payment_Failure_QueueTokenNotFound() throws Exception {
        when(queueTokenManager.getQueueToken(paymentCommand.queueTokenId())).thenReturn(null);

        CustomException customException = assertThrows(CustomException.class,
                () -> paymentInteractor.payment(paymentCommand));

        verify(paymentManager, never()).processPayment(any(), any());
        verify(eventPublisher, never()).publish(any(PaymentSuccessEvent.class));
        verify(paymentAnalyticsPublisher, never()).publishPaymentSuccess(any(), any());

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.INVALID_QUEUE_TOKEN);
    }

    @Test
    @DisplayName("결제_실패_결제트랜잭션예외시_성공이벤트발행안함")
    void payment_Failure_ManagerThrows() throws Exception {
        stubLockExecutesTransaction();
        when(queueTokenManager.getQueueToken(paymentCommand.queueTokenId())).thenReturn(queueToken);
        when(paymentManager.processPayment(paymentCommand, queueToken))
                .thenThrow(new CustomException(ErrorCode.INSUFFICIENT_BALANCE));

        CustomException customException = assertThrows(CustomException.class,
                () -> paymentInteractor.payment(paymentCommand));

        verify(eventPublisher, never()).publish(any(PaymentSuccessEvent.class));
        verify(paymentAnalyticsPublisher, never()).publishPaymentSuccess(any(), any());

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_BALANCE);
    }
}
