#!/usr/bin/env python3
"""Cuts the pictures of Settings > Hidden gestures from the phone's screenshot tests, or checks they're current.

The list is android/app/src/test/tips-pictures.json: for each picture, the screenshot it comes from (a baseline in
android/app/src/test/snapshots), the part cut out (left, top, right, bottom, in that screenshot's pixels), optionally a
band of rows left out of it ("skip": top, bottom: what a tip doesn't need, such as a row between the parts it shows) and
the SHA-256 of that part's pixels when it was last cut. TipPicturesTest checks the same hashes on every build, so a
screen change that makes a picture stale fails until it's cut again.

  python3 -I scripts/tips-pictures.py cut      cut every picture to android/app/src/main/res/drawable-nodpi/<name>.webp
                                               and write the hashes back to the list
  python3 -I scripts/tips-pictures.py check    say which pictures are stale (exit 1 if any)

Needs Pillow with WebP. Each picture is written lossless or at quality 82, whichever is smaller.
"""
import hashlib
import io
import json
import os
import sys

from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
APP = os.path.join(ROOT, 'android', 'app')
LIST = os.path.join(APP, 'src', 'test', 'tips-pictures.json')
SHOTS = os.path.join(APP, 'src', 'test', 'snapshots')
OUT = os.path.join(APP, 'src', 'main', 'res', 'drawable-nodpi')


def part(p):
    shot = Image.open(os.path.join(SHOTS, p['from'])).convert('RGBA')
    left, top, right, bottom = p['crop']
    skip = p.get('skip')
    if not skip:
        return shot.crop((left, top, right, bottom))
    # The rows above the band, then the rows below it.
    above = shot.crop((left, top, right, skip[0]))
    below = shot.crop((left, skip[1], right, bottom))
    img = Image.new('RGBA', (right - left, above.height + below.height))
    img.paste(above, (0, 0))
    img.paste(below, (0, above.height))
    return img


def digest(img):
    # The pixels as R, G, B, A bytes, row by row: what TipPicturesTest hashes too.
    return hashlib.sha256(img.tobytes()).hexdigest()


def webp(img):
    rgb = img.convert('RGB')
    tries = []
    for kw in ({'lossless': True, 'method': 6}, {'quality': 82, 'method': 6}):
        b = io.BytesIO()
        rgb.save(b, 'WEBP', **kw)
        tries.append(b.getvalue())
    return min(tries, key=len)


def main():
    mode = sys.argv[1] if len(sys.argv) > 1 else 'check'
    doc = json.load(open(LIST, encoding='utf-8'))
    stale = []
    total = 0
    for p in doc['pictures']:
        img = part(p)
        h = digest(img)
        if mode == 'cut':
            data = webp(img)
            os.makedirs(OUT, exist_ok=True)
            open(os.path.join(OUT, p['name'] + '.webp'), 'wb').write(data)
            p['sha256'] = h
            total += len(data)
            print(f"{p['name']}: {img.width}x{img.height}, {len(data)} bytes")
        elif h != p.get('sha256'):
            stale.append(p['name'])
    if mode == 'cut':
        with open(LIST, 'w', encoding='utf-8') as f:
            json.dump(doc, f, indent=2)
            f.write('\n')
        print(f'{len(doc["pictures"])} pictures, {total} bytes')
    elif stale:
        print('stale, cut them again:', ', '.join(stale))
        sys.exit(1)
    else:
        print('all current')


if __name__ == '__main__':
    main()
