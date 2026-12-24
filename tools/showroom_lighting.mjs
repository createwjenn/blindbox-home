// Offline lighting for the fixed showroom. Normals and visibility are evaluated
// once, in product space, with +Z pointing towards the inspection aisle.
import {crc32, deflateSync} from 'node:zlib';
import assert from 'node:assert/strict';

const {min,max,sin,cos,sqrt,pow,exp,PI}=Math;
const clamp=t=>min(1,max(0,t));
const sq=x=>x*x;
const tau=2*PI;
const linear=hex=>[0,2,4].map(i=>pow(parseInt(hex.slice(i,i+2),16)/255,2.2));
const normalize=v=>v.map(x=>x/Math.hypot(...v));

// Seamless material samples. Use repeat sampling rather than duplicating a
// large lightmap on every mesh. No downloaded textures or runtime shaders.
function noise(x,y,w,h,seed=17) {
    const ix=Math.floor(x),iy=Math.floor(y);
    function hash(i,j) {
        let n=Math.imul((i+w)%w,374761393)^Math.imul((j+h)%h,668265263)^seed;
        n=Math.imul(n^(n>>>13),1274126177);
        return ((n^(n>>>16))>>>0)/4294967296-.5;
    }
    const u=sq(x-ix)*(3-2*(x-ix)),v=sq(y-iy)*(3-2*(y-iy));
    return (1-v)*((1-u)*hash(ix,iy)+u*hash(ix+1,iy))+v*((1-u)*hash(ix,iy+1)+u*hash(ix+1,iy+1));
}
function png(w,h,pixel) {
    const bytes=Buffer.alloc((1+3*w)*h);
    for(let y=0;y<h;y++) for(let x=0;x<w;x++){
        const rgb=pixel((x+.5)/w,(y+.5)/h,x,y);
        const i=y*(3*w+1)+1+x*3;
        for(let k=0;k<3;k++)bytes[i+k]=Math.round(clamp(rgb[k])*255);
    }
    const word=n=>{const b=Buffer.alloc(4);b.writeUInt32BE(n);return b};
    const chunk=(tag,b)=>{
        const payload=Buffer.concat([Buffer.from(tag),b]);
        return Buffer.concat([word(b.length),payload,word(crc32(payload))]);
    };
    return Buffer.concat([Buffer.from('89504e470d0a1a0a','hex'),
        chunk('IHDR',Buffer.concat([word(w),word(h),Buffer.from([8,2,0,0,0])])),
        chunk('IDAT',deflateSync(bytes)),chunk('IEND',Buffer.alloc(0))]);
}
const tiles=new Map();
function tile(kind) {
    if(tiles.has(kind))return tiles.get(kind);
    const width=kind==='veneer'||kind.startsWith('hide')?384:192;
    const image=png(width,width,(u,v,x,y)=>{
        const n=(sx,sy)=>noise(u*sx,v*sy,sx,sy);
        const dust=n(width,width);
        let tone;
        if(kind==='veneer') {
            const bend=.021*n(3,4)+.004*n(6,14)+.0012*sin(4*PI*u+sin(tau*v));
            const grain=v+bend;
            const ring=sin(tau*(grain*39+.8*n(3,11)));
            const pores=noise(u*40,grain*295,40,295);
            tone=.84+.096*noise(u*3,grain*21,3,21)+.026*ring+.103*noise(u*6,grain*92,6,92)
                +.114*pores-.038*pow(max(0,ring),8)+.026*dust;
            return [tone+.032,tone+.011,tone-.021];
        }
        if(kind.startsWith('hide')) {
            // Use the saddle's continuous source UVs for a single hide per chair.
            const brown=kind==='hide-brown';
            const spot=noise(u*5,v*5,5,5,brown?51:29)+.48*n(10,9)+.17*n(23,25)+.08*dust;
            const cream=clamp((spot-.065)*34+.5);
            const hair=.085*n(213,53)+.043*dust+.04*n(45,16);
            const coat=brown?[.50,.295,.16]:[.21,.185,.17];
            return coat.map((base,k)=>base+([.89,.838,.758][k]-base)*cream+hair);
        }
        if(kind==='weave') {
            const thread=sin(tau*48*u)*cos(tau*48*v);
            tone=.876+.102*thread+.085*n(56,5)+.068*n(5,56)+.16*dust;
        } else if(kind==='leather') {
            const grain=n(67,62)+.48*n(24,32);
            tone=.882+.09*n(9,13)+.061*dust-.083*exp(-sq(grain*11));
        } else if(kind==='stone') {
            const vein=sin(5*tau*v+4*n(3,5)+.66*sin(2*tau*u));
            tone=.90+.13*n(6,10)+.065*vein+.082*dust-.105*pow(max(0,-vein),12);
        } else {
            tone=.95+.026*n(12,16)+.052*dust;
        }
        return [tone,tone,tone];
    });
    tiles.set(kind,image);
    return image;
}

