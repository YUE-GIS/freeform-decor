"""Build the Freeform Decor LSPosed module APK without Gradle.

Chain: javac (--release 8) -> d8 -> aapt2 link -> add classes.dex -> zipalign -> apksigner.

Usage:  python build.py
Env:    ANDROID_HOME (or ANDROID_SDK_ROOT / ANDROID_SDK)
Output: ffdecor.apk
"""

import glob
import os
import shutil
import subprocess
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
IS_WIN = os.name == "nt"


def find_sdk():
    for key in ("ANDROID_HOME", "ANDROID_SDK_ROOT", "ANDROID_SDK"):
        val = os.environ.get(key)
        if val and os.path.isdir(val):
            return val
    default = (
        os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk")
        if IS_WIN
        else os.path.expanduser("~/Android/Sdk")
    )
    if os.path.isdir(default):
        return default
    sys.exit("Android SDK not found. Set ANDROID_HOME or ANDROID_SDK_ROOT.")


def find_build_tools(sdk):
    preferred = os.path.join(sdk, "build-tools", "34.0.0")
    if os.path.isdir(preferred):
        return preferred
    candidates = sorted(glob.glob(os.path.join(sdk, "build-tools", "*")), reverse=True)
    for c in candidates:
        base = os.path.basename(c)
        try:
            if int(base.split(".")[0]) >= 34:
                return c
        except ValueError:
            pass
    sys.exit("No Android build-tools >= 34 found under %s" % os.path.join(sdk, "build-tools"))


def find_android_jar(sdk):
    preferred = os.path.join(sdk, "platforms", "android-34", "android.jar")
    if os.path.isfile(preferred):
        return preferred
    candidates = sorted(glob.glob(os.path.join(sdk, "platforms", "android-*", "android.jar")), reverse=True)
    for c in candidates:
        name = os.path.basename(os.path.dirname(c))
        try:
            if int(name.split("-")[1]) >= 34:
                return c
        except (IndexError, ValueError):
            pass
    sys.exit("No platforms/android-34+ android.jar found under %s" % sdk)


def run(cmd, shell=False):
    printable = cmd if isinstance(cmd, str) else " ".join(cmd)
    print(">", printable)
    r = subprocess.run(cmd, shell=shell)
    if r.returncode != 0:
        sys.exit("FAILED (%d): %s" % (r.returncode, printable))


def main():
    sdk = find_sdk()
    bt = find_build_tools(sdk)
    aj = find_android_jar(sdk)
    build_dir = os.path.join(HERE, "build")
    out_apk = os.path.join(HERE, "ffdecor.apk")
    ks = os.path.join(HERE, "debug.keystore")

    ext_exe = ".exe" if IS_WIN else ""
    ext_bat = ".bat" if IS_WIN else ""
    aapt2 = os.path.join(bt, "aapt2" + ext_exe)
    zipalign = os.path.join(bt, "zipalign" + ext_exe)
    d8_bin = os.path.join(bt, "d8" + ext_bat)
    apksigner = os.path.join(bt, "apksigner" + ext_bat)

    for tool in (aapt2, zipalign, d8_bin, apksigner):
        if not os.path.isfile(tool):
            sys.exit("missing build tool: %s" % tool)
    if shutil.which("javac") is None:
        sys.exit("javac not on PATH")

    if os.path.isdir(build_dir):
        shutil.rmtree(build_dir)
    classes = os.path.join(build_dir, "classes")
    dexdir = os.path.join(build_dir, "dex")
    os.makedirs(classes)
    os.makedirs(dexdir)

    sources = glob.glob(os.path.join(HERE, "src", "**", "*.java"), recursive=True)
    sources += glob.glob(os.path.join(HERE, "stubs", "**", "*.java"), recursive=True)
    if not sources:
        sys.exit("no sources")

    # Target 8 on purpose: d8 8.2 chokes on NestHost/NestMembers attributes
    # that javac emits for --release 11+.
    run(["javac", "--release", "8", "-nowarn", "-encoding", "UTF-8",
         "-d", classes, "-cp", aj] + sources)

    class_files = [c for c in glob.glob(os.path.join(classes, "**", "*.class"), recursive=True)
                   if os.sep + "com" + os.sep in c]
    if not class_files:
        sys.exit("no module classes to dex")

    if IS_WIN:
        def q(p):
            return '"%s"' % p
        d8_cmd = " ".join([q(d8_bin), "--lib", q(aj), "--min-api", "30",
                           "--output", q(dexdir)] + [q(c) for c in class_files])
        run(d8_cmd, shell=True)
    else:
        run([d8_bin, "--lib", aj, "--min-api", "30", "--output", dexdir] + class_files)

    base = os.path.join(build_dir, "base.apk")
    run([aapt2, "link",
         "-o", base,
         "-I", aj,
         "--manifest", os.path.join(HERE, "AndroidManifest.xml"),
         "-A", os.path.join(HERE, "assets"),
         "--min-sdk-version", "30",
         "--target-sdk-version", "34",
         "--version-code", "2",
         "--version-name", "2.0"])

    dex = os.path.join(dexdir, "classes.dex")
    with zipfile.ZipFile(base, "a") as z:
        z.write(dex, "classes.dex")

    aligned = os.path.join(build_dir, "aligned.apk")
    run([zipalign, "-f", "4", base, aligned])

    if not os.path.isfile(ks):
        run(["keytool", "-genkeypair", "-keystore", ks,
             "-storepass", "android", "-keypass", "android",
             "-alias", "androiddebugkey", "-keyalg", "RSA", "-keysize", "2048",
             "-validity", "10000", "-dname", "CN=Android Debug,O=Android,C=US",
             "-noprompt"])

    if IS_WIN:
        def q(p):
            return '"%s"' % p
        sign_cmd = " ".join([q(apksigner), "sign", "--ks", q(ks),
                             "--ks-pass", "pass:android", "--key-pass", "pass:android",
                             "--out", q(out_apk), q(aligned)])
        run(sign_cmd, shell=True)
    else:
        run([apksigner, "sign", "--ks", ks, "--ks-pass", "pass:android",
             "--key-pass", "pass:android", "--out", out_apk, aligned])

    size = os.path.getsize(out_apk)
    print("\nOK  %s  (%.1f KB)" % (out_apk, size / 1024.0))


if __name__ == "__main__":
    main()
