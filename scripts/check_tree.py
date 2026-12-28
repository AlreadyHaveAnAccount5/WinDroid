#!/usr/bin/env python3
"""check_tree.py: fails if a file of Microsoft's, a key or a large file is tracked by git. GitHub Actions runs it; run it before a commit, too."""
import os, re, subprocess, sys
os.chdir(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
HEADS = {b'MZ': 'a Windows program', b'MSCF': 'a cabinet', b'regf': 'a registry hive', b'Microsof': 'a PDB', b'\x7fELF': 'a Linux program'}
NAMES = re.compile(r'\.(jks|keystore|p12|pfx|pem|w10p|cab|dll|exe|sys|winmd|pdb|apk|appx)$|(^|/)(password|\.env|local\.properties)$', re.I)
SECRET = re.compile(rb'-----BEGIN [A-Z ]*PRIVATE KEY-----|gh[pousr]_[A-Za-z0-9]{36}|AKIA[0-9A-Z]{16}')
files = [f for f in subprocess.run(['git', 'ls-files', '-z'], check=True, capture_output=True, text=True).stdout.split('\0') if f and os.path.isfile(f)]
bad = []
for f in files:
    with open(f, 'rb') as h: data = h.read()
    if len(data) > 10 << 20: bad.append((f, 'larger than 10 MB'))
    bad += [(f, what) for head, what in HEADS.items() if data.startswith(head)]
    if NAMES.search(f): bad.append((f, 'a kind of file that stays out'))
    if SECRET.search(data): bad.append((f, 'a secret'))
for f, what in bad: print(f'{f}: {what}', file=sys.stderr)
print(f'[check] {len(files)} files, {len(bad) or "nothing"} that must not be here')
sys.exit(bool(bad))
