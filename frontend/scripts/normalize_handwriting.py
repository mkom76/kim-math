"""Prepare teacher ink assets at a common em scale. Requires Pillow and NumPy.
No font rasterization or generated letter shapes. Keep source atlases separately.
"""
import argparse, base64, io, json, math
from pathlib import Path
from functools import lru_cache
from PIL import Image, ImageDraw
import numpy as np
VERSION = 1
EM = 192
TARGET = 0.0444 * EM
PAD = 12

def components(mask):
    """Return 8-connected regions, keeping detached jamo separate."""
    seen = np.zeros(mask.shape, dtype=bool)
    out = []
    height, width = mask.shape
    for y, x in zip(*np.where(mask)):
        if seen[y, x]:
            continue
        stack = [(int(y), int(x))]
        seen[y, x] = True
        points = []
        while stack:
            yy, xx = stack.pop()
            points.append((yy, xx))
            for dy, dx in ((-1, -1), (-1, 0), (-1, 1), (0, -1), (0, 1), (1, -1), (1, 0), (1, 1)):
                ny, nx = (yy + dy, xx + dx)
                if 0 <= ny < height and 0 <= nx < width and mask[ny, nx] and (not seen[ny, nx]):
                    seen[ny, nx] = True
                    stack.append((ny, nx))
        out.append(points)
    return out

def skeleton(mask):
    """Thin the original teacher ink without introducing letter shapes."""
    a = np.pad(mask.astype(np.uint8), 1)
    for iteration in range(300):
        changed = False
        for phase in (0, 1):
            p = a[1:-1, 1:-1]
            p2 = a[:-2, 1:-1]
            p3 = a[:-2, 2:]
            p4 = a[1:-1, 2:]
            p5 = a[2:, 2:]
            p6 = a[2:, 1:-1]
            p7 = a[2:, :-2]
            p8 = a[1:-1, :-2]
            p9 = a[:-2, :-2]
            ns = [p2, p3, p4, p5, p6, p7, p8, p9, p2]
            count = sum(ns[:-1])
            changes = sum(((ns[i] == 0) & (ns[i + 1] == 1) for i in range(8)))
            triple = (p2 * p4 * p6 == 0) & (p4 * p6 * p8 == 0) if phase == 0 else (p2 * p4 * p8 == 0) & (p2 * p6 * p8 == 0)
            remove = (p == 1) & (count >= 2) & (count <= 6) & (changes == 1) & triple
            if remove.any():
                p[remove] = 0
                changed = True
        if not changed:
            break
    return a[1:-1, 1:-1].astype(bool)

def distance(mask):
    """Measure inside chamfer distance to the paper."""
    a = np.pad(np.where(mask, 10000.0, 0.0), 1)
    for _ in range(100):
        p = a[1:-1, 1:-1]
        nxt = np.minimum.reduce([p, a[:-2, 1:-1] + 1, a[2:, 1:-1] + 1, a[1:-1, :-2] + 1, a[1:-1, 2:] + 1, a[:-2, :-2] + math.sqrt(2), a[:-2, 2:] + math.sqrt(2), a[2:, :-2] + math.sqrt(2), a[2:, 2:] + math.sqrt(2)])
        if np.array_equal(p, nxt):
            break
        p[:] = nxt
    return a[1:-1, 1:-1]

def width(mask):
    sk = skeleton(mask)
    v = distance(mask)[sk]
    return float(np.median(2 * v - 1)) if len(v) else 0.0

def topology(mask):
    """Count ink components and holes using the 8-connected Euler characteristic."""
    ink = len(components(mask))
    a = np.pad(mask.astype(np.uint8), 1)
    q0 = a[:-1, :-1]
    q1 = a[:-1, 1:]
    q2 = a[1:, :-1]
    q3 = a[1:, 1:]
    counts = q0 + q1 + q2 + q3
    n1 = np.count_nonzero(counts == 1)
    n3 = np.count_nonzero(counts == 3)
    diag = np.count_nonzero((counts == 2) & (q0 & q3 | q1 & q2).astype(bool))
    chi = (n1 - n3 - 2 * diag) / 4
    return (ink, round(ink - chi))

def clean(mask, text):
    """Remove disconnected specks; preserve explicit punctuation."""
    if text in ('.', ',', ':'):
        return (mask, 0)
    out = mask.copy()
    removed = 0
    min_area = round(EM * EM * 0.00065)
    parts = components(mask)
    min_area = max(min_area, round(max(map(len, parts)) * 0.025))
    for part in parts:
        if len(part) < min_area:
            for y, x in part:
                out[y, x] = False
            removed += 1
    if not out.any():
        raise ValueError('cleanup removed glyph: ' + text)
    return (out, removed)

