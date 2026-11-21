#!/usr/bin/env bash
# Kääntää pley-paivitys-<versio>.apk:n Debianissa/Ubuntussa.
# Toimii sekä x86_64 että arm64 (Raspberry Pi 4): ARM64:lla aapt2 ja zipalign
# korvataan Commit451/android-arm-build-tools -projektin binääreillä, koska
# Googlen SDK toimittaa ne vain x86_64-versiona.
#
# Versio luetaan AndroidManifest.xml:n android:versionName-attribuutista.
# Nostaminen: muuta se (esim. 1.0 -> 1.1) ennen kääntöä; APK saa nimensä
# siitä, ja Pley-päivitys-sovellus vertaa sitä omaan versioonsa.
#
# Sovelluksen sisäinen GitHub-tarkistusta varten (valinnaiset, ei committa):
#   ~/.config/pley-paivitys/repo    = esim. tunnus/pley-paivitys
#   ~/.config/pley-paivitys/token   = hienojakoinen PAT (vain Contents: read-only)
#   (tai ympäristömuuttujat REPO_SLUG ja GITHUB_TOKEN; ne voittavat)
#
# Allekirjoitus: käyttää projektikansion release.keystorea jos on, muuten
# luo/pitä paikallisen debug.keystoren. CI käyttää samaa release.keystorea
# (Actions-secret KEYSTORE_BASE64), jotta kaikki versiot ovat allekirjoitettu
# samalla avaimella eikä TV:n asennus blokkaudu allekirjoitusriitaan.
set -euo pipefail
cd "$(dirname "$0")"

SDK="${SDK:-$HOME/android-sdk}"
API=35
BT="36.0.0"
PLAT="$SDK/platforms/android-$API/android.jar"
BTD="$SDK/build-tools/$BT"
ARCH="$(uname -m)"

VERSION="$(grep -o 'android:versionName="[^"]*"' AndroidManifest.xml | head -1 | cut -d'"' -f2)"
if [ -z "$VERSION" ]; then
  echo "VIRHE: AndroidManifest.xml ei sisällä android:versionName-attribuuttia." >&2
  exit 1
fi
OUT="pley-paivitys-$VERSION.apk"

CFG_DIR="$HOME/.config/pley-paivitys"
REPO_SLUG="${REPO_SLUG:-$(cat "$CFG_DIR/repo" 2>/dev/null || echo "OMISTAJA/pley-paivitys")}"
GITHUB_TOKEN="${GITHUB_TOKEN:-$(cat "$CFG_DIR/token" 2>/dev/null || true)}"

if ! command -v javac >/dev/null 2>&1; then
  echo "JDK puuttuu: asennetaan..."
  sudo apt-get update -qq
  sudo apt-get install -y -qq openjdk-21-jdk-headless \
    || sudo apt-get install -y -qq openjdk-17-jdk-headless
fi

if [ ! -f "$PLAT" ]; then
  echo "Android SDK:tä ei löytynyt polusta $SDK: ladataan..."
  mkdir -p "$SDK/cmdline-tools"
  if [ ! -d "$SDK/cmdline-tools/latest" ]; then
    curl -fsSL -o /tmp/clt.zip \
      https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
    unzip -qo /tmp/clt.zip -d "$SDK/cmdline-tools"
    rm -rf "$SDK/cmdline-tools/latest"
    mv "$SDK/cmdline-tools/cmdline-tools" "$SDK/cmdline-tools/latest"
  fi
  # pipefail pois tältä riviltä: `yes` kuolee SIGPIPE:een (141) kun sdkmanager
  # päättyy, ja pipefail+set -e luulisi sen virheeksi. Ilman pipefailia putken
  # tila on sdkmanagerin oma (oikeanpuoleisin), joten todelliset virheet
  # pysyvät havaittavina.
  set +o pipefail
  yes | "$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" --licenses >/dev/null
  set -o pipefail
  "$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" \
    "platforms;android-$API" "build-tools;$BT" >/dev/null

  # ARM64: Googlen natiivit (aapt2, zipalign) eivät aja — vaihdetaan ARM-binääreihin.
  if [ "$ARCH" = "aarch64" ]; then
    echo "ARM64: asennetaan aapt2/zipalign ARM64-binäärit (Commit451)..."
    curl -fsSL \
      https://raw.githubusercontent.com/Commit451/android-arm-build-tools/main/install.sh \
      -o /tmp/arm-build-tools-install.sh
    bash /tmp/arm-build-tools-install.sh --version "$BT" --sdk "$SDK"
  fi
fi

# --- Config.java: repo-slug ja token (ei gitin alle koskaan) ---------------
SRC_CFG="src/fi/pleyupdate/Config.java"
mkdir -p "$(dirname "$SRC_CFG")"
cat > "$SRC_CFG" <<EOF
package fi.pleyupdate;

/** Generoitu build.sh:llä käännöksen yhteydessä. Älä committaa (token!). */
public final class Config {
    public static final String REPO_SLUG = "$REPO_SLUG";
    public static final String GITHUB_TOKEN = "$GITHUB_TOKEN";
    public static final String VERSION = "$VERSION";

    private Config() {}
}
EOF
touch .gitignore
for g in "src/fi/pleyupdate/Config.java" "release.keystore" "debug.keystore" "build/"; do
  grep -qxF "$g" .gitignore || echo "$g" >> .gitignore
done
sort -u -o .gitignore .gitignore 2>/dev/null || true

KEYSTORE="debug.keystore"
STOREPASS="android"
if [ -s release.keystore ]; then
  KEYSTORE="release.keystore"
  STOREPASS="${RELEASE_STOREPASS:-android}"
fi

rm -rf build
mkdir -p build/gen build/classes

echo "[1/5] resurssit ($ARCH, versio $VERSION)..."
"$BTD/aapt2" compile --dir res -o build/res.zip
"$BTD/aapt2" link -o build/app.unsigned.apk -I "$PLAT" \
  --manifest AndroidManifest.xml --java build/gen build/res.zip \
  --min-sdk-version 24 --target-sdk-version 34

echo "[2/5] java..."
find src -name '*.java' > build/sources.txt
find build/gen -name '*.java' >> build/sources.txt
javac --release 8 -encoding UTF-8 -classpath "$PLAT" \
  -d build/classes @build/sources.txt

echo "[3/5] dex..."
"$BTD/d8" --release --min-api 24 --lib "$PLAT" --output build \
  $(find build/classes -name '*.class')
pushd build >/dev/null && zip -qju app.unsigned.apk classes.dex && popd >/dev/null

echo "[4/5] align..."
"$BTD/zipalign" -f 4 build/app.unsigned.apk build/app.aligned.apk

echo "[5/5] sign ($KEYSTORE)..."
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
    -alias pleyupdate -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Pley Paivitys" >/dev/null 2>&1
fi
"$BTD/apksigner" sign --ks "$KEYSTORE" --ks-pass "pass:$STOREPASS" \
  --key-pass "pass:android" --min-sdk-version 24 \
  --out "$OUT" build/app.aligned.apk

echo
echo "Valmis: $(pwd)/$OUT (v$VERSION)"
if [ -z "$GITHUB_TOKEN" ]; then
  echo "HUOM: tokenia ei ole asetettu -> APK ohittaa oman päivitystarkistuksen."
  echo "      Aseta ~/.config/pley-paivitys/token (hienojakoinen PAT, Contents: read-only)."
fi
echo "Eka asennus: siirrä TV:hen esim. Send Files to TV -sovelluksella ja asenna"
echo "Julkaisu: git tag v$VERSION && git push origin v$VERSION  (Actions rakentaa ja julkaisee)"
