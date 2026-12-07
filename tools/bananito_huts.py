"""Rebuild the two thatched beach bars in the Y-up space of the original Tiki Bar capture.

Run `python tools/bananito_huts.py` from BlindboxWorld to regenerate the mesh.
The beach import calls keep_hut_surrounds when regenerating sand-clean.spz.
"""
from dataclasses import dataclass
from math import ceil, cos, pi, sin

import numpy as np
from PIL import Image, ImageDraw
from scipy import ndimage

from villa_hillside import Geometry
from import_world_models import ASSETS

# Front posts and ridges surveyed from the 1200x600 panorama against the source SPZ.
# The second bar spans the panorama seam; the two groups of drinks there share one counter.
@dataclass(frozen=True)
class Hut:
    x: float
    z: float
    back: int
    half_width: float
    depth: float
    counter: float
    eave: float
    ridge: float

    def world(self, pts):
        p = np.asarray(pts, dtype=float).copy()
        p[..., 0] += self.x
        p[..., 2] = self.z + self.back*p[..., 2]
        return p


HUTS = [Hut(.018, -1.155, -1, .706, 1.03, -.184, .54, 1.06),
        Hut(.080, .843, 1, .695, 1.13, -.237, .445, .99)]


def keep_hut_surrounds(xyz):
    """Clear only the roof, counter body and structural supports. Keep floor, stools and bottle displays."""
    keep = np.ones(len(xyz), bool)
    for h in HUTS:
        x, y, d = xyz[:, 0]-h.x, xyz[:, 1], h.back*(xyz[:, 2]-h.z)
        span = abs(x)
        roof = ((span < h.half_width+.48) & (d > -.55) & (d < h.depth+.44) &
                (y > h.eave-.30) & (y < h.ridge+.30))
        front = ((span < h.half_width+.065) & (d > -.17) & (d < .19) &
                 (y > -.695) & (y < h.counter+.013))
        sides = ((abs(span-h.half_width) < .085) & (d > -.12) & (d < h.depth+.10) &
                 (y > -.68) & (y < h.counter+.02))
        posts = ((abs(span-h.half_width) < .092) & ((abs(d) < .095) | (abs(d-h.depth) < .10)) &
                 (y > -.70) & (y < h.eave+.08))
        keep &= ~(roof | front | sides | posts)
    return keep


def textures():
    rng = np.random.default_rng(305)
    n = 512
    y, x = np.indices((n, n), dtype=float)
    noise = rng.normal(size=(n, n))
    def field(sigma):
        f = ndimage.gaussian_filter(noise, sigma, mode='wrap')
        return f/max(f.std(), 1.e-6)
    def rgb(base, detail):
        return Image.fromarray((np.asarray(base)+detail[..., None]).clip(0,255).astype('u1'))
    longitudinal = field((19, 1.2))*7 + field((90, 4))*6 + field(.65)*3
    timber = rgb([139, 86, 48], longitudinal + 4*np.sin(.82*x+.009*y+field(12)*2))
    bamboo = rgb([173, 131, 86], longitudinal*.72 - 11*(1+np.cos(x*.47+field(26)))**2/4)
    paint = np.asarray(rgb([74,158,150], longitudinal*.67), dtype=float)
    chips = np.clip((field((5.,.8))-1.56)*1.7,0,1)[...,None]
    paint = Image.fromarray((paint*(1-chips)+np.asarray(timber)*chips).astype('u1'))
    straw = rgb([137,103,67], 8*field(8)+4*noise)
    draw = ImageDraw.Draw(straw)
    for _ in range(9300):
        a,b=rng.integers(0,n,2)
        length=rng.uniform(26,110); skew=rng.normal(0,3)
        bright=rng.normal(0,25)
        tone=tuple(np.clip(np.array([153,117,75])+bright,0,255).astype(int))
        for xx in (a, a-n, a+n):
            for yy in (b, b-n):
                draw.line([(xx,yy),(xx+skew*.35,yy+length*.55),(xx+skew,yy+length)],tone,
                          width=int(rng.choice([1,1,2,3])))
    return {'palm thatch':straw, 'rafters':timber,'bamboo':bamboo,'lagoon paint':paint,
            'palm matting':rgb([109,74,46], 4*field(3)+4*noise+
                              8*np.cos((x+y)*2*pi/17)*np.cos((y-x)*2*pi/17)),
            'coir':rgb([128,94,58], 9*np.sin((y/5+x/11)*2*pi)+4*noise),
            'banana peel':rgb([240,194,61],4*field(8)+3*noise)}


