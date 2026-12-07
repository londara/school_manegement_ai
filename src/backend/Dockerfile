# syntax=docker/dockerfile:1
# req: S1-T17, ADR-001 (Java 25), ADR-002 (Kubernetes), ADR-004 (non-root, no secrets in images)
# Built in CI only (the developer PC has no Docker). One image for both processes:
# SPRING_PROFILES_ACTIVE=api or =worker (set by the Helm chart).

FROM eclipse-temurin:25-jdk-noble AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 bash mvnw -B -ntp -q dependency:go-offline
COPY src src
# Tests already ran in the CI "backend" job; here we only package.
RUN --mount=type=cache,target=/root/.m2 bash mvnw -B -ntp -q -DskipTests package \
 && java -Djarmode=tools -jar target/school-management-backend-*.jar extract --layers --launcher --destination /layers

FROM eclipse-temurin:25-jre-noble
# Security fixes Ubuntu published after the base image was built (Trivy blocks fixable HIGH / CRITICAL, ADR-008 #3)
RUN apt-get update \
 && apt-get upgrade -y --no-install-recommends \
 && rm -rf /var/lib/apt/lists/*
RUN groupadd --system --gid 10001 app && useradd --system --uid 10001 --gid app --no-create-home app
WORKDIR /app
# Layers from least to most often changed, for small image updates.
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
USER 10001
EXPOSE 8080 8081
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djava.io.tmpdir=/tmp"
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