// Drop superseded UVs, colours and texture data before packing these static GLBs.
export function packMesh(j,body) {
    assert(!j.animations && !j.skins && j.buffers.length===1);
    function keep(key,refs) {
        if(!j[key])return;
        const table=new Map();
        for(const [obj,field] of refs) {
            const id=obj[field];
            assert(j[key][id]);
            if(!table.has(id))table.set(id,table.size);
            obj[field]=table.get(id);
        }
        if(table.size)j[key]=Array.from(table.keys(),id=>j[key][id]);
        else delete j[key];
    }
    const parts=j.meshes.flatMap(m=>m.primitives);
    keep('materials',parts.map(p=>[p,'material']));
    const maps=[];
    for(const m of j.materials)for(const layer of [m,m.pbrMetallicRoughness]) {
        for(const [k,v] of Object.entries(layer))if(v && k.endsWith('Texture'))maps.push([v,'index']);
    }
    keep('textures',maps);
    keep('images',(j.textures||[]).map(t=>[t,'source']));
    keep('samplers',(j.textures||[]).filter(t=>t.sampler!=null).map(t=>[t,'sampler']));
    keep('accessors',parts.flatMap(p=>[[p,'indices'],...Object.keys(p.attributes).map(k=>[p.attributes,k])]));
    keep('bufferViews',[...j.accessors,...(j.images||[])].map(a=>[a,'bufferView']));
    const chunks=[];
    let length=0;
    for(const v of j.bufferViews) {
        const start=v.byteOffset||0,pad=(-v.byteLength)&3;
        chunks.push(body.subarray(start,start+v.byteLength),Buffer.alloc(pad));
        v.byteOffset=length;
        length+=v.byteLength+pad;
    }
    j.buffers[0].byteLength=length;
    return Buffer.concat(chunks);
}

