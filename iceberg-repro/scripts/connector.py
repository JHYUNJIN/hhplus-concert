#!/usr/bin/env python3
"""커넥터를 지우고 다시 만든다(=재시작). 시나리오 시작 시각을 logs/scenarios.log에 남긴다.

예)
  python3 scripts/connector.py recreate --scenario S2
  python3 scripts/connector.py recreate --scenario S5 --set iceberg.kafka.session.timeout.ms=90000
  python3 scripts/connector.py recreate --base avro.json --scenario A1   # Avro 분석 토픽
  python3 scripts/connector.py status
  python3 scripts/connector.py delete
"""
import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone, timedelta

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
CONNECT = os.environ.get("CONNECT_URL", "http://localhost:8083")
NAME = os.environ.get("CONNECTOR_NAME", "iceberg-sink")
KST = timezone(timedelta(hours=9))


def call(method, path, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(CONNECT + path, data=data, method=method,
                                 headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            raw = r.read()
            return r.status, (json.loads(raw) if raw else None)
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, raw.decode(errors="replace")


def now_str():
    n = datetime.now(timezone.utc)
    return n.strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z", n.astimezone(KST).strftime("%Y-%m-%d %H:%M:%S.%f")[:-3] + " KST"


def delete():
    code, _ = call("DELETE", f"/connectors/{NAME}")
    print("DELETE", code)
    for _ in range(60):
        code, _ = call("GET", f"/connectors/{NAME}")
        if code == 404:
            return
        time.sleep(1)
    sys.exit("connector still present after delete")


def build_config(overrides, base="base.json"):
    with open(os.path.join(ROOT, "connectors", base)) as f:
        cfg = json.load(f)
    for kv in overrides:
        k, v = kv.split("=", 1)
        cfg[k] = v
    cfg["name"] = NAME
    return cfg


def recreate(scenario, overrides, base="base.json"):
    delete()
    time.sleep(5)
    cfg = build_config(overrides, base)
    utc, kst = now_str()
    code, body = call("POST", "/connectors", {"name": NAME, "config": cfg})
    print("POST", code, json.dumps(body)[:300])
    if code not in (200, 201):
        sys.exit(1)
    line = f"{utc}\t{kst}\t{scenario}\tconnector-created\toverrides={overrides}"
    with open(os.path.join(ROOT, "logs", "scenarios.log"), "a") as f:
        f.write(line + "\n")
    print(line)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("cmd", choices=["recreate", "delete", "status", "config"])
    p.add_argument("--scenario", default="-")
    p.add_argument("--set", action="append", default=[])
    p.add_argument("--base", default="base.json", help="connectors/ 아래 기본 설정 파일(예: avro.json)")
    a = p.parse_args()
    if a.cmd == "recreate":
        recreate(a.scenario, a.set, a.base)
    elif a.cmd == "delete":
        delete()
    elif a.cmd == "status":
        print(json.dumps(call("GET", f"/connectors/{NAME}/status")[1], indent=1))
    elif a.cmd == "config":
        print(json.dumps(call("GET", f"/connectors/{NAME}/config")[1], indent=1))


if __name__ == "__main__":
    main()
