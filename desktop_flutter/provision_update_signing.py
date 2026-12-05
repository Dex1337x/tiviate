#!/usr/bin/env python3
"""Provision Tiviate's long-lived Ed25519 desktop update signing identity.

The private key is generated locally and encrypted at rest. Nothing is sent to
GitHub and no key material is printed to the terminal.
"""
from __future__ import annotations

import base64
import getpass
import os
from pathlib import Path
import shutil
import subprocess
import sys


def run_openssl(args: list[str], password: str | None = None) -> bytes:
    result = subprocess.run(
        ["openssl", *args],
        input=(password + "\n").encode() if password is not None else None,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=False,
    )
    if result.returncode:
        message = result.stderr.decode(errors="replace").strip()
        raise RuntimeError(message or "OpenSSL command failed")
    return result.stdout


def restrict_file(path: Path) -> None:
    # On POSIX, ensure only the current user can read or write key material.
    # Windows inherits the current user's protected profile-directory ACL.
    if os.name != "nt":
        path.chmod(0o600)


def main() -> int:
    openssl = shutil.which("openssl")
    if not openssl:
        print("OpenSSL is required. Install OpenSSL and run this again.", file=sys.stderr)
        return 1

    output = Path.home() / ".tiviate-update-signing"
    if output.exists() and any(output.iterdir()):
        print(f"Refusing to overwrite existing signing material: {output}", file=sys.stderr)
        print("Back it up securely or choose another output directory before retrying.", file=sys.stderr)
        return 1
    output.mkdir(mode=0o700, parents=True, exist_ok=True)
    if os.name != "nt":
        output.chmod(0o700)

    password = getpass.getpass("Choose a strong signing-key passphrase (20+ characters): ")
    if len(password) < 20:
        print("Passphrase must be at least 20 characters.", file=sys.stderr)
        return 1
    confirm = getpass.getpass("Confirm passphrase: ")
    if password != confirm:
        print("Passphrases did not match.", file=sys.stderr)
        return 1

    private_pem = output / "tiviate-update-ed25519-private.pem"
    public_file = output / "UPDATE_MANIFEST_PUBLIC_KEY.txt"
    private_b64_file = output / "UPDATE_MANIFEST_PRIVATE_KEY_BASE64.txt"

    try:
        # fd:0 avoids putting the passphrase in process arguments or shell history.
        subprocess.run(
            [
                openssl, "genpkey", "-algorithm", "ED25519",
                "-aes-256-cbc", "-pass", "fd:0", "-out", str(private_pem),
            ],
            input=(password + "\n").encode(),
            stdout=subprocess.DEVNULL,
            stderr=subprocess.PIPE,
            check=True,
        )
        restrict_file(private_pem)

        der = subprocess.run(
            [
                openssl, "pkey", "-in", str(private_pem),
                "-passin", "fd:0", "-pubout", "-outform", "DER",
            ],
            input=(password + "\n").encode(),
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            check=True,
        ).stdout

        # Ed25519 SubjectPublicKeyInfo is 12 bytes of ASN.1 header + 32 key bytes.
        if len(der) != 44 or der[-32:] == bytes(32):
            raise RuntimeError("OpenSSL returned an unexpected Ed25519 public key.")
        public_key = base64.b64encode(der[-32:]).decode("ascii")
        private_key_b64 = base64.b64encode(private_pem.read_bytes()).decode("ascii")

        public_file.write_text(public_key + "\n", encoding="ascii")
        private_b64_file.write_text(private_key_b64 + "\n", encoding="ascii")
        restrict_file(public_file)
        restrict_file(private_b64_file)
    except Exception as exc:
        for path in (private_pem, public_file, private_b64_file):
            try:
                path.unlink()
            except FileNotFoundError:
                pass
        print(f"Signing-key generation failed: {exc}", file=sys.stderr)
        return 1

    print("\nTiviate signing identity generated successfully.")
    print(f"Protected local directory: {output}")
    print("\nAdd these values in GitHub → Settings → Secrets and variables → Actions:")
    print("  Repository variable UPDATE_MANIFEST_PUBLIC_KEY:")
    print(f"    Read the value from {public_file}")
    print("  Environment secret (release) UPDATE_MANIFEST_PRIVATE_KEY_BASE64:")
    print(f"    Read the value from {private_b64_file}")
    print("  Environment secret (release) UPDATE_MANIFEST_PRIVATE_KEY_PASSWORD:")
    print("    Enter the passphrase you just chose.")
    print("\nKeep the directory backed up offline. Never commit or share its contents.")
    print("The release workflow verifies the public/private pair before signing.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
