#!/usr/bin/env python3
"""Berechnet den Speicherbedarf der Installationsprofile aus den Paketdatenbanken
von Arch Linux ARM (aarch64) und schreibt profile-sizes.json.

Eingaben (alle offiziell, nichts geschätzt):
  * Paketdatenbanken core/extra/alarm (`<repo>.db`) eines offiziellen Spiegels
    (%CSIZE% = Downloadgröße, %ISIZE% = installierte Größe, %DEPENDS%, %PROVIDES%),
  * die lokale pacman-Datenbank aus dem offiziellen RootFS-Archiv
    (`var/lib/pacman/local/*/desc`): welche Pakete bereits enthalten sind,
  * die Größe des RootFS-Archivs.

Aufruf:
  compute.py --repo-dir DIR --rootfs-local DIR --archive-bytes N \
             --profiles profiles.json --out profile-sizes.json

profiles.json: {"minimal": ["nano", ...], "developer": [...], "desktop": [...]}
(kumulativ, wie in InstallProfile.kt). Siehe README.md.
"""
import argparse, datetime, json, os, re, tarfile

def parse_desc(text):
    fields, key = {}, None
    for line in text.splitlines():
        if line.startswith('%') and line.endswith('%'):
            key = line.strip('%'); fields[key] = []
        elif line and key:
            fields[key].append(line)
    return fields

def strip_ver(dep):
    return re.split(r'[<>=:]', dep, maxsplit=1)[0].strip()

def load_repos(repo_dir):
    pkgs, provides = {}, {}
    for repo in ('core', 'extra', 'alarm'):
        path = os.path.join(repo_dir, f'{repo}.db')
        # Sequenziell lesen (wahlfreier Zugriff auf gzip-Ströme ist quadratisch langsam).
        entries = {}
        with tarfile.open(path, 'r:*') as tar:
            for m in tar:
                if m.isfile():
                    d, _, kind = m.name.rpartition('/')
                    entries.setdefault(d, {})[kind] = tar.extractfile(m).read().decode()
        for files in entries.values():
            if 'desc' not in files:
                continue
            f = parse_desc(files['desc'])
            # Ältere Datenbanken: DEPENDS/PROVIDES in einer eigenen Datei „depends“.
            if 'depends' in files:
                f.update(parse_desc(files['depends']))
            name = f['NAME'][0]
            if name in pkgs:
                continue  # wie pacman: das zuerst gelistete Repo gewinnt (core, extra, alarm)
            pkgs[name] = {
                'repo': repo,
                'csize': int(f.get('CSIZE', ['0'])[0]),
                'isize': int(f.get('ISIZE', ['0'])[0]),
                'depends': [strip_ver(d) for d in f.get('DEPENDS', [])],
                'provides': [strip_ver(p) for p in f.get('PROVIDES', [])],
            }
            for p in pkgs[name]['provides']:
                provides.setdefault(p, []).append(name)
    # Gruppen (base-devel ist ein Metapaket, keine Gruppe – Gruppen trotzdem auflösen)
    return pkgs, provides

def resolve(names, pkgs, provides, installed):
    """Abhängigkeitshülle; bereits installierte (oder bereitgestellte) Namen zählen nicht."""
    installed_provides = set(installed)
    for n in installed:
        if n in pkgs:
            installed_provides.update(pkgs[n]['provides'])
    result, stack = set(), list(names)
    while stack:
        n = stack.pop()
        if n in installed_provides or n in result:
            continue
        if n not in pkgs:
            cands = provides.get(n)
            if not cands:
                raise SystemExit(f'unbekanntes Paket/Abhängigkeit: {n}')
            if any(c in result or c in installed for c in cands):
                continue
            n = sorted(cands)[0]
            if n in result:
                continue
        result.add(n)
        stack.extend(pkgs[n]['depends'])
    return result

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--repo-dir', required=True)
    ap.add_argument('--rootfs-local', required=True)
    ap.add_argument('--archive-bytes', type=int, required=True)
    ap.add_argument('--profiles', required=True)
    ap.add_argument('--out', required=True)
    a = ap.parse_args()
    pkgs, provides = load_repos(a.repo_dir)
    base = {}
    for d in os.listdir(a.rootfs_local):
        f = parse_desc(open(os.path.join(a.rootfs_local, d, 'desc')).read())
        base[f['NAME'][0]] = int(f.get('SIZE', ['0'])[0])
    kernel = [n for n in base if re.fullmatch(r'linux-aarch64(-headers)?|linux-firmware(-.*)?', n)]
    base_bytes = sum(base.values())
    kernel_bytes = sum(base[n] for n in kernel)
    after_base = [n for n in base if n not in kernel]
    profiles = json.load(open(a.profiles))
    out = {
        'generated': datetime.date.today().isoformat(),
        'source': 'Arch Linux ARM aarch64: core/extra/alarm-Paketdatenbanken und lokale pacman-Datenbank des RootFS-Archivs',
        'archiveBytes': a.archive_bytes,
        'rootfsInstalledBytes': base_bytes,
        'kernelPackagesBytes': kernel_bytes,
        'rootfsPackages': len(base),
        'profiles': {},
    }
    for pid, names in profiles.items():
        closure = resolve(names, pkgs, provides, after_base)
        out['profiles'][pid] = {
            'packages': names,
            'additionalPackages': len(closure),
            'downloadBytes': sum(pkgs[n]['csize'] for n in closure),
            'installedBytes': sum(pkgs[n]['isize'] for n in closure),
        }
    json.dump(out, open(a.out, 'w'), indent=2, ensure_ascii=False)
    open(a.out, 'a').write('\n')
    print(json.dumps(out, indent=2, ensure_ascii=False))

if __name__ == '__main__':
    main()
