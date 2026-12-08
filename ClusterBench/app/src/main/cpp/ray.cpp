#include <jni.h>
#include <vulkan/vulkan.h>
#include <vector>
#include <array>
#include <atomic>
#include <chrono>
#include <cstring>
#include <stdexcept>
#include <string>
#include <cstdint>
#include <algorithm>
extern std::atomic<uint64_t> gpu_progress;
extern bool benchStopped();
extern void markStart();
extern void markEnd();
using Clock=std::chrono::steady_clock;
static void check(VkResult r){if(r!=VK_SUCCESS)throw std::runtime_error("Vulkan "+std::to_string(r));}
struct Buffer {VkBuffer handle=VK_NULL_HANDLE;VkDeviceMemory memory=VK_NULL_HANDLE;VkDeviceAddress addr=0;};
struct Context {
    VkInstance instance=VK_NULL_HANDLE;VkPhysicalDevice phys=VK_NULL_HANDLE;VkDevice device=VK_NULL_HANDLE;
    VkQueue queue=VK_NULL_HANDLE;uint32_t family=0;VkPhysicalDeviceMemoryProperties mem{};
    VkCommandPool pool=VK_NULL_HANDLE;VkCommandBuffer cmd=VK_NULL_HANDLE;VkFence fence=VK_NULL_HANDLE;
    VkDescriptorSetLayout layout=VK_NULL_HANDLE;VkDescriptorPool descriptors=VK_NULL_HANDLE;
    VkPipelineLayout pipelineLayout=VK_NULL_HANDLE;VkPipeline pipeline=VK_NULL_HANDLE;VkShaderModule shader=VK_NULL_HANDLE;
    std::vector<Buffer> buffers;std::vector<VkAccelerationStructureKHR> structures;
    PFN_vkCreateAccelerationStructureKHR createAS=nullptr;
    PFN_vkDestroyAccelerationStructureKHR destroyAS=nullptr;
    PFN_vkGetAccelerationStructureBuildSizesKHR getSizes=nullptr;
    PFN_vkCmdBuildAccelerationStructuresKHR buildAS=nullptr;
    PFN_vkGetAccelerationStructureDeviceAddressKHR asAddress=nullptr;
    PFN_vkGetBufferDeviceAddress getAddress=nullptr;
    uint32_t scratchAlign=256;std::string name;
    ~Context(){
        if(device){vkDeviceWaitIdle(device);
            if(pipeline)vkDestroyPipeline(device,pipeline,nullptr);
            if(shader)vkDestroyShaderModule(device,shader,nullptr);
            if(pipelineLayout)vkDestroyPipelineLayout(device,pipelineLayout,nullptr);
            if(descriptors)vkDestroyDescriptorPool(device,descriptors,nullptr);
            if(layout)vkDestroyDescriptorSetLayout(device,layout,nullptr);
            if(fence)vkDestroyFence(device,fence,nullptr);
            if(pool)vkDestroyCommandPool(device,pool,nullptr);
            if(destroyAS)for(auto a:structures)destroyAS(device,a,nullptr);
            for(auto b:buffers){if(b.handle)vkDestroyBuffer(device,b.handle,nullptr);if(b.memory)vkFreeMemory(device,b.memory,nullptr);}
            vkDestroyDevice(device,nullptr);
        }if(instance)vkDestroyInstance(instance,nullptr);
    }
    void select(bool ray=true){
        VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};app.pApplicationName="ClusterBench";app.apiVersion=VK_API_VERSION_1_2;
        VkInstanceCreateInfo ci{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};ci.pApplicationInfo=&app;check(vkCreateInstance(&ci,nullptr,&instance));
        uint32_t n=0;check(vkEnumeratePhysicalDevices(instance,&n,nullptr));std::vector<VkPhysicalDevice> devices(n);check(vkEnumeratePhysicalDevices(instance,&n,devices.data()));
        for(auto p:devices){
            VkPhysicalDeviceProperties props{};vkGetPhysicalDeviceProperties(p,&props);
            if(props.apiVersion<VK_API_VERSION_1_2||props.deviceType==VK_PHYSICAL_DEVICE_TYPE_CPU)continue;
            if(!ray){
                uint32_t qc=0;vkGetPhysicalDeviceQueueFamilyProperties(p,&qc,nullptr);std::vector<VkQueueFamilyProperties> qs(qc);vkGetPhysicalDeviceQueueFamilyProperties(p,&qc,qs.data());
                for(uint32_t q=0;q<qc;q++)if(qs[q].queueCount&&(qs[q].queueFlags&VK_QUEUE_COMPUTE_BIT)){phys=p;family=q;name=props.deviceName;vkGetPhysicalDeviceMemoryProperties(p,&mem);return;}
                continue;
            }
            uint32_t ec=0;check(vkEnumerateDeviceExtensionProperties(p,nullptr,&ec,nullptr));std::vector<VkExtensionProperties> ex(ec);check(vkEnumerateDeviceExtensionProperties(p,nullptr,&ec,ex.data()));
            auto has=[&](const char* s){return std::any_of(ex.begin(),ex.end(),[&](const auto& e){return std::strcmp(e.extensionName,s)==0;});};
            if(!has(VK_KHR_RAY_QUERY_EXTENSION_NAME)||!has(VK_KHR_ACCELERATION_STRUCTURE_EXTENSION_NAME)||!has(VK_KHR_DEFERRED_HOST_OPERATIONS_EXTENSION_NAME))continue;
            VkPhysicalDeviceRayQueryFeaturesKHR rq{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_RAY_QUERY_FEATURES_KHR};
            VkPhysicalDeviceAccelerationStructureFeaturesKHR af{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ACCELERATION_STRUCTURE_FEATURES_KHR};af.pNext=&rq;
            VkPhysicalDeviceBufferDeviceAddressFeatures bf{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_BUFFER_DEVICE_ADDRESS_FEATURES};bf.pNext=&af;
            VkPhysicalDeviceFeatures2 f{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2};f.pNext=&bf;vkGetPhysicalDeviceFeatures2(p,&f);
            if(!rq.rayQuery||!af.accelerationStructure||!bf.bufferDeviceAddress)continue;
            uint32_t qc=0;vkGetPhysicalDeviceQueueFamilyProperties(p,&qc,nullptr);std::vector<VkQueueFamilyProperties> qs(qc);vkGetPhysicalDeviceQueueFamilyProperties(p,&qc,qs.data());
            for(uint32_t q=0;q<qc;q++)if(qs[q].queueCount&&(qs[q].queueFlags&VK_QUEUE_COMPUTE_BIT)){
                phys=p;family=q;name=props.deviceName;vkGetPhysicalDeviceMemoryProperties(p,&mem);
                VkPhysicalDeviceAccelerationStructurePropertiesKHR ap{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ACCELERATION_STRUCTURE_PROPERTIES_KHR};
                VkPhysicalDeviceProperties2 pp{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2};pp.pNext=&ap;vkGetPhysicalDeviceProperties2(p,&pp);
                scratchAlign=std::max(1u,ap.minAccelerationStructureScratchOffsetAlignment);return;
            }
        }throw std::runtime_error("Ray Query features not exposed by GPU driver");
    }
    void init(bool ray=true){
        const char* ex[]={VK_KHR_RAY_QUERY_EXTENSION_NAME,VK_KHR_ACCELERATION_STRUCTURE_EXTENSION_NAME,VK_KHR_DEFERRED_HOST_OPERATIONS_EXTENSION_NAME};
        VkPhysicalDeviceRayQueryFeaturesKHR rq{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_RAY_QUERY_FEATURES_KHR};rq.rayQuery=VK_TRUE;
        VkPhysicalDeviceAccelerationStructureFeaturesKHR af{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ACCELERATION_STRUCTURE_FEATURES_KHR};af.accelerationStructure=VK_TRUE;af.pNext=&rq;
        VkPhysicalDeviceBufferDeviceAddressFeatures bf{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_BUFFER_DEVICE_ADDRESS_FEATURES};bf.bufferDeviceAddress=VK_TRUE;bf.pNext=&af;
        float priority=1;VkDeviceQueueCreateInfo q{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};q.queueFamilyIndex=family;q.queueCount=1;q.pQueuePriorities=&priority;
        VkDeviceCreateInfo d{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};d.pNext=ray?&bf:nullptr;d.queueCreateInfoCount=1;d.pQueueCreateInfos=&q;d.enabledExtensionCount=ray?3:0;d.ppEnabledExtensionNames=ray?ex:nullptr;
        check(vkCreateDevice(phys,&d,nullptr,&device));vkGetDeviceQueue(device,family,0,&queue);
#define LOAD(member,type,symbol) member=reinterpret_cast<type>(vkGetDeviceProcAddr(device,symbol));if(!member)throw std::runtime_error(symbol)
        if(ray){LOAD(createAS,PFN_vkCreateAccelerationStructureKHR,"vkCreateAccelerationStructureKHR");
        LOAD(destroyAS,PFN_vkDestroyAccelerationStructureKHR,"vkDestroyAccelerationStructureKHR");
        LOAD(getSizes,PFN_vkGetAccelerationStructureBuildSizesKHR,"vkGetAccelerationStructureBuildSizesKHR");
        LOAD(buildAS,PFN_vkCmdBuildAccelerationStructuresKHR,"vkCmdBuildAccelerationStructuresKHR");
        LOAD(asAddress,PFN_vkGetAccelerationStructureDeviceAddressKHR,"vkGetAccelerationStructureDeviceAddressKHR");
        LOAD(getAddress,PFN_vkGetBufferDeviceAddress,"vkGetBufferDeviceAddress");}
#undef LOAD
        VkCommandPoolCreateInfo pc{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};pc.queueFamilyIndex=family;pc.flags=VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;check(vkCreateCommandPool(device,&pc,nullptr,&pool));
        VkCommandBufferAllocateInfo ca{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};ca.commandPool=pool;ca.level=VK_COMMAND_BUFFER_LEVEL_PRIMARY;ca.commandBufferCount=1;check(vkAllocateCommandBuffers(device,&ca,&cmd));
        VkFenceCreateInfo fc{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};check(vkCreateFence(device,&fc,nullptr,&fence));
    }
    Buffer make(VkDeviceSize bytes,VkBufferUsageFlags usage,VkMemoryPropertyFlags flags,const void* initial=nullptr){
        buffers.emplace_back();auto& b=buffers.back();VkBufferCreateInfo bc{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};bc.size=bytes;bc.usage=usage;bc.sharingMode=VK_SHARING_MODE_EXCLUSIVE;check(vkCreateBuffer(device,&bc,nullptr,&b.handle));
        VkMemoryRequirements req{};vkGetBufferMemoryRequirements(device,b.handle,&req);uint32_t index=UINT32_MAX;
        for(uint32_t i=0;i<mem.memoryTypeCount;i++)if((req.memoryTypeBits&(1u<<i))&&(mem.memoryTypes[i].propertyFlags&flags)==flags){index=i;break;}
        if(index==UINT32_MAX)throw std::runtime_error("No compatible Vulkan memory");
        VkMemoryAllocateFlagsInfo fi{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_FLAGS_INFO};fi.flags=VK_MEMORY_ALLOCATE_DEVICE_ADDRESS_BIT;
        VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};ai.allocationSize=req.size;ai.memoryTypeIndex=index;if(usage&VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT)ai.pNext=&fi;
        check(vkAllocateMemory(device,&ai,nullptr,&b.memory));check(vkBindBufferMemory(device,b.handle,b.memory,0));
        if(initial){void* map=nullptr;check(vkMapMemory(device,b.memory,0,bytes,0,&map));std::memcpy(map,initial,bytes);vkUnmapMemory(device,b.memory);}
        if(usage&VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT){VkBufferDeviceAddressInfo info{VK_STRUCTURE_TYPE_BUFFER_DEVICE_ADDRESS_INFO};info.buffer=b.handle;b.addr=getAddress(device,&info);if(!b.addr)throw std::runtime_error("No device address");}
        return b;
    }
    void begin(){check(vkResetCommandBuffer(cmd,0));VkCommandBufferBeginInfo b{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};b.flags=VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;check(vkBeginCommandBuffer(cmd,&b));}
    void submit(){
        check(vkEndCommandBuffer(cmd));check(vkResetFences(device,1,&fence));VkSubmitInfo si{VK_STRUCTURE_TYPE_SUBMIT_INFO};si.commandBufferCount=1;si.pCommandBuffers=&cmd;check(vkQueueSubmit(queue,1,&si,fence));
        check(vkWaitForFences(device,1,&fence,VK_TRUE,UINT64_MAX));
    }
    VkAccelerationStructureKHR build(VkAccelerationStructureTypeKHR type,VkAccelerationStructureGeometryKHR geom,uint32_t count){
        VkAccelerationStructureBuildGeometryInfoKHR info{VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_BUILD_GEOMETRY_INFO_KHR};info.type=type;info.flags=VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_TRACE_BIT_KHR;info.mode=VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR;info.geometryCount=1;info.pGeometries=&geom;
        VkAccelerationStructureBuildSizesInfoKHR size{VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_BUILD_SIZES_INFO_KHR};getSizes(device,VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR,&info,&count,&size);
        Buffer storage=make(size.accelerationStructureSize,VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR|VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT,VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        VkAccelerationStructureCreateInfoKHR ci{VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_CREATE_INFO_KHR};ci.buffer=storage.handle;ci.size=size.accelerationStructureSize;ci.type=type;
        VkAccelerationStructureKHR as=VK_NULL_HANDLE;check(createAS(device,&ci,nullptr,&as));structures.push_back(as);
        Buffer scratch=make(std::max<VkDeviceSize>(1,size.buildScratchSize)+scratchAlign,VK_BUFFER_USAGE_STORAGE_BUFFER_BIT|VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT,VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        info.dstAccelerationStructure=as;info.scratchData.deviceAddress=((scratch.addr+scratchAlign-1)/scratchAlign)*scratchAlign;
        VkAccelerationStructureBuildRangeInfoKHR range{};range.primitiveCount=count;const VkAccelerationStructureBuildRangeInfoKHR* ptr=&range;
        begin();buildAS(cmd,1,&info,&ptr);
        VkMemoryBarrier barrier{VK_STRUCTURE_TYPE_MEMORY_BARRIER};barrier.srcAccessMask=VK_ACCESS_ACCELERATION_STRUCTURE_WRITE_BIT_KHR;barrier.dstAccessMask=VK_ACCESS_ACCELERATION_STRUCTURE_READ_BIT_KHR;
        vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,VK_PIPELINE_STAGE_ACCELERATION_STRUCTURE_BUILD_BIT_KHR|VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,0,1,&barrier,0,nullptr,0,nullptr);
        submit();return as;
    }
};
extern "C" JNIEXPORT jstring JNICALL Java_com_devine_clusterbench_MainActivity_rayCapability(JNIEnv* env,jclass){
    std::string s;try{Context c;c.select();s="Available: "+c.name+" (Vulkan Ray Query)";}catch(const std::exception& e){s="Unavailable: "+std::string(e.what());}return env->NewStringUTF(s.c_str());
}
extern "C" JNIEXPORT jlongArray JNICALL Java_com_devine_clusterbench_MainActivity_rayRun(JNIEnv* env,jclass,jint ms,jbyteArray spirv){
    jlong out[4]={0,0,0,0};gpu_progress.store(0);
    try{
        if(ms<1000||ms>60000||!spirv)throw std::runtime_error("Bad input");
        jsize size=env->GetArrayLength(spirv);if(size<20||size%4)throw std::runtime_error("Bad shader");
        std::vector<uint32_t> code(size/4);env->GetByteArrayRegion(spirv,0,size,reinterpret_cast<jbyte*>(code.data()));
        Context c;c.select();c.init();
        constexpr auto host=VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT|VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;
        constexpr auto input=VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR|VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT;
        std::vector<float> vertices;
        auto v=[&](float x,float y,float z){vertices.insert(vertices.end(),{x,y,z});};
        for(int z=0;z<=2;z+=2)for(int y=0;y<32;y++)for(int x=0;x<32;x++){v(x,y,z);v(x+1,y,z);v(x,y+1,z);v(x+1,y,z);v(x+1,y+1,z);v(x,y+1,z);}
        Buffer vb=c.make(vertices.size()*sizeof(float),input,host,vertices.data());
        VkAccelerationStructureGeometryKHR geometry{VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_KHR};geometry.geometryType=VK_GEOMETRY_TYPE_TRIANGLES_KHR;geometry.flags=VK_GEOMETRY_OPAQUE_BIT_KHR;
        auto& t=geometry.geometry.triangles;t.sType=VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_TRIANGLES_DATA_KHR;t.vertexFormat=VK_FORMAT_R32G32B32_SFLOAT;t.vertexData.deviceAddress=vb.addr;t.vertexStride=12;t.maxVertex=vertices.size()/3-1;t.indexType=VK_INDEX_TYPE_NONE_KHR;
        auto blas=c.build(VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR,geometry,vertices.size()/9);
        VkAccelerationStructureDeviceAddressInfoKHR address{VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_DEVICE_ADDRESS_INFO_KHR};address.accelerationStructure=blas;
        VkAccelerationStructureInstanceKHR inst{};inst.transform.matrix[0][0]=inst.transform.matrix[1][1]=inst.transform.matrix[2][2]=1;inst.mask=0xff;inst.flags=VK_GEOMETRY_INSTANCE_TRIANGLE_FACING_CULL_DISABLE_BIT_KHR;inst.accelerationStructureReference=c.asAddress(c.device,&address);
        Buffer ib=c.make(sizeof(inst),input,host,&inst);
        VkAccelerationStructureGeometryKHR top{VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_KHR};top.geometryType=VK_GEOMETRY_TYPE_INSTANCES_KHR;top.geometry.instances.sType=VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_INSTANCES_DATA_KHR;top.geometry.instances.data.deviceAddress=ib.addr;
        auto tlas=c.build(VK_ACCELERATION_STRUCTURE_TYPE_TOP_LEVEL_KHR,top,1);
        constexpr uint32_t paths=65536;
        Buffer output=c.make(paths*4,VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,host);
        VkDescriptorSetLayoutBinding bindings[2]={{0,VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR,1,VK_SHADER_STAGE_COMPUTE_BIT,nullptr},{1,VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,1,VK_SHADER_STAGE_COMPUTE_BIT,nullptr}};
        VkDescriptorSetLayoutCreateInfo dl{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};dl.bindingCount=2;dl.pBindings=bindings;check(vkCreateDescriptorSetLayout(c.device,&dl,nullptr,&c.layout));
        VkDescriptorPoolSize ps[2]={{VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR,1},{VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,1}};
        VkDescriptorPoolCreateInfo dp{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};dp.maxSets=1;dp.poolSizeCount=2;dp.pPoolSizes=ps;check(vkCreateDescriptorPool(c.device,&dp,nullptr,&c.descriptors));
        VkDescriptorSet set;VkDescriptorSetAllocateInfo da{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};da.descriptorPool=c.descriptors;da.descriptorSetCount=1;da.pSetLayouts=&c.layout;check(vkAllocateDescriptorSets(c.device,&da,&set));
        VkWriteDescriptorSetAccelerationStructureKHR wa{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET_ACCELERATION_STRUCTURE_KHR};wa.accelerationStructureCount=1;wa.pAccelerationStructures=&tlas;
        VkDescriptorBufferInfo bi{output.handle,0,VK_WHOLE_SIZE};
        VkWriteDescriptorSet writes[2]={{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET},{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET}};
        writes[0].pNext=&wa;writes[0].dstSet=set;writes[0].dstBinding=0;writes[0].descriptorCount=1;writes[0].descriptorType=VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR;
        writes[1].dstSet=set;writes[1].dstBinding=1;writes[1].descriptorCount=1;writes[1].descriptorType=VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;writes[1].pBufferInfo=&bi;vkUpdateDescriptorSets(c.device,2,writes,0,nullptr);
        VkPushConstantRange pc{VK_SHADER_STAGE_COMPUTE_BIT,0,4};VkPipelineLayoutCreateInfo pl{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};pl.setLayoutCount=1;pl.pSetLayouts=&c.layout;pl.pushConstantRangeCount=1;pl.pPushConstantRanges=&pc;check(vkCreatePipelineLayout(c.device,&pl,nullptr,&c.pipelineLayout));
        VkShaderModuleCreateInfo sm{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};sm.codeSize=size;sm.pCode=code.data();check(vkCreateShaderModule(c.device,&sm,nullptr,&c.shader));
        VkComputePipelineCreateInfo cp{VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO};cp.stage.sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;cp.stage.stage=VK_SHADER_STAGE_COMPUTE_BIT;cp.stage.module=c.shader;cp.stage.pName="main";cp.layout=c.pipelineLayout;check(vkCreateComputePipelines(c.device,VK_NULL_HANDLE,1,&cp,nullptr,&c.pipeline));
        uint32_t frame=0;auto dispatch=[&](){
            c.begin();vkCmdBindPipeline(c.cmd,VK_PIPELINE_BIND_POINT_COMPUTE,c.pipeline);vkCmdBindDescriptorSets(c.cmd,VK_PIPELINE_BIND_POINT_COMPUTE,c.pipelineLayout,0,1,&set,0,nullptr);
            vkCmdPushConstants(c.cmd,c.pipelineLayout,VK_SHADER_STAGE_COMPUTE_BIT,0,4,&frame);vkCmdDispatch(c.cmd,paths/64,1,1);
            VkMemoryBarrier mb{VK_STRUCTURE_TYPE_MEMORY_BARRIER};mb.srcAccessMask=VK_ACCESS_SHADER_WRITE_BIT;mb.dstAccessMask=VK_ACCESS_HOST_READ_BIT|VK_ACCESS_SHADER_WRITE_BIT;
            vkCmdPipelineBarrier(c.cmd,VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,VK_PIPELINE_STAGE_HOST_BIT|VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,0,1,&mb,0,nullptr,0,nullptr);c.submit();++frame;
        };
        if(!benchStopped()){dispatch();auto start=Clock::now(),end=start+std::chrono::milliseconds(ms);markStart();uint64_t total=0;
            while(!benchStopped()&&Clock::now()<end){dispatch();total+=paths;gpu_progress.store(total);}
            markEnd();out[0]=total;out[1]=std::chrono::duration_cast<std::chrono::nanoseconds>(Clock::now()-start).count();
        }
        out[3]=benchStopped()?1:0;
    }catch(...){out[2]=12;}
    auto arr=env->NewLongArray(4);if(arr)env->SetLongArrayRegion(arr,0,4,out);return arr;
}

