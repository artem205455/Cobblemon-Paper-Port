#!/usr/bin/env bash
# Launches a real graphical Minecraft 1.21.11 client under Xvfb, joins PokeDuel
# through the PokeVelo proxy (/duels), accepts the generated resource pack and
# captures screenshots of followers on a clean sky platform.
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

# 3. Accept PokeDuel's server resource pack prompt. Stop pressing as soon as the
# client log reports the server pack reload, so nothing is clicked in-game.
pack_loaded=0
for _attempt in 1 2 3 4 5 6 7 8 9 10 11 12; do
  if grep -q 'Reloading ResourceManager:.*server/' "$MC_GAME_LOG" 2>/dev/null; then
    pack_loaded=1
    break
  fi
  key Return
  click_rel 320 302
  sleep 6
done
if [ "$pack_loaded" = "1" ]; then
  echo "VISUAL_PACK_RELOAD_DETECTED $(date -u +%H:%M:%S)"
else
  echo "VISUAL_PACK_RELOAD_NOT_DETECTED $(date -u +%H:%M:%S)"
fi
shot 06-after-pack-attempts

# Wait until the server pack's item atlas has finished loading (the startup
# atlas is the first "items.png-atlas" line, the server pack reload the second).
for _wait in $(seq 1 30); do
  atlas_count="$(grep -c 'minecraft:textures/atlas/items.png-atlas' "$MC_GAME_LOG" 2>/dev/null || true)"
  if [ "${atlas_count:-0}" -ge 2 ]; then break; fi
  sleep 2
done
echo "VISUAL_ITEMS_ATLAS_COUNT ${atlas_count:-0} $(date -u +%H:%M:%S)"
shot 07-pack-loaded 4
shot 08-world 4

# 4. Build a clean sky platform and move the player onto it.
chat "/time set day"
chat "/weather clear"
chat "/fill 8 115 8 28 115 28 minecraft:light_gray_concrete"
sleep 1
chat "/tp ${MC_USER} 18.5 116 18.5 0 24"
sleep 7
shot 40-platform

# 5. Send each party Pokémon and capture it in first person and in third person
# from the front (the follower faces the player and stands between camera and player).
for slot in 1 2 3 4 5 6; do
  chat "/cobblemon send ${slot}"
  sleep 4
  shot "50-follower-slot${slot}-firstperson"
  key F5
  sleep 1
  key F5
  sleep 2
  shot "51-follower-slot${slot}-thirdperson-front"
  key F5
  sleep 1
  chat "/cobblemon recall"
  sleep 2
done

# 6. Return to spawn and remove the temporary platform.
chat "/tp ${MC_USER} 0.5 72 4.5 0 0"
sleep 1
chat "/fill 8 115 8 28 115 28 minecraft:air"
sleep 1
shot 60-final

xdotool getwindowgeometry --shell "$WID" > "$OUT/window-geometry-end.txt" 2>&1 || true
tail -40 "$MC_GAME_LOG" > "$OUT/minecraft-tail.log" 2>/dev/null || true

kill "$NODE_PID" 2>/dev/null || true
pkill -f 'net.minecraft.client.main.Main' 2>/dev/null || true
kill "$OB_PID" 2>/dev/null || true

for required in 01-window.png 03-lobby.png 40-platform.png 50-follower-slot1-firstperson.png 51-follower-slot1-thirdperson-front.png 50-follower-slot6-firstperson.png 60-final.png; do
  if [ ! -s "$SHOTS/$required" ]; then
    echo "VISUAL_ERROR missing required screenshot $required"
    RC=1
  fi
done
if [ "$pack_loaded" != "1" ]; then
  echo "VISUAL_WARNING server resource pack reload was not detected in the client log"
fi
if grep -qE 'MC_LAUNCH_FAILED|MC_PROCESS_CLOSE [^0]' "$LAUNCHER_LOG" 2>/dev/null; then
  echo "VISUAL_WARNING launcher reported a failure or non-zero Minecraft exit"
fi
echo "VISUAL_RESULT $([ "$RC" -eq 0 ] && echo PASSED || echo FAILED)"
exit "$RC"
