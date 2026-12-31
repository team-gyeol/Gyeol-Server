# 🚁 Gyeol — 드론 부품 AI 판독 서비스 백엔드

<img src=".github/images/hero.svg" width="100%" alt="Gyeol 드론 부품 AI 판독 서비스 백엔드. 처리량 40.5% 향상, AI 서버 장애 중 조회 성공률 39%에서 100%로 개선">

> 🧭 드론 정비 현장의 육안 검사를 AI로 대체하는 서비스입니다. 현장에서 사진을 올리면 부품 4종을 자동으로 판독해야 했는데, 인증·데이터 관리와 Mask R-CNN 추론은 필요한 자원의 성격이 전혀 달랐습니다. 저는 **백엔드 전체**를 맡아 서비스 구조 설계부터 서버 간 통신, 배포 환경 이전, 부하 테스트와 성능 개선, 장애 격리, 배포 자동화와 보안까지 직접 결정하고 수행했습니다.

<table>
<tr>
<td width="33%" valign="top">

**🙋 내 역할**

백엔드 전체 — 구조 설계, 서버 간 통신·타임아웃 정책, 이미지 전달 구조, 배포 환경 이전, 부하 테스트·성능 개선, 장애 재현·격리, 비동기 처리, CI/CD·무중단 배포, 보안 점검

</td>
<td width="33%" valign="top">

**📈 핵심 성과**

처리량 17 → 23.9 RPS **(+40.5%)**

응답 시간 중앙값 **−33.2%** · DB 저장 단계 **−91.2%**

AI 서버 장애 중 조회 성공률 **39% → 100%**

자동 테스트 **0 → 76개**

</td>
<td width="33%" valign="top">

**🏆 수상**

2025 경기 RISE 지산학융합캡스톤 경진대회 **최우수상(2등)**

</td>
</tr>
</table>

**Stack** `Java 21` `Spring Boot 3.5` `WebClient (WebFlux)` `FastAPI` `Mask R-CNN` `GCP Cloud Run` `GCS` `Cloud SQL` `GitHub Actions` `Prometheus` `Grafana` `k6` `Resilience4j` `Kafka` `Redis` `Testcontainers` `Kubernetes` `KEDA` `Nginx` `ModSecurity`

---

## 📱 실행 화면

