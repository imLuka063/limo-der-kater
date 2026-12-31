"""Erzeugt App-Symbol, Kater-Zeichen und TV-Banner aus einer gemeinsamen Geometrie.

Idee: Der Katerkopf ist eine Zitronenscheibe, die Nase ein Play-Dreieck.
Aufruf im Projektordner:  python tools/symbole_erzeugen.py   (braucht Pillow)
"""
import math
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

RES = Path(__file__).resolve().parent.parent / "app/src/main/res"
SCHALE, WEISS, FLEISCH, DUNKEL = "#F7D947", "#FFF8DC", "#F9CE2B", "#0E1012"
OBSIDIAN = "#0E1012"


def kreis(r, n=96, cx=0.0, cy=0.0):
    return [(cx + r * math.cos(2 * math.pi * i / n), cy + r * math.sin(2 * math.pi * i / n)) for i in range(n)]


def rund(punkte, r, n=6):
    """Ecken eines Vielecks mit quadratischen Bögen abrunden."""
    out = []
    for i, p in enumerate(punkte):
        a, b = punkte[i - 1], punkte[(i + 1) % len(punkte)]
        def zu(q):
            d = math.dist(p, q); k = min(r, d / 2) / d
            return (p[0] + (q[0] - p[0]) * k, p[1] + (q[1] - p[1]) * k)
        s, e = zu(a), zu(b)
        for j in range(n + 1):
            t = j / n
            out.append(tuple((1 - t) ** 2 * s[k] + 2 * t * (1 - t) * p[k] + t * t * e[k] for k in (0, 1)))
    return out


def segment(i, anzahl=8, innen=5.0, aussen=33.5, spalt=1.5):
    """Ein Fruchtsegment mit gleich breitem Steg zum Nachbarn."""
    m, halb = 2 * math.pi * (i + .5) / anzahl - math.pi / 2, math.pi / anzahl
    def punkt(r, seite):
        w = m + seite * (halb - math.asin(min(.95, spalt / r)))
        return (r * math.cos(w), r * math.sin(w))
    bogen = [punkt(aussen, -1 + 2 * k / 12) for k in range(13)]
    return rund([punkt(innen, 0)] + bogen, 2.2, 4)


def auge(cx):
    """Mandelform, leicht nach außen angehoben."""
    b, h, neig = 9.2, 6.6, .24 * (1 if cx > 0 else -1)
    ps = [(-b + 2 * b * k / 20, -h * math.sin(math.pi * k / 20)) for k in range(21)]
    ps += [(b - 2 * b * k / 20, h * math.sin(math.pi * k / 20)) for k in range(1, 20)]
    c, s = math.cos(-neig), math.sin(-neig)
    return [(cx + x * c - y * s, -5 + x * s + y * c) for x, y in ps]


def ohr(s, klein=False):
    p = [(s * 38, -8), (s * 35, -50), (s * 7, -37)] if not klein else [(s * 32, -24), (s * 31, -40.5), (s * 18, -34)]
    return rund(p, 5 if not klein else 2.5)


# (Farbe, Vieleck) in Zeichenreihenfolge; Einheit: Kopfradius 40
KOPF = [(SCHALE, ohr(-1)), (SCHALE, ohr(1)), (SCHALE, kreis(40)), (WEISS, kreis(36.2))]
KOPF += [(FLEISCH, segment(i)) for i in range(8)]
GESICHT = [(DUNKEL, auge(-15.5)), (DUNKEL, auge(15.5))]
PUPILLEN = []
for cx in (-15.5, 15.5):
    PUPILLEN.append((SCHALE, [(cx + 1.7 * math.cos(a) * abs(math.cos(a)) ** .3, -5 + 5.3 * math.sin(a)) for a in [2 * math.pi * k / 32 for k in range(32)]]))
NASE = [(DUNKEL, rund([(-6, 7), (-6, 21), (7.5, 14)], 2.4))]
KATER = KOPF + GESICHT + PUPILLEN + NASE


def pfad(ps, f, cx, cy):
    return "M" + "L".join(f"{cx + x * f:.2f},{cy + y * f:.2f}" for x, y in ps) + "Z"


def vektor(name, groesse, formen, f, cy=None):
    c = groesse / 2; cy = cy or c
    zeilen = [f'    <path android:fillColor="{farbe}" android:pathData="{pfad(ps, f, c, cy)}" />' for farbe, ps in formen]
    (RES / "drawable" / f"{name}.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n<!-- Erzeugt mit tools/symbole_erzeugen.py -->\n'
        f'<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="{groesse}dp" android:height="{groesse}dp" android:viewportWidth="{groesse}" android:viewportHeight="{groesse}">\n'
        + "\n".join(zeilen) + "\n</vector>\n", encoding="utf-8")


def mono(name, groesse, f, cy):
    """Einfarbig: Umriss mit ausgestanzten Augen und Play-Nase (evenOdd)."""
    c = groesse / 2
    teile = [ohr(-1), ohr(1), kreis(40)]
    loecher = [auge(-15.5), auge(15.5), NASE[0][1]]
    koerper = "".join(f'    <path android:fillColor="#FFFFFF" android:pathData="{pfad(p, f, c, cy)}" />\n' for p in teile[:2])
    # Ohren liegen außerhalb der Löcher, deshalb genügt evenOdd nur für den Kopf.
    koerper += f'    <path android:fillColor="#FFFFFF" android:fillType="evenOdd" android:pathData="{pfad(teile[2], f, c, cy)}{"".join(pfad(p, f, c, cy) for p in loecher)}" />\n'
    (RES / "drawable" / f"{name}.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n<!-- Erzeugt mit tools/symbole_erzeugen.py -->\n'
        f'<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="{groesse}dp" android:height="{groesse}dp" android:viewportWidth="{groesse}" android:viewportHeight="{groesse}">\n{koerper}</vector>\n', encoding="utf-8")


def male(draw, formen, f, cx, cy):
    for farbe, ps in formen:
        draw.polygon([(cx + x * f, cy + y * f) for x, y in ps], fill=farbe)


def banner(breite, ordner):
    k = 4; w, h = breite * k, breite * k * 9 // 16
    bild = Image.new("RGB", (w, h), OBSIDIAN)
    d = ImageDraw.Draw(bild)
    male(d, KATER, h * .0072, w * .245, h * .535)
    schrift = str(RES / "font/atkinson_next.ttf")
    def text(t, x, y, px, gewicht, farbe):
        f = ImageFont.truetype(schrift, int(px)); f.set_variation_by_axes([gewicht])
        d.text((x, y), t, font=f, fill=farbe, anchor="ls")
    text("Limo", w * .475, h * .525, h * .32, 750, "#F4F2EB")
    text("der Kater", w * .48, h * .725, h * .155, 550, SCHALE)
    ziel = RES / ordner; ziel.mkdir(exist_ok=True)
    bild.resize((breite, breite * 9 // 16), Image.LANCZOS).save(ziel / "banner.png", optimize=True)


vektor("ic_kater", 96, KATER, 1.0, 52)
vektor("ic_launcher_vordergrund", 108, KATER, .68, 56.5)
mono("ic_kater_mono", 24, .25, 13.2)
mono("ic_launcher_mono", 108, .68, 56.5)
banner(320, "drawable-xhdpi")
banner(640, "drawable-xxxhdpi")
