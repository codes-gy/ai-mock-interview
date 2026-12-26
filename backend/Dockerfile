# Heroku 컨테이너 배포용 (ADR-010). 저장소 루트가 아니라 backend/ 를 빌드 컨텍스트로 쓴다.
FROM eclipse-temurin:17-jdk AS build
WORKDIR /workspace
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN ./gradlew --no-daemon dependencies > /dev/null
COPY src src
RUN ./gradlew --no-daemon bootJar

FROM eclipse-temurin:17-jre
WORKDIR /app
RUN useradd --system --uid 1001 app
COPY --from=build /workspace/build/libs/app.jar app.jar
USER app
# Heroku는 PORT 환경변수로 포트를 지정한다 (application.yml: server.port=${PORT:8080})
# 512MB dyno에 맞춘 메모리. 힙 비율(MaxRAMPercentage)만 정하면 힙 밖 메모리까지 더해 한도를 넘는다(R14).
# 더 큰 dyno에서는 Heroku Config Vars의 JAVA_TOOL_OPTIONS로 바꾼다
ENV JAVA_TOOL_OPTIONS="-Xmx256m -Xss512k -XX:+UseSerialGC -XX:MaxMetaspaceSize=192m -XX:ReservedCodeCacheSize=64m"
CMD ["sh", "-c", "exec java -jar app.jar"]
