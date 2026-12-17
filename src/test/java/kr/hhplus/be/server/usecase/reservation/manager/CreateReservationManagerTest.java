package kr.hhplus.be.server.usecase.reservation.manager;

import kr.hhplus.be.server.common.exception.CustomException;
import kr.hhplus.be.server.common.exception.ErrorCode;
import kr.hhplus.be.server.concert.domain.Concert;
import kr.hhplus.be.server.concert.domain.ConcertDate;
import kr.hhplus.be.server.concert.domain.Seat;
import kr.hhplus.be.server.concert.domain.enums.SeatGrade;
import kr.hhplus.be.server.concert.domain.enums.SeatStatus;
import kr.hhplus.be.server.concert.port.out.ConcertDateRepository;
import kr.hhplus.be.server.concert.port.out.ConcertRepository;
import kr.hhplus.be.server.concert.port.out.SeatRepository;
import kr.hhplus.be.server.payment.domain.Payment;
import kr.hhplus.be.server.payment.domain.enums.PaymentStatus;
import kr.hhplus.be.server.payment.port.out.PaymentRepository;
import kr.hhplus.be.server.queue.domain.QueueToken;
import kr.hhplus.be.server.queue.port.out.QueueTokenRepository;
import kr.hhplus.be.server.reservation.domain.Reservation;
import kr.hhplus.be.server.reservation.domain.enums.ReservationStatus;
import kr.hhplus.be.server.reservation.port.in.dto.CreateReservationResult;
import kr.hhplus.be.server.reservation.port.in.dto.ReservationDomainResult;
import kr.hhplus.be.server.reservation.port.in.dto.ReserveSeatCommand;
import kr.hhplus.be.server.reservation.port.out.ReservationRepository;
import kr.hhplus.be.server.reservation.usecase.CreateReservationManager;
import kr.hhplus.be.server.reservation.usecase.ReservationDomainService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CreateReservationManagerTest {

    @InjectMocks
    private CreateReservationManager createReservationManager;

    @Mock
    private ReservationRepository reservationRepository;
    @Mock
    private QueueTokenRepository queueTokenRepository;
    @Mock
    private ConcertRepository concertRepository;
    @Mock
    private ConcertDateRepository concertDateRepository;
    @Mock
    private SeatRepository seatRepository;
    @Mock
    private PaymentRepository paymentRepository;
    @Mock
    private ReservationDomainService reservationDomainService;

    private UUID concertId;
    private UUID concertDateId;
    private UUID seatId;
    private UUID userId;
    private UUID queueTokenId;
    private UUID reservationId;
    private ReserveSeatCommand command;
    private QueueToken queueToken;
    private Seat seat;
    private Seat reservedSeat;
    private Concert concert;
    private ConcertDate concertDate;
    private Reservation reservation;

    @BeforeEach
    void beforeEach() {
        LocalDateTime now = LocalDateTime.now();
        concertId = UUID.randomUUID();
        concertDateId = UUID.randomUUID();
        seatId = UUID.randomUUID();
        userId = UUID.randomUUID();
        queueTokenId = UUID.randomUUID();
        reservationId = UUID.randomUUID();

        command = new ReserveSeatCommand(concertId, concertDateId, seatId, queueTokenId.toString());
        queueToken = QueueToken.activeTokenOf(queueTokenId, userId, concertId, 1000000);
        seat = new Seat(seatId, concertDateId, 10, BigDecimal.valueOf(100000), SeatGrade.VIP, SeatStatus.AVAILABLE, now, now);
        reservedSeat = seat.reserve();
        concert = new Concert(concertId, "Concert Title", "Artist", now.minusDays(7), null, now, now);
        concertDate = ConcertDate.builder()
                .id(concertDateId)
                .concertId(concertId)
                .remainingSeatCount(50)
                .date(now.plusDays(7))
                .deadline(now.plusDays(5))
                .createdAt(now)
                .updatedAt(now)
                .availableSeatCount(50L)
                .version(0L)
                .build();
        reservation = new Reservation(reservationId, userId, seatId, ReservationStatus.PENDING, now, now, now.plusMinutes(5));
    }

    @Test
    @DisplayName("예약_생성_성공")
    void processCreateReservation_Success() throws CustomException {
        ConcertDate updatedConcertDate = concertDate.decreaseAvailableSeatCount();
        ReservationDomainResult domainResult = new ReservationDomainResult(reservedSeat, reservation, null, updatedConcertDate);
        Payment savedPayment = new Payment(UUID.randomUUID(), userId, reservationId, reservedSeat.price(), PaymentStatus.PENDING, null,
                LocalDateTime.now(), LocalDateTime.now());

        when(concertRepository.findById(concertId)).thenReturn(Optional.of(concert));
        when(concertDateRepository.findById(concertDateId)).thenReturn(Optional.of(concertDate));
        when(seatRepository.findBySeatIdAndConcertDateId(seatId, concertDateId)).thenReturn(Optional.of(seat));
        when(reservationDomainService.processReservation(concert, concertDate, seat, userId)).thenReturn(domainResult);
        when(seatRepository.save(reservedSeat)).thenReturn(reservedSeat);
        when(reservationRepository.save(reservation)).thenReturn(reservation);
        when(paymentRepository.save(any(Payment.class))).thenReturn(savedPayment);
        when(concertDateRepository.save(updatedConcertDate)).thenReturn(updatedConcertDate);

        CreateReservationResult result = createReservationManager.processCreateReservation(command, queueToken);

        verify(seatRepository, times(1)).save(reservedSeat);
        verify(reservationRepository, times(1)).save(reservation);
        verify(paymentRepository, times(1)).save(any(Payment.class));
        verify(concertDateRepository, times(1)).save(updatedConcertDate);

        assertThat(result.seat().status()).isEqualTo(SeatStatus.RESERVED);
        assertThat(result.reservation().status()).isEqualTo(ReservationStatus.PENDING);
        assertThat(result.payment().status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(result.userId()).isEqualTo(userId);
    }

    @Test
    @DisplayName("예약_생성_실패_콘서트못찾음")
    void processCreateReservation_Failure_ConcertNotFound() {
        when(concertRepository.findById(concertId)).thenReturn(Optional.empty());

        CustomException customException = assertThrows(CustomException.class,
                () -> createReservationManager.processCreateReservation(command, queueToken));

        verify(concertDateRepository, never()).findById(any());
        verify(seatRepository, never()).findBySeatIdAndConcertDateId(any(), any());
        verify(reservationDomainService, never()).processReservation(any(), any(), any(), any());

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.CONCERT_NOT_FOUND);
    }

    @Test
    @DisplayName("예약_생성_실패_콘서트날짜못찾음")
    void processCreateReservation_Failure_ConcertDateNotFound() {
        when(concertRepository.findById(concertId)).thenReturn(Optional.of(concert));
        when(concertDateRepository.findById(concertDateId)).thenReturn(Optional.empty());

        CustomException customException = assertThrows(CustomException.class,
                () -> createReservationManager.processCreateReservation(command, queueToken));

        verify(seatRepository, never()).findBySeatIdAndConcertDateId(any(), any());
        verify(reservationDomainService, never()).processReservation(any(), any(), any(), any());

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.CONCERT_DATE_NOT_FOUND);
    }

    @Test
    @DisplayName("예약_생성_실패_좌석못찾음")
    void processCreateReservation_Failure_SeatNotFound() {
        when(concertRepository.findById(concertId)).thenReturn(Optional.of(concert));
        when(concertDateRepository.findById(concertDateId)).thenReturn(Optional.of(concertDate));
        when(seatRepository.findBySeatIdAndConcertDateId(seatId, concertDateId)).thenReturn(Optional.empty());

        CustomException customException = assertThrows(CustomException.class,
                () -> createReservationManager.processCreateReservation(command, queueToken));

        verify(reservationDomainService, never()).processReservation(any(), any(), any(), any());
        verify(seatRepository, never()).save(any());

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.SEAT_NOT_FOUND);
    }

    @Test
    @DisplayName("예약_생성_실패_도메인검증실패시_저장안함")
    void processCreateReservation_Failure_DomainValidation() throws CustomException {
        when(concertRepository.findById(concertId)).thenReturn(Optional.of(concert));
        when(concertDateRepository.findById(concertDateId)).thenReturn(Optional.of(concertDate));
        when(seatRepository.findBySeatIdAndConcertDateId(seatId, concertDateId)).thenReturn(Optional.of(seat));
        when(reservationDomainService.processReservation(concert, concertDate, seat, userId))
                .thenThrow(new CustomException(ErrorCode.ALREADY_RESERVED_SEAT));

        CustomException customException = assertThrows(CustomException.class,
                () -> createReservationManager.processCreateReservation(command, queueToken));

        verify(seatRepository, never()).save(any());
        verify(reservationRepository, never()).save(any());
        verify(paymentRepository, never()).save(any());
        verify(concertDateRepository, never()).save(any());

        assertThat(customException.getErrorCode()).isEqualTo(ErrorCode.ALREADY_RESERVED_SEAT);
    }
}
