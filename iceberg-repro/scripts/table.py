#!/usr/bin/env python3
"""Iceberg 테이블 만들기와 확인(pyiceberg).

  .venv/bin/python scripts/table.py create          # concert.payment_success 생성(자동 생성 안 씀)
  .venv/bin/python scripts/table.py snapshots       # 스냅샷 시각, 추가 행 수, commit-id
  .venv/bin/python scripts/table.py report --run S2 --since 2026-12-16T12:00:00
      # 스냅샷마다 이번에 들어온 순번, 빠진 순번, 지연(스냅샷 커밋 시각 - occurredAt) 중앙값/최대
  .venv/bin/python scripts/table.py report --run app --since ...   # 앱이 보낸 메시지(reproRun 없음)

시각 기준
- 스냅샷 시각: Iceberg snapshot timestamp-ms(UTC)
- occurredAt: 앱과 같은 KST 로컬 시각 문자열 → UTC로 바꿔 뺀다
"""
import argparse
import csv
import os
import statistics
from datetime import datetime, timezone, timedelta

from pyiceberg.catalog import load_catalog
from pyiceberg.schema import Schema
from pyiceberg.types import NestedField, StringType, LongType, DoubleType

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
KST = timezone(timedelta(hours=9))
TABLE = "concert.payment_success"

# Flatten$Value(구분자 "_")로 펼친 필드 이름 그대로(대소문자 포함). 실제 메시지로 확인한 이름이다.
SCHEMA = Schema(
    NestedField(1, "payment_id", StringType(), required=False),
    NestedField(2, "payment_userId", StringType(), required=False),
    NestedField(3, "payment_reservationId", StringType(), required=False),
    NestedField(4, "payment_amount", DoubleType(), required=False),
    NestedField(5, "payment_status", StringType(), required=False),
    NestedField(6, "reservation_id", StringType(), required=False),
    NestedField(7, "reservation_seatId", StringType(), required=False),
    NestedField(8, "seat_id", StringType(), required=False),
    NestedField(9, "seat_seatNo", LongType(), required=False),
    NestedField(10, "userId", StringType(), required=False),
    NestedField(11, "occurredAt", StringType(), required=False),
    NestedField(12, "reproRun", StringType(), required=False),
    NestedField(13, "reproSeq", LongType(), required=False),
)


def catalog():
    return load_catalog("rest", **{
        "type": "rest",
        "uri": os.environ.get("ICEBERG_REST", "http://localhost:8181"),
        "s3.endpoint": os.environ.get("S3_ENDPOINT", "http://localhost:9000"),
        "s3.access-key-id": "admin",
        "s3.secret-access-key": "password",
        "s3.region": "us-east-1",
        "py-io-impl": "pyiceberg.io.pyarrow.PyArrowFileIO",
    })


def utc_str(ms):
    d = datetime.fromtimestamp(ms / 1000, tz=timezone.utc)
    return d.strftime("%H:%M:%S.%f")[:-3] + "Z / " + d.astimezone(KST).strftime("%H:%M:%S") + " KST"


def occurred_ms(s):
    if not s:
        return None
    s = s[:26]
    for fmt in ("%Y-%m-%dT%H:%M:%S.%f", "%Y-%m-%dT%H:%M:%S"):
        try:
            return int(datetime.strptime(s, fmt).replace(tzinfo=KST).timestamp() * 1000)
        except ValueError:
            pass
    return None


def cmd_create(_a):
    cat = catalog()
    try:
        cat.create_namespace("concert")
        print("namespace concert created")
    except Exception as e:
        print("namespace:", type(e).__name__, e)
    t = cat.create_table(TABLE, schema=SCHEMA)
    print("table created:", t.name(), t.location())
    print(t.schema())


def snapshots_of(t):
    return sorted(t.snapshots(), key=lambda s: s.timestamp_ms)


def cmd_snapshots(a):
    t = catalog().load_table(TABLE)
    since = parse_since(a.since)
    for s in snapshots_of(t):
        if since and s.timestamp_ms < since:
            continue
        summ = s.summary.additional_properties if s.summary else {}
        print(f"{s.snapshot_id} {utc_str(s.timestamp_ms)} op={s.summary.operation.value if s.summary else '-'} "
              f"added-records={summ.get('added-records')} total-records={summ.get('total-records')} "
              f"commit-id={summ.get('kafka.connect.commit-id')} vtts={summ.get('kafka.connect.vtts')}")


