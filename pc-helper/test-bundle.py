"""Builds a signed helper download from a stand-in streamer folder, and checks what is in the zip. Windows only.

    python pc-helper/test-bundle.py <a program its maker signed>

Needs one code signing certificate named "Open Source Developer ..." that this PC trusts: CI makes one for the run.
"""
import importlib.util
import json
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
CSC = r"C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
spec = importlib.util.spec_from_file_location("bundle", os.path.join(HERE, "make-bundle.py"))
bundle = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bundle)


def signer(path):
    ask = ("$s = Get-AuthenticodeSignature -LiteralPath $env:FILE; "
           "\"$($s.Status)|$($s.SignerCertificate.Subject)|$([bool]$s.TimeStamperCertificate)\"")
    return subprocess.check_output(["powershell", "-NoProfile", "-Command", ask], env=dict(os.environ, FILE=path),
                                   text=True).strip()


def main():
    signed_by_maker = sys.argv[1]
    with tempfile.TemporaryDirectory() as tmp:
        src = os.path.join(tmp, "streamer")
        lib = os.path.join(src, "bin", "win64")
        os.makedirs(lib)
        code = os.path.join(tmp, "a.cs")
        open(code, "w").write('[assembly: System.Reflection.AssemblyInformationalVersion("%s")] public class A {}' % bundle.FFMPEG)
        subprocess.check_call([CSC, "-nologo", "-target:library", "-out:" + os.path.join(lib, "avutil-60.dll"), code])
        shutil.copy2(signed_by_maker, os.path.join(lib, "maker.exe"))
        res = lambda: {"variant": "", "Scale": 0}
        json.dump({"server_version": bundle.VERSION, "session_settings": {
            "extra": {"new_version_popup": {}},
            "video": {"transcoding_view_resolution": res(), "emulated_headset_view_resolution": res(),
                      "encoder_config": {"rate_control_mode": {}}},
            "headset": {"controllers": {"content": {"hand_tracking_interaction": {}}}}}},
            open(os.path.join(src, "session.json"), "w"))
        sys.argv = ["make-bundle.py", src, "--sign"]
        bundle.main()

        with zipfile.ZipFile(os.path.join(HERE, "dist", "PocketXR-PC-Setup.zip")) as z:
            z.extractall(tmp)
        out = os.path.join(tmp, "PocketXR-PC-Setup")
        for name in ("PocketXrPcHelper.exe", r"alvr_streamer_windows\bin\win64\avutil-60.dll"):
            got = signer(os.path.join(out, name))
            print(name, got)
            assert got.startswith("Valid|") and "Open Source Developer" in got and got.endswith("|True"), got
        got = signer(os.path.join(out, r"alvr_streamer_windows\bin\win64\maker.exe"))
        print("maker.exe", got)
        assert got.startswith("Valid|") and "Open Source Developer" not in got, got
        assert bundle.FFMPEG in open(os.path.join(out, "READ ME.txt"), encoding="utf-8").read()
        print("the signed download is right")


if __name__ == "__main__":
    main()
