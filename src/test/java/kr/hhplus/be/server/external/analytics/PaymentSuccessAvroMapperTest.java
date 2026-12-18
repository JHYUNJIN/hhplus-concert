package kr.hhplus.be.server.external.analytics;

import io.confluent.kafka.serializers.KafkaAvroDeserializer;
import io.confluent.kafka.serializers.KafkaAvroSerializer;
import kr.hhplus.be.server.concert.domain.Seat;
import kr.hhplus.be.server.concert.domain.enums.SeatGrade;
import kr.hhplus.be.server.concert.domain.enums.SeatStatus;
import kr.hhplus.be.server.external.analytics.adapter.out.PaymentSuccessAvroMapper;
import kr.hhplus.be.server.payment.domain.Payment;
import kr.hhplus.be.server.payment.domain.enums.PaymentStatus;
import kr.hhplus.be.server.payment.port.in.dto.PaymentTransactionResult;
import kr.hhplus.be.server.queue.domain.QueueToken;
import kr.hhplus.be.server.reservation.domain.Reservation;
import kr.hhplus.be.server.reservation.domain.enums.ReservationStatus;
import org.apache.avro.Conversions;
import org.apache.avro.LogicalTypes;
import org.apache.avro.Schema;
import org.apache.avro.generic.GenericRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PaymentSuccessAvroMapperTest {

    private static final Map<String, Object> MOCK_REGISTRY = Map.of("schema.registry.url", "mock://analytics-mapper-test");

    private final UUID paymentId = UUID.randomUUID();
    private final UUID reservationId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID seatId = UUID.randomUUID();
    private final UUID concertDateId = UUID.randomUUID();

    private PaymentTransactionResult result(BigDecimal price, BigDecimal amount) {
        LocalDateTime now = LocalDateTime.now();
        return new PaymentTransactionResult(
                new Payment(paymentId, userId, reservationId, amount, PaymentStatus.SUCCESS, null, now, now),
                new Reservation(reservationId, userId, seatId, ReservationStatus.SUCCESS, now, now, now.plusMinutes(5)),
                new Seat(seatId, concertDateId, 12, price, SeatGrade.VIP, SeatStatus.ASSIGNED, now, now),
                userId,
                QueueToken.activeTokenOf(UUID.randomUUID(), userId, UUID.randomUUID(), 1000));
    }

    private BigDecimal decimal(GenericRecord record, String field) {
        Schema fieldSchema = PaymentSuccessAvroMapper.SCHEMA.getField(field).schema();
        return new Conversions.DecimalConversion()
                .fromBytes((ByteBuffer) record.get(field), fieldSchema, (LogicalTypes.Decimal) fieldSchema.getLogicalType());
    }

    @Test
    @DisplayName("결제 결과를 Avro로 직렬화했다가 읽으면 UTC 시각과 금액이 그대로 나온다")
    void serializeAndDeserialize() {
        Instant occurredAt = Instant.parse("2026-12-18T17:24:02.441Z");

        try (KafkaAvroSerializer serializer = new KafkaAvroSerializer();
             KafkaAvroDeserializer deserializer = new KafkaAvroDeserializer()) {
            serializer.configure(MOCK_REGISTRY, false);
            deserializer.configure(MOCK_REGISTRY, false);

            byte[] bytes = serializer.serialize("analytics.payment.success",
                    PaymentSuccessAvroMapper.toRecord(result(new BigDecimal("50000"), new BigDecimal("50000")), occurredAt));
            GenericRecord record = (GenericRecord) deserializer.deserialize("analytics.payment.success", bytes);

            assertThat(record.get("occurredAt")).isEqualTo(occurredAt.toEpochMilli());
            assertThat(record.get("paymentId").toString()).isEqualTo(paymentId.toString());
            assertThat(record.get("reservationId").toString()).isEqualTo(reservationId.toString());
            assertThat(record.get("userId").toString()).isEqualTo(userId.toString());
            assertThat(record.get("concertDateId").toString()).isEqualTo(concertDateId.toString());
            assertThat(record.get("seatId").toString()).isEqualTo(seatId.toString());
            assertThat(record.get("seatNo")).isEqualTo(12);
            assertThat(record.get("seatGrade").toString()).isEqualTo("VIP");
            assertThat(record.get("paymentStatus").toString()).isEqualTo("SUCCESS");
            assertThat(decimal(record, "price")).isEqualByComparingTo("50000.00");
            assertThat(decimal(record, "paymentAmount")).isEqualByComparingTo("50000.00");
            assertThat(record.get("eventId").toString()).isNotBlank();
        }
    }

    @Test
    @DisplayName("소수 둘째 자리를 넘는 금액은 반올림하지 않고 예외가 난다")
    void tooManyDecimalPlaces() {
        PaymentTransactionResult tooPrecise = result(new BigDecimal("50000.005"), new BigDecimal("50000"));

        assertThrows(ArithmeticException.class,
                () -> PaymentSuccessAvroMapper.toRecord(tooPrecise, Instant.now()));
    }
}