def parse_since(s):
    if not s:
        return None
    s = s.replace("Z", "")
    d = datetime.fromisoformat(s).replace(tzinfo=timezone.utc)
    return int(d.timestamp() * 1000)


def rows_at(t, snapshot_id):
    tbl = t.scan(snapshot_id=snapshot_id,
                 selected_fields=("payment_id", "reproRun", "reproSeq", "occurredAt")).to_arrow()
    return tbl.to_pylist()


def cmd_report(a):
    t = catalog().load_table(TABLE)
    since = parse_since(a.since)
    until = parse_since(a.until)
    snaps = snapshots_of(t)
    prev_ids = set()
    run_rows = {}   # payment_id -> (seq, occurredAt, snapshot_ms)
    lines = []
    for s in snaps:
        rows = rows_at(t, s.snapshot_id)
        ids = {r["payment_id"]: r for r in rows}
        new = [ids[k] for k in ids.keys() - prev_ids]
        prev_ids = set(ids.keys())
        if since and s.timestamp_ms < since:
            continue
        if until and s.timestamp_ms > until:
            continue
        mine = [r for r in new if (r["reproRun"] or "app") == a.run]
        seqs = sorted(r["reproSeq"] for r in mine if r["reproSeq"] is not None)
        lat = [s.timestamp_ms - occurred_ms(r["occurredAt"]) for r in mine if occurred_ms(r["occurredAt"])]
        for r in mine:
            run_rows[r["payment_id"]] = (r["reproSeq"], r["occurredAt"], s.timestamp_ms)
        seq_txt = ""
        if seqs:
            seq_txt = f" seq {seqs[0]}..{seqs[-1]}" if len(seqs) > 3 else f" seq {seqs}"
        lat_txt = f" 지연 min {min(lat)/1000:.1f}s max {max(lat)/1000:.1f}s" if lat else ""
        lines.append(f"{utc_str(s.timestamp_ms)} snapshot {s.snapshot_id}: 새 행 {len(new)}개, {a.run} {len(mine)}개{seq_txt}{lat_txt}")
    print("\n".join(lines) if lines else "(해당 스냅샷 없음)")

    lats = [snap - occurred_ms(occ) for (_, occ, snap) in run_rows.values() if occurred_ms(occ)]
    print(f"\n{a.run}: 적재 행 {len(run_rows)}개")
    if lats:
        print(f"지연 중앙값 {statistics.median(lats)/1000:.1f}s, 최대 {max(lats)/1000:.1f}s, 최소 {min(lats)/1000:.1f}s")
    csv_path = a.csv or os.path.join(ROOT, "logs", f"publish-{a.run}.csv")
    if a.run != "app" and os.path.exists(csv_path):
        with open(csv_path) as f:
            sent = [r for r in csv.DictReader(f) if r["run"] == a.run]
        sent_seqs = {int(r["seq"]) for r in sent}
        got = {seq for (seq, _, _) in run_rows.values() if seq is not None}
        missing = sorted(sent_seqs - got)
        print(f"보낸 {len(sent_seqs)}개, 적재 {len(got)}개, 빠진 순번 {len(missing)}개: {missing[:50]}{' ...' if len(missing) > 50 else ''}")
        dup = len([1 for _ in run_rows]) - len(got)
        if dup:
            print(f"순번 중복 행 {dup}개")


def main():
    p = argparse.ArgumentParser()
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("create")
    sp = sub.add_parser("snapshots")
    sp.add_argument("--since", default=None)
    rp = sub.add_parser("report")
    rp.add_argument("--run", required=True)
    rp.add_argument("--since", default=None, help="UTC, 이 시각 뒤 스냅샷만")
    rp.add_argument("--until", default=None, help="UTC")
    rp.add_argument("--csv", default=None)
    a = p.parse_args()
    {"create": cmd_create, "snapshots": cmd_snapshots, "report": cmd_report}[a.cmd](a)


if __name__ == "__main__":
    main()
