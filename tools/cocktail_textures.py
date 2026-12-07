"""Cross sections of fresh fruit and end-grain cork for the tiki counter."""
from io import BytesIO

import numpy as np
from PIL import Image
from scipy import ndimage


def counter_texture(name):
    rng = np.random.default_rng({'orange': 38, 'lime': 63, 'lemon': 92, 'cork': 16}[name])
    size = 1024
    y, x = (np.indices((size, size)) + .5) / size * 2 - 1
    grain = rng.standard_normal(x.shape).astype('f')
    if name == 'cork':
        pores = ndimage.gaussian_filter(grain, 2)
        chips = ndimage.gaussian_filter(grain, 8)
        light = (4*grain + 120*pores + 295*chips - 31*(pores < -.17))
        rgb = np.array([195, 145, 93]) + light[..., None]
    else:
        radius, angle = np.hypot(x, y), np.arctan2(y, x)
        palette = {'orange': ([251,147,38], [229,112,28]),
                   'lime': ([188,211,88], [97,151,49]),
                   'lemon': ([251,217,90], [240,188,49])}
        flesh, skin = map(np.array, palette[name])
        # Elongated juice vesicles radiate from the core, with cream membranes
        # between lobes. Keep the rind grain at its own smaller scale.
        u = (angle / (2*np.pi) + .5) * 440
        v = radius * 97
        cells = rng.uniform(-1,1,(101,440))
        vesicles = ndimage.map_coordinates(cells, [v,u], order=1, mode='grid-wrap')
        pulp = (flesh + (vesicles*24 + 3*grain)[...,None]).clip(0,255)
        divisions = np.abs(np.sin(angle*5 + .055*np.sin(3*angle+radius*4)))
        membrane = np.maximum(np.clip(1-divisions*radius*14,0,1), np.clip((.11-radius)*15,0,1))
        membrane = np.maximum(membrane,np.clip((radius-.85)*70,0,1))
        rgb = pulp + (np.array([255,242,187])-pulp)*membrane[...,None]*.87
        peel = np.clip((radius-.927)*90,0,1)[...,None]
        rgb = rgb*(1-peel) + (skin+grain[...,None]*7)*peel
    out = BytesIO()
    Image.fromarray(rgb.clip(0,255).astype('u1')).save(out,'JPEG',quality=94,subsampling=0)
    return out.getvalue()
