#!/system/bin/sh
# Boost a NATIVE Android game on this device. Run from a PC:  adb shell sh boost-android-game.sh
# or from Shizuku. A normal app UID is refused (MANAGE_GAME_ACTIVITY is a signature permission).
#
# Device this was written for: Mali-G610 MC4, MediaTek Dimensity 7300, 1220x2712, 120Hz panel.
# Change GAME and the numbers if you are on something else.

GAME="com.example.yourgam e"   # <-- put your game's package name here
GAME="com.tencent.ig"          # PUBG Mobile example; replace it

echo "=== before ==="
cmd game list-modes "$GAME" 2>/dev/null

# 1. Performance mode: tells the platform to favour latency over battery.
cmd game mode performance "$GAME"

# 2. Frame-rate override. 120 matches this panel; 60 is the heat-friendly choice.
#    Only these values are accepted per refresh class, else the shell errors.
cmd game set --fps 120 --mode 2 "$GAME"

# 3. The only lever that reduces actual GPU work: render the backbuffer smaller and let the
#    GPU scale it up. Google documents up to 30% less GPU load. 0.85 is a mild start; 0.70 is
#    the floor Google recommends, below which toasts and popups may render wrong.
cmd game set --downscale 0.85 "$GAME"

# 4. Pin clocks so the chip does not dip into power saving mid-fight.
cmd power set-fixed-performance-mode-enabled true

# 5. Panel refresh. Set both so the system cannot pick something lower.
settings put system min_refresh_rate 120.0
settings put system peak_refresh_rate 120.0

echo "=== after ==="
cmd game list-modes "$GAME"
echo
echo "Restart the game for the downscale to apply."
