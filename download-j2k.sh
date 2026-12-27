#!/bin/sh
set -eu

if command -v python3 >/dev/null 2>&1; then
    python=python3
elif command -v python >/dev/null 2>&1; then
    python=python
else
    printf '%s\n' 'Error: Python 3.9 or newer is required.' >&2
    exit 1
fi

exec "$python" - "$0" "$@" <<'PY'
import argparse
import hashlib
import json
import platform
import re
import shutil
import stat
import sys
import tarfile
import tempfile
import zipfile
from pathlib import Path
from urllib.parse import quote
from urllib.request import urlopen

if sys.version_info < (3, 9):
    sys.exit("Error: Python 3.9 or newer is required.")


RELEASES = "https://api.github.com/repos/frames-sg/j2k/releases"
LIBRARIES = {
    "macos": "lib/libj2k.1.dylib",
    "linux": "lib/libj2k.so.1",
    "windows": "bin/j2k.dll",
}


def os_name(value):
    name = value.lower()
    if name.startswith(("windows", "mingw", "msys", "cygwin")):
        return "windows"
    return {"darwin": "macos", "mac": "macos", "osx": "macos"}.get(name, name)


def arch_name(value):
    name = value.lower()
    return {"amd64": "x86_64", "x64": "x86_64", "arm64": "aarch64"}.get(name, name)


def extract(archive, package, library, output):
    if archive.suffix == ".zip":
        source = zipfile.ZipFile(archive)
        entries = ((item.filename, item) for item in source.infolist()
                   if not item.is_dir() and stat.S_IFMT(item.external_attr >> 16) in (0, stat.S_IFREG))
        open_entry = source.open
    else:
        source = tarfile.open(archive, "r:gz")
        entries = ((item.name, item) for item in source if item.isfile())
        open_entry = source.extractfile

    with source:
        for name, entry in entries:
            root, _, relative = name.partition("/")
            if root != package:
                continue
            if relative == library:
                target = output / Path(library).name
            elif relative.startswith("licenses/") or (
                    "/" not in relative and relative.startswith(("LICENSE", "NOTICE"))):
                parts = relative.split("/")
                if not all(re.fullmatch(r"[a-zA-Z0-9_.+ -]+", p) and p not in (".", "..") for p in parts):
                    raise ValueError(f"Unexpected license path in {archive.name}: {relative}")
                target = output.joinpath(*parts)
            else:
                continue
            target.parent.mkdir(parents=True, exist_ok=True)
            with open_entry(entry) as data, target.open("xb") as file:
                shutil.copyfileobj(data, file)

    if not (output / Path(library).name).is_file():
        raise ValueError(f"No {library} in {archive.name}")


def install(asset, package, library, destination):
    expected = asset.get("digest") or ""
    if not re.fullmatch(r"sha256:[a-fA-F0-9]{64}", expected):
        raise ValueError(f"No published SHA-256 digest for {asset['name']}")

    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".j2k-", dir=destination.parent) as directory:
        temporary = Path(directory)
        archive = temporary / asset["name"]
        print(f"Downloading {archive.name}", flush=True)
        digest = hashlib.sha256()
        with urlopen(asset["browser_download_url"], timeout=60) as response, archive.open("wb") as file:
            for block in iter(lambda: response.read(1024 * 1024), b""):
                digest.update(block)
                file.write(block)
        if f"sha256:{digest.hexdigest()}" != expected.lower():
            raise ValueError(f"SHA-256 mismatch for {archive.name}; not installing it")

        output = temporary / "contents"
        extract(archive, package, library, output)
        binary = Path(library).name
        destination.mkdir(exist_ok=True)
        for item in output.rglob("*"):
            if item.is_file() and item != output / binary:
                target = destination / item.relative_to(output)
                target.parent.mkdir(parents=True, exist_ok=True)
                item.replace(target)
        (output / binary).replace(destination / binary)
        print(f"Installed {destination / binary}")


def main():
    script = Path(sys.argv.pop(1)).resolve()
    parser = argparse.ArgumentParser(prog=script.name, description="Install prebuilt j2k C libraries into bin/<platform>/.")
    parser.add_argument("--j2kversion", metavar="VERSION", help="upstream release (default: latest)")
    parser.add_argument("--os", type=os_name, default=os_name(platform.system()), help="OS or all (default: current OS)")
    parser.add_argument("--arch", type=arch_name, default=arch_name(platform.machine()), help="architecture or all (default: current architecture)")
    args = parser.parse_args()

    endpoint = "latest"
    if args.j2kversion is not None:
        version = args.j2kversion.removeprefix("v")
        if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(?:[-+][a-zA-Z0-9.+-]+)?", version):
            parser.error("--j2kversion must be a release version such as 0.15.1")
        endpoint = "tags/v" + quote(version, safe="")

    with urlopen(f"{RELEASES}/{endpoint}", timeout=30) as response:
        release = json.load(response)
    prefix = "j2k-c-" + release["tag_name"].removeprefix("v")
    pattern = re.compile(rf"({re.escape(prefix)}-([a-z0-9_]+)-([a-z0-9_]+))\.(tar\.gz|zip)")
    found = False
    for asset in release["assets"]:
        match = pattern.fullmatch(asset["name"])
        if not match:
            continue
        package, system, arch, _ = match.groups()
        if system not in LIBRARIES or args.os not in (system, "all") or args.arch not in (arch, "all"):
            continue
        found = True
        install(asset, package, LIBRARIES[system], script.parent / "bin" / f"{system}-{arch}")

    if not found:
        print(f"Warning: no j2k C binaries in {release['tag_name']} for OS={args.os}, arch={args.arch}", file=sys.stderr)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError, tarfile.TarError, zipfile.BadZipFile) as error:
        sys.exit(f"Error: {error}")
PY