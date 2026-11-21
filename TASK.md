# TASK: Build the Pley-päivitys APK on this Pi

## Phase 0 — Verify environment

- Check `uname -m` is aarch64 and Java toolchain state (`command -v javac`).
- Check the project files exist: AndroidManifest.xml, build.sh,
  res/values/strings.xml, res/drawable/banner.png, res/mipmap-xxxhdpi/,
  src/fi/pleyupdate/UpdateActivity.java.
- Check free disk space (SDK needs ~1 GB total).
- If anything is missing, stop and report instead of improvising.

## Phase 1 — Build

- Run `./build.sh`. It installs JDK and the Android SDK on first run
  (downloads ~500 MB, a few minutes on the Pi) — present those steps for
  approval before running.
- Expected output: steps [1/5]...[5/5] and final
  "Valmis: ~/pley-paivitys/pley-paivitys-<version>.apk (v<version>)".
  Note: build.sh generates src/.../Config.java (token) automatically and
  gitignores it; the token is not in git, do not print it.
- If the Commit451 ARM64 installer step fails, report the error verbatim.
  Do not substitute third-party binaries from elsewhere.
- On javac/aapt2/d8 errors: quote the exact errors back verbatim and stop.

## Phase 2 — Release (the agent never touches the TV)

- If `git remote get-url origin` fails (first run), the repo does not exist
  yet. Check `gh auth status`: if the gh CLI is not logged in, stop and ask
  the user to run `gh auth login` first — that step is the user's alone.
  Then run `./init-repo.sh` (present for approval): it creates the private
  repo <owner>/pley-paivitys, the SSH deploy-key remote, Actions secrets
  and the first push. If ~/.config/pley-paivitys/token is missing, stop and
  ask the user to create the fine-grained PAT (Contents: read-only, this
  repo only) in the browser and save it there; the script sets the
  UPDATER_TOKEN secret from it.
- Commit and push, then tag: `git tag v<version> && git push origin v<version>`.
  Actions builds and publishes the release with the APK asset.
- The user downloads the APK on their phone from the GitHub release page,
  transfers it to the TV with the Send Files to TV app and installs it
  via a file manager, granting "Install unknown apps" to that file
  manager. This is the user's own routine; do not use adb.
- Subsequent updates happen inside the app itself (self-update first,
  then Pley), straight from GitHub releases.

## Phase 3 — Wrap-up

- Record the JDK and build-tools versions used in AGENTS.md "Lessons
  learned".
- If the task changed the app's code: bump android:versionName (and
  versionCode) in AndroidManifest.xml, rebuild, push (sync) and then
  `git tag v<version> && git push origin v<version>` so Actions publishes
  the release the TV app watches. Present the tag push for approval.
- Run `~/bin/git-sync-projects.sh sync pley-paivitys` to commit and push
  (present it for approval first; skip gracefully if the script or repo
  is not set up yet and say so).
- Mark this task DONE with today's date below.

Status: DONE 2026-11-21 — APK pley-paivitys-1.1.apk rakennettu (aarch64, build-tools 36.0.0),
repo tunaaja/pley-paivitys luotu, main + tag v1.1 pushattu, Actions julkaisi releasen v1.1
(pley-paivitys-1.1.apk, release-allekirjoitus). TV-asennus jää käyttäjälle (release-sivulta +
Send Files to TV).
