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
        BenchUi.attach(this);
    }
    void stopRun(){cancelled=true;requestStop();phase="Stopping…";}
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
        double energy=0, span=0; int valid=0,total=0; long last=0; double previous=Double.NaN;
        void add(Sample s,long t){
            total++;if(Double.isFinite(s.watts))valid++;
            if(last!=0&&Double.isFinite(previous)&&Double.isFinite(s.watts)){
                double dt=(t-last)/1e9;
                if(dt>0&&dt<1){energy+=(previous+s.watts)*0.5*dt;span+=dt;}
            }
            last=t;previous=s.watts;
        }
        double mean(double expected){return valid>=5&&valid>=total*0.8&&span>=expected*0.75&&span>0?energy/span:Double.NaN;}
    }
    static final String[] MODES={"INT64","FP32 NEON","32 KiB / worker","512 KiB / worker","8 MiB / worker","32 MiB / worker"};
    static double median(List<Double> values){
        if(values.isEmpty())return Double.NaN;
        ArrayList<Double> a=new ArrayList<>(values);Collections.sort(a);int n=a.size();
        return n%2==1?a.get(n/2):(a.get(n/2-1)+a.get(n/2))/2;
    }
    static double number(JSONObject j,String key){return j.optDouble(key,Double.NaN);}
    static void put(JSONObject j,String key,double v)throws JSONException{j.put(key,Double.isFinite(v)?v:JSONObject.NULL);}
    static class Baseline {double watts;boolean stable;Baseline(double w,boolean s){watts=w;stable=s;}}
    Baseline idle() throws Exception {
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
        phase="Stabilizing · "+g.name+" · "+rep+"/3";
        Baseline base=idle();if(cancelled)return null;
        phase="Measuring · "+g.name+" · "+rep+"/3";
        liveTrace.clear();Sample before=sample();if(unsafe(before))throw new Exception("Charging or thermal limit");
        FutureTask<long[]> task=new FutureTask<>(()->runNative(g.cpus,ms,mode));
        Thread worker=new Thread(task,"native-launcher");
        Meter meter=new Meter();long t0=SystemClock.elapsedRealtimeNanos();meter.add(before,t0);
        worker.start();boolean invalid=false;long prev=0,last=t0,lastGraph=t0;double sumW=0;int samples=0;
        JSONArray trace=new JSONArray();ArrayList<Double> freqs=new ArrayList<>();
        while(!task.isDone()){
            Thread.sleep(250);long now=SystemClock.elapsedRealtimeNanos();Sample s=sample();meter.add(s,now);
            if(unsafe(s)){invalid=true;requestStop();}if(cancelled)requestStop();
            if(Double.isFinite(s.watts)){sumW+=s.watts;samples++;}
            if(now-lastGraph>=900000000L&&!task.isDone()){
                long cur=progress();long[] f=frequencies(g.cpus);double mhz=meanMHz(f);
                if(Double.isFinite(mhz))freqs.add(mhz);
                double dt=(now-last)/1e9,rate=cur>=prev&&prev>0?(cur-prev)/dt/1e6:Double.NaN;
                double watts=samples>0?sumW/samples:Double.NaN;
                double delta=watts-base.watts;
                JSONObject point=new JSONObject();put(point,"t",(now-t0)/1e9);put(point,"rate",rate);put(point,"watts",watts);put(point,"mhz",mhz);
                put(point,"efficiency",base.stable&&delta>0.15?rate/delta:Double.NaN);
                point.put("cpu_khz",new JSONArray(f));trace.put(point);liveTrace.add(point);
                prev=cur;last=now;lastGraph=now;sumW=0;samples=0;
            }
        }
        long[] data=task.get();Sample after=sample();
        if(invalid||unsafe(after))throw new Exception("Charging or thermal limit");
        if(cancelled||data[3]!=0)return null;
        if(data[2]!=0||data[0]<=0||data[1]<=0)throw new Exception("Affinity or native worker failed: "+g.name);
        double sec=data[1]/1e9,rate=data[0]/sec/1e6,load=meter.mean(sec),delta=load-base.watts;
        JSONObject j=new JSONObject();j.put("group",g.name);j.put("cpus",new JSONArray(g.cpus));j.put("mode",mode);j.put("repeat",rep);
        j.put("seconds",sec);j.put("units",data[0]);j.put("power_source",currentSource);j.put("baseline_stable",base.stable);
        put(j,"rate",rate);put(j,"idle_w",base.watts);put(j,"device_w",load);put(j,"delta_w",delta);
        put(j,"gross_eff",load>0?rate/load:Double.NaN);put(j,"eff",base.stable&&delta>0.15?rate/delta:Double.NaN);
        put(j,"mhz",median(freqs));put(j,"temp_start",before.temp);put(j,"temp_end",after.temp);
        j.put("valid_samples",meter.valid);j.put("total_samples",meter.total);j.put("trace",trace);
        return j;
    }
    static List<Double> collect(List<JSONObject> runs,String key){
        ArrayList<Double> out=new ArrayList<>();for(JSONObject j:runs){double x=number(j,key);if(Double.isFinite(x))out.add(x);}return out;
    }
    JSONObject summarize(Group g,int mode,List<JSONObject> runs)throws JSONException{
        JSONObject j=new JSONObject();j.put("group",g.name);j.put("cpus",new JSONArray(g.cpus));j.put("mode",mode);j.put("repeats",runs.size());
        for(String key:new String[]{"rate","idle_w","device_w","delta_w","gross_eff","eff","mhz","temp_end"}){
            List<Double> a=collect(runs,key);put(j,key,a.size()>=2?median(a):Double.NaN);
        }
        List<Double> rates=collect(runs,"rate"),effs=collect(runs,"eff");
        j.put("valid_eff_repeats",effs.size());
        if(!rates.isEmpty()){put(j,"rate_min",Collections.min(rates));put(j,"rate_max",Collections.max(rates));}
        if(!effs.isEmpty()){put(j,"eff_min",Collections.min(effs));put(j,"eff_max",Collections.max(effs));}
        JSONArray all=new JSONArray();for(JSONObject r:runs)all.put(r);j.put("runs",all);return j;
    }
    void launch(int mode,int seconds,int scope){
        if(running)return;running=true;cancelled=false;resetStop();summaries.clear();liveTrace.clear();
        executor.execute(()->{
            String finalMessage="Finished";
            try{
                selectSource();List<Group> groups=plan(scope);if(groups.isEmpty())throw new Exception("CPU affinity unavailable");
                runOnUiThread(()->refreshDiagnostics());
                List<Integer> modes=new ArrayList<>();if(mode==6)for(int m=2;m<=5;m++)modes.add(m);else modes.add(mode);
                for(int m:modes){for(Group g:groups){
                    if(cancelled)break;
                    ArrayList<JSONObject> runs=new ArrayList<>();
                    for(int rep=1;rep<=3&&!cancelled;rep++){JSONObject j=runOne(g,m,seconds*1000,rep);if(j!=null)runs.add(j);}
                    if(!runs.isEmpty())summaries.add(summarize(g,m,runs));
                }if(cancelled)break;}
                if(cancelled)finalMessage="Stopped";
            }catch(Exception e){requestStop();finalMessage="Stopped: "+e.getMessage();}
            finally{phase=finalMessage;running=false;}
        });
    }
    void export(){try{
        JSONObject j=new JSONObject();j.put("version","0.2.0");j.put("device",Build.MODEL);j.put("soc",Build.VERSION.SDK_INT>=31?Build.SOC_MODEL:Build.HARDWARE);
        j.put("power_source","Battery gauge; incremental device estimate, not CPU rail");j.put("results",new JSONArray(summaries));
        Intent i=new Intent(Intent.ACTION_SEND);i.setType("text/plain");i.putExtra(Intent.EXTRA_TEXT,j.toString(2));startActivity(Intent.createChooser(i,"Export benchmark"));
    }catch(Exception e){phase=e.toString();}}
    @Override protected void onStop(){super.onStop();if(running)stopRun();}
    @Override protected void onDestroy(){cancelled=true;requestStop();executor.shutdown();super.onDestroy();}
}
