FROM eclipse-temurin:21-jdk AS build
WORKDIR /build
COPY lib/ lib/
COPY src/ src/
RUN mkdir classes && find src -name '*.java' > sources.txt \
    && javac -encoding UTF-8 -cp 'lib/*' -d classes @sources.txt \
    && cd src && find . -type f ! -name '*.java' -exec cp --parents {} ../classes/ \;

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/classes /app/classes
COPY --from=build /build/lib /app/lib
RUN mkdir -p /data && chown -R 10001:10001 /data
USER 10001:10001
ENV TIGGER_DATA_DIR=/data
ENV PORT=8080
ENTRYPOINT ["java", "-Djava.awt.headless=true", "-Duser.home=/data", "-cp", "/app/classes:/app/lib/*", "Web.WebLauncher", "--cloud"]