운영 중인 [서비스](https://gyeol-three.vercel.app)에 드론 사진을 올려 분석한 화면과, 그때 서버가 보낸 응답입니다.

### 웹 화면

<table>
<tr>
<td width="50%" valign="top">

<img src=".github/images/web-home.png" width="100%" alt="Gyeol 홈 화면">

<sub>홈</sub>

</td>
<td width="50%" valign="top">

<img src=".github/images/web-upload.png" width="100%" alt="드론 사진 한 장을 고른 이미지 분석 화면">

<sub>사진 올리기</sub>

</td>
</tr>
</table>

<img src=".github/images/web-result.png" width="100%" alt="분석 결과 화면. 몸체 1개, 프로펠러 4개, 카메라 1개, 다리 2개를 찾아 색으로 칠했다.">

<sub>분석 결과 — AI가 찾은 부품을 색으로 칠하고 개수를 셉니다</sub>

<img src=".github/images/web-history.png" width="100%" alt="지난 분석 3건이 나열된 드론 히스토리 화면">

<sub>드론 히스토리 — 지난 분석을 다시 볼 수 있습니다</sub>

### API 응답

실제 응답을 보기 좋게 옮겼고, 이미지 주소는 줄였습니다.

<img src=".github/images/api-analyze.png" width="100%" alt="POST /api/images/analyze 200 응답. 부품별 개수와 결과 이미지 주소가 들어 있다.">

<sub>사진 분석 — 위 분석 결과 화면에 쓰인 응답</sub>

<img src=".github/images/api-history.png" width="100%" alt="GET /api/mypage/images 200 응답. 분석 기록과 전체 개수가 들어 있다.">

<sub>분석 기록 조회 — 페이지 정보 일부는 생략</sub>

<img src=".github/images/api-reject.png" width="100%" alt="HTML 파일을 drone.jpg로 이름만 바꿔 올리자 400으로 거절한 응답">

<sub>사진인 척한 HTML 파일은 저장하지 않고 거절합니다</sub>

---

## 🏗 시스템 구조

<img src=".github/images/architecture.svg" width="100%" alt="시스템 구조. Spring Boot API와 FastAPI AI 서버를 분리하고 GCS에 이미지를 저장하며, 서버 사이에는 URL만 전달한다. AI 서버 호출은 서킷 브레이커로 보호하고, Kafka 비동기 분석은 선택 기능이다.">

- **서비스 분리** — 인증·조회는 가볍지만 자주 일어나고, 추론은 무겁지만 드뭅니다. 한 프로세스에 두면 추론 부하가 전체 응답을 끌어내리고 확장 단위도 묶이기 때문에 Spring Boot와 FastAPI를 나눠 Cloud Run에 각각 배포했습니다.
- **URL만 전달** — 수 MB의 이미지를 서버끼리 직접 주고받지 않고, GCS를 공용 저장소로 두고 URL만 넘깁니다. 요청 크기가 수백 바이트로 줄었습니다.
- **장애 격리** — AI 서버 호출을 서킷 브레이커로 감싸고 요청을 Virtual Thread로 처리해, AI 서버가 느려져도 조회 API가 함께 멈추지 않습니다.
- **선택 기능** — Kafka 비동기 분석과 Redis를 쓰는 로그아웃 토큰 무효화는 구현과 테스트를 마치고 기본값은 꺼 두었습니다.

### 모두 켰을 때의 전체 흐름

<img src=".github/images/flow-all.svg" width="100%" alt="모두 켰을 때의 전체 흐름. 배포는 GitHub Actions가 새 버전을 확인한 뒤 바꾼다. 사용자의 사진은 Nginx 방화벽과 Spring 접수 서버를 지나 GCS와 DB에 저장되고 바로 작업 번호를 받는다. 작업은 Kafka를 거쳐 워커가 AI 서버에 맡기고, 결과를 DB에 저장한다.">

선택 기능과 방화벽까지 모두 켜면 요청이 이렇게 흐릅니다. 파란 실선은 운영 중인 구성이고, 보라 점선은 구현해서 로컬에서 검증한 구성입니다.

- **배포** — PR 검사를 통과한 코드만 `main`에 합치고, 새 버전을 먼저 확인한 뒤 사용자 요청을 넘깁니다.
- **접수 (파란 번호)** — 방화벽과 로그인 확인을 지난 사진을 저장하고, 작업 번호를 바로 돌려줍니다.
- **분석 (회색 번호)** — 오래 걸리는 AI 판독은 Kafka와 워커가 뒤에서 처리합니다. 사용자는 작업 번호로 결과를 조회합니다.

### 데이터 구조 (ERD)

<img src=".github/images/erd.svg" width="100%" alt="Gyeol ERD. 사용자 한 명은 올린 사진, 분석 결과, 비동기 분석 작업을 여러 개 가진다. 올린 사진 하나에는 분석 결과가 최대 하나 있고, 비동기 분석 작업은 올린 사진과 분석 결과를 각각 최대 하나씩 가리킨다.">

- **원본과 결과 분리** — 올린 사진과 분석 결과를 다른 테이블에 저장합니다. 사진 파일은 GCS에 두고 DB에는 주소만 남깁니다.
- **작업 테이블이 곧 아웃박스** — 비동기 분석 요청은 `analysis_job`에 먼저 저장한 뒤 Kafka로 보냅니다. `dispatched`로 전송 여부를 확인해, 보내지 못한 작업만 다시 보냅니다.
- **동시 처리 방지** — 두 워커가 같은 작업을 동시에 끝내려 하면 `version`(낙관적 락)이 나중 저장을 막습니다.

---

## 🔍 문제 해결 과정

### 1. 무거운 추론이 일반 API를 끌어내리지 않게

> ❓ 수 초가 걸리는 Mask R-CNN 추론이 인증·조회 같은 일반 API까지 느리게 만들 수 있었습니다.

하나의 서버로 합치는 방법과 서비스를 나누는 방법을 비교한 뒤 서비스를 분리했습니다. 분리하면 네트워크 구간이 늘어나는 대가가 따르기 때문에, 그 구간을 다음과 같이 설계했습니다.

<img src=".github/images/timeout.svg" width="100%" alt="타임아웃 정책. 연결은 10초, 응답은 60초로 나눠 연결 실패는 빨리 포기하고 무거운 추론은 기다린다.">

- **WebClient**로 서버 간 호출 — 여러 장은 병렬로 처리합니다. 결과까지 받아 응답하는 구조라 요청 스레드는 그동안 기다립니다.
- 타임아웃은 **연결 10초 / 응답 60초**로 분리 — 연결 실패는 상대 서버가 죽었다는 뜻이라 빨리 포기하고, 응답 지연은 정상적인 무거운 추론일 수 있어 기다립니다.

> ✅ 추론과 일반 API가 자원을 나눠 쓰지 않게 되었습니다. 다만 추론이 느려질 때 Spring 서버의 스레드가 묶이는 문제는 남아 있었고, 이후 장애를 재현해 해결했습니다(4번).

### 2. 반복되는 서버 다운 — AWS에서 GCP Cloud Run으로

> ❓ 운영 중 AWS 서버가 반복적으로 다운되었고, 설정을 바꿔도 다운이 반복되었습니다.

원인을 사용 중인 티어의 물리적 한계로 판단했고, 제한된 예산으로는 사양을 올릴 수 없어 GCP Cloud Run으로 이전했습니다. 이전하면서 S3 연동 코드를 GCS용으로 바꿨고, GitHub Actions와 Jib으로 Cloud Run 배포를 자동화했습니다. 지금은 이 배포를 블루그린 방식으로 바꿨습니다(7번).

### 3. 부하 테스트로 찾은 진짜 병목

<img src=".github/images/bottleneck.svg" width="100%" alt="병목을 찾은 과정. 계측, 부하 테스트, 가설 7개 검증을 거쳐 Reactor Netty 커넥션 풀 포화가 근본 원인임을 확인하고 세 가지를 함께 적용했다.">

2026년 8월, Actuator와 Micrometer로 지표를 수집해 Prometheus·Grafana로 관찰하며, 가상 사용자 50명 조건의 k6 부하 테스트를 진행했습니다. 병목 가설을 하나씩 검증한 끝에 근본 원인이 **Reactor Netty 커넥션 풀 포화**임을 찾았습니다. 대기 중인 요청이 평균 26.6건 쌓여 있었습니다.

- 커넥션 풀 조정 — 기본값 16개에서 100개로
- GCS 업로드를 요청 한 번으로 통합 — 2MB 이하 사진
- 블로킹되는 JPA 저장을 이벤트 루프에서 분리

<img src=".github/images/result.svg" width="100%" alt="튜닝 전후 비교. 처리량 17.0에서 23.9 RPS로 40.5% 증가, 응답 시간 중앙값 2.62초에서 1.75초로 33.2% 감소, DB 저장 단계 102ms에서 9ms로 91.2% 감소.">

같은 조건에서 튜닝 전후만 비교한 값입니다. 12월에 Java 21·Spring Boot 3.5로 올릴 때도 업그레이드 전후 처리량이 같은 것을 확인했습니다. 가설별 검증 과정은 [성능 개선 리포트](https://github.com/team-gyeol/Gyeol-Server/blob/main/docs/performance-report.md)에 정리했습니다.

### 4. AI 서버 장애가 일반 API로 번지지 않게 (2026.12 고도화)

> ❓ AI 서버가 느려지면 응답을 기다리는 요청이 Spring 서버의 스레드 200개를 모두 붙잡았습니다. AI 서버 응답을 2분 동안 30초로 지연시켜 재현하자, AI와 관계없는 마이페이지 조회까지 61%가 실패했습니다.

구조를 바꾸기 전에 안전망부터 만들었습니다. 실행되는 테스트가 하나도 없던 프로젝트에 Testcontainers로 실제 MySQL을 띄우는 통합 테스트를 만들었고, 그 과정에서 토큰 재발급이 항상 실패하던 문제를 포함해 버그 4개를 찾아 고쳤습니다. 이후 Kafka·Redis까지 넓혀 지금은 테스트 76개, 라인 커버리지 86%입니다.

<img src=".github/images/outage.svg" width="100%" alt="AI 서버 응답을 2분간 30초로 지연시킨 실험. 기존 방식은 마이페이지 조회 성공률이 0%까지 떨어져 장애 구간 전체로 39%였고, 현재 구조는 100%를 유지했다. 분석 요청 응답 시간 중앙값은 53.9초에서 0.03초로 줄었으며 대부분 즉시 503으로 안내한다.">

무엇이 어떤 효과를 냈는지 알 수 있도록, 같은 장애 조건에서 하나씩 바꿔 가며 비교했습니다.

| 장애 2분 동안 | 기존 (스레드 200) | Virtual Thread | Virtual Thread와 서킷 브레이커 |
| --- | --- | --- | --- |
| 마이페이지 조회 성공률 | 39% | **100%** | 100% |
| 분석 요청 응답 시간 중앙값 | 53.9초 | 45.0초 | **0.03초** (대부분 즉시 503) |

- **Virtual Thread (Java 21)** — 대기 중인 요청이 스레드를 고갈시키지 않아 장애가 다른 API로 번지지 않습니다. 평상시 처리량은 늘지 않았습니다.
- **서킷 브레이커 (Resilience4j)** — Virtual Thread만으로는 분석 요청이 여전히 45초씩 기다렸습니다. 최근 20건 중 절반 이상이 실패하거나 5초를 넘기면 10초 동안 호출을 멈추고, 바로 503과 재시도 시간을 알려 줍니다. 그 뒤 5건만 시험으로 보내 회복을 확인합니다.
- **벌크헤드 (Resilience4j)** — 스레드 상한이 사라지자 요청 400개가 한꺼번에 GCS 업로드로 몰려 35ms이던 업로드가 1.2초로 느려졌습니다. 동시에 업로드하는 수를 100건으로 제한했습니다.

### 5. 거절 대신 접수 — Kafka 비동기 분석

> ❓ 서킷 브레이커로 서버는 지켰지만, 같은 2분 동안 분석 요청 1,854건은 거절되거나 실패했습니다.

요청을 받으면 작업 번호만 바로 돌려주고, 실제 분석은 Kafka 워커가 나중에 처리하는 API를 추가했습니다.

<img src=".github/images/async.svg" width="100%" alt="비동기 분석 흐름. 접수 API가 원본과 작업을 저장하고 202와 작업 번호를 바로 응답한다. 저장이 확정된 작업은 Kafka로 보내고 워커가 AI 서버를 호출해 결과를 저장한다. 같은 장애에서 접수 실패가 1,854건에서 0건으로 줄었다.">

- **유실 방지** — DB 저장이 확정된 뒤 Kafka로 보내고, 전송이 확인되지 않은 작업은 다시 보냅니다(아웃박스).
- **중복 방지** — 같은 메시지가 여러 번 와도 이미 끝난 작업은 건너뜁니다.
- **실패 처리** — 간격을 늘려 가며 최대 5분 재시도하고, 끝내 실패하면 별도 토픽(DLT)에 보관합니다.

> ✅ 같은 장애에서 접수 실패 **1,854건 → 0건**, 접수 응답 p95 **28ms**. 장애 중 접수한 2,400건도 회복 후 모두 처리했습니다. 대신 결과는 평균 약 2분 뒤에 나옵니다. 로컬에서 구현하고 측정한 결과이며, 서비스에 적용하려면 Kafka 운영 환경과 프론트엔드 변경이 필요해 기본값은 꺼 두었습니다.

### 6. 쌓인 작업만큼 워커를 늘리기 — Kubernetes와 KEDA (로컬 실습)

접수 API와 처리 워커를 나누고, Kafka에 쌓인 작업 수에 따라 워커를 1\~4개로 조절했습니다. 처음에는 워커가 늘 때마다 Kafka가 작업을 다시 나누느라 처리가 약 90초 멈췄고, 컨슈머 설정을 고쳐 대기열을 비우는 시간을 **153초에서 82초**로 줄였습니다.

<img src=".github/images/autoscaling.svg" width="100%" alt="1분간 몰린 작업을 비우는 데 걸린 시간. 몰림이 끝난 뒤 워커 1개 고정은 141초, KEDA 자동 확장은 82초, 워커 4개 고정은 31초 걸렸다.">

평소에는 워커를 1개만 띄워 두면서도, 1분간 몰린 작업을 비우는 시간은 1개 고정일 때의 141초에서 **82초**로 줄었습니다. 다만 미리 4개를 띄워 둔 쪽은 31초로 더 빨랐습니다. 새 워커가 준비되는 데 약 70초가 걸리기 때문에, 자동 확장은 그보다 오래 이어지는 부하에 알맞다는 것을 확인했습니다.

> 4\~6번은 맥북 1대에서 가짜 AI 서버로 측정했습니다. 절대값보다 같은 조건에서의 차이를 보여 주는 수치입니다.

### 7. 확인을 통과한 버전만 사용자에게 — CI와 블루그린 배포

> ❓ `main`에 합치면 테스트 없이 바로 배포되고, 새 버전이 정상인지 확인하기 전에 사용자 요청이 넘어가는 구조였습니다.

<img src=".github/images/flow-deploy.svg" width="100%" alt="코드가 사용자에게 가기까지. PR에서 자동 검사 3개를 통과해야 합칠 수 있고, 배포 버튼을 누르면 새 버전을 요청 없이 띄워 확인한 뒤 요청을 한 번에 넘긴다. 문제가 생기면 이전 버전이 계속 요청을 받는다.">

- **합치기 전 검사** — 테스트, 새로 들어온 라이브러리의 취약점, 코드에 섞인 비밀값을 검사합니다. 하나라도 실패하면 `main`에 합칠 수 없습니다.
- **블루그린 배포** — 새 버전을 사용자 요청 없이 먼저 띄웁니다. DB까지 연결됐는지, 로그인 없는 조회가 막히는지, 개발용 API가 닫혀 있는지 확인한 뒤 한 번에 넘깁니다. 넘긴 뒤 확인에 실패하면 이전 버전으로 되돌립니다.
- **블루그린을 고른 이유** — 롤링은 비용 때문에 서버 1대로 운영하는 환경에 맞지 않았고, 카나리는 사용자가 적어 일부 요청만으로 문제를 알아채기 어려웠습니다.

> ✅ 운영에 적용해 새 버전 확인과 요청 전환이 정상 동작하는 것을 확인했습니다. 실패했을 때 되돌리는 동작은 가짜 gcloud로 시험했습니다.

### 8. 방화벽보다 앱을 먼저 — 보안 점검과 WAF

> ❓ 앱을 직접 공격해 보니 사진인 척한 HTML 파일이 올라갔고, 이메일이 같으면 다른 사람의 계정으로 로그인될 수 있었습니다. 방화벽은 요청의 모양만 보기 때문에, 정상처럼 생긴 이런 요청은 막지 못했습니다.

그래서 앱의 취약점 8개를 먼저 고쳐 운영에 배포하고, 그 앞에 세울 방화벽을 Nginx와 ModSecurity(OWASP CRS)로 만들었습니다.

<img src=".github/images/flow-security.svg" width="100%" alt="요청이 지나는 여섯 개의 문. 방화벽, 허용한 사이트, 로그인, 요청 횟수, 파일 검사, 본인 확인을 차례로 지나야 처리된다. 방화벽만으로는 막지 못한 공격 네 가지는 앱을 고쳐 막았다.">

| 공격 | 고친 방법 |
| --- | --- |
| 사진인 척한 HTML·SVG 업로드 | 파일 앞부분의 바이트로 형식을 판단하고, 저장 이름은 서버가 정함 |
| 이메일이 같은 다른 계정으로 로그인 | 이메일 대신 카카오 회원번호로 사용자를 구분 |
| 저장소의 기본 키로 토큰 위조 | 기본 키를 없애고, 키가 없으면 앱이 켜지지 않게 함 |
| DB에서 훔친 재발급 토큰 사용 | 원문 대신 SHA-256 해시로 저장 |
| 짧은 시간에 요청 반복 | 횟수를 넘으면 429로 거절 |
| 서버 지표와 API 문서 열람 | 상태 확인만 공개 |
| 잘못된 요청으로 오류 내용 알아내기 | 정해진 문장만 응답하고, 원인은 서버 기록에만 남김 |
| 한 번에 100만 건 조회 | 최대 100건으로 제한 |

> ✅ 직접 만든 공격 76건 중 <b>72건(94.7%)</b>을 방화벽이 막았고, 나머지 4건은 앱이 거절했습니다. 기본 설정에서 정상 요청 66건 중 3건을 잘못 막던 것도 **0건**으로 줄였습니다. 방화벽은 로컬에서 구현하고 시험했습니다.

### 전체 결과

<img src=".github/images/results-all.svg" width="100%" alt="개선 전후 비교. 처리량 17.0 RPS에서 23.9 RPS, DB 저장 시간 102ms에서 9ms, 조회 성공률 39%에서 100%, 실패한 분석 요청 1,854건에서 0건, 쓰는 OS 스레드 472개에서 50개, 밀린 작업 처리 141초에서 82초, 잘못 막은 정상 요청 3건에서 0건">

---

## 💻 코드로 보기

<details>
<summary><b>⚙️ WebClientConfig</b></summary>

AI 서버 호출 전용 커넥션 풀과 연결·응답 타임아웃을 분리한 설정입니다. 풀 메트릭을 켜 두어 포화 여부를 Grafana에서 확인할 수 있게 했습니다.

```java
@Bean
public ConnectionProvider mlConnectionProvider() {
    int resolvedMax = maxConnections > 0
            ? maxConnections
            : Math.max(Runtime.getRuntime().availableProcessors(), 8) * 2;

    return ConnectionProvider.builder("ml")
            .maxConnections(resolvedMax)
            .pendingAcquireMaxCount(pendingAcquireMaxCount)
            .pendingAcquireTimeout(Duration.ofSeconds(pendingAcquireTimeoutSeconds))
            // 풀 포화 여부(B2)를 Grafana 에서 보려면 반드시 켜야 한다.
            .metrics(true)
            .build();
}

@Bean
public WebClient webClient(ConnectionProvider mlConnectionProvider) {
    HttpClient httpClient = HttpClient.create(mlConnectionProvider)
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, connectTimeoutMillis)
            .responseTimeout(Duration.ofSeconds(responseTimeoutSeconds))
            .doOnConnected(conn ->
                    conn.addHandlerLast(new ReadTimeoutHandler(responseTimeoutSeconds, TimeUnit.SECONDS))
                            .addHandlerLast(new WriteTimeoutHandler(responseTimeoutSeconds, TimeUnit.SECONDS)));

    return WebClient.builder()
            .baseUrl(fastapiServerUrl)
            .clientConnector(new ReactorClientHttpConnector(httpClient))
            .build();
}
```

</details>

<details>
<summary><b>📄 application.yml</b></summary>

커넥션 풀, 서킷 브레이커, GCS 동시 업로드 제한 설정입니다. 주요 값만 옮겼습니다.

```yaml
fastapi:
  client:
    # 설정 전에는 Reactor Netty 기본값 max(코어수,8)*2 = 16 이 적용됐고,
    # 부하 테스트에서 50 동시 요청 중 평균 26.6개가 커넥션을 못 얻고 대기했다.
    max-connections: ${ML_MAX_CONNECTIONS:100}
    pending-acquire-max-count: ${ML_PENDING_ACQUIRE_MAX:1000}
    pending-acquire-timeout-seconds: ${ML_PENDING_ACQUIRE_TIMEOUT:45}
    response-timeout-seconds: ${ML_RESPONSE_TIMEOUT:60}
    connect-timeout-millis: ${ML_CONNECT_TIMEOUT:10000}

resilience4j:
  circuitbreaker:
    instances:
      ml:
        sliding-window-type: COUNT_BASED
        sliding-window-size: 20        # 최근 20건을 보고 판단
        minimum-number-of-calls: 10    # 10건이 모이기 전에는 판단하지 않음
        failure-rate-threshold: 50     # 절반 이상 실패하거나
        slow-call-rate-threshold: 50   # 절반 이상이 5초를 넘기면 회로를 연다
        slow-call-duration-threshold: ${ML_CB_SLOW_CALL_THRESHOLD:5s}
        wait-duration-in-open-state: ${ML_CB_OPEN_DURATION:10s}
        permitted-number-of-calls-in-half-open-state: 5
        automatic-transition-from-open-to-half-open-enabled: true
  bulkhead:
    instances:
      gcs:
        max-concurrent-calls: ${GCS_BULKHEAD_MAX_CONCURRENT:100}
        max-wait-duration: ${GCS_BULKHEAD_MAX_WAIT:5s}
```

</details>

<details>
<summary><b>🔁 ImageProcessingService</b></summary>

이미지 대신 GCS URL만 보내고, AI 서버 호출 시간을 Micrometer로 기록합니다. 호출과 응답 해석까지만 서킷 브레이커로 감싸, DB 저장 실패가 AI 서버 장애로 집계되지 않게 했습니다. 블로킹되는 JPA 저장은 boundedElastic 스케줄러에서 실행합니다.

```java
// 로그 코드는 생략
public Mono<SegmentationResponseDTO> requestSegmentation(OriginalImage originalImage) {
    return analyze(originalImage)
            .flatMap(responseDto -> Mono.fromCallable(() -> segmentedImageWriter.save(originalImage, responseDto))
                    .subscribeOn(Schedulers.boundedElastic())
                    .thenReturn(responseDto));
}

public Mono<SegmentationResponseDTO> analyze(OriginalImage originalImage) {
    SegmentationRequestDto requestDto = new SegmentationRequestDto(originalImage.getImageUrl());

    return Mono.defer(() -> {
                Timer.Sample mlSample = Timer.start(meterRegistry);
                return webClient.post()
                        .uri("/analyze-url")
                        .bodyValue(requestDto)
                        .retrieve()
                        .bodyToMono(SegmentationResponseDTO.class)
                        .doOnSuccess(r -> recordMl(mlSample, "success"))
                        .doOnError(e -> recordMl(mlSample, "failure"));
            })
            .map(this::parseOrThrow)
            .transformDeferred(CircuitBreakerOperator.of(mlCircuitBreaker));
}
```

</details>

<details>
<summary><b>📨 AnalysisJobPublisher</b></summary>

접수 트랜잭션이 커밋된 뒤에만 Kafka로 보내고, 전송이 확인되지 않은 작업은 10초마다 다시 보냅니다. 같은 작업이 두 번 갈 수 있어 워커가 이미 끝난 작업을 건너뜁니다.

```java
// 로그 코드는 생략
@TransactionalEventListener   // 기본값 AFTER_COMMIT
public void onJobCreated(AnalysisJobCreatedEvent event) {
    publish(event.jobId());
}

public void publish(Long jobId) {
    executor.execute(() -> {
        String key = jobId.toString();
        try {
            kafkaTemplate.send(topic, key, key).whenCompleteAsync((result, ex) -> {
                if (ex == null) {
                    analysisJobRepository.markDispatched(jobId);
                }
            }, executor);
        } catch (Exception e) {
            // 보내지 못한 작업은 아래 릴레이가 다시 보낸다
        }
    });
}

@Scheduled(fixedDelayString = "${analysis.async.relay-interval-ms}",
        initialDelayString = "${analysis.async.relay-interval-ms}")
public void relayUndispatched() {
    List<Long> ids = analysisJobRepository.findUndispatchedIds(
            LocalDateTime.now().minusSeconds(relayAfterSeconds), PageRequest.of(0, RELAY_BATCH_SIZE));
    ids.forEach(this::publish);
}
```

</details>

<details>
<summary><b>☸️ keda.yaml</b></summary>

CPU가 아니라 Kafka에 쌓인 작업 수로 워커 수를 정합니다. 워커는 AI 서버 응답을 기다리는 시간이 대부분이라 CPU로는 일이 밀렸는지 알 수 없습니다. 확장·축소 속도 설정은 생략했습니다.

```yaml
apiVersion: keda.sh/v1alpha1
kind: ScaledObject
metadata: { name: gyeol-worker, namespace: gyeol }
spec:
  scaleTargetRef: { name: gyeol-worker }
  minReplicaCount: 1
  maxReplicaCount: 4
  triggers:
    - type: kafka
      metadata:
        bootstrapServers: kafka.gyeol.svc.cluster.local:9092
        consumerGroup: analysis-worker
        topic: image-analysis-requests
        lagThreshold: "50"   # 워커 하나에 약 10초치 일감이 쌓일 때마다 한 대씩 늘린다
        offsetResetPolicy: earliest
```

</details>

<details>
<summary><b>🚦 블루그린 배포</b></summary>

새 버전(그린)을 확인한 뒤에만 요청을 넘기고, 넘긴 뒤 확인에 실패하면 이전 버전(블루)으로 되돌립니다. 배포 옵션은 줄였습니다.

```bash
# 앱이 뜨고 상태 확인(DB 포함)에 답해야 배포 성공으로 본다. 최대 240초.
run deploy "$SERVICE_NAME" \
  --image "$IMAGE" \
  --no-traffic --tag "$TAG" --revision-suffix "bg-${REVISION_SUFFIX}" \
  --startup-probe "httpGet.path=/actuator/health,httpGet.port=8080,periodSeconds=10,timeoutSeconds=5,failureThreshold=24" \
  # … 메모리, DB 연결, 비밀값 설정 생략

check "$green_url" 6 || fail "그린이 확인을 통과하지 못했습니다. 사용자 요청은 블루에 그대로 있습니다."

switch_to "$green"
if ! check "$service_url" 3; then
  [[ $blue =~ $SAFE ]] || fail "전환 뒤 확인에 실패했습니다. 블루가 되돌릴 수 없는 옛 버전이라 그린을 유지합니다. 직접 확인해 주세요."
  switch_to "$blue"
  fail "전환 뒤 확인에 실패해 블루($blue)로 되돌렸습니다."
fi
```

</details>

<details>
<summary><b>🔒 ImageType</b></summary>

파일 이름과 Content-Type은 보내는 사람이 마음대로 적을 수 있어 믿지 않습니다. 파일 맨 앞의 고정된 바이트로 실제 형식을 판단합니다.

```java
/** @throws IllegalArgumentException 허용하는 이미지가 아닐 때 (컨트롤러가 400 으로 응답) */
public static ImageType detect(byte[] header) {
    if (hasBytesAt(header, 0, JPEG_MAGIC)) return JPEG;
    if (hasBytesAt(header, 0, PNG_MAGIC)) return PNG;
    if (hasBytesAt(header, 0, RIFF_MAGIC) && hasBytesAt(header, 8, WEBP_MAGIC)) return WEBP;
    throw new IllegalArgumentException("JPG, PNG, WEBP 이미지만 업로드할 수 있습니다.");
}
```

</details>

---

## 🔗 링크

- GitHub — [team-gyeol/Gyeol-Server](https://github.com/team-gyeol/Gyeol-Server)
- 성능 개선 리포트 — [docs/performance-report.md](https://github.com/team-gyeol/Gyeol-Server/blob/main/docs/performance-report.md)
- 부하 테스트 재현 방법 — [load-test/README.md](https://github.com/team-gyeol/Gyeol-Server/blob/main/load-test/README.md)
