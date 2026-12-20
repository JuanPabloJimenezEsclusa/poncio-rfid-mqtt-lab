# Multi-stage Dockerfile
# Stage 1: build
FROM maven:3.10-eclipse-temurin-27 AS build
WORKDIR /workspace
COPY pom.xml .
COPY src/ ./src/
RUN mvn -B -ntp -DskipTests package

# Stage 2: runtime JRE
FROM eclipse-temurin:27-jre
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
RUN useradd --system --uid 10001 --no-create-home app
WORKDIR /app
COPY --from=build --chown=app:app /workspace/target/*.jar /app/app.jar
USER 10001
EXPOSE 8080 5084 5085
ENTRYPOINT ["java","-jar","/app/app.jar"]
