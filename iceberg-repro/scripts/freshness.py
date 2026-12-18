#!/usr/bin/env python3
"""이벤트 한 건을 보내고 StarRocks 핫 테이블(Routine Load)과 Iceberg(Sink 커밋)에서 조회되기까지 걸린 시간을 잰다.

  .venv/bin/python scripts/freshness.py [--runs 3]

- 발행 직후부터 0.5초 간격으로 두 곳을 조회한다. 조회에는 docker exec로 StarRocks에 접속한다.
- Iceberg 쪽은 매번 REFRESH EXTERNAL TABLE을 먼저 한다(메타데이터 캐시 때문에 새 커밋이 안 보이는 것을 막는다).
- Sink 커밋 주기(connectors/avro.json, 기본 60초)와 Routine Load max_batch_interval(5초)에 따라 값이 달라진다.
"""
import argparse
import subprocess
import sys
import time
import os

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import publish_avro  # noqa: E402  (build_event와 직렬화기를 재사용하지 않고 한 건만 보낸다)

from confluent_kafka import Producer
from confluent_kafka.schema_registry import SchemaRegistryClient
from confluent_kafka.schema_registry.avro import AvroSerializer
from confluent_kafka.serialization import MessageField, SerializationContext, StringSerializer


def sr(sql):
    out = subprocess.run(["docker", "exec", "-i", "iceberg-repro-starrocks", "mysql", "-h127.0.0.1", "-P9030", "-uroot", "-N", "-e", sql],
                         capture_output=True, text=True)
    return out.stdout.strip()


def send_one():
    with open(os.path.join(os.path.dirname(HERE), "schemas", "payment-success.avsc")) as f:
        schema = f.read()
    ser = AvroSerializer(SchemaRegistryClient({"url": "http://localhost:8085"}), schema)
    p = Producer({"bootstrap.servers": "localhost:9092,localhost:9093,localhost:9094"})
    ev = publish_avro.build_event()
    p.produce("analytics.payment.success", key=StringSerializer("utf_8")(ev["paymentId"]),
              value=ser(ev, SerializationContext("analytics.payment.success", MessageField.VALUE)))
    p.flush(10)
    return ev["paymentId"], time.time()


def main():
    a = argparse.ArgumentParser()
    a.add_argument("--runs", type=int, default=3)
    a.add_argument("--timeout", type=float, default=240)
    args = a.parse_args()
    for i in range(args.runs):
        pid, t0 = send_one()
        hot = cold = None
        while time.time() - t0 < args.timeout and (hot is None or cold is None):
            if hot is None and sr(f"SELECT COUNT(*) FROM hot.payment_success WHERE paymentId='{pid}'") == "1":
                hot = time.time() - t0
            if cold is None:
                sr("SET CATALOG iceberg_cat; REFRESH EXTERNAL TABLE analytics.payment_success")
                if sr(f"SET CATALOG iceberg_cat; SELECT COUNT(*) FROM analytics.payment_success WHERE paymentId='{pid}'") == "1":
                    cold = time.time() - t0
            time.sleep(0.5)
        print(f"run {i + 1}: 핫(Routine Load) {hot if hot is None else round(hot, 1)}초, 콜드(Iceberg) {cold if cold is None else round(cold, 1)}초", flush=True)


if __name__ == "__main__":
    main()
