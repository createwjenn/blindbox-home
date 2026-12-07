"""Separate the distant sky from reconstructed sky and overhead canopy fragments."""
import numpy as np
from PIL import Image, ImageDraw, ImageFilter
from scipy import ndimage
from refine_dream_house import spherical_uv


def build_valley_sky(panorama, capture, faces):
    source = Image.open(panorama).convert('RGB')
    width, height = source.size
    # Each column's first open stretch of sky ends at the landscape silhouette.
    # The upper canopy photographed from under the tree belongs to the near mesh.
    rgb = np.asarray(source.resize((1152,576))).astype('i2')
    r,g,b = rgb.transpose(2,0,1)
    v,u = np.indices(r.shape)
    possible = ((b > r+8) & (b > g+3) | ((r>175)&(g>178)&(b>180))) & (v < 272)
    # Distant rock is blue as well. Near the skyline, open sky is
    # distinctly brighter than the mountain in the source exposure.
    possible &= (v < .37*576) | ((b>224)&(g>142))
    sky = ndimage.binary_closing(possible, iterations=1)
    groups, n = ndimage.label(sky)
    large = np.bincount(groups.ravel()) > 90
    large[0] = False
    sky = large[groups]
    horizon = np.where(sky, v, 0).max(0)
    reliable = horizon > 140
    horizon = np.interp(u[0],u[0,reliable],horizon[reliable],period=len(horizon))
    horizon = ndimage.median_filter(horizon,size=3,mode='wrap')/576
    h = np.interp(np.arange(width)/width,np.arange(len(horizon))/len(horizon),horizon,period=1.)
    elevation = (np.arange(height)+.5)/height
    # Rebuild the open sky from smooth daylight and antialiased, faceted clouds.
    # Keep the original hills below it so openings around a cliff see distant land.
    t = np.clip((.50-elevation)/.48,0,1)**.68
    rows = np.asarray([176,207,235])[None,:]*(1-t[:,None])+np.asarray([45,95,171])[None,:]*t[:,None]
    sky_image = Image.fromarray(np.broadcast_to(rows.astype('u1')[:,None,:],(height,width,3)).copy())
    painter = ImageDraw.Draw(sky_image)
    # World-space cloud groups vary in width with their angular distance.
    clouds = [( .033,.35,.016),(.088,.39,.010),(.202,.29,.021),(.276,.377,.011),
              (.345,.345,.019),(.403,.30,.016),(.429,.39,.009),(.478,.409,.008),
              (.508,.38,.012),(.54,.366,.010),(.584,.34,.023),(.666,.265,.026),
              (.78,.335,.020),(.856,.285,.026),(.947,.36,.017)]
    for cx,cy,size in clouds:
        x,y=cx*width,cy*height
        w=size*width; d=w*.15
        def poly(points, color):
            painter.polygon([(x+a*w,y+b*d) for a,b in points],fill=color)
        poly([(-.53,0),(-.12,-.48),(-.12,-1.25),(.16,-1.55),(.52,-.85),(.52,.08),(.12,.65),(-.53,.54)],(207,222,237))
        poly([(-.53,0),(-.12,-.48),(-.12,-1.25),(.16,-1.55),(.52,-.85),(.15,-.40),(.15,.16),(-.20,.47)],(247,249,250))
    # Retain the source's sun direction and a small atmospheric halo.
    sunx,suny=.739*width,.381*height
    sy,sx=np.ogrid[:height,:width]
    dist=np.hypot((sx-sunx)*2*np.sin(.381*np.pi),sy-suny)/height
    halo=.40*np.exp(-(dist/.047)**2)+.60*np.exp(-(dist/.009)**2)
    sky_rgb=np.asarray(sky_image)
    sky_image=Image.fromarray(np.uint8(sky_rgb*(1-halo[:,:,None])+255*halo[:,:,None]))
    edge=(h[None,:]-elevation[:,None])*height
    blend=Image.fromarray(np.uint8(np.clip(edge/np.where(h[None,:]>.39, .036*height, 4)+.15,0,1)*255))
    sharp=source.filter(ImageFilter.UnsharpMask(radius=1.5,percent=105,threshold=3))
    background=Image.composite(sky_image,sharp,blend)
    # Cull sky-colored triangles in the opening and the overhead cap on the
    # waterfall-facing side. Use four samples to retain the bank's silhouette.
    verts=capture[faces]
    votes=np.zeros(len(faces),'u1')
    for a,b,c in ((1,1,1),(4,1,1),(1,4,1),(1,1,4)):
        uv=spherical_uv((a*verts[:,0]+b*verts[:,1]+c*verts[:,2])/(a+b+c))
        px,py=(uv*[1152,576]).astype(int).T
        px%=1152;py=py.clip(0,575)
        votes += (sky[py,px] & (uv[:,1] < horizon[px]+.003)) | (
            (uv[:,0]>.32)&(uv[:,0]<.84)&(uv[:,1]<np.minimum(horizon[px]-.025,.30)))
    centers=verts.mean(1)
    u,v=spherical_uv(centers).T
    # Remove the scanned cliff/sky transition as a unit. Sparse depth jumps
    # there connect trees to the sky and become huge sheets when seen sideways.
    distant_vista=(u>.285)&(u<.74)&(v<.55)&(np.linalg.norm(centers,axis=1)>15)
    return background, (votes>=2)|distant_vista


