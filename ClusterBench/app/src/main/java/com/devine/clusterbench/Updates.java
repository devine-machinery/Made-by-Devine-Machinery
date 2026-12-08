package com.devine.clusterbench;
import java.net.*;
import java.io.*;
import org.json.*;
final class Updates {
 static JSONObject latest()throws Exception{
    HttpURLConnection c=(HttpURLConnection)new URL("https://api.github.com/repos/"+Score.REPO+"/releases?per_page=30").openConnection();
    c.setConnectTimeout(12000);c.setReadTimeout(12000);c.setRequestProperty("Accept","application/vnd.github+json");c.setRequestProperty("User-Agent","ClusterBench/0.5");
    try{if(c.getResponseCode()!=200)throw new IOException("HTTP "+c.getResponseCode());
        ByteArrayOutputStream o=new ByteArrayOutputStream();try(InputStream in=c.getInputStream()){byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1){if(o.size()+n>2000000)throw new IOException("Response too large");o.write(b,0,n);}}
        JSONArray rs=new JSONArray(o.toString("UTF-8"));int best=6;String url="",tag="";
        for(int i=0;i<rs.length();i++){JSONObject rel=rs.getJSONObject(i);String t=rel.optString("tag_name");if(rel.optBoolean("draft")||rel.optBoolean("prerelease")||!t.matches("clusterbench-v[0-9]+\\.[0-9]+\\.[0-9]+"))continue;
          String[] v=t.substring(14).split("\\.");int code=Integer.parseInt(v[0])*1000000+Integer.parseInt(v[1])*1000+Integer.parseInt(v[2]);if(code<=5000||code<=best)continue;
          JSONArray assets=rel.optJSONArray("assets");if(assets==null)continue;for(int z=0;z<assets.length();z++){JSONObject a=assets.getJSONObject(z);String u=a.optString("browser_download_url");if(a.optString("name").equals("ClusterBench-release.apk")&&u.startsWith("https://github.com/"+Score.REPO+"/releases/download/")){best=code;url=u;tag=t;}}
        }
        return new JSONObject().put("url",url).put("message",url.isEmpty()?"Нет более новой опубликованной версии":"Доступно "+tag+" · установка через Android");
    }finally{c.disconnect();}
 }
}
