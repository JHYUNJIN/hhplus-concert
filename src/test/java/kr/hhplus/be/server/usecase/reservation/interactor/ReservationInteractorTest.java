package kr.hhplus.be.server.usecase.reservation.interactor;

import kr.hhplus.be.server.common.event.EventPublisher;
import kr.hhplus.be.server.common.exception.CustomException;
import kr.hhplus.be.server.common.exception.ErrorCode;
import kr.hhplus.be.server.concert.domain.ConcertDate;
import kr.hhplus.be.server.concert.domain.Seat;
import kr.hhplus.be.server.concert.domain.enums.SeatGrade;
import kr.hhplus.be.server.concert.domain.enums.SeatStatus;
import kr.hhplus.be.server.payment.domain.Payment;
import kr.hhplus.be.server.payment.domain.enums.PaymentStatus;
import kr.hhplus.be.server.queue.domain.QueueToken;
import kr.hhplus.be.server.queue.port.out.QueueTokenRepository;
import kr.hhplus.be.server.reservation.domain.Reservation;
import kr.hhplus.be.server.reservation.domain.ReservationCreatedEvent;
import kr.hhplus.be.server.reservation.domain.enums.ReservationStatus;
import kr.hhplus.be.server.reservation.port.in.ReserveSeatResult;
import kr.hhplus.be.server.reservation.port.in.dto.CreateReservationResult;
import kr.hhplus.be.server.reservation.port.in.dto.ReserveSeatCommand;
import kr.hhplus.be.server.reservation.port.out.SeatHoldRepository;
import kr.hhplus.be.server.reservation.usecase.CreateReservationManager;
import kr.hhplus.be.server.reservation.usecase.DistributedLockManager;
import kr.hhplus.be.server.reservation.usecase.ReservationInteractor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * ReservationInteractor는 토큰 검증, 좌석 선점 확인, 분산락, 예약 트랜잭션 위임, 이벤트 발행만 담당함.
 * 예약 세부 단계(콘서트, 날짜, 좌석 조회 및 저장)는 CreateReservationManagerTest에서 검증함.
 */
@ExtendWith(MockitoExtension.class)
class ReservationInteractorTest {

    @InjectMocks
    private ReservationInteractor reservationInteractor;

    @Mock
    private QueueTokenRepository queueTokenRepository;
    @Mock
    private SeatHoldRepository seatHoldRepository;
    @Mock
    private EventPublisher eventPublisher;
    @Mock
    private DistributedLockManager distributedLockManager;
    @Mock
    private CreateReservationManager createReservationManager;

    private UUID concertId;
    private UUID concertDateId;
    private UUID seatId;
    private UUID userId;
    private UUID queueTokenId;
    private ReserveSeatCommand command;
    private QueueToken queueToken;

    @BeforeEach
    void beforeEach() {
        concertId = UUID.randomUUID();
        concertDateId = UUID.randomUUID();
        seatId = UUID.randomUUID();
        userId = UUID.randomUUID();
        queueTokenId = UUID.randomUUID();

        command = new ReserveSeatCommand(concertId, concertDateId, seatId, queueTokenId.toString());
        queueToken = QueueToken.activeTokenOf(queueTokenId, userId, concertId, 1000000);
    }

    private void stubLockExecutesTransaction() throws Exception {
        when(distributedLockManager.executeWithLockHasReturn(anyString(), any()))
                .thenAnswer(invocation -> ((Callable<?>) invocation.getArgument(1)).call());
    }

    private CreateReservationResult createResult() {
        LocalDateTime now = LocalDateTime.now();
        UUID reservationId = UUID.randomUUID();
        Seat reservedSeat = new Seat(seatId, concertDateId, 10, BigDecimal.valueOf(100000), SeatGrade.VIP, SeatStatus.RESERVED, now, now);
        Reservation reservation = new Reservation(reservationId, userId, seatId, ReservationStatus.PENDING, now, now, now.plusMinutes(5));
        Payment payment = new Payment(UUID.randomUUID(), userId, reservationId, BigDecimal.valueOf(100000), PaymentStatus.PENDING, null, now, now);
        ConcertDate concertDate = ConcertDate.builder()
                .id(concertDateId)
                .concertId(concertId)
                .remainingSeatCount(49)
                .date(now.plusDays(7))
                .deadline(now.plusDays(5))
                .createdAt(now)
                .updatedAt(now)
                .availableSeatCount(49L)
                .version(0L)
                .build();
        return new CreateReservationResult(reservation, payment, reservedSeat, concertDate, userId);
    }

