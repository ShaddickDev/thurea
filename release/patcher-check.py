#!/usr/bin/env python3
"""Do today's Morphe and ReVanced releases still work with how Thurea patches YouTube and Twitch?

    release/patcher-check.py            # needs network; run daily by .github/workflows/patcher-check.yml

Phones patch YouTube, YouTube Music and Twitch by themselves with the newest patches, driving a
patcher that belongs to someone else. When a release changes something Thurea relies on, phones
fall back to the last versions that worked (android/src/com/thurea/guard/Builds.java), so nothing
breaks at once, but Thurea needs a fix. This finds out the day it happens. It checks, as the
phone does:

- the release answers and download addresses are what Thurea reads;
- the patches and the Managers (which carry the patchers) are signed with the keys Thurea pins;
- the patcher in each Manager still has every class and method Thurea calls, with arguments it
  can fill in (Patcher.java, Rv.call and Rv.make; Morphe.java);
- the versions built into Thurea as a fallback (upkeep.rs) can still be downloaded.

It doesn't patch anything, and APKMirror (where the apps come from) isn't checked: it turns
away servers. Nothing downloaded is run. Exit status 1 if anything Thurea needs is gone.
"""
import hashlib
import json
import os
import re
import struct
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "crates/thurea-android/src")

FILE, STR = "Ljava/io/File;", "Ljava/lang/String;"
SET = ("Ljava/util/Set;", "Ljava/util/Collection;", "Ljava/lang/Iterable;")
ANY = None      # an object of the patcher's own: any class will do
MARK = "Lkotlin/jvm/internal/DefaultConstructorMarker;"


def fn(n):
    return f"Lkotlin/jvm/functions/Function{n};"


# What Thurea calls: (class, method, argument types). "new" is a constructor (Rv.make).
# Keep in step with the calls in Patcher.java and Morphe.java.
COMMON = [
    ("kotlin.Unit", "INSTANCE", None),
    ("com.android.apksig.ApkVerifier$Builder", "new", [FILE]),
    ("com.android.apksig.ApkVerifier$Builder", "build", []),
    ("com.android.apksig.ApkVerifier", "verify", []),
    ("com.android.apksig.ApkVerifier$Result", "isVerified", []),
    ("com.android.apksig.ApkVerifier$Result", "getSignerCertificates", []),
]
MORPHE = COMMON + [
    ("app.morphe.patcher.patch.PatchKt", "loadPatchesFromDex", [SET, FILE]),
    ("app.morphe.patcher.patch.Patch", "getDefault", []),
    ("app.morphe.patcher.patch.Patch", "getName", []),
    ("app.morphe.patcher.patch.Patch", "getCompatibility", []),
    ("app.morphe.patcher.patch.Compatibility", "getPackageName", []),
    ("app.morphe.patcher.patch.Compatibility", "getTargets", []),
    ("app.morphe.patcher.patch.AppTarget", "getVersion", []),
    ("app.morphe.patcher.patch.AppTarget", "isExperimental", []),
    ("app.morphe.patcher.resource.CpuArchitecture", "getArch", []),
    ("app.morphe.patcher.PatcherConfig", "new", [FILE, FILE, SET, FILE]),
    ("app.morphe.patcher.Patcher", "new", ["Lapp/morphe/patcher/PatcherConfig;"]),
    ("app.morphe.patcher.Patcher", "plusAssign", [SET]),
    ("app.morphe.patcher.Patcher", "invoke", [fn(1)]),
    ("app.morphe.patcher.Patcher", "get", []),
    ("app.morphe.patcher.Patcher", "close", []),
    ("app.morphe.patcher.patch.PatchResult", "getException", []),
    ("app.morphe.patcher.patch.PatchResult", "getPatch", []),
    ("app.morphe.patcher.apk.ApkUtils", "INSTANCE", None),
    ("app.morphe.patcher.apk.ApkUtils", "applyTo", [ANY, FILE]),
    ("app.morphe.patcher.apk.ApkUtils$KeyStoreDetails", "new", [FILE, STR, STR, STR]),
    ("app.morphe.patcher.apk.ApkUtils", "signApk", [FILE, FILE, STR, ANY]),
    ("kotlin.coroutines.EmptyCoroutineContext", "INSTANCE", None),
    ("kotlin.coroutines.intrinsics.CoroutineSingletons", "COROUTINE_SUSPENDED", None),
    ("kotlin.coroutines.Continuation", "resumeWith", [ANY]),
    ("kotlinx.coroutines.flow.FlowCollector", "emit", [ANY, "Lkotlin/coroutines/Continuation;"]),
    ("kotlinx.coroutines.flow.Flow", "collect", ["Lkotlinx/coroutines/flow/FlowCollector;", "Lkotlin/coroutines/Continuation;"]),
]
REVANCED = COMMON + [
    ("app.revanced.patcher.patch.Patch_androidKt", "loadPatches", ["[" + FILE, fn(2)]),
    ("app.revanced.patcher.patch.Patch", "getUse", []),
    ("app.revanced.patcher.patch.Patch", "getName", []),
    ("app.revanced.patcher.patch.Patch", "getCompatiblePackages", []),
    ("kotlin.Pair", "getFirst", []),
    ("kotlin.Pair", "getSecond", []),
    ("app.revanced.patcher.PatchingKt", "patcher", [FILE, FILE, FILE, STR, fn(2)]),
    ("app.revanced.patcher.patch.PatchResult", "getException", []),
    ("app.revanced.patcher.patch.PatchResult", "getPatch", []),
    ("app.revanced.library.ApkUtils", "INSTANCE", None),
    ("app.revanced.library.ApkUtils", "applyTo", [ANY, FILE]),
    ("app.revanced.library.ApkUtils$KeyStoreDetails", "new", [FILE, STR, STR, STR]),
    ("app.revanced.library.ApkUtils", "signApk", [FILE, FILE, STR, ANY]),
]


