# syntax=docker/dockerfile:1.7
# PayOps360 API. Build: docker build -t payops360-backend backend/
# The image holds no secrets and no profile; set SPRING_PROFILES_ACTIVE and the
# secrets (JWT_SECRET, DATA_ENCRYPTION_KEY, DB_*) at run time.

FROM eclipse-temurin:25-jdk-noble AS build
WORKDIR /src
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 sed -i 's/\r$//' mvnw && chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY src/ src/
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q -DskipTests package \
    && java -Djarmode=tools -jar target/payops360-*.jar extract --layers --launcher --destination /app

FROM eclipse-temurin:25-jre-noble
# curl only for the container health check (ECS / compose).
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system --gid 10001 payops && useradd --system --uid 10001 --gid payops --no-create-home payops
WORKDIR /app
# Least-changing layers first so dependency layers stay cached between releases.
COPY --from=build --chown=payops:payops /app/dependencies/ ./
COPY --from=build --chown=payops:payops /app/spring-boot-loader/ ./
COPY --from=build --chown=payops:payops /app/snapshot-dependencies/ ./
COPY --from=build --chown=payops:payops /app/application/ ./
USER 10001:10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/urandom" \
    PAYOPS_PORT=8417
EXPOSE 8417
HEALTHCHECK --interval=30s --timeout=5s --start-period=120s --retries=3 CMD curl -fs http://127.0.0.1:8417/actuator/health/liveness || exit 1
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
