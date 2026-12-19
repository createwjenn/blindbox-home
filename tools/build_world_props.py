"""Build the cliff garden furniture and the served cocktails in capture coordinates."""
from collections import defaultdict
from math import cos, sin, pi, tau
import numpy as np

from import_world_models import ASSETS, write_glb
from world_prop_sites import glass_feet

UP = np.array([0.,1.,0.])
X = np.array([1.,0.,0.])
Z = np.array([0.,0.,1.])


def unit(v):
    return v / np.maximum(np.linalg.norm(v, axis=-1, keepdims=True), 1e-12)


def color(hexcode):
    srgb = np.array(list(bytes.fromhex(hexcode))) / 255.
    return np.where(srgb <= .04045, srgb / 12.92, ((srgb+.055)/1.055)**2.4)


class Model:
    def __init__(self):
        self.batches = defaultdict(list)
        self.origin = np.zeros(3)
        self.frame = np.eye(3)

    def patch(self, vertices, tint, material='matte', flip=False, normals=None, seam=False, uv=None):
        p = np.array(vertices, dtype=float)
        rows, cols = p.shape[:2]
        if normals is None:
            du, dv = np.gradient(p, axis=(0,1))
            normals = unit(np.cross(du,dv))
            if seam:
                normals[:,0] = normals[:,-1] = unit(normals[:,0]+normals[:,-1])
            if flip:
                normals *= -1
        idx = np.arange(rows*cols).reshape(rows,cols)
        a,b,c,d = idx[:-1,:-1],idx[1:,:-1],idx[1:,1:],idx[:-1,1:]
        faces = np.stack((a,b,c,a,c,d),axis=-1).reshape(-1,3)
        if flip:
            faces = faces[:,::-1]
        self.batches[material].append(((p.reshape(-1,3)@self.frame.T)+self.origin,
            unit(normals.reshape(-1,3)@self.frame.T),
            np.broadcast_to(tint,p.shape).reshape(-1,3),faces, None if uv is None else uv.reshape(-1,2)))

    def rounded(self, center, size, bevel, tint, tilt=0, bands=False):
        # Rounded cuboid with analytically smooth edge and corner normals.
        half = np.array(size)/2
        inner = half-bevel
        rot = np.array([[1,0,0],[0,cos(tilt),sin(tilt)],[0,-sin(tilt),cos(tilt)]])
        for axis in range(3):
            da, db = (axis+1)%3,(axis+2)%3
            def steps(i):
                return np.unique(np.r_[np.linspace(-half[i],-inner[i],5),
                    np.linspace(-inner[i],inner[i],23 if bands and i==0 else 6),
                    np.linspace(inner[i],half[i],5)])
            a,b = np.meshgrid(steps(da),steps(db),indexing='ij')
            for sign in (-1,1):
                v = np.zeros(a.shape+(3,))
                v[:,:,axis],v[:,:,da],v[:,:,db] = sign*half[axis],a,b
                core = np.clip(v,-inner,inner)
                n = unit(v-core)
                shades = np.ones(a.shape+(1,))
                if bands:
                    woven = (np.floor((v[:,:,0]/size[0]+.5)*11).astype(int)%2)==0
                    shades = np.where(woven[:,:,None],color('F4DFBE'),tint)
                else:
                    shades = tint * (.92+.08*np.cos(v[:,:,2:3]*210 + v[:,:,0:1]*70))
                self.patch((core+n*bevel)@rot.T+center,shades,flip=sign<0,normals=n@rot.T)

    def tube(self, path, radius, tint, sides=12, material='matte'):
        path = np.asarray(path)
        tangent = unit(np.gradient(path,axis=0))
        ref = np.eye(3)[np.argmin(abs(tangent).max(axis=0))]
        e = unit(np.cross(tangent,ref))
        f = np.cross(tangent,e)
        a = np.linspace(0,tau,sides+1)
        n = e[:,None,:]*np.cos(a)[None,:,None]+f[:,None,:]*np.sin(a)[None,:,None]
        r = np.broadcast_to(radius,(len(path),))
        self.patch(path[:,None,:]+n*r[:,None,None],tint,material,flip=True,normals=n,seam=True)

    def vessel(self, center, profile, tint, material='glaze', axis=UP, sectors=36):
        axis = unit(axis)
        e = unit(np.cross(axis,Z if abs(axis[2])<.8 else X))
        f = np.cross(e,axis)
        a = np.linspace(0,tau,sectors+1)
        circle = np.cos(a)[:,None]*e+np.sin(a)[:,None]*f
        pts = np.array([center + y*axis + max(r,1.e-6)*circle for y,r in profile])
        self.patch(pts,tint,material,seam=True)

    def disc(self, center, axis, radius, texture):
        axis = unit(axis)
        e = unit(np.cross(axis, Z if abs(axis[2]) < .8 else X))
        f = np.cross(axis,e)
        angle = np.linspace(0,tau,65)
        xy = np.array([0.,1.])[:,None,None] * np.stack((np.cos(angle),np.sin(angle)),axis=1)
        points = center + radius*(xy[:,:,0:1]*e + xy[:,:,1:2]*f)
        self.patch(points,np.ones(3),texture,normals=np.broadcast_to(axis,points.shape),uv=.5+.499*xy)

    def save(self, path):
        binary = bytearray()
        views,acc,prims,mats = [],[],[],[]
        images,textures = [],[]
        def accessor(a,kind,indices=False):
            a = np.ascontiguousarray(a,dtype='<u4' if indices else '<f4')
            binary.extend(bytes(-len(binary)%4))
            views.append(dict(buffer=0,byteOffset=len(binary),byteLength=a.nbytes,
                              target=34963 if indices else 34962))
            binary.extend(a.tobytes())
            record = dict(bufferView=len(views)-1,componentType=5125 if indices else 5126,
                          count=len(a),type=kind)
            if not indices:
                record.update(min=a.min(axis=0).tolist(),max=a.max(axis=0).tolist())
            acc.append(record)
            return len(acc)-1
        for mat,parts in self.batches.items():
            count=0
            faces=[]
            for p,n,c,idx,_ in parts:
                faces.append(idx+count)
                count+=len(p)
            p,n,c = [np.concatenate([piece[i] for piece in parts]) for i in range(3)]
            idx = np.concatenate(faces)
            good = np.linalg.norm(np.cross(p[idx[:,1]]-p[idx[:,0]],p[idx[:,2]]-p[idx[:,0]]),axis=1)>1.e-12
            material=dict(name=mat,doubleSided=True,pbrMetallicRoughness=dict(
                metallicFactor=.27 if mat=='brass' else 0,
                roughnessFactor={'glass':.1,'glaze':.28,'brass':.3}.get(mat,.78),
                baseColorFactor=[1,1,1,.23 if mat=='glass' else 1]))
            if mat=='matte':
                # Match the garden and showroom's baked daylight. There are no
                # room lamp entities in a character world to light this fabric.
                daylight=np.maximum(0,n@unit(np.array([-.35,.86,-.37])))
                c *= (.66+.34*daylight[:,None])
                material['extensions']={'KHR_materials_unlit':{}}
            if mat=='glass':
                material['alphaMode']='BLEND'
            mats.append(material)
            prims.append(dict(attributes=dict(POSITION=accessor(p,'VEC3'),NORMAL=accessor(n,'VEC3'),
                COLOR_0=accessor(c,'VEC3')),indices=accessor(idx[good].ravel(),'SCALAR',True),material=len(mats)-1))
            if parts[0][4] is not None:
                from cocktail_textures import counter_texture
                coords = np.concatenate([piece[4] for piece in parts])
                prims[-1]['attributes']['TEXCOORD_0'] = accessor(coords,'VEC2')
                jpeg = counter_texture(mat)
                binary.extend(bytes(-len(binary)%4))
                views.append(dict(buffer=0,byteOffset=len(binary),byteLength=len(jpeg)))
                binary.extend(jpeg)
                images.append(dict(name=mat,bufferView=len(views)-1,mimeType='image/jpeg'))
                textures.append(dict(source=len(images)-1,sampler=0))
                material['pbrMetallicRoughness']['baseColorTexture'] = dict(index=len(textures)-1)
                material['extensions'] = {'KHR_materials_unlit':{}}
        doc=dict(asset=dict(version='2.0'),scene=0,scenes=[dict(nodes=[0])],
                 extensionsUsed=['KHR_materials_unlit'],
                 nodes=[dict(mesh=0)],meshes=[dict(name=path.stem,primitives=prims)],
                 bufferViews=views,accessors=acc,materials=mats)
        if images:
            doc.update(images=images,textures=textures,samplers=[dict(magFilter=9729,minFilter=9987,wrapS=33071,wrapT=33071)])
        write_glb(path,doc,binary)


