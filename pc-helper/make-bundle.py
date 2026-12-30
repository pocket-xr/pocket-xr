"""Builds the PC helper's download: PocketXR-PC-Setup.zip.

    python pc-helper/make-bundle.py <ALVR streamer folder> [settings to seed from] [--sign]

--sign signs every program in it that its maker left unsigned with Mike's Certum certificate, so Windows names a publisher
and Smart App Control has a signature to check (sign-bundle.ps1). Log in to SimplySign Desktop with the phone's code first.

The zip holds:
- PocketXrPcHelper.exe (built here with Windows' own C# compiler);
- alvr_streamer_windows/: ALVR's streamer for Windows, the version Pocket XR's client speaks (21.0.0-dev14, nightly
  2026.11.04), without its debug symbols, logs or anyone's settings;
- alvr_streamer_windows/session.json: starting settings, with ALVR's setup wizard and new-version popup off, no trusted
  phones, and what the glasses need (view sized by the phone, 60 frames a second, ALVR's own hand gestures off);
- READ ME.txt.

The streamer folder isn't in the repository (about 240 MB): it is ALVR's own release zip, unpacked.
"""
import json
import os
import shutil
import subprocess
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
VERSION = "21.0.0-dev14"
FFMPEG = "n8.1.3-32-g760d10603e-20261103"
SKIP_EXT = (".pdb",)
SKIP_NAMES = ("crash_log.txt", "session_log.txt")


def build_exe():
    csc = r"C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
    subprocess.check_call([csc, "-nologo", "-target:winexe", "-win32icon:pocketxr.ico", "-r:System.Web.Extensions.dll",
                           "-r:System.Windows.Forms.dll", "-r:System.Drawing.dll", "-r:System.Security.dll",
                           r"-resource:pc-screens\PocketXR-PC-Screens.ps1,PcScreens.ps1", "-out:PocketXrPcHelper.exe",
                           "PocketXrPcHelper.cs"], cwd=HERE)


def sign(folder):
    subprocess.check_call(["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                           os.path.join(HERE, "sign-bundle.ps1"), "-Folder", folder])


def check_ffmpeg(dst):
    """READ ME.txt says where this FFmpeg's source is, so it has to be the FFmpeg that is really in the folder."""
    found = [f for f in os.listdir(os.path.join(dst, "bin", "win64")) if f.startswith("avutil-")]
    if len(found) != 1:
        sys.exit("expected one avutil DLL in the streamer, found %s" % found)
    data = open(os.path.join(dst, "bin", "win64", found[0]), "rb").read()
    if FFMPEG.encode("utf-16-le") not in data:
        sys.exit("the streamer's FFmpeg isn't %s: update FFMPEG and its source link in READ ME.txt" % FFMPEG)


def copy_streamer(src, dst):
    for root, dirs, files in os.walk(src):
        rel = os.path.relpath(root, src)
        os.makedirs(os.path.join(dst, rel), exist_ok=True)
        for f in files:
            if f.endswith(SKIP_EXT) or f in SKIP_NAMES or f.startswith("session.json"):
                continue
            shutil.copy2(os.path.join(root, f), os.path.join(dst, rel, f))


def seed_settings(seed_from, dst):
    s = json.load(open(seed_from, encoding="utf-8-sig"))
    if not str(s.get("server_version", "")).startswith(VERSION):
        sys.exit("the settings to seed from are ALVR %s, not %s" % (s.get("server_version"), VERSION))
    s["client_connections"] = {}
    st = s["session_settings"]
    extra = st["extra"]
    extra["open_setup_wizard"] = False
    extra["new_version_popup"]["enabled"] = False
    video = st["video"]
    for k in ("transcoding_view_resolution", "emulated_headset_view_resolution"):
        video[k]["variant"] = "Scale"
        video[k]["Scale"] = 1.0
    video["preferred_fps"] = 60.0
    # Constant bitrate with filler data, or AMD's encoder sends near-empty frames after a still picture and the glasses
    # freeze on the last one (5 December 2026).
    video["encoder_config"]["rate_control_mode"]["variant"] = "Cbr"
    video["encoder_config"]["filler_data"] = True
    st["headset"]["controllers"]["content"]["hand_tracking_interaction"]["enabled"] = False
    json.dump(s, open(os.path.join(dst, "session.json"), "w", encoding="utf-8"), indent=2)


README = """Pocket XR PC helper

Lets Pocket XR on your phone start SteamVR on this PC, with nothing to do here after setup.

1. Unzip this folder anywhere.
2. Double-click PocketXrPcHelper.exe. Windows may say it protected your PC: choose More info. The signed helper names
   "Open Source Developer Michael Haye" as the publisher. If it does, choose Run anyway.
3. When Windows asks to let the helper change your device, choose Yes. That lets SteamVR receive the picture from your
   phone through Windows Firewall. It only asks once.
4. On your glasses, tap PC VR in Pocket XR. The first time, this PC asks whether your phone may start SteamVR: choose Yes.

The helper starts with Windows and sits in the tray, by the clock. It includes ALVR's streamer (MIT licence, see
alvr_streamer_windows/licenses), the version Pocket XR speaks, and sets it up with SteamVR for you. You need Steam and
SteamVR installed.

Who made what

Pocket XR made PocketXrPcHelper.exe. Everything in alvr_streamer_windows was made by others and is their work. The code in
it is unchanged. Their licences are in alvr_streamer_windows/licenses:

- ALVR %s, by polygraphene and the ALVR contributors. MIT licence. https://github.com/alvr-org/ALVR
- FFmpeg %s, by the FFmpeg developers. GNU GPL version 3 or later.
  Source: https://github.com/FFmpeg/FFmpeg/tree/%s
  Its Windows build scripts: https://github.com/BtbN/FFmpeg-Builds
- OpenVR, by Valve. BSD licence. https://github.com/ValveSoftware/openvr
- libvpl, by Intel. MIT licence. https://github.com/intel/libvpl

In a signed copy, Pocket XR's signature on ALVR's, FFmpeg's and Intel's files says who put this download together and that
nothing changed since. It doesn't mean Pocket XR wrote them.
""" % (VERSION, FFMPEG, FFMPEG.split("-g")[1].split("-")[0])


def main():
    args = [a for a in sys.argv[1:] if a != "--sign"]
    signing = "--sign" in sys.argv
    if not args:
        sys.exit(__doc__)
    src = args[0]
    seed = args[1] if len(args) > 1 else os.path.join(src, "session.json")
    build_exe()
    out = os.path.join(HERE, "dist", "PocketXR-PC-Setup")
    shutil.rmtree(out, ignore_errors=True)
    os.makedirs(out)
    shutil.copy2(os.path.join(HERE, "PocketXrPcHelper.exe"), out)
    copy_streamer(src, os.path.join(out, "alvr_streamer_windows"))
    check_ffmpeg(os.path.join(out, "alvr_streamer_windows"))
    seed_settings(seed, os.path.join(out, "alvr_streamer_windows"))
    open(os.path.join(out, "READ ME.txt"), "w", encoding="utf-8").write(README)
    if signing:
        sign(out)
    zpath = os.path.join(HERE, "dist", "PocketXR-PC-Setup.zip")
    with zipfile.ZipFile(zpath, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for root, _, files in os.walk(out):
            for f in files:
                full = os.path.join(root, f)
                z.write(full, os.path.join("PocketXR-PC-Setup", os.path.relpath(full, out)))
    print("%s: %.0f MB" % (zpath, os.path.getsize(zpath) / 1e6))


if __name__ == "__main__":
    main()
