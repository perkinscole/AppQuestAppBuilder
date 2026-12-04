# Hosting AppVenture

AppVenture runs as three containers on one Linux server: the app (web server
plus the build server that makes APK files), a PostgreSQL database, and
Caddy, which handles HTTPS.

## What you need

- A Linux server with **4 GB of memory or more** (8 GB to build the image on
  the same machine; 2 GB is enough to run with `APPQUEST_BUILDSERVER=off`).
  Any provider's basic virtual server works.
- A domain name (for example `appquest.myschool.org`) whose DNS A record
  points at the server. Ports 80 and 443 must be reachable.
- Docker with the compose plugin (<https://docs.docker.com/engine/install/>).

## Start it

```bash
git clone <this repository> appquest
```

```bash
cd appquest/deploy
```

```bash
cp .env.example .env
```

Edit `.env`: set `APPQUEST_DOMAIN`, a long random `DB_PASSWORD`, and an
`APPQUEST_SIGNUP_CODE` that you give to your teachers.

```bash
docker compose up -d --build
```

The first build takes 15–30 minutes. When it finishes, open
`https://<your domain>/`.

## First steps on the site

1. On the sign-in page choose **Teacher → Create account** and enter the
   sign-up code from `.env`. **The first teacher account becomes the site
   admin**, so create yours before sharing the address.
2. In the teacher dashboard (`/teacher/`) create a class and say how many students
   to add. Each gets a made-up username (like `SwiftOtter42`); AppVenture never
   asks for or stores students' real names, so keep your own list of who has
   which username.
   The PINs are shown once; print the login cards or copy them down. A
   forgotten PIN is replaced with **New PIN**.
3. Give students the class sign-in link shown on the dashboard.
4. Once all your teachers have accounts, set `APPQUEST_SIGNUP_CODE=disabled`
   in `.env` and run `docker compose up -d` again.

## Looking after it

- **Backups.** Everything (accounts, projects, sharing) is in the database:

  ```bash
  docker compose exec db pg_dump -U appinventor appinventor_db | gzip > appquest-backup.sql.gz
  ```

- **Updating.** `git pull`, then `docker compose up -d --build`.
- **Logs.** `docker compose logs -f app`

## Things to know

- Live collaboration is held in the memory of the one app container. Run a
  single `app` container; do not scale it out behind a load balancer.
- Testing on a phone uses the standard **MIT AI2 Companion** app from the
  app stores. iOS builds are not included.
- `APPQUEST_DOMAIN=localhost` gives a try-out on your own computer at
  `https://localhost/` (the browser will warn about the local certificate).
- Features that depend on MIT's own services (gallery, translation, CloudDB
  default server, chatbot components) are not configured.
