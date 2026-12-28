#!/usr/bin/env bash
#
# generate-fixtures.sh -- synthetic fixtures for the :data-iso test suite.
#
# The fixtures are *generated*, never committed: data-iso/src/test/resources/
# generated/ is gitignored. A real camera JPEG or MP4 published in a public
# repository publishes the photo it was taken of, so this script is the
# artefact and the files are disposable build output.
#
# Every fixture is verified right after it is written. A generator that
# silently emits a fixture missing its GPS is worse than no fixture at all,
# because every later test inherits the lie.
#
# Requirements: ffmpeg + ffprobe on PATH, heif-enc/heif-info/heif-dec from
# libheif on PATH, and exiftool (on PATH, or at /usr/bin/vendor_perl/exiftool
# on Arch, where the perl vendor split keeps it out of the default PATH).
#
# Usage: tools/generate-fixtures.sh

set -euo pipefail

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
REPO_ROOT=$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)
OUT_DIR="$REPO_ROOT/data-iso/src/test/resources/generated"

# ── Fixture constants ────────────────────────────────────────────────────────
# The outer image and the embedded thumbnail get deliberately different
# coordinates: after a sanitizer strips IFD0, whatever GPS is left can only
# have come from IFD1, which is exactly the V1 question.
LAT_IFD0=19.0760
LON_IFD0=99.4172
LAT_IFD1=48.8566
LON_IFD1=2.3522
STAMP="2024:01:02 03:04:05"

# SEI user_data_unregistered payload. NMEA-shaped so it is obviously
# location-shaped; commas are escaped for the ffmpeg option parser at use.
SEI_UUID=4d45544147484f535446495854555245  # hex of "METAGHOSTFIXTURE"
SEI_MARKER='GPGGA,190760.00,N,09941.722,W,1,08,0.9,1200.0,M'
XYZ_VALUE='+19.0760-099.4172/'

# ── Tool resolution ──────────────────────────────────────────────────────────
die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

resolve_exiftool() {
  if command -v exiftool >/dev/null 2>&1; then
    command -v exiftool
    return 0
  fi
  # Arch's perl vendor split ships exiftool here. The task forbids creating
  # the symlink ourselves, so fall back instead of mutating the system.
  local candidate
  for candidate in /usr/bin/vendor_perl/exiftool /usr/bin/exiftool /usr/local/bin/exiftool; do
    if [ -x "$candidate" ]; then
      printf '%s\n' "$candidate"
      return 0
    fi
  done
  return 1
}

EXIFTOOL=$(resolve_exiftool) || die "exiftool not found (PATH or /usr/bin/vendor_perl/exiftool)"
command -v ffmpeg >/dev/null 2>&1 || die "ffmpeg not found on PATH"
command -v ffprobe >/dev/null 2>&1 || die "ffprobe not found on PATH"
command -v heif-enc >/dev/null 2>&1 || die "heif-enc not found on PATH (install libheif)"
command -v heif-info >/dev/null 2>&1 || die "heif-info not found on PATH (install libheif)"
command -v heif-dec >/dev/null 2>&1 || die "heif-dec not found on PATH (install libheif)"

# ── Output directory (re-runnable: wipe, never accumulate) ───────────────────
# Only ever remove the directory this script owns, never a computed path.
case "$OUT_DIR" in
  */data-iso/src/test/resources/generated) ;;
  *) die "refusing to clean unexpected output path: $OUT_DIR" ;;
esac
rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR"

# ── Assertion machinery ──────────────────────────────────────────────────────
# A failed assertion prints expected vs found immediately but does not abort,
# so the summary table still lists every fixture and its verdict.

ROW_CHECKS=0
ROW_FAILS=0
TOTAL_FAILS=0
TABLE=""

# row_reset -- start collecting results for a new fixture.
row_reset() {
  ROW_CHECKS=0
  ROW_FAILS=0
}

# check_eq <description> <expected> <actual>
check_eq() {
  ROW_CHECKS=$((ROW_CHECKS + 1))
  [ "$2" = "$3" ] && return 0
  ROW_FAILS=$((ROW_FAILS + 1))
  printf '  [FAIL] %s\n         expected: %s\n         actual:   %s\n' \
    "$1" "$2" "$3" >&2
  return 0
}

# check_nonempty <description> <actual>
check_nonempty() {
  ROW_CHECKS=$((ROW_CHECKS + 1))
  [ -n "$2" ] && return 0
  ROW_FAILS=$((ROW_FAILS + 1))
  printf '  [FAIL] %s\n         expected: a non-empty value\n         actual:   (empty)\n' \
    "$1" >&2
  return 0
}

# check_yes <description> <0|1> -- for shell boolean expressions.
check_yes() {
  ROW_CHECKS=$((ROW_CHECKS + 1))
  [ "$2" = "yes" ] && return 0
  ROW_FAILS=$((ROW_FAILS + 1))
  printf '  [FAIL] %s\n         expected: yes\n         actual:   %s\n' \
    "$1" "$2" >&2
  return 0
}

# row_commit <file> <what-it-contains> -- append one line to the summary table.
row_commit() {
  local file=$1 contains=$2 size verdict
  size=$(wc -c <"$file" | tr -d ' ')
  if [ "$ROW_FAILS" -eq 0 ]; then
    verdict="PASS ($ROW_CHECKS checks)"
  else
    verdict="FAIL ($ROW_FAILS of $ROW_CHECKS checks failed)"
    TOTAL_FAILS=$((TOTAL_FAILS + ROW_FAILS))
  fi
  printf '  %-28s %8s bytes  %s\n' "$(basename "$file")" "$size" "$verdict" >&2
  TABLE="${TABLE}$(printf '%-28s %8s  %-36s  %s' \
    "$(basename "$file")" "$size" "$contains" "$verdict")
"
}

# ── Helpers ──────────────────────────────────────────────────────────────────

