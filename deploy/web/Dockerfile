# syntax=docker/dockerfile:1
#
# web 이미지: Nginx + 프론트 빌드 결과 + Nginx 설정 (S17 만들 것 3).
# 프론트 정적 파일은 Nginx가 준다 (architecture.md 4.1). 앱 이미지와 같은 커밋 sha로 함께 만들고 함께 배포·롤백한다
# (사람이 정함, 2026-12-04 S17 세션 "web 이미지 따로").
#
# 빌드 맥락은 레포 루트다: docker build -f deploy/web/Dockerfile .
# 맥락은 deploy/web/Dockerfile.dockerignore가 frontend/와 deploy/web/만 남긴다.
#
# - 베이스는 태그와 다이제스트를 함께 적어 고정한다. Dependabot이 올린다.
# - Node는 frontend/.nvmrc(22)와 package.json engines에 맞춘다. 의존성의 설치 스크립트는 돌리지 않는다 (CI frontend 잡과 같음).
# - Nginx는 root가 아닌 사용자로 8080에서 도는 nginxinc/nginx-unprivileged의 stable(1.30) alpine이다.
# - 프론트에 넣는 빌드 시점 값은 카카오 JavaScript 키뿐이다 (frontend.md 7장, vite.config.ts 허용 목록). 공개 값이고, 공유 화면을 만드는
#   S16 PR에서 빌드 인자로 더한다(H-06). 지금은 넣는 값이 없다. 비밀값은 넣지 않는다.

ARG NODE_IMAGE=node:22.23.5-alpine3.25@sha256:4e5e4d771c83a7427bf92fa7706b43a3bb0e0374ff2583319a4af2e46e05e694
ARG NGINX_IMAGE=nginxinc/nginx-unprivileged:1.30.6-alpine3.24@sha256:f5116ed4606f3eb015dd4a8e28cb9b351476dc0ad4bc6e9f93b19cec130cdf03

FROM ${NODE_IMAGE} AS build
WORKDIR /frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --ignore-scripts
COPY frontend/ ./
RUN npm run build

FROM ${NGINX_IMAGE}
LABEL org.opencontainers.image.source="https://github.com/Duskafka/codingtest-harness" \
      org.opencontainers.image.title="studybot-web" \
      org.opencontainers.image.description="studybot 프론트(PWA) 정적 파일과 Nginx"

COPY deploy/web/nginx/default.conf /etc/nginx/conf.d/default.conf
COPY deploy/web/nginx/security-headers.conf deploy/web/nginx/proxy-to-app.conf /etc/nginx/snippets/
COPY --from=build /frontend/dist/ /usr/share/nginx/html/
