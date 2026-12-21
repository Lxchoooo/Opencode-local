#!/usr/bin/env python3
"""Read UI-process Android counters over a user-authorized ADB connection."""
import argparse
import json
import re
import subprocess
import sys
import time

PACKAGE = "ai.opencode.standalone.lab"


def parse_counters(data):
    def number(label):
        values = re.findall(r"(?m)^\s*" + re.escape(label) + r":\s*(\d+)", data)
        if len(values) != 1:
            raise ValueError("Contador ausente ou ambíguo em gfxinfo — " + label)
        return int(values[0])

    return (number("Stats since"), number("Total frames rendered"), number("Janky frames"))


def parse_memory(data):
    match = re.search(r"(?m)^\s*TOTAL PSS:\s*(\d+)\b", data)
    return round(int(match.group(1)) / 1024, 2) if match else None


def compare(before, after):
    start, total, janky = before
    end, total2, janky2 = after
    frames, delayed = total2 - total, janky2 - janky
    if start != end or not (0 <= janky <= total and 0 <= janky2 <= total2 and 0 <= delayed <= frames):
        raise ValueError("Os contadores mudaram de sessão. Repita com o app aberto.")
    if frames == 0:
        raise ValueError("Nenhum quadro registrado. Mova a lista durante o intervalo.")
    return {"frames": frames, "janky_frames": delayed, "janky_percent": round(100 * delayed / frames, 2)}


def shell(*args):
    return subprocess.run(["adb", "shell", *args], check=True, capture_output=True, text=True,
                          encoding="utf-8", errors="replace", timeout=15).stdout.strip()


def main():
    parser = argparse.ArgumentParser(description="Mede quadros lentos do processo de interface do OpenCode Local Lab.")
    parser.add_argument("--seconds", type=int, default=20, help="duração em segundos, de 5 a 120")
    args = parser.parse_args()
    if not 5 <= args.seconds <= 120:
        parser.error("Escolha de 5 a 120 segundos.")
    pid = shell("pidof", PACKAGE)
    if not re.fullmatch(r"[1-9][0-9]*", pid):
        raise ValueError("Abra o OpenCode Local Lab e mantenha-o em primeiro plano.")
    mem = parse_memory(shell("dumpsys", "meminfo", pid))
    old = parse_counters(shell("dumpsys", "gfxinfo", pid))
    print(f"Agora abra, role, filtre e feche o seletor durante {args.seconds} s.", file=sys.stderr, flush=True)
    time.sleep(args.seconds)
    new = parse_counters(shell("dumpsys", "gfxinfo", pid))
    mem2 = parse_memory(shell("dumpsys", "meminfo", pid))
    if shell("pidof", PACKAGE) != pid:
        raise ValueError("O app reiniciou durante a medição.")
    print(json.dumps(dict(package=PACKAGE, seconds_requested=args.seconds, ui_pss_mib_before=mem,
                          ui_pss_mib_after=mem2, **compare(old, new)), indent=2))


if __name__ == "__main__":
    try:
        main()
    except (OSError, subprocess.SubprocessError, ValueError) as exc:
        sys.exit(f"Medição indisponível. Confira o ADB autorizado e o app aberto. {exc}")
