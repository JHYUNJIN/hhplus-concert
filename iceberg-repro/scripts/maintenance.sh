#!/bin/bash
# Iceberg 컴팩션과 스냅샷 만료를 Spark로 실행한다.
#   scripts/maintenance.sh                  # 스냅샷은 지금(UTC)보다 오래된 것(마지막 하나는 남김), 고아 파일은 3일보다 오래된 것
#   EXPIRE_MINUTES=60 scripts/maintenance.sh   # 60분보다 오래된 스냅샷만 만료
set -euo pipefail
cd "$(dirname "$0")/.."
EXPIRE_MINUTES="${EXPIRE_MINUTES:-0}"
EXPIRE_AT=$(date -u -v-"${EXPIRE_MINUTES}"M '+%Y-%m-%d %H:%M:%S' 2>/dev/null || date -u -d "-${EXPIRE_MINUTES} minutes" '+%Y-%m-%d %H:%M:%S')
docker compose -p iceberg-repro -f docker-compose.iceberg.yml -f docker-compose.analytics.yml \
  run --rm --no-deps spark-maintenance /opt/spark/bin/spark-sql \
  --conf spark.jars.ivy=/tmp/ivy \
  --packages org.apache.iceberg:iceberg-spark-runtime-3.5_2.12:1.5.2,org.apache.iceberg:iceberg-aws-bundle:1.5.2 \
  --conf spark.sql.extensions=org.apache.iceberg.spark.extensions.IcebergSparkSessionExtensions \
  --conf spark.sql.catalog.lake=org.apache.iceberg.spark.SparkCatalog \
  --conf spark.sql.catalog.lake.type=rest \
  --conf spark.sql.catalog.lake.uri=http://iceberg-rest:8181 \
  --conf spark.sql.catalog.lake.io-impl=org.apache.iceberg.aws.s3.S3FileIO \
  --conf spark.sql.catalog.lake.s3.endpoint=http://s3:8333 \
  --conf spark.sql.catalog.lake.s3.path-style-access=true \
  --conf spark.sql.catalog.lake.client.region=us-east-1 \
  --hivevar "expire_older_than=${EXPIRE_AT}" \
  -f /maintenance/maintenance.sql
