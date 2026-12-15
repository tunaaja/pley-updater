#!/usr/bin/env bash
# init-repo.sh — creates the GitHub repo for the pley-updater project and
# wires up everything needed (one-time setup).
#
# Requirements:
#   - gh CLI installed and authenticated: `gh auth login` (restricted
#     SSH key or token setup, follow the prompts)
#   (The repo is public: the self-update needs no PAT token at all.)
#
# What it does:
#   1. Creates the public repo OWNER/pley-updater (if it doesn't exist)
#   2. git init + origin remote via SSH (own deploy key, write access,
#      used by git-sync-projects.sh and cron without a PAT)
#   3. Sets the KEYSTORE_BASE64 Actions secret (signing key)
#   4. Writes ~/.config/pley-paivitys/repo (the self-update reads it)
#   5. Makes the first commit and push
#
# Usage:  ./init-repo.sh [OWNER/pley-updater]
#         (without an argument it uses ~/.config/pley-paivitys/repo or
#          the logged-in gh user's default)
set -euo pipefail

SLUG="${1:-$(cat "$HOME/.config/pley-paivitys/repo" 2>/dev/null || true)}"
CFG_DIR="$HOME/.config/pley-paivitys"
mkdir -p "$CFG_DIR"

if ! command -v gh >/dev/null 2>&1; then
  echo "ERROR: gh CLI missing. Install:" >&2
  echo "  sudo apt-get install -y gh  (or docs.github.com/github-cli)" >&2
  exit 1
fi
if ! gh auth status >/dev/null 2>&1; then
  echo "ERROR: gh is not logged in. Run first: gh auth login" >&2
  exit 1
fi

if [ -z "$SLUG" ]; then
  SLUG="$(gh api user --jq .login)/pley-updater"
fi
OWNER="${SLUG%%/*}"
REPO="${SLUG#*/}"
echo "Repo: $SLUG"

# 1) Create the repo if missing
if gh repo view "$SLUG" >/dev/null 2>&1; then
  echo "OK: repo already exists"
else
  echo "Creating public repo $SLUG..."
  gh repo create "$SLUG" --public || { echo "ERROR: repo creation failed" >&2; exit 1; }
fi

# 2) git init + origin (SSH deploy key)
if [ ! -d .git ]; then
  git init -b main >/dev/null
fi
KEY="$HOME/.ssh/pley-paivitys-deploy"
if [ ! -f "$KEY" ]; then
  echo "Creating deploy key $KEY..."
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

# 3) Actions secret (signing key; the repo is public, no token needed)
if [ -f release.keystore ]; then
  base64 -w0 release.keystore | gh secret set KEYSTORE_BASE64 --repo "$SLUG"
  echo "OK: KEYSTORE_BASE64 set"
else
  echo "NOTE: release.keystore not found -> KEYSTORE_BASE64 not set."
  echo "      Generate a key: keytool -genkeypair -keystore release.keystore \\"
  echo "        -alias pleyupdate -keyalg RSA -keysize 2048 -validity 10000"
  echo "      then run this script again."
fi

# 4) First commit + push
git add -A
git commit -m "init: pley-updater v$(grep -o 'android:versionName="[^"]*"' AndroidManifest.xml | head -1 | cut -d'"' -f2)" >/dev/null 2>&1 || echo "Nothing to commit"
git push -u origin main

echo
echo "Done. Next:"
echo "  git tag v<version> && git push origin v<version>   # Actions publishes"
