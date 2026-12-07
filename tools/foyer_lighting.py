"""Plaster mouldings and brass-and-crystal fittings for the recaptured foyer."""
import numpy as np
from PIL import Image, ImageDraw


def plaster_ceiling(photo, size, medallion):
    w,h=size
    sample=Image.fromarray(photo).crop((int(photo.shape[1]*.225),int(photo.shape[0]*.317),
                                       int(photo.shape[1]*.249),int(photo.shape[0]*.342)))
    sample=np.asarray(sample.resize((192,192)),dtype=float)
    grain=np.mean(sample,axis=2)
    grain-=np.median(grain)
    y,x=np.indices((h,w))
    # Mirror the reference plaster at tile boundaries.
    plaster=np.tile(np.block([[grain,grain[:,::-1]],[grain[::-1],grain[::-1,::-1]]]),
                    ((h+383)//384,(w+383)//384))[:h,:w]
    bounce=9*np.sin(x*np.pi/w)+5*np.sin(y*np.pi/h)
    im=Image.fromarray(np.uint8(np.clip(np.array([178,167,139])+(bounce+plaster*.32)[:,:,None],0,255)))
    draw=ImageDraw.Draw(im)
    for inset,color,width in [(23,'#827762',8),(30,'#dbcfb1',9),(37,'#ac9a74',4),
                               (62,'#897f68',5),(68,'#d4c9aa',9),(77,'#b49b6f',3)]:
        draw.rounded_rectangle((inset,inset,w-inset-1,h-inset-1),radius=60,
                               outline=color,width=width)
    cx,cy=medallion
    for r,color,width in [(79,'#90836a',5),(73,'#dacdae',5),(64,'#af996f',3),
                          (49,'#d7c9a9',6),(27,'#867451',4)]:
        draw.ellipse((cx-r,cy-r,cx+r,cy+r),outline=color,width=width)
    for t in np.arange(16)*np.pi/8:
        a=np.array([np.cos(t),np.sin(t)])
        b=np.array([-a[1],a[0]])
        pts=[tuple(np.array([cx,cy])+i*a+j*b) for i,j in [(26,0),(44,6),(59,0),(44,-6)]]
        draw.polygon(pts,fill='#c1af8a',outline='#a18f6c')
    return im


def chandeliers(folder,doc,primitive,height):
    from foyer_architecture import Surface
    mesh=Surface()
    # A continuous reflection around turned brass; crystal facets pick up
    # brighter and darker parts of the room at different heights.
    u=np.linspace(0,2*np.pi,256)
    v=np.linspace(-1,1,64)[:,None]
    highlights=np.maximum(0,np.cos(2*u+v*.4))**12
    metal=.82+.16*np.sin(u+.6)+.11*np.cos(3*u)+.24*highlights
    glass=.91+.095*np.sin(3*u+v*1.3)+.10*highlights
    atlas=Image.fromarray(np.uint8(np.clip(np.vstack((
        metal[:,:,None]*[181,149,96],glass[:,:,None]*[217,213,195])),0,255)))
    def face(points,j,count,metal=True):
        v=.02 if metal else .52
        mesh.quad(points,[[j/count,v],[(j+1)/count,v],[(j+1)/count,v+.45],[j/count,v+.45]])
    def fitting(cx,cy,cz,r):
        origin=np.array([cx,cy,cz])
        def turned(x,z,profile,metal=True):
            angles=np.linspace(0,2*np.pi,33 if metal else 13)
            circ=np.array([np.cos(angles),np.zeros(len(angles)),np.sin(angles)]).T
            rings=[origin+r*(circ*rad+[x,y,z]) for y,rad in profile]
            for a,b in zip(rings,rings[1:]):
                for j in range(len(angles)-1):
                    face([a[j],a[j+1],b[j+1],b[j]],j,len(angles)-1,metal)
        def arm(path,radius):
            points=np.array(path)
            tangents=np.gradient(points,axis=0)
            tangents/=np.linalg.norm(tangents,axis=1)[:,None]
            side=np.cross(tangents,[0,0,1.])
            side/=np.maximum(np.linalg.norm(side,axis=1)[:,None],1e-8)
            other=np.cross(tangents,side)
            t=np.linspace(0,2*np.pi,9)
            rings=origin+r*(points[:,None,:]+radius*(np.cos(t)[None,:,None]*side[:,None,:]+
                                                    np.sin(t)[None,:,None]*other[:,None,:]))
            for a,b in zip(rings,rings[1:]):
                for j in range(8): face([a[j],a[j+1],b[j+1],b[j]],j,8)
        turned(0,0,[(0,.035),(-.024,.125),(-.044,.091),(-.088,.033),(-.27,.012),
                    (-.37,.039),(-.43,.077),(-.49,.052),(-.55,.099),(-.60,.041)])
        turned(0,0,[(-.59,.011),(-.66,.048),(-.72,.003)],False)
        for t in np.arange(8)*np.pi/4:
            x,z=np.cos(t),np.sin(t)
            knots=[(.04,-.53),(.12,-.54),(.19,-.50),(.23,-.42),(.265,-.405),(.29,-.417)]
            arm([[x*s,y,z*s] for s,y in knots],.011)
            turned(x*.29,z*.29,[(-.44,.008),(-.416,.044),(-.403,.047),(-.392,.018)])
            turned(x*.29,z*.29,[(-.39,.013),(-.31,.013),(-.297,.004)],False)
            for s,drop in [(.15,.015),(.245,.043)]:
                turned(x*s,z*s,[(-.49+drop,.003),(-.53+drop,.015),(-.582+drop,.001)],False)
    fitting(.18,height(.18),-1.50,.92)
    fitting(.35,.98,2.25,.63)
    mesh.save(folder/'light-fittings.glb',doc,primitive,atlas)
