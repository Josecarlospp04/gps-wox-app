#!/usr/bin/env python3
"""SOLO DEBUG. Conduce la prueba de rendimiento de flechas (PerfArrowsActivity) por adb.

Requisitos: teléfono con depuración USB autorizada y el APK debug instalado
(`./gradlew :app:installDebug`). Por cada combinación modo x zoom (x repeticiones):
  - arranca la actividad, espera PERF_MAP_LOADED y toma `dumpsys meminfo` ("antes"),
  - en PERF_MOTION_START hace `gfxinfo reset` y muestrea `gfxinfo framestats` cada ~0.7 s
    (el buffer guarda solo 120 cuadros; se unen por IntendedVsync) hasta PERF_MOTION_END,
  - toma `gfxinfo` (percentiles) y `meminfo` ("después") y busca OutOfMemoryError.
Salida: tabla en Markdown frente a los umbrales + JSON crudo en tools/debug/out/ (ignorado por git).

Uso: python tools/debug/perf_arrows.py [--modes baseline,markers] [--zooms low,high] [--repeat 3] [--count 4000]
"""
import argparse
import json
import re
import statistics
import subprocess
import sys
import time
from pathlib import Path

PKG = "pe.gpswox.mobile"
ACTIVITY = f"{PKG}/pe.soltelematic.mobile.debug.perf.PerfArrowsActivity"
TAG = "PerfArrows"

# Umbrales acordados (4.000 flechas visibles a la vez).
THRESH_P90_MS = 32.0
THRESH_PLACEMENT_MS = 1000.0
THRESH_EXTRA_MB = 150.0


def adb(*args, check=True, timeout=60):
    result = subprocess.run(["adb", *args], capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout)
    if check and result.returncode != 0:
        sys.exit(f"adb {' '.join(args)} falló: {result.stderr.strip()}")
    return result.stdout


def logcat_text():
    return adb("logcat", "-d", "-s", f"{TAG}:I", check=False)


def wait_for(marker, timeout):
    end = time.time() + timeout
    while time.time() < end:
        text = logcat_text()
        if marker in text:
            return text
        time.sleep(0.1)
    raise TimeoutError(f"Tiempo agotado esperando {marker}")


def pss_mb():
    out = adb("shell", "dumpsys", "meminfo", PKG, check=False)
    m = re.search(r"TOTAL PSS:\s+(\d+)", out) or re.search(r"^\s*TOTAL\s+(\d+)", out, re.M)
    return int(m.group(1)) / 1024.0 if m else float("nan")


def framestats_rows():
    """Devuelve {IntendedVsync: duración_ms} de los cuadros sin flags de la ventana de la app."""
    out = adb("shell", "dumpsys", "gfxinfo", PKG, "framestats", check=False)
    rows = {}
    blocks = out.split("---PROFILEDATA---")
    for block in blocks[1::2]:
        lines = [l for l in block.strip().splitlines() if l.strip()]
        if not lines:
            continue
        header = lines[0].rstrip(",").split(",")
        try:
            i_flags, i_start, i_end = header.index("Flags"), header.index("IntendedVsync"), header.index("FrameCompleted")
        except ValueError:
            continue
        for line in lines[1:]:
            cols = line.rstrip(",").split(",")
            if len(cols) <= max(i_flags, i_start, i_end):
                continue
            if cols[i_flags] != "0":
                continue
            start, end = int(cols[i_start]), int(cols[i_end])
            if end > start > 0:
                rows[start] = (end - start) / 1e6
    return rows


def gfx_summary():
    out = adb("shell", "dumpsys", "gfxinfo", PKG, check=False)
    def num(pattern):
        m = re.search(pattern, out)
        return float(m.group(1)) if m else None
    return {
        "frames": num(r"Total frames rendered:\s+(\d+)"),
        "janky_pct": num(r"Janky frames:\s+\d+\s+\(([\d.]+)%\)"),
        "p50": num(r"50th percentile:\s+(\d+)ms"),
        "p90": num(r"90th percentile:\s+(\d+)ms"),
        "p95": num(r"95th percentile:\s+(\d+)ms"),
        "p99": num(r"99th percentile:\s+(\d+)ms"),
    }


def percentile(values, p):
    if not values:
        return None
    s = sorted(values)
    return s[min(len(s) - 1, int(round((len(s) - 1) * p)))]


def run_once(mode, zoom, count):
    adb("shell", "am", "force-stop", PKG)
    adb("logcat", "-c")
    time.sleep(1)
    adb("shell", "am", "start", "-n", ACTIVITY, "--es", "mode", mode, "--es", "zoom", zoom, "--ei", "count", str(count))
    wait_for("PERF_MAP_LOADED", 90)
    pss_before = pss_mb()
    wait_for("PERF_MOTION_START", 60)
    adb("shell", "dumpsys", "gfxinfo", PKG, "reset", check=False)
    frames = {}
    deadline = time.time() + 60
    while time.time() < deadline:
        frames.update(framestats_rows())
        if "PERF_MOTION_END" in logcat_text():
            break
        time.sleep(0.7)
    frames.update(framestats_rows())
    summary = gfx_summary()
    wait_for("PERF_DONE", 30)
    text = logcat_text()
    pss_after = pss_mb()
    crash = adb("logcat", "-d", "-b", "crash", check=False)
    oom = ("OutOfMemoryError" in crash) or ("PERF_OOM" in text)
    durations = list(frames.values())
    placement = re.search(r"PERF_PLACEMENT ms=([\d.]+) markers=(\d+)", text)
    motion = re.search(r"PERF_MOTION_END (.*)", text)
    app_stats = dict(re.findall(r"(\w+)=([\d.]+)", motion.group(1))) if motion else {}
    return {
        "mode": mode, "zoom": zoom, "count": count,
        "placement_ms": float(placement.group(1)) if placement else None,
        "markers_placed": int(placement.group(2)) if placement else None,
        "framestats_frames": len(durations),
        "framestats_p50_ms": percentile(durations, 0.5),
        "framestats_p90_ms": percentile(durations, 0.9),
        "framestats_p99_ms": percentile(durations, 0.99),
        "framestats_over32": sum(1 for d in durations if d > 32.0),
        "gfxinfo_summary": summary,
        "app_choreographer": app_stats,
        "pss_before_mb": pss_before, "pss_after_mb": pss_after,
        "oom": oom,
    }


