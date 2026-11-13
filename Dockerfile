# syntax=docker/dockerfile:1
# One build stage compiles every module once; each service is a small runtime target:
#   docker build --target patient-service -t carenet/patient-service .
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY contracts contracts
COPY common common
COPY services services
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -DskipTests package

FROM eclipse-temurin:21-jre-jammy AS runtime
RUN useradd --system --uid 10001 carenet
WORKDIR /app
USER 10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=55 -XX:ReservedCodeCacheSize=48m -XX:MaxMetaspaceSize=160m -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError -XX:TieredStopAtLevel=1 -Xss512k"
# Every service exposes Spring's health endpoint on $PORT; bash /dev/tcp avoids installing curl.
HEALTHCHECK --interval=10s --timeout=4s --start-period=60s --retries=6 \
  CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/${PORT} && printf "GET /actuator/health HTTP/1.0\r\n\r\n" >&3 && grep -q "\"UP\"" <&3'
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

FROM runtime AS auth-service
ENV PORT=4005
COPY --from=build /src/services/auth-service/target/auth-service.jar /app/app.jar
EXPOSE 4005

FROM runtime AS patient-service
ENV PORT=4000
COPY --from=build /src/services/patient-service/target/patient-service.jar /app/app.jar
EXPOSE 4000

FROM runtime AS billing-service
ENV PORT=4001
COPY --from=build /src/services/billing-service/target/billing-service.jar /app/app.jar
EXPOSE 4001 9001

FROM runtime AS analytics-service
ENV PORT=4002
COPY --from=build /src/services/analytics-service/target/analytics-service.jar /app/app.jar
EXPOSE 4002

FROM runtime AS notification-service
ENV PORT=4003
COPY --from=build /src/services/notification-service/target/notification-service.jar /app/app.jar
EXPOSE 4003

FROM runtime AS gateway
ENV PORT=4004
COPY --from=build /src/services/gateway/target/gateway.jar /app/app.jar
EXPOSE 4004