# box_field <file> <box-type> <parent-type> <index>
# Reads one number out of ffprobe's box trace: sz: <size> <content_offset> <parent_size>.
# Index 0 = size, 1 = offset of the box *content* (header_start + 8).
# The awk reads the whole stream instead of exiting at the first match: with
# `set -o pipefail`, an early exit would SIGPIPE ffprobe and make this function
# report failure for a box that is actually present.
box_field() {
  ffprobe -v trace -i "$1" 2>&1 | awk -v t="$2" -v p="$3" -v k="$4" '
    BEGIN { q = sprintf("%c", 39); found = 0 }
    !found && index($0, "type:" q t q) && index($0, "parent:" q p q) {
      for (i = 1; i <= NF; i++) if ($i == "sz:") { print $(i + 1 + k); found = 1; break }
    }'
}

# num_norm <value> -- canonical decimal form, so that the 19.0760 that goes in
# compares equal to the 19.076 that exiftool's rational maths gives back.
num_norm() { awk -v v="$1" 'BEGIN { printf "%g", v }'; }

# box_abs_top <file> <box-type> -- absolute header offset of a top-level box.
# For a root child ffprobe reports the absolute offset of the box's *content*.
box_abs_top() {
  local rel
  rel=$(box_field "$1" "$2" root 1)
  [ -n "$rel" ] || return 1
  printf '%s\n' $((rel - 8))
}

# box_abs_in <file> <box-type> <parent-type> <parent-header-abs>
# Absolute header offset of a nested box: ffprobe reports the offset relative
# to the parent's *header*. Verified byte for byte on the moov > udta > meta
# chain. Do not descend past this with ffprobe offsets: below that the parents
# are full boxes (version/flags) and ffprobe starts counting after the
# version/flags word, so the numbers no longer line up with real offsets.
box_abs_in() {
  local rel
  rel=$(box_field "$1" "$2" "$3" 1)
  [ -n "$rel" ] || return 1
  printf '%s\n' $(($4 + rel))
}

# be32_bytes <n> -- emit a 4-byte big-endian integer (box size fields are BE).
# bash printf cannot mix an \x escape with a %02x conversion in one format
# string, so each byte is formatted by a nested printf and spliced in.
be32_bytes() {
  printf "\\x$(printf %02x $(( $1 >> 24 & 255 )))\\x$(printf %02x $(( $1 >> 16 & 255 )))\\x$(printf %02x $(( $1 >> 8 & 255 )))\\x$(printf %02x $(( $1 & 255 )))"
}

# byte_offset_of <file> <fixed-string> -- first byte offset of a literal string.
# awk reads the whole stream rather than exiting early, for the same SIGPIPE
# reason as box_field.
byte_offset_of() {
  local hit
  hit=$(grep -F -a -b -o -e "$2" "$1" 2>/dev/null | awk -F: 'NR == 1 { print $1 }') || true
  printf '%s\n' "$hit"
}

# in_range <offset> <lo> <hi_exclusive> -- yes/no.
in_range() {
  if [ "$1" -ge "$2" ] && [ "$1" -lt "$3" ]; then printf 'yes\n'; else printf 'no\n'; fi
}

# ── Determinism knobs for ffmpeg ─────────────────────────────────────────────
# -fflags +bitexact / -flags:v +bitexact zero the mvhd/tkhd/mdhd creation and
# modification times, drop the muxer "©too" encoder tag, drop the MJPEG
# "Comment: Lavc..." tag and drop x264's own version/options SEI.
# -map_metadata -1 stops the lavfi source contributing anything.
FF_EXACT=(-fflags +bitexact -flags:v +bitexact -bitexact -map_metadata -1)
# Fixed encoder settings: without these the bitstream depends on whatever the
# x264 preset defaults happen to be on the build machine.
FF_X264=(-c:v libx264 -preset veryfast -crf 30 -pix_fmt yuv420p
  -x264-params "log-level=none")

printf 'Generating fixtures into %s\n' "$OUT_DIR"
printf 'exiftool %s, ffmpeg %s, heif-enc %s\n\n' \
  "$("$EXIFTOOL" -ver)" "$(ffmpeg -version | head -1 | cut -d' ' -f3)" \
  "$(heif-enc --version | head -1)"

# ── 1. gps-ifd0.jpg ──────────────────────────────────────────────────────────
# Baseline for V1: GPS + Make/Model/Software/DateTimeOriginal + Orientation 6
# in IFD0, and no embedded thumbnail at all.
gps_ifd0() {
  local out="$OUT_DIR/gps-ifd0.jpg"
  row_reset
  printf 'gps-ifd0.jpg\n' >&2

  ffmpeg -hide_banner -loglevel error -y \
    -f lavfi -i 'testsrc=size=320x240:rate=1:duration=1' \
    -frames:v 1 -q:v 3 "${FF_EXACT[@]}" "$out"

  # Orientation uses the '#' form so exiftool writes the value without the
  # "value shift" that other numeric tags get.
  "$EXIFTOOL" -overwrite_original -q \
    -Make='MetaExorcist' -Model='FixtureCam X1' \
    -Software='generate-fixtures.sh' \
    -DateTimeOriginal="$STAMP" -CreateDate="$STAMP" -ModifyDate="$STAMP" \
    -Orientation#=6 -Artist='MetaExorcist' -Copyright='MetaExorcist Fixtures' \
    -GPSLatitude="$LAT_IFD0" -GPSLatitudeRef=N \
    -GPSLongitude="$LON_IFD0" -GPSLongitudeRef=W \
    -GPSAltitude=2240 -GPSAltitudeRef=0 \
    -GPSTimeStamp='03:04:05' -GPSDateStamp='2024:01:02' \
    -GPSSatellites='08' -GPSMeasureMode=2 -GPSDOP=1.5 \
    -GPSSpeed=0 -GPSImgDirectionRef=T -GPSImgDirection=180 \
    -GPSMapDatum='WGS-84' "$out"

  # -n forces the raw numeric value; without it Orientation prints
  # "Rotate 90 CW" and GPSLatitude prints "19 deg 4' 33.60"", neither of
  # which compares equal to the value that was written. num_norm absorbs the
  # rational round-trip (19.0760 comes back as 19.076).
  check_eq 'IFD0 GPSLatitude present and non-zero' "$(num_norm "$LAT_IFD0")" \
    "$("$EXIFTOOL" -s3 -n -GPSLatitude "$out")"
  check_eq 'IFD0 GPSLongitude' "$(num_norm "-$LON_IFD0")" \
    "$("$EXIFTOOL" -s3 -n -GPSLongitude "$out")"
  check_eq 'IFD0 Orientation' '6' \
    "$("$EXIFTOOL" -s3 -n -Orientation "$out")"
  check_eq 'IFD0 Make' 'MetaExorcist' \
    "$("$EXIFTOOL" -s3 -Make "$out")"
  check_eq 'IFD0 Software' 'generate-fixtures.sh' \
    "$("$EXIFTOOL" -s3 -Software "$out")"
  check_eq 'IFD0 DateTimeOriginal' '2024:01:02 03:04:05' \
    "$("$EXIFTOOL" -s3 -DateTimeOriginal "$out")"
  check_eq 'file type' 'JPEG' \
    "$("$EXIFTOOL" -s3 -FileType "$out")"
  # The baseline must be clean of the leak it is the control for.
  check_eq 'no IFD1 thumbnail (baseline control)' '' \
    "$("$EXIFTOOL" -s3 -ThumbnailLength "$out")"

  row_commit "$out" 'IFD0 GPS, Orientation 6, no IFD1'
}

