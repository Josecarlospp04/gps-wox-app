#!/usr/bin/env python3
"""SOLO DEBUG, SOLO LECTURA. Lanza CommandsProbeActivity y recoge su logcat.

La actividad usa la sesión ya iniciada en la app y solo hace GET (devices, device/{id},
commands?connection=gprs&device_id={id}). No envía ningún comando.

Uso:
  python tools/debug/commands_probe.py --list            # lista id/nombre de la flota (página 1)
  python tools/debug/commands_probe.py --ids 12,34,56    # sonda por unidad
La salida se guarda en tools/debug/out/ (ignorado por git: contiene datos de la flota).
"""
import argparse
import subprocess
import sys
import time
from pathlib import Path

PKG = "pe.gpswox.mobile"
ACTIVITY = f"{PKG}/pe.soltelematic.mobile.debug.probe.CommandsProbeActivity"
TAG = "CommandsProbe"


def adb(*args):
    r = subprocess.run(["adb", *args], capture_output=True, text=True, encoding="utf-8", errors="replace")
    return r.stdout


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--list", action="store_true")
    ap.add_argument("--ids", default="")
    args = ap.parse_args()
    if not args.list and not args.ids:
        sys.exit("Indica --list o --ids")
    if "device" not in adb("devices").split("List of devices attached")[-1]:
        sys.exit("No hay ningún dispositivo autorizado en adb.")

    adb("logcat", "-c")
    cmd = ["shell", "am", "start", "-n", ACTIVITY]
    if args.list:
        cmd += ["--es", "list", "1"]
    if args.ids:
        cmd += ["--es", "ids", args.ids]
    adb(*cmd)
    text = ""
    for _ in range(300):
        time.sleep(0.2)
        text = adb("logcat", "-d", "-s", f"{TAG}:I")
        if "PROBE_DONE" in text:
            break
    else:
        sys.exit("Tiempo agotado: ¿la app tiene sesión iniciada?")

    out_dir = Path(__file__).parent / "out"
    out_dir.mkdir(exist_ok=True)
    path = out_dir / f"commands_probe_{time.strftime('%Y%m%d-%H%M%S')}.log"
    path.write_text(text, encoding="utf-8")
    print(text)
    print(f"Guardado en {path}")


if __name__ == "__main__":
    main()