# ── Reading Android's compiled code (dex) ──

def dex(b):
    """{class: (methods [(name, argument types)], static and instance field names, superclass, interfaces)}."""
    def u(o): return struct.unpack_from("<I", b, o)[0]
    def h(o): return struct.unpack_from("<H", b, o)[0]

    def uleb(o):
        r = s = 0
        while True:
            x = b[o]; o += 1; r |= (x & 127) << s; s += 7
            if x < 128:
                return r, o

    _, strings, _, types, _, protos, _, fields, _, methods, count, classes = [u(0x38 + 4 * i) for i in range(12)]

    def string(i):
        _, o = uleb(u(strings + 4 * i))
        return b[o:b.index(0, o)].decode("utf8", "replace")

    def typ(i): return string(u(types + 4 * i))

    def listed(o): return [typ(h(o + 4 + 2 * k)) for k in range(u(o))] if o else []

    out = {}
    for i in range(count):
        o = classes + 32 * i
        name, sup, data = typ(u(o)), u(o + 8), u(o + 24)
        ms, fs = [], []
        if data:
            sizes = []
            for _ in range(4):
                x, data = uleb(data); sizes.append(x)
            for n in sizes[:2]:
                k = 0
                for _ in range(n):
                    x, data = uleb(data); k += x; _, data = uleb(data)
                    fs.append(string(u(fields + 8 * k + 4)))
            for n in sizes[2:]:
                k = 0
                for _ in range(n):
                    x, data = uleb(data); k += x; _, data = uleb(data); _, data = uleb(data)
                    q = methods + 8 * k
                    ms.append((string(u(q + 4)), listed(u(protos + 12 * h(q + 2) + 8))))
        out[name] = (ms, fs, typ(sup) if sup != 0xffffffff else None, listed(u(o + 12)))
    return out


def classes(apk):
    out = {}
    with zipfile.ZipFile(apk) as z:
        for n in z.namelist():
            if re.fullmatch(r"classes\d*\.dex", n):
                out.update(dex(z.read(n)))
    return out


def fits(param, arg):
    if arg is ANY:
        return param[0] == "L"
    return param == "Ljava/lang/Object;" or param in (arg if isinstance(arg, tuple) else (arg,))


