#!/usr/bin/env python3
"""Apply script fixes and fill missing scene groups in LunaGCR-Resources.

    python3 bin/fix-resources.py resources            # apply
    python3 bin/fix-resources.py --check resources    # report only; exit 1 if a fix is still needed

Used by patcher.cfg after the resources are fetched. Each fix replaces one exact block of text
and first verifies that the file contains exactly the expected original text:

  - original present once  -> replaced (or, with --check, reported as needed)
  - fixed text present     -> reported as already applied, file untouched (idempotent)
  - anything else          -> error, exit 2 (upstream changed the file: re-check the fix by hand)

Files are read and written as bytes (line endings and the missing final newline are kept) via a
temp file + rename. The scene group step also uses Git. It caches the pinned source in
$XDG_CACHE_HOME/lunagc (default ~/.cache/lunagc) and skips missing groups
with a warning if the source cannot be fetched. Open state 6101 is handled separately by remove-openstates.py.

Fixes:
  SB-02  Scripts/Gadget/tree.lua: `if length > 0` uses an undefined variable (the count is in
         `count`), so OnBeHurt fails with "attempt to compare nil with number" and trees never
         drop wood/fruit when hit.
  SB-23  Scripts/Scene/3/scene3_block3003.lua: group 133003791 (three unnamed interactable gadgets,
         70710332-70710334, placed exactly on Mondstadt's Statues of the Seven, always loaded)
         covers the statues with a red glow, so the statue gives no prompt and can't be used.
         The group is commented out of the block.
"""
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

FIXES = [
    {
        "id": "SB-02",
        "path": "Scripts/Gadget/tree.lua",
        "old": b"    local count = #configIds\n\n    if length > 0 then\n",
        "new": b"    local count = #configIds\n\n    if count > 0 then\n",
    },
    {
        "id": "SB-23",
        "path": "Scripts/Scene/3/scene3_block3003.lua",
        "old": b"\t{ id = 133003791, ",
        "new": b"\t-- SB-23: covers the Statues of the Seven -- { id = 133003791, ",
    },
]


def write_atomic(path, data):
    d = os.path.dirname(os.path.abspath(path))
    fd, tmp = tempfile.mkstemp(prefix=".fixres-", dir=d)
    try:
        with os.fdopen(fd, "wb") as fh:
            fh.write(data)
        try:
            os.chmod(tmp, os.stat(path).st_mode & 0o7777)
        except OSError:
            pass
        os.replace(tmp, path)
    except BaseException:
        if os.path.exists(tmp):
            os.unlink(tmp)
        raise



ASTA_COMMIT = "6cfecfb55f889f8e3b7156adb12809608db4f74b"
ASTA_URL = "https://github.com/MeChen618/AstaPS-Resource.git"
COURSES = {
    133001244: (3001, 3, 1723.400, 263.249, -1310.966),
    133004148: (3004, 1, 2349.575, 260.030, -700.192),
    133004149: (3004, 1, 2243.797, 258.259, -773.534),
}
GROUP_FILE = re.compile(r"scene\d+_group(\d+)\.lua")
BLOCK_ENTRY = re.compile(rb"(?m)^[ \t]*\{[ \t]*id\s*=\s*(\d+)\s*,[^\r\n]+")
GROUP_CALL = re.compile(
    rb"ScriptLib\.(?:AddExtraGroupSuite|RemoveExtraGroupSuite|KillExtraGroupSuite|GoToGroupSuite|"
    rb"RegisterDynamicGroup|UnregisterDynamicGroup|GetGroupSuite|GetGroupMonsterCountByGroupId|"
    rb"SetGroupGadgetStateByConfigId)\s*\(\s*context\s*,\s*(\d+)"
    rb"|ScriptLib\.RefreshGroup\s*\(\s*context\s*,\s*\{\s*group_id\s*=\s*(\d+)"
)
GROUP_EXEC = {
    "QUEST_EXEC_" + name for name in (
        "NOTIFY_GROUP_LUA", "REFRESH_GROUP_MONSTER", "REFRESH_GROUP_SUITE",
        "REFRESH_GROUP_SUITE_RANDOM", "REGISTER_DYNAMIC_GROUP",
        "UNREGISTER_DYNAMIC_GROUP", "REGISTER_DYNAMIC_GROUP_ONLY",
    )
}


def read_json(path):
    return json.loads(path.read_bytes())


