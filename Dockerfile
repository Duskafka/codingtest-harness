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
# - jar를 레이어로 풀어 의존성 레이어와 앱 코드 레이어를 나눈다. 코드만 바뀐 배포는 앱 레이어만 받는다.
#   방식은 Spring Boot 4.1 문서 'Dockerfiles'(java -Djarmode=tools … extract --layers) 그대로다.
# - root가 아닌 고정 UID(10001)로 실행한다.
# - JVM은 컨테이너 메모리 제한을 기본으로 인식한다(UseContainerSupport). 힙은 제한의 비율로 잡는다(아래 ENTRYPOINT).

FROM eclipse-temurin:26.0.2.1_1-jre-noble@sha256:adfd44c114916dc79fa9a24087fbac34252096edb9892d1c2d9d82db3f8947b3 AS extract
WORKDIR /extract
COPY build/libs/*.jar application.jar
RUN java -Djarmode=tools -jar application.jar extract --layers --destination extracted

FROM eclipse-temurin:26.0.2.1_1-jre-noble@sha256:adfd44c114916dc79fa9a24087fbac34252096edb9892d1c2d9d82db3f8947b3
LABEL org.opencontainers.image.source="https://github.com/Duskafka/codingtest-harness" \
      org.opencontainers.image.title="studybot" \
      org.opencontainers.image.description="studybot API 서버 (Spring Boot)"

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
