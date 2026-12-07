"""Reconstruct the photographed upper flight where the scanned balusters break into shards."""
import io
import numpy as np
from PIL import Image
from scipy import ndimage
from refine_dream_house import spherical_uv
from import_world_mesh import write_textured_mesh
from mesh_course_surface import REGISTRATION


def restore_staircase(folder, capture, faces, panorama, doc, primitive):
    # The upward flight straddles the equirectangular seam. Sample the nearest
    # original depth on each ray, including the wall behind the thin goldwork.
    w, h = 1024, 512
    left, right, top, bottom = -239, 264, 95, 512
    depth = np.full((bottom-top+1, right-left+1), np.inf)
    tri = capture[faces]
    for a in range(7):
        for b in range(7-a):
            points = (a*tri[:,0] + b*tri[:,1] + (6-a-b)*tri[:,2])/6
            u, v = spherical_uv(points).T
            x = np.rint(((u+.5)%1-.5)*w).astype(int)-left
            y = np.rint(v*h).astype(int)-top
            valid = (x>=0)&(x<depth.shape[1])&(y>=0)&(y<depth.shape[0])
            np.minimum.at(depth, (y[valid], x[valid]), np.linalg.norm(points[valid], axis=1))
    nearest = ndimage.distance_transform_edt(~np.isfinite(depth),return_indices=True)[1]
    depth = depth[tuple(nearest)]
    # Median depth suppresses isolated foreground needles. A soft inverse-depth
    # transition keeps the continuous ribbon stable as the viewer leans sideways.
    inverse = ndimage.gaussian_filter(ndimage.median_filter(1/depth.clip(1.6, 16),size=7),14)
    u, v = np.meshgrid(np.arange(left,right+1)/w, np.arange(top,bottom+1)/h)
    # The fitted depth changes slowly. Keep the original texel density with a lighter grid.
    u, v, inverse = u[::3,::3], v[::3,::3], inverse[::3,::3]
    phi, theta = (u-.5)*(2*np.pi), v*np.pi
    ray = np.stack((np.sin(theta)*np.sin(phi), np.cos(theta), -np.sin(theta)*np.cos(phi)),axis=-1)
    scale, *offset = REGISTRATION['ballerina-capuccina']
    pos = (ray/inverse[:,:,None]*scale+offset).reshape(-1,3).astype('<f4')
    # Place the patch boundary away from the balusters. Its halo overlaps
    # surviving original wall and floor triangles, avoiding a visible seam.
    def coverage(u, v):
        return np.minimum.reduce(((u+.224)/.018, (.249-u)/.018, (v-.207)/.026, np.ones_like(v)))
    grid = np.arange(u.size).reshape(u.shape)
    use = coverage(u[:-1,:-1], v[:-1,:-1]) > 0
    a,b,c,d = [i[use] for i in (grid[:-1,:-1],grid[:-1,1:],grid[1:,:-1],grid[1:,1:])]
    indices = np.column_stack((a,c,b,b,c,d)).ravel()
    photo = np.asarray(Image.open(panorama).convert('RGB'))
    height,width = photo.shape[:2]
    x0,x1 = int(np.floor(u.min()*width))-2,int(np.ceil(u.max()*width))+3
    y0,y1 = int(v.min()*height)-2,min(height, int(v.max()*height)+3)
    crop = photo[y0:y1, np.arange(x0,x1)%width]
    png = io.BytesIO(); Image.fromarray(crop).save(png,'PNG')
    uv = np.stack(((u*width-x0)/(x1-x0),(v*height-y0)/(y1-y0)),axis=-1).reshape(-1,2).astype('<f4')
    write_textured_mesh(folder/'staircase.glb',doc,primitive,pos,-ray.reshape(-1,3).astype('<f4'),uv,indices,png.getvalue())
    fu,fv = spherical_uv(tri.mean(1)).T
    return coverage((fu+.5)%1-.5,fv) < .5
