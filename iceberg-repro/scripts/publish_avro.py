#!/usr/bin/env python3
"""분석용 결제 성공 이벤트(Avro)를 analytics.payment.success로 보낸다. 보낸 기록은 CSV로 남긴다.

  .venv/bin/python scripts/publish_avro.py --run A1 --count 20 --interval 0.5

- 스키마는 schemas/payment-success.avsc(Schema Registry에 등록된다).
- occurredAt은 UTC 시각(앱의 Instant.now()에 해당)이다. Avro timestamp-millis로 들어간다.
- 금액은 decimal(18,2)이다.
"""
import argparse
import csv
import os
import random
import time
import uuid
from datetime import datetime, timezone
from decimal import Decimal

from confluent_kafka import Producer
from confluent_kafka.schema_registry import SchemaRegistryClient
from confluent_kafka.schema_registry.avro import AvroSerializer
from confluent_kafka.serialization import MessageField, SerializationContext, StringSerializer

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
GRADES = ["VIP", "R", "S", "A"]


def build_event():
    now = datetime.now(timezone.utc)
    grade = random.choice(GRADES)
    price = Decimal(random.choice([50000, 80000, 120000, 150000])).quantize(Decimal("0.01"))
    return {
        "eventId": str(uuid.uuid4()),
        "occurredAt": now,
        "paymentId": str(uuid.uuid4()),
        "reservationId": str(uuid.uuid4()),
        "userId": str(uuid.uuid4()),
        "concertDateId": str(uuid.uuid4()),
        "seatId": str(uuid.uuid4()),
        "seatNo": random.randint(1, 50),
        "seatGrade": grade,
        "price": price,
        "paymentAmount": price,
        "paymentStatus": "SUCCESS",
    }


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--run", required=True)
    p.add_argument("--count", type=int, default=10)
    p.add_argument("--interval", type=float, default=0.5)
    p.add_argument("--topic", default="analytics.payment.success")
    p.add_argument("--bootstrap", default="localhost:9092,localhost:9093,localhost:9094")
    p.add_argument("--registry", default="http://localhost:8085")
    a = p.parse_args()

    with open(os.path.join(ROOT, "schemas", "payment-success.avsc")) as f:
        schema_str = f.read()
    registry = SchemaRegistryClient({"url": a.registry})
    serializer = AvroSerializer(registry, schema_str)
    key_ser = StringSerializer("utf_8")
    producer = Producer({"bootstrap.servers": a.bootstrap})

    os.makedirs(os.path.join(ROOT, "logs"), exist_ok=True)
    path = os.path.join(ROOT, "logs", f"publish-avro-{a.run}.csv")
    with open(path, "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["run", "paymentId", "sent_utc", "partition", "offset"])
        for i in range(a.count):
            ev = build_event()
            res = {}
            producer.produce(
                a.topic,
                key=key_ser(ev["paymentId"]),
                value=serializer(ev, SerializationContext(a.topic, MessageField.VALUE)),
                on_delivery=lambda err, m, r=res: r.update(err=err, p=m.partition() if m else None, o=m.offset() if m else None),
            )
            producer.flush(10)
            if res.get("err"):
                raise SystemExit(f"발행 실패: {res['err']}")
            w.writerow([a.run, ev["paymentId"], ev["occurredAt"].strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z", res["p"], res["o"]])
            time.sleep(a.interval)
    print(f"{a.count}건 발행, 기록 {path}")


if __name__ == "__main__":
    main()
