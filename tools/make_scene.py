import math, random, sys, os
import numpy as np
from PIL import Image, ImageDraw, ImageFilter
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
W, H = 520, 380
rng = np.random.default_rng(7)
# wood-ish background
y = np.arange(H)[:, None]; x = np.arange(W)[None, :]
grain = np.sin(y / 3.1 + 2.0 * np.sin(x / 90.0) + 0.6 * np.sin(y / 17.0)) * 0.5 + 0.5
noise = rng.normal(0, 1, (H, W))
base = np.stack([196 + 22 * grain, 160 + 18 * grain, 118 + 14 * grain], -1) + noise[..., None] * 5
img = Image.fromarray(np.clip(base, 0, 255).astype(np.uint8))
cx, cy, R = 262, 205, 120
def r_of(t):
    top = -math.pi / 2
    d = (t - top + math.pi) % (2 * math.pi) - math.pi
    bot = (t - math.pi / 2 + math.pi) % (2 * math.pi) - math.pi
    return R * (1 + 0.06 * math.cos(2 * t)) - 0.20 * R * math.exp(-(d / 0.32) ** 2) - 0.05 * R * math.exp(-(bot / 0.4) ** 2)
pts = [(cx + r_of(t) * math.cos(t) * 1.04, cy + r_of(t) * math.sin(t)) for t in np.linspace(-math.pi, math.pi, 720, endpoint=False)]
# shadow
sh = Image.new("L", (W, H), 0); ImageDraw.Draw(sh).polygon([(px + 16, py + 14) for px, py in pts], fill=110)
sh = sh.filter(ImageFilter.GaussianBlur(14))
arr = np.asarray(img).astype(float) * (1 - np.asarray(sh)[..., None] / 255.0)
img = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8))
# apple body with shading
mask = Image.new("L", (W, H), 0); ImageDraw.Draw(mask).polygon(pts, fill=255)
lx, ly = cx - 45, cy - 50
d = np.sqrt((x - lx) ** 2 + (y - ly) ** 2) / (R * 1.6)
d = np.clip(d, 0, 1)
body = np.stack([215 - 120 * d, 40 - 25 * d + 30 * (1 - d) ** 6, 38 - 20 * d], -1)
streak = np.sin((x - cx) / 6.0 + np.sin(y / 30.0)) * 6
body[..., 0] += streak
spec = np.exp(-(((x - (cx - 55)) / 22.0) ** 2 + ((y - (cy - 60)) / 14.0) ** 2)) * 120
body += spec[..., None]
body += noise[..., None] * 3
bodyimg = Image.fromarray(np.clip(body, 0, 255).astype(np.uint8))
img.paste(bodyimg, (0, 0), mask.filter(ImageFilter.GaussianBlur(0.8)))
# stem and leaf
dr = ImageDraw.Draw(img)
top = (cx, cy - r_of(-math.pi / 2) + 6)
dr.line([top, (cx + 6, top[1] - 26), (cx + 14, top[1] - 44)], fill=(92, 60, 32), width=7, joint="curve")
leaf = [(cx + 14, top[1] - 36), (cx + 50, top[1] - 60), (cx + 92, top[1] - 52), (cx + 56, top[1] - 30)]
dr.polygon(leaf, fill=(86, 142, 58)); dr.line([leaf[0], leaf[2]], fill=(60, 105, 40), width=2)
img.save(os.path.join(out, "demo-input.png"))
# seeds along body outline (clockwise from left), cursor path follows boundary
with open(os.path.join(out, "outline.txt"), "w") as f:
    for px, py in pts[::4]:
        f.write(f"{px:.1f} {py:.1f}\n")
print("ok", len(pts[::4]))
