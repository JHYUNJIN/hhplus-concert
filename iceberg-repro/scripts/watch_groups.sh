#!/usr/bin/env bash
# cg-control-* 그룹 상태와 멤버를 5초마다 시각과 함께 남긴다.
# 사용: scripts/watch_groups.sh [출력파일]   (기본 logs/groups.log, Ctrl+C로 끝냄)
# kafka-consumer-groups는 --members와 --state를 한 번에 받지 않아 두 번 부른다.
set -u
OUT="${1:-$(dirname "$0")/../logs/groups.log}"
BROKER_CONTAINER="${BROKER_CONTAINER:-broker1}"
BS="${BS:-broker1:29092}"
INTERVAL="${INTERVAL:-5}"
while true; do
  start=$(date +%s)
  ts_utc=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  ts_kst=$(TZ=Asia/Seoul date +%H:%M:%S)
  state=$(docker exec "$BROKER_CONTAINER" kafka-consumer-groups --bootstrap-server "$BS" --describe --all-groups --state 2>/dev/null | grep -E '^\S+\s' | grep -E 'cg-control-|^GROUP')
  members=$(docker exec "$BROKER_CONTAINER" kafka-consumer-groups --bootstrap-server "$BS" --describe --all-groups --members 2>/dev/null | grep -E 'cg-control-|^GROUP')
  {
    echo "=== $ts_utc ($ts_kst KST)"
    echo "--- state"
    echo "$state"
    echo "--- members"
    echo "$members"
  } >> "$OUT"
  el=$(( $(date +%s) - start ))
  sl=$(( INTERVAL - el ))
  [ "$sl" -gt 0 ] && sleep "$sl"
done
