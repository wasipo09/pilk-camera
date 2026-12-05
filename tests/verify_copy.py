"""Offline hardware acceptance helper: compare an SD-card JPG with phone export."""
import argparse
import hashlib
from pathlib import Path


def compare(original, imported):
    with original.open('rb') as a, imported.open('rb') as b:
        for stream in (a, b):
            if stream.read(3) != b'\xff\xd8\xff':
                return False
            stream.seek(0)
        return hashlib.file_digest(a, 'sha256').digest() == hashlib.file_digest(b, 'sha256').digest()


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('original', type=Path)
    parser.add_argument('imported', type=Path)
    args = parser.parse_args()
    if not compare(args.original, args.imported):
        raise SystemExit('FAIL: not JPEG inputs or bytes differ')
    print('PASS: JPEG bytes match, including embedded metadata')
