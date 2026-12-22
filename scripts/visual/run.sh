#!/usr/bin/env bash
# Launches a real graphical Minecraft 1.21.11 client under Xvfb, joins PokeDuel
# through the PokeVelo proxy (/duels), accepts the generated resource pack and
# captures screenshots of Pokémon, NPCs and Poké Balls.
set -uo pipefail

OUT="${VISUAL_OUT:-/tmp/cobblemon-visual}"
MC_ROOT="${MC_ROOT:-$OUT/mc}"
SHOTS="$OUT/shots"
MC_ADDRESS="${MC_ADDRESS:-51.159.221.195:30014}"
MC_USER="${MC_USER:-VisualCheck}"
MC_GAME_LOG="$OUT/minecraft.log"
LAUNCHER_LOG="$OUT/launcher.log"

mkdir -p "$SHOTS" "$MC_ROOT"
rm -f "$SHOTS"/*.png "$MC_GAME_LOG" "$LAUNCHER_LOG" 2>/dev/null || true

export LIBGL_ALWAYS_SOFTWARE=1
export GALLIUM_DRIVER=llvmpipe
export MESA_LOADER_DRIVER_OVERRIDE=llvmpipe
export LP_NUM_THREADS=4
export ALSOFT_DRIVERS=null

echo "VISUAL_DISPLAY ${DISPLAY:-unset}"

openbox >"$OUT/openbox.log" 2>&1 &
OB_PID=$!

cat > "$MC_ROOT/options.txt" <<'EOF'
renderDistance:2
simulationDistance:5
graphicsMode:0
particles:2
maxFps:30
enableVsync:false
pauseOnLostFocus:false
mipmapLevels:0
entityDistanceScaling:0.5
guiScale:2
narrator:0
showSubtitles:false
renderClouds:false
tutorialStep:none
EOF

MC_GAME_LOG="$MC_GAME_LOG" MC_ROOT="$MC_ROOT" MC_ADDRESS="$MC_ADDRESS" MC_USER="$MC_USER" \
  node scripts/visual/launch.mjs >"$LAUNCHER_LOG" 2>&1 &
NODE_PID=$!

RC=0
WID=""
for _ in $(seq 1 420); do
  WID="$(xdotool search --onlyvisible --name 'Minecraft' 2>/dev/null | head -n1 || true)"
  if [ -n "$WID" ]; then break; fi
  if ! kill -0 "$NODE_PID" 2>/dev/null; then break; fi
  sleep 1
done

if [ -z "$WID" ]; then
  echo "VISUAL_ERROR Minecraft window did not appear within 420s"
  tail -40 "$LAUNCHER_LOG" || true
  if [ -f "$MC_GAME_LOG" ]; then tail -80 "$MC_GAME_LOG" || true; fi
  kill "$NODE_PID" 2>/dev/null || true
  kill "$OB_PID" 2>/dev/null || true
  exit 1
fi

echo "VISUAL_WINDOW $WID"
xdotool getwindowgeometry --shell "$WID" > "$OUT/window-geometry.txt" 2>&1 || true
xdotool windowactivate --sync "$WID" 2>/dev/null || true
xdotool windowfocus --sync "$WID" 2>/dev/null || true

shot() {
  local name="$1" wait_s="${2:-0}"
  if [ "$wait_s" != "0" ]; then sleep "$wait_s"; fi
  scrot -o "$SHOTS/$name.png" >/dev/null 2>&1 \
    || import -display "${DISPLAY:-:99}" -window root "$SHOTS/$name.png" >/dev/null 2>&1 \
    || true
  if [ -s "$SHOTS/$name.png" ]; then
    echo "VISUAL_SHOT $name $(stat -c%s "$SHOTS/$name.png") $(date -u +%H:%M:%S)"
  else
    echo "VISUAL_SHOT_MISSING $name"
    RC=1
  fi
}

activate() {
  xdotool windowactivate --sync "$WID" 2>/dev/null || true
  xdotool windowfocus --sync "$WID" 2>/dev/null || true
}

key() {
  activate
  sleep 0.3
  xdotool key --clearmodifiers "$@"
  sleep 0.2
}

chat() {
  activate
  sleep 0.2
  xdotool key --clearmodifiers t
  sleep 0.6
  xdotool type --delay 25 -- "$1"
  sleep 0.5
  xdotool key --clearmodifiers Return
  echo "VISUAL_CHAT $1 $(date -u +%H:%M:%S)"
  sleep 1.2
}

click_rel() {
  activate
  xdotool mousemove --window "$WID" "$1" "$2" click 1
  sleep 0.5
}

# 1. Join PokeVelo, which sends the player to the PokeHub lobby.
shot 01-window 8
shot 02-lobby-loading 25
shot 03-lobby 20

# 2. Use the proxy /duels command to move from the lobby to the PokeDuel backend.
chat "/duels"
shot 04-duels-joining 8
shot 05-pack-prompt 4

# 3. Accept PokeDuel's server resource pack prompt. The prompt may appear a few
# seconds after the server switch, so press Enter and click the primary (left)
# confirmation button repeatedly; once accepted these extra presses are harmless.
for _attempt in 1 2 3 4 5 6 7 8; do
  key Return
  click_rel 320 302
  sleep 7
done
shot 06-after-pack-attempts
shot 07-pack-download 30
shot 08-pack-reload 35
shot 09-world 40
shot 10-world-again 20

# 4. Gameplay stages: these only work once the client reached the world.
chat "/time set day"
chat "/weather clear"

for species in pikachu garchomp bulbasaur slowpoke slaking sealeo; do
  chat "/pokemon give ${MC_USER} ${species} 50"
done
sleep 2
shot 11-party-given

key e
sleep 2
shot 12-inventory
key Escape
sleep 1
chat "/pokemon"
sleep 3
shot 13-party-gui
key Escape
sleep 1

for ball in poke_ball great_ball ultra_ball master_ball; do
  chat "/cobblemon ball ${ball} 10"
done
sleep 2
shot 14-balls-given
key 1
sleep 2
shot 15-held-ball-firstperson
key F5
sleep 2
shot 16-held-ball-thirdperson-back
key F5
sleep 2
shot 17-held-ball-thirdperson-front
key F5
sleep 1
key e
sleep 2
shot 18-inventory-with-balls
key Escape
sleep 1
chat "/pokemon creative"
sleep 3
shot 19-creative-pokeball-menu
key Escape
sleep 1

# 5. Followers: look slightly down, then capture first and third person views.
chat "/tp ${MC_USER} ~ ~ ~ ~ 18"
sleep 1
for entry in "1 pikachu" "2 garchomp" "3 bulbasaur" "4 slowpoke" "5 slaking" "6 sealeo"; do
  slot="${entry%% *}"
  species="${entry##* }"
  chat "/cobblemon send ${slot}"
  sleep 4
  shot "20-follower-${species}-firstperson"
  key F5
  sleep 2
  shot "21-follower-${species}-thirdperson"
  key F5
  sleep 1
  key F5
  sleep 1
  chat "/cobblemon recall"
  sleep 2
done

# 6. Original NPC trainer model, then clean the persisted placement up again.
chat "/cobblemon npc spawn standard"
sleep 5
shot 30-npc-trainer-firstperson
key F5
sleep 2
shot 31-npc-trainer-thirdperson
key F5
sleep 1
key F5
sleep 1
chat "/cobblemon npc remove standard"
chat "/tp ${MC_USER} ~ ~ ~ ~ 0"

shot 32-final
sleep 1

xdotool getwindowgeometry --shell "$WID" > "$OUT/window-geometry-end.txt" 2>&1 || true
tail -40 "$MC_GAME_LOG" > "$OUT/minecraft-tail.log" 2>/dev/null || true

kill "$NODE_PID" 2>/dev/null || true
pkill -f 'net.minecraft.client.main.Main' 2>/dev/null || true
kill "$OB_PID" 2>/dev/null || true

for required in 01-window.png 03-lobby.png 10-world-again.png 12-inventory.png 15-held-ball-firstperson.png 19-creative-pokeball-menu.png; do
  if [ ! -s "$SHOTS/$required" ]; then
    echo "VISUAL_ERROR missing required screenshot $required"
    RC=1
  fi
done
if grep -qE 'MC_LAUNCH_FAILED|MC_PROCESS_CLOSE [^0]' "$LAUNCHER_LOG" 2>/dev/null; then
  echo "VISUAL_WARNING launcher reported a failure or non-zero Minecraft exit"
fi
echo "VISUAL_RESULT $([ "$RC" -eq 0 ] && echo PASSED || echo FAILED)"
exit "$RC"
