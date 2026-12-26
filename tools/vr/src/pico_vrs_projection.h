#pragma once
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <algorithm>

namespace droiddeck::vrs {
constexpr uint32_t Tile=8;
constexpr uint64_t MaxPixels=8388608; // bounded isolated-test allocation, not a player resolution limit
struct Eye {
    float left,right,top,bottom; // OpenVR GetProjectionRaw: y is down
    float eyeToHead[3][3];       // rotation only; gaze is a ray, not a position
};
struct Stereo {
    Eye eyes[2];
    uint32_t eyeWidth=0,height=0;
};
struct Ray { float x,y,z; };
inline bool normalize(Ray &r) {
    const float s=r.x*r.x+r.y*r.y+r.z*r.z;
    if(!std::isfinite(s)||s<1e-6f)return false;
    const float inv=1/std::sqrt(s);r.x*=inv;r.y*=inv;r.z*=inv;return true;
}
inline bool valid_eye(const Eye &e) {
    if(!std::isfinite(e.left)||!std::isfinite(e.right)||!std::isfinite(e.top)||!std::isfinite(e.bottom)||
        !(e.left<0&&e.right>0&&e.top<0&&e.bottom>0)||
        e.right-e.left<.1f||e.bottom-e.top<.1f||
        std::max({std::fabs(e.left),std::fabs(e.right),std::fabs(e.top),std::fabs(e.bottom)})>10.f)return false;
    for(int i=0;i<3;++i)for(int j=0;j<3;++j){
        float d=0;for(int k=0;k<3;++k)d+=e.eyeToHead[k][i]*e.eyeToHead[k][j];
        if(!std::isfinite(d)||std::fabs(d-(i==j?1.f:0.f))>.01f)return false;
    }
    const auto &m=e.eyeToHead;float det=m[0][0]*(m[1][1]*m[2][2]-m[1][2]*m[2][1])-
        m[0][1]*(m[1][0]*m[2][2]-m[1][2]*m[2][0])+m[0][2]*(m[1][0]*m[2][1]-m[1][1]*m[2][0]);
    return std::fabs(det-1)<.02f;
}
inline size_t mask_bytes(const Stereo &s) {
    if(s.eyeWidth<Tile||s.height<Tile||s.eyeWidth%Tile||s.height%Tile||
        uint64_t(s.eyeWidth)*2*s.height>MaxPixels)return 0;
    return size_t(s.eyeWidth/Tile)*2*(s.height/Tile);
}
inline bool validate(const Stereo &s){return mask_bytes(s)&&valid_eye(s.eyes[0])&&valid_eye(s.eyes[1]);}
inline bool to_eye(const Eye &e,Ray head,Ray &v) {
    if(!normalize(head))return false;
    const auto &m=e.eyeToHead;
    v={m[0][0]*head.x+m[1][0]*head.y+m[2][0]*head.z,
       m[0][1]*head.x+m[1][1]*head.y+m[2][1]*head.z,
       m[0][2]*head.x+m[1][2]*head.y+m[2][2]*head.z};
    return normalize(v)&&v.z<-.05f;
}
inline bool project_uv(const Eye &e,Ray head,float &u,float &v,Ray *er=nullptr) {
    if(!valid_eye(e))return false;Ray ray;
    if(!to_eye(e,head,ray))return false;
    u=(ray.x/-ray.z-e.left)/(e.right-e.left);
    v=(-ray.y/-ray.z-e.top)/(e.bottom-e.top);
    if(er)*er=ray;
    return std::isfinite(u)&&std::isfinite(v)&&u>=0&&u<=1&&v>=0&&v<=1;
}
inline bool mask(const Stereo &s,Ray gaze,float coreDegrees,uint8_t *dst,size_t size,
                 int cx[2],int cy[2]) {
    if(!dst||!size)return false;
    std::fill(dst,dst+size,uint8_t(0)); // all invalid/unsupported inputs fail to full quality
    if(!validate(s)||size!=mask_bytes(s)||!std::isfinite(coreDegrees)||coreDegrees<5||coreDegrees>45)return false;
    float u[2],v[2];Ray eyes[2];
    for(int i=0;i<2;i++)if(!project_uv(s.eyes[i],gaze,u[i],v[i],&eyes[i]))return false;
    const uint32_t w=s.eyeWidth/Tile,h=s.height/Tile,tw=2*w;
    const float cosine=std::cos(coreDegrees*3.14159265358979323846f/180.f), cos2=cosine*cosine;
    for(int i=0;i<2;++i){
        const Eye &e=s.eyes[i];const Ray a=eyes[i];
        cx[i]=int(i*w+std::min(w-1,uint32_t(u[i]*w)));
        cy[i]=int(std::min(h-1,uint32_t(v[i]*h)));
        for(uint32_t y=0;y<h;++y){
            const float yt=-(e.top+(float(y)+.5f)*(e.bottom-e.top)/h);
            for(uint32_t x=0;x<w;++x){
                const float xt=e.left+(float(x)+.5f)*(e.right-e.left)/w;
                const float dot=a.x*xt+a.y*yt-a.z;
                // Exact angular cone for the ray (xt,yt,-1), no per-tile sqrt needed.
                const bool full=dot>0&&dot*dot>=cos2*(xt*xt+yt*yt+1);
                dst[size_t(y)*tw+i*w+x]=full?0:5;
            }
        }
    }
    return true;
}
}