def takes(params, args):
    return len(params) == len(args) and all(fits(p, a) for p, a in zip(params, args))


def defaults(params, start, args):
    """As Rv.defaults: can Kotlin's default-arguments twin be filled with `args`, in order?"""
    n, masks = len(params) - 1 - start, 1
    while n - masks > 32 * masks:
        masks += 1
    n -= masks
    if n < len(args) or any(p != "I" for p in params[start + n:start + n + masks]):
        return False
    left = list(args)
    for p in params[start:start + n]:
        if left and fits(p, left[0]):
            left.pop(0)
    return not left


def has(code, cls, name, args):
    """Can Thurea make this call? As Rv.call and Rv.make decide it."""
    want = "L" + cls.replace(".", "/") + ";"
    if want not in code:
        return False
    if args is None:
        return name in code[want][1]
    todo, seen = [want], []
    while todo:         # the class, what it extends and what it implements
        c = todo.pop(0)
        if c in code and c not in seen:
            seen.append(c)
            if name != "new":
                todo += [x for x in [code[c][2], *code[c][3]] if x]
    for c in seen:
        for m, params in code[c][0]:
            if name == "new":
                if m == "<init>" and (takes(params, args) or params[-1:] == [MARK] and defaults(params, 0, args)):
                    return True
            elif m == name and takes(params, args):
                return True
            elif m == name + "$default" and (defaults(params, 0, args) or params[:1] == [c] and defaults(params, 1, args)):
                return True
    return False


# ── Signatures ──

def apk_certs(path):
    """SHA-256s of the certificates in an APK's v2/v3 signing block (what's in it; Android and apksig verify it)."""
    with open(path, "rb") as f:
        b = f.read()
    central = struct.unpack_from("<I", b, b.rindex(b"PK\x05\x06") + 16)[0]
    if b[central - 16:central] != b"APK Sig Block 42":
        return set()
    size = struct.unpack_from("<Q", b, central - 24)[0]
    o, end, certs = central - size, central - 24, set()

    def part(d, o):
        n = struct.unpack_from("<I", d, o)[0]
        return d[o + 4:o + 4 + n], o + 4 + n

    while o < end:
        n, ident = struct.unpack_from("<QI", b, o)
        if ident in (0x7109871a, 0xf05368c0, 0x1b93ad61):
            signers, _ = part(b, o + 12)
            at = 0
            while at < len(signers):
                signer, at = part(signers, at)
                data, _ = part(signer, 0)
                _, k = part(data, 0)            # the digests
                listed, _ = part(data, k)
                cert, _ = part(listed, 0)
                certs.add(hashlib.sha256(cert).hexdigest())
        o += 8 + n
    return certs


def pgp(path, sig, keys, primary):
    """Is `path` signed by ReVanced's pinned key (or a subkey of it)?"""
    with tempfile.TemporaryDirectory() as home:
        gpg = ["gpg", "--homedir", home, "--batch", "--no-tty", "--no-autostart"]
        for k in keys:
            subprocess.run(gpg + ["--import"], input=k.encode(), capture_output=True)
        r = subprocess.run(gpg + ["--status-fd", "1", "--verify", sig, path], capture_output=True, text=True)
        return any(l.startswith("[GNUPG:] VALIDSIG") and l.split()[-1] == primary for l in r.stdout.splitlines())


# ── The check ──

def pinned(name, file):
    """A constant from the Android core, so this can't fall out of step with it."""
    with open(os.path.join(SRC, file)) as f:
        return re.search(rf'const {name}: [^=]+= (?:&\[)?"([^"]+)"', f.read()).group(1)


def get(url, into=None):
    req = urllib.request.Request(url, headers={"User-Agent": "patcher-check"})
    for tries in range(3):
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                if into is None:
                    return r.read().decode()
                with open(into, "wb") as f:
                    while chunk := r.read(1 << 20):
                        f.write(chunk)
                return into
        except urllib.error.HTTPError as e:
            if e.code < 500 and e.code != 429 or tries == 2:
                raise
        except OSError:
            if tries == 2:
                raise


