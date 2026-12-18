#!/usr/bin/env python3
"""payment.success 형식 JSON을 정해진 간격과 키로 보낸다. 보낸 기록은 CSV로 남긴다.

예)
  # 60초 간격, 키 무작위, 20건
  .venv/bin/python scripts/publish.py --run S2 --interval 60 --count 20
  # 1~2 rps(간격 0.5~1.0초 무작위), 고정 키, 15분
  .venv/bin/python scripts/publish.py --run S4b --interval 0.5 --interval-max 1.0 --duration 900 --key-mode fixed

- 메시지에 순번(reproSeq)과 실행 이름(reproRun), 보낸 시각(occurredAt)을 넣는다.
- occurredAt은 앱(LocalDateTime.now(), 호스트 시간대 KST)과 같은 형식의 KST 로컬 시각이다.
- 키 해시는 Java 클라이언트와 같은 murmur2를 쓴다(Spring 앱과 같은 파티션으로 간다).
"""
import argparse
import csv
import json
import os
import random
import signal
import sys
import time
import uuid
from datetime import datetime, timezone, timedelta

from confluent_kafka import Producer

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
KST = timezone(timedelta(hours=9))
TYPE_ID = "kr.hhplus.be.server.payment.domain.PaymentSuccessEvent"


def local_iso(dt):
    # LocalDateTime 직렬화 형식(오프셋 없음, 마이크로초)
    return dt.astimezone(KST).replace(tzinfo=None).isoformat(timespec="microseconds")


def build_event(run, seq, now, template):
    pay_id, res_id, seat_id, user_id = (str(uuid.uuid4()) for _ in range(4))
    ts = local_iso(now)
    if template is not None:
        ev = json.loads(json.dumps(template))
        ev["payment"].update({"id": pay_id, "userId": user_id, "reservationId": res_id})
        ev["reservation"].update({"id": res_id, "userId": user_id, "seatId": seat_id})
        ev["seat"].update({"id": seat_id})
        ev["userId"] = user_id
        if isinstance(ev.get("queueToken"), dict):
            ev["queueToken"].update({"tokenId": str(uuid.uuid4()), "userId": user_id})
    else:
        ev = {
            "payment": {"id": pay_id, "userId": user_id, "reservationId": res_id, "amount": 50000,
                        "status": "SUCCESS", "failureReason": None, "createdAt": None, "updatedAt": None},
            "reservation": {"id": res_id, "userId": user_id, "seatId": seat_id, "status": "SUCCESS",
                            "createdAt": ts, "updatedAt": ts, "expiresAt": ts},
            "seat": {"id": seat_id, "concertDateId": str(uuid.uuid4()), "seatNo": seq % 50 + 1, "price": 50000,
                     "seatGrade": "VIP", "status": "ASSIGNED", "createdAt": ts, "updatedAt": ts},
            "userId": user_id,
            "queueToken": {"tokenId": str(uuid.uuid4()), "userId": user_id, "concertId": str(uuid.uuid4()),
                           "status": "ACTIVE", "position": 0, "issuedAt": ts, "expiresAt": ts, "enteredAt": ts},
        }
    ev["occurredAt"] = ts
    ev["reproRun"] = run
    ev["reproSeq"] = seq
    return pay_id, ev


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--run", required=True, help="실행 이름(예: S2)")
    p.add_argument("--interval", type=float, required=True, help="간격(초). --interval-max가 있으면 최솟값")
    p.add_argument("--interval-max", type=float, default=None, help="있으면 [interval, interval-max] 균등 무작위")
    p.add_argument("--count", type=int, default=None)
    p.add_argument("--duration", type=float, default=None, help="초. count 대신 시간으로 끝낼 때")
    p.add_argument("--key-mode", choices=["random", "fixed"], default="random")
    p.add_argument("--fixed-key", default="repro-fixed-key-0")
    p.add_argument("--start-seq", type=int, default=1)
    p.add_argument("--topic", default="payment.success")
    p.add_argument("--bootstrap", default="localhost:9092,localhost:9093,localhost:9094")
    p.add_argument("--template", default=None, help="실제 메시지 JSON 파일(있으면 형식을 그대로 따른다)")
    p.add_argument("--csv", default=None)
    a = p.parse_args()
    if a.count is None and a.duration is None:
        sys.exit("--count 또는 --duration이 필요하다")

    template = None
    if a.template:
        with open(a.template) as f:
            template = json.load(f)

    csv_path = a.csv or os.path.join(ROOT, "logs", f"publish-{a.run}.csv")
    new_file = not os.path.exists(csv_path)
    out = open(csv_path, "a", newline="")
    w = csv.writer(out)
    if new_file:
        w.writerow(["run", "seq", "key", "partition", "offset", "sent_utc", "sent_epoch_ms", "occurredAt"])

    prod = Producer({"bootstrap.servers": a.bootstrap, "acks": "all", "partitioner": "murmur2_random",
                     "linger.ms": 0, "enable.idempotence": True})
    stop = {"v": False}
    signal.signal(signal.SIGTERM, lambda *_: stop.__setitem__("v", True))
    signal.signal(signal.SIGINT, lambda *_: stop.__setitem__("v", True))

    t0 = time.time()
    next_t = t0
    seq = a.start_seq
    sent = 0
    while not stop["v"]:
        if a.count is not None and sent >= a.count:
            break
        if a.duration is not None and time.time() - t0 >= a.duration:
            break
        delay = next_t - time.time()
        if delay > 0:
            # 신호를 받으면 바로 끝낼 수 있게 짧게 나눠 잔다
            end = time.time() + delay
            while not stop["v"] and time.time() < end:
                time.sleep(min(0.2, end - time.time()))
            if stop["v"]:
                break
        now = datetime.now(timezone.utc)
        pay_id, ev = build_event(a.run, seq, now, template)
        key = pay_id if a.key_mode == "random" else a.fixed_key
        result = {}

        def cb(err, msg):
            result["err"] = err
            if msg is not None:
                result["partition"] = msg.partition()
                result["offset"] = msg.offset()

        prod.produce(a.topic, key=key.encode(), value=json.dumps(ev).encode(),
                     headers=[("__TypeId__", TYPE_ID.encode())], on_delivery=cb)
        prod.flush(10)
        if result.get("err"):
            print(f"seq={seq} delivery error: {result['err']}", file=sys.stderr)
        sent_utc = now.strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z"
        w.writerow([a.run, seq, key, result.get("partition"), result.get("offset"), sent_utc,
                    int(now.timestamp() * 1000), ev["occurredAt"]])
        out.flush()
        print(f"{sent_utc} run={a.run} seq={seq} p={result.get('partition')} off={result.get('offset')}", flush=True)
        seq += 1
        sent += 1
        step = a.interval if a.interval_max is None else random.uniform(a.interval, a.interval_max)
        next_t += step
    out.close()
    print(f"done: sent={sent} last_seq={seq - 1}")


if __name__ == "__main__":
    main()
