#!/usr/bin/env python3
"""Make the Songs app's release signing key (run once, ever).

Android installs an update over the old app only when both were signed with the same key, so keep this key
forever and keep a backup. If it is lost, every phone has to uninstall and reinstall the app once.

    python android/scripts/make_signing_key.py            # writes songs-release.p12 in the current folder

Needs the `cryptography` package (already installed with the Songs server's requirements).
It prints the two GitHub secrets to add (Settings > Secrets and variables > Actions):
    SONGS_KEYSTORE_B64       the key file, base64-encoded
    SONGS_KEYSTORE_PASSWORD  its password
"""
from __future__ import annotations

import argparse
import base64
import datetime
import hashlib
import secrets
import sys
from pathlib import Path

try:
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import rsa
    from cryptography.hazmat.primitives.serialization import pkcs12
    from cryptography.x509.oid import NameOID
except ImportError:  # pragma: no cover
    sys.exit("This needs the 'cryptography' package: pip install cryptography")

ALIAS = b"songs"


def make_key(out: Path, name: str, password: str) -> str:
    key = rsa.generate_private_key(public_exponent=65537, key_size=4096)
    subject = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, name), x509.NameAttribute(NameOID.ORGANIZATION_NAME, "Songs")])
    now = datetime.datetime.now(datetime.timezone.utc)
    cert = (x509.CertificateBuilder().subject_name(subject).issuer_name(subject).public_key(key.public_key())
            .serial_number(x509.random_serial_number()).not_valid_before(now - datetime.timedelta(days=1))
            .not_valid_after(now + datetime.timedelta(days=365 * 50))
            .sign(key, hashes.SHA256()))
    enc = (serialization.PrivateFormat.PKCS12.encryption_builder()
           .kdf_rounds(50000).key_cert_algorithm(pkcs12.PBES.PBESv2SHA256AndAES256CBC).hmac_hash(hashes.SHA256())
           .build(password.encode()))
    out.write_bytes(pkcs12.serialize_key_and_certificates(ALIAS, key, cert, None, enc))
    return hashlib.sha256(cert.public_bytes(serialization.Encoding.DER)).hexdigest()


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", default="songs-release.p12", help="where to write the key (default: songs-release.p12)")
    ap.add_argument("--name", default="Songs for Android", help="name inside the certificate")
    a = ap.parse_args(argv)
    out = Path(a.out)
    if out.exists():
        print(f"{out} already exists. Keep using it: a new key can't update apps signed with the old one.", file=sys.stderr)
        return 1
    password = secrets.token_urlsafe(24)
    fingerprint = make_key(out, a.name, password)
    b64 = base64.b64encode(out.read_bytes()).decode()
    b64_file = out.with_suffix(".p12.base64.txt")
    b64_file.write_text(b64 + "\n")
    pw_file = out.with_name(out.stem + "-password.txt")
    pw_file.write_text(password + "\n")
    print(f"""Made {out} (certificate SHA-256 {fingerprint}).

Add two secrets to the songs repository on GitHub (Settings > Secrets and variables > Actions > New repository secret):
  SONGS_KEYSTORE_B64       paste everything in {b64_file}
  SONGS_KEYSTORE_PASSWORD  paste the line in {pw_file}

Then keep {out} and {pw_file} somewhere safe (a password manager is ideal) and delete {b64_file}.
Never commit them to git.""")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
