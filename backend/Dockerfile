# Build: maven 3.9 + JDK 21
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src src
RUN mvn -B -q package -DskipTests

# Runtime: JRE 21 gọn nhẹ, chạy bằng user không phải root
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN adduser -D -u 10001 eduroom && mkdir -p /app/data/uploads && chown -R eduroom:eduroom /app
COPY --from=build --chown=eduroom:eduroom /app/target/eduroom-backend-*.jar app.jar
USER eduroom
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --retries=3 \
  CMD wget -q -O /dev/null http://127.0.0.1:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]
