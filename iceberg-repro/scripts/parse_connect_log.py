#!/usr/bin/env python3
"""Connect 로그(logs/connect.log)에서 제어 그룹 참여·커밋 관련 줄의 시각을 뽑는다.

예)
  python3 scripts/parse_connect_log.py --from 2026-12-16T12:00:00 --to 2026-12-16T12:20:00
  python3 scripts/parse_connect_log.py --from ... --summary      # 그룹별 요약만
  python3 scripts/parse_connect_log.py --from ... --raw           # 원문 줄 그대로

시각은 로그 원문(컨테이너 UTC)이고, 출력에 KST를 같이 붙인다.
--t0를 주면 그 시각(UTC)부터 몇 초 뒤인지 같이 적는다.
"""
import argparse
import os
import re
from collections import defaultdict, OrderedDict
from datetime import datetime, timedelta

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)

LINE = re.compile(r"^\[(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2},\d{3})\] (\w+) \[([^\]]*)\] (.*)$")
GROUP = re.compile(r"groupId=([^\],]+)")

PATTERNS = OrderedDict([
    ("join_send", re.compile(r"\(Re-\)joining group")),
    ("member_id_required", re.compile(r"MEMBER_ID_REQUIRED")),
    ("join_resp", re.compile(r"Received successful JoinGroup response")),
    ("joined", re.compile(r"Successfully joined group with generation")),
    ("synced", re.compile(r"Successfully synced group in generation")),
    ("unknown_member", re.compile(r"coordinator is not aware of this member|UNKNOWN_MEMBER_ID|member id .* is not valid")),
    ("join_failed", re.compile(r"JoinGroup failed|SyncGroup failed")),
    ("hb_failed", re.compile(r"Attempt to heartbeat failed|heartbeat .* failed")),
    ("assigned", re.compile(r"Adding newly assigned partitions|Notifying assignor about the new Assignment")),
    ("leave", re.compile(r"LeaveGroup|Resetting generation")),
    ("leader", re.compile(r"Task elected leader")),
    ("start_commit", re.compile(r"Started new commit with commit-id")),
    ("recv_start_commit", re.compile(r"Received event of type: START_COMMIT")),
    ("send_data", re.compile(r"Sending event of type: DATA_(WRITTEN|COMPLETE)")),
    ("commit_ready", re.compile(r"Commit \S+ (not )?ready")),
    ("commit_timeout", re.compile(r"Commit timeout reached")),
    ("commit_table", re.compile(r"Commit complete to table|Nothing to commit to table")),
    ("commit_done", re.compile(r"Commit \S+ complete, committed to \d+ table")),
    ("commit_failed", re.compile(r"Commit failed")),
    ("worker_props", re.compile(r"Worker properties not loaded")),
    ("task_state", re.compile(r"Task .* (failed|is being killed)|ERROR")),
])


def parse_ts(s):
    return datetime.strptime(s, "%Y-%m-%d %H:%M:%S,%f")


def parse_arg_ts(s):
    s = s.replace("Z", "").replace("T", " ")
    for fmt in ("%Y-%m-%d %H:%M:%S.%f", "%Y-%m-%d %H:%M:%S", "%Y-%m-%d %H:%M"):
        try:
            return datetime.strptime(s, fmt)
        except ValueError:
            pass
    raise SystemExit(f"bad time: {s}")


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--log", default=os.path.join(ROOT, "logs", "connect.log"))
    p.add_argument("--from", dest="frm", default=None, help="UTC")
    p.add_argument("--to", default=None, help="UTC")
    p.add_argument("--t0", default=None, help="UTC 기준 시각(재시작 시각)")
    p.add_argument("--summary", action="store_true")
    p.add_argument("--raw", action="store_true")
    p.add_argument("--kinds", default=None, help="쉼표로 구분한 종류만")
    p.add_argument("--all-groups", action="store_true", help="cg-control- 밖의 그룹 줄도 포함")
    a = p.parse_args()
    frm = parse_arg_ts(a.frm) if a.frm else None
    to = parse_arg_ts(a.to) if a.to else None
    t0 = parse_arg_ts(a.t0) if a.t0 else frm
    kinds = set(a.kinds.split(",")) if a.kinds else None

    per_group = defaultdict(lambda: defaultdict(list))
    rows = []
    with open(a.log, errors="replace") as f:
        for line in f:
            m = LINE.match(line.rstrip("\n"))
            if not m:
                continue
            ts = parse_ts(m.group(1))
            if frm and ts < frm:
                continue
            if to and ts > to:
                break
            level, thread, msg = m.group(2), m.group(3), m.group(4)
            g = GROUP.search(msg)
            group = g.group(1) if g else "-"
            for kind, pat in PATTERNS.items():
                if kinds and kind not in kinds:
                    continue
                if not pat.search(msg):
                    continue
                if group != "-" and not group.startswith("cg-control-") and not a.all_groups:
                    if kind not in ("task_state",):
                        continue
                if kind == "task_state" and level not in ("ERROR",) and "failed" not in msg:
                    continue
                rows.append((ts, kind, thread, group, level, msg, line.rstrip("\n")))
                per_group[group][kind].append(ts)
                break

    if not a.summary:
        for ts, kind, thread, group, level, msg, raw in rows:
            rel = f"+{(ts - t0).total_seconds():7.1f}s" if t0 else ""
            kst = (ts + timedelta(hours=9)).strftime("%H:%M:%S.%f")[:-3]
            if a.raw:
                print(f"{rel} {raw}")
            else:
                short = msg if len(msg) < 220 else msg[:220] + "..."
                print(f"{ts.strftime('%H:%M:%S.%f')[:-3]}Z {kst}KST {rel} {kind:17s} {thread[:40]:40s} {short}")

    print("\n== 그룹별 요약 (+초는 t0 기준)")
    threads = {}
    for ts, kind, thread, group, level, msg, raw in rows:
        if thread.startswith("task-thread") and group not in threads:
            threads[group] = thread
    for group, d in per_group.items():
        if group.startswith("cg-control-") and not group.endswith("-coord"):
            attempts = len(d.get("join_send", [])) - len(d.get("member_id_required", []))
            synced = d.get("synced", [])
            first_sync = f"+{(synced[0] - t0).total_seconds():.1f}s" if synced and t0 else "없음"
            last_seen = max(v[-1] for v in d.values())
            print(f"  [{threads.get(group, '?')}] {group}: JoinGroup 시도 {attempts}번(재참여 {max(attempts - 1, 0)}번), "
                  f"참여 완료(synced) {first_sync}, unknown_member {len(d.get('unknown_member', []))}번, "
                  f"마지막 줄 +{(last_seen - t0).total_seconds():.1f}s")
    for group, d in per_group.items():
        parts = []
        for kind in PATTERNS:
            if kind in d:
                v = d[kind]
                first = (v[0] - t0).total_seconds() if t0 else 0
                parts.append(f"{kind}={len(v)}(first +{first:.1f}s)")
        print(f"{group}: " + ", ".join(parts))


if __name__ == "__main__":
    main()
