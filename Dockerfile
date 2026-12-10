# syntax=docker/dockerfile:1
#
# 앱(Spring) 이미지 (S17 만들 것 1, infra.md 9.6 '컨테이너').
#
# jar는 이미지 밖에서 먼저 만든다: ./gradlew bootJar → docker build .
# CI image 잡도 같은 순서다 (Gradle 캐시를 쓰고, Docker 안에서 Maven Central을 다시 받지 않는다. S17 PR 판단 기록).
# 빌드 맥락은 루트 .dockerignore가 build/libs의 실행 jar 하나로 줄인다.
#
# - 베이스는 Eclipse Temurin 25 JRE (Ubuntu Noble). 태그와 다이제스트를 함께 적어 고정한다. Dependabot이 올린다.
#   Dependabot이 확실히 읽도록 ARG를 거치지 않고 FROM에 바로 적는다(두 스테이지가 같은 이미지).
# - 마지막 스테이지에서 Ubuntu 패키지를 올린다(사람이 정함, 2026-12-10 "빌드 때 apt 업그레이드", web 이미지의 apk upgrade와 같은 방식).
#   베이스가 새로 나오기 전에도 glibc 같은 OS 패키지의 보안 수정이 먼저 나와 Trivy(CRITICAL·HIGH, 고친 버전 있는 것)가 막기 때문이다
#   (2026-12-10 CVE-2026-136270, libc6 2.39-0ubuntu8.12 → 8.13).
#   upgrade는 새 패키지를 깔지 않는다. 보안 수정은 단계적 배포(phased updates)를 거치지 않아 기본 설정으로 바로 받는다
#   (Ubuntu Server 문서 'About apt upgrade and phased updates': "security updates are never phased").
#   Temurin(/opt/java/openjdk)은 apt 패키지가 아니라 바뀌지 않아야 한다. java -version 출력이 바뀌면 빌드를 실패시킨다.
#   같은 커밋이라도 빌드한 날에 따라 OS 패키지 버전이 달라질 수 있다.
#   CI image 잡은 빌드 캐시가 없는 새 러너에서 만들고 publish 잡은 그 이미지를 그대로 올리니, 배포 이미지는 이 층을 매번 새로 만들고
#   서버는 배포마다 이 층을 다시 받는다(2026-12-10 압축 약 18MB).
#   같은 빌더에서 다시 빌드하면(로컬 등) RUN 층은 캐시에서 그대로 쓰여 upgrade가 다시 돌지 않는다. 최신 패키지로 만들려면 --no-cache를 붙인다
#   (Docker 문서 'Build cache invalidation': "The cache for RUN instructions isn't invalidated automatically between builds.").
# - jar를 레이어로 풀어 의존성 레이어와 앱 코드 레이어를 나눈다. 코드만 바뀐 배포는 앱 레이어만 받는다(위 OS 패키지 층은 빼고).
#   방식은 Spring Boot 4.1 문서 'Dockerfiles'(java -Djarmode=tools … extract --layers) 그대로다.
# - root가 아닌 고정 UID(10001)로 실행한다.
# - JVM은 컨테이너 메모리 제한을 기본으로 인식한다(UseContainerSupport). 힙은 제한의 비율로 잡는다(아래 ENTRYPOINT).

FROM eclipse-temurin:25.0.5.1_2-jre-noble@sha256:22979b66470fe2b26bfe2716793388ddcc131cc6965772f1d0383c8154138fdd AS extract
WORKDIR /extract
COPY build/libs/*.jar application.jar
RUN java -Djarmode=tools -jar application.jar extract --layers --destination extracted

FROM eclipse-temurin:25.0.5.1_2-jre-noble@sha256:22979b66470fe2b26bfe2716793388ddcc131cc6965772f1d0383c8154138fdd
LABEL org.opencontainers.image.source="https://github.com/Duskafka/codingtest-harness" \
      org.opencontainers.image.title="studybot" \
      org.opencontainers.image.description="studybot API 서버 (Spring Boot)"

RUN before="$(java -version 2>&1)" \
    && apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y \
    && rm -rf /var/lib/apt/lists/* \
    && after="$(java -version 2>&1)" \
    && if [ "$after" != "$before" ]; then printf 'apt-get upgrade가 Java를 바꿨어요.\n전: %s\n뒤: %s\n' "$before" "$after" >&2; exit 1; fi

RUN groupadd --system --gid 10001 studybot \
    && useradd --system --uid 10001 --gid studybot --no-create-home --home-dir /nonexistent --shell /usr/sbin/nologin studybot

WORKDIR /application
COPY --from=extract /extract/extracted/dependencies/ ./
COPY --from=extract /extract/extracted/spring-boot-loader/ ./
COPY --from=extract /extract/extracted/snapshot-dependencies/ ./
COPY --from=extract /extract/extracted/application/ ./

USER 10001:10001
EXPOSE 8080

# 힙 상한 = 컨테이너 메모리 제한(compose의 mem_limit)의 60%. 나머지는 메타스페이스·스레드·코드 캐시·직접 메모리 몫이다.
# 메모리가 모자라면 반쯤 망가진 채로 버티지 말고 끝내서 restart 정책으로 다시 뜨게 한다. 값의 근거는 S17 PR 판단 기록.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-XX:+ExitOnOutOfMemoryError", "-jar", "application.jar"]
