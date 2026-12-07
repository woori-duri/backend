FROM eclipse-temurin:21-jdk-jammy AS build

WORKDIR /workspace
COPY gradlew build.gradle settings.gradle ./
COPY gradle/ ./gradle/
COPY src/main/ ./src/main/

RUN chmod +x gradlew \
    && ./gradlew --no-daemon bootJar \
    && mkdir -p /out \
    && cp build/libs/*.jar /out/app.jar

FROM eclipse-temurin:21-jre-jammy AS runtime

RUN groupadd --system spring \
    && useradd --system --gid spring --home-dir /app --shell /usr/sbin/nologin spring

WORKDIR /app
COPY --from=build --chown=spring:spring /out/app.jar ./app.jar

USER spring:spring
EXPOSE 8080 8081
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
