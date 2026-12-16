# syntax=docker/dockerfile:1

FROM eclipse-temurin:21-jdk-noble AS build
WORKDIR /workspace

COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw && ./mvnw dependency:go-offline -B

COPY src src
RUN ./mvnw package -DskipTests -B \
    && java -Djarmode=tools -jar target/*.jar extract --layers --launcher --destination /workspace/extracted

FROM eclipse-temurin:21-jre-noble
WORKDIR /app

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl ca-certificates \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 1001 azblog \
    && useradd --uid 1001 --gid 1001 --shell /usr/sbin/nologin --create-home azblog \
    && mkdir -p /app/data/media \
    && chown -R azblog:azblog /app

COPY --from=build --chown=azblog:azblog /workspace/extracted/dependencies/ ./
COPY --from=build --chown=azblog:azblog /workspace/extracted/spring-boot-loader/ ./
COPY --from=build --chown=azblog:azblog /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=azblog:azblog /workspace/extracted/application/ ./

USER azblog

ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError -Dfile.encoding=UTF-8"

EXPOSE 8888

HEALTHCHECK --interval=30s --timeout=5s --start-period=45s --retries=3 \
    CMD curl -fsS http://127.0.0.1:8888/actuator/health | grep -q '"status":"UP"' || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
