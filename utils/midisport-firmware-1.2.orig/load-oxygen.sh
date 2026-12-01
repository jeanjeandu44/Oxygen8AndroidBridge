#!/data/data/com.termux/files/usr/bin/bash
set -eu

: "${TERMUX_USB_FD:?USB descriptor was not passed by Termux}"

DIR="$(cd -- "$(dirname -- "$0")" && pwd)"

exec "$HOME/utils/fxload/build/src/fxload" load_ram \
  -I "$DIR/MidiSportKS.ihx" \
  -t FX \
  --stage1-loader "$DIR/MidiSportLoader.ihx"
