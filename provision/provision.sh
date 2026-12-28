#!/bin/bash
# The first start of the phone, made once: starts a fresh drive on an Android device, lets Windows install its apps, and
# keeps what has changed in OUT, for w10m-image build --provisioned OUT.
#   provision.sh REMOTE [BASE [OUT]]
# REMOTE is a directory on the device ($SERIAL, default 127.0.0.1:6520) with pocketnt, pntgpu and pntsound; its
# subdirectory "drive" is used up. BASE is a build without the first start (default work/rootfs/core), OUT must not
# exist (default work/provisioned/core). About five minutes. Nothing is changed in Microsoft's databases by hand, and
# nobody accepts the terms: a drive on which somebody did is refused.
# Afterwards: python3 -I provision/report.py lists the packages. Those it misses must be the ones in missing.txt. Apps from
# the Store have no licence here, and then this stops; with ALLOW_REFUSED=1 the result is kept all the same, for tests.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
W="$(cd "$here/.." && pwd)"
remote=$1 base=${2:-$W/work/rootfs/core} out=${3:-$W/work/provisioned/core}
tools=${TOOLS:-$W/work/build/provision} image=${IMAGE:-$W/crates/w10m-image/target/release/w10m-image}
# Seconds: at most for each of the two waits, and how long the databases must have been at rest.
limit=${LIMIT:-600} quiet=${QUIET:-20}
[ ! -e "$out" ] || { echo "$out exists already"; exit 1; }
adb() { command adb -s "${SERIAL:-127.0.0.1:6520}" "$@"; }
tmp=$(mktemp -d)
d=$remote/drive
trap 'rm -rf "$tmp"; adb shell "rm -rf $d" < /dev/null' EXIT

"$here/build.sh"
echo "copying the drive"
adb shell "rm -rf $d && mkdir -p $d/c" < /dev/null
COPYFILE_DISABLE=1 tar -C "$base/c" -cf - --no-xattrs . | adb shell -T "tar -C $d/c -xf - && chmod -R u+w $d/c"
adb push "$tools/drive" "$base/attributes.tsv" "$base/signed.tsv" "$d/" > /dev/null
adb shell "chmod 755 $d/drive && $d/drive $d/c $d/attributes.tsv && $d/drive $d/c > $d/before.list" < /dev/null
adb shell "mkdir $d/c/t" < /dev/null
adb push "$tools/settle.exe" "$tools/chamber.exe" "$d/c/t/" > /dev/null

echo "first start"
# On a phone oobe starts AppPreInstaller; it does not get to that here, since nobody touches its pages, so settle.exe
# does. It must run only once: a second run loses link types of the system apps.
adb shell "cd $d && ln -s ../pocketnt ../pntgpu ../pntsound . && POCKETNT_LOGTIME=1 POCKETNT_SCREEN_SIZE=1440x2560 \
    timeout -s KILL $((2 * limit + 120)) ./pocketnt --root c --log k.log -v --system --boot 'C:\\t\\settle.exe' $limit $quiet \
    'C:\\t\\chamber.exe' 'C:\\Windows\\System32\\AppPreInstaller.exe'; echo \"[exit \$?]\"" < /dev/null | tee "$tmp/run.txt"
adb pull "$d/k.log" "$tmp/k.log" > /dev/null
if ! grep -qF '[exit 0]' "$tmp/run.txt" || grep -qF 'run without protection' "$tmp/k.log"; then
    cp "$tmp/k.log" "$out.log" 2> /dev/null || true
    echo "the first start did not come to its end"; exit 1
fi

echo "what has changed"
adb shell "cd $d && ./drive c > after.list" < /dev/null
adb pull "$d/before.list" "$tmp/" > /dev/null
adb pull "$d/after.list" "$tmp/" > /dev/null
python3 -I - "$tmp" <<'P'
import sys
tmp = sys.argv[1]
def files(name):
    with open(f'{tmp}/{name}', encoding='utf-8') as f:
        lines = (l.rstrip('\n').split('\t', 5) for l in f)
        return {l[5]: l[1:3] for l in lines if l[0] == 'f'}
before, after = files('before.list'), files('after.list')
print(f'{len(before)} files, {sum(int(e[0]) for e in before.values()) / 1e6:.0f} MB before, {len(after)} files, {sum(int(e[0]) for e in after.values()) / 1e6:.0f} MB after')
with open(f'{tmp}/changed', 'w', encoding='utf-8') as f:
    f.writelines(f'./{p}\n' for p, e in after.items() if before.get(p) != e and not p.startswith('t/'))
P
adb push "$tmp/changed" "$d/" > /dev/null
mkdir "$tmp/pulled"
adb shell -T "tar -C $d/c -cf - -T $d/changed" < /dev/null | tar -C "$tmp/pulled" -xf -
printf 'kernel\t%s\n' "$(adb shell "sha256sum $remote/pocketnt" < /dev/null | cut -c1-64)" > "$tmp/tools"
mkdir -p "$(dirname "$out")"
rm -rf "$out.partial"
"$image" provisioned --base "$base" --before "$tmp/before.list" --after "$tmp/after.list" --pulled "$tmp/pulled" \
    --tools "$tmp/tools" --out "$out.partial"
cp "$tmp/k.log" "$out.partial/first-start.log"

python3 -I "$here/report.py" "$base/c" "$out.partial/files/Data/ProgramData/Microsoft/Windows/AppRepository/StateRepository-Machine.srd" \
    > "$out.partial/packages.txt" || true
grep MISSING "$out.partial/packages.txt" | cut -f2 | cut -d' ' -f1 | sort > "$tmp/missing" || true
grep -v "^#" "$here/missing.txt" | diff - "$tmp/missing" || { echo "other packages are missing than expected (<) : $out.partial"; exit 1; }
tail -3 "$out.partial/packages.txt"
if ! grep -q "^0 licences" "$out.partial/packages.txt" && [ -z "${ALLOW_REFUSED:-}" ]; then
    echo "ClipSVC has refused licences: $out.partial"; exit 1
fi
mv "$out.partial" "$out"
echo "$out"
