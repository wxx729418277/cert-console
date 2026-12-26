FROM node:22-bookworm-slim AS frontend
WORKDIR /build/web
RUN npm install --global pnpm@10.2.0
COPY web/package.json web/pnpm-lock.yaml ./
RUN pnpm install --frozen-lockfile
COPY web/index.html web/tsconfig.json web/vite.config.js ./
COPY web/src ./src
RUN pnpm build

FROM maven:3.9-eclipse-temurin-21 AS backend
WORKDIR /build
COPY pom.xml ./
COPY src ./src
COPY --from=frontend /build/web/dist ./web/dist
RUN mvn -B -ntp -DtrimStackTrace=true -Dmaven.test.redirectTestOutputToFile=true package spotless:check

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
RUN mkdir -p /app/data && chown 10001:10001 /app/data && chmod 700 /app/data
COPY --from=backend /build/target/cert-console-*.jar /app/console.jar
USER 10001:10001
EXPOSE 18443
ENTRYPOINT ["java","-jar","/app/console.jar"]
