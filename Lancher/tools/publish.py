"""Builds the next version of the app and puts it on GitHub, where the app in the car finds it.

    python -X utf8 Lancher/tools/publish.py            build only, into dist/
    python -X utf8 Lancher/tools/publish.py --upload   the same, then make the release public

The repository is public: the app is under the AGPL, so its source goes up with each version. The folder design/ stays here.
The number in version.txt goes up by one with every build made here.
"""
import hashlib, json, os, re, shutil, subprocess, sys, zipfile
from pathlib import Path

REPO = "sugus888/carhome-updates"
ROOT = Path(__file__).resolve().parents[2]
APK = ROOT / "OpenHeadunit/app/build/outputs/apk/github/debug/app.carhome_4.2.2_debug.apk"
SDK = Path(os.environ.get("ANDROID_HOME", "D:/Android"))


def tool(name):
    found = sorted((SDK / "build-tools").glob(f"*/{name}*"))
    if not found:
        sys.exit(f"{name} is not in {SDK}")
    return str(found[-1])


def signer(apk):
    out = subprocess.run([tool("apksigner"), "verify", "--print-certs", str(apk)], capture_output=True, text=True, check=True).stdout
    return re.search(r"SHA-256 digest: (\w+)", out)[1]


def git(where, *args):
    return subprocess.run(["git", "-C", str(where), *args], check=True, capture_output=True, encoding="utf-8").stdout.strip()


def push_source(dist, version):
    """Puts the files that this version was built from in the public repository, under the version's tag."""
    out = dist / "source"
    if not (out / ".git").exists():
        subprocess.run(["gh", "repo", "clone", REPO, str(out)], check=True)
        who = json.loads(subprocess.run(["gh", "api", "user"], capture_output=True, encoding="utf-8", check=True).stdout)
        git(out, "config", "user.name", who["login"])
        git(out, "config", "user.email", f"{who['id']}+{who['login']}@users.noreply.github.com")
        git(out, "config", "core.autocrlf", "false")
    for old in out.iterdir():
        if old.name != ".git":
            shutil.rmtree(old) if old.is_dir() else old.unlink()
    left_out = {"build", ".gradle", ".kotlin", ".idea", ".git", "__pycache__", "local.properties"}
    shutil.copytree(ROOT / "Lancher", out / "Lancher", ignore=lambda _, names: left_out & set(names) | {n for n in names if n.endswith((".keystore", ".jks"))})
    receiver = ROOT / "OpenHeadunit"
    for name in set(git(receiver, "-c", "core.quotepath=false", "ls-files", "--cached", "--others", "--exclude-standard").splitlines()):
        if (receiver / name).is_file() and not name.startswith(".github/"):
            (out / "OpenHeadunit" / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(receiver / name, out / "OpenHeadunit" / name)
    shutil.copyfile(receiver / "LICENSE", out / "LICENSE")
    shutil.copyfile(ROOT / "Lancher/tools/README_public.md", out / "README.md")
    shutil.copyfile(ROOT / "version.txt", out / "version.txt")
    git(out, "add", "-A", "-f")
    git(out, "commit", "-m", f"Car Home {version}\n\nCo-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>")
    git(out, "branch", "-M", "main")
    git(out, "tag", f"v{version}")
    git(out, "push", "-u", "origin", "main", f"v{version}")


def main():
    upload = "--upload" in sys.argv
    if upload and subprocess.run(["gh", "repo", "view", REPO], capture_output=True).returncode:
        sys.exit(f"No repository {REPO}")
    number = ROOT / "version.txt"
    before = number.read_text()
    version = int(before) + 1
    number.write_text(f"{version}\n")
    try:
        gradle = ROOT / "Lancher" / ("gradlew.bat" if os.name == "nt" else "gradlew")
        subprocess.run([str(gradle), "-p", ".", ":app:assembleGithubDebug", "--console=plain", "-q"], cwd=ROOT / "OpenHeadunit", check=True)
        badging = subprocess.run([tool("aapt2"), "dump", "badging", str(APK)], capture_output=True, encoding="utf-8", check=True).stdout
        assert f"name='app.carhome' versionCode='{version}'" in badging, badging[:200]
        # Pictures of others, for one's own box only
        with zipfile.ZipFile(APK) as z:
            assert not [n for n in z.namelist() if n.startswith("assets/provinces/") or n == "assets/plate.txt"], "Built with private files"
        # Android refuses an update with another key, and the only cure is to remove the app and its trips
        dist = ROOT / "dist"
        dist.mkdir(exist_ok=True)
        key, mine = dist / "signer.txt", signer(APK)
        if key.exists() and key.read_text().strip() != mine:
            sys.exit("Signed with another key than the versions before")
        key.write_text(mine)
    except BaseException:
        number.write_text(before)
        raise
    out = dist / "CarHome.apk"
    shutil.copyfile(APK, out)
    about = {"version": version, "size": out.stat().st_size, "sha256": hashlib.sha256(out.read_bytes()).hexdigest()}
    (dist / "latest.json").write_text(json.dumps(about))
    print(about)
    if upload:
        push_source(dist, version)
        # Both files go up before the release counts as the latest one
        subprocess.run(["gh", "release", "create", f"v{version}", str(out), str(dist / "latest.json"),
                        "--repo", REPO, "--title", f"Car Home {version}", "--notes", f"Source: tag v{version}", "--verify-tag", "--latest"], check=True)


main()