// Keep the source mesh, UV seams, hierarchy and dimensions. Additional buffers
// contain only the sampled material and a compact linear vertex-light channel.
function writer(asset) {
    const {json:j,body}=asset;
    const pieces=[body], ids=new Map();
    let length=body.length;
    j.extensionsUsed=[...new Set([...(j.extensionsUsed||[]),'KHR_materials_unlit'])];
    function view(data,target) {
        const pad=(-data.byteLength)&3;
        const id=j.bufferViews.push({buffer:0,byteOffset:length,byteLength:data.byteLength,target})-1;
        pieces.push(data,Buffer.alloc(pad));length+=data.byteLength+pad;
        return id;
    }
    function attr(id) {
        const a=j.accessors[id],v=j.bufferViews[a.bufferView];
        const type={5121:Uint8Array,5123:Uint16Array,5125:Uint32Array,5126:Float32Array}[a.componentType];
        assert(!v.byteStride);
        return new type(body.buffer,body.byteOffset+(v.byteOffset||0)+(a.byteOffset||0),
            a.count*({SCALAR:1,VEC2:2,VEC3:3,VEC4:4}[a.type]));
    }
    function attribute(p,key,data,type) {
        const id=view(Buffer.from(data.buffer,data.byteOffset,data.byteLength),34962);
        const count=j.accessors[p.attributes.POSITION].count;
        const packed=data instanceof Uint8Array;
        p.attributes[key]=j.accessors.push({bufferView:id,componentType:packed?5121:5126,
            normalized:packed||undefined,count,type})-1;
    }
    function texture(name,data) {
        if(ids.has(name))return ids.get(name);
        const source=(j.images??=[]).push({name,mimeType:'image/png',bufferView:view(data)})-1;
        const index=(j.textures??=[]).push({source})-1;
        ids.set(name,index);
        return index;
    }
    function finish() {
        const raw=Buffer.concat(pieces);
        assert.equal(raw.length,length);
        asset.body=packMesh(j,raw);
        assert.equal(asset.body.length,j.buffers[0].byteLength);
    }
    return {attr,attribute,texture,finish};
}

// Orthographic depth maps for visibility integration and cast shadows. Sample
// the upper and lower hemispheres so the undersides of cushions still get bounce.
function raster(map,size,x,y,z,idx) {
    for(let i=0;i<idx.length;i+=3) {
        const a=idx[i],b=idx[i+1],c=idx[i+2];
        const ax=x[a],ay=y[a],bx=x[b]-ax,by=y[b]-ay,cx=x[c]-ax,cy=y[c]-ay;
        const area=bx*cy-by*cx;
        if(Math.abs(area)<1e-6)continue;
        const x0=max(0,Math.ceil(min(ax,x[b],x[c]))),x1=min(size-1,Math.floor(max(ax,x[b],x[c])));
        const y0=max(0,Math.ceil(min(ay,y[b],y[c]))),y1=min(map.length/size-1,Math.floor(max(ay,y[b],y[c])));
        for(let v=y0;v<=y1;v++) for(let u=x0;u<=x1;u++) {
            const t=((u-ax)*cy-(v-ay)*cx)/area;
            const s=((v-ay)*bx-(u-ax)*by)/area;
            if(t<0 || s<0 || t+s>1)continue;
            const depth=z[a]+t*(z[b]-z[a])+s*(z[c]-z[a]);
            const k=v*size+u;
            if(depth>map[k])map[k]=depth;
        }
    }
}
function occlusion(parts,extent) {
    const size=288, samples=56, depth=new Float32Array(size*size);
    const m=(size-3)/extent;
    for(let k=0;k<samples;k++) {
        const dy=2*(k+.5)/samples-1,h=sqrt(1-dy*dy),a=k*2.39996323;
        const s=sin(a),c=cos(a);
        depth.fill(-Infinity);
        for(const {pos,idx,x,y,z} of parts) {
            for(let i=0;i<x.length;i++) {
                const u=pos[i*3],v=pos[i*3+1],w=pos[i*3+2];
                x[i]=(u*c-w*s)*m+size/2;
                y[i]=(v*h-dy*(u*s+w*c))*m+size/2;
                z[i]=v*dy+h*(u*s+w*c);
            }
            raster(depth,size,x,y,z,idx);
        }
        for(const {normal,x,y,z,ao} of parts) {
            for(let i=0;i<x.length;i++) {
                const dot=normal[i*3]*s*h+normal[i*3+1]*dy+normal[i*3+2]*c*h;
                if(dot<=0)continue;
                const delta=depth[Math.round(y[i])*size+Math.round(x[i])]-z[i];
                if(delta>extent*.005/max(.18,dot))ao[i]+=dot*4/samples;
            }
        }
    }
}
const key=normalize([-.68,.96,.56]),fill=normalize([.79,.22,.48]),rim=normalize([.3,.68,-.71]);
const gloss=normalize([-.48,.51,.78]),strip=normalize([.7,.13,.69]);
function sampleLight(nx,ny,nz,height,occluded,finish,albedo) {
    const lobe=d=>max(0,nx*d[0]+ny*d[1]+nz*d[2]);
    const soft=pow(max(0,.5+.5*ny),1.5);
    const visible=max(.18,1-.93*occluded)*(1-.32*exp(-height*18));
    const main=1.03*lobe(key),edge=.45*lobe(rim),bounce=.36*lobe(fill);
    let highlight=.022*pow(lobe(gloss),10);
    if(finish==='weave'||finish.startsWith('hide'))highlight=.07*pow(1-Math.abs(nz),3)*(.35+.65*soft)+.025*pow(lobe(gloss),6);
    if(finish==='veneer')highlight=.078*pow(lobe(gloss),18)+.035*pow(lobe(strip),15);
    if(finish==='leather')highlight=.17*pow(lobe(gloss),19)+.067*pow(lobe(strip),24)+.032*soft;
    if(finish==='glaze')highlight=.33*pow(lobe(gloss),45)+.14*pow(lobe(strip),42)+.035*pow(1-Math.abs(nz),3);
    if(finish==='opal')return [1,.87,.63].map(t=>t*(.86+.14*ny));
    const warm=main+.24*soft;
    return albedo.map((a,k)=>{
        const lit=.18+warm*[1,.954,.887][k]+bounce*[.79,.92,1.1][k]+edge;
        const base=(a*lit+highlight+[.013,.012,.013][k])*visible;
        return base<.8?base:.8+.2*(1-exp(-5*(base-.8)));
    });
}

