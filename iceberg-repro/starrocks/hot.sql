-- Kafka 핫 데이터: Routine Load로 analytics.payment.success를 StarRocks 내부 테이블에 바로 적재한다.
-- Iceberg(콜드, 장기 보관)는 커밋 주기(분 단위)만큼 늦고, 이 테이블은 몇 초 안에 조회된다.
-- 실행: docker exec -i iceberg-repro-starrocks mysql -h127.0.0.1 -P9030 -uroot < iceberg-repro/starrocks/hot.sql
CREATE DATABASE IF NOT EXISTS hot;
USE hot;

-- 기본키 테이블: eventId로 같은 이벤트가 다시 들어와도 한 행으로 합친다(적재는 최소 한 번 전달).
-- occurred_ms를 따로 두는 이유: Routine Load는 Avro long을 임시 컬럼으로 받으면 NULL이 된다(테이블 컬럼으로 직접 받아야 한다).
-- 일 단위 파티션을 7개만 유지한다(오래된 파티션은 자동 삭제).
CREATE TABLE IF NOT EXISTS payment_success (
  eventId        VARCHAR(64)   NOT NULL,
  occurredAt     DATETIME      NOT NULL COMMENT "UTC. occurred_ms에서 계산",
  occurred_ms    BIGINT        NOT NULL COMMENT "Avro timestamp-millis 원본(UTC epoch 밀리초)",
  paymentId      VARCHAR(64),
  reservationId  VARCHAR(64),
  userId         VARCHAR(64),
  concertDateId  VARCHAR(64),
  seatId         VARCHAR(64),
  seatNo         INT,
  seatGrade      VARCHAR(16),
  price          DECIMAL(18,2),
  paymentAmount  DECIMAL(18,2),
  paymentStatus  VARCHAR(16)
)
PRIMARY KEY (eventId, occurredAt)
PARTITION BY date_trunc('day', occurredAt)
DISTRIBUTED BY HASH(eventId) BUCKETS 3
PROPERTIES ("replication_num" = "1", "partition_live_number" = "7");

