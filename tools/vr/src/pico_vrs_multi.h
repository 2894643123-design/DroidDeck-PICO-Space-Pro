/* Explicit cooperative multi-target renderer trial.
   Each marked rendering scope owns one attachment and staging allocation
   until its recording command buffer is legally reset/freed. Unknown and UI
   passes are never marked. No automatic inference or protected game activation. */
#ifndef DD_PICO_VRS_MULTI_H
#define DD_PICO_VRS_MULTI_H
#include "pico_vrs_trial.h"
#define DD_VRS_MULTI_APP "DroidDeck VRS multi-target test"
#define DD_VRS_MULTI_CBS 16
#define DD_VRS_MULTI_SLOTS 12
#define DD_VRS_MULTI_PIPES 16
struct dd_vrs_cb {
    VkCommandBuffer cb;
    VkCommandPool pool;
};
struct dd_vrs_slot {
    struct dd_vrs_trial t;
    VkPipeline expected_pipeline;
    int recorded;
};
struct dd_vrs_multi {
    VkDevice device;
    PFN_vkGetDeviceProcAddr get;
    VkPhysicalDeviceMemoryProperties mem;
    struct dd_vrs_cb cbs[DD_VRS_MULTI_CBS];
    struct dd_vrs_slot slots[DD_VRS_MULTI_SLOTS];
    VkPipeline pipes[DD_VRS_MULTI_PIPES];
    VkPipeline bound[DD_VRS_MULTI_CBS];
    unsigned marked,attached,skipped,invalid,peak_slots,active_slots;
};
static struct dd_vrs_multi *dd_multi_init(const struct dd_vrs_trial *root) {
    if(!root)return NULL;
    struct dd_vrs_multi *m=calloc(1,sizeof(*m));
    if(m){m->device=root->device;m->get=root->get;m->mem=root->mem;}
    return m;
}
static int dd_multi_cb_index(const struct dd_vrs_multi *m,VkCommandBuffer cb) {
    if(!m||!cb)return -1;
    for(int i=0;i<DD_VRS_MULTI_CBS;i++)if(m->cbs[i].cb==cb)return i;
    return -1;
}
static int dd_multi_pipe(const struct dd_vrs_multi *m,VkPipeline p) {
    if(!m||!p)return 0;
    for(int i=0;i<DD_VRS_MULTI_PIPES;i++)if(m->pipes[i]==p)return 1;
    return 0;
}
static int dd_multi_register_pipe(struct dd_vrs_multi *m,VkPipeline p){
    if(!m||!p)return 0;
    if(dd_multi_pipe(m,p))return 1;
    for(int i=0;i<DD_VRS_MULTI_PIPES;i++)if(!m->pipes[i]){m->pipes[i]=p;return 1;}
    return 0;
}
static void dd_multi_destroy_pipe(struct dd_vrs_multi *m,VkPipeline p){
    if(!m)return;
    for(int i=0;i<DD_VRS_MULTI_PIPES;i++)if(m->pipes[i]==p)m->pipes[i]=VK_NULL_HANDLE;
}
static void dd_multi_allocate(struct dd_vrs_multi *m,const VkCommandBufferAllocateInfo *a,const VkCommandBuffer *cb){
    if(!m||a->level!=VK_COMMAND_BUFFER_LEVEL_PRIMARY)return;
    for(uint32_t j=0;j<a->commandBufferCount;j++){
        if(dd_multi_cb_index(m,cb[j])>=0)continue;
        for(int i=0;i<DD_VRS_MULTI_CBS;i++)if(!m->cbs[i].cb){m->cbs[i]=(struct dd_vrs_cb){cb[j],a->commandPool};break;}
    }
}
static void dd_multi_bind(struct dd_vrs_multi *m,VkCommandBuffer cb,VkPipelineBindPoint point,VkPipeline p){
    int i=dd_multi_cb_index(m,cb);
    if(i>=0&&point==VK_PIPELINE_BIND_POINT_GRAPHICS)m->bound[i]=p;
}
static void dd_multi_clear_slot(struct dd_vrs_multi *m,struct dd_vrs_slot *s,int release) {
    if(s->t.used&&m->active_slots)m->active_slots--;
    s->t.used=0;s->t.mask_ready=0;s->t.expected_color=VK_NULL_HANDLE;s->t.expected_depth=VK_NULL_HANDLE;
    s->expected_pipeline=VK_NULL_HANDLE;s->recorded=0;
    if(release){dd_vrs_free_gpu(&s->t);free(s->t.mask);memset(s,0,sizeof(*s));}
}
static void dd_multi_reset_cb(struct dd_vrs_multi *m,VkCommandBuffer cb,int release) {
    int i=dd_multi_cb_index(m,cb);if(i<0)return;
    for(int j=0;j<DD_VRS_MULTI_SLOTS;j++)if(m->slots[j].t.cb==cb)dd_multi_clear_slot(m,&m->slots[j],release);
    m->bound[i]=VK_NULL_HANDLE;
    if(release)memset(&m->cbs[i],0,sizeof(m->cbs[i]));
}
static void dd_multi_reset_pool(struct dd_vrs_multi *m,VkCommandPool pool,int release){
    if(!m||!pool)return;
    for(int i=0;i<DD_VRS_MULTI_CBS;i++)if(m->cbs[i].pool==pool)dd_multi_reset_cb(m,m->cbs[i].cb,release);
}
static void dd_multi_submitted(struct dd_vrs_multi *m,VkCommandBuffer cb){
    if(!m)return;
    for(int j=0;j<DD_VRS_MULTI_SLOTS;j++){
        struct dd_vrs_slot *s=&m->slots[j];
        if(s->t.cb==cb&&s->recorded)s->t.initialized=1;
    }
}
static int dd_multi_prepare(struct dd_vrs_multi *m,VkCommandBuffer cb,VkPipeline pipeline,VkImageView color,VkImageView depth,
    uint32_t width,uint32_t height,const uint8_t *mask,size_t len){
    int i=dd_multi_cb_index(m,cb);
    if(i>=0)for(int j=0;j<DD_VRS_MULTI_SLOTS;j++){
        struct dd_vrs_slot *s=&m->slots[j];
        if(s->t.cb==cb&&s->t.mask_ready){s->t.mask_ready=0;m->invalid++;return 0;}
    }
    if(i<0||!dd_multi_pipe(m,pipeline)||m->bound[i]!=pipeline||!color||!mask||
       width<8||height<8||width%8||height%8||(uint64_t)width*height>8388608ull||len!=(size_t)(width/8)*(height/8)){
        if(m)m->invalid++;return 0;
    }
    struct dd_vrs_slot *same=NULL,*empty=NULL;int pending=0;
    for(int j=0;j<DD_VRS_MULTI_SLOTS;j++){
        struct dd_vrs_slot *s=&m->slots[j];
        if(s->t.cb==cb){
            if(s->t.mask_ready){s->t.mask_ready=0;pending=1;}
            if(!s->t.used&&!s->t.disabled&&!same)same=s;
        } else if(!s->t.cb&&!empty)empty=s;
    }
    if(pending){m->invalid++;return 0;} // don't silently substitute a pending scope
    struct dd_vrs_slot *s=same?same:empty;
    if(!s){m->invalid++;return 0;}
    if(!s->t.cb){
        s->t.device=m->device;s->t.get=m->get;s->t.mem=m->mem;s->t.cb=cb;s->t.pool=m->cbs[i].pool;
    }
    if(!dd_vrs_configure(&s->t,width,height)||!dd_vrs_set_mask(&s->t,mask,len)){m->invalid++;return 0;}
    s->t.expected_color=color;s->t.expected_depth=depth;s->expected_pipeline=pipeline;m->marked++;return 1;
}
static int dd_multi_render(struct dd_vrs_multi *m,VkCommandBuffer cb,const VkRenderingInfo *info,PFN_vkCmdBeginRendering next){
    int i=dd_multi_cb_index(m,cb);
    if(i<0){if(m)m->skipped++;return 0;}
    for(int j=0;j<DD_VRS_MULTI_SLOTS;j++){
        struct dd_vrs_slot *s=&m->slots[j];
        if(s->t.cb!=cb||!s->t.mask_ready)continue;
        if(m->bound[i]!=s->expected_pipeline||!dd_multi_pipe(m,s->expected_pipeline)){
            s->t.mask_ready=0;m->invalid++;return 0;
        }
        const unsigned prev=s->t.initialized;
        const int attached=dd_vrs_render(&s->t,cb,info,next);
        // Recording isn't execution. Only a successful queue submission advances
        // the known image layout. Reset of an unsubmitted command buffer won't.
        s->t.initialized=prev;s->t.mask_ready=0;
        if(attached){
            s->recorded=1;m->attached++;m->active_slots++;
            if(m->active_slots>m->peak_slots)m->peak_slots=m->active_slots;
            return 1;
        }
        m->invalid++;return 0;
    }
    m->skipped++;return 0;
}
static void dd_multi_shutdown(struct dd_vrs_multi *m){
    if(!m)return;
    fprintf(stderr,"[droiddeck-vrs-multi] marked=%u attached=%u unmarked_full_quality=%u rejected=%u peak_leases=%u\n",m->marked,m->attached,m->skipped,m->invalid,m->peak_slots);
    for(int i=0;i<DD_VRS_MULTI_SLOTS;i++)if(m->slots[i].t.cb)dd_multi_clear_slot(m,&m->slots[i],1);
    free(m);
}
#endif