def lounger(m):
    from dream_landscape import LOUNGER, ground, pathdata
    x,z = LOUNGER
    m.origin = np.array([x,ground(x,z),z])
    # Foot at the path, reclined head toward the water; both rails parallel the existing fence.
    m.frame = np.array([[.59,0,.8074],[0,1,0],[-.8074,0,.59]])
    wood,light,brass = map(color,('975B39','C99362','C39958'))
    for side in (-1,1):
        x = side*.085
        m.rounded([x,.054,0],[.018,.03,.385],.0045,wood)
        for z in (-.147,.134):
            m.tube([[x,-.01,z+.012],[x,.076,z]],.009,wood)
        m.tube([[x,.073,-.087],[x,.110,-.075],[x,.118,-.056],[x,.119,.043],
                [x,.113,.064],[x,.079,.076]],.006,light)
        m.vessel([side*.096,.080,.03],[(0,.008),(.002,.008),(.003,.006)],brass,'brass',side*X)
    for z in np.linspace(-.168,.158,13):
        m.rounded([0,.066,z],[.18,.009,.019],.002,light)
    fabric=color('CD8483')
    m.rounded([0,.082,-.068],[.16,.028,.212],.010,fabric,bands=True)
    angle=.66
    base=np.array([0,.085,.035])
    along=np.array([0,sin(angle),cos(angle)])
    above=np.array([0,cos(angle),-sin(angle)])
    for side in (-1,1):
        start=base+side*.086*X
        m.tube([start,start+.174*along],.007,wood)
    m.rounded(base+.082*along,[.162,.031,.176],.012,fabric,angle,True)
    m.rounded(base+.137*along+.02*above,[.142,.025,.048],.01,color('F4DFBE'),angle)
    piping = color('F4C6B9')
    for side in (-1,1):
        m.tube([[side*.079,.086,-.161],[side*.079,.086,.025]],.0015,piping,8)
        m.tube([base+side*.079*X+.005*above+t*along for t in (.005,.161)],.0015,piping,8)
    # The short rail sits seaward of the path on the same terrace as the chair.
    m.frame = np.eye(3)
    x,z = LOUNGER[0]-.188,LOUNGER[1]+.24
    m.origin = np.array([x,ground(x,z),z])
    def rail(t):
        point = np.array([.386*t,.121+.012*sin(t*pi),-.036*t+.008*sin(t*pi)])
        assert pathdata(x+point[0],z+point[2])[0]>.42, "Rail crosses the paving"
        return point
    for t in np.linspace(0,1,4):
        end=rail(t)
        bottom=end.copy()
        bottom[1]=ground(x+end[0],z+end[2])-m.origin[1]-.009
        m.tube([bottom,end],.0053 if t in (0,1) else .0037,light)
    m.tube([rail(t) for t in np.linspace(0,1,17)],.006,wood)