def restroke(mask, stroke):
    """Apply round ink along the extracted original centerline."""
    points = skeleton(mask)
    up = 2
    im = Image.new('L', (mask.shape[1] * up, mask.shape[0] * up))
    d = ImageDraw.Draw(im)
    radius = stroke * up / 2
    for y, x in zip(*np.where(points)):
        xx = (int(x) + 0.5) * up
        yy = (int(y) + 0.5) * up
        d.ellipse((xx - radius, yy - radius, xx + radius, yy + radius), fill=255)
    return im.resize((mask.shape[1], mask.shape[0]), Image.Resampling.LANCZOS)

def separated_strokes(mask, stroke):
    """Keep narrow gaps and existing counters while thickening original strokes."""
    corrected = restroke(mask, stroke)
    alpha = np.asarray(corrected).copy()
    parts = components(mask)
    if len(parts) > 1:
        distances = []
        for part in parts:
            region = np.zeros(mask.shape, dtype=bool)
            for y, x in part:
                region[y, x] = True
            distances.append(distance(~region))
        owners = np.argmin(np.stack(distances), axis=0) + 1
        painted = alpha > 110
        padded = np.pad(owners, 1)
        ink = np.pad(painted, 1)
        boundary = np.zeros(mask.shape, dtype=bool)
        for dy, dx in ((-1, -1), (-1, 0), (-1, 1), (0, -1), (0, 1), (1, -1), (1, 0), (1, 1)):
            other = padded[1 + dy:1 + dy + mask.shape[0], 1 + dx:1 + dx + mask.shape[1]]
            other_ink = ink[1 + dy:1 + dy + mask.shape[0], 1 + dx:1 + dx + mask.shape[1]]
            boundary |= painted & other_ink & (owners != other)
        alpha[boundary & ~mask] = 0
    # Keep the interior of genuine letter counters at their original positions.
    padded = np.pad(mask, 1)
    for part in components(~padded):
        if any(y == 0 or x == 0 or y == padded.shape[0] - 1 or x == padded.shape[1] - 1 for y, x in part):
            continue
        region = np.zeros(mask.shape, dtype=bool)
        for y, x in part:
            region[y - 1, x - 1] = True
        depths = distance(region)
        protected = region & (depths > stroke / 2)
        if not protected.any():
            protected = region & (depths == depths.max())
        alpha[protected] = 0
    # Keep narrow original paper channels open as the surrounding ink widens.
    paper = skeleton(~mask)
    padded_paper = np.pad(paper, 1)
    channels = paper.copy()
    for dy, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
        channels |= padded_paper[1 + dy:1 + dy + mask.shape[0], 1 + dx:1 + dx + mask.shape[1]]
    alpha[channels & ~mask] = 0
    return Image.fromarray(alpha)

@lru_cache(maxsize=1)
def simple_additions():
    """Local additions that neither join ink parts nor close paper channels."""
    offsets = [(y, x) for y in range(3) for x in range(3) if (y, x) != (1, 1)]
    allowed = []
    for code in range(256):
        patch = np.zeros((3, 3), dtype=bool)
        for bit, (y, x) in enumerate(offsets):
            patch[y, x] = bool(code & (1 << bit))
        before = topology(patch)
        patch[1, 1] = True
        allowed.append(before[0] == 1 and topology(patch) == before)
    return tuple(allowed)

def grow_strokes(mask, stroke):
    """Widen existing ink one safe pixel at a time, retaining every source pixel."""
    desired = (np.asarray(restroke(mask, stroke)) > 110) | mask
    result = np.pad(mask, 1)
    depths = distance(~mask)
    pending = sorted(zip(*np.where(desired & ~mask)), key=lambda p: (depths[p], int(p[0]), int(p[1])))
    offsets = [(y, x) for y in (-1, 0, 1) for x in (-1, 0, 1) if (y, x) != (0, 0)]
    allowed = simple_additions()
    while pending:
        remaining = []
        for yy, xx in pending:
            y, x = int(yy) + 1, int(xx) + 1
            code = sum(int(result[y + dy, x + dx]) << bit for bit, (dy, dx) in enumerate(offsets))
            if allowed[code]:
                result[y, x] = True
            else:
                remaining.append((yy, xx))
        if len(remaining) == len(pending):
            break
        pending = remaining
    return Image.fromarray(result[1:-1, 1:-1].astype('uint8') * 255)

