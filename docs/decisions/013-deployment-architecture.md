# 013. 배포 구성 (기록용, 계획서 ADR-001)

| 항목 | 내용 |
|---|---|
| 상태 | 확정 (기록용). D10~D16은 이미 확정이에요. 이 문서는 그 근거와 S17에서 구현하며 고른 세부를 남겨요 |
| 관련 | 계획서 ADR-001, D10~D16, S17 (만들 것 9), `docs/spec/infra.md` 9.1·9.2·9.6, `docs/spec/architecture.md` 4.1, `deploy/README.md` |
| 제안 | 에이전트, S17 PR |
| 날짜 | 제안 2026-12-04~05 / 결정 2026-12-31 |

<!-- 여기부터 '검증 방법'까지 에이전트가 써요 -->

## 배경

결정 대장의 'ADR 표기'는 ADR-001(배포 구성)을 "D10~D16 확정. S17에서 근거를 결정 제안서로 기록"으로 정해 두었어요. 이 문서가 그 기록이에요.

9.2의 요구 조건은 넷이에요.

1. CI에 서버 접속 정보나 AWS 키를 두지 않는다.
2. 열린 인바운드 포트를 최소로 한다.
3. 배포가 실패하면 자동으로 롤백한다.
4. 혼자 운영할 만큼 단순하게 한다.

제약은 이래요.

- 서버는 Lightsail 서울 2GB 한 대예요 (D10). DB는 Supabase(D11), 앞단은 Cloudflare와 Tunnel(D12)이고, 배포 단위는 Docker 이미지예요 (D13).
- 레포는 공개예요. 포크 PR이 CI에서 돌고, Actions 아티팩트는 누구나 받을 수 있어요 (9.6 [S55]).
- AWS 액세스 키를 만들지 않아요 (D16).

## 선택지

9.2의 다섯 가지예요.

