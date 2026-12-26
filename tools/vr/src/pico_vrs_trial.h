/* Explicit opt-in renderer integration experiment. Never auto-enable for games.
 * The first client is our own single-pool, single-primary-CB, single color-pass
 * Vulkan renderer. It provides a validated per-frame mask; this layer owns the
 * GPU attachment and records upload/barriers before the scene draw. No pixels
 * are shaded twice. Production support needs per-command-buffer resource leases.
 */
#ifndef DD_PICO_VRS_TRIAL_H
#define DD_PICO_VRS_TRIAL_H
#include <vulkan/vulkan.h>
#include <stdint.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#define DD_VRS_APP "DroidDeck VRS compatibility layer test"
#define DD_VRS_W 768u
#define DD_VRS_H 384u
#define DD_VRS_TILE 8u
#define DD_VRS_MW (DD_VRS_W/DD_VRS_TILE)
#define DD_VRS_MH (DD_VRS_H/DD_VRS_TILE)
#define DD_VRS_BYTES (DD_VRS_MW*DD_VRS_MH)

struct dd_vrs_trial {
    VkDevice device;
    PFN_vkGetDeviceProcAddr get;
    VkPhysicalDeviceMemoryProperties mem;
    VkBuffer staging;
    VkDeviceMemory staging_mem;
    void *mapped;
    VkImage rate;
    VkDeviceMemory rate_mem;
    VkImageView view;
    VkCommandPool pool;
    VkCommandBuffer cb;
    unsigned int used, initialized, mask_ready, disabled;
    unsigned int attached, fallback;
    uint32_t width,height,mw,mh;
    size_t bytes;
    uint8_t *mask;
    VkImageView expected_color,expected_depth;
};
#define DDV(T,F) ((PFN_vk##F)(T)->get((T)->device,"vk" #F))
static int dd_vrs_env(void) {
    const char *v=getenv("DROIDDECK_VRS_LAYER_EXPERIMENT");
    return v && !strcmp(v,"1");
}
static int dd_vrs_selected(const VkInstanceCreateInfo *ci) {
    if(!dd_vrs_env()||!ci||!ci->pApplicationInfo||!ci->pApplicationInfo->pApplicationName)return 0;
    const char *app=ci->pApplicationInfo->pApplicationName;
    if(!strcmp(app,DD_VRS_APP))return 1;
    if(!strcmp(app,"DroidDeck VRS multi-target test"))return 2;
    return 0;
}
static uint32_t dd_vrs_memory(const struct dd_vrs_trial *t,uint32_t bits,VkMemoryPropertyFlags flags) {
    for(uint32_t i=0;i<t->mem.memoryTypeCount;++i)
        if((bits&(1u<<i)) && (t->mem.memoryTypes[i].propertyFlags&flags)==flags) return i;
    return UINT32_MAX;
}
static int dd_vrs_features(const VkDeviceCreateInfo *ci) {
    int extension=0, pipeline=0, attachment=0, dynamic=0;
    for(uint32_t i=0;i<ci->enabledExtensionCount;i++)
        extension |= !strcmp(ci->ppEnabledExtensionNames[i],VK_KHR_FRAGMENT_SHADING_RATE_EXTENSION_NAME);
    for(const VkBaseInStructure *p=ci->pNext;p;p=p->pNext) {
        if(p->sType==VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FRAGMENT_SHADING_RATE_FEATURES_KHR) {
            const VkPhysicalDeviceFragmentShadingRateFeaturesKHR *f=(const void*)p;
            pipeline=f->pipelineFragmentShadingRate; attachment=f->attachmentFragmentShadingRate;
        } else if(p->sType==VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DYNAMIC_RENDERING_FEATURES)
            dynamic=((const VkPhysicalDeviceDynamicRenderingFeatures*)p)->dynamicRendering;
        else if(p->sType==VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES)
            dynamic=((const VkPhysicalDeviceVulkan13Features*)p)->dynamicRendering;
    }
    return extension && pipeline && attachment && dynamic;
}
static void dd_vrs_free_gpu(struct dd_vrs_trial *t) {
    VkDevice d=t->device;
    if(t->mapped) DDV(t,UnmapMemory)(d,t->staging_mem);
    if(t->view) DDV(t,DestroyImageView)(d,t->view,NULL);
    if(t->rate) DDV(t,DestroyImage)(d,t->rate,NULL);
    if(t->rate_mem) DDV(t,FreeMemory)(d,t->rate_mem,NULL);
    if(t->staging) DDV(t,DestroyBuffer)(d,t->staging,NULL);
    if(t->staging_mem) DDV(t,FreeMemory)(d,t->staging_mem,NULL);
    t->mapped=NULL; t->view=VK_NULL_HANDLE;t->rate=VK_NULL_HANDLE;t->rate_mem=VK_NULL_HANDLE;
    t->staging=VK_NULL_HANDLE;t->staging_mem=VK_NULL_HANDLE;
}
static int dd_vrs_alloc(struct dd_vrs_trial *t) {
    VkDevice d=t->device;
    VkMemoryRequirements req;
    VkBufferCreateInfo b={.sType=VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,.size=t->bytes,
        .usage=VK_BUFFER_USAGE_TRANSFER_SRC_BIT,.sharingMode=VK_SHARING_MODE_EXCLUSIVE};
    if(DDV(t,CreateBuffer)(d,&b,NULL,&t->staging)!=VK_SUCCESS) goto failed;
    DDV(t,GetBufferMemoryRequirements)(d,t->staging,&req);
    uint32_t type=dd_vrs_memory(t,req.memoryTypeBits,VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT|VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
    if(type==UINT32_MAX) goto failed;
    VkMemoryAllocateInfo a={.sType=VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,.allocationSize=req.size,.memoryTypeIndex=type};
    if(DDV(t,AllocateMemory)(d,&a,NULL,&t->staging_mem)!=VK_SUCCESS ||
       DDV(t,BindBufferMemory)(d,t->staging,t->staging_mem,0)!=VK_SUCCESS ||
       DDV(t,MapMemory)(d,t->staging_mem,0,VK_WHOLE_SIZE,0,&t->mapped)!=VK_SUCCESS) goto failed;
    VkImageCreateInfo i={.sType=VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO,.imageType=VK_IMAGE_TYPE_2D,
        .format=VK_FORMAT_R8_UINT,.extent={t->mw,t->mh,1},.mipLevels=1,.arrayLayers=1,
        .samples=VK_SAMPLE_COUNT_1_BIT,.tiling=VK_IMAGE_TILING_OPTIMAL,
        .usage=VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_FRAGMENT_SHADING_RATE_ATTACHMENT_BIT_KHR,
        .sharingMode=VK_SHARING_MODE_EXCLUSIVE,.initialLayout=VK_IMAGE_LAYOUT_UNDEFINED};
    if(DDV(t,CreateImage)(d,&i,NULL,&t->rate)!=VK_SUCCESS) goto failed;
    DDV(t,GetImageMemoryRequirements)(d,t->rate,&req);
    type=dd_vrs_memory(t,req.memoryTypeBits,VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    if(type==UINT32_MAX) goto failed;
    a.allocationSize=req.size;a.memoryTypeIndex=type;
    if(DDV(t,AllocateMemory)(d,&a,NULL,&t->rate_mem)!=VK_SUCCESS ||
       DDV(t,BindImageMemory)(d,t->rate,t->rate_mem,0)!=VK_SUCCESS) goto failed;
    VkImageViewCreateInfo v={.sType=VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO,.image=t->rate,
        .viewType=VK_IMAGE_VIEW_TYPE_2D,.format=VK_FORMAT_R8_UINT,
        .subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1}};
    if(DDV(t,CreateImageView)(d,&v,NULL,&t->view)!=VK_SUCCESS) goto failed;
    return 1;
failed:
    dd_vrs_free_gpu(t);
    return 0;
}
static struct dd_vrs_trial *dd_vrs_init(VkDevice d, VkPhysicalDevice p,VkInstance inst,
    PFN_vkGetInstanceProcAddr get_i, PFN_vkGetDeviceProcAddr get_d,const VkDeviceCreateInfo *ci) {
    if(!dd_vrs_features(ci)) return NULL;
    PFN_vkGetPhysicalDeviceMemoryProperties memory=(PFN_vkGetPhysicalDeviceMemoryProperties)get_i(inst,"vkGetPhysicalDeviceMemoryProperties");
    PFN_vkGetPhysicalDeviceProperties2 props=(PFN_vkGetPhysicalDeviceProperties2)get_i(inst,"vkGetPhysicalDeviceProperties2");
    PFN_vkGetPhysicalDeviceFormatProperties format=(PFN_vkGetPhysicalDeviceFormatProperties)get_i(inst,"vkGetPhysicalDeviceFormatProperties");
    PFN_vkGetPhysicalDeviceFragmentShadingRatesKHR rates=(PFN_vkGetPhysicalDeviceFragmentShadingRatesKHR)get_i(inst,"vkGetPhysicalDeviceFragmentShadingRatesKHR");
    if(!memory||!props||!format||!rates) return NULL;
    VkPhysicalDeviceFragmentShadingRatePropertiesKHR fs={.sType=VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FRAGMENT_SHADING_RATE_PROPERTIES_KHR};
    VkPhysicalDeviceProperties2 pp={.sType=VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2,.pNext=&fs};
    props(p,&pp);
    if(fs.minFragmentShadingRateAttachmentTexelSize.width>DD_VRS_TILE ||
       fs.minFragmentShadingRateAttachmentTexelSize.height>DD_VRS_TILE ||
       fs.maxFragmentShadingRateAttachmentTexelSize.width<DD_VRS_TILE ||
       fs.maxFragmentShadingRateAttachmentTexelSize.height<DD_VRS_TILE) return NULL;
    VkFormatProperties fmt;format(p,VK_FORMAT_R8_UINT,&fmt);
    if(!(fmt.optimalTilingFeatures&VK_FORMAT_FEATURE_FRAGMENT_SHADING_RATE_ATTACHMENT_BIT_KHR)) return NULL;
    uint32_t n=0;if(rates(p,&n,NULL)!=VK_SUCCESS||!n||n>64) return NULL;
    VkPhysicalDeviceFragmentShadingRateKHR arr[64]={0};
    for(uint32_t j=0;j<n;j++)arr[j].sType=VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FRAGMENT_SHADING_RATE_KHR;
    if(rates(p,&n,arr)!=VK_SUCCESS)return NULL;
    int one=0,two=0;
    for(uint32_t j=0;j<n;j++)if(arr[j].sampleCounts&VK_SAMPLE_COUNT_1_BIT){
       one|=arr[j].fragmentSize.width==1&&arr[j].fragmentSize.height==1;
       two|=arr[j].fragmentSize.width==2&&arr[j].fragmentSize.height==2;}
    if(!one||!two)return NULL;
    struct dd_vrs_trial *t=calloc(1,sizeof(*t));if(!t)return NULL;
    t->device=d;t->get=get_d;memory(p,&t->mem);
    fprintf(stderr,"[droiddeck-vrs-trial] renderer attachment features initialized; awaiting actual target\n");
    return t;
}
/* Never override an app's existing attachment or unknown rendering path. */
static int dd_vrs_configure(struct dd_vrs_trial *t,uint32_t width,uint32_t height) {
    // Each eye in this explicit SBS contract has a whole number of rate tiles.
    // Unknown layouts and oversized diagnostic workloads must be left unmodified.
    if(!t||t->disabled||t->used||width<8||height<8||width%8||height%8||
       (uint64_t)width*height>8388608ull)return 0;
    if(t->mask&&width==t->width&&height==t->height)return 1;
    // First configuration or after the owning pool's successful reset. No old
    // command buffers are allowed to be executable/pending under this test contract.
    if(t->mask){dd_vrs_free_gpu(t);free(t->mask);t->mask=NULL;}
    t->initialized=0;t->mask_ready=0;t->width=width;t->height=height;t->mw=width/8;t->mh=height/8;
    t->bytes=(size_t)t->mw*t->mh;t->mask=calloc(t->bytes,1);
    if(!t->mask||!dd_vrs_alloc(t)){free(t->mask);t->mask=NULL;t->disabled=1;return 0;}
    fprintf(stderr,"[droiddeck-vrs-trial] renderer attachment configured %ux%u tiles=%ux%u\n",width,height,t->mw,t->mh);
    return 1;
}
static int dd_vrs_eligible(const struct dd_vrs_trial *t,const VkRenderingInfo *r) {
    return t && t->mask && r && !r->pNext && !r->flags && !r->viewMask && r->layerCount==1 &&
        !r->renderArea.offset.x && !r->renderArea.offset.y &&
        r->renderArea.extent.width==t->width && r->renderArea.extent.height==t->height &&
        r->colorAttachmentCount==1 && r->pColorAttachments && r->pColorAttachments[0].imageView &&
        !r->pColorAttachments[0].pNext &&
        r->pColorAttachments[0].resolveMode==VK_RESOLVE_MODE_NONE &&
        (!t->expected_color||r->pColorAttachments[0].imageView==t->expected_color) && !r->pStencilAttachment &&
        (t->expected_depth?(r->pDepthAttachment&&r->pDepthAttachment->imageView==t->expected_depth&&
         !r->pDepthAttachment->pNext&&r->pDepthAttachment->resolveMode==VK_RESOLVE_MODE_NONE):!r->pDepthAttachment);
}
static int dd_vrs_set_mask(struct dd_vrs_trial *t,const uint8_t *mask,size_t len) {
    if(!t)return 0;
    t->mask_ready=0;
    if(t->disabled||!t->mask||!mask||len!=t->bytes)return 0;
    for(size_t i=0;i<len;i++)if(mask[i]!=0&&mask[i]!=5){t->mask_ready=0;return 0;}
    memcpy(t->mask,mask,len);t->mask_ready=1;return 1;
}
static void dd_vrs_note_allocate(struct dd_vrs_trial *t,const VkCommandBufferAllocateInfo *a,
    VkCommandBuffer const *cb) {
    if(!t||t->disabled)return;
    if(t->cb || a->level!=VK_COMMAND_BUFFER_LEVEL_PRIMARY || a->commandBufferCount!=1) {t->disabled=1;return;}
    t->pool=a->commandPool;t->cb=cb[0];
}
static void dd_vrs_note_reset(struct dd_vrs_trial *t,VkCommandPool pool) {
    if(t&&pool==t->pool){t->used=0;t->mask_ready=0;}
}
static void dd_vrs_barrier(struct dd_vrs_trial *t,VkCommandBuffer cb,VkImageLayout from,VkImageLayout to,
    VkPipelineStageFlags src,VkPipelineStageFlags dst,VkAccessFlags sa,VkAccessFlags da) {
    VkImageMemoryBarrier b={.sType=VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,.srcAccessMask=sa,.dstAccessMask=da,
        .oldLayout=from,.newLayout=to,.srcQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED,.dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED,
        .image=t->rate,.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1}};
    DDV(t,CmdPipelineBarrier)(cb,src,dst,0,0,NULL,0,NULL,1,&b);
}
/* The caller resets its sole pool after queue completion, sets the mask, and
 * records exactly one render pass. Any other path goes unmodified. This limited
 * lifetime contract is deliberately not generalized to arbitrary games. */
