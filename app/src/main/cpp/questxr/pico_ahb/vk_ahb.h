#pragma once

#define VK_USE_PLATFORM_ANDROID_KHR 1
#include <android/hardware_buffer.h>
#include <android/log.h>
#include <vulkan/vulkan.h>
#include <array>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <vector>
#include "pattern.h"
#include "dma_check.h"

namespace ddp::bridge {

inline thread_local bool cleanupOk = true;
inline bool report(const char *stage, int line, long result = -1) {
    __android_log_print(ANDROID_LOG_WARN,"DroidDeckXR","AHB stage=%s line=%d code=%ld",stage,line,result);
    return false;
}
inline void closed(bool ok, const char *part) {
    if (!ok) { report(part, __LINE__); cleanupOk = false; }
}
#define REQUIRE(expr, name) do { if (!(expr)) return report(name, __LINE__); } while (0)
#define VK_CHECK(call) do { const VkResult result_ = (call); \
    if (result_ != VK_SUCCESS) return report(#call, __LINE__, result_); } while(0)

constexpr auto ahbType = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID;
constexpr VkFormat format = VK_FORMAT_R8G8B8A8_UNORM;
constexpr VkImageUsageFlags imageUsage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
constexpr uint64_t blobUsage = AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN | AHARDWAREBUFFER_USAGE_CPU_READ_RARELY |
                               AHARDWAREBUFFER_USAGE_GPU_DATA_BUFFER;
constexpr uint64_t imageAhbUsage = AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT;

class Device {
    VkInstance instance_{};
    VkPhysicalDevice physical_{};
    PFN_vkGetAndroidHardwareBufferPropertiesANDROID getAhb_{};
    VkPhysicalDeviceMemoryProperties memory_{};
public:
    VkDevice handle{};
    VkQueue queue{};
    uint32_t family = UINT32_MAX;
    VkCommandPool pool{};
    VkExtent3D maximum{};
    Device() = default;
    Device(const Device &) = delete;
    Device &operator=(const Device &) = delete;

    bool start(uint32_t width, uint32_t height) {
        auto version = reinterpret_cast<PFN_vkEnumerateInstanceVersion>(
            vkGetInstanceProcAddr(VK_NULL_HANDLE, "vkEnumerateInstanceVersion"));
        uint32_t api{};
        REQUIRE(version && version(&api) == VK_SUCCESS && api >= VK_API_VERSION_1_1, "vulkan11");
        VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
        app.pApplicationName = "PICO AHB transfer test";
        app.apiVersion = VK_API_VERSION_1_1;
        VkInstanceCreateInfo info{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
        info.pApplicationInfo = &app;
        VK_CHECK(vkCreateInstance(&info, nullptr, &instance_));
        uint32_t count{};
        VK_CHECK(vkEnumeratePhysicalDevices(instance_, &count, nullptr));
        REQUIRE(count > 0 && count < 32, "physical-device");
        std::vector<VkPhysicalDevice> devices(count);
        VK_CHECK(vkEnumeratePhysicalDevices(instance_, &count, devices.data()));
        constexpr const char *extensions[] = {VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME,
                                              VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME};
        for (auto pd : devices) {
            VkPhysicalDeviceProperties prop{};
            vkGetPhysicalDeviceProperties(pd, &prop);
            if (prop.apiVersion < VK_API_VERSION_1_1 || prop.deviceType == VK_PHYSICAL_DEVICE_TYPE_CPU) continue;
            uint32_t n{};
            if (vkEnumerateDeviceExtensionProperties(pd, nullptr, &n, nullptr) || !n) continue;
            std::vector<VkExtensionProperties> available(n);
            if (vkEnumerateDeviceExtensionProperties(pd, nullptr, &n, available.data())) continue;
            bool supported = true;
            for (auto name : extensions)
                if (std::none_of(available.begin(), available.end(), [name](const auto &ext) {
                    return std::strcmp(name, ext.extensionName) == 0;
                })) supported = false;
            if (!supported) continue;
            vkGetPhysicalDeviceQueueFamilyProperties(pd, &n, nullptr);
            std::vector<VkQueueFamilyProperties> queueProps(n);
            vkGetPhysicalDeviceQueueFamilyProperties(pd, &n, queueProps.data());
            for (uint32_t i = 0; i < n; ++i) {
                if (queueProps[i].queueCount && (queueProps[i].queueFlags & VK_QUEUE_GRAPHICS_BIT)) {
                    physical_ = pd;
                    family = i;
                    break;
                }
            }
            if (physical_) break;
        }
        REQUIRE(physical_ && family != UINT32_MAX, "AHB-foreign-queue");
        auto queryImage = reinterpret_cast<PFN_vkGetPhysicalDeviceImageFormatProperties2>(
            vkGetInstanceProcAddr(instance_, "vkGetPhysicalDeviceImageFormatProperties2"));
        auto queryBuffer = reinterpret_cast<PFN_vkGetPhysicalDeviceExternalBufferProperties>(
            vkGetInstanceProcAddr(instance_, "vkGetPhysicalDeviceExternalBufferProperties"));
        REQUIRE(queryImage && queryBuffer, "external-capabilities");
        VkPhysicalDeviceExternalImageFormatInfo ext{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTERNAL_IMAGE_FORMAT_INFO};
        ext.handleType = ahbType;
        VkPhysicalDeviceImageFormatInfo2 ask{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_IMAGE_FORMAT_INFO_2};
        ask.pNext = &ext;
        ask.format = format;
        ask.type = VK_IMAGE_TYPE_2D;
        ask.tiling = VK_IMAGE_TILING_OPTIMAL;
        ask.usage = imageUsage;
        VkExternalImageFormatProperties imported{VK_STRUCTURE_TYPE_EXTERNAL_IMAGE_FORMAT_PROPERTIES};
        VkImageFormatProperties2 answer{VK_STRUCTURE_TYPE_IMAGE_FORMAT_PROPERTIES_2};
        answer.pNext = &imported;
        VK_CHECK(queryImage(physical_, &ask, &answer));
        const auto &limit = answer.imageFormatProperties;
        maximum = limit.maxExtent;
        REQUIRE(limit.maxExtent.width >= width && limit.maxExtent.height >= height &&
                (limit.sampleCounts & VK_SAMPLE_COUNT_1_BIT) &&
                (imported.externalMemoryProperties.externalMemoryFeatures & VK_EXTERNAL_MEMORY_FEATURE_IMPORTABLE_BIT),
                "rgba-import");
        VkPhysicalDeviceExternalBufferInfo buf{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTERNAL_BUFFER_INFO};
        buf.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
        buf.handleType = ahbType;
        VkExternalBufferProperties props{VK_STRUCTURE_TYPE_EXTERNAL_BUFFER_PROPERTIES};
        queryBuffer(physical_, &buf, &props);
        const auto features = props.externalMemoryProperties.externalMemoryFeatures;
        REQUIRE((features & VK_EXTERNAL_MEMORY_FEATURE_IMPORTABLE_BIT) &&
                !(features & VK_EXTERNAL_MEMORY_FEATURE_DEDICATED_ONLY_BIT), "blob-import");
        vkGetPhysicalDeviceMemoryProperties(physical_, &memory_);
        constexpr float priority = 0.5f;
        VkDeviceQueueCreateInfo q{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
        q.queueFamilyIndex = family;
        q.queueCount = 1;
        q.pQueuePriorities = &priority;
        VkDeviceCreateInfo create{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
        create.queueCreateInfoCount = 1;
        create.pQueueCreateInfos = &q;
        create.enabledExtensionCount = sizeof(extensions) / sizeof(extensions[0]);
        create.ppEnabledExtensionNames = extensions;
        VK_CHECK(vkCreateDevice(physical_, &create, nullptr, &handle));
        getAhb_ = reinterpret_cast<PFN_vkGetAndroidHardwareBufferPropertiesANDROID>(
            vkGetDeviceProcAddr(handle, "vkGetAndroidHardwareBufferPropertiesANDROID"));
        REQUIRE(getAhb_, "AHB-properties");
        vkGetDeviceQueue(handle, family, 0, &queue);
        REQUIRE(queue, "queue");
        VkCommandPoolCreateInfo poolInfo{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
        poolInfo.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
        poolInfo.queueFamilyIndex = family;
        VK_CHECK(vkCreateCommandPool(handle, &poolInfo, nullptr, &pool));
        return true;
    }

    bool bind(AHardwareBuffer *ahb, VkBuffer buffer, VkImage image, VkDeviceMemory &memory) {
        REQUIRE(ahb && (bool(buffer) != bool(image)), "import-arguments");
        VkAndroidHardwareBufferPropertiesANDROID properties{VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID};
        VkAndroidHardwareBufferFormatPropertiesANDROID fmt{VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_FORMAT_PROPERTIES_ANDROID};
        if (image) properties.pNext = &fmt;
        VK_CHECK(getAhb_(handle, ahb, &properties));
        REQUIRE(properties.allocationSize && properties.memoryTypeBits, "allocation-size");
        uint32_t mask = properties.memoryTypeBits;
        if (buffer) {
            VkMemoryRequirements requirements{};
            vkGetBufferMemoryRequirements(handle, buffer, &requirements);
            REQUIRE(properties.allocationSize >= requirements.size, "buffer-capacity");
            mask &= requirements.memoryTypeBits;
        } else {
            REQUIRE(fmt.format == format, "rgba-format");
        }
        uint32_t type = UINT32_MAX;
        for (uint32_t i = 0; i < memory_.memoryTypeCount; ++i) {
            if (!(mask & (1u << i))) continue;
            const auto flags = memory_.memoryTypes[i].propertyFlags;
            if (flags & (VK_MEMORY_PROPERTY_PROTECTED_BIT | VK_MEMORY_PROPERTY_LAZILY_ALLOCATED_BIT)) continue;
            type = i;
            if (flags & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT) break;
        }
        REQUIRE(type != UINT32_MAX, "memory-type");
        VkImportAndroidHardwareBufferInfoANDROID import{VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID};
        import.buffer = ahb;
        VkMemoryDedicatedAllocateInfo dedicated{VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO};
        if (image) {
            dedicated.image = image;
            import.pNext = &dedicated;
        }
        VkMemoryAllocateInfo alloc{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
        alloc.pNext = &import;
        alloc.allocationSize = properties.allocationSize;
        alloc.memoryTypeIndex = type;
        VK_CHECK(vkAllocateMemory(handle, &alloc, nullptr, &memory));
        if (buffer) VK_CHECK(vkBindBufferMemory(handle, buffer, memory, 0));
        else VK_CHECK(vkBindImageMemory(handle, image, memory, 0));
        return true;
    }

    ~Device() {
        if (handle) {
            closed(vkDeviceWaitIdle(handle) == VK_SUCCESS, "device-idle");
            if (pool) vkDestroyCommandPool(handle, pool, nullptr);
            vkDestroyDevice(handle, nullptr);
        }
        if (instance_) vkDestroyInstance(instance_, nullptr);
    }
};

class Slot {
    DmaCheck dma_;
    Device *dev_{};
    AHardwareBuffer *blob_{}, *pixels_{};
    VkBuffer buffer_{};
    VkImage image_{};
    VkDeviceMemory bufferMemory_{}, imageMemory_{};
    VkCommandBuffer commands_{};
    VkFence fence_{};
    uint32_t width_{}, height_{}, bytes_{};
    bool first_ = true;
public:
    Slot() = default;
    Slot(const Slot &) = delete;
    Slot &operator=(const Slot &) = delete;
    AHardwareBuffer *pixels() const { return pixels_; }
    int exportFd(uint64_t &allocation) { return dma_.take(uint64_t(width_)*height_*4,allocation); }

    bool start(Device &dev, Layout maximum) {
        REQUIRE(!dev_ && maximum.valid(UINT64_MAX), "size");
        REQUIRE(maximum.width <= dev.maximum.width && maximum.height <= dev.maximum.height, "size-limit");
        dev_ = &dev;
        width_ = maximum.width;
        height_ = maximum.height;
        bytes_ = uint32_t((maximum.size() + 16383u) & ~uint64_t(16383u));
        AHardwareBuffer_Desc blob{};
        blob.width = bytes_;
        blob.height = blob.layers = 1;
        blob.format = AHARDWAREBUFFER_FORMAT_BLOB;
        blob.usage = blobUsage;
        REQUIRE(AHardwareBuffer_allocate(&blob, &blob_) == 0 && blob_, "allocate-blob");
        AHardwareBuffer_describe(blob_, &blob);
        REQUIRE(blob.width == bytes_ && blob.height == 1 && blob.layers == 1 &&
                blob.format == AHARDWAREBUFFER_FORMAT_BLOB && (blob.usage & blobUsage) == blobUsage, "blob-shape");
        REQUIRE(dma_.capture(blob_,bytes_), "dma-unique");
        AHardwareBuffer_Desc texture{};
        texture.width = width_;
        texture.height = height_;
        texture.layers = 1;
        texture.format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
        texture.usage = imageAhbUsage;
        REQUIRE(AHardwareBuffer_allocate(&texture, &pixels_) == 0 && pixels_, "allocate-rgba");
        AHardwareBuffer_describe(pixels_, &texture);
        REQUIRE(texture.width == width_ && texture.height == height_ && texture.layers == 1 &&
                texture.format == AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM &&
                (texture.usage & imageAhbUsage) == imageAhbUsage, "rgba-shape");
        VkExternalMemoryBufferCreateInfo external{VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_BUFFER_CREATE_INFO};
        external.handleTypes = ahbType;
        VkBufferCreateInfo bc{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
        bc.pNext = &external;
        bc.size = maximum.size();
        bc.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
        VK_CHECK(vkCreateBuffer(dev.handle, &bc, nullptr, &buffer_));
        REQUIRE(dev.bind(blob_, buffer_, VK_NULL_HANDLE, bufferMemory_), "bind-blob");
        VkExternalMemoryImageCreateInfo imageExt{VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO};
        imageExt.handleTypes = ahbType;
        VkImageCreateInfo ic{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
        ic.pNext = &imageExt;
        ic.imageType = VK_IMAGE_TYPE_2D;
        ic.format = format;
        ic.extent = {width_, height_, 1};
        ic.mipLevels = ic.arrayLayers = 1;
        ic.samples = VK_SAMPLE_COUNT_1_BIT;
        ic.tiling = VK_IMAGE_TILING_OPTIMAL;
        ic.usage = imageUsage;
        ic.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
        VK_CHECK(vkCreateImage(dev.handle, &ic, nullptr, &image_));
        REQUIRE(dev.bind(pixels_, VK_NULL_HANDLE, image_, imageMemory_), "bind-rgba");
        VkCommandBufferAllocateInfo ca{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
        ca.commandPool = dev.pool;
        ca.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
        ca.commandBufferCount = 1;
        VK_CHECK(vkAllocateCommandBuffers(dev.handle, &ca, &commands_));
        VkFenceCreateInfo fc{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
        VK_CHECK(vkCreateFence(dev.handle, &fc, nullptr, &fence_));
        return true;
    }

    bool writeCpu(Layout source, uint32_t phase, bool bgra, bool sparse = false) {
        REQUIRE(source.width == width_ && source.height == height_ && source.valid(bytes_), "source-shape");
        void *memory = nullptr;
        REQUIRE(AHardwareBuffer_lock(blob_, AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, nullptr, &memory) == 0,
                "lock-source");
        const bool ok = write(static_cast<uint8_t *>(memory), bytes_, source, phase, bgra,sparse);
        const int unlock = AHardwareBuffer_unlock(blob_, nullptr);
        REQUIRE(ok && !unlock, "unlock-source");
        REQUIRE(dma_.verify(source,phase,bgra,sparse), "dma-alias");
        return true;
    }

    bool copy(Layout source) {
        REQUIRE(source.width == width_ && source.height == height_ && source.valid(bytes_), "copy-shape");
        Device &dev = *dev_;
        VK_CHECK(vkResetCommandBuffer(commands_, 0));
        VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        VK_CHECK(vkBeginCommandBuffer(commands_, &begin));
        VkBufferMemoryBarrier src{VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER};
        src.srcQueueFamilyIndex = VK_QUEUE_FAMILY_FOREIGN_EXT;
        src.dstQueueFamilyIndex = dev.family;
        src.dstAccessMask = VK_ACCESS_TRANSFER_READ_BIT;
        src.buffer = buffer_;
        src.size = VK_WHOLE_SIZE;
        VkImageMemoryBarrier dst{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
        dst.srcQueueFamilyIndex = first_ ? VK_QUEUE_FAMILY_IGNORED : VK_QUEUE_FAMILY_FOREIGN_EXT;
        dst.dstQueueFamilyIndex = first_ ? VK_QUEUE_FAMILY_IGNORED : dev.family;
        dst.dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
        dst.oldLayout = first_ ? VK_IMAGE_LAYOUT_UNDEFINED : VK_IMAGE_LAYOUT_GENERAL;
        dst.newLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
        dst.image = image_;
        dst.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        vkCmdPipelineBarrier(commands_, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                             0, 0, nullptr, 1, &src, 1, &dst);
        VkBufferImageCopy region{};
        region.bufferOffset = source.start;
        region.bufferRowLength = source.pitch == width_ ? 0 : source.pitch;
        region.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        region.imageExtent = {width_, height_, 1};
        vkCmdCopyBufferToImage(commands_, buffer_, image_, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &region);
        src.srcQueueFamilyIndex = dev.family;
        src.dstQueueFamilyIndex = VK_QUEUE_FAMILY_FOREIGN_EXT;
        src.srcAccessMask = VK_ACCESS_TRANSFER_READ_BIT;
        src.dstAccessMask = 0;
        dst.srcQueueFamilyIndex = dev.family;
        dst.dstQueueFamilyIndex = VK_QUEUE_FAMILY_FOREIGN_EXT;
        dst.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
        dst.dstAccessMask = 0;
        dst.oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
        dst.newLayout = VK_IMAGE_LAYOUT_GENERAL;
        vkCmdPipelineBarrier(commands_, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                             0, 0, nullptr, 1, &src, 1, &dst);
        VK_CHECK(vkEndCommandBuffer(commands_));
        VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO};
        submit.commandBufferCount = 1;
        submit.pCommandBuffers = &commands_;
        VK_CHECK(vkResetFences(dev.handle, 1, &fence_));
        VK_CHECK(vkQueueSubmit(dev.queue, 1, &submit, fence_));
        VK_CHECK(vkWaitForFences(dev.handle, 1, &fence_, VK_TRUE, 1500000000ULL));
        first_ = false;
        return true;
    }

    ~Slot() {
        if (!dev_) return;
        auto d = dev_->handle;
        closed(vkDeviceWaitIdle(d) == VK_SUCCESS, "slot-idle");
        if (commands_) vkFreeCommandBuffers(d, dev_->pool, 1, &commands_);
        if (fence_) vkDestroyFence(d, fence_, nullptr);
        if (image_) vkDestroyImage(d, image_, nullptr);
        if (buffer_) vkDestroyBuffer(d, buffer_, nullptr);
        if (imageMemory_) vkFreeMemory(d, imageMemory_, nullptr);
        if (bufferMemory_) vkFreeMemory(d, bufferMemory_, nullptr);
        dma_.closeFd();
        if (pixels_) AHardwareBuffer_release(pixels_);
        if (blob_) AHardwareBuffer_release(blob_);
    }
};
}