| 선택지 | 장점 | 단점 | 되돌리는 비용 |
|---|---|---|---|
| A. Actions에서 SSH로 접속해 배포 | 흔한 방식이고 즉시 배포돼요 | 22번을 GitHub 러너 IP 대역(넓고 자주 바뀜)에 열어야 해요. CI가 서버 SSH 키를 가져서 요구 ①②를 어겨요 | 낮음: 스크립트만 바꾸면 돼요. 다만 키가 새면 서버 전체가 넘어가요 |
| B. 서버에 셀프 호스티드 러너 | 포트를 열지 않아요 | 공개 레포에서는 포크 PR이 서버에서 임의 코드를 돌릴 수 있어요([GitHub Docs: self-hosted runner security](https://docs.github.com/en/actions/hosting-your-own-runners/managing-self-hosted-runners/about-self-hosted-runners)). 러너 프로세스가 서버에 상주해 2GB 메모리를 나눠 써요 | 높음: 한 번 뚫리면 서버를 다시 만들어야 해요 |
| C. Lightsail 컨테이너 서비스 | 서버 관리가 없어요 | CI에 AWS 키가 필요해 D16을 어겨요. 같은 돈이면 인스턴스 2GB가 나아요 (9.2, 9.3) | 중간: 실행 환경이 바뀌어요 |
| D. Watchtower 같은 자동 업데이트 도구 | 설정이 간단해요 | 원본은 2025년 12월 보관 처리됐어요 [S58]. 컨테이너에 `docker.sock`을 넘겨야 해서(9.6 '컨테이너'를 어김) 그 컨테이너가 곧 호스트 root예요. 헬스 확인 뒤 롤백이 없어요 | 낮음 |
| **E. 풀 방식: CI는 이미지만 올리고 서버가 가져와 교체** | 포트를 열지 않아요(SSH만 내 IP). CI가 가진 비밀은 레지스트리 쓰기 권한(`GITHUB_TOKEN`)뿐이에요. 헬스 확인과 롤백이 서버 안에서 끝나요 | 배포 스크립트·타이머를 직접 만들고 지켜야 해요. 최대 1분 늦게 배포돼요 | 낮음: 스크립트와 systemd 유닛만 바꾸면 돼요 |

## 추천과 이유

**E(풀 방식)**예요. D14로 이미 확정됐고, S17은 이걸 구현했어요.

- 요구 ①②를 함께 만족하는 건 B·C·D·E예요. B는 공개 레포라 제외, C는 D16을 어기고, D는 `docker.sock`이 필요하고 롤백이 없어요. E만 남아요.
- 롤백(③)이 서버 안에서 끝나요. CI가 서버 상태를 몰라도 되고, 서버가 GHCR만 보면 돼요.

다른 선택지를 고르면 이게 달라져요. A는 CI 비밀과 22번 개방이 생겨요. B·D는 서버 root 권한이 바깥 입력(포크 PR, 레지스트리)에 직접 닿아요. C는 AWS 키 관리와 요금 위험(9.5)이 생겨요.

### S17에서 구현하며 고른 세부

E를 실제로 돌리려면 9.2에 없는 세부를 정해야 했어요. 사람이 정한 것은 2026-12-04·05 S17 세션의 질문과 답이에요(지시 "S17 시작해. 추측하지말고 질문해" 뒤, 모두 추천안을 고름). R2 잠금과 CI 필수 검사는 PR #48의 열린 질문이에요(2026-12-05, 지시 "내가 정해야할 것의 선택지와 장단점을 가져오면 선택할게" 뒤, 둘 다 추천안). 앱 이미지의 OS 패키지는 S17 뒤에 더했어요(2026-12-10 세션 선택지 "빌드 때 apt 업그레이드", 추천안. CVE-2026-136270으로 모든 PR의 `image`가 막혀서). 2026-12-27이라고 적은 것은 보안 점검 4번 묶음 뒤의 지시 "여덟가지를 추천대로 해"를 따른 거예요.

| 항목 | 고른 것 | 다른 선택지 | 누가 | 이유 |
|---|---|---|---|---|
| 프론트 전달 | **web 이미지 따로**(Nginx + 프론트 빌드 + Nginx 설정). 앱 이미지와 같은 커밋으로 만들고 함께 배포·롤백 | 앱 jar에 정적 파일 넣기 / 서버에 정적 파일 복사 | 사람 | 4.1처럼 Nginx가 정적 파일을 주고, 프론트와 API가 늘 같은 커밋이에요 |
| 두 이미지 짝 맞추기 | 배포 타이머가 두 이미지의 커밋 라벨(`org.opencontainers.image.revision`)이 같을 때만 배포 | 단일 이미지 / 레지스트리 태그를 하나만 보기 | 에이전트 | CI가 prod 태그를 하나씩 옮기는 사이에 다른 커밋끼리 섞이지 않아요. 라벨 없는 이미지는 배포하지 않아요 |
| 이미지의 출처 (2026-12-27 더함) | CI가 키 없이 서명하고(Sigstore cosign), 서버가 이 레포의 master CI가 서명했는지 확인한 뒤에만 배포 | 커밋 라벨만 보기 / 서명 키를 GitHub 비밀값으로 두기 / GitHub 아티팩트 증명(`gh attestation`) | 사람(확인하기), 에이전트(방법) | 라벨은 이미지를 만든 곳을 알려 주지 않아요. 키 없는 서명은 새어 나갈 키가 없고, 서버에 GitHub 토큰이나 새 프로그램이 필요 없어요. 확인하지 못하면 배포가 미뤄지고 지금 버전은 그대로예요 ([cosign verify](https://docs.sigstore.dev/cosign/verifying/verify/)) |
| 헬스 확인 | web 컨테이너 안에서 Nginx를 거쳐 `/actuator/health` | app에 직접 / 바깥 도메인으로 | 에이전트 | Nginx와 Spring을 함께 확인해요. 앱 이미지에 curl을 넣지 않아도 되고, Tunnel 장애를 배포 실패로 오인하지 않아요 |
| 실패한 짝 | `images.failed.env`에 적고 prod 태그가 바뀔 때까지 다시 시도하지 않음 | 1분마다 다시 시도 | 에이전트 | 1분마다 컨테이너를 바꾸고 알림을 보내는 일을 막아요 |
| 서버 파일(Compose·스크립트·유닛) 반영 | **사람이 수동 반영**(서버 clone에서 `git pull`) | 배포 타이머가 레포도 받아 적용 | 사람 | 공개 레포의 master 내용이 사람 확인 없이 서버 root로 실행되지 않아요. 바뀌는 일이 드물어요 |
| GHCR 접근 | **패키지 공개**, 서버는 로그인하지 않음 | 서버에 `read:packages` 토큰 | 사람 | 서버에 GitHub 토큰이 없어요. 이미지에는 비밀값이 없어요(Trivy 비밀값 검사, gitleaks) |
| 비밀 파일 | 앱(`app.env`), Tunnel(`tunnel.env`), 운영 스크립트(`ops.env`)로 나누고 키는 파일로 읽기 전용 마운트 | `.env` 하나 | 사람(운영 파일 따로), 에이전트(Tunnel 분리) | 컨테이너가 자기 비밀만 봐요. 앱은 백업 계정·R2 키를, cloudflared는 앱 비밀을 보지 못해요. 2026-12-27에 백업만 쓰는 값을 `backup.env`로 더 나눴어요(사람이 정함). 배포 타이머는 백업 계정·R2 키를 받지 않아요 |
| 프록시 헤더 | Compose 환경 변수 `SERVER_FORWARD_HEADERS_STRATEGY=native`. Nginx가 `X-Forwarded-*`를 덮어써요 | 앱 설정 파일에 넣기 / `framework` 전략 | 사람 | 앱 코드·설정은 그대로이고, 로그인 콜백 주소와 쿠키가 https 기준이 돼요([Spring Boot 4.1: Running Behind a Front-end Proxy Server](https://docs.spring.io/spring-boot/4.1/how-to/webserver.html)) |
| DB 계정 | `deploy/db/roles.sql`·`schema.sql`로 세 역할과 기본 권한, Flyway는 마이그레이션 계정(`SPRING_FLYWAY_USER`) | 앱 계정 하나로 마이그레이션까지 | 사람 | 9.4의 세 역할 그대로예요. 앱 계정은 테이블을 만들거나 바꾸지 못해요. 새 테이블도 기본 권한으로 따라가요([PostgreSQL 17: ALTER DEFAULT PRIVILEGES](https://www.postgresql.org/docs/17/sql-alterdefaultprivileges.html)) |
| DB 비밀번호 넣기 | `roles.sql`은 비밀번호 없이 역할만 만들고, 관리 계정 psql에서 `\password`로 넣음 | psql 변수(`-v`)로 SQL에 넣기 | 사람(2026-12-05) | `CREATE ROLE … PASSWORD`는 평문이 서버로 가 문장 로그에 남을 수 있어요. `\password`는 SCRAM 해시만 보내요([PostgreSQL 17: CREATE ROLE](https://www.postgresql.org/docs/17/sql-createrole.html), [psql `\password`](https://www.postgresql.org/docs/17/app-psql.html)) |
| 웹훅 본문 한도 | 앱 5MB(413·전달 ID 경고 로그), Nginx 6MB | 둘 다 5MB(5.3 문구 그대로) | 사람(2026-12-05, 스펙 변경 제안 함께) | 같으면 Nginx가 먼저 413을 내 앱의 전달 ID 경고 로그가 남지 않아요(5.3 '주의할 것'이 바라는 것) |
| Trivy 기준 | CRITICAL·HIGH 가운데 고친 버전이 있는 취약점과 이미지 안 비밀값이면 실패 | 모든 심각도 / 경고만 | 사람 | 고칠 수 없는 항목으로 배포가 막히지 않게 하면서 고칠 수 있는 건 막아요 |
| web 이미지의 OS 패키지 | 빌드 때 `apk upgrade`로 Alpine 패키지를 올림. nginx.org에서 받은 nginx·모듈이 바뀌면 빌드 실패 | 베이스 새 판을 기다림 / Trivy 예외(`.trivyignore`) | 사람 | 베이스 1.30.8에도 busybox·OpenSSL의 고친 버전 있는 HIGH가 남아 있었어요(2026-12-04). 같은 커밋이라도 빌드한 날에 따라 OS 패키지가 달라질 수 있어요 |
| 앱 이미지의 OS 패키지 | 빌드 때 `apt-get upgrade`로 Ubuntu 패키지를 올림. `java -version` 출력이 바뀌면 빌드 실패 | 베이스 새 판을 기다림 / Trivy 예외(`.trivyignore`) | 사람(2026-12-10, apt 업그레이드), 에이전트(Java 확인) | 베이스 25.0.5.1_2-jre-noble(Docker Hub 12-04 판)에 glibc CVE-2026-136270(HIGH, 고친 버전 2.39-0ubuntu8.13)이 남아 모든 PR의 `image`가 막혔어요. web 이미지와 같은 방식이에요. 보안 수정은 단계적 배포를 거치지 않아 기본 설정으로 받아요. 같은 커밋이라도 빌드한 날에 따라 OS 패키지가 달라질 수 있어요. CI `image` 잡이 빌드 캐시 없이 만들어서 서버는 배포마다 이 층을 다시 받아요(압축 약 18MB). 같은 빌더에서 다시 빌드하면 캐시를 써서 upgrade가 다시 돌지 않아요(최신으로 만들려면 `--no-cache`) |
| CI 흐름 | PR에서도 이미지 빌드·검사. push와 prod 이동은 master push에서만, 검사한 이미지를 그대로 push. master 실행은 차례로 | publish 잡에서 다시 빌드 | 사람(PR에서도), 에이전트(나머지) | 검사한 것과 올리는 것이 같아요. 늦게 끝난 옛 커밋이 prod를 되돌리지 않아요 |
| CI Gradle 캐시 | `actions/cache` restore(모든 실행, 대체 키로 가장 가까운 master 캐시)·save(master push의 build 잡만), setup-gradle은 `cache-provider: external` | setup-gradle 기본(Enhanced, 독점 라이브러리) / 지금처럼 basic에 다시 돌리기 | 사람(2026-11-27 'S17에서 다룸', 2026-12-05 방법) | basic은 대체 키가 없어 `build.gradle`이 바뀐 PR이 빈 캐시로 시작해 Maven Central 429를 맞았어요(PR #32). 오픈소스 그대로이고 build·image 잡이 같은 캐시를 써요 |
| R2 백업 버킷 잠금 | 접두사 `studybot/`에 버킷 잠금 29일 + 수명 주기 30일 | 잠금 없음 / 잠금 30일 + 수명 주기 31일 | 사람(2026-12-05) | R2 토큰에는 '쓰기만' 권한이 없어 서버가 털리면 백업 키로 백업까지 지울 수 있어요. 잠금은 지우기·덮어쓰기를 막고 수명 주기보다 우선하며, 바꾸려면 Admin 권한이 필요해요. 잠금을 하루 짧게 둬 수명 주기 30일(9.6)이 그대로 돌아요 |
| CI 필수 검사 | `image`를 master 보호 규칙의 필수 검사에 더함(H-00, 사람이 GitHub 설정에서) | 넣지 않기 / 필수로 넣되 PR에서는 취약점을 경고만 | 사람(2026-12-05) | 이미지가 깨지거나 고칠 수 있는 취약점·비밀값이 있는 PR이 병합되지 않아요. 취약점이 있으면 어차피 master의 publish가 막혀 배포가 멈추니, 막히는 때를 병합 전으로 당겨요. build와 나란히 돌아 PR 대기 시간은 거의 늘지 않아요(PR #48의 두 실행에서 두 잡 모두 약 2분, 차이는 30초 안쪽) |
| 백업 도구 | `pg_dump`는 `postgres:17` 컨테이너(다이제스트 고정), age·curl(`--aws-sigv4`)은 호스트 | 호스트에 PostgreSQL 클라이언트 / rclone·AWS CLI | 사람 | 서버 PostgreSQL 버전과 무관하게 17 클라이언트를 써요. 호스트 패키지가 셋(docker, age, curl)뿐이에요 |
| 베이스 이미지 | 앱: Eclipse Temurin 25 JRE(Ubuntu Noble). web: nginx/nginx-unprivileged 1.30 alpine(예전 이름 nginxinc/…는 2026-10 보관 처리돼 옮김). 태그와 다이제스트를 `FROM`에 바로 적음 | distroless / Alpine JRE / `ARG`로 이미지 지정 | 사람(Temurin), 에이전트(나머지) | Dependabot의 Dockerfile 파서는 `FROM` 줄을 글자 그대로 읽어 `ARG`를 거치면 올리지 못해요(dependabot-core `docker/file_parser.rb`의 `FROM_LINE`) |

## 근거

- **9.2, 9.6:** 선택지 표와 요구 조건, CI 보안 체크리스트, '컨테이너' 항목.
- **공식 문서:**
    - [Spring Boot 4.1: Dockerfiles](https://docs.spring.io/spring-boot/4.1/reference/packaging/container-images/dockerfiles.html): jar 레이어 추출(`-Djarmode=tools … extract --layers`)
    - [GitHub Docs: 패키지 접근 제어와 공개 범위](https://docs.github.com/en/packages/learn-github-packages/configuring-a-packages-access-control-and-visibility), [Container registry](https://docs.github.com/en/packages/working-with-a-github-packages-registry/working-with-the-container-registry)
    - [docker buildx imagetools create](https://docs.docker.com/reference/cli/docker/buildx/imagetools/create/): 레지스트리 안에서 태그 옮기기
    - [systemd.timer](https://www.freedesktop.org/software/systemd/man/latest/systemd.timer.html): `OnUnitInactiveSec`, `OnCalendar`의 시간대, `Persistent`
    - [nginx upstream `resolve`](https://nginx.org/en/docs/http/ngx_http_upstream_module.html): 배포로 바뀌는 app 컨테이너 IP를 다시 풀어요
    - [curl `--aws-sigv4`](https://curl.se/docs/manpage.html), [Cloudflare R2 S3 API](https://developers.cloudflare.com/r2/api/s3/api/), [R2 API 토큰 권한](https://developers.cloudflare.com/r2/api/tokens/), [R2 버킷 잠금](https://developers.cloudflare.com/r2/buckets/bucket-locks/)(잠금이 수명 주기보다 우선), [R2 수명 주기](https://developers.cloudflare.com/r2/buckets/object-lifecycles/)
    - [setup-gradle 캐시 공급자](https://github.com/gradle/actions/blob/v6.4.1/docs/setup-gradle.md#basic-caching): basic은 restore keys가 없고 기본 브랜치가 아닌 실행은 캐시를 쓰지 않아요, 다른 방법으로 저장할 때는 `cache-provider: external`. [actions/cache Gradle 예시](https://github.com/actions/cache/blob/v6.1.0/examples.md#java---gradle)(경로·키·restore-keys, 데몬 잠금 주의), [restore·save 나눠 쓰기](https://github.com/actions/cache/blob/v6.1.0/caching-strategies.md)
    - [Ubuntu Server: About apt upgrade and phased updates](https://ubuntu.com/server/docs/explanation/software/about-apt-upgrade-and-phased-updates/): "security updates are *never* phased". 앱 이미지의 `apt-get upgrade`가 보안 수정을 기본 설정으로 받아요(2026-12-10)
    - [Docker: Build cache invalidation](https://docs.docker.com/build/cache/invalidation/): "The cache for `RUN` instructions isn't invalidated automatically between builds." 같은 빌더에서는 OS 패키지 층이 캐시로 남고, `--no-cache`로 다시 돌려요
    - trivy-action 태그 탈취 사건(2026-03, CVE-2026-33634) 뒤의 v0.36.0 커밋(`ed142fd0673e97e23eac54620cfb913e5ce36c25`)으로 고정했어요. 태그가 가리키는 커밋은 `git ls-remote`로 확인했어요
- **이 세션의 실험** (샌드박스, Docker 29, 실제 서버·계정 없이):
    - 두 이미지 빌드, 실행 사용자(app uid 10001, web uid 101) 확인. 운영과 같은 계정 나눔(마이그레이션·앱 계정)으로 띄운 스모크 스택에서 경로, 보안·캐시 헤더, 로그인 콜백 주소가 https인지(X-Forwarded 헤더를 꾸며도), Nginx를 거친 웹훅 서명, 본문 한도(앱 5MB에서 413과 경고 로그, Nginx 6MB), 실제 IP(`CF-Connecting-IP`), CSP 위반 없음(Playwright)을 확인했어요.
    - 앱 메모리: `mem_limit` 1GiB, `-XX:MaxRAMPercentage=60`에서 최대 힙 약 616MB, 기동 뒤 RSS 약 330MiB.
    - 배포 스크립트: 가짜 docker로 8가지 경우(첫 배포 성공·실패, 변경 없음, 새 짝 성공, 헬스 실패 뒤 롤백, 실패한 짝 건너뜀, 커밋 불일치, 라벨 없음)를 보고, 로컬 레지스트리로 실제 배포·롤백을 한 번 돌렸어요.
    - 백업: S3 호환 게이트웨이(R2 대신)에 실제로 올리고, 받아서 age로 풀고 `pg_restore --list`까지 했어요. 복구 런북의 운영 순서(스키마 지우기 → `schema.sql` → 복원 → 앱 기동, Flyway 검증 통과)와 연습 순서를 문서 그대로 돌렸어요. 가짜 docker·curl로 성공, pg_dump 실패, 중간에 종료 신호(systemd 시간 초과와 같음) 세 경우에 알림이 한 번씩 가는 걸 봤어요.
    - `DeployDbRolesIntegrationTest`: 슈퍼유저가 아닌 관리 계정으로 `roles.sql`을 돌리고 앱을 띄워 권한을 보고, 같은 절차로 복원해요. 기본 권한 두 줄을 빼면 6개 중 3개가 실패하는 걸 봤어요. `deploy/README.md` 처음 적용 5번(`\i roles.sql` 뒤 `\password` 셋)은 psql을 직접 돌려 세 역할이 비밀번호로 로그인되고 서버 문장 로그에 평문이 없는 걸 봤어요.
- **확인하지 못한 것 (추측):**
    - systemd 아래 실제 실행(샌드박스에 systemd가 없어 `systemd-analyze verify`만 했어요). 유닛의 `ProtectSystem=full`·`ProtectHome=yes`가 docker CLI를 막지 않을 거라고 봐요.
    - 실제 GHCR·Cloudflare Tunnel·R2·Supabase 동작. Supabase Session pooler에 `studybot_app.<프로젝트 ref>` 모양으로 직접 만든 역할이 로그인되는지.
    - 실제 R2 버킷에서 서버 키(Object Read & Write)의 지우기가 잠금에 막히는지. 문서로는 잠금이 수명 주기보다 우선하고 규칙 편집은 대시보드나 Admin Read & Write 토큰이고, 막힌 요청은 HTTP 409(`ObjectLockedByBucketPolicy`)라고 확인했어요. `deploy/README.md` 처음 적용 10번의 시험 파일로 H-07에서 봐요(명령은 S3 호환 게이트웨이에서 올리기 200, 지우기 204로 돌려 봤어요).
    - CI Gradle 캐시가 실제로 master에서 저장되고 PR에서 복원되는지(GitHub에서만 돌아요). actionlint는 돌리지 못했어요.

## 검증 방법

- **CI:** image 잡(shellcheck, Compose 검사, 비root, Trivy)과 publish 잡(sha 태그, prod 이동)이 master에서 처음 돌 때 두 패키지와 태그가 생기는지 봐요. 병합 뒤 master 실행의 build 잡에 'Cache saved with key', 다음 PR의 두 잡에 'Cache restored from key'가 보이는지 봐요. `DeployDbRolesIntegrationTest`가 새 마이그레이션마다 권한과 복원을 지켜요.
- **운영 시작 전 (9.10):** 외부 포트 스캔, 롤백 1회 연습(`deploy/README.md` '수동 롤백'), 백업 복구 연습 1회(`docs/ops/runbooks/restore.md`), 배포·백업 알림 실제 수신.
- **운영 데이터:** 배포 알림 가운데 실패·되돌림 비율, 배포 중 실패한 웹훅 수(9.2 '배포 중 웹훅', P2 복구와 비교).

<!-- 여기부터 사람이 정해요. 사람이 요청하면 에이전트가 받아 적고, '결정' 절 맨 위에 그렇게 표시해요 (docs/workflow.md 3장). 요청이 없으면 에이전트는 비워 둬요 -->

## 결정

> 사람이 정했고 요청에 따라 에이전트가 받아 적었어요 (2026-12-31, 세션 선택지 "모두 반영하고 PR 열기"). 표현을 고칠 부분은 직접 고쳐 주세요.

**E. 풀 방식 배포와, 'S17에서 구현하며 고른 세부' 표의 내용 그대로**예요 (추천안 그대로). D10~D16은 이미 확정이라 바뀌지 않아요.

포기한 것: A(Actions에서 SSH), B(셀프 호스티드 러너), C(Lightsail 컨테이너 서비스), D(Watchtower 같은 자동 업데이트 도구).

본문의 '확인하지 못한 것 (추측)'은 이 결정으로 확인된 것이 아니에요. 실제 서버에서 보는 것은 H-07에서 해요.

## 검토 메모

(사람이 따로 말하지 않아 비워 둬요.)