def quest_group_ids(root, excel):
    triggers = {str(row["id"]): row["groupId"]
                for row in read_json(excel / "TriggerExcelConfigData.json")
                if "groupId" in row}
    quests = read_json(excel / "QuestExcelConfigData.json")
    for path in (root / "BinOutput/Quest").glob("*.json"):
        quests.extend(read_json(path).get("subQuests", []))

    groups = set()
    for quest in quests:
        for field in ("beginExec", "finishExec", "failExec"):
            for entry in quest.get(field) or []:
                params = entry.get("param") or []
                action = entry.get("type")
                if action not in GROUP_EXEC or not params:
                    continue
                if action in {"QUEST_EXEC_REFRESH_GROUP_MONSTER",
                              "QUEST_EXEC_UNREGISTER_DYNAMIC_GROUP"}:
                    entries = [str(params[0])]
                elif len(params) >= 2:
                    entries = str(params[1]).split(";")
                else:
                    continue
                for item in entries:
                    group = item.split(",", 1)[0].strip()
                    if group.isdigit() and int(group) > 0:
                        groups.add(int(group))
        for field in ("finishCond", "failCond"):
            for entry in quest.get(field) or []:
                params = entry.get("param") or []
                if entry.get("type") == "QUEST_CONTENT_TRIGGER_FIRE" and params:
                    group = triggers.get(str(params[0]))
                    if group:
                        groups.add(group)
    return groups


def script_group_ids(data):
    return {int(positional or table) for positional, table in GROUP_CALL.findall(data)}


def block_entries(scene):
    return {
        int(match[1]): (path, match[0].rstrip().rstrip(b","))
        for path in sorted(scene.glob("*/*_block*.lua"))
        for match in BLOCK_ENTRY.finditer(path.read_bytes())
    }


def group_scripts(scene):
    return {
        int(match[1]): path
        for path in scene.glob("*/*_group*.lua")
        if (match := GROUP_FILE.fullmatch(path.name))
    }


def source_checkout():
    base = Path(os.environ.get("XDG_CACHE_HOME") or Path.home() / ".cache")
    cache = base / "lunagc" / ("scene-groups-" + ASTA_COMMIT)
    if (cache / ".complete").is_file():
        return cache / "Scripts/Scene"

    cache.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=cache.parent) as temp:
        checkout = Path(temp) / "checkout"
        checkout.mkdir()
        env = dict(os.environ, GIT_TERMINAL_PROMPT="0", GIT_LFS_SKIP_SMUDGE="1")

        def git(*args):
            subprocess.run(
                ["git", "-c", "http.lowSpeedLimit=1024", "-c", "http.lowSpeedTime=20", *args],
                cwd=checkout, env=env, check=True, timeout=300,
                stdout=subprocess.DEVNULL, stderr=subprocess.PIPE,
            )

        git("init", "--quiet")
        git("remote", "add", "origin", ASTA_URL)
        git("sparse-checkout", "set", "Scripts/Scene")
        git("fetch", "--quiet", "--depth=1", "--filter=blob:none", "origin", ASTA_COMMIT)
        git("checkout", "--quiet", "--detach", ASTA_COMMIT)
        (checkout / ".complete").touch()
        try:
            checkout.rename(cache)
        except OSError:
            if not (cache / ".complete").is_file():
                raise
    return cache / "Scripts/Scene"


def create_group(path, data):
    fd, temporary = tempfile.mkstemp(prefix=".fixres-", dir=path.parent)
    try:
        with os.fdopen(fd, "wb") as file:
            file.write(data)
        os.chmod(temporary, 0o644)
        try:
            os.link(temporary, path)
            return True
        except FileExistsError:
            return False
    finally:
        os.unlink(temporary)


def install_gliding_courses(root, check):
    scene = Path(root) / "Scripts/Scene/3"
    bundled = Path(__file__).resolve().parent.parent / "resources-extra/Scripts/Scene/3"
    needed = False
    for group, (block_id, area, x, y, z) in COURSES.items():
        block = scene / f"scene3_block{block_id}.lua"
        data = block.read_bytes()
        group_entry = next((match for match in BLOCK_ENTRY.finditer(data)
                            if int(match[1]) == group), None)
        if group_entry:
            registration = re.sub(rb"dynamic_load\s*=\s*true", b"dynamic_load = false",
                                  group_entry[0])
            updated = data[:group_entry.start()] + registration + data[group_entry.end():]
        else:
            registration = (f"    {{ id = {group}, area = {area}, pos = "
                            f"{{ x = {x}, y = {y}, z = {z} }}, dynamic_load = false }},").encode()
            updated, count = re.subn(rb"(?m)^groups\s*=\s*\{",
                                     lambda match: match[0] + b"\n" + registration, data, count=1)
            if not count:
                raise ValueError(f"Missing groups table in {block}")
        name = f"scene3_group{group}.lua"
        destination = scene / name
        script = (bundled / name).read_bytes()
        if not destination.is_file() or destination.read_bytes() != script:
            needed = True
            if not check:
                write_atomic(destination, script)
        if updated != data:
            needed = True
            if not check:
                write_atomic(block, updated)
    return needed