# ── 2. gps-ifd1-thumbnail.jpg ────────────────────────────────────────────────
# The disputed V1 fixture: the IFD1 thumbnail is itself a JPEG carrying its
# own EXIF block with its own GPS.
#
# exiftool's "-ThumbnailImage<=file" embeds the source JPEG verbatim, EXIF
# block included -- the nested metadata is preserved, which is precisely the
# leak under test. The thumbnail is embedded LAST, because a later tag write
# can make exiftool regenerate the thumbnail and drop the nested block.
gps_ifd1_thumbnail() {
  local out="$OUT_DIR/gps-ifd1-thumbnail.jpg"
  local inner="$OUT_DIR/.ifd1-inner.jpg"
  local extracted="$OUT_DIR/.ifd1-extracted.jpg"
  row_reset
  printf 'gps-ifd1-thumbnail.jpg\n' >&2

  # The nested JPEG. Small, and located somewhere other than the outer image
  # so that "IFD0 was cleaned" and "IFD1 still leaks" stay distinguishable.
  ffmpeg -hide_banner -loglevel error -y \
    -f lavfi -i 'testsrc=size=80x60:rate=1:duration=1' \
    -frames:v 1 -q:v 5 "${FF_EXACT[@]}" "$inner"
  "$EXIFTOOL" -overwrite_original -q \
    -Make='MetaExorcistInner' -Model='IFD1-Leak' \
    -Software='generate-fixtures.sh' \
    -DateTimeOriginal="$STAMP" -Orientation#=6 \
    -GPSLatitude="$LAT_IFD1" -GPSLatitudeRef=N \
    -GPSLongitude="$LON_IFD1" -GPSLongitudeRef=E \
    -GPSAltitude=35 -GPSAltitudeRef=0 \
    -GPSTimeStamp='03:04:05' -GPSDateStamp='2024:01:02' \
    -GPSMapDatum='WGS-84' "$inner"

  ffmpeg -hide_banner -loglevel error -y \
    -f lavfi -i 'testsrc=size=320x240:rate=1:duration=1' \
    -frames:v 1 -q:v 3 "${FF_EXACT[@]}" "$out"
  "$EXIFTOOL" -overwrite_original -q \
    -Make='MetaExorcist' -Model='FixtureCam X1' \
    -Software='generate-fixtures.sh' \
    -DateTimeOriginal="$STAMP" -CreateDate="$STAMP" -ModifyDate="$STAMP" \
    -Orientation#=6 -Artist='MetaExorcist' \
    -GPSLatitude="$LAT_IFD0" -GPSLatitudeRef=N \
    -GPSLongitude="$LON_IFD0" -GPSLongitudeRef=W \
    -GPSAltitude=2240 -GPSAltitudeRef=0 \
    -GPSTimeStamp='03:04:05' -GPSDateStamp='2024:01:02' \
    -GPSMapDatum='WGS-84' "$out"

  # Embed last: this is what makes IFD1 exist and carry the nested EXIF.
  "$EXIFTOOL" -overwrite_original -q "-ThumbnailImage<=$inner" "$out"

  # ── Verification ──
  check_nonempty 'IFD1 ThumbnailLength present' \
    "$("$EXIFTOOL" -s3 -ThumbnailLength "$out")"
  # -IFD1: selects IFD1 explicitly; -G1 is left off because -s3 would then
  # prefix the value with the group name.
  check_eq 'IFD1 Compression is JPEG (old-style)' 'JPEG (old-style)' \
    "$("$EXIFTOOL" -s3 -IFD1:Compression "$out")"

  # exiftool cannot see metadata *inside* a thumbnail, so the only honest
  # check is to extract the thumbnail and run exiftool on the extracted file.
  local extracted_ok=no
  if "$EXIFTOOL" -b -ThumbnailImage "$out" >"$extracted" 2>/dev/null; then
    extracted_ok=yes
  fi
  check_yes 'thumbnail extracted' "$extracted_ok"

  if [ "$extracted_ok" = yes ]; then
    # JPEG SOI marker: the extracted payload must be a standalone image.
    check_eq 'extracted thumbnail starts with JPEG SOI' 'ffd8' \
      "$(od -An -tx1 -N2 "$extracted" | tr -d ' \n')"
    check_eq 'extracted thumbnail file type' 'JPEG' \
      "$("$EXIFTOOL" -s3 -FileType "$extracted")"
    # The nested EXIF block is the extracted file's own IFD0 + GPS IFD.
    check_eq 'extracted thumbnail GPSLatitude (nested EXIF)' "$(num_norm "$LAT_IFD1")" \
      "$("$EXIFTOOL" -s3 -n -GPSLatitude "$extracted")"
    check_eq 'extracted thumbnail GPSLongitude (nested EXIF)' "$(num_norm "$LON_IFD1")" \
      "$("$EXIFTOOL" -s3 -n -GPSLongitude "$extracted")"
    check_eq 'extracted thumbnail Make (nested EXIF)' 'MetaExorcistInner' \
      "$("$EXIFTOOL" -s3 -Make "$extracted")"
    check_eq 'extracted thumbnail Orientation (nested EXIF)' '6' \
      "$("$EXIFTOOL" -s3 -n -Orientation "$extracted")"
    check_nonempty 'extracted thumbnail has its own EXIF IFD0' \
      "$("$EXIFTOOL" -s3 -ExifVersion "$extracted")"
  fi

  # Outer IFD0 keeps its own, different GPS -- that difference is the proof.
  check_eq 'outer IFD0 GPSLatitude (distinct from thumbnail)' "$(num_norm "$LAT_IFD0")" \
    "$("$EXIFTOOL" -s3 -n -GPSLatitude "$out")"
  check_eq 'outer IFD0 Orientation' '6' \
    "$("$EXIFTOOL" -s3 -n -Orientation "$out")"

  rm -f "$inner" "$extracted"
  row_commit "$out" 'IFD1 thumb JPEG with nested EXIF GPS'
}

