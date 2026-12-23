#!/usr/bin/env python3
"""Puts Node.js (Termux build, for Android) and the libraries it needs into app/src/main/jniLibs/<abi>/.
Android only unpacks files named lib*.so, so versioned names (libssl.so.3) become same-length names
(libssl_3.so) and the references inside the files are changed byte-for-byte (no relinking).
usage: termux_node.py <aarch64|arm|x86_64> <jniLibs dir> <assets dir>"""
import io, lzma, os, re, shutil, subprocess, sys, tempfile, urllib.request
from elftools.elf.elffile import ELFFile

REPOS = ['https://packages-cf.termux.dev/apt/termux-main', 'https://packages.termux.dev/apt/termux-main', 'https://grimler.se/termux/termux-main']
ARCH = sys.argv[1]
ABI = {'aarch64': 'arm64-v8a', 'arm': 'armeabi-v7a', 'x86_64': 'x86_64'}[ARCH]
OUT = os.path.join(sys.argv[2], ABI)
ASSETS = sys.argv[3]
SYSTEM = {'libc.so', 'libm.so', 'libdl.so', 'liblog.so', 'libandroid.so', 'libz.so'}

def get(url):
    req = urllib.request.Request(url, headers={'User-Agent': 'fooddesk-build'})
    with urllib.request.urlopen(req, timeout=120) as r: return r.read()

def index():
    for repo in REPOS:
        for name, dec in (('Packages', lambda b: b), ('Packages.xz', lzma.decompress)):
            try: return repo, dec(get(f'{repo}/dists/stable/main/binary-{ARCH}/{name}')).decode()
            except Exception as e: print('index', repo, name, e)
    raise SystemExit('no Termux package index')

repo, text = index()
pk = {}
for st in text.split('\n\n'):
    d = dict(re.findall(r'^([A-Za-z-]+): (.*)$', st, re.M))
    if 'Package' in d: pk[d['Package']] = d

def major(v): return int(re.match(r'(\d+)', v.split(':')[-1]).group(1))
cands = [n for n in ('nodejs-lts', 'nodejs') if n in pk]
node_pkg = max(cands, key=lambda n: (22 <= major(pk[n]['Version']) <= 24, major(pk[n]['Version'])))
print('node package:', node_pkg, pk[node_pkg]['Version'])

def deps(n):
    out = []
    for part in pk[n].get('Depends', '').split(','):
        name = part.split('|')[0].strip().split(' ')[0]
        if name: out.append(name)
    return out

need, todo = set(), [node_pkg, 'ca-certificates']
while todo:
    n = todo.pop()
    if n in need or n not in pk: continue
    need.add(n); todo += deps(n)
work = tempfile.mkdtemp()
for n in sorted(need):
    deb = os.path.join(work, n + '.deb')
    open(deb, 'wb').write(get(f"{repo}/{pk[n]['Filename']}"))
    subprocess.run(['dpkg-deb', '-x', deb, os.path.join(work, 'root')], check=True)
    print('  +', n, pk[n]['Version'])
usr = os.path.join(work, 'root', 'data', 'data', 'com.termux', 'files', 'usr')
libdir = os.path.join(usr, 'lib')

def needed(path):
    with open(path, 'rb') as f:
        e = ELFFile(f); dyn = e.get_section_by_name('.dynamic')
        return [t.needed for t in dyn.iter_tags() if t.entry.d_tag == 'DT_NEEDED'] if dyn else []

def newname(n):
    if re.fullmatch(r'lib.*\.so', n): return n
    m = re.fullmatch(r'(lib.*)\.so\.(.+)', n)
    if not m: raise SystemExit(f'cannot rename {n}')
    r = f'{m.group(1)}_{m.group(2)}.so'
    assert len(r) == len(n)
    return r

files = {'libfdnode.so': os.path.realpath(os.path.join(usr, 'bin', 'node'))}
names = {}
queue = [files['libfdnode.so']]
while queue:
    p = queue.pop()
    for n in needed(p):
        if n in SYSTEM or n in names: continue
        src = os.path.join(libdir, n)
        if not os.path.exists(src):
            print('  (system)', n); continue
        names[n] = newname(n); files[names[n]] = os.path.realpath(src); queue.append(files[names[n]])

os.makedirs(OUT, exist_ok=True)
ren = {o: n for o, n in names.items() if o != n}
for dst, src in files.items():
    b = bytearray(open(src, 'rb').read())
    with open(src, 'rb') as f:
        sec = ELFFile(f).get_section_by_name('.dynstr')
        lo, hi = sec['sh_offset'], sec['sh_offset'] + sec['sh_size']
    for o, n in ren.items():
        ob, nb = b'\0' + o.encode() + b'\0', b'\0' + n.encode() + b'\0'
        i = b.find(ob, lo - 1, hi)
        while i >= 0:
            b[i:i + len(ob)] = nb
            i = b.find(ob, i + 1, hi)
    open(os.path.join(OUT, dst), 'wb').write(b)
    os.chmod(os.path.join(OUT, dst), 0o755)
    print(f'  {dst:28s} {len(b) // 1024:7d} KB  <- {os.path.relpath(src, usr)}')
os.makedirs(ASSETS, exist_ok=True)
shutil.copy(os.path.join(usr, 'etc', 'tls', 'cert.pem'), os.path.join(ASSETS, 'cert.pem'))
