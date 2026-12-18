-- 분석 쿼리 예시. 실행:
--   docker exec -i iceberg-repro-starrocks mysql -h127.0.0.1 -P9030 -uroot -t < iceberg-repro/starrocks/queries.sql
-- occurredAt은 Iceberg timestamptz(UTC)이고 StarRocks에서는 DATETIME으로 보인다.
-- 세션 time_zone에 따라 표시가 달라진다(기본 Etc/UTC). KST로 보려면 SET time_zone = 'Asia/Seoul'.
SET CATALOG iceberg_cat;
USE analytics;

-- 1) 적재 확인: 행 수와 중복 없는 결제 수
SELECT COUNT(*) AS n, COUNT(DISTINCT paymentId) AS uniq, MIN(occurredAt) AS first_at, MAX(occurredAt) AS last_at
FROM payment_success;

-- 2) 좌석 등급별 결제 건수와 금액
SELECT seatGrade, COUNT(*) AS payments, SUM(paymentAmount) AS total_amount
FROM payment_success GROUP BY seatGrade ORDER BY total_amount DESC;

-- 3) 분 단위 결제 건수(UTC)
SELECT date_trunc('minute', occurredAt) AS minute_utc, COUNT(*) AS payments
FROM payment_success GROUP BY 1 ORDER BY 1;

-- 4) 같은 시각을 KST 세션으로 보기
SET time_zone = 'Asia/Seoul';
SELECT occurredAt AS kst FROM payment_success ORDER BY occurredAt LIMIT 3;
SET time_zone = 'Etc/UTC';
