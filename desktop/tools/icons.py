"""Draws Harmony for Windows' icons from the mark in desktop/icon.svg.

Every size is drawn on its own (8x oversampled, then box-filtered down), so
the small ones stay sharp: the rounded square sits on whole pixels and the
H's bars never get thinner than about two pixels.

    python3 desktop/tools/icons.py
"""
from pathlib import Path

from PIL import Image, ImageDraw

AMBER = (0xF3, 0xA3, 0x11, 255)
INK = (0x1A, 0x14, 0x03, 255)
OVER = 8
ROOT = Path(__file__).resolve().parent.parent

# The mark, in icon.svg's 108-unit box: the square is 5..103, the H three round-capped bars.
BARS = [((45, 34), (34, 74)), ((74, 34), (63, 74)), ((39.5, 54), (68.5, 54))]
STROKE = 12.5


def mark(size: int, margin: float | None = None, canvas: tuple[int, int] | None = None) -> Image.Image:
    """The mark [size] pixels square (the square's margin in pixels, default as in the svg)."""
    w, h = canvas or (size, size)
    big = Image.new("RGBA", (w * OVER, h * OVER), (0, 0, 0, 0))
    d = ImageDraw.Draw(big)
    m = round(size * 5 / 108) if margin is None else margin
    ox, oy = (w - size) / 2, (h - size) / 2
    x0, y0 = round(ox + m), round(oy + m)
    x1, y1 = round(ox + size - m), round(oy + size - m)
    side = x1 - x0
    d.rounded_rectangle([x0 * OVER, y0 * OVER, x1 * OVER - 1, y1 * OVER - 1], radius=side * 24 / 98 * OVER, fill=AMBER)
    u = side / 98

    def p(x, y):
        return ((x0 + (x - 5) * u) * OVER, (y0 + (y - 5) * u) * OVER)

    width = max(STROKE * u, min(2.0, side / 7)) * OVER
    for a, b in BARS:
        (ax, ay), (bx, by) = p(*a), p(*b)
        d.line([ax, ay, bx, by], fill=INK, width=round(width))
        for cx, cy in ((ax, ay), (bx, by)):
            r = width / 2
            d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=INK)
    return big.reduce(OVER)


def main():
    sizes = [16, 20, 24, 32, 40, 48, 64, 96, 128, 256]
    images = {s: mark(s) for s in sizes}
    images[256].save(ROOT / "icon.ico", sizes=[(s, s) for s in sizes], append_images=[images[s] for s in sizes[:-1]])
    res = ROOT / "src/main/resources/icons"
    res.mkdir(parents=True, exist_ok=True)
    for s in sizes:
        images[s].save(res / f"harmony-{s}.png")
    images[256].save(ROOT / "src/main/resources/harmony-icon.png")
    assets = ROOT / "msix/Assets"
    mark(44, margin=2).save(assets / "Square44x44Logo.png")
    mark(50, margin=2).save(assets / "StoreLogo.png")
    mark(106, canvas=(150, 150)).save(assets / "Square150x150Logo.png")
    mark(100, canvas=(310, 150)).save(assets / "Wide310x150Logo.png")


if __name__ == "__main__":
    main()
