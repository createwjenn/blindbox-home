"""Stable shop prices shared by asset generators: coins in steps of ten."""
def shop_price(kind, width, height, depth):
    if kind == 'frame': return 20
    if kind in ('chair', 'sofa'): return 60 if width >= .75 or height >= 1 else 50
    if kind == 'shelf': return 60 if height >= 1 else 50
    if kind == 'table': return 50 if width >= .65 or width * depth >= .25 else 40
    if kind == 'rug': return 50
    if kind == 'lamp': return 40 if height >= .65 else 30
    if kind in ('sculpt', 'sculpture'): return 40
    return 30
