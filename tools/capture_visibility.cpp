// Mark the faces visible from the panorama eye. Six perspective depth buffers avoid
// distortion at the equirectangular poles and preserve thin silhouettes against the sky.
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <limits>
#include <vector>

struct Point { float x, y, z; };
using Face = std::array<uint32_t, 3>;
constexpr int side = 1024;

static void raster(Point a, Point b, Point c, int id, std::vector<float>& depth, std::vector<int>& owner) {
    for (auto* p : {&a,&b,&c}) {
        p->z = 1.f / p->z;
        p->x = (1.f + p->x * p->z) * (.5f * side);
        p->y = (1.f + p->y * p->z) * (.5f * side);
    }
    float det = (b.y-c.y)*(a.x-c.x) + (c.x-b.x)*(a.y-c.y);
    if (std::abs(det) < 1e-9f) return;
    int x0 = std::max(0, int(std::floor(std::min({a.x,b.x,c.x}))));
    int x1 = std::min(side-1, int(std::ceil(std::max({a.x,b.x,c.x}))));
    int y0 = std::max(0, int(std::floor(std::min({a.y,b.y,c.y}))));
    int y1 = std::min(side-1, int(std::ceil(std::max({a.y,b.y,c.y}))));
    for (int y=y0; y<=y1; ++y) for (int x=x0; x<=x1; ++x) {
        float dx=x+.5f-c.x, dy=y+.5f-c.y;
        float u=((b.y-c.y)*dx + (c.x-b.x)*dy)/det;
        float v=((c.y-a.y)*dx + (a.x-c.x)*dy)/det;
        float w=1.f-u-v;
        if (std::min({u,v,w}) < 0.f) continue;
        float inverse=u*a.z + v*b.z + w*c.z;
        auto index=y*side+x;
        if (inverse > depth[index]) { depth[index]=inverse; owner[index]=id; }
    }
}

int main(int argc, char** argv) {
    bool exportDepth = argc == 2 && std::strcmp(argv[1], "--depth") == 0;
    uint32_t n,m;
    if (std::fread(&n,4,1,stdin)!=1 || std::fread(&m,4,1,stdin)!=1) return 1;
    std::vector<Point> points(n), view(n);
    std::vector<Face> faces(m);
    if (std::fread(points.data(),sizeof(Point),n,stdin)!=n ||
        std::fread(faces.data(),sizeof(Face),m,stdin)!=m) return 1;
    std::vector<uint8_t> seen(m);
    for (int axis=0; axis<3; ++axis) for (int sign : {-1,1}) {
        std::vector<float> depth(side*side);
        std::vector<int> owner(side*side,-1);
        for (uint32_t i=0; i<n; ++i) {
            float v[]={points[i].x,points[i].y,points[i].z};
            view[i]={v[(axis+1)%3],v[(axis+2)%3],sign*v[axis]};
        }
        for (uint32_t id=0; id<m; ++id) {
            const auto& f=faces[id];
            Point poly[4];
            int count=0;
            constexpr float near=.001f;
            for (int j=0; j<3; ++j) {
                auto a=view[f[j]], b=view[f[(j+1)%3]];
                if (a.z>=near) poly[count++]=a;
                if ((a.z>=near)!=(b.z>=near)) {
                    float t=(near-a.z)/(b.z-a.z);
                    poly[count++]={a.x+t*(b.x-a.x),a.y+t*(b.y-a.y),near};
                }
            }
            for (int k=2;k<count;++k) raster(poly[0],poly[k-1],poly[k],id,depth,owner);
        }
        if (exportDepth) {
            if (std::fwrite(depth.data(), sizeof(float), depth.size(), stdout) != depth.size()) return 1;
        } else {
            for (int id : owner) if (id>=0) seen[id]=1;
        }
    }
    if (exportDepth) return 0;
    return std::fwrite(seen.data(),1,m,stdout)==m ? 0 : 1;
}
