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

# The key that signs sign-in cookies lives on the data volume. If it were
# regenerated on every start, everybody would be signed out by each restart.
mkdir -p /data/authkey
rm -rf authkey
ln -s /data/authkey authkey
if [ ! -f /data/authkey/meta ]; then
  java -jar starter.jar makeauthkey
fi

if [ "${APPQUEST_BUILDSERVER:-on}" = "off" ]; then
  exec java -jar starter.jar nobuildserver
fi
exec java -jar starter.jar