def write_valley_horizon(folder, panorama, doc, primitive, fall_rows):
    """One continuous distant landscape, fixed in the same space as the playable shore."""
    import io
    from import_world_mesh import write_textured_mesh
    # The cliff sits at its measured distance. Continue it into the distant hills
    # without reconnecting foreground vegetation to the reconstructed sky.
    u,v=np.meshgrid(np.linspace(0,1,481),np.linspace(0,1,241))
    az=(u-.5)*2*np.pi; el=(.5-v)*np.pi
    distance=np.interp(v, [.0,.32,.405,.465,.475,.529,.59,1.],
                       [73,73,65,48,42,41,43,48])
    fall_v,fall_depth=fall_rows
    cliff=np.interp(v,fall_v,fall_depth)
    mix=np.exp(-((u-.469)/.025)**4)*np.clip((v-.42)/.047,0,1)*np.clip((.57-v)/.036,0,1)
    distance+=(cliff-distance)*mix
    x=np.cos(el)*np.sin(az); y=np.sin(el); z=-np.cos(el)*np.cos(az)
    directions=np.stack((z,y,-x),axis=2)
    pos=(directions*distance[:,:,None]*.5).reshape(-1,3).astype('<f4')
    grid=np.arange(u.size).reshape(u.shape)
    a,b,c,e=(g.ravel() for g in (grid[:-1,:-1],grid[:-1,1:],grid[1:,:-1],grid[1:,1:]))
    faces=np.stack((a,c,b,b,c,e),axis=1).ravel()
    # Only distant scenery belongs on this shell. Near objects captured in the
    # same photo (especially the figure beside the path) already have geometry.
    # Continue the far shoreline behind the physical lake at the lower edge.
    rgb=np.asarray(panorama).copy()
    height,width=rgb.shape[:2]
    x=np.arange(width)/width
    near=np.clip(np.minimum((x-.355)/.045,(.665-x)/.045),0,1)
    lower=np.clip((np.arange(height)/height-.531)/.023,0,1)
    weight=(lower[:,None]*near[None,:])[:,:,None]
    deep=np.array([45,81,92])
    rgb=(rgb*(1-weight)+deep*weight).astype('u1')
    png=io.BytesIO();Image.fromarray(rgb).save(png,'PNG')
    write_textured_mesh(folder/'sky.glb',doc,primitive,pos,-directions.reshape(-1,3).astype('<f4'),
                        np.stack((u,v),2).reshape(-1,2).astype('<f4'),faces,png.getvalue())
