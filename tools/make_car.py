#!/usr/bin/env python3
"""Render a refined top-down car asset (supersampled, gradient-shaded)."""
from PIL import Image, ImageDraw, ImageFilter
import math

S = 3                      # supersample factor
W, H = 720 * S, 1280 * S
CX = W // 2

def cubic(p0, p1, p2, p3, n=60):
    pts = []
    for i in range(n + 1):
        t = i / n
        mt = 1 - t
        x = mt**3*p0[0] + 3*mt*mt*t*p1[0] + 3*mt*t*t*p2[0] + t**3*p3[0]
        y = mt**3*p0[1] + 3*mt*mt*t*p1[1] + 3*mt*t*t*p2[1] + t**3*p3[1]
        pts.append((x, y))
    return pts

def mirror(pts):
    return [(W - x, y) for x, y in reversed(pts)]

def body_outline():
    # Right half, nose (top) -> tail (bottom). Sleek fastback sedan.
    r = []
    r += cubic((CX, 88*S), (CX+140*S, 90*S), (CX+224*S, 140*S), (CX+250*S, 270*S))
    r += cubic((CX+250*S, 270*S), (CX+264*S, 420*S), (CX+260*S, 580*S), (CX+262*S, 760*S))
    r += cubic((CX+262*S, 760*S), (CX+264*S, 930*S), (CX+256*S, 1060*S), (CX+238*S, 1145*S))
    r += cubic((CX+238*S, 1145*S), (CX+218*S, 1202*S), (CX+130*S, 1218*S), (CX, 1219*S))
    return r + mirror(r)

def canopy_outline():
    r = []
    r += cubic((CX, 398*S), (CX+104*S, 404*S), (CX+168*S, 462*S), (CX+194*S, 580*S))
    r += cubic((CX+194*S, 580*S), (CX+204*S, 700*S), (CX+198*S, 830*S), (CX+168*S, 940*S))
    r += cubic((CX+168*S, 940*S), (CX+138*S, 1012*S), (CX+72*S, 1046*S), (CX, 1048*S))
    return r + mirror(r)

def hgrad(width, height, stops):
    """Horizontal gradient image from [(pos0..1,(r,g,b)), ...]."""
    img = Image.new('RGB', (width, 1))
    px = img.load()
    for x in range(width):
        t = x / max(1, width - 1)
        for (p0, c0), (p1, c1) in zip(stops, stops[1:]):
            if p0 <= t <= p1:
                f = 0 if p1 == p0 else (t - p0) / (p1 - p0)
                px[x, 0] = tuple(int(c0[i] + (c1[i] - c0[i]) * f) for i in range(3))
                break
    return img.resize((width, height))

def masked(shape_pts, gradient_img, blur=0):
    mask = Image.new('L', (W, H), 0)
    ImageDraw.Draw(mask).polygon(shape_pts, fill=255)
    if blur:
        mask = mask.filter(ImageFilter.GaussianBlur(blur))
    out = Image.new('RGBA', (W, H), (0, 0, 0, 0))
    out.paste(gradient_img, (0, 0), mask)
    return out

img = Image.new('RGBA', (W, H), (0, 0, 0, 0))

# Soft ground shadow
shadow = Image.new('RGBA', (W, H), (0, 0, 0, 0))
sd = ImageDraw.Draw(shadow)
sd.ellipse([CX-300*S, 120*S, CX+300*S, 1260*S], fill=(0, 0, 0, 165))
shadow = shadow.filter(ImageFilter.GaussianBlur(38*S))
img.alpha_composite(shadow)

# Ambient blue glow under car
glow = Image.new('RGBA', (W, H), (0, 0, 0, 0))
gd = ImageDraw.Draw(glow)
gd.ellipse([CX-265*S, 300*S, CX+265*S, 1120*S], fill=(62, 106, 225, 52))
glow = glow.filter(ImageFilter.GaussianBlur(55*S))
img.alpha_composite(glow)

d = ImageDraw.Draw(img)
# Wheels (tucked under body edges)
for wx, wy in [(CX-272*S, 300*S), (CX+222*S, 300*S), (CX-272*S, 930*S), (CX+222*S, 930*S)]:
    d.rounded_rectangle([wx, wy, wx+50*S, wy+150*S], radius=22*S, fill=(16, 18, 22, 255))
    d.rounded_rectangle([wx+7*S, wy+10*S, wx+43*S, wy+140*S], radius=16*S, fill=(30, 34, 42, 255))

# Body: silver-graphite lateral gradient
body_grad = hgrad(W, H, [
    (0.00, (70, 78, 92)), (0.18, (128, 138, 154)), (0.36, (172, 182, 196)),
    (0.50, (204, 212, 222)), (0.64, (166, 176, 190)), (0.82, (116, 126, 142)),
    (1.00, (62, 70, 84)),
]).convert('RGBA')
img.alpha_composite(masked(body_outline(), body_grad))

d = ImageDraw.Draw(img)
# Shoulder highlight lines
for sgn in (-1, 1):
    pts = cubic((CX+sgn*238*S, 330*S), (CX+sgn*252*S, 560*S),
                (CX+sgn*250*S, 820*S), (CX+sgn*222*S, 1080*S))
    d.line(pts, fill=(245, 248, 252, 90), width=3*S)
    pts2 = cubic((CX+sgn*210*S, 250*S), (CX+sgn*228*S, 420*S),
                 (CX+sgn*226*S, 760*S), (CX+sgn*200*S, 1000*S))
    d.line(pts2, fill=(90, 100, 116, 70), width=2*S)

