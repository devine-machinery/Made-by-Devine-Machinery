package com.devine.clusterbench;

import org.json.*;
import java.util.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

final class Score {
    static final String PROTOCOL="suite-v2";
    // Fixed design reference vector, not measured on any actual SoC.
    static final double[] REFERENCE={2884.65435553,3990.55522009,321778.45642768,268260.30809552,94625.06319880,56525.32531356,2.88559653,3.19325676,22.21067515,144.99844240,145781.32837009,883.14997574};
    static final String REPO="devine-machinery/Made-by-Devine-Machinery";
    static double value(JSONObject j,int m){return j.optDouble(Integer.toString(m),Double.NaN);}
    static JSONObject metrics(JSONObject session)throws JSONException{
        JSONObject out=new JSONObject();JSONArray list=session.optJSONArray("results");
        if(list==null||!PROTOCOL.equals(session.optString("protocol")))return out;
        for(int i=0;i<list.length();i++){
            JSONObject row=list.optJSONObject(i);if(row==null)continue;
            int m=row.optInt("mode",-1);if(m<0||m>17)continue;
            boolean latency=m>=6&&m<=9;
            String group=row.optString("group");
            if(latency&&!group.startsWith("Latency CPU "))continue;
            if(!latency&&m!=12&&m!=17&&(!group.equals("All allowed CPUs")||row.optInt("repeats")!=2))continue;
            double v=row.optDouble(latency?"latency_ns":"rate",Double.NaN);
            if(Double.isFinite(v)&&v>0)out.put(Integer.toString(m),v);
        }
        return out;
    }
    static double score(JSONObject metrics){
        if(metrics==null)return Double.NaN;
        double log=0;
        for(int m=0;m<REFERENCE.length;m++){
            double v=value(metrics,m);if(!Double.isFinite(v)||v<=0||v>1e10)return Double.NaN;
            double ratio=m>=6&&m<=9?REFERENCE[m]/v:v/REFERENCE[m];
            if(ratio<1e-5||ratio>1e5)return Double.NaN;
            log+=Math.log(ratio);
        }
        return 1000*Math.exp(log/REFERENCE.length);
    }
    static double section(JSONObject m,int... ids){
        double log=0;for(int i:ids){double v=value(m,i);if(!Double.isFinite(v)||v<=0)return Double.NaN;log+=Math.log(i>=6&&i<=9?REFERENCE[i]/v:v/REFERENCE[i]);}return 1000*Math.exp(log/ids.length);
    }
    static JSONObject subscores(JSONObject m,JSONObject session)throws JSONException{
        JSONObject j=new JSONObject();MainActivity.put(j,"cpu",section(m,0,1,11));MainActivity.put(j,"memory",section(m,2,3,4,5,6,7,8,9));
        MainActivity.put(j,"ai_int8",section(m,10));
        double int4=value(m,14)/40000,fp16=value(m,15)/200000,gemm=value(m,16)/30000;
        MainActivity.put(j,"ai",1000*Math.pow((value(m,10)/REFERENCE[10])*int4*fp16*gemm,.25));
        MainActivity.put(j,"gpu_rt",1000*value(m,12)/160.76326985);
        MainActivity.put(j,"gpu_compute",1000*value(m,17)/100000);
        MainActivity.put(j,"gpu",1000*Math.sqrt((value(m,12)/160.76326985)*(value(m,17)/100000)));
        j.put("experimental_reference","INT4 40000 MMAC/s; FP16 200000 MFMA/s; GEMM 30000 MMAC/s; Vulkan 100000 MFLOP/s; provisional, not measured reference");
        double total=score(m),wh=session.optDouble("suite_wh",Double.NaN),elapsed=session.optDouble("elapsed_s",Double.NaN);
        MainActivity.put(j,"efficiency",wh>0&&elapsed>0?total/(wh*3600/elapsed):Double.NaN);return j;
    }
    static JSONObject publicPayload(JSONObject session)throws JSONException{
        if(!"0.5.0".equals(session.optString("version"))||!PROTOCOL.equals(session.optString("protocol"))||!"Finished".equals(session.optString("status"))||session.optBoolean("imported")||session.optInt("completed")!=session.optInt("planned")||session.optInt("failed")!=0)return null;
        JSONObject metrics=metrics(session);double score=score(metrics);if(!Double.isFinite(score))return null;
        JSONObject out=new JSONObject();out.put("protocol",PROTOCOL);out.put("version","0.5.0");
        out.put("device",clean(session.optString("device")));out.put("soc",clean(session.optString("soc")));
        out.put("firmware",clean(session.optString("firmware","Unknown")));out.put("metrics",metrics);out.put("score",score);return out;
    }
    static String clean(String s){s=s.replaceAll("[^A-Za-z0-9 ._()+/-]","").trim();return s.substring(0,Math.min(s.length(),60));}
    static List<JSONObject> fetchRanking()throws Exception{
        String query=URLEncoder.encode("repo:"+REPO+" is:issue in:title \"ClusterBench v2\"","UTF-8");
        URL url=new URL("https://api.github.com/search/issues?q="+query+"&sort=created&order=desc&per_page=100");
        HttpURLConnection conn=(HttpURLConnection)url.openConnection();
        conn.setConnectTimeout(12000);conn.setReadTimeout(12000);conn.setRequestProperty("Accept","application/vnd.github+json");conn.setRequestProperty("User-Agent","Devine-ClusterBench/0.5.0");
        try{
            int status=conn.getResponseCode();if(status!=200)throw new IOException("HTTP "+status);
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            try(InputStream in=conn.getInputStream()){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){if(data.size()+n>4000000)throw new IOException("Response too large");data.write(b,0,n);}}
            JSONObject root=new JSONObject(data.toString("UTF-8"));JSONArray items=root.optJSONArray("items");
            Map<String,JSONObject> unique=new HashMap<>();
            if(items!=null)for(int i=0;i<items.length();i++)try{
                JSONObject issue=items.getJSONObject(i);
                if(!issue.optString("title").startsWith("[ClusterBench v2] ")||issue.has("pull_request"))continue;
                String body=issue.optString("body");int start=body.indexOf("```json\n"),end=body.indexOf("```",start+8);
                if(start<0||end<=start||end-start>10000)continue;
                JSONObject p=new JSONObject(body.substring(start+8,end).trim());
                if(!PROTOCOL.equals(p.optString("protocol"))||!"0.5.0".equals(p.optString("version")))continue;
                double s=score(p.optJSONObject("metrics"));if(!Double.isFinite(s))continue;
                String account=clean(issue.optJSONObject("user")==null?"":issue.getJSONObject("user").optString("login"));
                String device=clean(p.optString("device")),soc=clean(p.optString("soc"));
                if(device.isEmpty()||soc.isEmpty()||account.isEmpty())continue;
                JSONObject row=new JSONObject();row.put("score",s);row.put("device",device);row.put("soc",soc);row.put("author",account);row.put("firmware",clean(p.optString("firmware","Unknown")));
                row.put("issue",issue.optInt("number"));row.put("url","https://github.com/"+REPO+"/issues/"+issue.optInt("number"));
                String key=account+"/"+device+"/"+soc+"/"+row.optString("firmware");JSONObject old=unique.get(key);
                if(old==null||s>old.optDouble("score"))unique.put(key,row);
            }catch(Exception ignored){}
            List<JSONObject> rows=new ArrayList<>(unique.values());rows.sort((a,b)->Double.compare(b.optDouble("score"),a.optDouble("score")));return rows;
        }finally{conn.disconnect();}
    }
}
