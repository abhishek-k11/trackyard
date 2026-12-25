# 1. The dashboard
FROM node:26-slim AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci
COPY web .
RUN npm run build

# 2. The Java app, with the dashboard inside it
FROM maven:3-eclipse-temurin-25 AS build
WORKDIR /app
COPY pom.xml .
COPY src src
COPY --from=web /web/dist/web/browser src/main/resources/static
# The cache keeps downloaded libraries, so later builds are much faster
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -Dmaven.test.skip=true package

# 3. What actually runs
FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /app/target/trackyard.jar app.jar
USER 1000
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
