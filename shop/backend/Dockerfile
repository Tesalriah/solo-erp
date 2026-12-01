# syntax=docker/dockerfile:1
FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /app
COPY gradlew /gradle-wrapper/gradlew
COPY gradle/wrapper /gradle-wrapper/gradle/wrapper
COPY shop/backend/settings.gradle.kts shop/backend/build.gradle.kts ./
COPY shop/backend/src ./src
RUN --mount=type=cache,target=/root/.gradle,sharing=locked \
    sh /gradle-wrapper/gradlew --no-daemon --max-workers=2 bootJar

FROM eclipse-temurin:21-jre-jammy
RUN command -v curl >/dev/null
WORKDIR /app
COPY --from=build /app/build/libs/app.jar app.jar
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
