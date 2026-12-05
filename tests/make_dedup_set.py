"""Produce four synthetic JPEG inputs for the importer acceptance test (Pillow)."""
import argparse
import hashlib
from pathlib import Path
from PIL import Image


def create(root):
    root.mkdir(exist_ok=False, parents=True)
    images = []
    for folder, name, color in [('card-a', 'DSCF0001.JPG', 'red'),
                                ('card-b', 'RENAMED.JPG', 'red'),
                                ('card-c', 'DSCF0001.JPG', 'blue')]:
        path = root / folder / name
        path.parent.mkdir()
        Image.new('RGB', (256, 256), color).save(path, quality=90)
        images.append(path.read_bytes())
    assert images[0] == images[1] and images[0] != images[2]
    # Intentionally incomplete: a transfer failure, never a completed import.
    (root / 'interrupted.part').write_bytes(images[0][:len(images[0]) // 2])
    print('Three JPGs, two distinct payloads:', *(hashlib.sha256(b).hexdigest()[:12] for b in images))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('new_directory', type=Path)
    create(parser.parse_args().new_directory)
