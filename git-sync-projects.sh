#!/usr/bin/env bash
# git-sync-projects.sh — committaa ja pushaa projektikansiot GitHubiin.
# Ajetaan cronilta (esim. */15 * * * * /home/pi/bin/git-sync-projects.sh)
# tai käsin. Autentikointi SSH-deploy-avaimilla ilman PAT-tokenia:
#   ssh-keygen -t ed25519 -f ~/.ssh/pley-paivitys-deploy -N ""
#   Julkinen avain -> GitHub-repoon: Settings > Deploy keys > Add (WRITE-oikeus)
#   ~/.ssh/config:
#     Host github-pley-paivitys
#       HostName github.com
#       IdentityFile ~/.ssh/pley-paivitys-deploy
# Remote veroin: git@github-pley-paivitys:TUNNUS/REPO.git
set -euo pipefail

# Yksi projekti per rivi: "paikallinen/polku git@github-pley-paivitys:TUNNUS/REPO.git"
PROJECTS_FILE="${PROJECTS_FILE:-$HOME/.config/pley-paivitys/projects.list}"

[ -f "$PROJECTS_FILE" ] || { echo "Ei löydy: $PROJECTS_FILE" >&2; exit 1; }

while IFS=$'\t' read -r dir remote; do
  [ -z "${dir:-}" ] && continue
  case "$dir" in \#*) continue ;; esac
  [ -d "$dir/.git" ] || {
    echo "SKIP (ei git-repo): $dir" >&2; continue
  }
  echo "== $dir"
  git -C "$dir" add -A
  if [ -n "$(git -C "$dir" status --porcelain)" ]; then
    git -C "$dir" commit -m "sync: muutokset $(date +%F\ %H:%M)" || true
  else
    echo "   ei muutoksia"; continue
  fi
  # remote pitää olla jo asetettuna; jos on, pushaa
  if git -C "$dir" remote get-url origin >/dev/null 2>&1; then
    git -C "$dir" push origin --all
  fi
done < "$PROJECTS_FILE"
