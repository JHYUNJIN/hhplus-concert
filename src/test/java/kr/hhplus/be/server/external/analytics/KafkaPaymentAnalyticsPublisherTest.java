package kr.hhplus.be.server.external.analytics;

import kr.hhplus.be.server.concert.domain.Seat;
import kr.hhplus.be.server.concert.domain.enums.SeatGrade;
import kr.hhplus.be.server.concert.domain.enums.SeatStatus;
import kr.hhplus.be.server.external.analytics.adapter.out.KafkaPaymentAnalyticsPublisher;
import kr.hhplus.be.server.payment.domain.Payment;
import kr.hhplus.be.server.payment.domain.enums.PaymentStatus;
import kr.hhplus.be.server.payment.port.in.dto.PaymentTransactionResult;
import kr.hhplus.be.server.queue.domain.QueueToken;
import kr.hhplus.be.server.reservation.domain.Reservation;
import kr.hhplus.be.server.reservation.domain.enums.ReservationStatus;
import org.apache.avro.generic.GenericRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 분석 이벤트 발행이 결제 요청 스레드와 분리돼 있고, 실패해도 예외를 던지지 않는지 확인함 */
@SuppressWarnings("unchecked")
class KafkaPaymentAnalyticsPublisherTest {

    private static final String TOPIC = "analytics.payment.success";

    private final KafkaTemplate<String, GenericRecord> template = mock(KafkaTemplate.class);
    private ExecutorService executor = Executors.newSingleThreadExecutor(r -> new Thread(r, "test-analytics"));

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    private PaymentTransactionResult result() {
        UUID userId = UUID.randomUUID();
        UUID reservationId = UUID.randomUUID();
        UUID seatId = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now();
        return new PaymentTransactionResult(
                new Payment(UUID.randomUUID(), userId, reservationId, new BigDecimal("50000"), PaymentStatus.SUCCESS, null, now, now),
                new Reservation(reservationId, userId, seatId, ReservationStatus.SUCCESS, now, now, now.plusMinutes(5)),
                new Seat(seatId, UUID.randomUUID(), 3, new BigDecimal("50000"), SeatGrade.VIP, SeatStatus.ASSIGNED, now, now),
                userId,
                QueueToken.activeTokenOf(UUID.randomUUID(), userId, UUID.randomUUID(), 1000));
    }

    @Test
    @DisplayName("전송은 결제 스레드가 아닌 별도 스레드에서 실행된다")
    void sendsOnSeparateThread() throws Exception {
        AtomicReference<String> sendThread = new AtomicReference<>();
        CountDownLatch sent = new CountDownLatch(1);
        when(template.send(eq(TOPIC), any(String.class), any(GenericRecord.class))).thenAnswer(inv -> {
            sendThread.set(Thread.currentThread().getName());
            sent.countDown();
            return CompletableFuture.completedFuture(null);
        });

        new KafkaPaymentAnalyticsPublisher(template, executor, TOPIC).publishPaymentSuccess(result(), Instant.now());

        assertThat(sent.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(sendThread.get()).isEqualTo("test-analytics").isNotEqualTo(Thread.currentThread().getName());
    }

    @Test
    @DisplayName("전송이 막혀 있어도 발행 호출은 바로 돌아온다")
    void returnsImmediatelyWhenSendBlocks() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch entered = new CountDownLatch(1);
        when(template.send(eq(TOPIC), any(String.class), any(GenericRecord.class))).thenAnswer(inv -> {
            entered.countDown();
            release.await(10, TimeUnit.SECONDS);
            return CompletableFuture.completedFuture(null);
        });

        KafkaPaymentAnalyticsPublisher publisher = new KafkaPaymentAnalyticsPublisher(template, executor, TOPIC);
        long start = System.nanoTime();
        publisher.publishPaymentSuccess(result(), Instant.now());
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue(); // 전송 스레드는 막혀 있는 상태
        assertThat(elapsedMs).isLessThan(500);
        release.countDown();
    }

    @Test
    @DisplayName("전송 중 예외가 나도 호출한 쪽에는 예외가 가지 않는다")
    void sendFailureDoesNotPropagate() {
        when(template.send(eq(TOPIC), any(String.class), any(GenericRecord.class)))
                .thenThrow(new IllegalStateException("broker down"));

        KafkaPaymentAnalyticsPublisher publisher = new KafkaPaymentAnalyticsPublisher(template, executor, TOPIC);

        assertThatCode(() -> publisher.publishPaymentSuccess(result(), Instant.now())).doesNotThrowAnyException();
        verify(template, timeout(3000)).send(eq(TOPIC), any(String.class), any(GenericRecord.class));
    }

    @Test
    @DisplayName("작업 등록이 거절돼도(큐 가득 참) 예외를 던지지 않는다")
    void rejectedExecutionDoesNotPropagate() {
        KafkaPaymentAnalyticsPublisher publisher = new KafkaPaymentAnalyticsPublisher(template, task -> {
            throw new RejectedExecutionException("queue full");
        }, TOPIC);

        assertThatCode(() -> publisher.publishPaymentSuccess(result(), Instant.now())).doesNotThrowAnyException();
    }
}
