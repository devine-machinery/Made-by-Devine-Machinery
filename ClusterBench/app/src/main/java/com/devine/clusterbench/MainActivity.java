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

public class MainActivity extends Activity {
    static { System.loadLibrary("clusterbench"); }
    static native int[] allowedCpus();
    static native long[] runNative(int[] cpus,int ms,int mode);
    static native void requestStop();
    static native void resetStop();
    final ExecutorService executor=Executors.newSingleThreadExecutor();
    volatile boolean cancelled=false, running=false;
    BatteryManager battery; PowerManager power;
    LinearLayout root, results; TextView status; Button start, stop, share;
    Spinner workload,duration;
    final JSONArray records=new JSONArray();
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
    int dp(int x){return Math.round(x*getResources().getDisplayMetrics().density);}
    TextView text(String s,int size,int color){TextView t=new TextView(this);t.setText(s);t.setTextColor(color);t.setTextSize(size);return t;}
    GradientDrawable bg(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    LinearLayout panel(){LinearLayout l=new LinearLayout(this);l.setOrientation(1);l.setPadding(dp(16),dp(14),dp(16),dp(14));l.setBackground(bg(CARD,20));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.setMargins(0,dp(9),0,dp(5));l.setLayoutParams(p);return l;}
    Button button(String s){Button b=new Button(this);b.setText(s);b.setAllCaps(false);return b;}
    Spinner selector(String... choices){Spinner s=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,choices);s.setAdapter(a);return s;}
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        battery=getSystemService(BatteryManager.class);power=getSystemService(PowerManager.class);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(BG);root=new LinearLayout(this);root.setOrientation(1);root.setPadding(dp(20),dp(16),dp(20),dp(24));scroll.addView(root);
        if(Build.VERSION.SDK_INT>=35)root.setOnApplyWindowInsetsListener((v,i)->{android.graphics.Insets bars=i.getInsets(WindowInsets.Type.systemBars());v.setPadding(dp(20),bars.top+dp(16),dp(20),bars.bottom+dp(24));return i;});
        setContentView(scroll);
        root.addView(text("DEVINE / PERFORMANCE LAB",12,ACCENT));
        TextView title=text("ClusterBench",34,INK);title.setTypeface(null,Typeface.BOLD);root.addView(title);
        root.addView(text(Build.MANUFACTURER+" "+Build.MODEL+"  •  "+(Build.VERSION.SDK_INT>=31?Build.SOC_MODEL:Build.HARDWARE),14,MUTED));
        LinearLayout info=panel();info.addView(text("CPU topology",20,INK));
        for(Group g:groups())info.addView(text(g.name+"  "+Arrays.toString(g.cpus),14,MUTED));
        root.addView(info);
        LinearLayout settings=panel();settings.addView(text("Benchmark settings",20,INK));
        workload=selector("INT64 · 4 integer chains","FP32 · 4 NEON FMA vectors");settings.addView(workload);
        duration=selector("10 seconds","20 seconds","30 seconds");settings.addView(duration);settings.addView(text("5 s idle before each test; one worker per selected CPU. Unplug charger. Keep brightness fixed.",13,MUTED));root.addView(settings);
        start=button("Run cluster suite");stop=button("Stop");share=button("Export JSON");stop.setEnabled(false);share.setEnabled(false);
        root.addView(start);root.addView(stop);root.addView(share);
        status=text("Ready · Battery-level power estimate",14,ACCENT);root.addView(status);
        results=new LinearLayout(this);results.setOrientation(1);root.addView(results);
        start.setOnClickListener(v->launch());stop.setOnClickListener(v->{cancelled=true;requestStop();status.setText("Stopping…");});share.setOnClickListener(v->export());
    }
    Intent state(){return registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));}
    static class Sample {
        double watts,temp; boolean plugged;
        Sample(double w,double t,boolean p){watts=w;temp=t;plugged=p;}
    }
    Sample sample(){
        Intent s=state();if(s==null)return new Sample(Double.NaN,Double.NaN,false);
        boolean plugged=s.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0;
        int ua=battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        int mv=s.getIntExtra(BatteryManager.EXTRA_VOLTAGE,0);
        int temp=s.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE);
        double w=!plugged&&ua<0&&ua!=Integer.MIN_VALUE&&mv>0?(-((double)ua))*mv/1e9:Double.NaN;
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
    Meter idle(int ms)throws Exception {
        Meter m=new Meter();long end=SystemClock.elapsedRealtimeNanos()+ms*1000000L;
        while(!cancelled&&SystemClock.elapsedRealtimeNanos()<end){Sample s=sample();if(unsafe(s))throw new Exception("Charging or thermal limit");m.add(s,SystemClock.elapsedRealtimeNanos());Thread.sleep(250);}
        return m;
    }
    void launch(){
        if(running)return;running=true;cancelled=false;resetStop();while(records.length()>0)records.remove(records.length()-1);results.removeAllViews();
        start.setEnabled(false);stop.setEnabled(true);share.setEnabled(false);
        int mode=workload.getSelectedItemPosition(),ms=(duration.getSelectedItemPosition()+1)*10000;
        workload.setEnabled(false);duration.setEnabled(false);
        executor.execute(()->{
            String finalMessage="Finished";
            try {
                List<Group> plan=groups();if(plan.isEmpty())throw new Exception("CPU affinity unavailable");
                for(Group group:plan){
                    if(cancelled)break;
                    runOnUiThread(()->status.setText("Idle baseline · "+group.name));
                    double baseline=idle(5000).mean(5);if(cancelled)break;
                    Sample before=sample();if(unsafe(before))throw new Exception("Charging or thermal limit");
                    runOnUiThread(()->status.setText("Computing · "+group.name));
                    FutureTask<long[]> task=new FutureTask<>(()->runNative(group.cpus,ms,mode));
                    Thread worker=new Thread(task,"native-launcher");
                    Meter meter=new Meter();meter.add(before,SystemClock.elapsedRealtimeNanos());worker.start();
                    boolean invalid=false;
                    while(!task.isDone()){
                        Thread.sleep(250);
                        Sample s=sample();meter.add(s,SystemClock.elapsedRealtimeNanos());
                        if(unsafe(s)){invalid=true;requestStop();}
                        if(cancelled)requestStop();
                    }
                    long[] data=task.get();Sample after=sample();
                    if(invalid||unsafe(after))throw new Exception("Charging or thermal limit; current run discarded");
                    if(cancelled||data[3]!=0)break;
                    if(data[2]!=0||data[1]<=0||data[0]<=0) {
                        runOnUiThread(()->addError(group.name,"CPU affinity or worker failed; result discarded"));continue;
                    }
                    double sec=data[1]/1e9, rate=data[0]/sec/1e6;
                    double load=meter.mean(sec),delta=load-baseline;
                    double gross=load>0?rate/load:Double.NaN, net=delta>0.15?rate/delta:Double.NaN;
                    JSONObject j=new JSONObject();j.put("group",group.name);j.put("cpus",new JSONArray(group.cpus));j.put("workload",mode==0?"int64":"fp32_neon");
                    j.put("work_units",data[0]);j.put("seconds",sec);j.put("million_units_per_second",rate);
                    put(j,"idle_w",baseline);put(j,"device_w",load);put(j,"delta_w",delta);put(j,"gross_munits_per_j",gross);put(j,"incremental_munits_per_j",net);
                    put(j,"temp_start_c",before.temp);put(j,"temp_end_c",after.temp);j.put("valid_power_samples",meter.valid);j.put("total_power_samples",meter.total);
                    runOnUiThread(()->{records.put(j);addResult(group,rate,baseline,load,delta,gross,net,after.temp);});
                }
                if(cancelled)finalMessage="Stopped";
            }catch(Exception e){finalMessage="Stopped: "+e.getMessage();}finally{
                running=false;String message=finalMessage;runOnUiThread(()->{status.setText(message);start.setEnabled(true);stop.setEnabled(false);share.setEnabled(records.length()>0);workload.setEnabled(true);duration.setEnabled(true);});
            }
        });
    }
    static void put(JSONObject j,String key,double v)throws JSONException{j.put(key,Double.isFinite(v)?v:JSONObject.NULL);}
    void addError(String label,String message){LinearLayout p=panel();p.addView(text(label,18,INK));p.addView(text(message,14,0xffffb4a9));results.addView(p);}
    void addResult(Group group,double rate,double idle,double load,double delta,double gross,double net,double temp){
        LinearLayout p=panel();p.addView(text(group.name,17,INK));p.addView(text(fmt(net)+" Munit/J · incremental",26,ACCENT));
        p.addView(text("Throughput: "+fmt(rate)+" Munit/s\nPer core: "+fmt(rate/group.cpus.length)+" Munit/s\nDevice: "+fmt(load)+" W · Idle: "+fmt(idle)+" W\nIncrement: "+fmt(delta)+" W\nDevice efficiency: "+fmt(gross)+" Munit/J\nBattery: "+fmt(temp)+" °C",14,MUTED));results.addView(p);
    }
    void export(){try{JSONObject j=new JSONObject();j.put("version","0.1.0");j.put("device",Build.MODEL);j.put("soc",Build.VERSION.SDK_INT>=31?Build.SOC_MODEL:Build.HARDWARE);j.put("power_source","BatteryManager, estimated incremental device power, not CPU rail");j.put("results",records);Intent i=new Intent(Intent.ACTION_SEND);i.setType("text/plain");i.putExtra(Intent.EXTRA_TEXT,j.toString(2));startActivity(Intent.createChooser(i,"Export benchmark"));}catch(Exception e){status.setText(e.toString());}}
    @Override protected void onStop(){super.onStop();if(running){cancelled=true;requestStop();}}
    @Override protected void onDestroy(){cancelled=true;requestStop();executor.shutdown();super.onDestroy();}
}
