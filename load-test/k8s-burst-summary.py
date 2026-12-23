#!/usr/bin/env python3
"""k8s-burst.sh 결과 요약. 사용: python3 load-test/k8s-burst-summary.py load-test/results/k8s-fixed1 ..."""
import csv, json, re, statistics, sys
from datetime import datetime, timedelta, timezone


def pct(xs, p):
    xs = sorted(xs)
    return xs[min(len(xs) - 1, int(round(p / 100 * (len(xs) - 1))))] if xs else float('nan')


KST = timezone(timedelta(hours=9))


def epoch(s):  # JDBC URL 의 serverTimezone=Asia/Seoul 때문에 KST 벽시계 시각으로 저장된다
    return datetime.strptime(s, '%Y-%m-%d %H:%M:%S.%f' if '.' in s else '%Y-%m-%d %H:%M:%S').replace(tzinfo=KST).timestamp()


def num(v):  # 빈 집계(SUM)는 NULL 로 찍힌다
    return int(v) if v and v != 'NULL' else 0


def metric(summary, name):
    m = summary['metrics'].get(name, {})
    return m.get('values', m)


for d in sys.argv[1:]:
    k6 = open(f'{d}/k6.txt').read()
    start = int(re.search(r'BURST_START=(\d+)', k6).group(1)) / 1000
    end = int(re.search(r'BURST_END=(\d+)', k6).group(1)) / 1000
    s = json.load(open(f'{d}/summary.json'))
    acc, my = metric(s, 'accept_duration'), metric(s, 'mypage_duration')
    outcomes = {o: metric(s, f'accept_result{{outcome:{o}}}').get('count', 0) for o in ['accepted', 'rejected', 'error']}

    jobs = [r for r in csv.reader(open(f'{d}/jobs.tsv'), delimiter='\t')]
    done = [(epoch(r[3]), epoch(r[4])) for r in jobs if r[1] == 'COMPLETED' and r[4] != 'NULL']
    burst = [(c, f) for c, f in done if c >= start - 1]
    e2e = [f - c for c, f in burst]
    last = max(f for _, f in burst)
    status = {}
    for r in jobs:
        status[r[1]] = status.get(r[1], 0) + 1

    rows = list(csv.DictReader(open(f'{d}/timeline.tsv'), delimiter='\t'))
    in_window = [r for r in rows if start <= int(r['ts']) <= last]
    pod_seconds = sum(num(r['worker_ready']) * 5 for r in in_window)
    max_workers = max(num(r['worker_ready']) for r in rows)
    first_up = next((int(r['ts']) - start for r in rows if int(r['ts']) >= start and num(r['worker_desired']) > num(rows[0]['worker_desired'])), None)
    first_ready = next((int(r['ts']) - start for r in rows if int(r['ts']) >= start and num(r['worker_ready']) > num(rows[0]['worker_ready'])), None)
    max_backlog = max(num(r['pending']) + num(r['processing']) for r in rows)
    back_to_min = next((int(r['ts']) - last for r in rows if int(r['ts']) > last and num(r['worker_ready']) == num(rows[0]['worker_ready'])), None)

    print(f'== {d.rstrip("/").split("/")[-1]}')
    print(f'  접수: {outcomes} | p95 {acc["p(95)"]:.1f}ms max {acc["max"]:.1f}ms | 마이페이지 p95 {my["p(95)"]:.1f}ms')
    print(f'  작업: {status} | 폭주 구간 {len(burst)}건 접수→완료 med {statistics.median(e2e):.1f}s p95 {pct(e2e, 95):.1f}s max {max(e2e):.1f}s')
    print(f'  다 비운 시점: 폭주 종료 후 {last - end:.0f}s (시작 후 {last - start:.0f}s) | 최대 적체 {max_backlog}')
    print(f'  워커: 최대 {max_workers}개 | 첫 확장 결정 +{first_up}s, 첫 새 파드 준비 +{first_ready}s | 처리 동안 워커 파드·초 {pod_seconds} | 다 비운 뒤 최소로 복귀 +{back_to_min}s')
