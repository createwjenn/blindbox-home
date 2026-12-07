"""Surveyed replacement sites, in the Y-up capture coordinates used by the playable worlds."""
import io
import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageChops

# Longitude (in a 1200-wide survey), depth of colored glass centers, height of
# the supporting counter, and height to the rim. Preserve the back-bar bottles.
GLASSES = [(51,.764,-.214,.097), (64,.778,-.214,.094), (78,.800,-.214,.100),
           (649,1.194,-.184,.098), (658,1.191,-.184,.106), (670,1.213,-.184,.116),
           (1089,.865,-.219,.109), (1100,.843,-.222,.106), (1113,.816,-.223,.106)]


def glass_feet():
    for longitude, radius, counter, height in GLASSES:
        angle = (longitude/1200 - .75)*2*np.pi
        distance = np.sqrt(radius**2 - (counter + height*.57)**2)
        yield np.array([distance*np.cos(angle), counter, distance*np.sin(angle)]), height


def keep_beach_samples(capture):
    keep = np.ones(len(capture), dtype=bool)
    x,y,z = capture.T
    for (cx,cy,cz), height in glass_feet():
        keep &= ~(((x-cx)**2+(z-cz)**2 < .047**2) &
                  (y > cy+.004) & (y < cy+height+.047))
    return keep


# Survey outlines in a 1200 x 600 spherical image. Coordinates run past the
# right seam for the last petals. The damaged rail belongs to the chair site.
CHAIR = [(865,506),(875,482),(898,470),(923,453),(948,449),(958,459),
         (985,462),(1001,453),(1014,454),(1019,473),(1017,493),(1034,507),
         (1034,525),(991,527),(977,530),(952,526),(932,536),(896,531)]
FLOWERS = [(1124,498),(1124,474),(1136,461),(1147,450),(1164,441),
           (1182,442),(1195,450),(1209,449),(1217,459),(1218,484),
           (1207,492),(1191,503),(1188,519),(1147,522),(1138,507)]


def restore_garden_backing(positions, png):
    """Rebuild the two small areas of hillside that the captured objects occupied."""
    from refine_dream_house import spherical_uv
    pano = Image.open(io.BytesIO(png)).convert('RGB')
    width, height = pano.size
    x,y,z = positions.T
    uv = spherical_uv(positions)
    ix,iy = (uv*[width,height]).astype(int).T
    iy = np.clip(iy,0,height-1)
    replaced = np.zeros(len(x),'f')
    result = positions.copy()
    for outline, chair in [(CHAIR, True),(FLOWERS, False)]:
        mask = Image.new('L',pano.size)
        draw = ImageDraw.Draw(mask)
        for shift in (0,-1200):
            draw.polygon([((u+shift)*width/1200,v*height/600) for u,v in outline], fill=255)
        mask = mask.filter(ImageFilter.GaussianBlur(width/1000))
        weight = np.asarray(mask)[iy,ix % width] / 255
        weight *= (y < -.60) & (np.linalg.norm(positions,axis=1) < 1.82)
        # Restore the bank behind the plants as a downsloping lip. Move the
        # ragged upper silhouette down the slope as well as back along its ray.
        ground = -1.14 if chair else -1.055 - .52*np.maximum(z-.60,0)
        scale = 1 + weight*(ground/np.minimum(y,-.05)-1)
        result += (scale[:,None]-1)*positions
        replaced = np.maximum(replaced,weight)
        # Inpaint the low-frequency lawn color from unmasked grass on this
        # very bank. Bring back blade-sized detail from a nearby clean patch.
        # Work in a wrapped crop since the flower straddles the panorama seam.
        shift = width//2 if not chair else 0
        wrapped = ImageChops.offset(pano,shift,0)
        coverage = ImageChops.offset(mask,shift,0)
        l,t,r,b = coverage.getbbox()
        pad = round(width*.032)
        box = (max(0,l-pad),max(0,t-pad),min(width,r+pad),min(height,b+pad))
        pixels = np.asarray(wrapped.crop(box), dtype='f')
        opacity = np.asarray(coverage.crop(box),dtype='f')/255
        rr,gg,bb = pixels.transpose(2,0,1)
        lawn = ((gg > bb+20) & (rr > bb+15) & (rr < gg*1.35) &
                (rr > gg*.73) & (opacity < .015)).astype('f')
        def blur(values, radius):
            im = Image.fromarray(values.clip(0,255).astype('u1'))
            return np.asarray(im.filter(ImageFilter.GaussianBlur(radius)),dtype='f')
        tone = np.broadcast_to([154.,153.,62.],pixels.shape).copy()
        for radius in (pad, pad*.40, pad*.14):
            weight = blur(lawn*255,radius)/255
            smooth = blur(pixels*lawn[:,:,None],radius)/np.maximum(weight[:,:,None],.01)
            blend = np.clip(weight*9,0,1)[:,:,None]
            tone = tone*(1-blend)+smooth*blend
        rows,cols = np.indices(opacity.shape)
        longitude = ((cols+box[0]-shift)%width)*1200/width
        latitude = (rows+box[1])*600/height
        sx = ((1072+abs((longitude+8)%72-36))*width/1200).astype(int)
        sy = ((500+abs(latitude%28-14))*height/600).astype(int)
        grain = np.asarray(pano)[sy,sx].astype('f')
        tone += .89*(grain-blur(grain,width/260))
        if not chair:
            # The upper blossoms in the capture originally occluded water.
            # Continue the local shoreline between the two undamaged banks.
            u = np.where(longitude<600,longitude+1200,longitude)
            shore = np.interp(u,[1125,1215],[484,466])
            water_y = np.minimum(latitude,470)*height/600
            water_x = (1105 + 3*np.cos(u*.09))*width/1200
            water = np.asarray(pano)[water_y.astype(int),water_x.astype(int)]
            land = np.clip((latitude-shore)*.4+.5,0,1)[:,:,None]
            tone = tone*land+water*(1-land)
        wrapped.paste(Image.fromarray(tone.clip(0,255).astype('u1')),box,coverage.crop(box))
        pano = ImageChops.offset(wrapped,-shift,0)
    out = io.BytesIO()
    pano.save(out,'PNG',compress_level=3)
    return result, out.getvalue(), replaced
