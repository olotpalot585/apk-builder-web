# Bongo APK Builder — web service for Render.com
# Build context: repository root (this Dockerfile lives at the root).
FROM eclipse-temurin:17-jdk-alpine AS build
WORKDIR /src
COPY webbuilder/src ./webbuilder/src
RUN mkdir -p /out/classes \
 && javac -encoding UTF-8 -d /out/classes $(find webbuilder/src -name '*.java')

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
COPY --from=build /out/classes ./classes
COPY webbuilder/public ./public
RUN mkdir -p data logs

# Render injects PORT automatically; EXPOSE is documentation only.
ENV PORT=4567
EXPOSE 4567

ENTRYPOINT ["java", "-Dfile.encoding=UTF-8", "-cp", "classes", "com.apkbuilder.web.Main"]
