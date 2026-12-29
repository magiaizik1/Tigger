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
RUN apt-get update && apt-get install -y --no-install-recommends util-linux \
    && rm -rf /var/lib/apt/lists/* \
    && mkdir -p /data && chown -R 10001:10001 /data
USER 10001:10001
ENV TIGGER_DATA_DIR=/data
ENV PORT=8080
ENV TIGGER_BIND_HOST=127.0.0.1
# Managed hosting may mount a root-owned volume. Initialize its owner, then drop privileges.
# The explicit --host argument supplied by Compose still takes precedence.
ENTRYPOINT ["/bin/sh","-ec","set -- java -Djava.awt.headless=true \"-Duser.home=$TIGGER_DATA_DIR\" -cp \"/app/classes:/app/lib/*\" Web.WebLauncher --cloud --host \"$TIGGER_BIND_HOST\" \"$@\"; if [ \"$(id -u)\" = 0 ]; then chown 10001:10001 \"$TIGGER_DATA_DIR\"; set -- setpriv --reuid=10001 --regid=10001 --clear-groups --no-new-privs \"$@\"; fi; exec \"$@\"","tigger"]
