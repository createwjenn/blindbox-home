"""Bay surface in Blender coordinates (+Y toward the East Bay, Z up)."""
from functools import lru_cache

import numpy as np
from PIL import Image

# Spend most of the texels inside the bridge spans. The outer skirt meets the sky.
METRES = [-176, -48, 48, 176]
UV = [0, .17, .83, 1]
WATER_Z = -12.


def grid_indices(width, height):
    corner = (np.arange(height - 1)[:, None] * width + np.arange(width - 1)).ravel()
    return np.stack((corner, corner + 1, corner + width + 1,
                     corner, corner + width + 1, corner + width), axis=1).reshape(-1, 3)


def water_geometry():
    x, y = np.meshgrid(METRES, METRES)
    u, v = np.meshgrid(UV, UV)
    return (np.stack((x, y, np.full_like(x, WATER_Z)), axis=-1).reshape(-1, 3),
            np.stack((u, v), axis=-1).reshape(-1, 2), grid_indices(4, 4))


def coast_geometry():
    """One sloping East Bay shore and one wooded island at the bridge anchorage."""
    pieces = []
    for island in (False, True):
        if island:
            x, y = np.meshgrid(np.linspace(-55, -32, 100), np.linspace(48, 66, 76))
            radius = ((x + 43.5 + .13 * (y - 56)) / 9.3)**2 + ((y - 56.5) / 6.7)**2
            height = 3.2 * (1 - radius) + .27*np.sin(x*1.3 + y*.63) + .17*np.sin(y*2.1)
        else:
            x, depth = np.meshgrid(np.linspace(-155, 155, 191), np.linspace(-3, 40, 28))
            shore = 105 + 6*np.sin(x*.062) + 4*np.sin(x*.11 + .4)
            y = shore + depth
            hill = 5.8 + 2.5*np.sin(x*.061 + depth*.05) + 1.4*np.sin(x*.17 - depth*.08)
            height = hill * (1 - np.exp(-depth / 8)) + .27*np.sin(x*.73 + y*.52)
        faces = grid_indices(x.shape[1], x.shape[0])
        faces = faces[height.ravel()[faces].max(axis=1) > -.12]
        # Detail is baked in linear vertex color so the distant banks need no texture fetch.
        slope_y, slope_x = np.gradient(height, axis=(0, 1))
        sun = np.clip(.6*slope_y - .9*slope_x, -.8, 1)
        scrub = np.sin(x*3.7+y*2.8)*np.cos(y*3.2-x*.9) + .55*np.sin(x*1.4-y*2.3)
        green = np.array([69, 90, 79] if island else [124, 146, 151])
        stone = np.array([117, 112, 95] if island else [140, 155, 153])
        bank = np.clip(1 - height / (.85 if island else 1.6), 0, 1)[..., None]
        srgb = green*(1-bank) + stone*bank + (sun*13 + scrub*(8 if island else 3))[..., None]
        positions = np.stack((x, y, WATER_Z + height), axis=-1).reshape(-1, 3)
        colors = ((srgb.reshape(-1, 3)/255 + .055)/1.055)**2.4
        pieces.append((positions, colors, faces))
    a, b = pieces
    return np.vstack((a[0], b[0])), np.vstack((a[1], b[1])), np.vstack((a[2], b[2]+len(a[0])))


