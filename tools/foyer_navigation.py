"""Survey the playable upper landing and the red-carpeted flight in the supplied foyer GLB."""
import json
import struct

import numpy as np
from scipy import ndimage
from foyer_flight import axis, width, tread_height, EDGES
from foyer_lounge_floor import FLOOR


def survey_foyer(path, folder):
    raw = path.read_bytes()
    n = struct.unpack_from('<I', raw, 12)[0]
    doc = json.loads(raw[20:20+n])
    primitive = doc['meshes'][0]['primitives'][0]

    def array(i, dtype, width):
        accessor = doc['accessors'][i]
        view = doc['bufferViews'][accessor['bufferView']]
        offset = 28+n + view.get('byteOffset', 0) + accessor.get('byteOffset', 0)
        return np.frombuffer(raw, dtype, accessor['count']*width, offset).reshape(-1, width)

    # Same source-to-survey registration as the scene's parent transform.
    vertices = array(primitive['attributes']['POSITION'], '<f4', 3)[:, [0,2,1]].copy()
    vertices[:,2] *= -1
    vertices = vertices*.677 + [.018, -.069, -.009]
    faces = array(primitive['indices'], '<u4', 1).reshape(-1, 3)
    a,b,c = vertices[faces].transpose(1,0,2)
    normal = np.cross(b-a,c-a)
    center = (a+b+c)/3
    flat = (abs(normal[:,1]) > .68*np.linalg.norm(normal,axis=1)) & (center[:,1]>-1.65) & (center[:,1]<.20)
    a,b,c = a[flat],b[flat],c[flat]
    e,f = b-a,c-a

    # The replacement capture has one carpeted flight rising toward -Z.
    # Its centre turns slightly left along the ascent. The right-hand lounge
    # is a different level, separated by the railing.
    cell = .04
    iz,ix = np.mgrid[-104:85,-35:45]
    x,z = (ix+.5)*cell,(iz+.5)*cell
    runner = (abs(x-axis(z)) < width(z)-.012) & (z >= EDGES[0]) & (z < EDGES[-1])
    landing = (x > -1.10) & (x < -.30) & (z > -3.85) & (z < -2.63)
    # Across the bottom threshold the library opens up. The lounge aisle runs
    # between the stairs and the coffee table, with a wider turn by the armchair.
    doorway = (x > -.22) & (x < .51) & (z > .35) & (z < 1.60)
    library = (x > -.38) & (x < 1.13) & (z > 1.47) & (z < 3.20)
    lounge = (x > -.065) & (x < .31) & (z > -3.37) & (z < -.85)
    salon = (x > .06) & (x < .78) & (z > -1.18) & (z < .42)
    allowed = runner | landing | doorway | library | lounge | salon
    grade = np.where(landing, -.16, np.where(doorway | library,-1.35,-1.42))
    grade = np.where(runner,tread_height(z),grade)
    height = np.full(ix.shape,np.nan)
    best = np.full(ix.shape,np.inf)
    x0,z0 = x[0,0],z[0,0]
    tri = np.stack((a,b,c),axis=1)
    lo=np.maximum(np.ceil((tri[:,:,[0,2]].min(1)-[x0,z0])/cell).astype(int),0)
    hi=np.minimum(np.floor((tri[:,:,[0,2]].max(1)-[x0,z0])/cell).astype(int),
                  [ix.shape[1]-1,ix.shape[0]-1])
    for i in np.flatnonzero((lo<=hi).all(1)):
        left,top=lo[i];right,bottom=hi[i]
        area=np.s_[top:bottom+1,left:right+1]
        dx,dz=x[area]-a[i,0],z[area]-a[i,2]
        det=e[i,0]*f[i,2]-e[i,2]*f[i,0]
        u=(dx*f[i,2]-dz*f[i,0])/det
        v=(e[i,0]*dz-e[i,2]*dx)/det
        y=a[i,1]+u*e[i,1]+v*f[i,1]
        error=abs(y-grade[area])
        take=allowed[area] & (u>=0) & (v>=0) & (u+v<=1) & (error<.15) & (error<best[area])
        height[area][take]=y[take]
        best[area][take]=error[take]
    # Close sub-footprint cracks along the photogrammetric treads. The gallery
    # opening and the balustrades remain outside the authored surface mask.
    valid = np.isfinite(height)
    distance,nearest=ndimage.distance_transform_edt(~valid,return_indices=True)
    fill=allowed & ~valid & (distance<=1.45)
    height[fill]=height[tuple(nearest)][fill]
    # The collision survey and the visible tread share every nosing.
    height[(lounge | salon) & ~runner & ~doorway & np.isfinite(height)]=FLOOR
    height[runner]=tread_height(z[runner])
    lounge_entry=(z >= -.21) & (z < .49) & (x >= axis(z)+width(z)-.012) & (x < .80)
    offset=x-axis(z)-width(z)
    drop=np.clip(1+np.floor(np.maximum(0,offset)/.076),1,4)/4
    height[lounge_entry]=(tread_height(z)+drop*(-1.42-tread_height(z)))[lounge_entry]
    # Only connect nearby supporting surfaces. Gaps and vertical risers beyond
    # a single step break connectivity even when their X/Z cells touch.
    values = {(int(i),int(j)):round(float(y),4)
              for i,j,y in zip(ix.ravel(),iz.ravel(),height.ravel()) if np.isfinite(y)}
    def neighbours(key):
        x,z = key
        for k in ((x+1,z),(x-1,z),(x,z+1),(x,z-1)):
            yield k if k in values and abs(values[k]-values[key])<=.14 else None
    start = min(values,key=lambda k:(k[0]+.5)**2+(k[1]-6)**2)
    order = [start]
    ids = {start:0}
    for key in order:
        for other in neighbours(key):
            if other is not None and other not in ids:
                ids[other]=len(order)
                order.append(other)
    rows=[[i,j,values[i,j],None,*[ids.get(k,-1) for k in neighbours((i,j))]] for i,j in order]
    # Keep a trail down the runner, with destinations in each room. Snap the
    # trail into the guarded playable graph once more after runtime erosion.
    sites=(np.asarray(order)+.5)*cell
    targets=[(axis(z),z) for z in np.linspace(-1.98,.60,8)]
    targets += [(.18,z) for z in (-3.03,-2.55,-2.07,-1.59,-1.14)]
    targets += [(.24,-.73),(.54,-.45),(.26,-.13),(.52,.12)]
    targets += [(.12,.99),(.27,1.36)]
    targets += [(-.12,1.79),(.28,1.80),(.69,1.78),(.92,2.02),(.46,2.16),
                (-.12,2.22),(.04,2.55),(.62,2.56),(.88,2.90),(.33,2.96),(-.13,2.92)]
    assert len(targets)==30
    picks=[int(np.argmin(((sites-site)**2).sum(1))) for site in targets]
    assert len(set(picks))==30
    spawn=int(np.argmin(((sites-[axis(-2.52),-2.52])**2).sum(1)))
    survey = dict(cell=cell,runSpeed=1.9,nodes=rows,pickups=picks,spawnIndex=spawn)
    (folder/'navigation.json').write_text(json.dumps(survey,separators=(',',':')))
