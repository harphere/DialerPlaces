package com.harphere.dialerplaces;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.SystemClock;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

public final class SearchProvider extends ContentProvider {
    private long lastRequest = -10000;
    private boolean busy;
    @Override public boolean onCreate(){return true;}
    private boolean allowed() {
        Context c=getContext();
        int uid=Binder.getCallingUid();
        if(uid==android.os.Process.myUid()) return true;
        // Reject shared UIDs, except those containing only the target Dialer.
        String[] names=c.getPackageManager().getPackagesForUid(uid);
        return names!=null && names.length==1 && "com.android.dialer".equals(names[0]);
    }
    private Bundle result(String status){ Bundle b=new Bundle();b.putString("status",status);return b; }
    @Override public Bundle call(String method,String arg,Bundle extras){
        if(!allowed()){android.util.Log.w("DialerPlaces","Bridge caller rejected");throw new SecurityException("Caller is not the Dialer");}
        Context c=getContext();
        if("status".equals(method)){
            Bundle b=result("ok"); b.putBoolean("enabled",Config.enabled(c)); b.putBoolean("prefix",Config.prefs(c).getBoolean("prefix",true));return b;
        }
        boolean test="test".equals(method)&&Binder.getCallingUid()==android.os.Process.myUid();
        if((!"search".equals(method)&&!test) || !Config.enabled(c) || extras==null) return result("disabled");
        String query=extras.getString("query","");
        boolean prefix=Config.prefs(c).getBoolean("prefix",true);
        if(!test && prefix && !query.regionMatches(true,0,"places:",0,7)) return result("prefix");
        if(query.regionMatches(true,0,"places:",0,7)) query=query.substring(7).trim();
        if(query.length()<3 || query.length()>80 || !query.matches("(?s).*\\p{L}.*")) return result("skipped");
        double lat=extras.getDouble("lat",Double.NaN),lon=extras.getDouble("lon",Double.NaN);
        if(!test&&(!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180)) return result("location");
        synchronized(this){
            if(busy || SystemClock.elapsedRealtime()-lastRequest<1500) return result("rate");
            busy=true; lastRequest=SystemClock.elapsedRealtime();
        }
        HttpURLConnection conn=null;
        try {
            String key=Config.secret(c);
            if(key.isEmpty()) return result("missing key");
            if(!Config.reserve(c)) return result("quota");
            JSONObject payload=new JSONObject().put("textQuery",query).put("pageSize",5);
            if(!test){
                JSONObject circle=new JSONObject().put("center",new JSONObject().put("latitude",lat).put("longitude",lon)).put("radius",10000.0);
                payload.put("locationBias",new JSONObject().put("circle",circle));
            }
            conn=(HttpURLConnection)new URL("https://places.googleapis.com/v1/places:searchText").openConnection();
            conn.setConnectTimeout(5000);conn.setReadTimeout(5500);conn.setRequestMethod("POST");conn.setDoOutput(true);conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Content-Type","application/json");
            conn.setRequestProperty("X-Goog-Api-Key",key);
            conn.setRequestProperty("X-Android-Package",c.getPackageName());
            conn.setRequestProperty("X-Android-Cert",Config.fingerprint(c));
            conn.setRequestProperty("X-Goog-FieldMask","places.id,places.displayName,places.formattedAddress,places.internationalPhoneNumber,places.nationalPhoneNumber,places.attributions");
            try(java.io.OutputStream out=conn.getOutputStream()){ out.write(payload.toString().getBytes(StandardCharsets.UTF_8)); }
            int code=conn.getResponseCode();
            android.util.Log.i("DialerPlaces","Places HTTP status: "+code);
            if(code!=200) return result("HTTP "+code);
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            try(InputStream in=conn.getInputStream()){
                byte[] buf=new byte[4096];int n;
                while((n=in.read(buf))!=-1){if(data.size()+n>262144)return result("response too large");data.write(buf,0,n);}
            }
            JSONArray places=new JSONObject(data.toString("UTF-8")).optJSONArray("places"), rows=new JSONArray();
            if(places!=null) for(int i=0;i<places.length() && rows.length()<3;i++){
                JSONObject p=places.optJSONObject(i);
                if(p==null)continue;
                JSONObject dn=p.optJSONObject("displayName");
                String name=dn==null?"":dn.optString("text","");
                String phone=p.optString("internationalPhoneNumber",p.optString("nationalPhoneNumber","")).trim();
                // Only permit ordinary telephone numbers; never dial service or USSD strings.
                if(name.isEmpty() || !phone.matches("[+0-9(). -]{5,40}") || phone.replaceAll("[^0-9]","").length()<7)continue;
                String address=p.optString("formattedAddress","");
                JSONArray attributions=p.optJSONArray("attributions");
                // No third-party attribution links in the compact native row; skip such results.
                if(attributions!=null && attributions.length()>0)continue;
                rows.put(new JSONObject().put("name",name).put("phone",phone).put("address",address).put("placeId",p.optString("id","")));
            }
            Bundle b=result("ok");b.putString("rows",rows.toString());b.putInt("count",rows.length());b.putInt("rawCount",places==null?0:places.length());return b;
        }catch(Exception e){return result("network or configuration error");}
        finally{if(conn!=null)conn.disconnect();synchronized(this){busy=false;}}
    }
    @Override public Cursor query(Uri u,String[] p,String s,String[] a,String o){throw new UnsupportedOperationException();}
    @Override public String getType(Uri u){return null;}
    @Override public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    @Override public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
    @Override public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
}