def cliff_flowers(m):
    from dream_landscape import BOUQUET, ground
    x,z = BOUQUET
    m.origin=np.array([x,ground(x,z),z])
    m.frame=np.eye(3)
    stem,leaf,vein,petal,rose,pollen = map(color,('486538','548449','93AB68','FFDBE2','DC889E','F7BD58'))
    for i in range(12):
        a=i*2.39996
        d=np.array([cos(a),0,sin(a)])
        side=np.cross(UP,d)
        start=.017*d
        t,v=np.meshgrid(np.linspace(0,1,14),np.linspace(-1,1,9),indexing='ij')
        def blade(t,v):
            r=.12*t
            w=(.004+.029*np.sin(pi*t)**.8)*(1-.85*t**6)
            return (start + r[...,None]*d + (w*v)[...,None]*side +
                    (.008+.085*np.sin(1.9*t)-.03*t**2+.005*(1-v*v)*np.sin(pi*t))[...,None]*UP)
        m.patch(blade(t,v),leaf*(.70+.26*t[...,None]+.10*(1-abs(v))[...,None]))
        mid=np.linspace(.08,.89,10)
        m.tube(blade(mid,mid*0)+.0014*UP,.0012,vein,6)
    for i in range(8):
        a=.8+i*2.39996
        outward=np.array([cos(a),0,sin(a)])
        h=.12+.077*((i*3)%8)/7
        tip=outward*(.040+.048*((i+1)%3)/2)+h*UP
        t=np.linspace(0,1,12)
        m.tube((.01+.075*t*t)[:,None]*outward + (t*h)[:,None]*UP +
               (t*t)[:,None]*(tip-.085*outward-h*UP),.0028,stem)
        normal=unit(.76*UP+.50*outward-.27*Z)
        e=unit(np.cross(normal,Z)); f=np.cross(normal,e)
        for j in range(5):
            b=j*tau/5+a
            axis=cos(b)*e+sin(b)*f
            cross=np.cross(normal,axis)
            t,v=np.meshgrid(np.linspace(.001,.999,13),np.linspace(-1,1,9),indexing='ij')
            r=.034*t-.005*v*v*np.sin(pi*t)*t
            w=.019*(np.sin(pi*t)**.64)*(.55+.67*t)
            lift=.012*t*t+.005*v*v*np.sin(pi*t)
            pts=tip+r[...,None]*axis+(v*w)[...,None]*cross+lift[...,None]*normal
            blend=np.clip(t*1.6,0,1)[...,None]
            m.patch(pts,rose*(1-blend)+petal*blend)
        m.vessel(tip,[(0,.007),(.005,.0085),(.009,.0045),(.0095,0)],pollen,axis=normal,sectors=12)
        for j in range(7):
            b=j*tau/7
            p=tip+.006*(e*cos(b)+f*sin(b))+.006*normal
            m.vessel(p,[(0,.0012),(.003,.0014),(.0035,.0004)],color('F8D986'),axis=normal,sectors=6)


