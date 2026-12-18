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

SET CATALOG default_catalog;

-- 5) 핫 데이터(Routine Load, 최근 7일 파티션만 유지): 최근 10분 좌석 등급별 결제
SELECT seatGrade, COUNT(*) AS payments, SUM(paymentAmount) AS total_amount
FROM hot.payment_success
WHERE occurredAt >= date_sub(UTC_TIMESTAMP(), INTERVAL 10 MINUTE)
GROUP BY seatGrade ORDER BY total_amount DESC;

-- 6) 핫과 콜드 비교: 같은 기간을 두 곳에서 세어 본다. 콜드는 Sink 커밋만큼 늦고, 메타데이터 캐시 때문에
--    REFRESH EXTERNAL TABLE iceberg_cat.analytics.payment_success 전에는 새 커밋이 안 보일 수 있다.
SELECT 'hot' AS src, COUNT(*) AS n FROM hot.payment_success WHERE occurredAt >= '2026-12-18 00:00:00'
UNION ALL
SELECT 'cold', COUNT(*) FROM iceberg_cat.analytics.payment_success WHERE occurredAt >= '2026-12-18 00:00:00';
