"""构建 DuoVolume。用法：py build.py

需要 JDK 17 以上：设置环境变量 JAVA_HOME，或者让 javac 在 PATH 里。
第一次运行会从 Maven Central 和 Google Maven 下载依赖（约 256 MB），逐个核对 SHA-1。
"""
import hashlib
import os
import re
import secrets
import shutil
import subprocess
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
DEPS = ROOT / ".deps"
OUT = ROOT / "build"
SIGNING = ROOT / "signing"

CENTRAL = "https://repo1.maven.org/maven2/"
GOOGLE = "https://dl.google.com/android/maven2/"
DEPENDENCIES = {
    "r8-9.6.3.jar":
        (GOOGLE + "com/android/tools/r8/9.6.3/r8-9.6.3.jar", "09090b588cf8f8d2c7dcf3a785db3a9c40d62d5c"),
    "aapt2-9.5.3-windows.jar":
        (GOOGLE + "com/android/tools/build/aapt2/9.5.3-16666295/aapt2-9.5.3-16666295-windows.jar",
         "bae5037fd082378ef76cdb29fa16068973bbce53"),
    "apksig-9.5.3.jar":
        (GOOGLE + "com/android/tools/build/apksig/9.5.3/apksig-9.5.3.jar", "4b5fb2950c949258167c18b868e66d7a6f49ec3a"),
    "annotation-1.9.1.jar":
        (GOOGLE + "androidx/annotation/annotation-jvm/1.9.1/annotation-jvm-1.9.1.jar",
         "b17951747e38bf3986a24431b9ba0d039958aa5f"),
    "libxposed-api-102.0.0.aar":
        (CENTRAL + "io/github/libxposed/api/102.0.0/api-102.0.0.aar", "cfded6d221db78fadd94d90cffaee5417a2e2047"),
    "libxposed-service-102.0.0.aar":
        (CENTRAL + "io/github/libxposed/service/102.0.0/service-102.0.0.aar",
         "d4de2115cd077b554da8cdec510ae5b97d8c31c0"),
    "libxposed-interface-102.0.0.aar":
        (CENTRAL + "io/github/libxposed/interface/102.0.0/interface-102.0.0.aar",
         "963b76bda65cb43787d1f90fdde44bcb08f633ae"),
    "android-all-17.jar":
        (CENTRAL + "org/robolectric/android-all/17-robolectric-16653203/android-all-17-robolectric-16653203.jar",
         "c365808bd605a5c7f9929054e199ca6d32f1eb88"),
}
MIN_SDK = 37
TARGET_SDK = 36
JAVA_VERSION = 17
CLASS_MAJOR = 44 + JAVA_VERSION


def jdk(tool):
    home = os.environ.get("JAVA_HOME")
    found = shutil.which(tool, path=str(Path(home) / "bin")) if home else shutil.which(tool)
    if not found:
        raise SystemExit(f"找不到 {tool}，请设置 JAVA_HOME")
    return found


def run(*command, cwd=None):
    subprocess.run([str(part) for part in command], check=True, cwd=cwd)


def fetch_dependencies():
    DEPS.mkdir(exist_ok=True)
    for name, (url, sha1) in DEPENDENCIES.items():
        target = DEPS / name
        if not target.exists():
            print("下载", url)
            partial = target.with_suffix(".part")
            with urllib.request.urlopen(url) as response, open(partial, "wb") as out:
                shutil.copyfileobj(response, out)
            partial.replace(target)
        with open(target, "rb") as f:
            actual = hashlib.file_digest(f, "sha1").hexdigest()
        if actual != sha1:
            raise SystemExit(f"{name} 的 SHA-1 不对：{actual}")


def prepare_android_jar():
    """android-all 是 Java 21 格式，JDK 17 的编译器不认。编译只看签名，把版本号改低即可。"""
    jar = DEPS / "android-stubs.jar"
    if jar.exists():
        return jar
    print("准备 Android 17 编译用的类")
    partial = jar.with_suffix(".part")
    with zipfile.ZipFile(DEPS / "android-all-17.jar") as source, \
            zipfile.ZipFile(partial, "w", zipfile.ZIP_DEFLATED, compresslevel=1) as out:
        for name in source.namelist():
            if not name.endswith(".class") or name.startswith("java/"):
                continue
            data = bytearray(source.read(name))
            data[6:8] = min(int.from_bytes(data[6:8], "big"), CLASS_MAJOR).to_bytes(2, "big")
            out.writestr(name, bytes(data))
    partial.replace(jar)
    return jar