# ── 3. sei-h264-gps.mp4 ──────────────────────────────────────────────────────
# V2: an H.264 SEI NAL (nal_unit_type 6) carrying GPS-like user_data_
# unregistered data, living inside mdat.
#
# ffmpeg's `sei` bitstream filter does not exist in 9.0.2. The working tool is
# the `h264_metadata` filter's `sei_user_data` option, which has two
# load-bearing constraints discovered empirically:
#   * the value must be a 32-hex-digit UUID, then '+', then the payload;
#   * ',' terminates a filter-argument token, so payload commas need '\,'.
# The SEI is only inserted at seek points (first packet, SPS-carrying, or key
# frame), so -g/-keyint_min/-sc_threshold are pinned to keep it deterministic.
sei_h264_gps() {
  local out="$OUT_DIR/sei-h264-gps.mp4"
  row_reset
  printf 'sei-h264-gps.mp4\n' >&2

  local escaped_payload=${SEI_MARKER//,/\\,}

  ffmpeg -hide_banner -loglevel error -y \
    -f lavfi -i 'testsrc=size=160x120:rate=5:duration=1' \
    "${FF_X264[@]}" -g 5 -keyint_min 5 -sc_threshold 0 \
    "${FF_EXACT[@]}" \
    -bsf:v "h264_metadata=sei_user_data=${SEI_UUID}+${escaped_payload}" \
    "$out"

  # ── Verification ──
  check_eq 'codec' 'h264' \
    "$(ffprobe -v error -select_streams v:0 -show_entries stream=codec_name \
      -of default=nw=1:nk=1 "$out")"
  check_eq 'dimensions' '160,120' \
    "$(ffprobe -v error -select_streams v:0 \
      -show_entries stream=width,height -of csv=p=0:nk=1 "$out")"

  # The SEI must live in mdat, not moov: a sanitizer that only walks moov
  # would miss it, which is the entire reason Phase 3 exists.
  local mdat_start mdat_size mdat_end payload_off
  mdat_start=$(box_abs_top "$out" mdat) || mdat_start=''
  mdat_size=$(box_field "$out" mdat root 0)
  payload_off=$(byte_offset_of "$out" "$SEI_MARKER")
  check_nonempty 'mdat box located' "$mdat_start"
  check_nonempty 'SEI payload located in file' "$payload_off"

  if [ -n "$mdat_start" ] && [ -n "$mdat_size" ] && [ -n "$payload_off" ]; then
    mdat_end=$((mdat_start + mdat_size))
    check_yes "SEI payload at offset $payload_off lies inside mdat [$mdat_start,$mdat_end)" \
      "$(in_range "$payload_off" "$mdat_start" "$mdat_end")"
  fi

  # And it must really be a SEI NAL: convert back to Annex B and look for a
  # 4-byte start code followed by nal_unit_type 6 and payload type 5
  # (user_data_unregistered). The Annex B dump has different offsets from the
  # container, hence this separate check.
  local sei_nal_count
  sei_nal_count=$(ffmpeg -hide_banner -loglevel error -i "$out" -c copy \
    -bsf:v h264_mp4toannexb -f h264 - 2>/dev/null \
    | od -An -tx1 -v | tr -d ' \n' \
    | grep -c '000000010605' || true)
  check_eq 'SEI NAL (type 6 / payload type 5) in Annex B stream' '1' \
    "$sei_nal_count"

  row_commit "$out" 'H.264 SEI NAL with GPS payload in mdat'
}

# ── 4. moov-metadata.mp4 ─────────────────────────────────────────────────────
# ffmpeg only ever writes the iTunes atom tree under moov/udta/meta. Real phone
# cameras put a second copy directly under moov/meta, and the sanitizer has to
# find it there, so the script inserts a copy of the udta/meta box as a direct
# moov child and patches moov's size. That is only safe because moov already
# sits after mdat here, which leaves every stco/co64 offset valid.
moov_metadata() {
  local tmp="$OUT_DIR/.moov-metadata.tmp.mp4"
  local out="$OUT_DIR/moov-metadata.mp4"
  row_reset
  printf 'moov-metadata.mp4\n' >&2

  # use_metadata_tags switches the muxer to the mdta layout (keys + ilst),
  # which is the only way to author an arbitrary iTunes key such as ©xyz.
  ffmpeg -hide_banner -loglevel error -y \
    -f lavfi -i 'testsrc=size=160x120:rate=5:duration=1' \
    "${FF_X264[@]}" -g 5 -keyint_min 5 -sc_threshold 0 \
    "${FF_EXACT[@]}" \
    -movflags use_metadata_tags \
    -metadata "©xyz=$XYZ_VALUE" \
    -metadata 'com.apple.quicktime.creationdate=2024-01-02T03:04:05Z' \
    -metadata 'com.apple.quicktime.make=MetaExorcist' \
    -metadata 'com.apple.quicktime.model=FixtureCam X1' \
    "$tmp"

  local moov_start moov_size udta_start meta_start meta_size mdat_start
  moov_start=$(box_abs_top "$tmp" moov) || die 'moov-metadata.mp4: no moov box'
  moov_size=$(box_field "$tmp" moov root 0)
  udta_start=$(box_abs_in "$tmp" udta moov "$moov_start") || die 'moov-metadata.mp4: no moov/udta box'
  meta_start=$(box_abs_in "$tmp" meta udta "$udta_start") || die 'moov-metadata.mp4: no moov/udta/meta box'
  meta_size=$(box_field "$tmp" meta udta 0)
  mdat_start=$(box_abs_top "$tmp" mdat)
  [ "$mdat_start" -lt "$moov_start" ] \
    || die 'moov-metadata.mp4: promoting the box requires moov after mdat'

  # Insert the meta copy immediately before udta (both are moov children),
  # then widen moov by exactly the number of bytes inserted.
  local newsize=$((moov_size + meta_size))
  dd if="$tmp" bs=1 count="$udta_start" of="$out" status=none
  dd if="$tmp" bs=1 skip="$meta_start" count="$meta_size" of="$out" \
    bs=1 seek="$udta_start" conv=notrunc status=none
  dd if="$tmp" bs=1 skip="$udta_start" of="$out" \
    bs=1 seek=$((udta_start + meta_size)) conv=notrunc status=none
  be32_bytes "$newsize" | dd of="$out" bs=1 seek="$moov_start" count=4 \
    conv=notrunc status=none
  rm -f "$tmp"

  # ── Verification ──
  local promoted_size
  promoted_size=$(box_field "$out" meta moov 0)
  check_nonempty 'moov/meta present' "$promoted_size"
  check_nonempty 'moov/meta/keys present' "$(box_field "$out" keys meta 0)"
  check_nonempty 'moov/meta/ilst present' "$(box_field "$out" ilst meta 0)"
  check_nonempty 'moov/udta present' "$(box_field "$out" udta moov 0)"
  check_nonempty 'moov/udta/meta still present' "$(box_field "$out" meta udta 0)"

  # ©xyz lives in the mdta keys table as the 4-byte UTF-8 copyright sign
  # (c2 a9) followed by "xyz"; its ilst entry carries the ISO 6709 string.
  local xyz_pos gps_pos
  xyz_pos=$(byte_offset_of "$out" $'\xc2\xa9xyz')
  gps_pos=$(byte_offset_of "$out" "$XYZ_VALUE")
  check_nonempty 'iTunes (c)xyz key present' "$xyz_pos"
  check_nonempty 'GPS value present' "$gps_pos"
  if [ -n "$xyz_pos" ] && [ -n "$gps_pos" ] && [ -n "$promoted_size" ]; then
    local promoted_start
    promoted_start=$(box_abs_in "$out" meta moov "$(box_abs_top "$out" moov)")
    check_yes 'GPS value lies inside the moov/meta byte range' \
      "$(in_range "$gps_pos" "$promoted_start" $((promoted_start + promoted_size)))"
  fi

  # The size patch must not have broken the container.
  check_eq 'still probes as h264' 'h264' \
    "$(ffprobe -v error -select_streams v:0 -show_entries stream=codec_name \
      -of default=nw=1:nk=1 "$out")"
  local decode_rc=0
  ffmpeg -hide_banner -loglevel error -i "$out" -f null - >/dev/null 2>&1 || decode_rc=$?
  check_eq 'full frame decode exits clean' '0' "$decode_rc"

  row_commit "$out" 'moov/meta (c)xyz GPS + moov/udta'
}

# ── 5. moov-after-mdat.mp4 ───────────────────────────────────────────────────
# The common phone-camera layout. It matters because in-place patching is
# impossible in this arrangement: moov sits past mdat, so the metadata region
# cannot be grown or shrunk without rewriting the whole file.
moov_after_mdat() {
  local out="$OUT_DIR/moov-after-mdat.mp4"
  row_reset
  printf 'moov-after-mdat.mp4\n' >&2

  # No +faststart: ffmpeg writes moov after mdat by default, and that default
  # is exactly the layout being reproduced.
  ffmpeg -hide_banner -loglevel error -y \
    -f lavfi -i 'testsrc=size=160x120:rate=5:duration=1' \
    "${FF_X264[@]}" -g 5 -keyint_min 5 -sc_threshold 0 \
    "${FF_EXACT[@]}" \
    -metadata 'title=MetaExorcist moov-after-mdat fixture' \
    -metadata 'comment=moov written after mdat' \
    "$out"

  # ── Verification ──
  local mdat_start mdat_size moov_start
  mdat_start=$(box_abs_top "$out" mdat) || die 'moov-after-mdat.mp4: no mdat box'
  mdat_size=$(box_field "$out" mdat root 0)
  moov_start=$(box_abs_top "$out" moov) || die 'moov-after-mdat.mp4: no moov box'
  check_nonempty 'mdat located' "$mdat_start"
  check_nonempty 'moov located' "$moov_start"
  # Top-level boxes are contiguous, so moov may start exactly where mdat ends.
  check_yes "moov (at $moov_start) starts at or after the end of mdat (at $((mdat_start + mdat_size)))" \
    "$([ "$moov_start" -ge $((mdat_start + mdat_size)) ] && echo yes || echo no)"
  check_yes 'moov is not the first top-level box' \
    "$([ "$moov_start" -gt "$mdat_start" ] && echo yes || echo no)"
  # The moov sanitizer needs something to strip here too.
  check_nonempty 'moov/udta present' "$(box_field "$out" udta moov 0)"

  row_commit "$out" 'moov written after mdat'
}

# ── 6. subtitle-sbtl.mp4 ─────────────────────────────────────────────────────
# Video plus a timed-text subtitle track (`tx3g`, handler `sbtl`). #111 decides that
# text/sbtl/clcp tracks are user content and survive sanitization; the derived clones
# carry the `text` and `clcp` handler fourccs.
subtitle_sbtl() {
  local out="$OUT_DIR/subtitle-sbtl.mp4"
  local srt="$OUT_DIR/.subtitle.srt"
  row_reset
  printf 'subtitle-sbtl.mp4\n' >&2

  printf '1\n00:00:00,000 --> 00:00:01,000\nFixture subtitle\n' >"$srt"
  ffmpeg -hide_banner -loglevel error -y \
    -f lavfi -i 'testsrc=size=160x120:rate=5:duration=2' \
    -i "$srt" \
    "${FF_X264[@]}" -g 5 -keyint_min 5 -sc_threshold 0 \
    -c:s mov_text -map 0:v -map 1:s -shortest \
    "${FF_EXACT[@]}" "$out"
  rm -f "$srt"

  check_eq 'subtitle codec' 'mov_text' \
    "$(ffprobe -v error -select_streams s:0 -show_entries stream=codec_name \
      -of default=nw=1:nk=1 "$out")"
  check_eq 'subtitle handler type' 'Subtitle' \
    "$("$EXIFTOOL" -s3 -Track2:HandlerType "$out")"
  check_eq 'subtitle handler description' 'SubtitleHandler' \
    "$("$EXIFTOOL" -s3 -Track2:HandlerDescription "$out")"
  row_commit "$out" 'video + tx3g subtitle track (handler sbtl)'
}

# ── 7. heic-metadata.heic ────────────────────────────────────────────────────
# A real HEIC encoded by libheif's heif-enc and given Exif (identity + GPS)
# and XMP dc:Description with exiftool. The Python generator is self-verifying:
# exiftool must read every field back, heif-info must see the pict handler and
# the Exif/mime items, and heif-dec must still decode the 160x120 image.
heic_metadata() {
  local out="$OUT_DIR/heic-metadata.heic"
  row_reset
  printf 'heic-metadata.heic\n' >&2
  if ! python3 "$SCRIPT_DIR/heic-fixtures.py" "$OUT_DIR" >&2; then
    check_yes 'heic-fixtures.py self-verification' no
    printf '  %-28s %8s  %-36s  %s\n' \
      'heic-metadata.heic' '-' 'HEIC generator' \
      'FAIL (1 of 1 checks failed)' >&2
    TOTAL_FAILS=$((TOTAL_FAILS + 1))
    return 0
  fi
  check_yes 'heic-fixtures.py self-verification' yes
  check_eq 'file type' 'HEIC' "$("$EXIFTOOL" -s3 -FileType "$out")"
  check_eq 'Make' 'MetaExorcist' "$("$EXIFTOOL" -s3 -Make "$out")"
  check_eq 'Model' 'FixtureCam X1' "$("$EXIFTOOL" -s3 -Model "$out")"
  check_eq 'XMP dc:Description' \
    'Fixture XMP description for HEIC metadata removal' \
    "$("$EXIFTOOL" -s3 -XMP-dc:Description "$out")"
  check_eq 'Orientation' '6' "$("$EXIFTOOL" -s3 -n -Orientation "$out")"
  check_eq 'heif-info sees one Exif item' '1' \
    "$(heif-info -d "$out" | grep -c 'item_type: Exif' || true)"
  check_eq 'heif-info sees the pict handler' '1' \
    "$(heif-info -d "$out" | grep -c 'handler_type: pict' || true)"
  row_commit "$out" 'HEIC: Exif GPS + XMP dc:Description'
}

# ── Build + verify ───────────────────────────────────────────────────────────
gps_ifd0
gps_ifd1_thumbnail
sei_h264_gps
moov_metadata
moov_after_mdat
subtitle_sbtl
heic_metadata

# ── MANIFEST.md ──────────────────────────────────────────────────────────────
{
  printf '# Generated fixtures\n\n'
  printf 'Produced by `tools/generate-fixtures.sh`. Do not edit by hand and do\n'
  printf 'not commit: this whole directory is gitignored. Re-run the script to\n'
  printf 'rebuild from scratch.\n\n'
  printf 'exiftool `%s`, ffmpeg `%s`, heif-enc `%s`.\n\n' \
    "$("$EXIFTOOL" -ver)" "$(ffmpeg -version | head -1 | cut -d' ' -f3)" \
    "$(heif-enc --version | head -1)"

  cat <<'MANIFEST_EOF'

## `gps-ifd0.jpg` -- V1 baseline

Plain JPEG with GPS in IFD0 plus Make, Model, Software, DateTimeOriginal and
Orientation 6. No thumbnail at all, so it is the control: whatever a sanitizer
leaves behind in `gps-ifd1-thumbnail.jpg` cannot have come from here.

Produced by:

```sh
ffmpeg -f lavfi -i 'testsrc=size=320x240:rate=1:duration=1' -frames:v 1 -q:v 3 \
  -fflags +bitexact -flags:v +bitexact -bitexact -map_metadata -1 out.jpg
exiftool -overwrite_original -Make=MetaExorcist -Model=FixtureCam X1 \
  -Software=generate-fixtures.sh -DateTimeOriginal='2024:01:02 03:04:05' \
  -Orientation#=6 -GPSLatitude=19.0760 -GPSLatitudeRef=N \
  -GPSLongitude=99.4172 -GPSLongitudeRef=W -GPSAltitude=2240 ... out.jpg
```

Confirm:

```sh
exiftool -s3 -n -GPSLatitude -Orientation gps-ifd0.jpg   # 19.076 / 6
```

## `gps-ifd1-thumbnail.jpg` -- V1, the disputed one

The IFD1 thumbnail is itself a JPEG, and that JPEG carries **its own complete
EXIF block including its own GPS IFD**. The outer image's IFD0 also has GPS, at
a deliberately different location (Mexico City vs Paris), so the two are
distinguishable: strip IFD0 and the coordinates that remain can only have come
from IFD1.

This is the fixture that settles V1. Note the mechanism: exiftool's
`-ThumbnailImage<=file` embeds the source JPEG verbatim, EXIF block included.
The nested metadata is preserved, not stripped.

Produced by:

```sh
# inner thumbnail: a JPEG whose own EXIF carries GPS
ffmpeg -f lavfi -i 'testsrc=size=80x60:rate=1:duration=1' -frames:v 1 -q:v 5 \
  -fflags +bitexact -flags:v +bitexact -bitexact -map_metadata -1 inner.jpg
exiftool -overwrite_original -Make=MetaExorcistInner -Model=IFD1-Leak \
  -DateTimeOriginal='2024:01:02 03:04:05' -Orientation#=6 \
  -GPSLatitude=48.8566 -GPSLatitudeRef=N -GPSLongitude=2.3522 -GPSLongitudeRef=E \
  -GPSAltitude=35 ... inner.jpg

# outer image, then embed the thumbnail LAST
exiftool -overwrite_original -Make=MetaExorcist ... \
  -GPSLatitude=19.0760 ... outer.jpg
exiftool -overwrite_original "-ThumbnailImage<=inner.jpg" outer.jpg
```

Embedding last is deliberate: a later tag write can make exiftool regenerate
the thumbnail, which would drop the nested block.

Confirm (exiftool cannot read metadata *inside* a thumbnail, so the thumbnail
must be extracted first):

```sh
exiftool -b -ThumbnailImage gps-ifd1-thumbnail.jpg > thumb.jpg
exiftool -s3 -n -GPSLatitude -GPSLongitude -Make thumb.jpg
# 48.8566 / 2.3522 / MetaExorcistInner
```

## `sei-h264-gps.mp4` -- V2

Two seconds of 160x120 H.264 carrying an SEI NAL (`nal_unit_type` 6) whose
`user_data_unregistered` message holds an NMEA-shaped GPS string, living inside
`mdat`.

ffmpeg's `sei` bitstream filter **does not exist** in 9.0.2. The working tool is
the `h264_metadata` filter's `sei_user_data` option, which requires a 32-hex-digit
UUID followed by `+`, and whose argument parser terminates tokens on `,` (hence
the escaped commas in the payload):

```sh
ffmpeg -f lavfi -i 'testsrc=size=160x120:rate=5:duration=1' \
  -c:v libx264 -preset veryfast -crf 30 -pix_fmt yuv420p \
  -x264-params log-level=none -g 5 -keyint_min 5 -sc_threshold 0 \
  -fflags +bitexact -flags:v +bitexact -bitexact -map_metadata -1 \
  -bsf:v 'h264_metadata=sei_user_data=4d45544147484f535446495854555245+GPGGA\,190760.00\,N\,09941.722\,W\,1\,08\,0.9\,1200.0\,M' \
  sei-h264-gps.mp4
```

The SEI is only inserted at seek points, so `-g`, `-keyint_min` and
`-sc_threshold` are pinned; leaving them at preset defaults makes the SEI's
position depend on x264's rate-control decisions.

Confirm:

```sh
# the SEI NAL start code + nal_unit_type 6 + payload type 5
ffmpeg -i sei-h264-gps.mp4 -c copy -bsf:v h264_mp4toannexb -f h264 - \
  | od -An -tx1 -v | tr -d ' \n' | grep -c '000000010605'      # 1

# and it is inside mdat, not moov
ffprobe -v trace -i sei-h264-gps.mp4 2>&1 | grep -E "type:'(mdat|moov)'"
```

## `moov-metadata.mp4`

Carries the iTunes `(c)xyz` GPS atom (`+19.0760-099.4172/`, ISO 6709) under
`moov/meta/keys` + `moov/meta/ilst`, and a `moov/udta` beside it.

ffmpeg only ever writes that atom tree under `moov/udta/meta`. Real phone
cameras put a second copy directly under `moov/meta`, and the sanitizer has to
find it there, so the script inserts a copy of the `udta/meta` box as a direct
`moov` child and widens `moov` by the same number of bytes. That is only safe
here because `moov` already sits after `mdat`, which leaves every `stco`/`co64`
offset untouched.

Produced by:

```sh
ffmpeg -f lavfi -i 'testsrc=size=160x120:rate=5:duration=1' \
  -c:v libx264 ... -movflags use_metadata_tags \
  -metadata '©xyz=+19.0760-099.4172/' \
  -metadata 'com.apple.quicktime.creationdate=2024-01-02T03:04:05Z' \
  -fflags +bitexact -flags:v +bitexact -bitexact -map_metadata -1 tmp.mp4
# then: copy moov/udta/meta in as a moov child and patch moov's 4-byte size
```

`-movflags use_metadata_tags` is what makes an arbitrary iTunes key possible at
all; without it ffmpeg writes only numbered `©`-style atoms it knows about.

Confirm:

```sh
ffprobe -v trace -i moov-metadata.mp4 2>&1 | grep -E "type:'(meta|keys|ilst|udta)'"
grep -abo $'\xc2\xa9xyz' moov-metadata.mp4     # the (c)xyz key, in the keys table
```

## `moov-after-mdat.mp4`

The common phone-camera layout: `mdat` first, `moov` written afterwards. It
matters because in-place patching is impossible in this arrangement, and a
sanitizer that only ever rewrites the metadata region will silently miss or
corrupt these files.

Produced by the same `ffmpeg` command as above **without** `+faststart`, which
is ffmpeg's default layout.

Confirm:

```sh
ffprobe -v trace -i moov-after-mdat.mp4 2>&1 | grep -E "type:'(mdat|moov)'"
# mdat's offset must be lower than moov's
```

## `telemetry-gpmd.mp4`

Derived from `moov-after-mdat.mp4` by `tools/mp4-fixtures.py`: it appends a GoPro `gpmd`
telemetry track (`hdlr` `meta`, `stsd` entry `gpmd`) to `moov` and two 16-byte samples
(`GPMF-GPS-SECRET!`, `GPS5-LAT-SECRET!`) to the end of `mdat`, updating `stco`. The video track
and its offsets are untouched. The telemetry `trak` is appended last because `moov` is the last
top-level box, so growing it moves no other box.

Confirm:

```sh
ffprobe -v error -show_entries stream=codec_type,codec_tag_string -of csv=p=0 telemetry-gpmd.mp4
# video,avc1
# data,gpmd
```

The sanitized output must keep the video stream, lose the `data,gpmd` stream, have the two sample
ranges in `mdat` zeroed and still decode with identical `framemd5`.

## `top-level-metadata.mp4`

Derived from `moov-after-mdat.mp4` by `tools/mp4-fixtures.py`: it appends file-level `meta`, `udta`
and `uuid` boxes carrying `TOP-LEVEL-XMP-GPS-SECRET` after `moov`. The sanitizer must replace them
with same-length zeroed `free` boxes, leaving the file length and the decoded media unchanged.

## `subtitle-sbtl.mp4`, `subtitle-text.mp4`, `subtitle-clcp.mp4`

Video plus a `tx3g` timed-text subtitle track. `subtitle-sbtl.mp4` comes straight from
`ffmpeg -c:s mov_text` (handler `sbtl`, name `SubtitleHandler`); `tools/mp4-fixtures.py` patches
the handler fourcc to `text` and `clcp` for the other two. #111 keeps these tracks as user content
and blanks `hdlr.name`.

## `residual-structure.mp4`

Derived from `moov-after-mdat.mp4` by `tools/mp4-fixtures.py`: inserts an ICC `colr` (`prof`) box
inside the `avc1` sample entry, gives the video `hdlr` the name `SM-G991B-DEV`, adds `free`/`skip`
boxes with secrets inside `moov` and at top level, and appends a top-level `ID3 ` box. The sanitizer
must replace the ICC `colr` and top-level `free`/`skip`/`ID3 ` with same-length zeroed `free`, zero
the in-`moov` `free`/`skip`, blank `hdlr.name`, keep the video payload byte-identical and keep the
file length.

## `heic-metadata.heic`

Real HEIC photo (160x120, HEVC in a `hvc1` item) encoded by libheif's `heif-enc` and given
Exif (Make, Model, DateTimeOriginal, Orientation 6 and GPS 19.0760/-99.4172) plus XMP
`dc:Description` with exiftool. The metadata lives in two `meta` items: item 2 is `Exif` and
item 3 is a `mime` item with `content_type` `application/rdf+xml`; both point at bytes inside
`mdat` through `iloc`, and both reference the image item through `iref` `cdsc`.

Produced by `tools/heic-fixtures.py`, which runs `heif-enc`, applies the tags with exiftool,
and verifies with exiftool, `heif-info` and `heif-dec` before writing the fixture.

Confirm:

```sh
exiftool -s3 -Make -Model -GPSLatitude -GPSLongitude -XMP-dc:Description heic-metadata.heic
heif-info -d heic-metadata.heic | grep -E 'handler_type|item_type|content_type'
```

## Determinism

`-fflags +bitexact -flags:v +bitexact -bitexact` zeroes the `mvhd`/`tkhd`/`mdhd`
creation and modification times, drops the muxer's `(c)too` encoder tag, drops
the MJPEG `Comment: Lavc...` tag, and drops x264's own version/options SEI.
`FF_X264` pins preset/CRF/pix_fmt so the bitstream does not drift with x264's
defaults, and `-g`/`-keyint_min`/`-sc_threshold` pin the keyframe placement that
decides where the SEI lands.

Repeated runs on a fixed ffmpeg build are byte-identical. Across ffmpeg builds
they are not guaranteed to be: the fixtures assert the properties under test
(GPS present, SEI present, box layout), not particular byte offsets. The HEIC
fixture is deterministic for a fixed libheif (pinned to 1.23.7 in the CI image)
and x265 build; the tests assert the box/item properties, not particular byte
offsets.
MANIFEST_EOF
} >"$OUT_DIR/MANIFEST.md"

# ── Summary ──────────────────────────────────────────────────────────────────
# row_of <fixture> -- that fixture's single summary-table row. Matching the
# whole TABLE with a glob would be wrong: `*sei-h264-gps.mp4*PASS*` also
# matches a PASS belonging to a row further down. awk reads the whole stream
# rather than exiting early, for the same SIGPIPE reason as box_field.
row_of() {
  printf '%s' "$TABLE" | awk -v n="$1" '
    !found && index($0, n " ") == 1 { print; found = 1 }'
}

case "$(row_of gps-ifd1-thumbnail.jpg)" in
  *PASS*) V1_VERDICT='constructed -- the extracted thumbnail carries its own GPS IFD' ;;
  *) V1_VERDICT='NOT VERIFIED -- see the failures above' ;;