function finishFor(material,title,tint) {
    const n=material.name.toLowerCase(),pbr=material.pbrMetallicRoughness;
    if(n.includes('walnut'))return ['veneer',linear(/oak|maple/i.test(title)?'d9ae79':'ac754b')];
    if(n==='reference upholstery'||n==='boucle loops') {
        if(/cowhide/i.test(title))return [/brown/i.test(title)?'hide-brown':'hide-black',[1,1,1]];
        if(/zebra/i.test(title))return ['pattern',[1,1,1]];
        const leather=/leather/i.test(title);
        const palette={'262222':'49423f','103BA5':'295bc2','132541':'345171','681D2A':'95283f','975124':'bb6731','246369':'3a8d8d'};
        return [leather?'leather':'weave',linear(palette[tint]||tint)];
    }
    if(n.includes('wool'))return ['wool',[1,1,1]];
    if(n.includes('stone'))return ['stone',linear('d6c3a2')];
    if(n.includes('opal') && /lamp/i.test(title))return ['opal',[1,1,1]];
    if(n.includes('chrome')||n.includes('brass')||material.alphaMode==='BLEND')return ['reflective',null];
    if(n.includes('linen'))return ['weave',linear('f1ebdc')];
    return ['glaze',(pbr.baseColorFactor||[1,1,1]).slice(0,3)];
}

