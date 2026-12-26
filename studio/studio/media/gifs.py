"""A short looping GIF from a finished picture: an effect drawn over it, with no AI call.

The picture itself never changes, so a face stays exactly as generated. Fireworks keep to the dark parts
near the top and away from the middle, where the person usually is; the other effects fall or glint over
everything."""

import io
import math
import random
from collections.abc import Callable
from dataclasses import dataclass

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageOps

EFFECTS = ("fireworks", "confetti", "snow", "sparkle")

FRAMES = 30
FRAME_MS = 80  # GIF time runs in 10 ms steps
MAX_PIXELS = 300_000  # 490 x 612 at 4:5: sharp on a phone, a few MB at most
COLORS = 255  # leaves one of the 256 for the encoder's "same as the last frame"

Colour = tuple[int, int, int]
CONFETTI: list[Colour] = [
    (255, 208, 46),
    (255, 92, 122),
    (88, 196, 255),
    (122, 226, 132),
    (255, 255, 255),
    (190, 130, 255),
]
FIREWORKS: list[Colour] = [
    (255, 205, 110),
    (255, 120, 150),
    (140, 205, 255),
    (170, 255, 170),
    (255, 170, 90),
]
WARM: Colour = (255, 205, 120)


@dataclass
class Gif:
    data: bytes
    width: int
    height: int
    duration_seconds: float


def make_gif(picture: bytes, effect: str) -> Gif:
    """CPU work of a second or two: call it in a thread."""
    if effect not in EFFECTS:
        raise ValueError(f"unknown GIF effect {effect!r}")
    with Image.open(io.BytesIO(picture)) as img:
        base = ImageOps.exif_transpose(img).convert("RGB")
    scale = min(1.0, math.sqrt(MAX_PIXELS / (base.width * base.height)))
    base = base.resize((round(base.width * scale), round(base.height * scale)), Image.Resampling.LANCZOS)
    rnd = random.Random(2027)  # the same picture always gives the same GIF
    draw = {"fireworks": _fireworks, "confetti": _confetti, "snow": _snow, "sparkle": _sparkle}[effect]
    frame = draw(base, rnd)
    data = _encode(base, [frame(n) for n in range(FRAMES)])
    return Gif(data, base.width, base.height, FRAMES * FRAME_MS / 1000)


# ---- effects: each returns the function that draws frame n -------------------------------------------


