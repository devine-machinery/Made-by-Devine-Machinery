package com.devine.clusterbench;

import android.app.Activity;
import android.os.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public class MainActivity extends androidx.activity.ComponentActivity {
    static { System.loadLibrary("clusterbench"); }
    static native int[] allowedCpus();
    static native long[] runNative(int[] cpus,int ms,int mode);
    static native void requestStop();
    static native void resetStop();
    static native long progress();
    static native long gpuProgress();
    static native long measureStart();
    static native long measureEnd();
    static native void clearTiming();
    static native boolean dotSupported();
    static native String rayCapability();
    static native long[] rayRun(int ms,byte[] shader);
    static native String affinityDetails();
    static native boolean halfSupported();
    static native long workerCpuTime();
    static native long[] computeRun(int ms,byte[] shader);
    static boolean gpuMode(int m){return m==12||m==17;}
    volatile String updateStatus="Проверка обновлений";
    volatile String updateUrl="";
    volatile double suiteIntegratedWh=Double.NaN;
    volatile String energyMethod="unavailable";
    final CopyOnWriteArrayList<JSONObject> thermalTrace=new CopyOnWriteArrayList<>();
    final java.util.concurrent.ScheduledExecutorService telemetryExecutor=Executors.newSingleThreadScheduledExecutor();
    java.util.concurrent.ScheduledFuture<?> telemetryJob;
    volatile Meter suiteMeter;
    volatile double baselineSpread=Double.NaN;
    void checkUpdates(){if(running||updateDownloading)return;updateStatus="Проверяем GitHub…";network.execute(()->{try{JSONObject release=Updates.latest(getPackageManager().getPackageInfo(getPackageName(),0).versionName);updateUrl=release.optString("url");updateStatus=release.optString("message");}catch(Exception e){updateStatus="GitHub: "+e.getMessage();}});}
    volatile boolean updateDownloading=false;
    void downloadUpdate(){
        if(running||updateDownloading||updateUrl.isEmpty())return;
        updateDownloading=true;String url=updateUrl;updateStatus="Downloading signed APK…";
        network.execute(()->{
            try{
                File apk=Updates.download(this,url);
                updateStatus="Verified APK · confirm installation";
                runOnUiThread(()->{
                    try{
                        if(Build.VERSION.SDK_INT>=26&&!getPackageManager().canRequestPackageInstalls()){
                            startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,android.net.Uri.parse("package:"+getPackageName())));
                            updateStatus="Allow install from this source, then tap Download APK again";return;
                        }
                        android.net.Uri uri=androidx.core.content.FileProvider.getUriForFile(this,getPackageName()+".updates",apk);
                        Intent i=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(i);
                    }catch(Exception e){updateStatus="Installer: "+e.getMessage();}
                });
            }catch(Exception e){updateStatus="Update: "+e.getMessage();}
            finally{updateDownloading=false;}
        });
    }
    String firmware(){String inc=Build.VERSION.INCREMENTAL;return Build.MANUFACTURER+" "+inc+" / Android "+Build.VERSION.RELEASE;}

    volatile String protocol="suite-v2", sessionId="";
    volatile String rankingStatus="Not loaded";
    final CopyOnWriteArrayList<JSONObject> ranking=new CopyOnWriteArrayList<>();
    final ExecutorService network=Executors.newSingleThreadExecutor();
    volatile double suiteWatts=Double.NaN,suiteWh=Double.NaN;
    volatile long suiteStart=0;
    volatile int failed=0,skipped=0;
    volatile JSONObject currentReport=null;
    volatile JSONObject pendingExport=null;
    final androidx.activity.result.ActivityResultLauncher<String> fileExporter=registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),uri->{
        JSONObject payload=pendingExport;pendingExport=null;
        if(uri!=null&&payload!=null)this.executor.execute(()->{
            try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                if(out==null)throw new IOException("Cannot open destination");
                out.write(payload.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));log("JSON file saved");
            }catch(Exception e){log("Export failed: "+e.getMessage());}
        });
    });
    volatile String rtStatus="Checking Vulkan…";
    volatile int completed=0, planned=0, activeMode=0;
    volatile double fraction=0;
    volatile long stageStart=0;
    final CopyOnWriteArrayList<String> logs=new CopyOnWriteArrayList<>();
    final CopyOnWriteArrayList<JSONObject> history=new CopyOnWriteArrayList<>();
    final androidx.activity.result.ActivityResultLauncher<String[]> importer=registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.OpenDocument(), uri->{if(uri!=null)this.executor.execute(()->importHistory(uri));});
    final ExecutorService executor=Executors.newSingleThreadExecutor();
    volatile boolean cancelled=false, running=false;
    BatteryManager battery; PowerManager power;
    volatile String phase="Ready", diagnostics="";
    final CopyOnWriteArrayList<JSONObject> summaries=new CopyOnWriteArrayList<>();
    final CopyOnWriteArrayList<JSONObject> liveTrace=new CopyOnWriteArrayList<>();
    final JSONArray records=new JSONArray();
    volatile String currentSource="";
    static final String[] SOURCES={"BatteryManager CURRENT_NOW","/sys/class/power_supply/battery/current_now","/sys/class/power_supply/bms/current_now","BatteryManager CURRENT_AVERAGE"};
    static final int BG=0xff101218, CARD=0xff20242e, INK=0xfff0f2f7, MUTED=0xffaeb7c9, ACCENT=0xffb5c6ff;
    static final String CPU="/sys/devices/system/cpu/";
    static String read(String path) {try{return new String(Files.readAllBytes(new File(path).toPath())).trim();}catch(Exception e){return "";}}
    static String fmt(double x) {return Double.isFinite(x)?String.format(Locale.US,"%.3f",x):"N/A";}
    static Set<Integer> parse(String text) {
        Set<Integer> out=new TreeSet<>();
        for(String part:text.trim().split("[,\\s]+"))try {
            String[] r=part.split("-");int a=Integer.parseInt(r[0]),b=r.length==2?Integer.parseInt(r[1]):a;
            if(a>=0&&b>=a&&b<1024)for(int i=a;i<=b;i++)out.add(i);
        }catch(Exception ignored){}
        return out;
    }
    static class Group {
        String name; int[] cpus;
        Group(String name,int[] cpus){this.name=name;this.cpus=cpus;}
    }
    List<Group> groups() {
        int[] allowed=allowedCpus();
        Map<String,List<Integer>> map=new LinkedHashMap<>();
        boolean policies=true;
        for(int c:allowed) {
            Set<Integer> p=parse(read(CPU+"cpu"+c+"/cpufreq/related_cpus"));
            if(!p.contains(c)){policies=false;break;}
            map.computeIfAbsent(p.toString(), k->new ArrayList<>()).add(c);
        }
        if(!policies) {
            map.clear();
            boolean capacities=true;
            for(int c:allowed) {
                String cap=read(CPU+"cpu"+c+"/cpu_capacity"), freq=read(CPU+"cpu"+c+"/cpufreq/cpuinfo_max_freq");
                if(cap.isEmpty()||freq.isEmpty()){capacities=false;break;}
                map.computeIfAbsent("capacity "+cap+" / "+freq+" kHz",k->new ArrayList<>()).add(c);
            }
            if(!capacities){map.clear();for(int c:allowed)map.put("CPU "+c,Collections.singletonList(c));}
        }
        List<Group> out=new ArrayList<>();
        for(Map.Entry<String,List<Integer>> e:map.entrySet()) {
            int[] cpus=e.getValue().stream().mapToInt(Integer::intValue).toArray();
            String label=(policies?"CPU policy ":e.getKey().startsWith("capacity")?"Estimated group ":"Unresolved topology ")+e.getKey();
            out.add(new Group(label,cpus));
        }
        if(allowed.length>1)out.add(new Group("All allowed CPUs",allowed));
        return out;
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        battery=getSystemService(BatteryManager.class);power=getSystemService(PowerManager.class);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        refreshDiagnostics();
        loadHistory();
        if(!history.isEmpty())currentReport=history.get(0);
        BenchUi.attach(this);
        checkUpdates();
        executor.execute(()->{try{rtStatus=rayCapability();}catch(Throwable e){rtStatus="Unavailable: "+e.getMessage();}});
    }
    void stopRun(){cancelled=true;requestStop();log("Stopping…");}
    void log(String s){phase=s;logs.add(new java.text.SimpleDateFormat("HH:mm:ss",Locale.US).format(new Date())+"  "+s);while(logs.size()>300)logs.remove(0);}
    void stage(String s){stageStart=SystemClock.elapsedRealtime();log(s);}
    void chooseImport(){if(!running)importer.launch(new String[]{"application/json","text/plain","application/octet-stream"});}
    Intent state(){return registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));}
    long property(int key){try{return battery.getLongProperty(key);}catch(Exception e){return Long.MIN_VALUE;}}
    long sysValue(String path){try{return Long.parseLong(read(path));}catch(Exception e){return Long.MIN_VALUE;}}
    long current(String source){
        if(source.equals(SOURCES[0]))return property(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        if(source.equals(SOURCES[3]))return property(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE);
        return sysValue(source);
    }
    boolean validCurrent(long ua){return ua!=Long.MIN_VALUE&&ua!=Integer.MIN_VALUE&&Math.abs((double)ua)>=1000&&Math.abs((double)ua)<=20000000;}
    long voltageMv(Intent s){
        int mv=s==null?0:s.getIntExtra(BatteryManager.EXTRA_VOLTAGE,0);
        if(mv>=2500&&mv<=10000)return mv;
        long uv=sysValue("/sys/class/power_supply/battery/voltage_now");
        if(uv<2500000||uv>10000000)uv=sysValue("/sys/class/power_supply/bms/voltage_now");
        return uv>=2500000&&uv<=10000000?uv/1000:0;
    }
    String raw(long x){return x==Long.MIN_VALUE||x==Integer.MIN_VALUE?"unavailable":Long.toString(x);}
    void refreshDiagnostics(){
        Intent s=state();StringBuilder b=new StringBuilder("Voltage: "+voltageMv(s)+" mV");
        if(s!=null)b.append(" · plugged=").append(s.getIntExtra(BatteryManager.EXTRA_PLUGGED,-1));
        for(String source:SOURCES)b.append("\n").append(source).append(": ").append(raw(current(source))).append(" µA");
        b.append("\nCharge counter: ").append(raw(property(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER))).append(" µAh");
        diagnostics=b.toString();
    }
    void selectSource() throws InterruptedException {
        currentSource="";
        int[] counts=new int[SOURCES.length];
        for(int i=0;i<5&&!cancelled;i++){
            for(int j=0;j<SOURCES.length;j++)if(validCurrent(current(SOURCES[j])))counts[j]++;
            if(i<4)Thread.sleep(250);
        }
        for(int j=0;j<SOURCES.length;j++)if(counts[j]>=3){currentSource=SOURCES[j];break;}
    }
    static class Sample {
        double watts,temp; boolean plugged;
        Sample(double w,double t,boolean p){watts=w;temp=t;plugged=p;}
    }
    Sample sample(){
        Intent s=state();if(s==null)return new Sample(Double.NaN,Double.NaN,false);
        boolean plugged=s.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0||s.getIntExtra(BatteryManager.EXTRA_STATUS,0)==BatteryManager.BATTERY_STATUS_CHARGING;
        long ua=currentSource.isEmpty()?Long.MIN_VALUE:current(currentSource);
        long mv=voltageMv(s);
        int temp=s.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE);
        double w=!plugged&&validCurrent(ua)&&mv>0?Math.abs((double)ua)*mv/1e9:Double.NaN;
        return new Sample(w,temp==Integer.MIN_VALUE?Double.NaN:temp/10.0,plugged);
    }
    boolean unsafe(Sample s){return s.plugged||(Double.isFinite(s.temp)&&s.temp>=45)||power.getCurrentThermalStatus()>=PowerManager.THERMAL_STATUS_SEVERE;}
    static class Meter {
        double energy=0, span=0, min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY; int valid=0,total=0; long last=0; double previous=Double.NaN;
        void add(Sample s,long t){
            total++;if(Double.isFinite(s.watts)){valid++;min=Math.min(min,s.watts);max=Math.max(max,s.watts);}
            if(last!=0&&Double.isFinite(previous)&&Double.isFinite(s.watts)){
                double dt=(t-last)/1e9;
                if(dt>0&&dt<1){energy+=(previous+s.watts)*0.5*dt;span+=dt;}
            }
            last=t;previous=s.watts;
        }
        double spread(){return valid>0?max-min:Double.NaN;}
        double mean(double expected){return valid>=5&&valid>=total*0.8&&span>=expected*0.75&&span>0?energy/span:Double.NaN;}
    }
    static final String[] MODES={"INT64","FP32 NEON","32 KiB bandwidth","512 KiB bandwidth","8 MiB bandwidth","32 MiB bandwidth","32 KiB latency","512 KiB latency","8 MiB latency","32 MiB latency","INT8 quantized dot product","Atomic physics · hydrogen 1s","Vulkan Ray Query · path tracing","Mixed CPU stress","INT4 packed dot product","FP16 NEON FMA","FP32 tiled GEMM","Vulkan Compute FP32"};
    static double median(List<Double> values){
        if(values.isEmpty())return Double.NaN;
        ArrayList<Double> a=new ArrayList<>(values);Collections.sort(a);int n=a.size();
        return n%2==1?a.get(n/2):(a.get(n/2-1)+a.get(n/2))/2;
    }
    static double number(JSONObject j,String key){return j.optDouble(key,Double.NaN);}
    static void put(JSONObject j,String key,double v)throws JSONException{j.put(key,Double.isFinite(v)?v:JSONObject.NULL);}
    static class Baseline {double watts;boolean stable;Baseline(double w,boolean s){watts=w;stable=s;}}
    Baseline idle() throws Exception {
        if(protocol.equals("suite-v2"))return quickBaseline();
        ArrayList<Double> windows=new ArrayList<>();
        for(int w=0;w<9&&!cancelled;w++){
            Meter m=new Meter();long end=SystemClock.elapsedRealtimeNanos()+5000000000L;
            while(!cancelled&&SystemClock.elapsedRealtimeNanos()<end){
                Sample s=sample();if(unsafe(s))throw new Exception("Charging or thermal limit");
                m.add(s,SystemClock.elapsedRealtimeNanos());Thread.sleep(250);
            }
            windows.add(m.mean(5));
            if(windows.size()>=3){
                List<Double> last=windows.subList(windows.size()-3,windows.size());
                double a=last.get(0),b=last.get(1),c=last.get(2),mid=median(last);
                double range=Math.max(a,Math.max(b,c))-Math.min(a,Math.min(b,c));
                if(Double.isFinite(mid)&&range<=Math.max(0.10,mid*0.08))return new Baseline(mid,true);
                if(currentSource.isEmpty())break;
            }
        }
        return new Baseline(Double.NaN,false);
    }
    Baseline quickBaseline()throws Exception{
        baselineSpread=Double.NaN;
        if(currentSource.isEmpty()||currentSource.endsWith("AVERAGE")){
            for(int i=0;i<32&&!cancelled;i++){if(unsafe(sample()))throw new Exception("Charging or thermal limit");Thread.sleep(250);}
            return new Baseline(Double.NaN,false);
        }
        double[] values=new double[3];
        for(int w=0;w<3&&!cancelled;w++){
            Meter m=new Meter();long end=SystemClock.elapsedRealtimeNanos()+4000000000L;
            while(!cancelled&&SystemClock.elapsedRealtimeNanos()<end){Sample s=sample();if(unsafe(s))throw new Exception("Charging or thermal limit");m.add(s,SystemClock.elapsedRealtimeNanos());Thread.sleep(250);}
            values[w]=m.mean(4);
        }
        double avg=(values[0]+values[1]+values[2])/3;
        baselineSpread=Math.max(values[0],Math.max(values[1],values[2]))-Math.min(values[0],Math.min(values[1],values[2]));
        boolean stable=!cancelled&&Double.isFinite(avg)&&baselineSpread<=Math.max(.20,avg*.15);
        return new Baseline(stable?avg:Double.NaN,stable);
    }
    boolean instantPower(){return !currentSource.isEmpty()&&!currentSource.endsWith("AVERAGE");}
    long[] frequencies(int[] cpus){
        long[] out=new long[cpus.length];
        for(int i=0;i<cpus.length;i++){
            String base=CPU+"cpu"+cpus[i]+"/cpufreq/";
            long f=sysValue(base+"scaling_cur_freq");
            out[i]=f>0?f:0;
        }
        return out;
    }
    double meanMHz(long[] f){double sum=0;for(long x:f){if(x<=0)return Double.NaN;sum+=x;}return f.length==0?Double.NaN:sum/f.length/1000.0;}
    List<Group> plan(int scope){
        List<Group> all=groups();List<Group> singles=new ArrayList<>();
        for(int c:allowedCpus())singles.add(new Group("CPU "+c,new int[]{c}));
        if(scope==1)return singles;
        if(scope==2){for(Group g:singles)if(g.cpus.length==1&&!all.stream().anyMatch(a->Arrays.equals(a.cpus,g.cpus)))all.add(g);}
        return all;
    }
    JSONObject runOne(Group g,int mode,int ms,int rep)throws Exception{
        activeMode=mode;fraction=0;stage("Stabilizing · "+g.name+" · "+MODES[mode]+" · repeat "+rep);
        Baseline base=idle();if(cancelled)return null;
        stage("Measuring · "+g.name+" · "+MODES[mode]+" · "+rep+"/3");
        liveTrace.clear();Sample before=sample();if(unsafe(before))throw new Exception("Charging or thermal limit");
        clearTiming();
        FutureTask<long[]> task=new FutureTask<>(()->mode==12?rayRun(ms,shaderBytes("rt.spv")):mode==17?computeRun(ms,shaderBytes("compute.spv")):runNative(g.cpus,ms,mode));
        Thread worker=new Thread(task,"native-launcher");
        Meter meter=new Meter();long t0=0;
        worker.start();boolean invalid=false;long prev=0,last=0,lastGraph=0;double sumW=0;int samples=0;
        JSONArray trace=new JSONArray();ArrayList<Double> freqs=new ArrayList<>();
        while(!task.isDone()){
            Thread.sleep(250);long now=SystemClock.elapsedRealtimeNanos();Sample s=sample();
            if(unsafe(s)){invalid=true;requestStop();}if(cancelled)requestStop();
            long started=measureStart(),ended=measureEnd();if(started<=0||(ended>0&&now>ended))continue;
            if(t0==0){t0=started;last=now;lastGraph=now;prev=gpuMode(mode)?gpuProgress():progress();}
            fraction=Math.min(.99,Math.max(0,(now-t0)/(ms*1e6)));meter.add(s,now);
            if(Double.isFinite(s.watts)){sumW+=s.watts;samples++;}
            if(now-lastGraph>=900000000L&&!task.isDone()){
                long cur=gpuMode(mode)?gpuProgress():progress();long[] f=frequencies(g.cpus);double mhz=meanMHz(f);
                if(Double.isFinite(mhz))freqs.add(mhz);
                double dt=(now-last)/1e9,rate=cur>=prev&&dt>0?(cur-prev)/dt/1e6:Double.NaN;
                double watts=instantPower()&&samples>0?sumW/samples:Double.NaN;
                double delta=watts-base.watts;
                JSONObject point=new JSONObject();put(point,"t",(now-t0)/1e9);put(point,"rate",rate);put(point,"watts",watts);put(point,"mhz",mhz);
                put(point,"efficiency",base.stable&&delta>0.15?rate/delta:Double.NaN);
                point.put("cpu_khz",new JSONArray(f));int[] all=allowedCpus();point.put("all_cpus",new JSONArray(all));point.put("all_khz",new JSONArray(frequencies(all)));put(point,"temp",s.temp);trace.put(point);liveTrace.add(point);
                prev=cur;last=now;lastGraph=now;sumW=0;samples=0;
            }
        }
        long[] data=task.get();Sample after=sample();
        if(invalid||unsafe(after))throw new Exception("Charging or thermal limit");
        if(cancelled||data[3]!=0)return null;
        if(data[2]!=0||data[0]<=0||data[1]<=0)throw new Exception("Native worker failed: "+g.name+" code "+data[2]+(gpuMode(mode)?"":" · "+affinityDetails()));
        double sec=data[1]/1e9,rate=data[0]/sec/1e6,load=instantPower()?meter.mean(sec):Double.NaN,delta=load-base.watts;
        JSONObject j=new JSONObject();j.put("group",g.name);j.put("cpus",new JSONArray(g.cpus));j.put("mode",mode);j.put("repeat",rep);
        j.put("seconds",sec);j.put("workload",MODES[mode]);if(mode==10)j.put("int8_backend",dotSupported()?"ARM SDOT":"portable");if(mode>=6&&mode<=9)put(j,"latency_ns",data[1]/(double)data[0]);j.put("units",data[0]);j.put("power_source",currentSource);j.put("baseline_stable",base.stable);
        put(j,"rate",rate);put(j,"idle_w",base.watts);put(j,"device_w",load);put(j,"delta_w",delta);
        put(j,"gross_eff",load>0?rate/load:Double.NaN);put(j,"eff",base.stable&&delta>0.15?rate/delta:Double.NaN);
        put(j,"cpu_occupancy_pct",!gpuMode(mode)&&g.cpus.length>0?workerCpuTime()/(data[1]*(double)g.cpus.length)*100:Double.NaN);put(j,"baseline_spread_w",baselineSpread);put(j,"energy_wh",Double.isFinite(load)?load*sec/3600:Double.NaN);put(j,"power_sample_spread_w",meter.spread());put(j,"mhz",median(freqs));put(j,"temp_start",before.temp);put(j,"temp_end",after.temp);
        j.put("valid_samples",meter.valid);j.put("total_samples",meter.total);j.put("trace",trace);
        fraction=1;log("Complete · "+g.name+" · "+fmt(rate)+" M units/s");return j;
    }
    static List<Double> collect(List<JSONObject> runs,String key){
        ArrayList<Double> out=new ArrayList<>();for(JSONObject j:runs){double x=number(j,key);if(Double.isFinite(x))out.add(x);}return out;
    }
    JSONObject summarize(Group g,int mode,List<JSONObject> runs)throws JSONException{
        JSONObject j=new JSONObject();j.put("group",g.name);j.put("cpus",new JSONArray(g.cpus));j.put("mode",mode);j.put("repeats",runs.size());
        for(String key:new String[]{"rate","idle_w","device_w","delta_w","gross_eff","eff","mhz","temp_end","latency_ns","energy_wh","baseline_spread_w","power_sample_spread_w","cpu_occupancy_pct"}){
            List<Double> a=collect(runs,key);put(j,key,!a.isEmpty()?median(a):Double.NaN);
        }
        List<Double> rates=collect(runs,"rate"),effs=collect(runs,"eff");
        j.put("valid_eff_repeats",effs.size());j.put("measurement_count",runs.size());
        if(!rates.isEmpty()){put(j,"rate_min",Collections.min(rates));put(j,"rate_max",Collections.max(rates));}
        if(!effs.isEmpty()){put(j,"eff_min",Collections.min(effs));put(j,"eff_max",Collections.max(effs));}
        JSONArray all=new JSONArray();for(JSONObject r:runs)all.put(r);j.put("runs",all);return j;
    }
    byte[] shaderBytes(String asset) throws IOException {try(InputStream in=getAssets().open(asset);ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1)out.write(b,0,n);return out.toByteArray();}}
    static class Step {
        Group g; int mode,rep;
        Step(Group g,int m,int r){this.g=g;mode=m;rep=r;}
        String key(){return mode+":"+g.name;}
    }
    int fastest(int[] ids){
        int best=ids[ids.length-1];long max=-1;
        for(int cpu:ids){long x=sysValue(CPU+"cpu"+cpu+"/cpufreq/cpuinfo_max_freq");if(x>max){best=cpu;max=x;}}
        return best;
    }
    void launchSuite(){
        if(running||updateDownloading)return;running=true;cancelled=false;resetStop();protocol="suite-v2";sessionId=UUID.randomUUID().toString();
        summaries.clear();liveTrace.clear();logs.clear();completed=planned=failed=skipped=0;fraction=0;suiteWh=suiteWatts=suiteIntegratedWh=Double.NaN;energyMethod="unavailable";thermalTrace.clear();currentReport=null;
        executor.execute(()->{
            String finalMessage="Finished";long charge0=Long.MIN_VALUE,energy0=Long.MIN_VALUE,mv0=0;long t0=0;
            LinkedHashMap<String,List<JSONObject>> runs=new LinkedHashMap<>();
            LinkedHashMap<String,Step> definitions=new LinkedHashMap<>();
            try{
                selectSource();int[] ids=allowedCpus();if(ids.length==0)throw new Exception("CPU affinity unavailable");
                Group all=new Group("All allowed CPUs",ids);Group core=new Group("Latency CPU "+fastest(ids),new int[]{fastest(ids)});
                ArrayList<Step> steps=new ArrayList<>();
                int[] modes={0,1,2,3,4,5,10,11,13,14,16};
                for(int rep=1;rep<=2;rep++)for(int m:modes)steps.add(new Step(all,m,rep));
                if(halfSupported()){steps.add(new Step(all,15,1));steps.add(new Step(all,15,2));}else{skipped++;log("FP16 vector arithmetic unsupported");}
                steps.add(new Step(new Group("Vulkan GPU",new int[0]),17,1));
                for(int m=6;m<=9;m++)steps.add(new Step(core,m,1));
                for(Group group:groups())if(!Arrays.equals(group.cpus,ids))steps.add(new Step(group,0,1));
                if(rtStatus.startsWith("Available"))steps.add(new Step(new Group("Vulkan GPU",new int[0]),12,1));else{skipped++;log("GPU ray query unavailable · optional test skipped");}
                planned=steps.size();runOnUiThread(()->refreshDiagnostics());
                t0=SystemClock.elapsedRealtime();suiteStart=t0;charge0=property(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
                energy0=property(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER);mv0=voltageMv(state());
                suiteMeter=new Meter();final long origin=t0;
                telemetryJob=telemetryExecutor.scheduleAtFixedRate(()->{try{Sample x=sample();long now=SystemClock.elapsedRealtimeNanos();synchronized(suiteMeter){if(instantPower())suiteMeter.add(x,now);}if(unsafe(x)){cancelled=true;requestStop();}JSONObject p=new JSONObject();put(p,"t",(SystemClock.elapsedRealtime()-origin)/1000.0);put(p,"temp",x.temp);put(p,"watts",instantPower()?x.watts:Double.NaN);p.put("thermal_status",power.getCurrentThermalStatus());thermalTrace.add(p);}catch(Exception ignored){}},0,250,TimeUnit.MILLISECONDS);
                for(Step step:steps){
                    if(cancelled)break;
                    if(unsafe(sample()))throw new Exception("Charging or thermal limit");
                    JSONObject result=null;
                    for(int attempt=0;attempt<2&&!cancelled;attempt++){
                        try{
                            if(!gpuMode(step.mode)){int[] available=allowedCpus();for(int cpu:step.g.cpus)if(Arrays.stream(available).noneMatch(v->v==cpu))throw new Exception("CPU "+cpu+" offline or restricted");}
                            result=runOne(step.g,step.mode,step.mode==13?30000:18000,step.rep);break;
                        }catch(Exception e){
                            if(cancelled||unsafe(sample())||String.valueOf(e.getMessage()).contains("Charging or thermal"))throw e;
                            log("Stage failed · "+e.getMessage()+(attempt==0?" · retry":" · skipped"));if(attempt==0){resetStop();Thread.sleep(1000);}
                        }
                    }
                    if(cancelled)break;
                    if(result!=null){
                        String key=step.key();definitions.put(key,step);runs.computeIfAbsent(key,x->new ArrayList<>()).add(result);
                        summaries.clear();for(Map.Entry<String,List<JSONObject>> row:runs.entrySet()){Step def=definitions.get(row.getKey());summaries.add(summarize(def.g,def.mode,row.getValue()));}
                    }else if(gpuMode(step.mode)||step.mode==15){skipped++;log("Optional stage unavailable");}else failed++;
                    completed++;fraction=0;
                    if(!summaries.isEmpty())try{checkpoint(session("In progress"));}catch(Exception e){log("Checkpoint failed: "+e.getMessage());}
                }
                if(cancelled)finalMessage="Stopped";else if(failed>0)finalMessage="Finished with errors";
            }catch(Exception e){requestStop();finalMessage="Stopped: "+e.getMessage();}
            finally{
                if(telemetryJob!=null)telemetryJob.cancel(false);
                if(t0>0){
                    double elapsed=(SystemClock.elapsedRealtime()-t0)/1000.0;
                    long e1=property(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER),q1=property(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER),mv1=voltageMv(state());
                    if(elapsed>=60&&!unsafe(sample())){
                        if(suiteMeter!=null)synchronized(suiteMeter){if(Double.isFinite(suiteMeter.mean(elapsed)))suiteIntegratedWh=suiteMeter.energy/3600;}
                        if(energy0>0&&e1>0&&energy0-e1>=1000000){suiteWh=(energy0-e1)/1e9;energyMethod="energy_counter";}
                        else if(charge0>0&&q1>0&&charge0-q1>=1000&&mv0>0&&mv1>0){suiteWh=(charge0-q1)*((mv0+mv1)/2.0)/1e9;energyMethod="charge_counter";}
                        else if(Double.isFinite(suiteIntegratedWh)){suiteWh=suiteIntegratedWh;energyMethod="integrated_current";}
                        if(Double.isFinite(suiteWh)&&suiteWh>0)suiteWatts=suiteWh*3600/elapsed;
                    }
                }
                fraction=0;log(finalMessage);
                if(!summaries.isEmpty())try{JSONObject report=session(finalMessage);checkpoint(report);currentReport=report;loadHistory();}catch(Exception e){log("History save failed: "+e.getMessage());}
                running=false;
            }
        });
    }
    JSONObject session(String status)throws JSONException{
        JSONObject j=new JSONObject();j.put("version","0.5.0");j.put("protocol",protocol);j.put("timestamp",System.currentTimeMillis());j.put("id",sessionId);j.put("status",status);j.put("device",Build.MODEL);j.put("soc",Build.VERSION.SDK_INT>=31?Build.SOC_MODEL:Build.HARDWARE);
        j.put("build",Build.FINGERPRINT);j.put("firmware",firmware());j.put("thermal_trace",new JSONArray(thermalTrace));j.put("energy_method",energyMethod);put(j,"integrated_wh",suiteIntegratedWh);put(j,"energy_disagreement_pct",suiteWh>0?Math.abs(suiteIntegratedWh-suiteWh)/suiteWh*100:Double.NaN);j.put("power_source",currentSource);j.put("results",new JSONArray(summaries));j.put("log",new JSONArray(logs));
        j.put("planned",planned);j.put("completed",completed);j.put("failed",failed);j.put("optional_skipped",skipped);
        put(j,"suite_wh",suiteWh);put(j,"suite_w",suiteWatts);
        if(suiteStart>0)put(j,"elapsed_s",(SystemClock.elapsedRealtime()-suiteStart)/1000.0);
        JSONObject metrics=Score.metrics(j);j.put("metrics",metrics);put(j,"score",Score.score(metrics));j.put("subscores",Score.subscores(metrics,j));return j;
    }
    void checkpoint(JSONObject j)throws Exception{
        File dest=new File(historyDir(),sessionId+".json");
        android.util.AtomicFile file=new android.util.AtomicFile(dest);FileOutputStream stream=file.startWrite();
        try{stream.write(j.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));file.finishWrite(stream);}catch(Exception e){file.failWrite(stream);throw e;}
    }
    void saveFile(JSONObject j){if(!running&&j!=null){pendingExport=j;fileExporter.launch("ClusterBench-"+j.optLong("timestamp",System.currentTimeMillis())+".json");}}
    void openWeb(String url){try{startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url)));}catch(Exception e){log("Browser unavailable");}}
    void publish(JSONObject j){
        if(running||j==null)return;
        try{
            JSONObject payload=Score.publicPayload(j);if(payload==null){log("Only a complete suite-v2 run can be published");return;}
            String title="[ClusterBench v2] "+payload.optString("soc")+" · "+payload.optString("device");
            String body="ClusterBench community result (unverified)\n\n```json\n"+payload.toString()+"\n```";
            openWeb("https://github.com/devine-machinery/Made-by-Devine-Machinery/issues/new?title="+android.net.Uri.encode(title)+"&body="+android.net.Uri.encode(body));
        }catch(Exception e){log("Cannot publish: "+e.getMessage());}
    }
    void refreshRanking(){
        if(rankingStatus.equals("Loading…"))return;rankingStatus="Loading…";
        network.execute(()->{try{
            List<JSONObject> rows=Score.fetchRanking();ranking.clear();ranking.addAll(rows);rankingStatus="Community submissions · unverified · latest search page";
        }catch(Exception e){rankingStatus="GitHub: "+e.getMessage();}});
    }
    File historyDir(){File d=new File(getFilesDir(),"sessions");d.mkdirs();return d;}
    void loadHistory(){
        File[] files=historyDir().listFiles((d,n)->n.endsWith(".json"));if(files==null)return;
        Arrays.sort(files,Comparator.comparingLong(File::lastModified).reversed());history.clear();
        for(File f:files)try{history.add(new JSONObject(read(f.getAbsolutePath())));}catch(Exception ignored){}
    }
    void storeSession(JSONObject j)throws Exception{
        File d=historyDir(),dest=new File(d,UUID.randomUUID()+".json");
        android.util.AtomicFile file=new android.util.AtomicFile(dest);FileOutputStream stream=file.startWrite();
        try{stream.write(j.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));file.finishWrite(stream);}catch(Exception e){file.failWrite(stream);throw e;}
        history.add(0,j);
    }
    void normalizeLegacy(JSONObject r)throws JSONException {
        if(!r.has("mode")){
            String workload=r.optString("workload").toLowerCase(Locale.US);
            if(workload.contains("int64"))r.put("mode",0);else if(workload.contains("fp32"))r.put("mode",1);
        }
        String[][] keys={{"million_units_per_second","rate"},{"incremental_munits_per_j","eff"},{"gross_munits_per_j","gross_eff"},{"temp_end_c","temp_end"}};
        for(String[] pair:keys)if(!r.has(pair[1])&&r.has(pair[0]))r.put(pair[1],r.get(pair[0]));
        if(!r.has("repeats"))r.put("repeats",1);
        if(!r.has("valid_eff_repeats"))r.put("valid_eff_repeats",Double.isFinite(number(r,"eff"))?1:0);
    }
    void importHistory(android.net.Uri uri){
        try(InputStream in=getContentResolver().openInputStream(uri);ByteArrayOutputStream out=new ByteArrayOutputStream()){
            if(in==null)throw new IOException("Cannot open file");byte[] b=new byte[8192];int n;
            while((n=in.read(b))!=-1){if(out.size()+n>10000000)throw new IOException("JSON too large");out.write(b,0,n);}
            JSONObject j=new JSONObject(out.toString("UTF-8"));JSONArray list=j.optJSONArray("results");
            if(list==null||list.length()==0)throw new IOException("No benchmark results");
            for(int i=0;i<list.length();i++){JSONObject r=list.optJSONObject(i);if(r==null||!r.has("group"))throw new IOException("Invalid result");normalizeLegacy(r);}
            if(!j.has("timestamp"))j.put("timestamp_kind","imported_at");
            if(!j.has("timestamp"))j.put("timestamp",System.currentTimeMillis());j.put("imported",true);storeSession(j);log("Imported history");
        }catch(Exception e){log("Import failed: "+e.getMessage());}
    }
    void export(){saveFile(currentReport);}
    void shareSession(JSONObject j){saveFile(j);}
    @Override protected void onStop(){super.onStop();if(running)stopRun();}
    @Override protected void onDestroy(){cancelled=true;requestStop();executor.shutdown();network.shutdownNow();telemetryExecutor.shutdownNow();super.onDestroy();}
}
