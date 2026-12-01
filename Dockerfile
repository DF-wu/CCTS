# syntax=docker/dockerfile:1
FROM maven:3.9.16-eclipse-temurin-17-noble@sha256:1a352420f7aba21f5ad08df31bab55f74c013fb491f1ae8ab1dd7ff9ed698584 AS build
WORKDIR /build
COPY pom.xml ./
COPY src ./src
RUN --mount=type=cache,target=/root/.m2,sharing=locked,id=ccts-maven \
    mvn -B -ntp verify

FROM eclipse-temurin:24-jre-noble@sha256:b416d02335e702b0403ff280de9475a3348e29382285969c9d4e17862ce632e7
WORKDIR /app
COPY --from=build /build/target/CCTS-*.jar /app/ccts.jar
LABEL org.opencontainers.image.source="https://github.com/DF-wu/CCTS" \
      org.opencontainers.image.description="Composite Contract Testing Service"
USER 10001:10001
EXPOSE 58080
ENTRYPOINT ["java", "-jar", "/app/ccts.jar"]