esac
case "$(row_of sei-h264-gps.mp4)" in
  *PASS*) V2_VERDICT='constructed -- real SEI NAL, verified inside mdat' ;;
  *) V2_VERDICT='NOT VERIFIED -- see the failures above' ;;
esac

# ── derivados que FFmpeg no sabe emitir ─────────────────────────────────────
# Fixtures que exigen cirugía de cajas: un SEI con pic_timing y el GPS en el MISMO NAL, una caja
# stz2 y una tabla de muestras partida en dos chunks. FFmpeg no puede emitir ninguno de los tres,
# pero sí produce el archivo del que se derivan, y el script se autoverifica.
if command -v python3 >/dev/null 2>&1; then
  printf '\n%s\n' 'Derivados (FFmpeg no sabe emitirlos)' >&2
  if ! python3 "$SCRIPT_DIR/mp4-fixtures.py" "$OUT_DIR" >&2; then
    printf '  ✗ los derivados fallaron — el resto de los fixtures no tapa su ausencia\n' >&2
    TOTAL_FAILS=$((TOTAL_FAILS + 1))
  else
    for derived in sei-mixed-sei.mp4 sei-stz2.mp4 sei-multichunk.mp4 telemetry-gpmd.mp4 top-level-metadata.mp4 residual-structure.mp4 subtitle-text.mp4 subtitle-clcp.mp4; do
      if [ ! -s "$OUT_DIR/$derived" ]; then
        printf '  ✗ falta el fixture derivado %s\n' "$derived" >&2
        TOTAL_FAILS=$((TOTAL_FAILS + 1))
      fi
    done
  fi
else
  printf '\n%s\n' 'python3 no disponible: no se pueden generar los fixtures derivados' >&2
  TOTAL_FAILS=$((TOTAL_FAILS + 1))
fi

printf '\n%s\n' 'Summary' >&2
printf '%-28s %8s  %-36s  %s\n' 'FIXTURE' 'BYTES' 'CONTAINS' 'VERIFICATION' >&2
printf '%s' "$TABLE" >&2
printf '\nManifest: %s/MANIFEST.md\n' "$OUT_DIR" >&2
printf 'V1 IFD1 nested EXIF: %s\n' "$V1_VERDICT" >&2
printf 'V2 SEI in mdat:       %s\n' "$V2_VERDICT" >&2

if [ "$TOTAL_FAILS" -ne 0 ]; then
  printf '\n%d assertion(s) failed.\n' "$TOTAL_FAILS" >&2
  exit 1
fi
exit 0