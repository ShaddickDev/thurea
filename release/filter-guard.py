#!/usr/bin/env python3
"""Fail if a change loosens Thurea's filtering, on any account.

    release/filter-guard.py BASE [HEAD]      compare two commits (HEAD defaults to HEAD)

Thurea's filtering only ever gets stricter. Between BASE and HEAD this fails when

  * an entry leaves a block list: a blocked site, a porn word, a context or hint word, an
    in-word or starting porn word, a word combination, or an extension block rule, or
  * an entry joins an allowance: the adult-services sites and words that adults' accounts let
    through, the identity-verification sites that are never blocked, the safe phrases and words
    that are taken out of a search before it is read, an extension allow rule, or the sites
    policy/update-lists.sh keeps off the porn list.

The one exception: new SFW "<word>porn" compounds (foodporn, unixporn, Reddit's SFW Porn
Network) may join SAFE_PORN. They are listed in the output so the owner sees them.

This is the backstop for AGENTS.md's rule, run by .github/workflows/filter-guard.yml on every
pull request and push to master and by the release before anything is built or signed. CI runs
the copy of this script from BASE, so a change can't loosen the lists and the check together.
Only the owner changes it (.github/CODEOWNERS).
"""
import json
import re
import subprocess
import sys


def show(rev, path):
    r = subprocess.run(["git", "show", f"{rev}:{path}"], capture_output=True, text=True)
    return r.stdout if r.returncode == 0 else None


def lines(text):
    out = set()
    for l in (text or "").splitlines():
        l = l.split("#", 1)[0].strip().lower()
        if l:
            out.add(l)
    return out


def js_list(text, name):
    """Words of `const NAME = list("a|b|" + "c|d")` in a JS file (comments between the parts are fine)."""
    m = re.search(rf"const {re.escape(name)} = (?:new Set\()?list\(", text or "")
    if not m:
        return None
    return split_strings(text, m.end(), ")")


def rs_list(text, name):
    """Words of `const NAME: &str = concat!("a|b|", "c|d");` or `const NAME: &str = "a|b";`."""
    m = re.search(rf"const {re.escape(name)}: &str = (concat!\()?", text or "")
    if not m:
        return None
    return split_strings(text, m.end(), ";")


def split_strings(text, start, end):
    """Every "..." string from `start` up to the first `end` outside a string or comment, joined."""
    i, parts = start, []
    while i < len(text):
        c = text[i]
        if c == '"':
            j = text.index('"', i + 1)
            parts.append(text[i + 1:j])
            i = j + 1
        elif text.startswith("//", i):
            i = text.index("\n", i)
        elif c == end:
            break
        else:
            i += 1
    return {re.sub(r"[\s-]+", " ", w.strip().lower()) for w in "".join(parts).split("|") if w.strip()}


def js_combos(text):
    m = re.search(r"const COMBOS = \[(.*?)\n  \];", text or "", re.S)
    if not m:
        return None
    out = set()
    for a, b in re.findall(r'\[list\("([^"]*)"\), list\("([^"]*)"\)\]', m.group(1)):
        out |= {f"{x}+{y}" for x in a.split("|") for y in b.split("|")}
    return out


def rs_combos(text):
    m = re.search(r"const COMBOS: &\[\(&str, &str\)\] = &\[(.*?)\];", text or "", re.S)
    if not m:
        return None
    out = set()
    for a, b in re.findall(r'\("([^"]*)", "([^"]*)"\)', m.group(1)):
        out |= {f"{x}+{y}" for x in a.split("|") for y in b.split("|")}
    return out


def js_domains(text):
    m = re.search(r"const domains = \[(.*?)\];", text or "", re.S)
    return {d.lower() for d in re.findall(r'"([^"]+)"', m.group(1))} if m else None


def rules(text, allow):
    """Extension rules (declarativeNetRequest JSON): allow rules, or every other (blocking) rule."""
    try:
        data = json.loads(text) if text and text.strip() else []
    except ValueError:
        return None
    out = set()
    for r in data if isinstance(data, list) else []:
        kind = (r.get("action") or {}).get("type", "")
        if (kind in ("allow", "allowAllRequests")) == allow:
            act = dict(r.get("action") or {})
            out.add(json.dumps({"action": act, "condition": r.get("condition")}, sort_keys=True))
    return out


def never_sites(text):
    m = re.search(r'never = re\.compile\(r"(.*?)"\)', text or "")
    if not m:
        return None
    inner = re.search(r"\(\^\|\\\.\)\((.*)\)\$", m.group(1))
    return set(inner.group(1).split("|")) if inner else {m.group(1)}


