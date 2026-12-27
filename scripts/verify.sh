#!/usr/bin/env bash
# Checks the structure of every built ZIP. It cannot check behaviour on a phone.
set -euo pipefail
cd "$(dirname "$0")/.."
for zip in dist/*.zip; do
  tmp=$(mktemp -d)
  unzip -q "$zip" -d "$tmp"
  for f in module.prop classes.dex zygisk/arm64-v8a.so customize.sh action.sh uninstall.sh config.default.ini; do
    [ -s "$tmp/$f" ] || { echo "$zip: missing $f"; exit 1; }
  done
  [ "$(head -c 3 "$tmp/classes.dex")" = dex ] || { echo "$zip: bad dex"; exit 1; }
  readelf -h "$tmp/zygisk/arm64-v8a.so" | grep -q AArch64 || { echo "$zip: library is not arm64"; exit 1; }
  symbols=$(readelf --dyn-syms -W "$tmp/zygisk/arm64-v8a.so")
  for symbol in zygisk_module_entry zygisk_companion_entry; do
    grep -q " $symbol$" <<< "$symbols" || { echo "$zip: $symbol is not exported"; exit 1; }
  done
  for f in "$tmp"/*.sh; do sh -n "$f"; done
  echo "$zip: structure OK"
done
