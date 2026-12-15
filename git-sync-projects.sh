#!/usr/bin/env bash
# git-sync-projects.sh — commits and pushes project folders to GitHub.
# Run from cron (e.g. */15 * * * * /home/pi/bin/git-sync-projects.sh)
# or by hand. Authentication via SSH deploy keys, no PAT token:
#   ssh-keygen -t ed25519 -f ~/.ssh/pley-paivitys-deploy -N ""
#   Public key -> GitHub repo: Settings > Deploy keys > Add (WRITE access)
#   ~/.ssh/config:
#     Host github-pley-paivitys
#       HostName github.com
#       IdentityFile ~/.ssh/pley-paivitys-deploy
# Remote format: git@github-pley-paivitys:USER/REPO.git
set -euo pipefail

# One project per line: "local/path<TAB>git@github-pley-paivitys:USER/REPO.git"
PROJECTS_FILE="${PROJECTS_FILE:-$HOME/.config/pley-paivitys/projects.list}"

[ -f "$PROJECTS_FILE" ] || { echo "Not found: $PROJECTS_FILE" >&2; exit 1; }

while IFS=$'\t' read -r dir remote; do
  [ -z "${dir:-}" ] && continue
  case "$dir" in \#*) continue ;; esac
  [ -d "$dir/.git" ] || {
    echo "SKIP (not a git repo): $dir" >&2; continue
  }
  echo "== $dir"
  git -C "$dir" add -A
  if [ -n "$(git -C "$dir" status --porcelain)" ]; then
    git -C "$dir" commit -m "sync: changes $(date +%F\ %H:%M)" || true
  else
    echo "   no changes"; continue
  fi
  # the remote must already be configured; if so, push
  if git -C "$dir" remote get-url origin >/dev/null 2>&1; then
    git -C "$dir" push origin --all
  fi
done < "$PROJECTS_FILE"