def there(url):
    try:
        with urllib.request.urlopen(urllib.request.Request(url, method="HEAD", headers={"User-Agent": "patcher-check"}), timeout=60):
            return True
    except urllib.error.HTTPError:
        return False


def github_newest(repo):
    """The newest plain version tag."""
    r = subprocess.run(["git", "ls-remote", "--tags", "--refs", f"https://github.com/{repo}"], capture_output=True, text=True, timeout=60, check=True)
    tags = re.findall(r"refs/tags/v(\d+(?:\.\d+)+)$", r.stdout, re.M)
    return max(tags, key=lambda t: [int(n) for n in t.split(".")])


class Check:
    def __init__(self):
        self.bad = []

    def ok(self, what, fine, why=""):
        print(("  ok   " if fine else "  FAIL ") + what + ("" if fine or not why else f": {why}"))
        if not fine:
            self.bad.append(what)
        return fine

    def version(self, what, url, repo):
        """The newest version and the API's answer, as the phone asks for it; if the API is down, from GitHub."""
        try:
            answer = json.loads(get(url))
            v = str(answer.get("version", "")).removeprefix("v")
            self.ok(f"{url} answers {v}", bool(re.fullmatch(r"\d+(\.\d+)+", v)), "no plain version in the answer")
            return v, answer
        except (OSError, ValueError) as e:
            print(f"  warn {url}: {e}")
        return github_newest(repo) if repo else "", {}

    def api(self, apk, calls, what):
        code = classes(apk)
        missing = [f"{c}.{m}" for c, m, a in calls if not has(code, c, m, a)]
        self.ok(f"{what} has all {len(calls)} calls Thurea makes", not missing, ", ".join(missing))


