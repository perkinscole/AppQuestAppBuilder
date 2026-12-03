# AppQuest: builds the web app and the APK build server, then packages them
# with Jetty into one image. Build from the repository root:
#
#   docker build -f deploy/Dockerfile -t appquest .
#
# The first build takes a while (the GWT compile alone is several minutes and
# wants about 4 GB of memory).

FROM eclipse-temurin:17-jdk-jammy AS build
RUN apt-get update \
 && apt-get install -y --no-install-recommends ant git zip unzip \
 && rm -rf /var/lib/apt/lists/*
WORKDIR /src
COPY . .
ARG APPQUEST_VERSION=appquest
# The build wants a signing key to exist. This one is a throwaway: at run time
# the entrypoint makes the real key in /data, outside the image.
RUN cd appinventor \
 && ant MakeAuthKey \
 && ant -Dgit.build.version=${APPQUEST_VERSION} -Dgit.build.fingerprint=${APPQUEST_VERSION} noplay \
 && ant -f starter/build.xml \
 && mkdir -p /out/webapps /out/buildserver \
 && cp -r image/opt/appinventor/. /out/ \
 && (cd appengine/build/war && zip -qr /out/webapps/appinventor.war .) \
 && cp build/starter.jar ../jettybase/appinventor.tpl ../jettybase/appinventor.ini.sample /out/webapps/ \
 && cp buildserver/build/run/lib/*.jar /out/buildserver/

FROM eclipse-temurin:17-jdk-jammy
RUN apt-get update \
 && apt-get install -y --no-install-recommends tini curl zip unzip \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --home /opt/appinventor --shell /usr/sbin/nologin appquest
COPY --from=build /out /opt/appinventor
COPY deploy/entrypoint.sh /usr/local/bin/appquest-entrypoint
RUN chmod 755 /usr/local/bin/appquest-entrypoint \
 && mkdir -p /data \
 && chown -R appquest /opt/appinventor /data
USER appquest
WORKDIR /opt/appinventor/webapps
ENV LANG=C.UTF-8
VOLUME /data
EXPOSE 8888
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=5 \
  CMD curl -fsS http://localhost:8888/login/health || exit 1
ENTRYPOINT ["/usr/bin/tini", "--", "appquest-entrypoint"]