AW, RS = "extension/adult-words.js", "crates/thurea-core/src/words.rs"
# (label, file, reader). A list's file can be missing on BASE (a new list) but not on HEAD.
BLOCKED = [
    ("blocked sites (policy/blocklist.txt)", "policy/blocklist.txt", lines),
    ("porn sites (extension/filters/porn-domains.txt)", "extension/filters/porn-domains.txt", lines),
    ("porn words (adult-words.js)", AW, lambda t: js_list(t, "porn")),
    ("context words (adult-words.js)", AW, lambda t: js_list(t, "pair")),
    ("hint words (adult-words.js)", AW, lambda t: js_list(t, "hints")),
    ("topic words (adult-words.js)", AW, lambda t: js_list(t, "topic")),
    ("in-word porn (adult-words.js STRONG_IN)", AW, lambda t: js_list(t, "STRONG_IN")),
    ("starting porn (adult-words.js STRONG_START)", AW, lambda t: js_list(t, "STRONG_START")),
    ("combinations (adult-words.js COMBOS)", AW, js_combos),
    ("obscenity porn words (adult-words.js OB_PORN)", AW, lambda t: js_list(t, "OB_PORN")),
    ("obscenity context words (adult-words.js OB_PAIR)", AW, lambda t: js_list(t, "OB_PAIR")),
    ("obscenity topic words (adult-words.js OB_TOPIC)", AW, lambda t: js_list(t, "OB_TOPIC")),
    ("porn words (words.rs PORN)", RS, lambda t: rs_list(t, "PORN")),
    ("context words (words.rs PAIR)", RS, lambda t: rs_list(t, "PAIR")),
    ("hint words (words.rs HINTS)", RS, lambda t: rs_list(t, "HINTS")),
    ("topic words (words.rs TOPIC)", RS, lambda t: rs_list(t, "TOPIC")),
    ("in-word porn (words.rs STRONG_IN)", RS, lambda t: rs_list(t, "STRONG_IN")),
    ("starting porn (words.rs STRONG_START)", RS, lambda t: rs_list(t, "STRONG_START")),
    ("combinations (words.rs COMBOS)", RS, rs_combos),
    ("extension block rules (rules.json)", "extension/rules.json", lambda t: rules(t, False)),
    ("extension block rules (porn-rules.json)", "extension/porn-rules.json", lambda t: rules(t, False)),
]
ALLOWED = [
    ("adult-services sites (policy/adult-services.txt)", "policy/adult-services.txt", lines),
    ("adult-services sites (adult-services.js)", "extension/adult-services.js", js_domains),
    ("adult-services words (adult-words.js)", AW, lambda t: js_list(t, "services")),
    ("adult-services words (words.rs SERVICES)", RS, lambda t: rs_list(t, "SERVICES")),
    ("never-blocked verification sites (policy/identity-verification.txt)", "policy/identity-verification.txt", lines),
    ("never-blocked verification sites (identity-verification.js)", "extension/identity-verification.js", js_domains),
    ("safe phrases (adult-words.js SAFE_PHRASES)", AW, lambda t: js_list(t, "SAFE_PHRASES")),
    ("safe words (adult-words.js SAFE_WORDS)", AW, lambda t: js_list(t, "SAFE_WORDS")),
    ("safe phrases (words.rs SAFE_PHRASES)", RS, lambda t: rs_list(t, "SAFE_PHRASES")),
    ("safe words (words.rs SAFE_WORDS)", RS, lambda t: rs_list(t, "SAFE_WORDS")),
    ("extension allow rules (rules.json)", "extension/rules.json", lambda t: rules(t, True)),
    ("extension allow rules (porn-rules.json)", "extension/porn-rules.json", lambda t: rules(t, True)),
    ("sites kept off the porn list (update-lists.sh)", "policy/update-lists.sh", never_sites),
]
# The one allowance that may grow: SFW "<word>porn" compounds. Shown, never failed.
COMPOUNDS = [
    ("SFW <word>porn compounds (adult-words.js SAFE_PORN)", AW, lambda t: js_list(t, "SAFE_PORN")),
    ("SFW <word>porn compounds (words.rs SAFE_PORN)", RS, lambda t: rs_list(t, "SAFE_PORN")),
]


def main():
    if len(sys.argv) not in (2, 3):
        sys.exit(__doc__)
    base, head = sys.argv[1], sys.argv[2] if len(sys.argv) == 3 else "HEAD"
    problems, notes = [], []

    def read(rev, path, fn):
        text = show(rev, path)
        return None if text is None else fn(text)

    checks = [("blocked", *c) for c in BLOCKED] + [("allowed", *c) for c in ALLOWED] + [("compound", *c) for c in COMPOUNDS]
    for kind, label, path, fn in checks:
        old, new = read(base, path, fn), read(head, path, fn)
        if new is None:
            if old:
                problems.append(f"{label}: {path} is gone, or its list can no longer be read")
            continue
        if old is None and kind != "blocked":
            # A new copy of a list (words.rs of adult-words.js's): measure it against its twin.
            twin = [read(base, p2, f2) for k2, l2, p2, f2 in checks
                    if k2 == kind and p2 != path and l2.split(" (")[0] == label.split(" (")[0]]
            twin = [t for t in twin if t is not None]
            if not twin:
                notes.append(f"{label}: a new list, measured from now on")
                continue
            old = set().union(*twin)
        old = old or set()
        changed = sorted(old - new) if kind == "blocked" else sorted(new - old)
        if not changed:
            continue
        what = "taken off" if kind == "blocked" else "added"
        msg = f"{label}: {len(changed)} {what}: " + ", ".join(changed[:20]) + (" ..." if len(changed) > 20 else "")
        (notes if kind == "compound" else problems).append(msg)

    for n in notes:
        print(f"note: {n}")
    if problems:
        print(f"Filtering is loosened between {base} and {head}. Thurea's filters only ever get stricter,")
        print("on every account (adult, single adult, family, child): see AGENTS.md.\n")
        for p in problems:
            print(f"  - {p}")
        sys.exit(1)
    print(f"Filter guard: nothing loosened between {base} and {head}.")


if __name__ == "__main__":
    main()
