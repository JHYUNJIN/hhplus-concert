-- Iceberg 테이블 유지보수. 실행은 scripts/maintenance.sh
-- 1) 작은 파일 합치기(컴팩션). 파티션 안의 데이터 파일이 2개 이상이면 합친다.
-- 2) 오래된 스냅샷 만료. 마지막 스냅샷 하나는 남긴다.

SELECT 'before' AS step, COUNT(*) AS data_files, SUM(record_count) AS records FROM lake.analytics.payment_success.files;

CALL lake.system.rewrite_data_files(
  table => 'analytics.payment_success',
  options => map('min-input-files', '2', 'target-file-size-bytes', '134217728')
);

CALL lake.system.expire_snapshots(
  table => 'analytics.payment_success',
  older_than => TIMESTAMP '${hivevar:expire_older_than}',
  retain_last => 1
);

SELECT 'after' AS step, COUNT(*) AS data_files, SUM(record_count) AS records FROM lake.analytics.payment_success.files;
SELECT COUNT(*) AS snapshots FROM lake.analytics.payment_success.snapshots;

-- 고아 파일 정리(remove_orphan_files)는 넣지 않았다. 이 프로시저는 Hadoop 파일시스템(s3 스킴)을 쓰는데
-- 이 환경에는 hadoop-aws 설정이 없어 실패했다. 또 Iceberg가 24시간보다 짧은 간격을 막는다.
-- 컴팩션과 스냅샷 만료로 생긴 삭제 대상은 expire_snapshots가 데이터 파일까지 지운다.