def median(values):
    values = [v for v in values if v is not None]
    return statistics.median(values) if values else None


def fmt(v, digits=1):
    return "n/d" if v is None else f"{v:.{digits}f}"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--modes", default="baseline,markers")
    ap.add_argument("--zooms", default="low,high")
    ap.add_argument("--repeat", type=int, default=3)
    ap.add_argument("--count", type=int, default=4000)
    args = ap.parse_args()

    if "device" not in adb("devices", check=False).split("List of devices attached")[-1]:
        sys.exit("No hay ningún dispositivo autorizado en adb (revisa cable, depuración USB y el aviso de autorización).")
    print("Dispositivo:", adb("shell", "getprop", "ro.product.model").strip(), "| Android", adb("shell", "getprop", "ro.build.version.release").strip())

    results = []
    for zoom in args.zooms.split(","):
        for mode in args.modes.split(","):
            for i in range(args.repeat):
                print(f"-> {mode} / {zoom} / corrida {i + 1}/{args.repeat}", flush=True)
                try:
                    results.append(run_once(mode, zoom, args.count))
                except TimeoutError as e:
                    print(f"   FALLÓ: {e}", flush=True)
                    results.append({"mode": mode, "zoom": zoom, "count": args.count, "failed": str(e)})

    out_dir = Path(__file__).parent / "out"
    out_dir.mkdir(exist_ok=True)
    stamp = time.strftime("%Y%m%d-%H%M%S")
    (out_dir / f"perf_arrows_{stamp}.json").write_text(json.dumps(results, indent=2), encoding="utf-8")

    print("\nNota: el mapa de Google se pinta fuera del pipeline de la interfaz, así que gfxinfo casi no ve sus cuadros")
    print("(columna entre paréntesis = cuadros que vio); el p90 que decide es el de intervalo entre cuadros")
    print("(Choreographer) y el de cada moveCamera, medidos dentro de la app. Colocación neta = colocación - baseline.")
    print("\n| modo | zoom | colocación neta ms | p90 cuadro ms | p90 moveCamera ms | cuadros >32 ms | p90 gfxinfo ms (cuadros) | PSS después MB | +MB vs baseline | OOM | veredicto |")
    print("|---|---|---|---|---|---|---|---|---|---|---|")
    for zoom in args.zooms.split(","):
        base_place = median([r["placement_ms"] for r in results if r["mode"] == "baseline" and r["zoom"] == zoom and "failed" not in r]) or 0.0
        base_pss = median([r["pss_after_mb"] for r in results if r["mode"] == "baseline" and r["zoom"] == zoom and "failed" not in r])
        for mode in args.modes.split(","):
            rs = [r for r in results if r["mode"] == mode and r["zoom"] == zoom and "failed" not in r]
            if not rs:
                print(f"| {mode} | {zoom} | - | - | - | - | - | - | - | - | NO TERMINA (tiempo agotado) |")
                continue
            placement = median([r["placement_ms"] for r in rs]) - (0.0 if mode == "baseline" else base_place)
            p90 = median([float(r["app_choreographer"].get("p90", "nan")) for r in rs])
            move_p90 = median([float(r["app_choreographer"].get("move_p90", "nan")) for r in rs])
            p90_gfx = median([r["gfxinfo_summary"]["p90"] for r in rs])
            gfx_frames = median([r["gfxinfo_summary"]["frames"] for r in rs])
            over = median([float(r["app_choreographer"].get("over32", "nan")) for r in rs])
            pss = median([r["pss_after_mb"] for r in rs])
            extra = None if base_pss is None or pss is None or mode == "baseline" else pss - base_pss
            oom = any(r["oom"] for r in rs)
            if mode == "baseline":
                verdict = "referencia"
            else:
                ok = (p90 is not None and p90 <= THRESH_P90_MS and move_p90 is not None and move_p90 <= THRESH_P90_MS and placement is not None and placement < THRESH_PLACEMENT_MS
                      and extra is not None and extra < THRESH_EXTRA_MB and not oom)
                verdict = "CUMPLE" if ok else "NO CUMPLE"
            print(f"| {mode} | {zoom} | {fmt(placement, 0)} | {fmt(p90)} | {fmt(move_p90)} | {fmt(over, 0)} | {fmt(p90_gfx, 0)} ({fmt(gfx_frames, 0)}) | {fmt(pss, 0)} | {fmt(extra, 0)} | {'sí' if oom else 'no'} | {verdict} |")
    print(f"\nUmbrales: p90 <= {THRESH_P90_MS} ms, colocación < {THRESH_PLACEMENT_MS:.0f} ms, memoria extra < {THRESH_EXTRA_MB:.0f} MB, 0 OOM.")
    print(f"JSON crudo: {out_dir / f'perf_arrows_{stamp}.json'}")


if __name__ == "__main__":
    main()