    @Test
    @DisplayName("콘서트_좌석_예약_성공")
    void reserveSeat_Success() throws Exception {
        CreateReservationResult created = createResult();

        stubLockExecutesTransaction();
        when(queueTokenRepository.findQueueTokenByTokenId(command.queueTokenId())).thenReturn(queueToken);
        when(seatHoldRepository.isHoldSeat(seatId, userId)).thenReturn(false);
        when(createReservationManager.processCreateReservation(command, queueToken)).thenReturn(created);

        ReserveSeatResult result = reservationInteractor.reserveSeat(command);

        verify(queueTokenRepository, times(1)).findQueueTokenByTokenId(command.queueTokenId());
        verify(seatHoldRepository, times(1)).isHoldSeat(seatId, userId);
        verify(distributedLockManager, times(1)).executeWithLockHasReturn(anyString(), any());
        verify(createReservationManager, times(1)).processCreateReservation(command, queueToken);
        verify(eventPublisher, times(1)).publish(any(ReservationCreatedEvent.class));

        assertThat(result).isNotNull();
    }

    @Test
    @DisplayName("콘서트_좌석_예약_실패_대기열토큰유효하지않음")
    void reserveSeat_Failure_InvalidQueueToken() throws Exception {
        QueueToken waitingToken = QueueToken.waitingTokenOf(queueTokenId, userId, concertId, 10, 300L);
        when(queueTokenRepository.findQueueTokenByTokenId(command.queueTokenId())).thenReturn(waitingToken);

        CustomException customException = assertThrows(CustomException.class,
                () -> reservationInteractor.reserveSeat(command));

        verify(seatHoldRepository, never()).isHoldSeat(any(), any());
        verify(distributedLockManager, never()).executeWithLockHasReturn(anyString(), any());
        verify(createReservationManager, never()).processCreateReservation(any(), any());
        verify(eventPublisher, never()).publish(any(ReservationCreatedEvent.class));

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.INVALID_QUEUE_TOKEN);
    }

    @Test
    @DisplayName("콘서트_좌석_예약_실패_이미예약된좌석")
    void reserveSeat_Failure_AlreadyHeldSeat() throws Exception {
        when(queueTokenRepository.findQueueTokenByTokenId(command.queueTokenId())).thenReturn(queueToken);
        when(seatHoldRepository.isHoldSeat(seatId, userId)).thenReturn(true);

        CustomException customException = assertThrows(CustomException.class,
                () -> reservationInteractor.reserveSeat(command));

        verify(distributedLockManager, never()).executeWithLockHasReturn(anyString(), any());
        verify(createReservationManager, never()).processCreateReservation(any(), any());
        verify(eventPublisher, never()).publish(any(ReservationCreatedEvent.class));

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.ALREADY_RESERVED_SEAT);
    }

    @Test
    @DisplayName("콘서트_좌석_예약_실패_좌석락획득실패")
    void reserveSeat_Failure_LockConflict() throws Exception {
        when(queueTokenRepository.findQueueTokenByTokenId(command.queueTokenId())).thenReturn(queueToken);
        when(seatHoldRepository.isHoldSeat(seatId, userId)).thenReturn(false);
        when(distributedLockManager.executeWithLockHasReturn(anyString(), any()))
                .thenThrow(new CustomException(ErrorCode.LOCK_CONFLICT));

        CustomException customException = assertThrows(CustomException.class,
                () -> reservationInteractor.reserveSeat(command));

        verify(createReservationManager, never()).processCreateReservation(any(), any());
        verify(eventPublisher, never()).publish(any(ReservationCreatedEvent.class));

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.LOCK_CONFLICT);
    }

    @Test
    @DisplayName("콘서트_좌석_예약_실패_예약트랜잭션CustomException전달")
    void reserveSeat_Failure_ManagerCustomException() throws Exception {
        stubLockExecutesTransaction();
        when(queueTokenRepository.findQueueTokenByTokenId(command.queueTokenId())).thenReturn(queueToken);
        when(seatHoldRepository.isHoldSeat(seatId, userId)).thenReturn(false);
        when(createReservationManager.processCreateReservation(command, queueToken))
                .thenThrow(new CustomException(ErrorCode.CONCERT_NOT_FOUND));

        CustomException customException = assertThrows(CustomException.class,
                () -> reservationInteractor.reserveSeat(command));

        verify(eventPublisher, never()).publish(any(ReservationCreatedEvent.class));

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.CONCERT_NOT_FOUND);
    }

    @Test
    @DisplayName("콘서트_좌석_예약_실패_예상치못한예외는RuntimeException으로변환")
    void reserveSeat_Failure_UnexpectedException() throws Exception {
        when(queueTokenRepository.findQueueTokenByTokenId(command.queueTokenId())).thenReturn(queueToken);
        when(seatHoldRepository.isHoldSeat(seatId, userId)).thenReturn(false);
        when(distributedLockManager.executeWithLockHasReturn(anyString(), any()))
                .thenThrow(new IllegalStateException("unexpected"));

        RuntimeException exception = assertThrows(RuntimeException.class,
                () -> reservationInteractor.reserveSeat(command));

        verify(eventPublisher, never()).publish(any(ReservationCreatedEvent.class));

        assertThat(exception).isNotInstanceOf(CustomException.class);
        assertThat(exception.getCause()).isInstanceOf(IllegalStateException.class);
    }
}