def extract_library(name):
    jar = OUT / "libs" / f"{name}.jar"
    jar.parent.mkdir(exist_ok=True)
    with zipfile.ZipFile(DEPS / f"libxposed-{name}-102.0.0.aar") as aar:
        jar.write_bytes(aar.read("classes.jar"))
    return jar


def compile_java(output, sources, classpath, *options):
    output.mkdir(parents=True)
    run(jdk("javac"), "-encoding", "UTF-8", "-source", JAVA_VERSION, "-target", JAVA_VERSION, "-nowarn",
        "-Xlint:-options", *options, "-cp", os.pathsep.join(map(str, classpath)), "-d", output, *sources)


def java_files(folder):
    return sorted(folder.rglob("*.java"))


def link_resources(version_code, version_name):
    """aapt2 打不开含中文的路径，所以在项目目录里运行，只传相对路径。"""
    with zipfile.ZipFile(DEPS / "aapt2-9.5.3-windows.jar") as jar:
        aapt2 = Path(jar.extract("aapt2.exe", OUT))
    framework = OUT / "framework-res.apk"
    with zipfile.ZipFile(DEPS / "android-all-17.jar") as source, zipfile.ZipFile(framework, "w") as out:
        for name in ("AndroidManifest.xml", "resources.arsc"):
            out.writestr(name, source.read(name))
    out = OUT.relative_to(ROOT)
    run(aapt2, "compile", "--dir", "res", "-o", out / "res.zip", cwd=ROOT)
    run(aapt2, "link", "-I", out / framework.name, "--manifest", "AndroidManifest.xml",
        "--min-sdk-version", MIN_SDK, "--target-sdk-version", TARGET_SDK,
        "--version-code", version_code, "--version-name", version_name,
        "--java", out / "gen", "-o", out / "resources.apk", out / "res.zip", cwd=ROOT)


def signing_key():
    store, password = SIGNING / "duovolume.p12", SIGNING / "password.txt"
    if not store.exists():
        SIGNING.mkdir(exist_ok=True)
        password.write_text(secrets.token_urlsafe(24), encoding="ascii")
        run(jdk("keytool"), "-genkeypair", "-keystore", store, "-storetype", "PKCS12", "-alias", "duovolume",
            "-keyalg", "EC", "-groupname", "secp256r1", "-validity", 36500, "-dname", "CN=DuoVolume",
            "-storepass:file", password)
    return store, password


def main():
    version = (ROOT / "src/com/duovolume/fold/Version.java").read_text(encoding="utf-8")
    code = re.search(r"CODE = (\d+)", version)[1]
    name = re.search(r'NAME = "([^"]+)"', version)[1]

    shutil.rmtree(OUT, ignore_errors=True)
    OUT.mkdir()
    fetch_dependencies()
    android = prepare_android_jar()
    api, service, interface = map(extract_library, ("api", "service", "interface"))
    annotation = DEPS / "annotation-1.9.1.jar"

    link_resources(code, name)
    classes = OUT / "classes"
    compile_java(classes, java_files(ROOT / "src") + java_files(OUT / "gen"),
                 [android, api, service, interface, annotation], "-Xlint:deprecation")

    tests = OUT / "test-classes"
    compile_java(tests, java_files(ROOT / "test"), [classes, android])
    run(jdk("java"), "-Dstdout.encoding=UTF-8", "-ea", "-cp", os.pathsep.join(map(str, (tests, classes, android))),
        "com.duovolume.fold.core.CoreTest")

    # api 由框架在运行时提供，打进安装包会被 Vector 拒绝加载。
    dex = OUT / "dex"
    dex.mkdir()
    run(jdk("java"), "-cp", DEPS / "r8-9.6.3.jar", "com.android.tools.r8.D8", "--release", "--min-api", MIN_SDK,
        "--lib", DEPS / "android-all-17.jar", "--classpath", api, "--classpath", annotation,
        "--output", dex, service, interface, *sorted(classes.rglob("*.class")))

    unsigned = OUT / "unsigned.apk"
    shutil.copyfile(OUT / "resources.apk", unsigned)
    with zipfile.ZipFile(unsigned, "a", zipfile.ZIP_DEFLATED) as apk:
        apk.write(dex / "classes.dex", "classes.dex")
        for file in sorted((ROOT / "xposed").iterdir()):
            apk.write(file, f"META-INF/xposed/{file.name}")

    store, password = signing_key()
    result = ROOT / f"DuoVolume-{name}.apk"
    run(jdk("java"), "-Dstdout.encoding=UTF-8", "-cp", DEPS / "apksig-9.5.3.jar", ROOT / "tools/SignApk.java",
        unsigned, result, store, password, MIN_SDK)
    print(f"完成：{result}（{result.stat().st_size // 1024} KB）")


if __name__ == "__main__":
    main()
