# Olipingo app

The Android app around **Olipingo**, a personal walking, rehab and meal coach that lives as a
claude.ai artifact (Olivia the olive, dietitian; Pingo the penguin, sports coach). The artifact is the
brain; this app shows it full screen, keeps the claude.ai sign-in, opens the camera for meal photos,
opens other sites (Foulée, WhatsApp) in their own app, and updates itself.

This repo is public on purpose: it holds only the app code and its releases, so the installed app can
find updates without a password. No personal data lives here; the artifact and its data stay private
on claude.ai, and the project notes stay in the private Olipingo repo.

## Install and update

- First install: open the latest release (Releases), download the `.apk`, allow the installation.
  Android may ask once to allow your browser to install apps, and Play Protect may ask to scan an app
  from an unknown developer: choose to scan or install anyway, once.
- Updates: the app checks this repo's latest release at start (and when you come back after 30 min)
  and offers to install it. The first time, Android asks to allow Olipingo to install updates.

## Signing: why the phone does not complain at each update

- Every release is a **release build signed with one private key**, from the very first version. The
  public debug key is never used: Play Protect flags debug-signed apps (lesson from Echo-app 0.4).
- The key is not in this repo. The workflow reads it from the repo secrets `OLIPINGO_KEYSTORE_B64` (the
  PKCS12 file in base64) and `OLIPINGO_KEYSTORE_PASSWORD`, alias `olipingo`, and refuses to build
  without them. Keep a backup of the `.p12`: without it, a new version can only be installed after
  uninstalling the app (and signing in again).
- Before installing an update, the app checks the downloaded APK: same package, higher version code,
  and the **same signing certificate** as the installed app. Anything else is refused.
- The update is opened in **Android's own installer screen** (one tap to confirm), as in Echo-app.
  0.1.0 and 0.1.1 installed updates themselves through `PackageInstaller` without asking: Play Protect
  watches for exactly that in apps that download and install APKs, and flagged Olipingo. Do not go back
  to silent installs.
- Permissions: network, and installing its own updates. Since 0.2.0, also the pedometer's: physical
  activity (the step counter), notifications, and a foreground "health" service. They are asked only
  when the pedometer is started for the first time, and the service runs only between "Je pars
  marcher" and the stop (or one hour without steps). Photos go through the phone's camera app, so the
  app never asks for the camera. No backup of app data (`allowBackup=false`), no clear-text traffic.

## How it is built

`.github/workflows/release.yml` builds and checks the signed APK on every push. On `main`, when
`versionName` in `app/build.gradle` has no release yet, it publishes `v<versionName>` with the APK and
the matching section of `CHANGELOG.md`. To release: bump `versionCode` and `versionName`, add a
`CHANGELOG.md` section, push to `main`.

Launcher icon (since 0.1.4: the three rings, walk / strength / meals, on sand): `node tools/icons/render.js` renders the PNG layers from `tools/icons/icon.html`
(design chosen in the private Olipingo repo, see its docs/decisions.md).

## Bridge

Only pages served as claude.ai artifacts (`https://*.frame.claudeusercontent.com`) see
`window.OlipingoApp`. The page posts JSON `{id, cmd, ...}`; the app answers `{id, ok, ...}`.
Commands: `hello` (app version), `copy` (`text` to the clipboard), `share` (`text` through the
Android share sheet), `openUrl` (`https` only, opened outside the app), `save` (`name`, `text`: a
`.json` backup written to the phone's Downloads, Android 10+, no storage permission), `paste` (answers
`{code, kind}`: the Foulée session code `FS1…` or, since 0.3.0, the Bouclette walk code `BS1…` found in the
clipboard, or `""`; `kind` is `foulee`, `bouclette` or `""`; nothing else from the clipboard ever reaches the page; asked while the window has no focus, it answers once the app gets focus, since
Android only lets the focused app read the clipboard), `inbox` (0.3.0: answers `{code, kind}`, the code received by a link `olipingo://open/<name>?c=BS1…`
(or `FS1…`), given once then forgotten, or `""`; only a whole code of at most 4,000 characters is kept), `keyboard` (opens the soft keyboard for a field
the page has just focused), `podo` (`action`: `status`, `start`, `stop`, `battery`; answers the sensor,
the permissions, and the running walk: `debut`, `pas`, `actives`), `walks` (finished walks waiting for
the page: `{id, debut, fin, m: [steps per minute]}`), `walksAck` (`ids` the page has saved), `dictate` (`prompt`; opens Android's speech recognition screen in French
and answers `{text}` once the person has spoken, or `{ok: false, error: "cancelled" | "unavailable"}`; the
recognizer app listens, so Olipingo asks for no microphone permission), `pas` (`action`: `status`, `on`,
`off`; the day's steps, see below: answers `{pas: {on, sensor, activity, since, last, now, jours}}`,
`jours` being `{"AAAA-MM-JJ": {t, h: [24 hourly steps]}}` for the last 14 days).

## Pedometer

`PedometerService` listens to the phone's step counter while a walk runs, minute by minute (a minute
with 50 steps or more is active). It keeps the walk in the app's private storage until the artifact has
written it into the day as a "dehors" session, so nothing is lost if the page is closed.

## The day's steps (0.2.5)

No service and no notification: `DailySteps` reads the step counter for about a second when the app
opens, about every hour while the phone is awake anyway (inexact alarm that never wakes the phone), once
between 23:50 and 23:58 (the one waking alarm, so each day's total is right), after a restart, after an
update, at shutdown, and at each event of a running walk. `StepLog` (plain Java, tested by
`tools/steplog-test`) keeps only the difference between two readings, spread evenly over the hours in
between; a restart is seen from the boot time and the counter starting again from 0. On by default once
the physical activity permission is granted; `pas` `off` stops the readings and forgets what was kept.
Run the tests with a JDK:
`javac -d out app/src/main/java/fr/olipingo/app/StepLog.java tools/steplog-test/StepLogTest.java && java -cp out fr.olipingo.app.StepLogTest`.
