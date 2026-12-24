# Builds and runs the backend from source (used by Railway, Render and similar platforms).
# The older deploy/Dockerfile expects a jar built beforehand and is kept for that workflow.

# ---- Build stage: compile and package the jar ----
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
# Download dependencies first so they are cached when only source code changes.
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q -DskipTests package && cp target/*.jar /src/app.jar

# ---- Run stage: small Java 21 runtime, non-root user ----
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build --chown=10001:10001 /src/app.jar /app/app.jar
USER 10001:10001
# The platform sets PORT; the app reads it (server.port=${PORT:8080}).
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
