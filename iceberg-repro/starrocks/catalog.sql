-- StarRocks에서 Iceberg REST 카탈로그를 외부 카탈로그로 붙인다. 실행:
--   docker exec -i iceberg-repro-starrocks mysql -h127.0.0.1 -P9030 -uroot < iceberg-repro/starrocks/catalog.sql
-- S3 접근 키는 로컬 전용 값이다. FE가 Iceberg 파일을 읽을 때 iceberg.catalog.s3.* 속성이 필요했다(aws.s3.* 만으로는 자격 증명을 못 찾았다).
DROP CATALOG IF EXISTS iceberg_cat;
CREATE EXTERNAL CATALOG iceberg_cat PROPERTIES (
  "type" = "iceberg",
  "iceberg.catalog.type" = "rest",
  "iceberg.catalog.uri" = "http://iceberg-rest:8181",
  "iceberg.catalog.io-impl" = "org.apache.iceberg.aws.s3.S3FileIO",
  "iceberg.catalog.s3.access-key-id" = "admin",
  "iceberg.catalog.s3.secret-access-key" = "password",
  "iceberg.catalog.s3.endpoint" = "http://s3:8333",
  "iceberg.catalog.s3.path-style-access" = "true",
  "iceberg.catalog.client.region" = "us-east-1",
  "aws.s3.access_key" = "admin",
  "aws.s3.secret_key" = "password",
  "aws.s3.endpoint" = "http://s3:8333",
  "aws.s3.enable_path_style_access" = "true",
  "aws.s3.region" = "us-east-1",
  "aws.s3.use_instance_profile" = "false"
);