extern "C" JNIEXPORT jlongArray JNICALL Java_com_devine_clusterbench_MainActivity_computeRun(JNIEnv* env,jclass,jint ms,jbyteArray spirv){
    jlong out[4]={0,0,0,0};gpu_progress.store(0);
    try{
        if(ms<1000||ms>60000||!spirv)throw std::runtime_error("Bad input");
        jsize size=env->GetArrayLength(spirv);if(size<20||size%4)throw std::runtime_error("Bad shader");
        std::vector<uint32_t> code(size/4);env->GetByteArrayRegion(spirv,0,size,reinterpret_cast<jbyte*>(code.data()));
        Context c;c.select(false);c.init(false);
        constexpr uint32_t threads=65536;
        Buffer output=c.make(threads*16,VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        VkDescriptorSetLayoutBinding binding{0,VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,1,VK_SHADER_STAGE_COMPUTE_BIT,nullptr};
        VkDescriptorSetLayoutCreateInfo dl{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};dl.bindingCount=1;dl.pBindings=&binding;check(vkCreateDescriptorSetLayout(c.device,&dl,nullptr,&c.layout));
        VkDescriptorPoolSize ps{VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,1};VkDescriptorPoolCreateInfo dp{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};dp.maxSets=1;dp.poolSizeCount=1;dp.pPoolSizes=&ps;check(vkCreateDescriptorPool(c.device,&dp,nullptr,&c.descriptors));
        VkDescriptorSet set;VkDescriptorSetAllocateInfo da{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};da.descriptorPool=c.descriptors;da.descriptorSetCount=1;da.pSetLayouts=&c.layout;check(vkAllocateDescriptorSets(c.device,&da,&set));
        VkDescriptorBufferInfo bi{output.handle,0,VK_WHOLE_SIZE};VkWriteDescriptorSet wr{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};wr.dstSet=set;wr.dstBinding=0;wr.descriptorCount=1;wr.descriptorType=VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;wr.pBufferInfo=&bi;vkUpdateDescriptorSets(c.device,1,&wr,0,nullptr);
        VkPushConstantRange pc{VK_SHADER_STAGE_COMPUTE_BIT,0,4};VkPipelineLayoutCreateInfo pl{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};pl.setLayoutCount=1;pl.pSetLayouts=&c.layout;pl.pushConstantRangeCount=1;pl.pPushConstantRanges=&pc;check(vkCreatePipelineLayout(c.device,&pl,nullptr,&c.pipelineLayout));
        VkShaderModuleCreateInfo sm{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};sm.codeSize=size;sm.pCode=code.data();check(vkCreateShaderModule(c.device,&sm,nullptr,&c.shader));
        VkComputePipelineCreateInfo cp{VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO};cp.stage.sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;cp.stage.stage=VK_SHADER_STAGE_COMPUTE_BIT;cp.stage.module=c.shader;cp.stage.pName="main";cp.layout=c.pipelineLayout;check(vkCreateComputePipelines(c.device,VK_NULL_HANDLE,1,&cp,nullptr,&c.pipeline));
        uint32_t frame=0;auto dispatch=[&](){c.begin();vkCmdBindPipeline(c.cmd,VK_PIPELINE_BIND_POINT_COMPUTE,c.pipeline);vkCmdBindDescriptorSets(c.cmd,VK_PIPELINE_BIND_POINT_COMPUTE,c.pipelineLayout,0,1,&set,0,nullptr);vkCmdPushConstants(c.cmd,c.pipelineLayout,VK_SHADER_STAGE_COMPUTE_BIT,0,4,&frame);vkCmdDispatch(c.cmd,threads/64,1,1);VkMemoryBarrier b{VK_STRUCTURE_TYPE_MEMORY_BARRIER};b.srcAccessMask=VK_ACCESS_SHADER_WRITE_BIT;b.dstAccessMask=VK_ACCESS_SHADER_WRITE_BIT;vkCmdPipelineBarrier(c.cmd,VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,0,1,&b,0,nullptr,0,nullptr);c.submit();++frame;};
        if(!benchStopped()){dispatch();auto start=Clock::now(),end=start+std::chrono::milliseconds(ms);markStart();uint64_t total=0;while(!benchStopped()&&Clock::now()<end){dispatch();total+=uint64_t(threads)*256*16;gpu_progress.store(total);}markEnd();out[0]=total;out[1]=std::chrono::duration_cast<std::chrono::nanoseconds>(Clock::now()-start).count();}
        out[3]=benchStopped()?1:0;
    }catch(...){out[2]=17;}
    auto arr=env->NewLongArray(4);if(arr)env->SetLongArrayRegion(arr,0,4,out);return arr;
}
