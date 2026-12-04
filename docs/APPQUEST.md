# How AppVenture differs from MIT App Inventor

AppVenture is MIT App Inventor with a small set of additions. Upstream code is
touched in as few places as possible so that pulling in new App Inventor
releases stays practical.

## Accounts

| Kind | Signs in with | Stored as |
|---|---|---|
| Teacher | email + password | a normal App Inventor account, plus a row in `aq_teacher` |
| Student | class code + username + PIN | an account whose email is `username@classcode`, plus a row in `aq_student` |

- PINs and passwords are stored hashed (PBKDF2). A PIN can be shown only at
  the moment it is created or reset.
- Eight wrong sign-in attempts lock that login for five minutes.
- `appquest.signup.code` in `appinventor.ini` controls teacher sign-up:
  `open`, `disabled`, or a code teachers must type.
- The original email/password login no longer creates accounts on the fly.

Server code: `appinventor/appengine/src/com/google/appinventor/server/appquest/`
(`AqServlet` is the JSON API under `/aq/`, `AqDb` the tables). Pages:
`war/login.jsp`, `war/teacher/index.html`.

## Who can open a project

Projects still belong to one account. `AqStorageIo` wraps the storage layer
and, for every call that names a project, checks what the caller may do:

| Level | Who | Can |
|---|---|---|
| owner | the account that created it | everything |
| edit | people added with "can edit", or who used the edit link | open and change it, live with others |
| view | people added with "can view", view-link users, and the teacher of the owner's class | open it read-only |

`AqStorageIo.java` is generated: after changing the `StorageIo` interface run
`python3 misc/appquest/gen_storage_wrapper.py` from `appinventor/`.

Share links look like `/s/<token>` and only work for signed-in users.
"Reset links" in the Share dialog invalidates the old ones.

## Read-only view

`/?aqview=<project id>` opens the editor in App Inventor's existing
read-only single-project mode. The browser sends an `X-AppQuest-View` header
with every request and `OdeAuthFilter` turns that into a read-only session,
so the server refuses writes no matter what the page does.

## Live collaboration

- Each browser with a shared project open holds an event stream
  (`GET /aq/collab/stream`) and posts its changes to `/aq/collab/send`.
  `AqCollabHub` relays them to everyone else in the same project.
- Blocks: Blockly change events are sent as JSON and replayed on the other
  side. Designer: property changes, adds, moves, renames and deletes are sent
  as small operations keyed by each component's Uuid
  (`AqDesignerSync.java`).
- Someone who joins asks the people already there for the current state, so
  they see work that has not been auto-saved yet.
- Every browser still auto-saves as usual; the last save wins. Two people
  editing the *same* property or block at the same instant will end with one
  of the two values.
- The hub lives in memory, so AppVenture must run as a single server process.

Client code: `war/static/appquest/appquest.js` (the bar, Share dialog and
network code) and `client/appquest/AqBridge.java` (the hooks into the GWT
editor).

## Branding and look

The playful look (chunky buttons, violet top bar, Nunito and Titan One fonts)
is `war/static/appquest/editor.css` for the editor and `aq.css` for the
sign-in page and teacher dashboard. `editor.css` is layered on top of App
Inventor's own stylesheets rather than editing them.

The name and logo are changed in `OdeMessages.java` (English strings),
`war/static/images/codi-logo*.svg`, `war/static/appquest/logo.svg` and the
welcome dialog image. Translations other than English still say
"App Inventor" in places.