def fill_scene_groups(root, check):
    root = Path(root)
    scene = root / "Scripts/Scene"
    excel = root / "ExcelBinOutput"
    installed = set(group_scripts(scene))
    blocks = block_entries(scene)
    refs = quest_group_ids(root, excel) | blocks.keys()
    for path in scene.glob("*/*.lua"):
        refs.update(script_group_ids(path.read_bytes()))
    pending = refs - installed
    if not pending:
        print("Scene groups: 0 added, 0 skipped")
        return 0
    if check:
        print(f"Scene groups: {len(pending)} referenced scripts missing")
        return 1

    try:
        source = source_checkout()
    except (OSError, subprocess.SubprocessError) as error:
        stderr = getattr(error, "stderr", None)
        reason = stderr.decode(errors="replace").strip().splitlines()[-1] if stderr else str(error)
        print(f"WARNING scene groups: pinned source unavailable ({reason})", file=sys.stderr)
        print(f"Scene groups: 0 added, {len(pending)} skipped")
        return 0

    scripts = group_scripts(source)
    source_blocks = block_entries(source)
    entity_ids = {
        kind: {int(row["id"]) for row in read_json(excel / f"{kind.title()}ExcelConfigData.json")
               if "id" in row}
        for kind in ("gadget", "monster")
    }
    added = skipped = 0
    while pending:
        group = pending.pop()
        if group in installed:
            continue
        installed.add(group)  # Visit each dependency once, including cycles.
        path = scripts.get(group)
        if path is None:
            skipped += 1
            continue
        relative = path.relative_to(source)
        destination = scene / relative
        script = path.read_bytes()
        missing = {}
        for kind, valid_ids in entity_ids.items():
            pattern = rb"\b" + kind.encode() + rb"_id\s*=\s*(\d+)"
            unknown = set(map(int, re.findall(pattern, script))) - valid_ids
            if unknown:
                missing[kind] = sorted(unknown)
        if missing:
            print(f"skip group {group}: absent Excel IDs {missing}")
            skipped += 1
            continue

        if group not in blocks:
            entry = source_blocks.get(group)
            block = scene / entry[0].relative_to(source) if entry else None
            if block is None or not block.is_file():
                print(f"skip group {group}: no installed block for registration")
                skipped += 1
                continue
            registration = entry[1]
            data, count = re.subn(
                rb"(?m)^groups\s*=\s*\{", lambda match: match[0] + b"\n" + registration + b",",
                block.read_bytes(), count=1,
            )
            if not count:
                print(f"skip group {group}: unrecognized block format in {block.name}")
                skipped += 1
                continue
            write_atomic(block, data)
            blocks[group] = (block, entry[1])

        if create_group(destination, script):
            added += 1
        pending.update(script_group_ids(script) - installed)

    print(f"Scene groups: {added} added, {skipped} skipped", flush=True)
    return 0


def main(argv):
    args = [a for a in argv[1:] if a != "--check"]
    check = "--check" in argv[1:]
    if len(args) != 1:
        sys.exit(f"usage: {os.path.basename(argv[0])} [--check] RESOURCES_DIR")
    root = args[0]
    if not os.path.isdir(root):
        sys.exit(f"{root}: not a directory")
    needed = errors = 0
    for fix in FIXES:
        path = os.path.join(root, fix["path"])
        tag = f"{fix['id']} {fix['path']}"
        try:
            with open(path, "rb") as fh:
                data = fh.read()
        except OSError as e:
            print(f"ERROR {tag}: cannot read: {e}")
            errors += 1
            continue
        n_old, n_new = data.count(fix["old"]), data.count(fix["new"])
        if n_old == 0 and n_new == 1:
            print(f"ok    {tag}: already fixed")
        elif n_old == 1 and n_new == 0:
            needed += 1
            if check:
                print(f"NEED  {tag}: fix not applied yet")
            else:
                write_atomic(path, data.replace(fix["old"], fix["new"], 1))
                print(f"fixed {tag}")
        else:
            print(f"ERROR {tag}: expected text not found exactly once "
                  f"(original x{n_old}, fixed x{n_new}) - upstream changed? check by hand")
            errors += 1
    if errors:
        return 2
    courses_needed = install_gliding_courses(root, check)
    groups_needed = fill_scene_groups(root, check)
    return 1 if check and (needed or courses_needed or groups_needed) else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
