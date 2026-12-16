from PIL import Image, ImageDraw, ImageFilter
import os, math

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = 512

def bezier(p0, p1, p2, p3, n=40):
    pts = []
    for i in range(n + 1):
        t = i / n
        mt = 1 - t
        x = mt**3 * p0[0] + 3 * mt**2 * t * p1[0] + 3 * mt * t**2 * p2[0] + t**3 * p3[0]
        y = mt**3 * p0[1] + 3 * mt**2 * t * p1[1] + 3 * mt * t**2 * p2[1] + t**3 * p3[1]
        pts.append((x, y))
    return pts

def gradient(size, top, bottom, horizontal=False):
    w, h = size
    img = Image.new('RGB', size, top)
    px = img.load()
    for y in range(h):
        for x in range(w):
            t = (x / (w - 1)) if horizontal else (y / (h - 1))
            t = max(0.0, min(1.0, t))
            px[x, y] = tuple(int(top[i] + (bottom[i] - top[i]) * t) for i in range(3))
    return img

def rounded_mask(size, radius, circle=False):
    mask = Image.new('L', size, 0)
    d = ImageDraw.Draw(mask)
    if circle:
        d.ellipse((0, 0, size[0] - 1, size[1] - 1), fill=255)
    else:
        d.rounded_rectangle((0, 0, size[0] - 1, size[1] - 1), radius=radius, fill=255)
    return mask

def make_icon(circle=False):
    bg = gradient((S, S), (46, 22, 14), (14, 9, 8))
    # subtle radial glow
    glow = Image.new('RGB', (S, S), (0, 0, 0))
    gp = glow.load()
    cx, cy = 256, 265
    for y in range(S):
        for x in range(S):
            dist = math.hypot(x - cx, y - cy) / 260.0
            v = max(0.0, 1.0 - dist)
            v = v * v
            gp[x, y] = (int(120 * v), int(48 * v), int(16 * v))
    bg = Image.blend(bg, Image.new('RGB', (S, S), (0, 0, 0)), 0.0)
    # additive-ish glow via screen blend
    bpx = bg.load(); gpx = glow.load()
    for y in range(S):
        for x in range(S):
            b = bpx[x, y]; g = gpx[x, y]
            bpx[x, y] = tuple(min(255, b[i] + g[i]) for i in range(3))

    # outer flame
    outer = []
    outer += bezier((256, 432), (160, 420), (108, 334), (142, 244))
    outer += bezier((142, 244), (164, 188), (204, 152), (250, 74))
    outer += bezier((250, 74), (274, 134), (364, 176), (380, 256))
    outer += bezier((380, 256), (396, 340), (350, 420), (256, 432))
    # inner flame
    inner = []
    inner += bezier((256, 414), (204, 404), (180, 354), (206, 304))
    inner += bezier((206, 304), (224, 268), (246, 238), (262, 196))
    inner += bezier((262, 196), (282, 242), (326, 276), (316, 332))
    inner += bezier((316, 332), (310, 378), (286, 406), (256, 414))

    def layer(points, top_color, bottom_color, blur=0):
        mask = Image.new('L', (S, S), 0)
        ImageDraw.Draw(mask).polygon(points, fill=255)
        if blur:
            mask = mask.filter(ImageFilter.GaussianBlur(blur))
        grad = gradient((S, S), top_color, bottom_color)
        layer = Image.new('RGBA', (S, S), (0, 0, 0, 0))
        layer.paste(grad, (0, 0), mask)
        return layer

    img = bg.convert('RGBA')
    # soft shadow/glow behind flame
    shadow = layer(outer, (255, 106, 42), (255, 61, 46), blur=22)
    shadow.putalpha(shadow.getchannel('A').point(lambda a: int(a * 0.35)))
    img = Image.alpha_composite(img, shadow)
    img = Image.alpha_composite(img, layer(outer, (255, 176, 92), (255, 61, 46)))
    img = Image.alpha_composite(img, layer(inner, (255, 236, 170), (255, 122, 46)))

    # border / mask
    mask = rounded_mask((S, S), 118, circle=circle)
    out = Image.new('RGBA', (S, S), (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)
    # thin border
    border = Image.new('RGBA', (S, S), (0, 0, 0, 0))
    bd = ImageDraw.Draw(border)
    if circle:
        bd.ellipse((4, 4, S - 5, S - 5), outline=(120, 58, 32, 200), width=6)
    else:
        bd.rounded_rectangle((4, 4, S - 5, S - 5), radius=114, outline=(120, 58, 32, 200), width=6)
    out = Image.alpha_composite(out, border)
    return out

base = make_icon(False)
round_icon = make_icon(True)
sizes = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}
for name, px in sizes.items():
    d = os.path.join(ROOT, 'res', 'mipmap-' + name)
    os.makedirs(d, exist_ok=True)
    base.resize((px, px), Image.LANCZOS).save(os.path.join(d, 'ic_launcher.png'))
    round_icon.resize((px, px), Image.LANCZOS).save(os.path.join(d, 'ic_launcher_round.png'))
print('icons generated')
