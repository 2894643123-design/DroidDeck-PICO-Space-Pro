#include "../src/pico_vrs_projection.h"
#include <cstdio>
#include <cstdlib>
#include <vector>
#include <limits>
using namespace droiddeck::vrs;
#define CHECK(c) do{if(!(c)){std::fprintf(stderr,"FAIL %d: %s\n",__LINE__,#c);std::abort();}}while(0)
static Eye eye(float l,float r,float t,float b,float theta=0){
    const float c=std::cos(theta),s=std::sin(theta);
    return {l,r,t,b,{{c,0,s},{0,1,0},{-s,0,c}}};
}
int main(){
    Stereo s{{eye(-1.2f,.8f,-1,1),eye(-.8f,1.2f,-1,1)},1920,1800};
    CHECK(validate(s)&&mask_bytes(s)==108000);
    float u,v;CHECK(project_uv(s.eyes[0],{0,0,-1},u,v));CHECK(std::fabs(u-.6f)<1e-5f&&std::fabs(v-.5f)<1e-5f);
    CHECK(project_uv(s.eyes[1],{0,0,-1},u,v));CHECK(std::fabs(u-.4f)<1e-5f);
    CHECK(project_uv(s.eyes[0],{0,.3f,-1},u,v)&&v<.5f); // up is low image y
    auto cant=eye(-1,1,-1,1,.20f);
    CHECK(project_uv(cant,{0,0,-1},u,v)&&u>.59f&&u<.61f);
    std::vector<uint8_t> a(mask_bytes(s)),b(a.size());
    int x[2],y[2];CHECK(mask(s,{0,0,-1},15.5f,a.data(),a.size(),x,y));
    CHECK(x[0]==144&&x[1]==336&&y[0]==112&&y[1]==112);
    CHECK(a[size_t(y[0])*480+x[0]]==0&&a[size_t(y[1])*480+x[1]]==0);
    CHECK(a.front()==5&&a.back()==5);
    CHECK(mask(s,{.4f,.1f,-1},15.5f,b.data(),b.size(),x,y)&&a!=b);
    CHECK(x[0]>144&&x[1]>336&&y[0]<112&&y[1]<112);
    CHECK(!mask(s,{0,0,1},15.5f,b.data(),b.size(),x,y));
    CHECK(std::all_of(b.begin(),b.end(),[](uint8_t v){return v==0;}));
    CHECK(!mask(s,{5,0,-1},15.5f,b.data(),b.size(),x,y)); // not in common visible frustum
    auto invalid=s;invalid.eyes[0].eyeToHead[0][0]=0;
    CHECK(!mask(invalid,{0,0,-1},15.5f,b.data(),b.size(),x,y));
    CHECK(std::all_of(b.begin(),b.end(),[](uint8_t v){return v==0;}));
    invalid=s;invalid.eyeWidth=1921;CHECK(!validate(invalid));
    invalid=s;invalid.eyeWidth=3840;invalid.height=3600;CHECK(!validate(invalid));
    s.eyeWidth=384;s.height=384;std::vector<uint8_t> small(mask_bytes(s));
    CHECK(mask(s,{0,0,-1},15.5f,small.data(),small.size(),x,y));CHECK(x[0]!=x[1]-48);
    std::puts("PASS asymmetric eye projection, canted rotation, vertical direction, actual resolution, angular masks and fail-full-quality");
}
