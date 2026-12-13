#!/usr/bin/env bash
# Start een bouwer voor de Manager op de Think (zie .claude/skills/manager/SKILL.md).
#
#   tools/bouwer.sh <naam> <feature|fix>/<naam> <Q-n> "<titel>" <opdrachtbestand>
#
# Maakt de worktree /srv/dev/wt/<naam> vanaf main (met node_modules van /srv/dev/tick, wrangler.jsonc en .dev.vars),
# en start daarin een Claude-sessie in tmux (sessie bouw-<naam>) met Remote Control, zodat hij ook in de Claude-app
# staat onder "<Q-n>: <titel>". De sessie krijgt als eerste opdracht: het opdrachtbestand lezen en uitvoeren.
# Zelfde Claude-account als wie dit draait (CLAUDE_CONFIG_DIR). Drukt de sessienaam af; die gebruikt SendMessage.
set -euo pipefail
naam=${1:?naam}; tak=${2:?tak}; q=${3:?Q-n}; titel=${4:?titel}; opdracht=${5:?opdrachtbestand}
titel=${titel//[\'\"]/}   # geen aanhalingstekens: die breken de tmux-opdracht
[[ "$naam" =~ ^[a-z0-9][a-z0-9-]*$ ]] || { echo "STOPPED: naam alleen a-z, 0-9 en -"; exit 1; }
[[ -f "$opdracht" ]] || { echo "STOPPED: opdrachtbestand $opdracht bestaat niet"; exit 1; }
MAIN=/srv/dev/tick
WT=${TICK_WT_ROOT:-/srv/dev/wt}/$naam
sessie="bouw-$naam"
tmux has-session -t "=$sessie" 2>/dev/null && { echo "STOPPED: tmux-sessie $sessie draait al"; exit 1; }

if [[ ! -d "$WT" ]]; then
  mkdir -p "$(dirname "$WT")"
  git -C "$MAIN" worktree add -q -b "$tak" "$WT" main
fi
[[ -e "$WT/node_modules" ]] || ln -s "$MAIN/node_modules" "$WT/node_modules"
for f in wrangler.jsonc .dev.vars; do if [[ -f "$MAIN/$f" && ! -f "$WT/$f" ]]; then cp "$MAIN/$f" "$WT/$f"; fi; done
# Zelfde rechten en auto mode als de hoofdmap, maar zonder hooks: een bouwer zet nooit iets live.
mkdir -p "$WT/.claude"
node -e 'const fs=require("fs");const s=JSON.parse(fs.readFileSync(process.argv[1],"utf8"));delete s.hooks;fs.writeFileSync(process.argv[2],JSON.stringify(s,null,2)+"\n")' \
  "$MAIN/.claude/settings.local.json" "$WT/.claude/settings.local.json"
if [[ -f "$MAIN/CLAUDE.local.md" ]]; then cp "$MAIN/CLAUDE.local.md" "$WT/CLAUDE.local.md"; fi

cfg=${CLAUDE_CONFIG_DIR:-$HOME/.claude}
prompt="Lees $opdracht en voer die opdracht uit."
tmux new-session -d -s "$sessie" -c "$WT" \
  "bash -lc \"CLAUDE_CONFIG_DIR='$cfg' claude --remote-control '$q: $titel' '$prompt'; exec bash\""

# Eerste keer in een nieuwe map vraagt Claude of je de map vertrouwt (standaard "No, exit"): eerst naar "Yes".
for _ in $(seq 1 20); do
  sleep 1
  scherm=$(tmux capture-pane -p -t "$sessie:" 2>/dev/null || true)
  grep -qi "remote-control is active" <<<"$scherm" && break
  if grep -q "Yes, I trust this folder" <<<"$scherm"; then
    grep -q "❯ *Yes, I trust" <<<"$scherm" || { tmux send-keys -t "$sessie:" Down; sleep 1; }
    tmux capture-pane -p -t "$sessie:" | grep -q "❯ *Yes, I trust" && tmux send-keys -t "$sessie:" Enter
  fi
done
echo "BOUWER $q: $titel (tmux $sessie, worktree $WT)"
