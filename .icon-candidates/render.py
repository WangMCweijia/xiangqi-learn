from PIL import Image, ImageDraw, ImageFont
import os

S = 1024
OUT = "/workspace/.icon-candidates/pil"
os.makedirs(OUT, exist_ok=True)

CANDIDATES = [
    "/usr/share/fonts/opentype/noto/NotoSerifCJK-Bold.ttc",
    "/usr/share/fonts/opentype/noto/NotoSerifCJK-SemiBold.ttc",
    "/usr/share/fonts/opentype/noto/NotoSerifCJK-Medium.ttc",
    "/usr/share/fonts/opentype/noto-cjk-otf/NotoSerifCJKsc-Regular.otf",
]
SERIF = next(p for p in CANDIDATES if os.path.exists(p))

RED = (176, 58, 46)
IVORY = (246, 241, 231)
INK = (23, 22, 26)


def canvas(bg):
    img = Image.new("RGB", (S, S), bg)
    return img, ImageDraw.Draw(img)


def fit_char(d, ch, cx, cy, target_h, fill):
    lo, hi = 10, 1000
    for _ in range(22):
        mid = (lo + hi) // 2
        f = ImageFont.truetype(SERIF, mid)
        b = d.textbbox((0, 0), ch, font=f)
        if (b[3] - b[1]) < target_h:
            lo = mid
        else:
            hi = mid
    f = ImageFont.truetype(SERIF, lo)
    b = d.textbbox((0, 0), ch, font=f)
    w, h = b[2] - b[0], b[3] - b[1]
    d.text((cx - w / 2 - b[0], cy - h / 2 - b[1]), ch, font=f, fill=fill)


def piece(d, cx, cy, r, body, line, ring_ratio=0.83, ring_w=14):
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=body)
    ri = int(r * ring_ratio)
    d.ellipse([cx - ri, cy - ri, cx + ri, cy + ri], outline=line, width=ring_w)


def save(img, name):
    img.save(f"{OUT}/{name}.png")
    print("saved", name)


# A 红底白子
img, d = canvas(RED)
piece(d, 512, 512, 400, IVORY, RED)
fit_char(d, "兵", 512, 512, 400, RED)
save(img, "A_piece")

# B 墨底 + 米白书 + 红子
img, d = canvas(INK)
d.rounded_rectangle([120, 838, 904, 1000], radius=18, fill=IVORY)
d.line([200, 900, 824, 900], fill=(201, 190, 176), width=10)
d.line([200, 948, 824, 948], fill=(201, 190, 176), width=10)
piece(d, 512, 452, 352, RED, IVORY, 0.83, 14)
fit_char(d, "兵", 512, 452, 352, IVORY)
save(img, "B_book")

# C 红底 + 白子 + 摊开的书
img, d = canvas(RED)
d.polygon([(150, 962), (474, 916), (474, 1016), (150, 1016)], fill=IVORY)
d.polygon([(874, 962), (550, 916), (550, 1016), (874, 1016)], fill=IVORY)
piece(d, 512, 430, 344, IVORY, RED, 0.84, 14)
fit_char(d, "兵", 512, 430, 344, RED)
save(img, "C_open_book")

# D 墨底 + 三级台阶 + 红子
img, d = canvas(INK)
d.rounded_rectangle([110, 886, 914, 966], radius=10, fill=IVORY)
d.rounded_rectangle([212, 800, 812, 880], radius=10, fill=IVORY)
d.rounded_rectangle([314, 714, 710, 794], radius=10, fill=IVORY)
piece(d, 512, 508, 206, RED, IVORY, 0.82, 11)
fit_char(d, "兵", 512, 508, 200, IVORY)
save(img, "D_steps")

# 预览拼图 2x2
names = ["A_piece", "B_book", "C_open_book", "D_steps"]
sheet = Image.new("RGB", (S, S), (255, 255, 255))
for i, n in enumerate(names):
    im = Image.open(f"{OUT}/{n}.png").resize((S // 2, S // 2), Image.LANCZOS)
    sheet.paste(im, ((i % 2) * S // 2, (i // 2) * S // 2))
sheet.save("/workspace/.icon-candidates/pil/sheet.png")
print("ok")