def prepare(text, glyph):
    """Normalize em size and ink width, guarding detached strokes and holes."""
    if glyph.get('inkVersion') == VERSION:
        return (glyph, {'text': text, 'alreadyPrepared': True})
    source = Image.open(io.BytesIO(base64.b64decode(glyph['src'].split(',')[1]))).convert('RGBA').getchannel('A')
    bbox = source.getbbox()
    if not bbox:
        raise ValueError('empty glyph: ' + text)
    source = source.crop(bbox)
    height = 0.84 if len(text) == 1 and text.isascii() and text.isalnum() else glyph['height']
    h = max(10, round(height * EM))
    w = max(3, round(h * source.width / source.height))
    alpha = Image.new('L', (w + PAD * 2, h + PAD * 2))
    alpha.paste(source.resize((w, h), Image.Resampling.LANCZOS), (PAD, PAD))
    mask = np.asarray(alpha) > 100
    mask, removed = clean(mask, text)
    tight = Image.fromarray(mask.astype('uint8') * 255)
    tight = tight.crop(tight.getbbox())
    w = max(3, round(h * tight.width / tight.height))
    alpha = Image.new('L', (w + PAD * 2, h + PAD * 2))
    alpha.paste(tight.resize((w, h), Image.Resampling.LANCZOS), (PAD, PAD))
    mask = np.asarray(alpha) > 100
    before_width = width(mask)
    before_topology = topology(mask)
    used = TARGET
    if text in ('.', ',', ':', 'bar'):
        corrected = Image.fromarray(mask.astype('uint8') * 255)
        used = 0
    else:
        corrected = restroke(mask, used)
        for _ in range(3):
            error = TARGET - width(np.asarray(corrected) > 110)
            if abs(error) < 0.5:
                break
            used += error
            corrected = restroke(mask, used)
        while topology(np.asarray(corrected) > 110) != before_topology and used > TARGET * 0.65:
            used -= 0.4
            corrected = restroke(mask, used)
        if topology(np.asarray(corrected) > 110) != before_topology:
            corrected = separated_strokes(mask, TARGET)
            used = TARGET
            if topology(np.asarray(corrected) > 110) != before_topology and before_width < TARGET:
                corrected = grow_strokes(mask, TARGET)
            if topology(np.asarray(corrected) > 110) != before_topology:
                corrected = Image.fromarray(mask.astype('uint8') * 255)
                used = 0
    after = np.asarray(corrected) > 110
    indexed = Image.fromarray(np.rint(np.asarray(corrected) / 17).astype('uint8')).convert('P')
    indexed.putpalette([16, 22, 30] * 256)
    b = io.BytesIO()
    indexed.save(b, format='PNG', bits=4, optimize=True, transparency=bytes((i * 17 for i in range(16))))
    result = {k: v for k, v in glyph.items() if k not in ('src', 'uniformSrc', 'padX', 'padY', 'strokeBefore', 'strokeRadius')}
    result.update(src='data:image/png;base64,' + base64.b64encode(b.getvalue()).decode(), w=w, h=h, padX=PAD / w, padY=PAD / h, inkVersion=VERSION)
    report = {'text': text, 'removedComponents': removed, 'beforeWidthEm': round(before_width / EM, 4), 'afterWidthEm': round(width(after) / EM, 4), 'strokeUsedEm': round(used / EM, 4), 'components': before_topology[0], 'holes': before_topology[1], 'topologyPreserved': topology(after) == before_topology, 'guardedOriginal': used == 0 and text not in ('.', ',', ':', 'bar')}
    return (result, report)

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--input', required=True)
    parser.add_argument('--output', required=True)
    parser.add_argument('--report', required=True)
    args = parser.parse_args()
    atlas = json.loads(Path(args.input).read_text(encoding='utf-8-sig'))
    prepared = {}
    reports = []
    for index, (text, glyph) in enumerate(atlas.items()):
        prepared[text], report = prepare(text, glyph)
        reports.append(report)
        if index % 30 == 0:
            print('Prepared', index + 1, 'of', len(atlas), flush=True)
    Path(args.output).write_text(json.dumps(prepared, ensure_ascii=False, separators=(',', ':')), encoding='utf-8')
    Path(args.report).write_text(json.dumps({'version': VERSION, 'em': EM, 'targetStrokeEm': TARGET / EM, 'glyphs': reports}, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps({'glyphs': len(prepared), 'removedComponents': sum((row.get('removedComponents', 0) for row in reports)), 'topologyPreserved': all((row.get('topologyPreserved', True) for row in reports))}))
if __name__ == '__main__':
    main()
