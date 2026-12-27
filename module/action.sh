#!/system/bin/sh
# The module's Action button: check the settings, then restart the keyboard to load them.
MODDIR=${0%/*}
CONFIG=/data/adb/textstyler/config.ini
[ -f "$CONFIG" ] || CONFIG=$MODDIR/config.default.ini

echo "Checking $CONFIG"
CLASSPATH="$MODDIR/classes.dex" app_process /system/bin dev.textstyler.Cli check "$CONFIG" \
  || { echo "The check failed; keyboard not restarted."; exit 1; }

names=$(sed -n 's/^[[:space:]]*keyboards[[:space:]]*=//p' "$CONFIG" | tail -n 1 | tr ',\r' '  ')
for name in ${names:-com.google.android.inputmethod.latin}; do
  pid=$(pidof "$name") && kill $pid && echo "Restarted $name"
done
echo "Done. Tap a text field to bring the keyboard back."