def main():
    c = Check()
    with tempfile.TemporaryDirectory() as d:
        print("Morphe (YouTube, YouTube Music)")
        api = "https://api.morphe.software/v2/"
        patches, answer = c.version("patches", api + "patches", "MorpheApp/morphe-patches")
        manager, managers = c.version("manager", api + "manager", "MorpheApp/morphe-manager")
        url = f"{pinned('PATCHES_DOWNLOADS', 'morphe.rs')}v{patches}/patches-{patches}.mpp"
        if answer:
            c.ok("the patches download from their GitHub release", answer.get("download_url") == url, str(answer.get("download_url")))
        mpp = get(url, os.path.join(d, "p.mpp"))
        with zipfile.ZipFile(mpp) as z:
            comment = z.comment.decode("utf8", "replace").split()
        with zipfile.ZipFile(mpp) as z:     # the MicroG apps made with these patches sign in through
            uses = b"".join(z.read(n) for n in z.namelist() if re.search(r"/shared/misc/gms/\w*SupportPatchKt\.class$", n))
        name = re.search(r'String MICROG = "([^"]+)"', open(os.path.join(ROOT, "android/src/com/thurea/guard/Pins.java")).read()).group(1)
        c.ok(f"patches {patches} sign in through {name}", name.encode() in uses)
        c.ok(f"patches {patches} carry Morphe's key", comment[:2] == ["MorpheSig1", pinned("MORPHE_KEY", "morphe.rs")], " ".join(comment[:2]))
        base = pinned("MANAGER_DOWNLOADS", "morphe.rs")
        url = f"{base}v{manager}/morphe-manager-{manager}.apk"
        if managers:
            c.ok("Manager downloads from its GitHub release", managers.get("download_url") == url, str(managers.get("download_url")))
        apk = get(url, os.path.join(d, "m.apk"))
        c.ok(f"Manager {manager} is signed with the pinned certificate", pinned("MANAGER_CERTS", "morphe.rs") in apk_certs(apk))
        c.api(apk, MORPHE, f"the patcher in Manager {manager}")
        old, older = pinned("MORPHE_PATCHES", "upkeep.rs"), pinned("MORPHE_MANAGER", "upkeep.rs")
        c.ok(f"built-in fallback (patches {old}, Manager {older}) downloads",
             there(f"{pinned('PATCHES_DOWNLOADS', 'morphe.rs')}v{old}/patches-{old}.mpp") and there(f"{base}v{older}/morphe-manager-{older}.apk"))

        # MicroG-RE: as morphe.rs, microg_release. Its repository has changed its name before.
        source = open(os.path.join(ROOT, "android/src/com/thurea/guard/Morphe.java")).read()
        url = re.search(r'MICROG_RELEASES = "([^"]+)"', source).group(1) + "/latest"
        try:
            r = json.loads(get(url))
        except (OSError, ValueError) as e:
            print(f"  warn {url}: {e}")
        else:
            tag = str(r.get("tag_name", ""))
            files = [a["browser_download_url"] for a in r.get("assets", [])]
            wanted = [u for u in files if re.fullmatch(rf"https://github\.com/MorpheApp/[^/]+/releases/download/{re.escape(tag)}/microg-{re.escape(tag.removeprefix('v'))}(-icon-arm64-v8a)?\.apk", u)]
            if c.ok(f"MicroG-RE {tag} has an APK Thurea knows", bool(wanted), " ".join(files) or "no files"):
                apk = get(wanted[0], os.path.join(d, "g.apk"))
                pins = open(os.path.join(ROOT, "android/src/com/thurea/guard/Pins.java")).read()
                pin = re.search(r'MICROG_CERT = "([^"]+)"', pins).group(1)
                name = re.search(r'String MICROG = "([^"]+)"', pins).group(1)
                with zipfile.ZipFile(apk) as z:
                    manifest = z.read("AndroidManifest.xml")
                c.ok(f"MicroG-RE {tag} is still the app {name}", name.encode("utf-16le") in manifest or name.encode() in manifest)
                c.ok(f"MicroG-RE {tag} is signed with the pinned certificate", pin in apk_certs(apk))

        print("ReVanced (Twitch)")
        api = pinned("API", "twitch.rs")
        primary = pinned("REVANCED_PRIMARY", "twitch.rs")
        with open(os.path.join(SRC, "../keys/revanced-patches.asc")) as f:
            keys = [f.read()]
        try:
            keys.append(json.loads(get(api + "patches/keys"))["patches_public_key"])
        except (OSError, ValueError, KeyError) as e:
            print(f"  warn {api}patches/keys: {e}")
        patches, answer = c.version("patches", api + "patches", None)
        if answer and c.ok("the patches download from ReVanced's API", all(str(answer.get(k, "")).startswith(api) for k in ("download_url", "signature_download_url"))):
            rvp = get(answer["download_url"], os.path.join(d, "p.rvp"))
            sig = get(answer["signature_download_url"], os.path.join(d, "p.asc"))
            c.ok(f"patches {patches} are signed with ReVanced's key", pgp(rvp, sig, keys, primary))
        manager, answer = c.version("manager", api + "manager", "ReVanced/revanced-manager")
        base = pinned("MANAGER_DOWNLOADS", "twitch.rs")
        url = f"{base}v{manager}/revanced-manager-{manager}.apk"
        if answer:
            c.ok("Manager downloads from its GitHub release", answer.get("download_url") == url, str(answer.get("download_url")))
        apk = get(url, os.path.join(d, "r.apk"))
        c.ok(f"Manager {manager} is signed with ReVanced's key", pgp(apk, get(url + ".asc", os.path.join(d, "r.asc")), keys, primary))
        c.ok(f"Manager {manager} is signed with the pinned certificate", pinned("MANAGER_CERTS", "twitch.rs") in apk_certs(apk))
        c.api(apk, REVANCED, f"the patcher in Manager {manager}")
        old = pinned("REVANCED_MANAGER", "upkeep.rs")
        c.ok(f"built-in fallback (Manager {old}) downloads", there(f"{base}v{old}/revanced-manager-{old}.apk"))

    if c.bad:
        print(f"\n{len(c.bad)} problem(s): phones keep their current apps and the last versions that worked, but Thurea needs an update.")
        return 1
    print("\nThurea can patch with today's releases.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
