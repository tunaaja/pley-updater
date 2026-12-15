# Pley-päivitys (Android TV updater)

Small single-activity Android TV app: a "Pley-päivitys" launcher icon that
fetches the newest `pley-android-<version>.apk` from the Pley media server
GitHub releases and installs it on the TV. Once installed on the TV it is
fully self-sufficient: no server, agent or schedule is involved. This
project exists only to compile (and occasionally re-compile, or re-install
after a factory reset of) that APK.

## Environment

- Host: Raspberry Pi 4, Debian arm64 (user tunaaja, home ~)
- JDK 17+ needed (openjdk-21 or openjdk-17); build.sh installs via apt if missing
- Android SDK lives in ~/android-sdk; build.sh downloads it once if missing
  (~500 MB first time)
- build.sh auto-detects aarch64 and swaps the two native SDK binaries
  (aapt2, zipalign) for ARM64 builds from Commit451/android-arm-build-tools,
  because Google ships them x86_64-only. Java-based tools (javac, d8,
  apksigner, keytool) work natively on ARM64.

## Commands

- Build: `./build.sh` -> `pley-paivitys-<version>.apk` in the project root
  (version comes from AndroidManifest.xml)
- Clean rebuild: `rm -rf build && ./build.sh`
- One-time repo bootstrap: `./init-repo.sh` creates the private GitHub repo
  <owner>/pley-paivitys, an SSH deploy key + origin remote, Actions secrets
  (KEYSTORE_BASE64, UPDATER_TOKEN) and the first commit/push. Requires the
  gh CLI logged in (`gh auth status`) and a fine-grained PAT in
  ~/.config/pley-paivitys/token; the user creates both themselves.
- The user installs the APK on the TV themselves: download from the
  GitHub release page and transfer with the Send Files to TV app.
  Never use adb over the network; no adb steps below.

## Division of labor

- The Pi compiles the APK. Debug signing key `debug.keystore` stays in this
  folder: keep it, so re-installs update the app instead of duplicating it.
- The TV-side app needs no maintenance once installed.
- No secrets are involved in this project.

## Safety

Present package installs (apt) and SDK downloads for approval
one by one, run only after approval, per the base policy. Prefer read-only
inspection first. Never delete debug.keystore or the built APK without being
asked to.

## GitHub backup

- `~/bin/git-sync-projects.sh sync pley-paivitys` commits and pushes this
  folder to its private GitHub repo; a nightly cron (03:17) does the same
  for all projects. Run it at every wrap-up so the backup is fresh.
- `release.keystore` (signing) and `Config.java` (injects the GitHub token
  at build time) are never committed: the sync script refuses *.keystore
  and Config.java is gitignored. `release.keystore` must be backed up
  OUTSIDE git (e.g. in Nextcloud): every version must be signed with the
  same key or the TV refuses to install updates on top.
- See the "Pi: projektien GitHub-automaatti" work canvas for the setup.

## Versioning & updater releases

- The app checks FIRST for its own update, then Pley's: the TV icon is
  the whole pipeline, the repo's GitHub releases are the updater's feed.
- Version lives in AndroidManifest.xml (`android:versionName`,
  `android:versionCode`). build.sh reads it and names the APK
  pley-paivitys-<version>.apk.
- Release routine: bump version in the manifest, run
  `~/bin/git-sync-projects.sh sync pley-paivitys` (or plain git push),
  then `git tag v<version> && git push origin v<version>`. Actions builds
  and publishes the release automatically.
- The fine-grained PAT (Contents: read-only, this repo only) lives in
  ~/.config/pley-paivitys/token; build.sh injects it into Config.java.
  Never print, commit or log it.

## Lessons learned

(Newest on top, symptom -> cause -> fix.)

- 2026-12-15: v1.3 — oma päivitys näyttää nyt saman muistiinpanoruudun kuin Pley
  (Install/Skip) ennen asennusta; updater-releaseen lisätty body/tag_name/published_at.
  Koko UI käännetty englanniksi (repo voi mennä julkiseksi): app_name "Pley Updater".
  Pleyn ajantasaisuusehto muutettu: `installed != null && !isNewer(newest, installed)`
  (pelkkä equals tarjosi myös "downgradea"). Tyhjä body -> "<tag> (<date>)\nNo release notes."
- 2026-12-15: v1.2 — oma päivitystarkistus toimii nyt myös ilman tokenia
  (ehto `Config.REPO_SLUG.length() > 0`, Authorization-otsake vain kun token
  non-empty) ja Pleyn julkaisun muistiinpanot (releases-JSON:n `body`) näytetään
  ennen asennusta (versionumero + vieritettävä muutosluettelo + Asenna/Ohita).
  Uusi launcher-art (make-art.py): tumma pohja, vihreä pyöristetty play-nappi,
  4x-ylinäytteistys + box-downsample (ei ulkoisia riippuvuuksia).
- 2026-11-21: GitHub Actions -ajo v1.1 kaatui virheeseen "yes: standard output: Broken pipe"
  (exit 1; sama juurisyy kuin paikallinen exit 141) -> korjaus: build.sh:ssa `set +o pipefail` /
  `set -o pipefail` `yes | sdkmanager --licenses` -rivin ympärille. Korjauksen jälkeen ajo
  onnistui ja julkaisi releasen v1.1 (pley-paivitys-1.1.apk, allekirjoitettu release.keystorella,
  cert SHA-256 6304ddb1...).
- 2026-11-21: Rakennus onnistui: pley-paivitys-1.1.apk (versionCode 2), allekirjoitettu
  debug.keystoren avaimella (CN=Pley Paivitys). Käytetyt versiot: OpenJDK 21.0.13.1
  (javac 21.0.13.1), Android SDK platform android-35, build-tools 36.0.0 — aarch64:lla
  aapt2/zipalign ovat Commit451/android-arm-build-tools -projektin ARM64-binäärit.
- 2026-11-21: build.sh keskeytyi exit-koodiin 141 heti "Android SDK:tä ei löytynyt...:
  ladataan..." -viestin jälkeen -> syy: `set -euo pipefail` + `yes | sdkmanager --licenses`:
  kun sdkmanager päättyy, `yes` kuolee SIGPIPEen (141), pipefail välittää sen ja `set -e`
  katkaisee skriptin -> korjaus: asenna SDK-paketit etukäteen käsin
  (`sdkmanager "platforms;android-35" "build-tools;36.0.0"` + Commit451-installer),
  jolloin build.sh hyppää yli koko latauslohkon (ehto: platforms/android-35/android.jar).
- 2026-11-21: javac-virhe "incompatible types: PendingIntent cannot be converted to
  IntentSender" (UpdateActivity.java:346, `session.commit(pi)`) -> syy:
  PackageInstaller.Session.commit ottaa IntentSenderin, ei PendingIntentiä
  -> korjaus: `session.commit(pi.getIntentSender())`.
- 2026-11-21: javac-virhe "unreported exception JSONException; must be caught or declared
  to be thrown" (UpdateActivity.java:135, `upd.getString("version")` runTask-metodissa,
  joka on Runnable eli ei voi heittää checked-poikkeuksia) -> korjaus: getString
  try/catch -lohkoon, arvo nulliksi virheessä, ehto `newest != null && isNewer(...)`.
