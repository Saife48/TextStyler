# Sourced by the KernelSU installer.
[ "$ARCH" = "arm64" ] || abort "! TextStyler supports arm64 only"
[ "$API" -ge 31 ] || abort "! Android 12 or newer is required"

zygisk=
for id in zygisksu rezygisk; do
  [ -d "/data/adb/modules/$id" ] && [ ! -f "/data/adb/modules/$id/disable" ] && zygisk=$id
done
[ -n "$zygisk" ] || ui_print "! No Zygisk module found. Install ZygiskNext or ReZygisk, or nothing will happen."

data=/data/adb/textstyler
mkdir -p "$data"
if [ -f "$data/config.ini" ]; then
  ui_print "- Keeping your settings in $data/config.ini"
elif [ -f /data/adb/textstyler.config.bak ]; then
  cp /data/adb/textstyler.config.bak "$data/config.ini"
  ui_print "- Restored your previous settings"
else
  cp "$MODPATH/config.default.ini" "$data/config.ini"
fi

set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/action.sh" 0 0 0755
ui_print "- Settings: $data/config.ini (edit with MT Manager)"
ui_print "- Reboot, then type ||hello||;; in any app"
