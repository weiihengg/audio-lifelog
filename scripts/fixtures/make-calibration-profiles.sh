#!/usr/bin/env bash
# AUD-001-10 - regenerate the two deterministic desk-surface calibration fixtures.
#
# The profiles are SYNTHETIC, reproducible accelerometer-magnitude traces. They are NOT device
# measurements and are not presented as such. Each surface has two phases:
#   REST     - phone resting flat and still on that surface (small surface-specific noise)
#   DISTURBED - same placement with periodic tapping/typing impulses
# Both phases use 50 Hz samples for just over 4 s, so a 3.0 s stillness window can complete.
# The single variance threshold must admit REST and reject DISTURBED on BOTH surfaces.
#
# Provenance and exact regeneration command are recorded in each CSV header and in the log.
set -eu

script_dir="$(cd "$(dirname "$0")" && pwd)"
outdir="$script_dir/../../android/app/src/test/resources/calibration"
mkdir -p "$outdir"

write_profile() {
    file="$1"
    surface="$2"
    a="$3"
    b="$4"
    c="$5"
    d="$6"
    {
        echo "# AUD-001-10 desk-surface calibration profile fixture (synthetic, NOT device data)."
        echo "# surface: $surface"
        echo "# phase,t_seconds,acceleration_magnitude_mps2"
        echo "# regenerate: bash scripts/make-calibration-profiles.sh"
        awk -v a="$a" -v b="$b" -v c="$c" -v d="$d" '
            BEGIN {
                p[0] = a; p[1] = b; p[2] = c; p[3] = d
                for (i = 0; i <= 200; i++) {
                    printf "REST,%.2f,%.4f\n", i * 0.02, p[i % 4]
                }
                for (i = 0; i <= 200; i++) {
                    v = (i % 10 == 0) ? 12.0000 : p[i % 4]
                    printf "DISTURBED,%.2f,%.4f\n", i * 0.02, v
                }
            }'
    } > "$file"
}

write_profile "$outdir/wood-desk.csv" "wood desk (rigid)" 9.76 9.86 9.81 9.81
write_profile "$outdir/mousepad.csv" "cloth mousepad (compliant)" 9.61 10.01 9.81 9.81

echo "wrote $outdir/wood-desk.csv and $outdir/mousepad.csv"
