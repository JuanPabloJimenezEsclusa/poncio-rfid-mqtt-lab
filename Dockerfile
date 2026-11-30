# Multi-stage Dockerfile para Spring Boot 4.2 + Java 25
# Stage 1: build con Maven
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /workspace
COPY pom.xml .
COPY src/ ./src/
# -B = batch mode, -DskipTests para acelerar; sin settings.xml personalizado
RUN mvn -B -DskipTests package

# Stage 2: runtime JRE ligero
FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /workspace/target/*.jar /app/app.jar
EXPOSE 8080 5084 5085
# HEALTHCHECK omitido: imagen JRE no trae curl/wget; /actuator/health no está habilitado.
# Para healthcheck TCP real, añadir: HEALTHCHECK --interval=30s --timeout=3s --start-period=10s \
#   CMD bash -c '</dev/tcp/localhost/8080' || exit 1
ENTRYPOINT ["java","-jar","/app/app.jar"]
