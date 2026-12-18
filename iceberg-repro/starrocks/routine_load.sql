-- Avro(Schema Registry) 토픽을 hot.payment_success로 읽는다.
-- 확인한 Avro 타입 동작(StarRocks 3.3.22):
--  - long(timestamp-millis)은 테이블 컬럼(occurred_ms BIGINT)으로 직접 받아야 한다. 임시 컬럼으로 받으면 NULL이 된다.
--  - milliseconds_add에 epoch 밀리초 전체를 넣으면 NULL이 된다(인자가 32비트 범위). 초와 밀리초로 나눠 더한다.
--  - bytes(decimal)는 decimal이 아니라 부호 있는 big-endian 원시 바이트(unscaled)로 들어온다. 임시 컬럼으로 받아 16진수로 풀고 10^scale로 나눈다.
--    scale 2(avsc의 decimal(18,2))를 가정하고, 음수가 아닌 금액만 맞다.
USE hot;
CREATE ROUTINE LOAD hot.rl_payment_success ON payment_success
COLUMNS (eventId, occurred_ms, paymentId, reservationId, userId, concertDateId, seatId, seatNo, seatGrade,
         price_raw, amount_raw, paymentStatus,
         occurredAt = milliseconds_add(seconds_add('1970-01-01 00:00:00', floor(occurred_ms / 1000)), occurred_ms % 1000),
         price = cast(conv(hex(price_raw), 16, 10) as decimal(18,2)) / 100,
         paymentAmount = cast(conv(hex(amount_raw), 16, 10) as decimal(18,2)) / 100)
PROPERTIES (
  "format" = "avro",
  "jsonpaths" = "[\"$.eventId\",\"$.occurredAt\",\"$.paymentId\",\"$.reservationId\",\"$.userId\",\"$.concertDateId\",\"$.seatId\",\"$.seatNo\",\"$.seatGrade\",\"$.price\",\"$.paymentAmount\",\"$.paymentStatus\"]",
  "desired_concurrent_number" = "1",
  "max_batch_interval" = "5"
)
FROM KAFKA (
  "kafka_broker_list" = "broker1:29092,broker2:29093,broker3:29094",
  "kafka_topic" = "analytics.payment.success",
  "confluent.schema.registry.url" = "http://schema-registry:8081",
  "property.kafka_default_offsets" = "OFFSET_BEGINNING",
  "property.group.id" = "starrocks-hot-payment-success"
);
