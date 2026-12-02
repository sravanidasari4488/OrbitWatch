# ---- build ----
FROM gradle:8.10.2-jdk17 AS build
WORKDIR /app
COPY . .
RUN gradle buildFatJar --no-daemon -x test

# ---- run ----
FROM eclipse-temurin:17-jre
WORKDIR /app
RUN useradd --system --create-home orbit
COPY --from=build /app/build/libs/orbitwatch-backend.jar app.jar
USER orbit
EXPOSE 8080
ENV JAVA_OPTS="-Xmx512m"
HEALTHCHECK --interval=30s --timeout=5s --start-period=40s CMD wget -qO- http://localhost:8080/health || exit 1
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
