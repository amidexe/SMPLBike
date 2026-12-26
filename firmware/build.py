#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Build and verify Simple STM32 targets using local upstream source archives."""
import argparse
import hashlib
import os
from collections import Counter
from pathlib import Path, PurePosixPath
import shutil
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parent
BOARD = "luna_m600_Rev5"
SOURCES = {
    # local filename, archive root and manifest of selected upstream files
    "simple": ("bldc-release_6_06_(2026-09-02).zip", "bldc-release_6_06"),
    "bootloader": ("bldc-bootloader-2cdb1675d11447715bef6daad17fdf541344f37e.zip",
                   "bldc-bootloader-2cdb1675d11447715bef6daad17fdf541344f37e"),
}
BUILDS = {
    "m560": ("simple", "modified/M560/0.1.0", "M560-0.1.0.patch",
             "SMPL-M560-0.1.0-bench.bin", "2ee60b7d11a37c25fb2cdf3cb6d36febe8585a604c9a3141cfe91aa52a32dfa9"),
    "m600": ("simple", "modified/M600/0.2.1", "M600-0.2.1.patch",
             "SMPL-M600-0.2.1.bin", "09cf3d7fac8866326c5a93e4b56e439184e4d65d9d3e76a1320c4b986ac8df64"),
    "loader": ("bootloader", "bootloader/M600/0.1.0", "loader.patch",
               "M600-eeprom-loader-0.1.0.bin", "30c77736829a6753a0fd9942ef2ce76a97ea300ffddffc6666d8032e1d531bec"),
}


def unpack(archive, directory, source_dir):
    filename, prefix = SOURCES[archive]
    archive_path = source_dir / filename
    if not archive_path.is_file():
        raise SystemExit(f"Missing {filename}. See firmware/sources/README.md.")
    checks = (ROOT / "sources" / (archive + ".sha256")).read_text(encoding="utf-8")
    # The local manifest chooses every path. Never extract paths supplied by the ZIP.
    with zipfile.ZipFile(archive_path) as z:
        counts = Counter(z.namelist())
        for line in checks.splitlines():
            expected, name = line.split("  ", 1)
            part = PurePosixPath(name)
            if (not part.parts or part.is_absolute() or ".." in part.parts or
                    chr(92) in name or ":" in name or part.as_posix() != name):
                raise SystemExit(f"Invalid manifest path {name}")
            key = prefix + "/" + name
            if counts[key] != 1:
                raise SystemExit(f"Missing or ambiguous source file {name}")
            entry = z.getinfo(key)
            if entry.file_size > 16 * 1024 * 1024:
                raise SystemExit(f"Oversized source file {name}")
            data = z.read(entry)
            if hashlib.sha256(data).hexdigest() != expected:
                raise SystemExit(f"Incorrect source version for {name}")
            path = directory.joinpath(*part.parts)
            path.parent.mkdir(parents=True, exist_ok=True)
            with path.open("xb") as target:
                target.write(data)


def run(command, directory):
    subprocess.run(command, cwd=directory, check=True)


def verify(model, directory, source_dir):
    archive, release, delta, filename, expected = BUILDS[model]
    release = ROOT / release
    directory.mkdir()
    unpack(archive, directory, source_dir)
    patches = ["M600-CAN.patch", delta] if model == "m600" else [delta]
    for patch in patches:
        # Otherwise Git can discover an enclosing repository and silently skip
        # paths in a git-format patch when TMPDIR is inside a checkout.
        env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
        env["GIT_CEILING_DIRECTORIES"] = str(directory.resolve().parent)
        subprocess.run(["git", "apply", "--no-index", str(release / patch)],
                       cwd=directory, env=env, check=True)
    if model == "loader":
        run(["make", "-j4", "build_args=-DHW_VER=0"], directory)
        built = directory / "build/BLDC_4_Bootloader.bin"
    else:
        run([sys.executable, str(release / f"test_{model}.py"), str(directory)], directory)
        path = Path("build") / BOARD
        (directory / path / ".dep").mkdir(parents=True)
        args = (r'build_args=-DHW_SOURCE=\"hwconf/luna/m600/hw_luna_m600_core.c\" '
                r'-DHW_HEADER=\"hwconf/luna/m600/hw_luna_m600_Rev5.h\" '
                r'-DGIT_BRANCH_NAME=\"\" -DGIT_COMMIT_HASH=\"-dirty\" -DARM_GCC_VERSION=\"7.3.1\"')
        elf = path / (BOARD + ".elf")
        run(["make", "-j4", "-f", "make/fw.mk", "TCHAIN_PREFIX=arm-none-eabi-",
             f"BUILDDIR={path}", f"PROJECT={BOARD}", args, str(elf)], directory)
        built = directory / path / (BOARD + ".bin")
        # Match the archived conversion, including the zero-filled gaps.
        run(["arm-none-eabi-objcopy", "-O", "binary", str(elf), str(built)], directory)
    digest = hashlib.sha256(built.read_bytes()).hexdigest()
    if digest != expected:
        raise SystemExit(f"{model}: binary differs from the reference build")
    print(f"PASS {model} {digest}")
    return filename, built


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("target", choices=[*BUILDS, "all"], default="all", nargs="?")
    parser.add_argument("--source-dir", type=Path, default=ROOT / "sources",
                        help="Folder containing the unmodified upstream ZIP file(s)")
    parser.add_argument("--output", type=Path,
                        help="New directory for verified binaries. Omit for verification only.")
    args = parser.parse_args()
    target = args.target
    if args.output and (args.output.exists() or args.output.is_symlink()):
        raise SystemExit("Choose a new output directory. Existing data will not be overwritten.")
    for tool in ("git", "make", "cc", "arm-none-eabi-gcc", "arm-none-eabi-objcopy"):
        if not shutil.which(tool):
            raise SystemExit(f"Tool not found: {tool}")
    version = subprocess.check_output(["arm-none-eabi-gcc", "-dumpversion"], text=True).strip()
    if version != "7.3.1":
        raise SystemExit("Use GNU Arm Embedded 7-2018-q2-update (7.3.1).")
    if not __debug__:
        raise SystemExit("Run without Python optimization so that host checks remain enabled.")
    with tempfile.TemporaryDirectory(prefix="simple-build-") as work:
        targets = BUILDS if target == "all" else (target,)
        results = [verify(model, Path(work) / model, args.source_dir) for model in targets]
        if args.output:
            args.output.mkdir(parents=True, exist_ok=False)
            for filename, built in results:
                with (args.output / filename).open("xb") as output:
                    output.write(built.read_bytes())
