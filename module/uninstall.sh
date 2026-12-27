#!/system/bin/sh
# Settings are backed up so that reinstalling brings them back.
[ -f /data/adb/textstyler/config.ini ] && cp /data/adb/textstyler/config.ini /data/adb/textstyler.config.bak
rm -rf /data/adb/textstyler
