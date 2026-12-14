# syntax=docker/dockerfile:1
# req: S1-T17, ADR-001 (Java 25), ADR-002 (Kubernetes), ADR-004 (non-root, no secrets in images)
# Built in CI only (the developer PC has no Docker). Two targets from one build:
#   api    (default, last stage): the API; SPRING_PROFILES_ACTIVE=api
#   worker (--target worker): the same app plus headless Chromium and the Khmer OS fonts for report book PDFs
#          (ADR-009 #4); SPRING_PROFILES_ACTIVE=worker. The API image gets no browser.

# SEC-04: base images pinned by digest (Dependabot keeps them current)
FROM eclipse-temurin:25-jdk-noble@sha256:e1a6ad3d4280bd8c0e501c240b51c85534caf2322a2ae9156fc64ed263f3892f AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 bash mvnw -B -ntp -q dependency:go-offline
COPY src src
# Tests already ran in the CI "backend" job; here we only package.
RUN --mount=type=cache,target=/root/.m2 bash mvnw -B -ntp -q -DskipTests package \
 && java -Djarmode=tools -jar target/school-management-backend-*.jar extract --layers --launcher --destination /layers

FROM eclipse-temurin:25-jre-noble@sha256:22979b66470fe2b26bfe2716793388ddcc131cc6965772f1d0383c8154138fdd AS base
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

# --- worker: + chrome-headless-shell (Chrome for Testing, pinned; the version the tests ran with) + Khmer OS fonts
FROM base AS worker
ARG CHROME_HEADLESS_SHELL_VERSION=159.0.8154.6
# SEC-04: SHA-256 of that version's linux64 zip; the build stops if the download differs. Update both together.
ARG CHROME_HEADLESS_SHELL_SHA256=77a6442fd3c8acd3bef9e1067fc26f5ef464277d22f0e8cb58dc3e4077a3e458
USER root
RUN apt-get update \
 && apt-get install -y --no-install-recommends fonts-khmeros fontconfig ca-certificates curl unzip \
      libnss3 libnspr4 libdbus-1-3 libatk1.0-0t64 libatk-bridge2.0-0t64 libcups2t64 libxkbcommon0 libxcomposite1 \
      libxdamage1 libxfixes3 libxrandr2 libgbm1 libpango-1.0-0 libcairo2 libasound2t64 \
 && curl -fsSL -o /tmp/chs.zip \
      "https://storage.googleapis.com/chrome-for-testing-public/${CHROME_HEADLESS_SHELL_VERSION}/linux64/chrome-headless-shell-linux64.zip" \
 && echo "${CHROME_HEADLESS_SHELL_SHA256}  /tmp/chs.zip" | sha256sum -c - \
 && unzip -q /tmp/chs.zip -d /opt \
 && rm /tmp/chs.zip \
 && apt-get purge -y curl unzip \
 && apt-get autoremove -y \
 && rm -rf /var/lib/apt/lists/* \
 && fc-cache -f
USER 10001
# Chromium and fontconfig write their caches under HOME: /tmp is the pod's writable emptyDir (read-only root).
# --enable-native-access: the worker makes itself non-dumpable (prctl) before an unsandboxed render (N-05)
ENV APP_PDF_CHROMIUM_PATH=/opt/chrome-headless-shell-linux64/chrome-headless-shell \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djava.io.tmpdir=/tmp --enable-native-access=ALL-UNNAMED" \
    HOME=/tmp \
    XDG_CACHE_HOME=/tmp/.cache

# --- api (default target, last): the base image as it is
FROM base AS api