def cocktail(m, foot, h, style, turn):
    m.origin=foot
    m.frame=h*np.array([[cos(turn),0,sin(turn)],[0,1,0],[-sin(turn),0,cos(turn)]])
    # Each profile includes the foot, stem, curved bowl, and a rolled glass lip.
    profile=[(0,0),(.006,.153),(.025,.164),(.044,.138),(.055,.045),(.082,.023),(.26,.021)]
    bowls=[[(.29,.056),(.39,.145),(.52,.187),(.65,.184),(.87,.139),(.98,.163)],
           [(.28,.037),(.41,.094),(.61,.152),(.79,.170),(.99,.161)],
           [(.28,.049),(.43,.132),(.54,.148),(.68,.117),(.79,.119),(.99,.182)]]
    bowl=bowls[style]
    glass=color('E6F6F4')
    radius=bowl[-1][1]
    profile+=bowl+[(1.,radius+.006),(1.012,radius),(1.,radius-.009),(.971,radius-.010)]
    m.vessel(np.zeros(3),profile,glass,'glass')
    juice=[color('FFBA36'),color('F14F64'),color('F8CF57')][style]
    top=.88
    top_r=np.interp(top,*zip(*bowl))-.009
    fluid=[(bowl[0][0],0)]+[(y,r-.009) for y,r in bowl if y<top]+[(top,top_r),(top+.004,top_r*.96),(top+.003,0)]
    syrup = color(('BE531D','B22D54','E58B24')[style])
    tones=np.array([syrup+(juice-syrup)*min(1, max(0,(y-.27)/.52)) for y,_ in fluid])[:,None,:]
    m.vessel(np.zeros(3),fluid,tones,'matte',sectors=64)
    m.vessel(np.zeros(3),[(top-.004,top_r),(top+.006,top_r*.985),(top+.003,top_r*.94)],
             .55*juice+.45*color('FFEAC8'),'matte',sectors=64)
    for offset,tilt in [((-.047,top+.012,-.028),.23),((.038,top+.019,.029),-.46)]:
        m.rounded(offset,[.091,.064,.08],.017,.42*juice+.58*color('F9F5D7'),tilt)

    m.vessel(np.zeros(3),[(.994,radius+.003),(1.004,radius+.004),(1.010,radius-.002)],glass)
    m.vessel(np.zeros(3),[(.013,.158),(.024,.163),(.034,.155)],glass)
    # A narrow specular streak keeps the clear stem legible over a Gaussian-splat bar.
    m.tube([[.009,.048,-.015],[.009,.145,-.016],[.008,.255,-.016],[.012,.28,-.02]],
           .006,color('D2E5DE'),8,'glaze')
    start=np.array([-.035,.73,.02])
    end=np.array([-.17,1.24,.05])
    m.tube([start,end],.011,color('F8E6CB'),10)
    for t in (.41,.56,.71,.86):
        m.tube([start+(end-start)*t,start+(end-start)*(t+.053)],.0117,color('CF6766'),10)
    axis=unit(np.array([.27,.12,1.]))
    c=np.array([radius*.86,1.036,.014])
    fruit=('orange','lime','lemon')[style]
    rind=color(('F49328','72AB46','F4CD4A')[style])
    m.vessel(c,[(-.024,.126),(-.019,.134),(.019,.134),(.024,.126)],rind,
             material='matte',axis=axis,sectors=64)
    for sign in (-1,1):
        m.disc(c+sign*.024*axis,sign*axis,.127,fruit)
    if style == 1:
        for tilt in (.1,1.9):
            t,v=np.meshgrid(np.linspace(0,1,13),np.linspace(-1,1,9),indexing='ij')
            along=np.array([cos(tilt),.62,sin(tilt)])
            side=np.array([-sin(tilt),0.,cos(tilt)])
            base=np.array([-.04,.91,-.055])
            blade=base+t[...,None]*.20*along+(.045*np.sin(np.pi*t)*v)[...,None]*side
            blade[:,:,1]+=.025*np.sin(np.pi*t)*(1-v*v)
            m.patch(blade,color('71A451')*(.75+.25*(1-np.abs(v)))[...,None])
            m.tube(blade[:,4]+UP*.001,.0023,color('BACC75'),7)


def build_bar():
    bar=Model()
    for i,(foot,height) in enumerate(glass_feet()):
        # Set each glass on a cork coaster sunk slightly into its sampled bar top.
        # The near counter slopes across the panorama seam.
        surface = [-.236,-.233,-.237,-.182,-.185,-.18,-.232,-.241,-.247][i]
        foot[1] = surface
        bar.origin=foot.copy()
        bar.frame=np.eye(3)
        bar.vessel(np.zeros(3),[(-.006,0),(-.006,.022),(.002,.023),(.004,.022),(.004,0)],
                   color('AF815A'),material='matte')
        bar.disc(np.array([0,.00415,0]),UP,.022,"cork")
        cocktail(bar,foot+.0043*UP,height,(i+i//3)%3,.36+.61*(i%3) + (pi if 3 <= i < 6 else 0))
    bar.save(ASSETS/'worlds/bananito/counter-cocktails.glb')


if __name__=='__main__':
    garden=Model()
    lounger(garden)
    cliff_flowers(garden)
    garden.save(ASSETS/'worlds/strawberlina/cliff-garden.glb')
    build_bar()
