FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /src
COPY backend/pom.xml ./pom.xml
RUN mvn -B -q dependency:go-offline
COPY backend/src ./src
RUN mvn -B -q package

FROM eclipse-temurin:25-jdk-jammy
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/* \
    && useradd --uid 10001 --create-home agricard
WORKDIR /app
COPY --from=build /src/target/agricard-1.0.0.jar /app/app.jar
COPY bridge/CardWorker.java /app/bridge/CardWorker.java
COPY docker/backend-entrypoint.sh /app/entrypoint.sh
RUN mkdir -p /app/bridge/build /app/logs && chown -R agricard:agricard /app && chmod +x /app/entrypoint.sh
USER agricard
EXPOSE 8180
ENTRYPOINT ["/app/entrypoint.sh"]
