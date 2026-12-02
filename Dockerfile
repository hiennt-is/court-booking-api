# syntax=docker/dockerfile:1
#
# Multi-stage build:
#   stage 1 (build)   : full JDK + Maven, compiles and packages the jar  (~500 MB, thrown away)
#   stage 2 (runtime) : JRE only + the app, nothing else                (~250 MB, what we ship)
# Build tools, sources and the Maven cache never reach the final image: smaller and less to attack.
#
#   docker build -t court-booking .
#   docker run -p 8080:8080 -e DB_URL=jdbc:postgresql://host.docker.internal:5432/court_booking court-booking

# ---------- Stage 1: build ----------
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace

COPY mvnw pom.xml ./
COPY .mvn .mvn
# mvnw may have Windows (CRLF) line endings when checked out on Windows; Linux needs LF.
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw

# Tests already ran in CI (and need Docker themselves), so skip them here.
# The cache mount keeps ~/.m2 between builds on the same machine, so dependencies are not
# downloaded again on every code change. (We do not use "dependency:go-offline": it tries to
# fetch everything, including from third-party repositories declared in library poms that
# answer 401, which made the CI build fail.)
COPY src src
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -B --no-transfer-progress package -DskipTests \
    && cp target/*.jar app.jar \
    # Split the fat jar into layers (dependencies change rarely, our code changes often)
    && java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted

# ---------- Stage 2: runtime ----------
FROM eclipse-temurin:21-jre
WORKDIR /app

# Never run as root: if the app is ever compromised, the attacker is not root in the container.
RUN groupadd --system app && useradd --system --gid app --home /app app \
    && mkdir -p /app/uploads && chown app:app /app/uploads

# Copy layers from least to most frequently changing, so pushes/pulls only move what changed.
COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./

USER app
EXPOSE 8080

# Use up to 75% of the container's memory limit for the heap (the JVM is container-aware).
# The prod profile has no default secrets: DB_*, JWT_SECRET, ADMIN_* must be provided at runtime.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError" \
    SPRING_PROFILES_ACTIVE=prod \
    STORAGE_LOCAL_DIR=/app/uploads

ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
