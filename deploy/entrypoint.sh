#!/bin/sh
# Writes appinventor.ini from the environment, makes sure the cookie key
# exists (and survives restarts), then starts the web app and the build server.
set -eu
cd /opt/appinventor/webapps

: "${DB_HOST:=db}"
: "${DB_NAME:=appinventor_db}"
: "${DB_USER:=appinventor}"
: "${DB_PASSWORD:?Set DB_PASSWORD}"
: "${APPQUEST_SIGNUP_CODE:=open}"

set_ini() { # key value
  awk -v k="$1" -v v="$2" '
    BEGIN { done = 0 }
    $0 ~ "^"k"[ ]*=" { print k " = " v; done = 1; next }
    { print }
    END { if (!done) print k " = " v }' appinventor.ini > appinventor.ini.new
  mv appinventor.ini.new appinventor.ini
}

cp appinventor.ini.sample appinventor.ini
set_ini jdbc.url "jdbc:postgresql://${DB_HOST}/${DB_NAME}"
set_ini jdbc.user "${DB_USER}"
set_ini jdbc.password "${DB_PASSWORD}"
set_ini appquest.signup.code "${APPQUEST_SIGNUP_CODE}"

# The key that signs sign-in cookies lives on the data volume, so it survives
# restarts (otherwise everybody would be signed out each time). It must stay
# outside the webapps folder: Jetty serves any folder it finds there.
rm -rf authkey
if [ ! -f /data/authkey/meta ]; then
  (cd /data && java -jar /opt/appinventor/webapps/starter.jar makeauthkey)
fi
chmod -R go-rwx /data/authkey
set_ini session.keyfile /data/authkey

if [ "${APPQUEST_BUILDSERVER:-on}" != "off" ]; then
  java -Xmx1828m -cp "/opt/appinventor/buildserver/*" \
    com.google.appinventor.buildserver.BuildServer --dexCacheDir /tmp/dxcache &
fi
exec java -jar starter.jar nobuildserver
