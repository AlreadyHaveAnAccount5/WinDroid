#!/usr/bin/env python3
# Compares what the image asks to have installed (the MPAP_*.provxml files) with what is in StateRepository.
#   python3 -I report.py C StateRepository-Machine.srd
# C is a drive before its first start. One line for each file: name, package, state, applications, tiles.
# The database is only read, in a copy. Exit status: 1 if a package is missing.
import os, re, shutil, sqlite3, sys, tempfile, zipfile
import xml.etree.ElementTree as ET

drive, database = sys.argv[1:3]


def host(path):
    """A path on C: on this machine, whatever its case."""
    at = drive
    for part in path.split('\\')[1:]:
        at = os.path.join(at, next((e for e in os.listdir(at) if e.lower() == part.lower()), part) if os.path.isdir(at) else part)
    return at


def identity(xml):
    e = next(e for e in ET.fromstring(xml).iter() if e.tag.endswith('}Identity'))
    return e.get('Name'), e.get('Version')


def package(path):
    path = host(path)
    if not os.path.exists(path):
        return None
    if path.lower().endswith('.xml'):
        return identity(open(path, 'rb').read())
    with zipfile.ZipFile(path) as z:
        names = {n.lower(): n for n in z.namelist()}
        return identity(z.read(names.get('appxmetadata/appxbundlemanifest.xml') or names['appxmanifest.xml']))


with tempfile.TemporaryDirectory() as d:
    for end in ('', '-wal', '-shm'):
        if os.path.exists(database + end):
            shutil.copy(database + end, d + '/copy.srd' + end)
    db = sqlite3.connect(d + '/copy.srd')
    ask = lambda q, *a: db.execute(q, a).fetchall()
    rows = ask('''select p._PackageID, p.PackageFullName, p.PackageType, p.SignatureOrigin, u.DeploymentState, u.PackageStatus,
                         (select count(*) from Application a where a.Package = p._PackageID),
                         (select count(*) from DefaultTile t join Application a on t.Application = a._ApplicationID where a.Package = p._PackageID)
                  from Package p left join PackageUser u on u.Package = p._PackageID''')
    kinds = {1: 'main', 2: 'framework', 4: 'resource', 8: 'bundle', 16: 'native'}
    missing, seen, files = [], set(), []
    for top, _, names in os.walk(drive):
        files += [os.path.join(top, n) for n in names if re.fullmatch(r'MPAP_.*\.provxml', n, re.I)]
    for f in sorted(files, key=lambda f: os.path.basename(f).lower()):
        text = open(f, encoding='utf-8-sig').read()
        for path in re.findall(r'value="(C:\\[^"]+\.(?:appx|appxbundle|xml))"', text, re.I) or ['']:
            label = os.path.basename(f)[5:-8]
            if '_license' in path.lower():
                continue
            id = package(path) if path else None
            if not id:
                print(f'{label}\t{path or "no package named"}\tthe file is not on the drive')
                missing.append(label)
                continue
            found = [r for r in rows if r[1].lower().startswith(id[0].lower() + '_')]
            seen |= {r[1] for r in found}
            main = [r for r in found if r[2] in (1, 2)]
            if not main:
                print(f'{label}\t{id[0]} {id[1]}\tMISSING' + (' (only the bundle)' if found else ''))
                missing.append(label)
            for r in main:
                print(f'{label}\t{r[1]}\t{kinds[r[2]]}, state {r[4]}, status {r[5]}, signature {r[3]}\t{r[6]} applications, {r[7]} tiles')
    for r in rows:
        if r[1] not in seen and r[2] != 16:
            print(f'(no such file)\t{r[1]}\t{kinds.get(r[2], r[2])}, state {r[4]}, status {r[5]}, signature {r[3]}')
    print(f'{len(files)} files, {len(missing)} without a package in the database: {", ".join(missing) or "-"}')
    print(f'{sum(r[2] == 16 for r in rows)} native applications, {len(rows)} packages, {ask("select count(*) from Application")[0][0]} applications')
    # Windows writes such a row only for an app that has no licence: only Microsoft's Store gives one, and it is not made up here
    print(f'{ask("select count(*) from ApplicationLicense")[0][0]} licences that ClipSVC did not take')
sys.exit(bool(missing))
