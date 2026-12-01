# syntax=docker/dockerfile:1
FROM maven:3.10.0-eclipse-temurin-26-noble@sha256:69a6c37f0a91fca2c9d0cdd684c9c0ea7b1bc00d4196749c24440b2e02ad163d AS build
WORKDIR /build
COPY pom.xml ./
COPY src ./src
RUN --mount=type=cache,target=/root/.m2,sharing=locked,id=ccts-maven \
    mvn -B -ntp verify

FROM eclipse-temurin:17-jre-noble@sha256:ad806840ae514b83d3d8e3a00a5c1b7302fb0a6ae02bbbaf8a8bf1ffdf5367c6
WORKDIR /app
COPY --from=build /build/target/CCTS-*.jar /app/ccts.jar
LABEL org.opencontainers.image.source="https://github.com/DF-wu/CCTS" \
      org.opencontainers.image.description="Composite Contract Testing Service"
USER 10001:10001
EXPOSE 58080
ENTRYPOINT ["java", "-jar", "/app/ccts.jar"]
