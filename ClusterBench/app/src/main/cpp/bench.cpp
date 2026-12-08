#include <jni.h>
#include <sched.h>
#include <arm_neon.h>
#include <atomic>
#include <chrono>
#include <thread>
#include <vector>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <condition_variable>
#include <algorithm>
#include <random>
#include <numeric>
#include <cmath>
#include <cerrno>
#include <sys/resource.h>
#include <unistd.h>
#include <string>
#include <time.h>
#include <sys/auxv.h>
#include <asm/hwcap.h>
using Clock = std::chrono::steady_clock;
static std::atomic<bool> stop_requested{false};
static std::atomic<uint64_t> sink{0};
static std::mutex run_mutex;
struct alignas(64) Counter { std::atomic<uint64_t> value{0}; };
static Counter live[CPU_SETSIZE];
static std::atomic<int64_t> workerCpuNanos{0};
static int64_t threadNanos(){timespec t{};clock_gettime(CLOCK_THREAD_CPUTIME_ID,&t);return int64_t(t.tv_sec)*1000000000+t.tv_nsec;}
extern "C" JNIEXPORT jlong JNICALL Java_com_devine_clusterbench_MainActivity_workerCpuTime(JNIEnv*,jclass){return workerCpuNanos.load();}
static std::mutex diagnosticMutex;
static std::string diagnostics;
static void diag(int cpu,const char* stage,int err){std::lock_guard<std::mutex> l(diagnosticMutex);diagnostics+="CPU "+std::to_string(cpu)+" "+stage+" errno="+std::to_string(err)+"; ";}
extern "C" JNIEXPORT jstring JNICALL Java_com_devine_clusterbench_MainActivity_affinityDetails(JNIEnv* e,jclass){std::lock_guard<std::mutex> l(diagnosticMutex);return e->NewStringUTF(diagnostics.c_str());}
std::atomic<uint64_t> gpu_progress{0};
static std::atomic<int64_t> measure_start{0},measure_end{0};
static int64_t bootNanos(){timespec t{};clock_gettime(CLOCK_BOOTTIME,&t);return int64_t(t.tv_sec)*1000000000+t.tv_nsec;}
void markStart(){measure_start.store(bootNanos(),std::memory_order_release);}
void markEnd(){measure_end.store(bootNanos(),std::memory_order_release);}
extern "C" JNIEXPORT jlong JNICALL Java_com_devine_clusterbench_MainActivity_measureStart(JNIEnv*,jclass){return measure_start.load(std::memory_order_acquire);}
extern "C" JNIEXPORT jlong JNICALL Java_com_devine_clusterbench_MainActivity_measureEnd(JNIEnv*,jclass){return measure_end.load(std::memory_order_acquire);}
extern "C" JNIEXPORT void JNICALL Java_com_devine_clusterbench_MainActivity_clearTiming(JNIEnv*,jclass){measure_start.store(0);measure_end.store(0);gpu_progress.store(0);}
bool benchStopped(){return stop_requested.load(std::memory_order_relaxed);}
extern "C" JNIEXPORT jlong JNICALL Java_com_devine_clusterbench_MainActivity_gpuProgress(JNIEnv*,jclass){return gpu_progress.load(std::memory_order_relaxed);}
extern "C" JNIEXPORT jboolean JNICALL Java_com_devine_clusterbench_MainActivity_dotSupported(JNIEnv*,jclass){return (getauxval(AT_HWCAP)&HWCAP_ASIMDDP)!=0;}
__attribute__((target("dotprod"))) static uint32_t dot8(const int8_t* a,const int8_t* b){int32x4_t v=vdupq_n_s32(0);for(int x=0;x<256;x+=16)v=vdotq_s32(v,vld1q_s8(a+x),vld1q_s8(b+x));return static_cast<uint32_t>(vaddvq_s32(v));}
__attribute__((target("fullfp16"))) static uint32_t halfBlock(uint32_t seed){
    float16x8_t a=vdupq_n_f16((float16_t)(.1f+(seed&255)*.0001f)),b=vdupq_n_f16(.2),c=vdupq_n_f16(.3),d=vdupq_n_f16(.4);
    auto m=vdupq_n_f16(.999),x=vdupq_n_f16(.0005);
    for(int t=0;t<4096;t++){a=vfmaq_f16(x,a,m);b=vfmaq_f16(x,b,m);c=vfmaq_f16(x,c,m);d=vfmaq_f16(x,d,m);}
    asm volatile("" : "+w"(a),"+w"(b),"+w"(c),"+w"(d));
    return vgetq_lane_u16(vreinterpretq_u16_f16(vaddq_f16(vaddq_f16(a,b),vaddq_f16(c,d))),0);
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_devine_clusterbench_MainActivity_halfSupported(JNIEnv*,jclass){return (getauxval(AT_HWCAP)&HWCAP_ASIMDHP)!=0;}
extern "C" JNIEXPORT jlong JNICALL Java_com_devine_clusterbench_MainActivity_progress(JNIEnv*,jclass) {uint64_t total=0; for(auto& c:live)total+=c.value.load(std::memory_order_relaxed);return static_cast<jlong>(total);}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_devine_clusterbench_MainActivity_allowedCpus(JNIEnv* env, jclass) {
    cpu_set_t set; CPU_ZERO(&set);
    std::vector<jint> ids;
    if (sched_getaffinity(0, sizeof(set), &set) == 0)
        for (int i=0;i<CPU_SETSIZE;i++) if (CPU_ISSET(i,&set)) ids.push_back(i);
    auto result=env->NewIntArray(ids.size());
    if(result && !ids.empty()) env->SetIntArrayRegion(result,0,ids.size(),ids.data());
    return result;
}
extern "C" JNIEXPORT void JNICALL
Java_com_devine_clusterbench_MainActivity_requestStop(JNIEnv*, jclass) {
    stop_requested.store(true,std::memory_order_relaxed);
}
extern "C" JNIEXPORT void JNICALL
Java_com_devine_clusterbench_MainActivity_resetStop(JNIEnv*, jclass) {
    stop_requested.store(false,std::memory_order_relaxed);
}
// result: [completed work units, elapsed ns, error count, cancelled]
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_devine_clusterbench_MainActivity_runNative(JNIEnv* env,jclass,jintArray mask,jint ms,jint mode) {
    std::lock_guard<std::mutex> serial(run_mutex);
    {std::lock_guard<std::mutex> l(diagnosticMutex);diagnostics.clear();}
    const int n=env->GetArrayLength(mask);
    jlong out[4]={0,0,0,0};
    if((mode==15 && !(getauxval(AT_HWCAP)&HWCAP_ASIMDHP)) || n<1 || n>CPU_SETSIZE || ms<1000 || ms>60000 || mode<0 || (mode>16||mode==12)) {out[2]=1;}
    else {
        workerCpuNanos.store(0);for(auto& c:live)c.value.store(0,std::memory_order_relaxed);
        std::vector<jint> cpus(n);
        env->GetIntArrayRegion(mask,0,n,cpus.data());
        std::vector<uint64_t> counts(n,0);
        std::vector<std::thread> threads;
        std::atomic<int> errors{0};
        std::mutex gate; std::condition_variable cv;
        int ready=0; bool go=false;
        Clock::time_point start,deadline;
        for(int i=0;i<n;i++) {
            try { threads.emplace_back([&,i]{
                setpriority(PRIO_PROCESS,0,-2); // best effort foreground worker priority, no privilege escalation
                cpu_set_t one; CPU_ZERO(&one);
                bool ok=cpus[i]>=0 && cpus[i]<CPU_SETSIZE;
                if(ok) {
                    CPU_SET(cpus[i],&one);
                    ok=sched_setaffinity(0,sizeof(one),&one)==0;if(!ok)diag(cpus[i],"setaffinity",errno);
                    cpu_set_t actual; CPU_ZERO(&actual);
                    ok=ok && sched_getaffinity(0,sizeof(actual),&actual)==0 &&
                       CPU_COUNT(&actual)==1 && CPU_ISSET(cpus[i],&actual);
                }
                std::vector<uint64_t> mem;
                if(ok && mode>=2 && mode<=5) {try { const size_t bytes[]={32768,524288,8388608,33554432}; mem.resize(bytes[mode-2]/8);for(size_t k=0;k<mem.size();++k)mem[k]=(k+1)*0x9e3779b97f4a7c15ULL; } catch(...) {ok=false;}}
                std::vector<uint32_t> chain;
                if(ok && mode>=6 && mode<=9) {try{
                    const size_t bytes[]={32768,524288,8388608,33554432};
                    size_t n=bytes[mode-6]/64;
                    chain.resize(n*16);std::vector<uint32_t> order(n);std::iota(order.begin(),order.end(),0);
                    std::mt19937 rng(12345);std::shuffle(order.begin(),order.end(),rng);
                    for(size_t x=0;x<n;x++)chain[order[x]*16]=order[(x+1)%n]*16;
                }catch(...){ok=false;}}
                alignas(64) float matA[32*32],matB[32*32],matC[32*32];
                if(mode==16){for(int x=0;x<1024;x++){matA[x]=(x%23-11)*.03125f;matB[x]=(x%17-8)*.0625f;matC[x]=0;}}
                uint32_t latencyStart=0;
                if(ok && mode>=6 && mode<=9){const volatile uint32_t* links=chain.data();for(size_t x=0;x<chain.size()/16;x++)latencyStart=links[latencyStart];}
                if(!ok){diag(cpus[i],"setup/affinity validation",0);errors.fetch_add(1);}
                {std::unique_lock<std::mutex> lock(gate); ++ready; cv.notify_all(); cv.wait(lock,[&]{return go;});}
                if(errors.load()!=0 || stop_requested.load()) return;
                const int64_t cpuStart=threadNanos();
                uint64_t count=0;
                if(mode==0) {
                    uint64_t a=17+i,b=23+i,c=31+i,d=47+i;
                    while(!stop_requested.load(std::memory_order_relaxed) && Clock::now()<deadline) {
                        for(int k=0;k<4096;k++) {
                            a=(a^(a>>13))*0x9e3779b97f4a7c15ULL;
                            b=(b^(b>>17))*0xbf58476d1ce4e5b9ULL;
                            c=(c^(c>>19))*0x94d049bb133111ebULL;
                            d=(d^(d>>11))*0xd6e8feb86659fd93ULL;
                        }
                        count+=4096; live[i].value.store(count,std::memory_order_relaxed);
                    }
                    sink.fetch_xor(a^b^c^d,std::memory_order_relaxed);
                } else if(mode==1) {
                    float32x4_t a=vdupq_n_f32(0.1f+i*0.001f), b=vdupq_n_f32(0.2f),
                        c=vdupq_n_f32(0.3f),d=vdupq_n_f32(0.4f);
                    auto m=vdupq_n_f32(0.99997f), x=vdupq_n_f32(0.000017f);
                    while(!stop_requested.load(std::memory_order_relaxed) && Clock::now()<deadline) {
                        for(int k=0;k<4096;k++) {
                            a=vfmaq_f32(x,a,m); b=vfmaq_f32(x,b,m);
                            c=vfmaq_f32(x,c,m); d=vfmaq_f32(x,d,m);
                        }
                        // Compiler barrier keeps all four independent SIMD chains live.
                        asm volatile("" : "+w"(a),"+w"(b),"+w"(c),"+w"(d));
                        count+=4096; live[i].value.store(count,std::memory_order_relaxed);
                    }
                    float value=vaddvq_f32(vaddq_f32(vaddq_f32(a,b),vaddq_f32(c,d)));
                    uint32_t bits; std::memcpy(&bits,&value,sizeof(bits)); sink.fetch_xor(bits);
                }
                else if(mode<=5) {
                    size_t pos=0; uint64x2_t a=vdupq_n_u64(0),b=a,c=a,d=a;
                    while(!stop_requested.load(std::memory_order_relaxed) && Clock::now()<deadline) {
                        for(size_t k=0;k<4096;k+=8) {
                            const uint64_t* p=mem.data()+pos+k;
                            a=vaddq_u64(a,vld1q_u64(p)); b=vaddq_u64(b,vld1q_u64(p+2));
                            c=vaddq_u64(c,vld1q_u64(p+4)); d=vaddq_u64(d,vld1q_u64(p+6));
                        }
                        asm volatile("" : "+w"(a),"+w"(b),"+w"(c),"+w"(d) : "r"(mem.data()) : "memory");
                        pos+=4096;if(pos==mem.size())pos=0;
                        count+=32768;live[i].value.store(count,std::memory_order_relaxed);
                    }
                    sink.fetch_xor(vaddvq_u64(vaddq_u64(vaddq_u64(a,b),vaddq_u64(c,d))),std::memory_order_relaxed);
                }
                else if(mode<=9) {
                    uint32_t p=latencyStart; const volatile uint32_t* links=chain.data();
                    // A single dependent randomized load chain, 64 byte stride.
                    while(!benchStopped() && Clock::now()<deadline){
                        for(int x=0;x<4096;x++)p=links[p];
                        count+=4096;live[i].value.store(count,std::memory_order_relaxed);
                    }sink.fetch_xor(p,std::memory_order_relaxed);
                } else if(mode==10) {
                    alignas(16) int8_t a[256],b[256];
                    for(int x=0;x<256;x++){a[x]=static_cast<int8_t>((x*37+i)%255-127);b[x]=static_cast<int8_t>((x*17+11)%255-127);}
                    uint64_t acc=0;bool hw=(getauxval(AT_HWCAP)&HWCAP_ASIMDDP)!=0;
                    while(!benchStopped() && Clock::now()<deadline){
                        for(int t=0;t<128;t++){
                            a[t]=static_cast<int8_t>((static_cast<uint8_t>(a[t])+1)%127);
                            asm volatile("" : : "r"(a),"r"(b) : "memory");
                            if(hw)acc+=dot8(a,b);
                            else {int32_t sum=0;for(int x=0;x<256;x++)sum+=int32_t(a[x])*int32_t(b[x]);acc+=static_cast<uint32_t>(sum);}
                        }
                        count+=128*256;live[i].value.store(count,std::memory_order_relaxed);
                    }sink.fetch_xor(acc,std::memory_order_relaxed);
                } else if(mode==11) {
                    // Atomic physics: hydrogenic 1s orbital quadrature, in atomic units.
                    // Integrand r^2 |R_1s|^2 = 4 r^2 exp(-2r), expectation of r.
                    double total=0;uint64_t cursor=0;
                    while(!benchStopped() && Clock::now()<deadline){
                        for(int x=0;x<1024;x++){
                            double r=(double((cursor++ + i*31)%65536)+0.5)*(24.0/65536.0);
                            double density=4.0*r*r*std::exp(-2.0*r);
                            total+=r*density*(24.0/65536.0);
                        }
                        count+=1024;live[i].value.store(count,std::memory_order_relaxed);
                    }uint64_t bits;std::memcpy(&bits,&total,sizeof(bits));sink.fetch_xor(bits,std::memory_order_relaxed);
                }
                else if(mode==13) {
                    // Independent integer and vector chains, continuous all-core mixed throughput.
                    uint64_t a[8]={17,31,43,59,71,83,97,109};
                    float32x4_t f[8];for(int x=0;x<8;x++)f[x]=vdupq_n_f32(.1f+x*.01f);
                    auto mul=vdupq_n_f32(.99991f),bias=vdupq_n_f32(.000031f);
                    while(!benchStopped()&&Clock::now()<deadline){
                        for(int t=0;t<2048;t++){
                            for(int x=0;x<8;x++){a[x]=(a[x]^(a[x]>>13))*0x9e3779b97f4a7c15ULL;f[x]=vfmaq_f32(bias,f[x],mul);}
                        }
                        asm volatile("" : "+w"(f[0]),"+w"(f[1]),"+w"(f[2]),"+w"(f[3]),"+w"(f[4]),"+w"(f[5]),"+w"(f[6]),"+w"(f[7]));
                        count+=2048;live[i].value.store(count,std::memory_order_relaxed);
                    }
                    uint64_t check=0;for(auto x:a)check^=x;for(auto v:f)check^=vgetq_lane_u32(vreinterpretq_u32_f32(v),0);sink.fetch_xor(check);
                } else if(mode==14) {
                    // Packed signed 4-bit values, unpacked into int8 lanes before dot product.
                    alignas(16) uint8_t a[128],b[128];alignas(16) int8_t x[256],y[256];
                    for(int t=0;t<128;t++){a[t]=t*37+i;b[t]=t*19+3;}
                    uint64_t acc=0;bool hw=(getauxval(AT_HWCAP)&HWCAP_ASIMDDP)!=0;
                    while(!benchStopped()&&Clock::now()<deadline){
                        for(int t=0;t<64;t++){
                            a[t]^=uint8_t(acc+17);
                            for(int n=0;n<128;n++){x[2*n]=int(a[n]&15)-8;x[2*n+1]=int(a[n]>>4)-8;y[2*n]=int(b[n]&15)-8;y[2*n+1]=int(b[n]>>4)-8;}
                            if(hw)acc+=dot8(x,y);else{int32_t sum=0;for(int n=0;n<256;n++)sum+=x[n]*y[n];acc+=uint32_t(sum);}
                        }
                        count+=64*256;live[i].value.store(count,std::memory_order_relaxed);
                    }sink.fetch_xor(acc);
                } else if(mode==15) {
                    uint64_t acc=0;
                    while(!benchStopped()&&Clock::now()<deadline){
                        acc^=halfBlock(uint32_t(acc)+i);count+=4096*8*4;live[i].value.store(count,std::memory_order_relaxed);
                    }sink.fetch_xor(acc);
                } else if(mode==16) {
                    uint64_t check=0;
                    while(!benchStopped()&&Clock::now()<deadline){
                        for(int row=0;row<32;row++)for(int col=0;col<32;col+=4){
                            float32x4_t v=vdupq_n_f32(0);
                            for(int z=0;z<32;z++)v=vfmaq_n_f32(v,vld1q_f32(matB+z*32+col),matA[row*32+z]);
                            vst1q_f32(matC+row*32+col,v);
                        }
                        asm volatile("" :: "r"(matC) : "memory");
                        uint32_t bits;std::memcpy(&bits,matC+((count/32768)%1024),4);check^=bits;matA[(count/32768)%1024]=matC[(count/32768+7)%1024]*.01f;
                        count+=32768;live[i].value.store(count,std::memory_order_relaxed);
                    }sink.fetch_xor(check);
                }
                workerCpuNanos.fetch_add(threadNanos()-cpuStart);
                if(sched_getcpu()!=cpus[i]){diag(cpus[i],"final CPU differs",0);errors.fetch_add(1);}
                cpu_set_t finalMask;CPU_ZERO(&finalMask);if(sched_getaffinity(0,sizeof(finalMask),&finalMask)!=0||CPU_COUNT(&finalMask)!=1||!CPU_ISSET(cpus[i],&finalMask)){diag(cpus[i],"final mask changed",0);errors.fetch_add(1);}
                counts[i]=count;
            }); } catch(...) {errors.fetch_add(1); break;}
        }
        {std::unique_lock<std::mutex> lock(gate);
         cv.wait(lock,[&]{return ready==static_cast<int>(threads.size());});
         start=Clock::now();markStart(); deadline=start+std::chrono::milliseconds(ms);go=true;}
        cv.notify_all();
        for(auto& t:threads)t.join();
        markEnd();out[1]=std::chrono::duration_cast<std::chrono::nanoseconds>(Clock::now()-start).count();
        for(auto c:counts)out[0]+=static_cast<jlong>(c);
        out[2]=errors.load(); out[3]=stop_requested.load()?1:0;
    }
    auto result=env->NewLongArray(4); if(result)env->SetLongArrayRegion(result,0,4,out);return result;
}
