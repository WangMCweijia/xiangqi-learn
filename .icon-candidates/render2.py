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
PAPER = (233, 224, 210)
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


def piece(d, cx, cy, r, body, line, ring_ratio=0.83, ring_w=13):
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=body)
    ri = int(r * ring_ratio)
    d.ellipse([cx - ri, cy - ri, cx + ri, cy + ri], outline=line, width=ring_w)


def save(img, name):
    img.save(f"{OUT}/{name}.png")
    print("saved", name)


# A 红底白子（缩到安全区）
img, d = canvas(RED)
piece(d, 512, 512, 342, IVORY, RED, 0.84, 13)
fit_char(d, "兵", 512, 512, 342, RED)
save(img, "A_piece")

# B 墨底：竖立的棋书 + 棋子压住书边
img, d = canvas(INK)
d.rounded_rectangle([168, 300, 468, 856], radius=10, fill=IVORY)
d.line([436, 322, 436, 834], fill=PAPER, width=9)
d.line([206, 356, 400, 356], fill=PAPER, width=9)
d.line([206, 396, 400, 396], fill=PAPER, width=9)
piece(d, 632, 604, 242, RED, IVORY, 0.82, 11)
fit_char(d, "兵", 632, 604, 240, IVORY)
save(img, "B_book")

# C 红底：棋子站在摊开的书上
img, d = canvas(RED)
d.polygon([(108, 1004), (498, 872), (498, 1024), (108, 1024)], fill=IVORY)
d.polygon([(916, 1004), (526, 872), (526, 1024), (916, 1024)], fill=IVORY)
piece(d, 512, 540, 318, IVORY, RED, 0.84, 13)
fit_char(d, "兵", 512, 540, 318, RED)
save(img, "C_open_book")

# D 墨底：粗台阶 + 大棋子
img, d = canvas(INK)
d.rounded_rectangle([96, 878, 928, 978], radius=14, fill=IVORY)
d.rounded_rectangle([212, 772, 812, 866], radius=14, fill=IVORY)
d.rounded_rectangle([330, 666, 694, 760], radius=14, fill=IVORY)
piece(d, 512, 420, 244, RED, IVORY, 0.82, 11)
fit_char(d, "兵", 512, 420, 242, IVORY)
save(img, "D_steps")

# 预览拼图
names = ["A_piece", "B_book", "C_open_book", "D_steps"]
sheet = Image.new("RGB", (S, S), (255, 255, 255))
for i, n in enumerate(names):
    im = Image.open(f"{OUT}/{n}.png").resize((S // 2, S // 2), Image.LANCZOS)
    sheet.paste(im, ((i % 2) * S // 2, (i // 2) * S // 2))
sheet.save("/workspace/.icon-candidates/pil/sheet2.png")
print("ok")
