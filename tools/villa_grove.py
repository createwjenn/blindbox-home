"""Layered tropical planting beyond the villa paths, in the scan's coordinate frame."""
import numpy as np
from PIL import Image
from scipy.ndimage import gaussian_filter


def lamina_texture():
    """One entire plantain blade per UV island, from cuticle to central rib."""
    y, x = np.mgrid[-1:1:384j, 0:1:896j]
    noise = np.random.default_rng(406).normal(size=x.shape)
    phase = (x - .20*abs(y)**.86 + .022*np.sin(14*x + abs(y))) * 34
    veins = np.exp(-((np.sin(np.pi*phase))/.18)**2)
    rib = np.exp(-(y/(.012+.030*(1-x)))**2)
    pigment = (gaussian_filter(noise,8)*90 + noise*1.8 + 8*x
               + 6*np.sin(2*np.pi*phase) + 4*veins)
    rgb = [base + pigment*scale + hilite*rib for base,scale,hilite
           in [(63,1.0,69),(108,1.15,61),(39,.64,33)]]
    return Image.fromarray(np.stack(rgb,axis=-1).clip(0,255).astype('u1'))


def plantain(model, root, height, rng):
    """Arched blades grow on individual petioles and split towards the older tips."""
    x,y,z=root
    for plant in range(3):
        angle=plant*2.40+rng.uniform(-.3,.3)
        base=np.array([x+.23*height*np.cos(angle)*bool(plant),y,
                       z+.23*height*np.sin(angle)*bool(plant)])
        size=height*(1 if plant==0 else rng.uniform(.48,.73))
        top=base+[.07*size*np.cos(angle),size*.62,.07*size*np.sin(angle)]
        angles=np.linspace(0,2*np.pi,11)
        ring=np.column_stack((np.cos(angles),np.zeros(11),np.sin(angles)))
        verts=np.vstack((base+ring*.042*size,top+ring*.021*size))
        faces=[[i,i+1,i+11,i+1,i+12,i+11] for i in range(10)]
        model.mesh('plantain',verts,[(v,u/10) for v in (0,1) for u in range(11)],
                   faces,np.tile(.68+.12*np.cos(angles),2))
        for j in range(9):
            a=angle+j*2.40+rng.uniform(-.16,.16)
            out=np.array([np.cos(a),0,np.sin(a)])
            side=np.array([-out[2],0,out[0]])
            length=size*rng.uniform(.50,.82)
            ascend=.40+.48*(j/8)
            arch=.22+.12*(1-j/8)
            def center(t):
                return top+length*(out*t+[0,ascend*t+arch*np.sin(np.pi*t)-.40*t*t,0])
            # Each torn section meets at the midrib. The small openings widen
            # toward the margins, as in mature wind-split banana foliage.
            for sign in (-1,1):
                segs=14
                verts=[]; uv=[]; tris=[]; shades=[]
                gaps={k:rng.uniform(.008,.027) for k in rng.choice(range(5,13),3,replace=False)}
                tone=rng.uniform(.74,1.06)*(1+.07*sign*np.cos(a))
                for k in range(segs):
                    index=len(verts)
                    for t in (k/segs,(k+1)/segs):
                        outer=t+(gaps.get(k,0) if t==k/segs else 0)
                        outer=min(1,outer)
                        width=length*(.010*(1-outer)+.125*max(0,np.sin(np.pi*max(0,(outer-.16)/.84)))**.82)
                        c=center(t);e=center(outer)+side*sign*width
                        verts.extend([c,(c+e)*.5+[0,.11*width,0],e-[0,width*(.24+.35*t),0]])
                        uv.extend([(t,.5),(t,.5+.25*sign),(outer,.5+.495*sign)])
                        shades.extend(tone*p for p in (.94,1,.76+.12*t))
                    tris.extend(index+i for i in (0,1,3,1,4,3,1,2,4,2,5,4))
                model.mesh('plantain',verts,uv,tris,shades)

def photographed_crown(model, base, height, rng):
    """Thin, intersecting boughs around a branched crown in the second row of trees."""
    up=np.array([0.,1.,0.])
    def branch(p,q,r0,r1):
        axis=(q-p)/np.linalg.norm(q-p)
        across=np.cross(axis,[0.,0.,1.]);across/=np.linalg.norm(across)
        angles=np.linspace(0,2*np.pi,9)
        ring=np.outer(np.cos(angles),across)+np.outer(np.sin(angles),np.cross(axis,across))
        model.mesh('bark',np.vstack((p+r0*ring,q+r1*ring)),
                   [(j/8,v) for v in (0,2) for j in range(9)],
                   [[j,j+1,j+9,j+1,j+10,j+9] for j in range(8)],
                   np.tile(.78+.13*np.cos(angles),2))
    foot=np.asarray(base)
    fork=foot+[.18,height*.55,-.13]
    branch(foot,fork,.026*height,.015*height)
    for j in range(9):
        a=j*2.4+rng.uniform(-.3,.3)
        outward=np.array([np.cos(a),0,np.sin(a)])
        lateral=np.cross(up,outward)
        tip=fork+height*(outward*rng.uniform(.17,.34)+up*rng.uniform(.21,.44))
        branch(fork,tip,height*.013,height*.005)
        for k in range(12):
            b=a+k*2.4
            radial=np.cos(b)*outward+np.sin(b)*lateral
            side=np.cross(up,radial)
            point=tip+height*(radial*rng.uniform(.03,.19)+up*rng.uniform(-.04,.14))
            if k%3==0: branch(tip,point,height*.005,height*.0018)
            size=height*rng.uniform(.10,.17)
            slope=rng.uniform(-.65,.50)
            for tilt in (slope,slope+.84):
                coords=[];uv=[]
                for row in range(3):
                    v=row/2
                    for col in range(3):
                        u=col/2
                        coords.append(point+size*(side*(u-.5)*1.8+radial*v+
                                      up*(v*tilt+.16*np.sin(np.pi*v)-.12*abs(2*u-1))))
                        uv.append((u,v))
                tone=.73+.18*(point[1]/height)+.08*radial[0]
                model.mesh('woodland-spray',coords,uv,
                           [0,1,3,1,4,3,1,2,4,2,5,4,3,4,6,4,7,6,4,5,7,5,8,7],tone)


def woodland_spray(photo):
    # Overhanging leaves silhouetted against open sky above the villa ridge.
    # Key out the sky, then taper the branch edge to isolated leaf contours.
    w,h=photo.size
    crop=photo.crop((round(w*.371),round(h*.193),round(w*.451),round(h*.265)))
    pixels=np.asarray(crop.convert('RGB')).astype('f4')
    yy,xx=np.mgrid[-1:1:complex(crop.height),-1:1:complex(crop.width)]
    chroma=pixels[:,:,1]-pixels[:,:,2]
    mask=np.clip((chroma+3)/16,0,1)*np.clip((228-pixels.mean(axis=2))/56,0,1)
    mask*=np.clip((1-xx**2-yy**2)*6,0,1)
    pixels=pixels * [.85,.86,.72]+[14,24,10]
    return Image.fromarray(np.dstack((pixels.clip(0,255),mask*255)).astype('u1'))
