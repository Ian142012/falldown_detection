#!/usr/bin/env python3
"""
Clean and validate raw sensor pattern CSVs in res/patterns/ and export
high-quality sequences to app/src/main/assets/patterns/.

Cleaning & validation rules:
1. Strip leading warmup frames where pressure_hpa == 1013.25 (emitted before
   the barometer hardware delivers its first real reading).
2. Re-zero timestamp_ms starting from 0.
3. Reject sequences with:
   - Duration < 2.4s (< 120 frames, shorter than a 2.5s analysis window)
   - Uncalibrated base_pressure_hpa (median |Δh| > 3.0m)
   - Barometer spike glitches (single-step |Δ(Δh)| > 1.8m or any |Δh| > 3.0m)
   - Label-inconsistent motion (e.g., high motion during STANDING, stationary
     WALKING, extreme shaking in WALKING, or FALL_DETECTED without Δh drop).
"""

import csv
import glob
import math
import os
import statistics
from typing import List, Tuple

HEADER = [
    "timestamp_ms",
    "ax",
    "ay",
    "az",
    "gx",
    "gy",
    "gz",
    "pressure_hpa",
    "base_pressure_hpa",
    "label",
]

RAW_DIR = os.path.join("res", "patterns")
OUT_DIR = os.path.join("app", "src", "main", "assets", "patterns")


def calc_dh(pressure_hpa: float, base_pressure_hpa: float) -> float:
    if pressure_hpa <= 0 or base_pressure_hpa <= 0:
        return 0.0
    return 44330.0 * (1.0 - (pressure_hpa / base_pressure_hpa) ** (1.0 / 5.255))


def clean_and_validate(filepath: str) -> Tuple[bool, str, List[List[str]]]:
    with open(filepath, "r", encoding="utf-8") as fp:
        reader = csv.reader(fp)
        header = next(reader, None)
        rows = [r for r in reader if len(r) >= 10]

    # 1. Strip leading 1013.25 warmup frames
    stripped_warmup = 0
    while rows and abs(float(rows[0][7]) - 1013.25) < 1e-4:
        rows.pop(0)
        stripped_warmup += 1

    if len(rows) < 120:
        return False, f"too short after warmup strip ({len(rows)} frames)", []

    # 2. Parse numeric fields and re-zero timestamps
    t0 = int(rows[0][0])
    parsed = []
    accs = []
    gyrs = []
    dhs = []
    labels = set()

    for r in rows:
        try:
            t = int(r[0]) - t0
            ax, ay, az = float(r[1]), float(r[2]), float(r[3])
            gx, gy, gz = float(r[4]), float(r[5]), float(r[6])
            p, bp = float(r[7]), float(r[8])
            lbl = r[9].strip()
        except ValueError:
            return False, "malformed numeric row", []

        if any(math.isnan(v) or math.isinf(v) for v in (ax, ay, az, gx, gy, gz, p, bp)):
            return False, "NaN/Inf value", []

        accs.append(math.sqrt(ax * ax + ay * ay + az * az))
        gyrs.append(math.sqrt(gx * gx + gy * gy + gz * gz))
        dhs.append(calc_dh(p, bp))
        labels.add(lbl)
        parsed.append([str(t), r[1], r[2], r[3], r[4], r[5], r[6], r[7], r[8], lbl])

    dur_s = int(parsed[-1][0]) / 1000.0
    if dur_s < 2.4:
        return False, f"duration {dur_s:.2f}s < 2.4s", []

    if len(labels) != 1:
        return False, f"mixed/missing labels: {labels}", []
    label = next(iter(labels))

    # 3. Barometer & calibration sanity
    med_abs_dh = statistics.median(abs(x) for x in dhs)
    if med_abs_dh > 3.0:
        return False, f"uncalibrated base_pressure (median |Δh|={med_abs_dh:.2f}m)", []

    max_abs_dh = max(abs(x) for x in dhs)
    min_dh = min(dhs)
    max_step_dh = max(abs(dhs[i + 1] - dhs[i]) for i in range(len(dhs) - 1))
    if max_step_dh > 1.45 or max_abs_dh > 2.5 or min_dh < -2.0:
        return False, f"barometer spike (max_step={max_step_dh:.2f}m, min_dh={min_dh:+.2f}m, max|Δh|={max_abs_dh:.2f}m)", []

    # 4. Label-specific motion sanity
    acc_std = statistics.stdev(accs)
    acc_max = max(accs)
    gyr_max = max(gyrs)
    k = max(1, len(dhs) // 5)
    d_dh = statistics.mean(dhs[-k:]) - statistics.mean(dhs[:k])

    if label == "STANDING":
        if acc_std > 0.8 or gyr_max > 2.0:
            return False, f"excessive motion for STANDING (acc_std={acc_std:.2f}, gyr_max={gyr_max:.2f})", []
    elif label == "WALKING":
        if acc_std < 1.0 or acc_std > 6.5 or acc_max > 40.0:
            return False, f"motion out of range for WALKING (acc_std={acc_std:.2f}, acc_max={acc_max:.1f})", []
    elif label == "RUNNING":
        if acc_std < 5.0 or acc_max < 30.0:
            return False, f"motion too weak for RUNNING (acc_std={acc_std:.2f}, acc_max={acc_max:.1f})", []
    elif label in ("SIT_TRANSITION", "LIE_TRANSITION"):
        if acc_std < 1.2:
            return False, f"motion too weak for {label} (acc_std={acc_std:.2f})", []
    elif label == "FALL_DETECTED":
        if acc_max < 18.0 or gyr_max < 4.0 or d_dh > -0.45:
            return False, f"incomplete fall signature (acc_max={acc_max:.1f}, gyr_max={gyr_max:.2f}, d_dh={d_dh:+.2f}m)", []

    note = f"ok (stripped {stripped_warmup} warmup, dur={dur_s:.2f}s, acc_std={acc_std:.2f}, d_dh={d_dh:+.2f}m)"
    return True, note, parsed


def main() -> None:
    os.makedirs(OUT_DIR, exist_ok=True)
    for old_file in glob.glob(os.path.join(OUT_DIR, "*.csv")):
        if not os.path.basename(old_file).startswith("sample_"):
            os.remove(old_file)
    files = sorted(glob.glob(os.path.join(RAW_DIR, "*.csv")))
    kept = 0
    rejected = 0

    for filepath in files:
        name = os.path.basename(filepath)
        ok, reason, cleaned_rows = clean_and_validate(filepath)
        if ok:
            out_path = os.path.join(OUT_DIR, name)
            with open(out_path, "w", encoding="utf-8", newline="\n") as fp:
                writer = csv.writer(fp, lineterminator="\n")
                writer.writerow(HEADER)
                writer.writerows(cleaned_rows)
            kept += 1
            print(f"[KEEP]   {name:36s} -> {reason}")
        else:
            rejected += 1
            print(f"[REJECT] {name:36s} -> {reason}")

    print(f"\nSummary: {kept} kept, {rejected} rejected (total {len(files)}).")


if __name__ == "__main__":
    main()
