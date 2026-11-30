# Thurea's visual hierarchy (Bend): one type scale, spacing and shape set for every app.
#
# Two shape families share the same roles:
#   0 standard   — the calm default: a 1.15 type ratio on a 15 px body, 16 px cards.
#   1 expressive — Material You Expressive: a 1.2 ratio on a 16 px body, heavier headings,
#                  rounder shapes (×7/4) and taller touch targets.
#
# Every number is computed here, from the ratio, the body size and each role's step on the
# scale; design/generate.py turns the list into CSS (the Thurea window, the extension) and
# Java (Android), and design/tokens.json keeps the result so builds don't need Bend.
# Both families run in parallel on HVM. Output: one flat list, family by family, in the order
# design/generate.py names them (ROLES × [size, line, weight, tracking] then SHAPES).

# ── The scale ──
def ratio_num(f):
  if f == 0:
    return 23
  else:
    return 6

def ratio_den(f):
  if f == 0:
    return 20
  else:
    return 5

def body(f):
  if f == 0:
    return 15
  else:
    return 16

# Steps on the scale: display, headline, title, body, label, caption.
def step(r):
  switch r:
    case 0:
      return 4
    case 1:
      return 3
    case 2:
      return 1
    case 3:
      return 0
    case 4:
      return 0
    case _:
      return 0

# label and caption sit below the body: 1 and 2 steps down.
def down(r):
  if r == 4:
    return 1
  elif r == 5:
    return 2
  else:
    return 0

# value × (num/den)^k, in hundredths of a pixel, rounded at every step.
def up(v, num, den, k):
  if k == 0:
    return v
  else:
    return up((v * num + den / 2) / den, num, den, k - 1)

def dn(v, num, den, k):
  if k == 0:
    return v
  else:
    return dn((v * den + num / 2) / num, num, den, k - 1)

def max(a, b):
  if a > b:
    return a
  else:
    return b

# Font size in px: never under 12 (the smallest size that stays readable on every screen).
def size(f, r):
  v = dn(up(body(f) * 100, ratio_num(f), ratio_den(f), step(r)), ratio_num(f), ratio_den(f), down(r))
  return max((v + 50) / 100, 12)

# Line height: tight for big type, open for reading; on a 2 px grid.
def leading(r):
  if r < 2:
    return 118
  elif r == 2:
    return 130
  else:
    return 150

def line(f, r):
  lh = (size(f, r) * leading(r) + 50) / 100
  return lh + (lh % 2)

# Weight: headings get heavier the higher they sit; expressive leans in harder.
def weight(f, r):
  if r == 3:
    return 400
  elif r > 3:
    return 600 + f * 50
  else:
    return 550 + step(r) * 50 + f * 50

# Tracking in thousandths of an em, offset by 1000 (Bend numbers are unsigned):
# big type pulls in, the small uppercase caption opens up.
def tracking(r):
  switch r:
    case 0:
      return 1000 - 22
    case 1:
      return 1000 - 16
    case 2:
      return 1000 - 8
    case 3:
      return 1000
    case 4:
      return 1000 + 4
    case _:
      return 1000 + 70

# ── Shapes and space, on a 2 px grid ──
# card radius, control radius, icon tile radius, button height, touch row height,
# card padding, gap between sections.
def shape_std(i):
  switch i:
    case 0:
      return 16
    case 1:
      return 10
    case 2:
      return 12
    case 3:
      return 36
    case 4:
      return 64
    case 5:
      return 20
    case _:
      return 34

def even(x):
  return x + (x % 2)

def shape(f, i):
  s = shape_std(i)
  if f == 0:
    return s
  elif i < 3:
    return even((s * 7 + 2) / 4)
  else:
    return even((s * 6 + 2) / 5)

# ── Assembly: the two families in parallel ──
def role(f, r):
  return [size(f, r), line(f, r), weight(f, r), tracking(r)]

def roles(f, r):
  if r == 6:
    return []
  else:
    return List/concat(role(f, r), roles(f, r + 1))

def shapes(f, i):
  if i == 7:
    return []
  else:
    return List/concat([shape(f, i)], shapes(f, i + 1))

def family(f):
  return List/concat(roles(f, 0), shapes(f, 0))

def main():
  return List/concat(family(0), family(1))
