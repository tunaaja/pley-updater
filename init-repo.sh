#!/usr/bin/env bash
# init-repo.sh — luo pley-paivitys-projektille GitHub-repon ja käyttövalmiit
# kytkennät (kertaluonteinen).
#
# Vaatimukset:
#   - gh CLI asennettuna ja autentikoituna: `gh auth login` (rajoitettu
#     SSH-avain tai token-asetus kysymysten mukaan)
#   - Hienojakoinen PAT (vain Contents: read-only, vain tälle relle)
#     käyttäjän luomana selaimessa: Settings -> Developer settings ->
#     Fine-grained tokens. Tallenna se: ~/.config/pley-paivitys/token
#
# Mitä tekee:
#   1. Luo yksityisen repon OWNER/pley-paivitys (jos ei ole olemassa)
#   2. git init + origin SSH-remoteen (oma deploy-avain, write-oikeus,
#      jota git-sync-projects.sh ja cron käyttävät ilman PAT-tokenia)
#   3. Asettaa Actions-secretit KEYSTORE_BASE64 ja UPDATER_TOKEN
#   4. Kirjoittaa ~/.config/pley-paivitys/repo (self-update lukee sen)
#   5. Tekee ensimmäisen commitin ja pushin
#
# Käyttö:  ./init-repo.sh [OMISTAJA/pley-paivitys]
#          (ilman argumenttia käyttää ~/.config/pley-paivitys/repo:tä tai
#           gh-kirjautuneen tunnuksen oletusta)
set -euo pipefail

SLUG="${1:-$(cat "$HOME/.config/pley-paivitys/repo" 2>/dev/null || true)}"
CFG_DIR="$HOME/.config/pley-paivitys"
TOKEN_FILE="$CFG_DIR/token"
mkdir -p "$CFG_DIR"

if ! command -v gh >/dev/null 2>&1; then
  echo "VIRHE: gh CLI puuttuu. Asenna:" >&2
  echo "  sudo apt-get install -y gh  (tai docs.github.com/github-cli)" >&2
  exit 1
fi
if ! gh auth status >/dev/null 2>&1; then
  echo "VIRHE: gh ei ole kirjautuneena. Aja ensin: gh auth login" >&2
  exit 1
fi

if [ -z "$SLUG" ]; then
  SLUG="$(gh api user --jq .login)/pley-paivitys"
fi
OWNER="${SLUG%%/*}"
REPO="${SLUG#*/}"
echo "Repo: $SLUG"

# 1) Luo repo jos puuttuu
if gh repo view "$SLUG" >/dev/null 2>&1; then
  echo "OK: repo on jo olemassa"
else
  echo "Luodaan yksityinen repo $SLUG..."
  gh repo create "$SLUG" --private || { echo "VIRHE: repon luonti epäonnistui" >&2; exit 1; }
fi

# 2) git init + origin (SSH deploy-avaimella)
if [ ! -d .git ]; then
  git init -b main >/dev/null
fi
KEY="$HOME/.ssh/pley-paivitys-deploy"
if [ ! -f "$KEY" ]; then
  echo "Luodaan deploy-avain $KEY..."
  ssh-keygen -t ed25519 -f "$KEY" -N "" -C "rpi4-pley-paivitys-sync" >/dev/null
  gh repo deploy-key add "$KEY.pub" --repo "$SLUG" \
    --title "rpi4-sync" --allow-write
fi
SSHCFG="$HOME/.ssh/config"
touch "$SSHCFG"
if ! grep -q "github-pley-paivitys" "$SSHCFG"; then
  cat >> "$SSHCFG" <<EOF

Host github-pley-paivitys
  HostName github.com
  IdentityFile $KEY
EOF
fi
git remote remove origin 2>/dev/null || true
git remote add origin "git@github-pley-paivitys:$SLUG.git"

echo "$SLUG" > "$CFG_DIR/repo"

# 3) Actions-secretit
if [ -f release.keystore ]; then
  base64 -w0 release.keystore | gh secret set KEYSTORE_BASE64 --repo "$SLUG"
  echo "OK: KEYSTORE_BASE64 asetettu"
else
  echo "HUOM: release.keystore ei löydy -> KEYSTORE_BASE64 jää asettamatta."
  echo "      Generoi avain: keytool -genkeypair -keystore release.keystore \\"
  echo "        -alias pleyupdate -keyalg RSA -keysize 2048 -validity 10000"
  echo "      ja aja tämä skripti uudelleen."
fi
if [ -s "$TOKEN_FILE" ]; then
  gh secret set UPDATER_TOKEN --repo "$SLUG" < "$TOKEN_FILE"
  echo "OK: UPDATER_TOKEN asetettu"
else
  echo "HUOM: $TOKEN_FILE puuttuu -> UPDATER_TOKEN jää asettamatta."
  echo "      Luo hienojakoinen PAT (Contents: read-only, vain tämä repo)"
  echo "      selaimessa ja tallenna se tiedostoon $TOKEN_FILE,"
  echo "      sitten aja tämä skripti uudelleen."
fi

# 4) Ensisijainen commit + push
git add -A
git commit -m "init: pley-paivitys v$(grep -o 'android:versionName="[^"]*"' AndroidManifest.xml | head -1 | cut -d'"' -f2)" >/dev/null 2>&1 || echo "Ei committavia muutoksia"
git push -u origin main

echo
echo "Valmis. Seuraavaksi:"
echo "  git tag v<versio> && git push origin v<versio>   # Actions julkaisee"