// Generate the radiance once on the original geometry. The simplifier copies
// these attributes to the distance mesh so there is no lighting jump on approach.
export function lightProduct(asset,row) {
    const [,title,,tint]=row;
    const {json:j}=asset, out=writer(asset);
    const low=[Infinity,Infinity,Infinity],high=low.map(x=>-x);
    const parts=j.meshes.flatMap(m=>m.primitives).map(p=>{
        const points=out.attr(p.attributes.POSITION);
        for(let i=0;i<points.length;i++) {
            low[i%3]=min(low[i%3],points[i]);high[i%3]=max(high[i%3],points[i]);
        }
        const floats=()=>new Float32Array(points.length/3);
        const obscures=row[2]==='rug' ? 0 : j.materials[p.material].alphaMode==='BLEND' ? .32 : 1;
        return {p,pos:points.slice(),idx:out.attr(p.indices),normal:out.attr(p.attributes.NORMAL),obscures,
            x:floats(),y:floats(),z:floats(),ao:floats()};
    });
    const size=high.map((h,k)=>h-low[k]);
    for(const {pos} of parts)for(let i=0;i<pos.length;i++)pos[i]-=(high[i%3]+low[i%3])/2;
    if(row[2]!=='rug')occlusion(parts,Math.hypot(...size));

    for(const {p,pos,normal,ao} of parts) {
        const material=j.materials[p.material],pbr=material.pbrMetallicRoughness;
        const [finish,albedo]=finishFor(material,title,tint);
        delete material.emissiveFactor;
        delete material.emissiveTexture;
        if(finish==='reflective') {
            // Keep the actual view-dependent specular response for metal and glass.
            const glass=material.alphaMode==='BLEND';
            pbr.roughnessFactor=glass ? .14:.21;
            pbr.metallicFactor=glass ? .04:.81;
            if(title.startsWith('Clear') && glass)pbr.baseColorFactor=[.45,.76,.83,.42];
            material.emissiveFactor=pbr.baseColorFactor.slice(0,3).map(x=>x*(glass ? .22:.088));
            continue;
        }
        const rgb=new Uint8Array(ao.length*4);
        for(let i=0;i<ao.length;i++) {
            const k=3*i;
            const color=sampleLight(normal[k],normal[k+1],normal[k+2],
                pos[k+1]/size[1]+.5,ao[i],finish,albedo);
            for(let c=0;c<3;c++)rgb[4*i+c]=Math.round(255*clamp(color[c]));
            rgb[4*i+3]=255;
        }
        out.attribute(p,'COLOR_0',rgb,'VEC4');
        material.extensions={KHR_materials_unlit:{}};
        pbr.baseColorFactor=[1,1,1,1];
        if(finish.startsWith('hide')) {
            pbr.baseColorTexture={index:out.texture(finish,tile(finish))};
        } else if(['veneer','stone','weave','leather'].includes(finish)) {
            const uv=new Float32Array(ao.length*2);
            for(let i=0;i<ao.length;i++) {
                const x=pos[3*i],y=pos[3*i+1],z=pos[3*i+2];
                if(finish==='veneer') {
                    // Run the long fibres up the legs and around the bevels.
                    uv[i*2]=1.22*(y-.23*z)+.5;
                    uv[i*2+1]=1.88*(x+.71*z+.023*y)+.5;
                } else {
                    uv[i*2]=(x+.73*z)*3.5+.5;
                    uv[i*2+1]=(y+.52*z-.19*x)*3.5+.5;
                }
            }
            out.attribute(p,'TEXCOORD_0',uv,'VEC2');
            pbr.baseColorTexture={index:out.texture(finish,tile(finish))};
        }
    }
    out.finish();
    return parts;
}

