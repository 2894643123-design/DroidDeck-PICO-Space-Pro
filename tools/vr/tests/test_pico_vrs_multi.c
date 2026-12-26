#include "../src/pico_vrs_multi.h"
#include <stdio.h>
#include <stdlib.h>
#define CHECK(c) do{if(!(c)){fprintf(stderr,"FAIL %d: %s\n",__LINE__,#c);abort();}}while(0)
#define H(T,N) ((T)(uintptr_t)(N))
static unsigned copies,sceneBegins;
static void VKAPI_CALL barrier(VkCommandBuffer cb,VkPipelineStageFlags src,VkPipelineStageFlags dst,VkDependencyFlags flags,
    uint32_t n,const VkMemoryBarrier *a,uint32_t b,const VkBufferMemoryBarrier *c,uint32_t m,const VkImageMemoryBarrier *im) {
    (void)cb;(void)src;(void)dst;(void)flags;(void)n;(void)a;(void)b;(void)c;(void)m;(void)im;
}
static void VKAPI_CALL copy(VkCommandBuffer cb,VkBuffer b,VkImage im,VkImageLayout l,uint32_t n,const VkBufferImageCopy *c){
    CHECK(cb&&b&&im&&l==VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL&&n==1&&c->imageExtent.width==2&&c->imageExtent.height==2);copies++;
}
static void VKAPI_CALL begin(VkCommandBuffer cb,const VkRenderingInfo *r){
    const VkRenderingFragmentShadingRateAttachmentInfoKHR *a=(const void*)r->pNext;
    CHECK(cb&&a&&a->sType==VK_STRUCTURE_TYPE_RENDERING_FRAGMENT_SHADING_RATE_ATTACHMENT_INFO_KHR&&a->imageView&&a->shadingRateAttachmentTexelSize.width==8);sceneBegins++;
}
static PFN_vkVoidFunction VKAPI_CALL gdp(VkDevice d,const char *n){
    (void)d;
    if(!strcmp(n,"vkCmdPipelineBarrier"))return (PFN_vkVoidFunction)barrier;
    if(!strcmp(n,"vkCmdCopyBufferToImage"))return (PFN_vkVoidFunction)copy;
    return NULL;
}
int main(void){
    struct dd_vrs_multi m={0};m.get=gdp;
    VkCommandBuffer cb[2]={H(VkCommandBuffer,1),H(VkCommandBuffer,2)};
    VkCommandBufferAllocateInfo ai={.sType=VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,.level=VK_COMMAND_BUFFER_LEVEL_PRIMARY,.commandBufferCount=2,.commandPool=H(VkCommandPool,7)};
    dd_multi_allocate(&m,&ai,cb);CHECK(dd_multi_cb_index(&m,cb[0])>=0&&dd_multi_cb_index(&m,cb[1])>=0);
    VkPipeline scene=H(VkPipeline,14),ui=H(VkPipeline,15);CHECK(dd_multi_register_pipe(&m,scene));CHECK(!dd_multi_pipe(&m,ui));
    uint8_t storage[3][4],gpu[3][4],a[4]={5,0,0,5},b[4]={0,5,5,0};
    for(int i=0;i<3;i++){
        struct dd_vrs_trial *t=&m.slots[i].t;t->cb=cb[i%2];t->pool=ai.commandPool;
        t->get=gdp;t->mask=storage[i];t->mapped=gpu[i];t->width=16;t->height=16;t->mw=2;t->mh=2;t->bytes=4;
        t->view=H(VkImageView,30+i);t->rate=H(VkImage,40+i);t->staging=H(VkBuffer,50+i);
    }
    VkRenderingAttachmentInfo color={.sType=VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO,.imageView=H(VkImageView,11)};
    VkRenderingAttachmentInfo depth={.sType=VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO,.imageView=H(VkImageView,12)};
    VkRenderingInfo r={.sType=VK_STRUCTURE_TYPE_RENDERING_INFO,.renderArea={{0,0},{16,16}},.layerCount=1,.colorAttachmentCount=1,.pColorAttachments=&color,.pDepthAttachment=&depth};
    dd_multi_bind(&m,cb[0],VK_PIPELINE_BIND_POINT_GRAPHICS,scene);
    dd_multi_bind(&m,cb[1],VK_PIPELINE_BIND_POINT_GRAPHICS,scene);
    CHECK(dd_multi_prepare(&m,cb[0],scene,color.imageView,depth.imageView,16,16,a,4));
    CHECK(dd_multi_prepare(&m,cb[1],scene,color.imageView,depth.imageView,16,16,b,4));
    CHECK(dd_multi_render(&m,cb[0],&r,begin));CHECK(dd_multi_render(&m,cb[1],&r,begin));
    CHECK(m.active_slots==2&&m.peak_slots==2&&m.attached==2&&copies==2&&!memcmp(gpu[0],a,4)&&!memcmp(gpu[1],b,4));
    CHECK(!m.slots[0].t.initialized&&!m.slots[1].t.initialized);
    dd_multi_bind(&m,cb[0],VK_PIPELINE_BIND_POINT_GRAPHICS,ui);r.pDepthAttachment=NULL;
    CHECK(!dd_multi_render(&m,cb[0],&r,begin)&&m.skipped==1);
    dd_multi_bind(&m,cb[0],VK_PIPELINE_BIND_POINT_GRAPHICS,scene);r.pDepthAttachment=&depth;
    CHECK(dd_multi_prepare(&m,cb[0],scene,color.imageView,depth.imageView,16,16,b,4));
    CHECK(dd_multi_render(&m,cb[0],&r,begin)&&!memcmp(gpu[2],b,4));
    CHECK(!memcmp(gpu[0],a,4)); // separate pending allocation for second pass in same CB
    dd_multi_submitted(&m,cb[0]);CHECK(m.slots[0].t.initialized&&m.slots[2].t.initialized&&!m.slots[1].t.initialized);
    dd_multi_reset_cb(&m,cb[0],0);CHECK(m.active_slots==1&&m.slots[1].t.used&&!m.slots[0].t.used);
    dd_multi_reset_pool(&m,ai.commandPool,0);CHECK(m.active_slots==0&&!m.slots[1].t.used&&!m.slots[1].t.initialized); // unsubmitted CB remained undefined
    dd_multi_bind(&m,cb[0],VK_PIPELINE_BIND_POINT_GRAPHICS,scene);
    CHECK(dd_multi_prepare(&m,cb[0],scene,color.imageView,depth.imageView,16,16,a,4));
    CHECK(!dd_multi_prepare(&m,cb[0],ui,color.imageView,depth.imageView,16,16,a,4));
    CHECK(!dd_multi_render(&m,cb[0],&r,begin)); // stale pending mask must not attach
    CHECK(dd_multi_prepare(&m,cb[0],scene,color.imageView,depth.imageView,16,16,a,4));
    depth.imageView=H(VkImageView,99);
    CHECK(!dd_multi_render(&m,cb[0],&r,begin)); // incorrect attachment rejected
    CHECK(m.attached==3&&sceneBegins==3&&copies==3&&m.invalid==2);
    puts("PASS independent CB/pass leases, submission layout ownership, unmarked UI, wrong-target/duplicate-mark rejection and reset");
}
