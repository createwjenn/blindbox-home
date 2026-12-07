"""Register the pool, its submerged bed and lily pads to the original villa panorama."""
from copy import deepcopy
import io
import struct

import numpy as np
from PIL import Image, ImageDraw
from scipy import ndimage

from import_world_mesh import write_textured_mesh


def water_plane(u, v, level):
    bearing = (u-.75)*2*np.pi
    radius = level*np.tan(v*np.pi)
    return np.stack((radius*np.cos(bearing), np.full_like(radius,level), radius*np.sin(bearing)), axis=-1)


def png_bytes(image):
    data = io.BytesIO()
    image.save(data,'PNG')
    return data.getvalue()


def bake_pond(folder, photo, doc, primitive):
    # Bank, footbridge and deck surveyed in the 1152-wide reference panorama.
    # The left margin passes beneath real overhanging plants.
    # Inside lip of each deck, surveyed at twice the reference resolution.
    # Trace the near corner where the decking changes direction as well as
    # the far bridge. These pixels are also used to register the raised coping.
    trace = [(71,68),(131,73),(211,68),(283,56),(376,42),(473,50),(560,54),
             (630,54),(645,75),(662,100),(686,134),(713,163),(745,191),
             (793,222),(754,231),(693,240),(624,245),(554,245),(496,237),
             (429,222),(365,207),(305,245),(258,222),(207,193),(163,160),
             (130,131),(106,112)]
    outline = (np.asarray(trace) + [1380,583])/2
    original = (folder.parent/'shoreline.bin').read_bytes()
    w,h,x0,z0,old_step,level = struct.unpack_from('>IIffff',original)
    original_mask = np.frombuffer(original,'u1',offset=24).reshape(h,w)
    polygon = water_plane(outline[:,0]/1152,outline[:,1]/576,level)[:,[0,2]]
    step = old_step
    low = np.minimum(polygon.min(0),[x0,z0])-3*step
    high = np.maximum(polygon.max(0),[x0+(w-1)*step,z0+(h-1)*step])+3*step
    cols, rows = np.ceil((high-low)/step).astype(int)+1
    mask_image = Image.new('L',(cols,rows))
    ImageDraw.Draw(mask_image).polygon([tuple(pt) for pt in (polygon-low)/step],fill=255)
    z,x = np.indices((rows,cols))*step
    x += low[0]
    z += low[1]
    previous = ndimage.map_coordinates(original_mask,[(z-z0)/old_step,(x-x0)/old_step],order=1)
    inside = (np.asarray(mask_image)>0) | (previous>128)
    # Continue beneath the opaque coping; even a grazing stereo view must
    # see water right up to it. The fade is entirely behind the visible lip.
    inside = ndimage.distance_transform_edt(~inside)*step <= .15
    distance = ndimage.distance_transform_edt(inside)*step
    fade = np.clip(distance/.085,0,1)
    edge = np.rint(255*fade*fade*(3-2*fade)).astype('u1')
    (folder/'shoreline.bin').write_bytes(struct.pack('>IIffff',cols,rows,*low,step,level)+edge.tobytes())

    # The original captured water carries a frozen mirror image. Give the live
    # reflection a diffuse bottom, with visible pebbles near the shallow edge.
    bed_depth = .025+np.minimum(distance*.46,.39)
    xyz = np.stack((x,level-bed_depth,z),axis=2).astype('<f4')
    grid = np.arange(x.size).reshape(x.shape)
    keep = ndimage.binary_dilation(inside,iterations=1)[:-1,:-1]
    a,b,c,d = [corners[keep] for corners in (grid[:-1,:-1],grid[1:,:-1],grid[:-1,1:],grid[1:,1:])]
    faces = np.stack((a,b,c,c,b,d),axis=-1).astype('<u4')
    coords = np.stack(((x-low[0])/(x.max()-low[0]),(z-low[1])/(z.max()-low[1])),axis=2)
    size = 1024
    ry,rx = np.indices((size,size),dtype='f4')/(size-1)
    depth = ndimage.map_coordinates(bed_depth,[ry*(rows-1),rx*(cols-1)],order=1)
    # Local tonal variation from the villa's own stone path.
    gravel = np.asarray(photo.crop((84,1470,202,1528)).convert('L'),dtype='f4')
    grain = ndimage.map_coordinates(gravel,[ry*960 + 4*np.sin(rx*20),rx*1040+6*np.cos(ry*15)],order=1,mode='reflect')
    grain = np.clip((grain-grain.mean())/max(8,grain.std()),-2,2)
    shallow = np.exp(-depth*6.3)
    bed = np.array([27,55,46])+shallow[:,:,None]*[73,51,28]+(grain*(5+10*shallow))[:,:,None]
    normals = np.zeros_like(xyz); normals[:,:,1] = 1
    write_textured_mesh(folder/'pond-bed.glb',doc,primitive,xyz.reshape(-1,3),normals.reshape(-1,3),
                        coords.astype('<f4').reshape(-1,2),faces,png_bytes(Image.fromarray(bed.clip(0,255).astype('u1'))))

    # Cut the yellow-green lily pads from their static reflections. Project a
    # subdivided patch onto the water so they hold their actual footprint in stereo.
    # Trace each visible group in the source image. Keep dark leaf lobes
    # and red buds connected to their bright seed pixels.
    groups = [
        [(563,151),(576,139),(605,134),(624,129),(663,129),(690,136),(707,146),
         (719,162),(711,173),(690,180),(656,185),(628,182),(604,184),(577,177),(563,166)],
        [(564,85),(582,78),(609,78),(633,82),(651,88),(667,100),(652,109),
         (624,112),(600,108),(584,104),(577,97),(564,97)],
        [(478,68),(495,64),(519,65),(538,72),(531,84),(507,90),(482,85)],
        [(93,78),(131,75),(162,77),(198,86),(217,100),(257,100),(271,109),
         (249,119),(218,119),(190,110),(162,108),(140,102),(118,107),(100,98)],
        [(546,60),(565,58),(591,62),(621,61),(634,71),(615,77),(576,78),(554,75)]]
    all_xy = (np.concatenate(groups)+[1380,583])*2
    lo,hi = all_xy.min(0)-4,all_xy.max(0)+5
    pads = np.asarray(photo.crop((*lo,*hi)).convert('RGB'))
    region = Image.new('L',(int(hi[0]-lo[0]),int(hi[1]-lo[1])))
    draw = ImageDraw.Draw(region)
    for group in groups:
        draw.polygon([tuple(x) for x in (np.asarray(group)+[1380,583])*2-lo], fill=255)
    r,g,b = pads.astype(float).transpose(2,0,1)
    limits = np.asarray(region)>0
    bright = limits & (g>78) & (g>b*1.22) & (r>b*1.14)
    leaf_or_bud = limits & ((g>b*1.09)&(r>b*1.05)&(g>43) | (r>g*1.18)&(r>82))
    leaf = ndimage.binary_propagation(bright,mask=leaf_or_bud)
    leaf = ndimage.binary_fill_holes(ndimage.binary_closing(leaf,iterations=2))
    labels,count = ndimage.label(leaf)
    sizes = np.bincount(labels.ravel())
    leaf &= sizes[labels]>=28
    alpha = ndimage.gaussian_filter(leaf.astype(float),.55)
    cushion = ndimage.distance_transform_edt(leaf)
    rgba = Image.fromarray(np.dstack((pads,np.rint(255*alpha))).astype('u1'))
    # Slightly lift and cup the leaves above the highest local ripple. Index only
    # the occupied cells, so even widely spaced pads remain inexpensive.
    nx,ny = np.ceil((hi-lo)/5).astype(int)+1
    vv,uu = np.indices((ny,nx),dtype='f4'); vv/=ny-1; uu/=nx-1
    pts = water_plane((lo[0]+uu*(hi[0]-lo[0]))/photo.width,
                      (lo[1]+vv*(hi[1]-lo[1]))/photo.height,level)
    texels = [vv*(pads.shape[0]-1),uu*(pads.shape[1]-1)]
    pts[:,:,1] += .035 + .008*np.minimum(1,ndimage.map_coordinates(cushion,texels,order=1)/12)
    ii = np.arange(uu.size).reshape(uu.shape)
    use = ndimage.map_coordinates(ndimage.maximum_filter(leaf.astype('u1'),size=13),texels,order=0)[:-1,:-1]>0
    a,b,c,d=[j[use] for j in (ii[:-1,:-1],ii[1:,:-1],ii[:-1,1:],ii[1:,1:])]
    normals=np.zeros_like(pts); normals[:,:,1]=1
    leaf_doc=deepcopy(doc)
    leaf_doc['materials'][0].update(alphaMode='MASK',alphaCutoff=.4,doubleSided=True)
    write_textured_mesh(folder/'lily-pads.glb',leaf_doc,primitive,pts.reshape(-1,3).astype('<f4'),
                        normals.reshape(-1,3).astype('<f4'),np.stack((uu,vv),-1).reshape(-1,2),
                        np.stack((a,b,c,c,b,d),-1),png_bytes(rgba))
    footprint = Image.new('L',(1152,576))
    ImageDraw.Draw(footprint).polygon([tuple(p) for p in outline],fill=255)
    def wetness(points):
        return ndimage.map_coordinates(edge,[(points[:,2]-low[1])/step,(points[:,0]-low[0])/step],order=1)/255
    return level, wetness, np.asarray(footprint)
