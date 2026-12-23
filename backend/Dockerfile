# syntax=docker/dockerfile:1
FROM eclipse-temurin:21.0.13.1_2-jdk AS build
WORKDIR /build

COPY --chmod=0755 mvnw ./
COPY .mvn/ ./.mvn/
COPY pom.xml ./
COPY src/main/ ./src/main/

RUN --mount=type=cache,id=yigo-backend-maven,target=/root/.m2,sharing=locked \
    ./mvnw -B -Dmaven.test.skip=true package

FROM eclipse-temurin:21.0.13.1_2-jre
LABEL org.opencontainers.image.source="https://github.com/MOIYS/yigo-heojang-springboot"
WORKDIR /app

RUN groupadd --gid 10001 app \
    && useradd --uid 10001 --gid app --no-create-home --shell /usr/sbin/nologin app
COPY --from=build /build/target/yigo-heojang-backend.jar ./app.jar

USER app:app
EXPOSE 8080 8081
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
