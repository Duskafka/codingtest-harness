# syntax=docker/dockerfile:1
#
# web 이미지: Nginx + 프론트 빌드 결과 + Nginx 설정 (S17 만들 것 3).
# 프론트 정적 파일은 Nginx가 준다 (architecture.md 4.1). 앱 이미지와 같은 커밋 sha로 함께 만들고 함께 배포·롤백한다
# (사람이 정함, 2026-12-04 S17 세션 "web 이미지 따로").
#
# 빌드 맥락은 레포 루트다: docker build -f deploy/web/Dockerfile .
# 맥락은 deploy/web/Dockerfile.dockerignore가 frontend/와 deploy/web/만 남긴다.
#
# - 베이스는 태그와 다이제스트를 함께 적어 고정한다. Dependabot이 올린다. Dependabot이 확실히 읽도록 ARG를 거치지 않고 FROM에 바로 적는다.
# - Node는 frontend/.nvmrc(22)와 package.json engines에 맞춘다. 의존성의 설치 스크립트는 돌리지 않는다 (CI frontend 잡과 같음).
# - Nginx는 root가 아닌 사용자로 8080에서 도는 nginx/nginx-unprivileged의 stable(1.30) alpine이다.
#   예전 이름 nginxinc/nginx-unprivileged는 2026-10-19에 보관 처리돼 더 갱신되지 않는다(Docker Hub 상태 'archived').
# - 마지막 스테이지에서 Alpine 패키지를 올린다(사람이 정함, 2026-12-04 S17 세션 "빌드 때 apk upgrade"). 베이스가 새로 나오기 전에도
#   busybox·OpenSSL 같은 OS 패키지의 고친 버전이 먼저 나와 Trivy(CRITICAL·HIGH, 고친 버전 있는 것)가 막기 때문이다.
#   nginx와 모듈(nginx*)은 nginx.org 저장소에서 받은 것이라 Alpine 저장소만 보는 apk upgrade가 바꾸지 않는다. 바뀌면 빌드를 실패시킨다.
#   apk-tools 3은 --no-cache여도 /var/cache/apk에 색인을 남겨서 같은 층에서 지운다.
#   이 단계는 root로 돌고 바로 101(nginx)로 돌아온다. 같은 커밋이라도 빌드한 날에 따라 OS 패키지 버전이 달라질 수 있다.
# - 프론트에 넣는 빌드 시점 값은 카카오 JavaScript 키뿐이다 (frontend.md 7장, vite.config.ts 허용 목록). 공개 값이고 등록한 도메인에서만
#   동작한다(5.9). 빌드 인자 VITE_KAKAO_JAVASCRIPT_KEY로 받는다. CI는 저장소 변수 KAKAO_JAVASCRIPT_KEY를 넘긴다
#   (사람이 정함, 2026-12-16 S16 "저장소 변수", H-06). 없으면 빈 값이고 화면은 카카오톡 공유를 숨기고 '공유 문구 복사'만 보인다.
#   비밀값은 넣지 않는다. 카카오 Admin 키·REST API 키는 비밀이라 넣지 않는다.

FROM node:26.15.1-alpine3.25@sha256:5f34ae846dc28d3666d2929d94301a3cf79ca946c36f467525ee869dfb171e33 AS build
WORKDIR /frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --ignore-scripts
COPY frontend/ ./
ARG VITE_KAKAO_JAVASCRIPT_KEY=""
RUN npm run build

FROM nginx/nginx-unprivileged:1.30.8-alpine3.24@sha256:00dd7b9d89a7683b2681184cbaa9535aa98d93d3a138ddd9ad323a16f000e35c
LABEL org.opencontainers.image.source="https://github.com/Duskafka/codingtest-harness" \
      org.opencontainers.image.title="studybot-web" \
      org.opencontainers.image.description="studybot 프론트(PWA) 정적 파일과 Nginx"

USER root
RUN before="$(apk list --installed 'nginx*' | cut -d' ' -f1)" \
    && test -n "$before" \
    && apk upgrade --no-cache \
    && rm -rf /var/cache/apk/* \
    && after="$(apk list --installed 'nginx*' | cut -d' ' -f1)" \
    && if [ "$after" != "$before" ]; then printf 'apk upgrade가 nginx 패키지를 바꿨어요.\n전: %s\n뒤: %s\n' "$before" "$after" >&2; exit 1; fi
USER 101

COPY deploy/web/nginx/default.conf /etc/nginx/conf.d/default.conf
COPY deploy/web/nginx/security-headers.conf deploy/web/nginx/proxy-to-app.conf /etc/nginx/snippets/
COPY --from=build /frontend/dist/ /usr/share/nginx/html/