# Hood shut-line + front fascia shading
hood = cubic((CX-190*S, 330*S), (CX-90*S, 292*S), (CX+90*S, 292*S), (CX+190*S, 330*S))
d.line(hood, fill=(96, 106, 122, 120), width=3*S)
trunk = cubic((CX-185*S, 1085*S), (CX-90*S, 1122*S), (CX+90*S, 1122*S), (CX+185*S, 1085*S))
d.line(trunk, fill=(96, 106, 122, 110), width=3*S)

# Glass canopy
glass_grad = hgrad(W, H, [
    (0.00, (18, 24, 34)), (0.30, (44, 58, 78)), (0.47, (96, 118, 148)),
    (0.56, (58, 74, 98)), (0.78, (26, 34, 48)), (1.00, (14, 19, 28)),
]).convert('RGBA')
img.alpha_composite(masked(canopy_outline(), glass_grad))
d = ImageDraw.Draw(img)
d.line(canopy_outline() + [canopy_outline()[0]], fill=(210, 220, 234, 70), width=2*S)

# Roof panel (body-colour island inside glass)
roof_r = []
roof_r += cubic((CX, 566*S), (CX+96*S, 570*S), (CX+142*S, 612*S), (CX+150*S, 700*S))
roof_r += cubic((CX+150*S, 700*S), (CX+152*S, 800*S), (CX+138*S, 878*S), (CX+92*S, 916*S))
roof_r += cubic((CX+92*S, 916*S), (CX+58*S, 934*S), (CX+28*S, 938*S), (CX, 938*S))
roof = roof_r + mirror(roof_r)
# Panoramic glass roof (Tesla-style): dark glass, lighter than windshield
roof_grad = hgrad(W, H, [
    (0.00, (30, 40, 56)), (0.34, (66, 84, 110)),
    (0.50, (104, 126, 156)), (0.66, (62, 80, 106)), (1.00, (26, 35, 50)),
]).convert('RGBA')
img.alpha_composite(masked(roof, roof_grad))
d = ImageDraw.Draw(img)
d.line(roof + [roof[0]], fill=(240, 245, 250, 60), width=2*S)

hdr = cubic((CX-132*S, 548*S), (CX-60*S, 528*S), (CX+60*S, 528*S), (CX+132*S, 548*S))
d.line(hdr, fill=(200, 214, 232, 80), width=3*S)
rglass = cubic((CX-140*S, 962*S), (CX-60*S, 982*S), (CX+60*S, 982*S), (CX+140*S, 962*S))
d.line(rglass, fill=(200, 214, 232, 70), width=3*S)

# Glass reflection streak
streak = Image.new('RGBA', (W, H), (0, 0, 0, 0))
std = ImageDraw.Draw(streak)
std.polygon([(CX-150*S, 430*S), (CX-60*S, 410*S), (CX-120*S, 760*S), (CX-185*S, 720*S)],
            fill=(190, 215, 245, 42))
streak = streak.filter(ImageFilter.GaussianBlur(14*S))
# clip streak to canopy
cmask = Image.new('L', (W, H), 0)
ImageDraw.Draw(cmask).polygon(canopy_outline(), fill=255)
streak.putalpha(Image.composite(streak.split()[3], Image.new('L', (W, H), 0), cmask))
img.alpha_composite(streak)
d = ImageDraw.Draw(img)

# Mirrors
for sgn in (-1, 1):
    x0 = CX + sgn*238*S
    x1 = CX + sgn*292*S
    d.rounded_rectangle([min(x0, x1), 468*S, max(x0, x1), 512*S], radius=18*S,
                        fill=(150, 160, 176, 255))
    d.rounded_rectangle([min(x0, x1)+6*S, 476*S, max(x0, x1)-6*S, 504*S], radius=12*S,
                        fill=(52, 66, 86, 255))

# Slim headlights
for sgn in (-1, 1):
    pts = cubic((CX+sgn*88*S, 128*S), (CX+sgn*168*S, 138*S),
                (CX+sgn*214*S, 178*S), (CX+sgn*232*S, 232*S))
    d.line(pts, fill=(150, 190, 255, 110), width=17*S)
    d.line(pts, fill=(240, 247, 255, 240), width=8*S)
# Full-width tail light bar (subtle red)
tail = cubic((CX-205*S, 1168*S), (CX-100*S, 1206*S), (CX+100*S, 1206*S), (CX+205*S, 1168*S))
d.line(tail, fill=(255, 70, 70, 90), width=15*S)
d.line(tail, fill=(255, 96, 96, 220), width=6*S)

# Door cut lines (very subtle)
for sgn in (-1, 1):
    for y0, y1 in [(560, 760), (790, 980)]:
        pts = cubic((CX+sgn*252*S, y0*S), (CX+sgn*258*S, (y0+y1)//2*S),
                    (CX+sgn*256*S, (y0+y1)//2*S), (CX+sgn*248*S, y1*S))
        d.line(pts, fill=(80, 90, 106, 60), width=2*S)

img = img.resize((720, 1280), Image.LANCZOS)
import os; os.makedirs('app/src/main/res/drawable-nodpi', exist_ok=True); out = 'app/src/main/res/drawable-nodpi/car_top.png'
img.save(out, optimize=True)
print('saved', out, img.size)