def _glow(layer: Image.Image, radius: float) -> Image.Image:
    """The layer plus a soft light around it, blurred at quarter size."""
    small = layer.resize((max(1, layer.width // 4), max(1, layer.height // 4)))
    return ImageChops.add(layer, small.filter(ImageFilter.GaussianBlur(radius)).resize(layer.size))


def _lights(base: Image.Image, rnd: random.Random, limit: int = 60) -> list[tuple[int, int, int, int]]:
    """Small bright spots (bulbs, sequins, sparks) as (x, y, phase, turns per loop)."""
    grey = base.convert("L")
    around = grey.filter(ImageFilter.BoxBlur(12))
    # brighter than its surroundings, and the brightest of its neighbours
    spots = ImageChops.subtract(grey, around).point(lambda v: 255 if v > 70 else 0)
    peaks = ImageChops.difference(grey, grey.filter(ImageFilter.MaxFilter(9))).point(
        lambda v: 0 if v else 255
    )
    found = ImageChops.multiply(spots, peaks).tobytes()
    w, h = base.size
    points = [divmod(i, w) for i, v in enumerate(found) if v]
    # not on eyes and teeth: nothing where faces usually are
    points = [(y, x) for y, x in points if not (0.12 < x / w < 0.88 and 0.2 < y / h < 0.58)]
    rnd.shuffle(points)
    kept: list[tuple[int, int]] = []
    for y, x in points:
        if all(abs(x - kx) + abs(y - ky) > 16 for kx, ky in kept):
            kept.append((x, y))
            if len(kept) == limit:
                break
    return [(x, y, rnd.randrange(FRAMES), rnd.choice((1, 2))) for x, y in kept]


def _twinkle(d: ImageDraw.ImageDraw, lights, n: int, unit: float, colour: Colour = WARM) -> None:
    for x, y, phase, turns in lights:
        level = 0.5 + 0.5 * math.sin(2 * math.pi * (turns * n + phase) / FRAMES)
        if level < 0.35:
            continue
        r = unit * (0.4 + 1.6 * level)
        # rays that thin out towards their ends
        for reach, strength in ((r, 0.35), (r * 0.65, 0.65), (r * 0.35, 1)):
            c = tuple(int(v * level * strength) for v in colour)
            d.line((x - reach, y, x + reach, y), fill=c)
            d.line((x, y - reach, x, y + reach), fill=c)
        d.ellipse((x - 1, y - 1, x + 1, y + 1), fill=tuple(int(v * level) for v in colour))


def _sky(base: Image.Image) -> Image.Image:
    """Where fireworks may show (white): dark, near the top, and off the person in the middle."""
    w, h = 96, max(1, round(96 * base.height / base.width))
    dark = base.convert("L").resize((w, h)).filter(ImageFilter.GaussianBlur(1.5))
    dark = dark.point(lambda v: max(0, min(255, (105 - v) * 5)))
    top = Image.new("L", (1, h))
    top.putdata([int(255 * max(0.0, min(1.0, (0.5 - y / h) / 0.15))) for y in range(h)])
    person = Image.new("L", (w, h), 255)
    ImageDraw.Draw(person).ellipse((w * 0.2, h * 0.19, w * 0.8, h * 1.2), fill=0)
    person = person.filter(ImageFilter.GaussianBlur(3))
    mask = ImageChops.multiply(ImageChops.multiply(dark, top.resize((w, h))), person)
    return mask.resize(base.size, Image.Resampling.BILINEAR)


def _fireworks(base: Image.Image, rnd: random.Random) -> Callable[[int], Image.Image]:
    w, h = base.size
    sky = _sky(base)
    room = sky.resize((12, 15), Image.Resampling.BOX)
    cells = sorted(
        ((room.getpixel((i, j)), rnd.random(), i, j) for i in range(12) for j in range(8)), reverse=True
    )
    centres: list[tuple[float, float]] = []
    for value, _, i, j in cells:
        x, y = (i + 0.5) * w / 12, (j + 0.5) * h / 15
        if value >= 90 and all(math.hypot(x - cx, y - cy) > w * 0.2 for cx, cy in centres):
            centres.append((x, y))
            if len(centres) == 5:
                break
    if len(centres) < 2:  # a bright or busy picture has no sky for them
        return _confetti(base, rnd)
    bursts = []
    for k, (x, y) in enumerate(centres):
        rays = [(rnd.uniform(0, 2 * math.pi), rnd.uniform(0.5, 1)) for _ in range(70)]
        start = round(k * FRAMES / len(centres))
        bursts.append((x, y, w * rnd.uniform(0.13, 0.19), start, rnd.randint(17, 21), FIREWORKS[k], rays))
    lights = _lights(base, rnd)
    sky3 = Image.merge("RGB", [sky] * 3)

    def frame(n: int) -> Image.Image:
        layer = Image.new("RGB", (w, h))
        d = ImageDraw.Draw(layer)
        for x, y, reach, start, life, colour, rays in bursts:
            t = ((n - start) % FRAMES) / life
            if t >= 1:
                continue
            fade = min(1.0, (1 - t) * 1.7)
            line = tuple(int(v * fade) for v in colour)
            tip = tuple(int((v + 255) / 2 * fade) for v in colour)
            for angle, length in rays:
                path = []
                for u in (max(0.0, t - 0.16), max(0.0, t - 0.07), t + 0.03):
                    r = reach * length * (1 - (1 - min(u, 1)) ** 3)
                    path.append((x + r * math.cos(angle), y + r * math.sin(angle) + h * 0.03 * u * u))
                d.line(path, fill=line, width=2)
                px, py = path[-1]
                d.ellipse((px - 1, py - 1, px + 1, py + 1), fill=tip)
        layer = ImageChops.multiply(_glow(layer, 5), sky3)
        _twinkle(ImageDraw.Draw(layer), lights, n, w * 0.008)
        return ImageChops.screen(base, layer)

    return frame


def _confetti(base: Image.Image, rnd: random.Random) -> Callable[[int], Image.Image]:
    w, h = base.size
    size = w * 0.013
    # each piece falls a whole number of screens per loop, so the last frame meets the first
    pieces = [
        (
            rnd.uniform(0, w),
            rnd.uniform(0, 1),
            rnd.uniform(0.6, 1.3) * size,
            rnd.choice((1, 2)),
            rnd.uniform(0, 2 * math.pi),
            rnd.choice(CONFETTI),
        )
        for _ in range(70)
    ]

    def frame(n: int) -> Image.Image:
        out = base.copy()
        d = ImageDraw.Draw(out)
        turn = 2 * math.pi * n / FRAMES
        for x0, y0, s, turns, phase, colour in pieces:
            y = ((y0 + n / FRAMES) % 1) * (h + 4 * s) - 2 * s
            x = x0 + math.sin(turn + phase) * w * 0.02
            flip = math.cos(turns * turn * 2 + phase)  # its edge towards us when 0
            a = turns * turn + phase
            ax, ay = math.cos(a) * s, math.sin(a) * s
            bx, by = -math.sin(a) * s * 0.6 * flip, math.cos(a) * s * 0.6 * flip
            shade = 0.72 + 0.28 * abs(flip)
            d.polygon(
                [
                    (x + ax + bx, y + ay + by),
                    (x - ax + bx, y - ay + by),
                    (x - ax - bx, y - ay - by),
                    (x + ax - bx, y + ay - by),
                ],
                fill=tuple(int(v * shade) for v in colour),
            )
        return out

    return frame


def _snow(base: Image.Image, rnd: random.Random) -> Callable[[int], Image.Image]:
    w, h = base.size
    flakes = [
        (rnd.uniform(0, w), rnd.uniform(0, 1), rnd.uniform(0.0016, 0.0062) * w, rnd.uniform(0, 2 * math.pi))
        for _ in range(110)
    ]

    def frame(n: int) -> Image.Image:
        layer = Image.new("RGB", (w, h))
        d = ImageDraw.Draw(layer)
        for x0, y0, r, phase in flakes:
            y = ((y0 + n / FRAMES) % 1) * (h + 4 * r) - 2 * r
            x = x0 + math.sin(2 * math.pi * n / FRAMES + phase) * w * 0.015
            c = 150 + int(105 * min(1.0, r / (0.0062 * w)))
            d.ellipse((x - r, y - r, x + r, y + r), fill=(c, c, c))
        return ImageChops.screen(base, _glow(layer, 1))

    return frame


def _sparkle(base: Image.Image, rnd: random.Random) -> Callable[[int], Image.Image]:
    w, h = base.size
    lights = _lights(base, rnd)
    # glints around the edges too, so a picture without lights still moves
    glints = []
    while len(glints) < 22:
        x, y = rnd.uniform(0, w), rnd.uniform(0, h)
        if abs(x / w - 0.5) > 0.3 or y < h * 0.16:
            glints.append((x, y, rnd.randrange(FRAMES), 1))

    def frame(n: int) -> Image.Image:
        layer = Image.new("RGB", (w, h))
        d = ImageDraw.Draw(layer)
        _twinkle(d, lights, n, w * 0.01)
        _twinkle(d, glints, n, w * 0.012, (255, 232, 180))
        return ImageChops.screen(base, _glow(layer, 2))

    return frame


# ---- encoding ----------------------------------------------------------------------------------------


def _encode(base: Image.Image, frames: list[Image.Image]) -> bytes:
    """One palette for the whole loop. Pixels the effect didn't touch keep the still picture's exact
    dots: dithering each frame afresh would make them shimmer and the file several times bigger."""
    w, h = base.size
    sample = Image.new("RGB", (w, h * 3))
    for i, f in enumerate((base, frames[0], frames[len(frames) // 2])):
        sample.paste(f, (0, h * i))
    # the effects' few bright pixels would lose their colour to the picture's many: keep places for them
    own = [v for c in CONFETTI + FIREWORKS for v in c]
    room = COLORS - len(own) // 3
    fitted = sample.quantize(room, method=Image.Quantize.MEDIANCUT).getpalette()[: room * 3]
    palette = Image.new("P", (1, 1))
    palette.putpalette(fitted + own)
    still = base.quantize(palette=palette, dither=Image.Dither.FLOYDSTEINBERG)
    out = []
    for f in frames:
        r, g, b = ImageChops.difference(base, f).split()
        touched = ImageChops.lighter(ImageChops.lighter(r, g), b).point(lambda v: 255 if v > 12 else 0)
        drawn = still.copy()
        drawn.paste(f.quantize(palette=palette, dither=Image.Dither.FLOYDSTEINBERG), mask=touched)
        out.append(drawn)
    buf = io.BytesIO()
    out[0].save(buf, "GIF", save_all=True, append_images=out[1:], duration=FRAME_MS, loop=0)
    return buf.getvalue()