class Builder:
    def __init__(self, geom, hut):
        self.g, self.h = geom, hut

    def mesh(self, mat, pts, uv, idx, brightness=1.):
        self.g.mesh(mat,self.h.world(pts),uv,idx,brightness)

    def pole(self, a,b, radius, mat='bamboo', brightness=1., sides=12):
        a,b=np.array(a),np.array(b)
        axis=b-a; length=np.linalg.norm(axis); axis=axis/length
        cross=np.cross(axis,[0,0,1] if abs(axis[2])<.9 else [0,1,0]);cross/=np.linalg.norm(cross)
        basis=np.cross(axis,cross)
        angles=np.linspace(0,2*pi,sides+1)
        ring=np.cos(angles[:,None])*cross+np.sin(angles[:,None])*basis
        r0,r1 = radius if isinstance(radius,tuple) else (radius,radius)
        pts=np.vstack([a+ring*r0,b+ring*r1,a,b])
        uv=np.vstack([np.c_[angles/(2*pi),np.full(len(ring),v)] for v in (0,length*3)]
                     + [np.zeros((2,2))])
        o=len(ring); i=np.arange(sides)
        tris=np.stack([i,i+1,i+o,i+1,i+o+1,i+o,i+1,i,np.full_like(i,o*2),
                       i+o,i+o+1,np.full_like(i,o*2+1)],1)
        shading=.79+.17*np.maximum(ring[:,1],0)+.06*ring[:,0]
        self.mesh(mat,pts,uv,tris,np.r_[shading,shading,.80,.86]*brightness)

    def quad(self,mat,pts,uv=None,shade=1.):
        p=np.array(pts)
        if uv is None:
            width,height=np.linalg.norm(p[1]-p[0]),np.linalg.norm(p[2]-p[1])
            uv=[(0,0),(width*2.8,0),(width*2.8,height*2.8),(0,height*2.8)]
        self.mesh(mat,p,uv,[0,1,2,0,2,3],shade)

    def board(self, xa,xb,ya,yb,da,db,mat):
        self.quad(mat,[(xa,ya,da),(xb,ya,da),(xb,yb,da),(xa,yb,da)],shade=.88)
        self.quad(mat,[(xb,ya,db),(xa,ya,db),(xa,yb,db),(xb,yb,db)],shade=.79)
        self.quad(mat,[(xa,yb,da),(xb,yb,da),(xb,yb,db),(xa,yb,db)])
        self.quad(mat,[(xa,ya,db),(xb,ya,db),(xb,ya,da),(xa,ya,da)],shade=.69)
        for x in (xa,xb):
            self.quad(mat,[(x,ya,db),(x,ya,da),(x,yb,da),(x,yb,db)],shade=.84)

    def lash(self, a,b,radius):
        a,b=np.array(a),np.array(b); axis=b-a; axis/=np.linalg.norm(axis)
        for t in np.linspace(-.021,.021,7):
            self.pole(a+axis*t,a+axis*(t+.004),radius,'coir',.94,12)

    def build(self):
        h=self.h; w=h.half_width; dep=h.depth; c=h.counter
        # The bar fronts are recessed between teak trim and capped by a polished ledge.
        # A small crown keeps painted planks separated by real seams even at a grazing angle.
        width=2*w/ceil(2*w/.10)
        for i in range(round(2*w/width)):
            x=-w+i*width
            self.board(x+.001,x+width-.001,-.695,c-.025,-.083,.06,'lagoon paint')
        for side in [-1,1]:
            x=w*side
            for d in np.linspace(0,dep,12)[:-1]:
                self.board(x-.018,x+.018,-.695,c-.026,d+.001,d+dep/11-.001,'lagoon paint')
            self.board(x-.054,x+.054,c-.035,c,.09,dep+.055,'rafters')
        # Match all nine sourced glass-foot heights in the existing cocktail asset.
        # Adjacent top strips share their whole edge as the long counter tilts slightly.
        from world_prop_sites import glass_feet
        surface=[-.236,-.233,-.237,-.182,-.185,-.180,-.232,-.241,-.247]
        samples=sorted((p[0]-h.x,surface[i]) for i,(p,_) in enumerate(glass_feet())
                       if abs(p[2]-h.z)<.19)
        breaks, heights=map(np.array,zip(*samples))
        xs=np.r_[-w-.06,breaks,w+.06]
        ys=np.interp(xs,breaks,heights)
        for a,b,ya,yb in zip(xs,xs[1:],ys,ys[1:]):
            top=[(a,ya,-.158),(b,yb,-.158),(b,yb,.13),(a,ya,.13)]
            self.quad('rafters',top,[(a*1.8,0),(b*1.8,0),(b*1.8,1),(a*1.8,1)])
            for d in [-.158,.13]:
                self.quad('rafters',[(a,ya-.037,d),(b,yb-.037,d),(b,yb,d),(a,ya,d)],shade=.81)
        for x,y in [(xs[0],ys[0]),(xs[-1],ys[-1])]:
            self.quad('rafters',[(x,y-.037,-.158),(x,y,-.158),(x,y,.13),(x,y-.037,.13)])
        # Raised, slatted turquoise cupboard doors below the serving ledge.
        for x in np.linspace(-w+.045,w-.045,5):
            self.board(x-.014,x+.014,-.657,c-.083,-.096,-.078,'lagoon paint')
        for left,right in zip(np.linspace(-w+.045,w-.045,5),np.linspace(-w+.045,w-.045,5)[1:]):
            for level in [-.616,c-.115]:
                self.board(left+.011,right-.011,level,level+.016,-.098,-.082,'lagoon paint')
            self.pole([right-.042,c-.125,-.088],[right-.042,c-.125,-.108],.008,'bamboo',.70)

        self.board(-w-.022,w+.022,c-.075,c-.045,-.092,-.066,'lagoon paint')
        self.board(-w-.02,w+.02,-.695,-.66,-.091,-.063,'rafters')
        # Four tapering bamboo columns, tied joints and triangulated frame.
        for side in [-1,1]:
            x=side*w
            for d in [0,dep]:
                a=[x,-.71,d];b=[x,h.eave+.026,d]
                self.pole(a,b,(.034,.027))
                for level in [-.51,-.22,.08,h.eave-.085]:
                    self.pole([x,level,d],[x,level+.008,d],.034,'bamboo',.80)
                self.lash([x,h.eave-.035,d],b,.033)
                self.pole([x,h.eave-.25,d],[x-side*.24,h.eave-.012,d],.018,'rafters')
                self.pole([x,h.eave-.26,d],[x,h.eave-.018,d+(.23 if d==0 else -.23)],.017)
            self.pole([x,h.eave,-.20],[x,h.eave,dep+.2],.035)
        for d in [0,dep]:
            self.pole([-w-.07,h.eave,d],[w+.07,h.eave,d],.032,'bamboo')
            self.pole([0,h.eave,d],[0,h.ridge-.027,d],.026,'rafters')
        aw=w+.35
        front,back=-.34,dep+.32
        def level(x):
            return h.ridge-(h.ridge-h.eave+.17)*(abs(x)/aw)**1.2
        for side in [-1,1]:
            for d in np.linspace(front,back,11):
                for inner,outer in [(0,w*.75),(w*.75,aw)]:
                    self.pole([side*inner,level(inner)-.013,d],[side*outer,level(outer)-.013,d],
                              .024 if d in (front,back) else .014,'rafters')
            for x in np.linspace(w*.19,aw,6):
                self.pole([side*x,level(x)-.036,front],[side*x,level(x)-.036,back],.012,'bamboo')
            for row in range(9):
                inner=aw*row/9; outer=aw*(row+1)/9
                if row<8: outer+=.019
                y0,y1=level(inner)+.016,level(outer)+.015
                self.quad('palm thatch',[(side*inner,y0,front),(side*inner,y0,back),
                                        (side*outer,y1,back),(side*outer,y1,front)],
                          [(0,row*.17),((back-front)*3,row*.17),((back-front)*3,row*.17+.6),(0,row*.17+.6)],
                          1.-row*.014)
                self.quad('palm matting',[(side*inner,y0-.027,front),(side*inner,y0-.027,back),
                                          (side*outer,y1-.027,back),(side*outer,y1-.027,front)],
                          [(0,inner*2),((back-front)*2,inner*2),((back-front)*2,outer*2),(0,outer*2)],.82)
            rng=np.random.default_rng(110+side)
            for d in np.linspace(front,back,165):
                droop=rng.uniform(.035,.085); spread=rng.uniform(.018,.043)
                end=side*(aw+spread)
                self.mesh('palm thatch',[(side*(aw-.025),level(aw)+.035,d-.011),
                                         (side*(aw-.025),level(aw)+.035,d+.011),
                                         (end,level(aw)-droop,d+rng.uniform(-.012,.012))],
                          [(0,0),(.08,0),(.04,.7)],[0,1,2],rng.uniform(.79,.99))
        self.pole([0,h.ridge+.018,front-.01],[0,h.ridge+.018,back+.01],.035,'rafters')
        # Banana garlands under the front lintel, visible in both reference kiosks.
        for cluster,cx in enumerate(np.linspace(-w*.79,w*.79,6)):
            stem=np.array([cx,h.eave-.027,-.025])
            self.pole([cx,h.eave+.004,-.018],stem,.009,'rafters')
            for j,angle in enumerate(np.linspace(.18,pi-.18,7)):
                side=np.array([cos(angle),0.,-sin(angle)])
                length=.105*(.84+.24*sin(j*4.5+cluster))
                start=stem+[0,-.005*(j%2),0]
                points=[start+(t*.052+t*t*.023)*side+[0,-length*sin(t*2.08),0]
                        for t in np.linspace(0,1,6)]
                radii=[.004,.010,.014,.015,.012,.004]
                for a,b,r,s in zip(points,points[1:],radii,radii[1:]):
                    self.pole(a,b,(r,s),'banana peel',.88+.08*sin(angle),8)
                self.pole(points[-1],points[-1]+.005*side+[0,.003,0],(.004,.0025),'rafters',.71,7)


def build():
    geo=Geometry()
    for h in HUTS:
        Builder(geo,h).build()
    geo.save(ASSETS/'worlds/bananito/cocktail-huts.glb',textures())


if __name__=='__main__':
    build()
