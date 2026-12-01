#!/data/data/com.termux/files/usr/bin/bash
set -eu

: "${TERMUX_USB_FD:?USB descriptor missing}"

DIR="$HOME/oxygen8/midisport-firmware-1.2.orig"

exec "$HOME/utils/fxload/build/src/fxload" load_ram \
  -I "$DIR/MidiSportKS.ihx" \
  -t FX \
  --stage1-loader "$DIR/MidiSportLoader.ihx"