// Project the actual merchandise silhouettes from an area light onto the
// floor and each shelf. The baked shadows remain stable across LOD switches.
function receiver(layout,models,tier) {
    const w=1024,h=tier===0?1024:96;
    const shadow=new Float32Array(w*h);
    const layers=tier===0?24:16;
    const map=new Float32Array(w*h);
    for(let step=0;step<layers;step++) {
        map.fill(-Infinity);
        const radius=sqrt((step+.5)/layers),angle=step*2.39996323;
        const sx=(tier===0 ? .26:-.22)+.39*radius*cos(angle);
        const sz=-.17+.36*radius*sin(angle);
        for(const display of layout) {
            const [cx,cy,cz]=display.position;
            if(Math.abs(cy-tier)>.01)continue;
            const sign=Math.sign(display.yaw),half=display.size[1]/2;
            for(const {pos,idx,x,y,z,obscures} of models.get(display.id)) {
                if(!obscures)continue;
                for(let i=0;i<x.length;i++) {
                    const up=pos[i*3+1]+half;
                    const px=cx+sign*pos[i*3+2]+sx*up;
                    const pz=cz-sign*pos[i*3]+sz*up;
                    x[i]=(tier===0?(px+6)/12:(pz+6.6)/13)*(w-1);
                    y[i]=(tier===0?(pz+8)/16:(px-shelfX(pz))/.84+.5)*(h-1);
                    z[i]=obscures;
                }
                raster(map,w,x,y,z,idx);
            }
        }
        for(let i=0;i<map.length;i++)if(map[i]>0)shadow[i]+=map[i]/layers;
    }
    // Blend neighbouring samples to suppress stair-stepping at grazing angles.
    for(let pass=0;pass<3;pass++) {
        map.set(shadow);
        for(let y=1;y<h-1;y++)for(let x=1;x<w-1;x++){
            const i=y*w+x;
            shadow[i]=(map[i]*4+map[i-1]+map[i+1]+map[i-w]+map[i+w])*.125;
        }
    }
    return png(w,h,(u,v,i,j)=>{
        const shade=1-(tier===0 ? .39:.34)*shadow[j*w+i];
        if(tier===0) {
            const x=u*12-6,z=v*16-8;
            const tileX=Math.abs((x+6)%1.2-.6), tileZ=Math.abs((z+8)%1.6-.8);
            const joint=tileX>.594||tileZ>.792 ? .93:1;
            const pools=.16*exp(-sq((x-3.6)/2.2))*(.56+.44*cos((z-.5)*tau/2.1))
                        +.09*exp(-sq((x+4.2)/1.6));
            const falloff=.79+pools-.14*pow(Math.abs(x)/6,6)-.12*pow(Math.abs(z)/8,8);
            const tone=shade*joint*(falloff+.044*noise(u*32,v*48,32,48)+.027*noise(i,j,w,h));
            return [tone,tone*.944,tone*.861];
        }
        const bay=(13*u-.64)/.98;
        const wash=.75+.10*cos(bay*tau)-.2*sq(2*v-1)+.05*noise(i,j,w,h);
        return [shade*wash,shade*wash*.84,shade*wash*.65];
    });
}
function shelfX(z){return -5.12+.18*sin(z*.64)+.10*sin(z*1.2)}
function architecturalLight(name,x,y,z) {
    const shelf=shelfX(z);
    const bay=(z+5.96)/.98;
    if(name.includes('LED')||name.includes('diffuser'))return [1,.92,.72];
    if(name.startsWith('Shelf_')||name.includes('crown')) {
        const depth=clamp((x-shelf+.42)/.84);
        const t=name.endsWith('_edge') ? .53+.21*cos(tau*bay):.17+.17*depth;
        return [t,t*.74,t*.46];
    }
    if(name.includes('slot')||name.includes('reveal'))return [.034,.028,.025];
    const side=exp(-sq((Math.abs(x)-6)/1.25));
    const end=exp(-sq((Math.abs(z)-8)/1.6));
    const uplight=.20*exp(-sq((y-3.05)/1.15))*(.67+.33*cos(1.67*z));
    const lamps=side*.48*exp(-sq((y-2.1)/1.42))*(.60+.40*cos(tau*(z-.5)/2.1));
    const frames=end*.36*exp(-sq((y-1.9)/1.5))*(.6+.4*cos((x+3.6)*tau/1.15));
    const trough=.40*exp(-sq((x+5.7)/.86)-sq((y-2.9)/.54));
    const overhead=.32*exp(-sq((x-2.5)/1.9))*(.6+.4*cos(tau*(z+1)/4));
    const t=.305+.08*y/6-.15*exp(-max(y,0)*3)+uplight+lamps+frames+trough+overhead;
    return [t,t*.90,t*.77];
}
export function lightRoom(asset,layout,models) {
    const out=writer(asset),j=asset.json;
    const mineral=out.texture('Fine mineral plaster',tile('plaster'));
    const brass=out.texture('Brushed champagne',png(128,256,(u,v,i,k)=>{
        const height=v*1.952;
        const led=[.38,1.18,1.98].reduce((s,y)=>s+.26*exp(-sq((height-y+.17)/.22)-sq((u-.5)/.42))
            -.19*exp(-sq((height-y)/.05)),0);
        const t=.54+.15*u+led+.032*noise(i,k,128,256)+.035*noise(u*5,k,5,256);
        return [t,t*.86,t*.69];
    }));
    const receivers=[0,.408,1.208,2.008].map(y=>out.texture('Contact shadows '+y,receiver(layout,models,y)));
    const materials=new Map();
    for(const mesh of j.meshes) {
        const p=mesh.primitives[0], pos=out.attr(p.attributes.POSITION);
        const name=mesh.name, floor=name==='Limestone_floor',tier=name.match(/^Shelf_(\d)_top$/);
        const surface=floor?0:tier?Number(tier[1])+1:-1;
        const plaster=p.material===0,fin=name.startsWith('Shelf_fin_');
        const label=surface>=0?'Receiver '+surface:plaster?'Warm mineral plaster':fin?'Brushed fins':'Champagne trim';
        if(!materials.has(label)) {
            const tex=surface>=0?receivers[surface]:plaster?mineral:fin?brass:null;
            const index=j.materials.push({name:label,doubleSided:true,extensions:{KHR_materials_unlit:{}},
                pbrMetallicRoughness:{metallicFactor:0,roughnessFactor:.75,
                    baseColorTexture:tex===null?undefined:{index:tex}}})-1;
            materials.set(label,index);
        }
        p.material=materials.get(label);
        const rgb=new Uint8Array(pos.length/3*4);
        const uv=out.attr(p.attributes.TEXCOORD_0);
        for(let i=0;i<pos.length/3;i++) {
            let [x,y,z]=pos.subarray(3*i,3*i+3);
            // Extend the end panels above the vault, including the steep spring
            // of the arch where linearly interpolated edges left a thin opening.
            if(name.startsWith('End_wall_')) {
                y=pos[3*i+1]=y*6.12/(2.6+3.2*sqrt(max(0,1-sq(x/6))));
                if(Math.abs(x)>5.99)pos[3*i]=x*1.01;
            }
            const light=surface>=0||fin?[1,1,1]:architecturalLight(name,x,y,z);
            for(let k=0;k<3;k++)rgb[i*4+k]=Math.round(255*clamp(light[k]));
            rgb[i*4+3]=255;
            if(surface>=0) {
                uv[i*2]=floor?(x+6)/12:(z+6.6)/13;
                uv[i*2+1]=floor?(z+8)/16:(x-shelfX(z))/.84+.5;
            } else if(fin) {
                uv[i*2]=clamp(.5+(x-shelfX(z))/.84);
                uv[i*2+1]=y/1.952;
            }
            // Close the gap where the side wall ripples past the end panel.
            if(name.startsWith('Organic_side_wall_')) {
                const edge=Math.sign(x)*6;
                pos[3*i]=edge+(x-edge)*clamp(8-Math.abs(z));
            }
            // Keep the thin luminaires under the vault along its sloping cross section.
            if(name.startsWith('Ceiling_')) {
                const zone=Number(name.at(-1))*4-5;
                const vault=2.6+(3.2+.18*sin(zone*.46+1.09))*sqrt(1-sq(2.5/6));
                pos[3*i+1]+=vault-5.42-.095-.255*(x-2.5);
            }
        }
        const bounds=j.accessors[p.attributes.POSITION];
        for(let k=0;k<3;k++) {
            let lo=Infinity,hi=-Infinity;
            for(let i=k;i<pos.length;i+=3){lo=min(lo,pos[i]);hi=max(hi,pos[i]);}
            bounds.min[k]=lo; bounds.max[k]=hi;
        }
        out.attribute(p,'COLOR_0',rgb,'VEC4');
    }
    out.finish();
}
