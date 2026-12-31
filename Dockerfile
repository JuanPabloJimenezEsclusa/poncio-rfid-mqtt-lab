# Multi-stage Dockerfile
# Stage 1: resolve dependencies only (fast rebuild when pom.xml changes)
FROM maven:3.10-eclipse-temurin-27 AS deps
WORKDIR /workspace
COPY pom.xml .
RUN mvn -B -ntp dependency:go-offline -q 2>/dev/null || true

# Stage 2: compile & package (caches dependency resolution)
FROM deps AS build
COPY src/ ./src/
RUN mvn -B -ntp -DskipTests package

# Stage 3: custom JRE + app (smallest possible image)
FROM eclipse-temurin:27-jre-alpine
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseG1GC -XX:MaxGCPauseMillis=20"
RUN adduser -D -u 10001 app && \
    mkdir -p /app
COPY --from=build /workspace/target/*.jar /app/app.jar
USER 10001
EXPOSE 8080 5084 5085
HEALTHCHECK --interval=10s --timeout=3s --start-period=30s --retries=3 \
  CMD wget -qO- http://localhost:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