@lru_cache(maxsize=1)
def wave_field():
    size = 2048
    coord = np.interp((np.arange(size)+.5)/size, UV, METRES).astype('f4')
    x, y = np.meshgrid(coord, coord[::-1])
    rng = np.random.default_rng(5029)
    # Vary the direction, phase and frequency of crossing wind waves. Long swells
    # carry the shorter crests. Footprint filtering keeps the far skirt quiet.
    bend = (.68*np.sin(.24*x+.13*y) + .28*np.sin(.43*y-.15*x)
            + .14*np.cos(.96*x+.41*y)*np.sin(.72*y-.27*x))
    amplitude = .77 + .16*np.sin(x*.16 - y*.21) + .14*np.cos(y*.31+x*.12)
    pixel = np.maximum(np.gradient(coord)[None, :], np.gradient(coord)[::-1, None])
    slope = np.zeros_like(x)
    cross = np.zeros_like(x)
    for wavelength, weight in [(4.8,.14), (2.2,.27), (1.16,.39), (.66,.46), (.43,.36), (.27,.24)]:
        for _ in range(3):
            angle = rng.normal(.42,.55)
            frequency = 2*np.pi/(wavelength*rng.uniform(.82,1.22))
            wave = (np.cos(angle)*y + np.sin(angle)*x + bend)*frequency + rng.uniform(0, 2*np.pi)
            strength = weight/1.73 * np.exp(-.07*(pixel*frequency)**2)
            packet = .77 + .23*np.sin(x*rng.uniform(.16,.40) + y*rng.uniform(.15,.38) + rng.uniform(0,6))
            crest = strength*packet*np.cos(wave)
            slope += crest*np.cos(angle)
            cross += crest*np.sin(angle)
    return x, y, slope*amplitude, cross*amplitude


# Deep water, sky reflected at grazing angles, and the tint of crest highlights (sRGB).
LIGHT = {
    'day': ((36, 85, 100), (149, 184, 196), (139, 187, 199)),
    'sunrise': ((53, 80, 99), (179, 164, 169), (246, 190, 146)),
    'sunset': ((44, 69, 90), (171, 145, 151), (255, 177, 108)),
    'night': ((9, 24, 38), (48, 69, 92), (91, 132, 157)),
}


def water_image(phase='day', cloudy=False):
    x, y, slope, cross = wave_field()
    deep, sky, glint = (np.array(c, dtype='f4') for c in LIGHT[phase])
    if cloudy:
        sky = .60*sky + .40*sky.mean()
        deep = .72*deep + .28*deep.mean()
    distance = np.hypot(x+3.6, y-2.3)
    grazing = distance / (distance + 33)
    chop = np.exp(-distance/105)
    reflection = np.clip(.015 + .70*grazing + (.20 if cloudy else .29)*chop*slope + .045*chop*cross, 0, 1)
    color = deep + (sky-deep)*reflection[..., None]
    # A broken directional sheen, with a broader, softer highlight under cloud.
    azimuth = {'sunrise': .9, 'day': -.12, 'sunset': -1.25, 'night': -.55}[phase]
    alignment = ((x+3.6)*np.sin(azimuth) + (y-2.3)*np.cos(azimuth)) / np.maximum(distance,.1)
    peaks = np.clip((slope + .45*cross - .12)*.86, 0, 1)**3
    sheen = peaks*(.16 + .67*np.maximum(alignment,0)**8)*(.35 if cloudy else 1)*(.3 + .7*chop)
    color += (glint-color)*sheen[..., None]
    # Reflect the bridge deck and its four towers around the waterline, using
    # the room window as the eye point. The reflected bands break up on the chop.
    eye = np.array([-3.6, 2.3])
    axis = np.array([-.5, .866])
    origin = np.array([-19, 15])
    wobble = .68*slope + .34*cross
    def span(height):
        scale = 13.65/(13.65 + height)
        start = eye + (origin-eye)*scale
        dx, dy = x-start[0], y-start[1]
        along = (dx*axis[0]+dy*axis[1])/scale
        across = (dx*axis[1]-dy*axis[0])/scale + wobble
        return along, across
    along, across = span(4.5)
    deck = np.exp(-.70*across**2) * (along >= -4) * (along <= 48)
    color *= (1 - .20*deck)[..., None]
    for t in (3,15,27,39):
        foot = origin + t*axis
        direction = foot-eye
        length = np.linalg.norm(direction)
        dx, dy = x-foot[0], y-foot[1]
        radial = -(dx*direction[0]+dy*direction[1])/length
        lateral = (dx*direction[1]-dy*direction[0])/length + wobble
        shade = np.exp(-1.4*lateral**2)*np.clip(radial,0,1)*np.clip(length*.46-radial,0,1)
        color *= (1 - .23*shade)[..., None]
    if phase == 'night':
        lights = deck * np.clip(.25+.53*slope+.34*np.cos(along*7.85), 0, 1)**2
        color += lights[..., None]*np.array([119, 84, 41])
    return Image.fromarray(np.uint8(np.clip(color,0,255)))
