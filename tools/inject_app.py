#!/usr/bin/env python3
"""Put the encrypted FoodDesk program (assets/app.fdp) into an UNSIGNED apk, keyed to the certificate
that will sign it:  inject_app.py in.apk program.cjs signing-cert.der out.apk
Format: "FDP1" | iv(12) | tag(16) | AES-256-GCM(raw-deflate(program)); key = SHA-256("FDP1|fooddesk-pk.wsnex|" + cert DER)."""
import hashlib, os, shutil, sys, zipfile, zlib
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

src, prog, cert, dst = sys.argv[1:5]
key = hashlib.sha256(b'FDP1|fooddesk-pk.wsnex|' + open(cert, 'rb').read()).digest()
co = zlib.compressobj(9, zlib.DEFLATED, -15)
plain = co.compress(open(prog, 'rb').read()) + co.flush()
iv = os.urandom(12)
ct = AESGCM(key).encrypt(iv, plain, None)  # ciphertext || tag(16)
blob = b'FDP1' + iv + ct[-16:] + ct[:-16]
shutil.copyfile(src, dst)
with zipfile.ZipFile(dst) as z:
    if 'assets/app.fdp' in z.namelist(): sys.exit('apk already has assets/app.fdp')
with zipfile.ZipFile(dst, 'a') as z:
    zi = zipfile.ZipInfo('assets/app.fdp', date_time=(2026, 1, 1, 0, 0, 0))
    zi.compress_type = zipfile.ZIP_STORED
    z.writestr(zi, blob)
print(f'app.fdp {len(blob)} bytes -> {dst}')
