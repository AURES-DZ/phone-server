"""Render the Phone Server icon as PNGs (site/img) from the same geometry as
docs/logo/phone-server-mark.svg.

Run from the repository root: python tools/marketing/render-icon.py
Only Pillow is needed; the SVG, the Android vector and `app/src/main/assets/favicon.svg` stay the
sources of truth.
"""
from pathlib import Path
from PIL import Image, ImageDraw

BASE = 256  # geometry is always drawn in the 256-unit space, then resized
SS = 4  # supersample for clean small icons
GREEN_TOP = (139, 240, 168)
GREEN_BOTTOM = (52, 211, 153)
# Dark-blue tile with a soft top light; emerald accents (Phone Server 1.0.23 mark).
TILE_TOP = (16, 28, 48)
TILE_BOTTOM = (7, 12, 22)
PHONE = (22, 34, 58)
SCREEN = (8, 17, 31)
SPEAKER = (58, 74, 99)


def canvas():
    return Image.new("RGBA", (BASE * SS, BASE * SS), (0, 0, 0, 0))


def box(coords):
    return tuple(round(v * SS) for v in coords)


def gradient(size, top, bottom):
    """A vertical linear gradient between two RGB colours, [size] tall/wide."""
    mask = Image.linear_gradient("L").resize((size, size))
    top_img = Image.new("RGB", (size, size), top)
    bottom_img = Image.new("RGB", (size, size), bottom)
    return Image.composite(bottom_img, top_img, mask)


def paint(img, mask, colour):
    """Paints [colour] (RGB or a gradient Image) through an "L" mask onto [img]."""
    if isinstance(colour, Image.Image):
        rgb = colour.convert("RGB")
    else:
        rgb = Image.new("RGB", img.size, colour)
    img.paste(rgb, (0, 0), mask)


def mask_new():
    return Image.new("L", (BASE * SS, BASE * SS), 0)


def rounded_mask(mask, coords, radius, width=None):
    ImageDraw.Draw(mask).rounded_rectangle(box(coords), radius=radius * SS,
                                           outline=255 if width else None,
                                           fill=None if width else 255, width=round(width * SS) if width else 0)


def icon(size):
    img = canvas()
    # Tile: a dark navy blue with a soft top light.
    tile = mask_new()
    ImageDraw.Draw(tile).rounded_rectangle(box((0, 0, 256, 256)), radius=56 * SS, fill=255)
    paint(img, tile, gradient(BASE * SS, TILE_TOP, TILE_BOTTOM))

    # Phone shell.
    body = mask_new()
    rounded_mask(body, (60, 10, 196, 246), 32)
    paint(img, body, PHONE)
    frame = mask_new()
    rounded_mask(frame, (60, 10, 196, 246), 32, width=7)
    paint(img, frame, gradient(BASE * SS, GREEN_TOP, GREEN_BOTTOM))

    # Screen (slightly inset) and speaker.
    screen = mask_new()
    rounded_mask(screen, (72, 32, 184, 224), 16)
    paint(img, screen, SCREEN)
    speaker = mask_new()
    rounded_mask(speaker, (116, 19, 140, 24), 2.5)
    paint(img, speaker, SPEAKER)

    accent = gradient(BASE * SS, GREEN_TOP, GREEN_BOTTOM)

    # Broadcast: a dot with three rising arcs above it.
    dot = mask_new()
    cx, cy, r = 128 * SS, 140 * SS, 11 * SS
    ImageDraw.Draw(dot).ellipse([cx - r, cy - r, cx + r, cy + r], fill=255)
    paint(img, dot, accent)

    def arc(radius, width):
        m = mask_new()
        radius = radius * SS
        ImageDraw.Draw(m).arc([cx - radius, cy - radius, cx + radius, cy + radius],
                              start=206, end=334, fill=255, width=round(width * SS))
        paint(img, m, accent)

    arc(30, 10)
    arc(48, 10)
    arc(62, 10)

    # Server unit below the broadcast.
    unit = mask_new()
    rounded_mask(unit, (94, 178, 162, 210), 9)
    paint(img, unit, accent)
    d = ImageDraw.Draw(img)
    for x in (110, 126):
        d.ellipse([(x - 5) * SS, 189 * SS, (x + 5) * SS, 199 * SS], fill=SCREEN)
    d.rounded_rectangle(box((140, 191, 154, 197)), radius=3 * SS, fill=SCREEN)

    return img.resize((size, size), Image.LANCZOS)


def main():
    out = Path("site/img")
    out.mkdir(parents=True, exist_ok=True)
    for name, size in [("icon-192.png", 192), ("icon-512.png", 512),
                       ("phone-server-mark-512.png", 512),
                       ("apple-touch-icon.png", 180), ("favicon-32.png", 32)]:
        icon(size).save(out / name)
        print(f"{out / name}: {size}x{size}")
    icon(256).save("tools/marketing/icon-preview.png")


if __name__ == "__main__":
    main()
