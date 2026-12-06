#!/system/bin/sh
# Undo everything docs/boost-android-game.sh changed. Run:  adb shell sh restore-phone.sh
# Safe to run more than once. Run it even if you are not sure what was applied.

echo "=== WHAT IS SET RIGHT NOW ==="
echo "min_refresh_rate:  $(settings get system min_refresh_rate)"
echo "peak_refresh_rate: $(settings get system peak_refresh_rate)"
echo "fixed perf mode:   $(cmd power get-fixed-performance-mode-enabled 2>/dev/null)"
echo

echo "=== 1. Un-pin the power mode (system-wide) ==="
cmd power set-fixed-performance-mode-enabled false
echo "fixed perf mode now: $(cmd power get-fixed-performance-mode-enabled 2>/dev/null)"
echo

echo "=== 2. Remove the forced refresh-rate overrides (system-wide) ==="
# 'delete' removes the override entirely, so the device falls back to its own default.
# Do NOT set a number here: 60 would be a different override, not a restore.
settings delete system min_refresh_rate
settings delete system peak_refresh_rate
settings delete global min_refresh_rate
settings delete global peak_refresh_rate
echo "min_refresh_rate:  $(settings get system min_refresh_rate)"
echo "peak_refresh_rate: $(settings get system peak_refresh_rate)"
echo

echo "=== 3. Reset Game Mode and downscale for the app we tuned ==="
# Replace with the package you passed to boost-android-game.sh. Harmless if wrong.
GAME="${1:-com.tencent.ig}"
cmd game set --fps 0 --downscale 1.0 "$GAME" 2>/dev/null
cmd game mode standard "$GAME" 2>/dev/null
cmd game list-modes "$GAME" 2>/dev/null
echo

echo "=== 4. Clear any Game Mode intervention override for it ==="
device_config delete game_overlay "$GAME" 2>/dev/null
echo

echo "=== DONE ==="
echo "REBOOT THE PHONE NOW. Refresh-rate and power-mode changes are read at boot by"
echo "SurfaceFlinger and the display HAL; until then the glitching can persist."
echo
echo "If pixels still glitch after a reboot, run this and send the output:"
echo "  settings list system | grep -i refresh"
echo "  cmd power get-fixed-performance-mode-enabled"
