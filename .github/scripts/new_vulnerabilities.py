"""PR 이 새로 들여온 라이브러리 취약점을 찾는다. HIGH 이상이 있으면 실패한다.

    python3 new_vulnerabilities.py base.txt head.txt

입력은 `gradlew dependencies --configuration runtimeClasspath` 출력이다.
원래 있던 취약점은 막지 않는다. 막으면 관계없는 PR 까지 전부 합칠 수 없게 된다.
취약점 정보는 공개 데이터베이스 https://osv.dev 에서 조회한다.
"""
import json
import re
import sys
import urllib.request

API = "https://api.osv.dev/v1"
BLOCK = {"HIGH", "CRITICAL"}
LINE = re.compile(r"[+\\]--- ([\w.\-]+):([\w.\-]+)(?::([^\s]+))?(?: -> ([^\s]+))?")


def libraries(path):
    found = {}
    for line in open(path, encoding="utf-8"):
        m = LINE.search(line)
        if not m or line.rstrip().endswith("(c)"):  # (c) = 버전 제약일 뿐 실제 라이브러리가 아님
            continue
        group, name, asked, resolved = m.groups()
        version = resolved or asked
        if version:
            found[f"{group}:{name}"] = version
    if not found:
        sys.exit(f"{path} 에서 라이브러리를 찾지 못했습니다. 검사를 통과시키지 않습니다.")
    return found


def call(path, body=None):
    data = json.dumps(body).encode() if body else None
    request = urllib.request.Request(API + path, data, {"Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=60) as response:
        return json.load(response)


def vulnerabilities(libs):
    """{(라이브러리, 취약점 ID)}"""
    items = sorted(libs.items())
    queries = [{"package": {"ecosystem": "Maven", "name": n}, "version": v} for n, v in items]
    results = call("/querybatch", {"queries": queries})["results"]
    return {(n, v["id"]) for (n, _), r in zip(items, results) for v in r.get("vulns", [])}


def main(base_path, head_path):
    base, head = libraries(base_path), libraries(head_path)
    before = vulnerabilities(base)
    after = before if base == head else vulnerabilities(head)
    new = sorted(after - before)
    print(f"라이브러리 {len(head)}개 | 취약점 {len(before)}건 → {len(after)}건 | 새로 생김 {len(new)}건")

    blocked = 0
    for library, vuln_id in new:
        detail = call(f"/vulns/{vuln_id}")
        # 등급이 없으면 안전하다고 볼 수 없으므로 막고, 사람이 판단하게 한다
        severity = (detail.get("database_specific") or {}).get("severity") or "UNKNOWN"
        stop = severity in BLOCK or severity == "UNKNOWN"
        blocked += stop
        print(f"{'막음' if stop else '알림'} | {severity} | {library} {head[library]} | {vuln_id} | {detail.get('summary', '')}")
    if blocked:
        sys.exit(f"이 PR 이 위험한 취약점 {blocked}건을 새로 들여옵니다.")


if __name__ == "__main__":
    main(*sys.argv[1:3])
