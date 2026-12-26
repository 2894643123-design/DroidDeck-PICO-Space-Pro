#include "../src/pico_vrs_trial.h"
#ifdef NDEBUG
#undef NDEBUG
#endif
#include <assert.h>
#include <stdio.h>

static unsigned barriers, copies, renders;
static VkCommandBuffer fakecb=(VkCommandBuffer)(uintptr_t)1;
static VkImage fake_rate=(VkImage)(uintptr_t)2;
static VkImageView fake_view=(VkImageView)(uintptr_t)3;
static VkBuffer fake_buffer=(VkBuffer)(uintptr_t)4;
static void VKAPI_CALL barrier(VkCommandBuffer cb,VkPipelineStageFlags src,VkPipelineStageFlags dst,VkDependencyFlags flags,
    uint32_t n,const VkMemoryBarrier *a,uint32_t b,const VkBufferMemoryBarrier *c,uint32_t m,const VkImageMemoryBarrier *im){
    (void)src;(void)flags;(void)b;(void)c; if(n==1){assert(a&&m==0&&dst==VK_PIPELINE_STAGE_ALL_COMMANDS_BIT);return;}
    assert(cb==fakecb&&m==1&&im->image==fake_rate);
    assert(dst==(barriers%2?VK_PIPELINE_STAGE_ALL_COMMANDS_BIT:VK_PIPELINE_STAGE_TRANSFER_BIT));
    assert(im->newLayout==(barriers%2?VK_IMAGE_LAYOUT_FRAGMENT_SHADING_RATE_ATTACHMENT_OPTIMAL_KHR:VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL));
    barriers++;
}
static void VKAPI_CALL copy(VkCommandBuffer cb,VkBuffer b,VkImage im,VkImageLayout l,uint32_t n,const VkBufferImageCopy *c){
    assert(cb==fakecb&&im==fake_rate&&b==fake_buffer&&l==VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL&&n==1);
    assert(c->imageExtent.width==DD_VRS_MW&&c->imageExtent.height==DD_VRS_MH);copies++;
}
static void VKAPI_CALL begin(VkCommandBuffer cb,const VkRenderingInfo *r){
    const VkRenderingFragmentShadingRateAttachmentInfoKHR *a=(const void*)r->pNext;
    assert(cb==fakecb&&a&&a->sType==VK_STRUCTURE_TYPE_RENDERING_FRAGMENT_SHADING_RATE_ATTACHMENT_INFO_KHR&&a->imageView==fake_view);
    assert(a->shadingRateAttachmentTexelSize.width==8&&a->shadingRateAttachmentTexelSize.height==8);renders++;
}
static PFN_vkVoidFunction VKAPI_CALL gdp(VkDevice d,const char *n){
    (void)d;
    if(!strcmp(n,"vkCmdPipelineBarrier"))return (PFN_vkVoidFunction)barrier;
    if(!strcmp(n,"vkCmdCopyBufferToImage"))return (PFN_vkVoidFunction)copy;
    return NULL;
}
int main(void){
    VkApplicationInfo app={.sType=VK_STRUCTURE_TYPE_APPLICATION_INFO,.pApplicationName=DD_VRS_APP};
    VkInstanceCreateInfo instance={.sType=VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,.pApplicationInfo=&app};
#ifdef _WIN32
    _putenv_s("DROIDDECK_VRS_LAYER_EXPERIMENT","0");
#else
    setenv("DROIDDECK_VRS_LAYER_EXPERIMENT","0",1);
#endif
    assert(!dd_vrs_selected(&instance));
#ifdef _WIN32
    _putenv_s("DROIDDECK_VRS_LAYER_EXPERIMENT","1");
#else
    setenv("DROIDDECK_VRS_LAYER_EXPERIMENT","1",1);
#endif
    app.pApplicationName="ordinary game";assert(!dd_vrs_selected(&instance));
    app.pApplicationName=DD_VRS_APP;assert(dd_vrs_selected(&instance));
    const char *extension=VK_KHR_FRAGMENT_SHADING_RATE_EXTENSION_NAME;
    VkPhysicalDeviceFragmentShadingRateFeaturesKHR fs={.sType=VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FRAGMENT_SHADING_RATE_FEATURES_KHR,
        .pipelineFragmentShadingRate=VK_TRUE,.attachmentFragmentShadingRate=VK_TRUE};
    VkPhysicalDeviceDynamicRenderingFeatures dr={.sType=VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DYNAMIC_RENDERING_FEATURES,.pNext=&fs,.dynamicRendering=VK_TRUE};
    VkDeviceCreateInfo di={.sType=VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO,.pNext=&dr,.enabledExtensionCount=1,.ppEnabledExtensionNames=&extension};
    assert(dd_vrs_features(&di));fs.attachmentFragmentShadingRate=VK_FALSE;assert(!dd_vrs_features(&di));
    fs.attachmentFragmentShadingRate=VK_TRUE;di.enabledExtensionCount=0;assert(!dd_vrs_features(&di));
    uint8_t data[DD_VRS_BYTES],gpu[DD_VRS_BYTES],storage[DD_VRS_BYTES];memset(data,5,sizeof(data));data[37]=0;
    struct dd_vrs_trial t={.get=gdp,.cb=fakecb,.pool=(VkCommandPool)(uintptr_t)7,.mapped=gpu,.staging=fake_buffer,.rate=fake_rate,.view=fake_view,.width=DD_VRS_W,.height=DD_VRS_H,.mw=DD_VRS_MW,.mh=DD_VRS_MH,.bytes=DD_VRS_BYTES,.mask=storage};
    VkRenderingAttachmentInfo ai={.sType=VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO,.imageView=(VkImageView)(uintptr_t)9};
    VkRenderingInfo r={.sType=VK_STRUCTURE_TYPE_RENDERING_INFO,.renderArea={{0,0},{DD_VRS_W,DD_VRS_H}},.layerCount=1,.colorAttachmentCount=1,.pColorAttachments=&ai};
    assert(dd_vrs_eligible(&t,&r));assert(!dd_vrs_render(&t,fakecb,&r,begin));
    assert(dd_vrs_set_mask(&t,data,sizeof(data)));
    assert(dd_vrs_render(&t,fakecb,&r,begin));assert(!memcmp(data,gpu,sizeof(data)));assert(!dd_vrs_render(&t,fakecb,&r,begin));assert(barriers==2&&copies==1&&renders==1);
    dd_vrs_note_reset(&t,t.pool);assert(!dd_vrs_render(&t,fakecb,&r,begin));
    assert(dd_vrs_set_mask(&t,data,sizeof(data)));data[4]=3;assert(!dd_vrs_set_mask(&t,data,sizeof(data)));assert(!dd_vrs_render(&t,fakecb,&r,begin));
    data[4]=0;assert(dd_vrs_set_mask(&t,data,sizeof(data)));assert(!dd_vrs_set_mask(&t,data,sizeof(data)-1));assert(!dd_vrs_render(&t,fakecb,&r,begin));
    r.pDepthAttachment=&ai;assert(!dd_vrs_eligible(&t,&r));r.pDepthAttachment=NULL;
    r.viewMask=3;assert(!dd_vrs_eligible(&t,&r));r.viewMask=0;
    r.renderArea.extent.width=100;assert(!dd_vrs_eligible(&t,&r));r.renderArea.extent.width=DD_VRS_W;
    r.pNext=&ai;assert(!dd_vrs_eligible(&t,&r));r.pNext=NULL;
    ai.resolveMode=VK_RESOLVE_MODE_AVERAGE_BIT;assert(!dd_vrs_eligible(&t,&r));ai.resolveMode=VK_RESOLVE_MODE_NONE;
    assert(dd_vrs_set_mask(&t,data,sizeof(data)));assert(dd_vrs_render(&t,fakecb,&r,begin));assert(barriers==4&&renders==2&&copies==2);
    assert(t.attached==2);
    puts("PASS: actual layer mask upload sequence, one-shot lifetime, fail-closed render eligibility and invalid masks");
    return 0;
}