static int dd_vrs_render(struct dd_vrs_trial *t,VkCommandBuffer cb,const VkRenderingInfo *info,
    PFN_vkCmdBeginRendering next) {
    if(!t||t->disabled||cb!=t->cb||t->used||!dd_vrs_eligible(t,info)||!t->mask_ready){
        if(t)t->fallback++;
        return 0;
    }
    memcpy(t->mapped,t->mask,t->bytes);t->mask_ready=0;t->used=1;
    /* Preserve the tracked layout between completed submissions, and use a broad
       dependency to cover the Turnip attachment cache on current hardware. */
    dd_vrs_barrier(t,cb,t->initialized?VK_IMAGE_LAYOUT_FRAGMENT_SHADING_RATE_ATTACHMENT_OPTIMAL_KHR:VK_IMAGE_LAYOUT_UNDEFINED,VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
        t->initialized?VK_PIPELINE_STAGE_ALL_COMMANDS_BIT:VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,VK_PIPELINE_STAGE_TRANSFER_BIT,
        t->initialized?VK_ACCESS_MEMORY_READ_BIT:0,VK_ACCESS_TRANSFER_WRITE_BIT);
    VkBufferImageCopy copy={.imageSubresource={VK_IMAGE_ASPECT_COLOR_BIT,0,0,1},
        .imageExtent={t->mw,t->mh,1}};
    DDV(t,CmdCopyBufferToImage)(cb,t->staging,t->rate,VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,1,&copy);
    dd_vrs_barrier(t,cb,VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,VK_IMAGE_LAYOUT_FRAGMENT_SHADING_RATE_ATTACHMENT_OPTIMAL_KHR,
        VK_PIPELINE_STAGE_TRANSFER_BIT,VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
        VK_ACCESS_TRANSFER_WRITE_BIT,VK_ACCESS_MEMORY_READ_BIT|VK_ACCESS_FRAGMENT_SHADING_RATE_ATTACHMENT_READ_BIT_KHR);
    VkMemoryBarrier all={.sType=VK_STRUCTURE_TYPE_MEMORY_BARRIER,.srcAccessMask=VK_ACCESS_MEMORY_WRITE_BIT,
        .dstAccessMask=VK_ACCESS_MEMORY_READ_BIT|VK_ACCESS_MEMORY_WRITE_BIT};
    DDV(t,CmdPipelineBarrier)(cb,VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,0,1,&all,0,NULL,0,NULL);
    t->initialized=1;
    VkRenderingFragmentShadingRateAttachmentInfoKHR a={.sType=VK_STRUCTURE_TYPE_RENDERING_FRAGMENT_SHADING_RATE_ATTACHMENT_INFO_KHR,
        .imageView=t->view,.imageLayout=VK_IMAGE_LAYOUT_FRAGMENT_SHADING_RATE_ATTACHMENT_OPTIMAL_KHR,
        .shadingRateAttachmentTexelSize={DD_VRS_TILE,DD_VRS_TILE}};
    VkRenderingInfo ri=*info;ri.pNext=&a;next(cb,&ri);t->attached++;return 1;
}
static void dd_vrs_shutdown(struct dd_vrs_trial *t){
    if(!t)return;
    fprintf(stderr,"[droiddeck-vrs-trial] attachment_passes=%u fallback_passes=%u\n",t->attached,t->fallback);
    dd_vrs_free_gpu(t);free(t->mask);free(t);
}
#undef DDV
#endif
