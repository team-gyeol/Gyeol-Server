# 결이 웹 방화벽: Nginx + ModSecurity + OWASP CRS(공격 탐지 규칙 묶음, 4.25 LTS)
# 태그는 나중에 다른 내용으로 바뀔 수 있어 다이제스트로 고정한다.
FROM owasp/modsecurity-crs:4.25-nginx-alpine-lts@sha256:a382a12313fd81319d83d15450288828a21ef62bfd5247d44a9f9d622a7f1c44

COPY default.conf.template /etc/nginx/templates/conf.d/default.conf.template
COPY gyeol-exclusions.conf /etc/modsecurity.d/owasp-crs/rules/REQUEST-900-EXCLUSION-RULES-BEFORE-CRS.conf

# On: 막는다 / DetectionOnly: 막지 않고 기록만 한다 (운영에 처음 넣을 때)
ENV MODSEC_RULE_ENGINE=On \
    BLOCKING_PARANOIA=1 \
    ANOMALY_INBOUND=5 \
    ALLOWED_METHODS="GET HEAD POST OPTIONS DELETE" \
    MODSEC_REQ_BODY_LIMIT=11534336 \
    MODSEC_RESP_BODY_ACCESS=Off \
    MODSEC_AUDIT_LOG_RELEVANT_STATUS="^403$" \
    MODSEC_AUDIT_LOG_PARTS=AHZ
# 마지막 줄: 요청 헤더(B)와 본문(C, I, J)은 기록하지 않는다. 로그인 토큰과 사용자 사진이 로그에 남기 때문이다.
