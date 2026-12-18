package kr.hhplus.be.server.external.analytics.adapter.out;

import kr.hhplus.be.server.payment.port.in.dto.PaymentTransactionResult;
import org.apache.avro.Conversions;
import org.apache.avro.LogicalTypes;
import org.apache.avro.Schema;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericRecord;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/**
 * 결제 결과를 분석용 Avro 레코드(avro/payment-success.avsc)로 바꿈.
 * 시각은 UTC epoch 밀리초(timestamp-millis), 금액은 decimal(18,2)로 넣음.
 */
public final class PaymentSuccessAvroMapper {

    public static final Schema SCHEMA = loadSchema();
    private static final Conversions.DecimalConversion DECIMAL = new Conversions.DecimalConversion();

    private PaymentSuccessAvroMapper() {
    }

    public static GenericRecord toRecord(PaymentTransactionResult result, Instant occurredAt) {
        GenericRecord record = new GenericData.Record(SCHEMA);
        record.put("eventId", UUID.randomUUID().toString());
        record.put("occurredAt", occurredAt.toEpochMilli());
        record.put("paymentId", result.payment().id().toString());
        record.put("reservationId", result.reservation().id().toString());
        record.put("userId", result.userId().toString());
        record.put("concertDateId", result.seat().concertDateId().toString());
        record.put("seatId", result.seat().id().toString());
        record.put("seatNo", result.seat().seatNo());
        record.put("seatGrade", result.seat().seatGrade().name());
        record.put("price", decimal("price", result.seat().price()));
        record.put("paymentAmount", decimal("paymentAmount", result.payment().amount()));
        record.put("paymentStatus", result.payment().status().name());
        return record;
    }

    // 소수 둘째 자리를 넘는 값은 반올림하지 않고 예외로 알림(값이 조용히 바뀌는 것을 막기 위함)
    private static java.nio.ByteBuffer decimal(String field, BigDecimal value) {
        Schema fieldSchema = SCHEMA.getField(field).schema();
        LogicalTypes.Decimal type = (LogicalTypes.Decimal) fieldSchema.getLogicalType();
        return DECIMAL.toBytes(value.setScale(type.getScale(), RoundingMode.UNNECESSARY), fieldSchema, type);
    }

    private static Schema loadSchema() {
        try (InputStream in = PaymentSuccessAvroMapper.class.getResourceAsStream("/avro/payment-success.avsc")) {
            return new Schema.Parser().parse(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
