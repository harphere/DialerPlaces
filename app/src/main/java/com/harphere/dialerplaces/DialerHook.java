package com.harphere.dialerplaces;

import android.Manifest;
import android.content.Context;
import android.content.CursorLoader;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.TextView;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONArray;
import org.json.JSONObject;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class DialerHook implements IXposedHookLoadPackage {
    private static final Uri BRIDGE=Uri.parse("content://com.harphere.dialerplaces.search");
    private static final Uri LEGACY=Uri.parse("content://com.android.dialer.lookup/nearby");
    private static final String[] COLS={"_id","data2","data3","data1","display_name","photo_id","photo_thumb_uri","lookup","carrier_presence","contact_id","mimetype","sort_key","dialerplaces_place_id"};
    private static final String BASE="com.android.dialer.searchfragment.nearbyplaces.";
    private volatile boolean installed=false;
    private final AtomicLong legacyGeneration=new AtomicLong();
    private static final String[] LEGACY_COLS={"_id","data2","data3","data1","contact_id","lookup","photo_id","display_name","photo_thumb_uri","carrier_presence"};
    private static void log(String s){XposedBridge.log("DialerPlaces: "+s);android.util.Log.i("DialerPlaces",s);}
    private static Bundle status(Context c){
        try{
            Bundle b=c.getContentResolver().call(BRIDGE,"status",null,null);
            if(b==null)log("Bridge status: null");
            else log("Bridge status: enabled="+b.getBoolean("enabled")+" prefix="+b.getBoolean("prefix"));
            return b;
        }catch(Throwable e){log("Bridge status failure: "+e.getClass().getSimpleName());return null;}
    }
    private static boolean enabled(Context c){
        Bundle b=status(c);
        return b!=null && b.getBoolean("enabled") && Settings.System.getInt(c.getContentResolver(),"enable_forward_lookup",1)!=0;
    }
    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp){
        if(!"com.android.dialer".equals(lp.packageName)||!lp.packageName.equals(lp.processName))return;
        try{
            ClassLoader cl=lp.classLoader;
            Class<?> extender=XposedHelpers.findClass("com.android.dialer.binary.aosp.AospDialerApplication$1",cl);
            Class<?> loaderClass=XposedHelpers.findClass(BASE+"NearbyPlacesCursorLoader",cl);
            Class<?> wrapper=XposedHelpers.findClass(BASE+"NearbyPlacesCursor",cl);
            Class<?> fragment=XposedHelpers.findClass("com.android.dialer.searchfragment.list.NewSearchFragment",cl);
            Class<?> callType=XposedHelpers.findClass("com.android.dialer.callintent.CallInitiationType$Type",cl);
            Class<?> legacyProvider=XposedHelpers.findClass("com.android.dialer.lookup.LookupProvider",cl);
            Class<?> builder=XposedHelpers.findClass("com.android.dialer.lookup.ContactBuilder",cl);
            Class<?> names=XposedHelpers.findClass("com.android.dialer.lookup.ContactBuilder$Name",cl);
            Class<?> numbers=XposedHelpers.findClass("com.android.dialer.lookup.ContactBuilder$PhoneNumber",cl);
            Method concrete=null;
            for(Method m:loaderClass.getDeclaredMethods())
                if(m.getName().equals("loadInBackground")&&m.getParameterCount()==0&&m.getReturnType()==Cursor.class)concrete=m;
            if(concrete==null)throw new NoSuchMethodException("Cursor loadInBackground");
            // Install the loading hook before making the disabled feature visible.
            XposedBridge.hookMethod(concrete,new XC_MethodHook(){
                @Override protected void beforeHookedMethod(MethodHookParam p){
                    if(!installed)return;
                    log("Nearby loader entered");
                    CursorLoader loader=(CursorLoader)p.thisObject;
                    MatrixCursor rows=new MatrixCursor(COLS);
                    try{
                        Context c=loader.getContext();
                        long dir=XposedHelpers.getLongField(loader,"directoryId");
                        // The directory list can be empty on contact-only devices.
                        if(dir==Long.MAX_VALUE)dir=2L;
                        Bundle st=status(c);
                        boolean active=st!=null&&st.getBoolean("enabled")&&Settings.System.getInt(c.getContentResolver(),"enable_forward_lookup",1)!=0;
                        Uri uri=loader.getUri();
                        String q=uri==null?"":uri.getLastPathSegment();
                        boolean eligible=active&&q!=null&&queryAllowed(q,st.getBoolean("prefix",true));
                        log("Loader gate: active="+active+" eligible="+eligible);
                        if(eligible){
                            Thread.sleep(650);
                            if(!loader.isLoadInBackgroundCanceled()){
                                Location loc=location(c);
                                if(loc==null)log("No recent location; enable device location and open Maps briefly");
                                else if(!loader.isLoadInBackgroundCanceled()){
                                    log("Location available; calling search service");
                                    Bundle args=new Bundle();args.putString("query",q);
                                    args.putDouble("lat",loc.getLatitude());args.putDouble("lon",loc.getLongitude());
                                    Bundle result=c.getContentResolver().call(BRIDGE,"search",null,args);
                                    if(result==null)log("Search service returned null");
                                    if(result!=null){
                                        String state=result.getString("status","unknown");
                                        if("ok".equals(state)&&!loader.isLoadInBackgroundCanceled()){
                                            JSONArray json=new JSONArray(result.getString("rows","[]"));
                                            for(int i=0;i<json.length()&&i<3;i++){
                                                JSONObject r=json.getJSONObject(i);
                                                String name=r.getString("name"),phone=r.getString("phone"),address=r.optString("address","");
                                                String lookup=lookupFragment(builder,names,numbers,name,phone);
                                                rows.addRow(new Object[]{i+1L,0,"Google Maps · "+address,phone,name,0L,null,lookup,0,i+1L,"vnd.android.cursor.item/phone_v2",name,r.optString("placeId","")});
                                            }
                                            log("Nearby results: "+rows.getCount());
                                        }else if(!"ok".equals(state))log("Search status: "+state);
                                    }
                                }
                            }
                        }
                        p.setResult(XposedHelpers.callStaticMethod(wrapper,"newInstance",c,rows,dir));
                    }catch(Throwable t){
                        rows.close();
                        // Returning null is supported by the stock loader. Avoid falling back to the obsolete service.
                        p.setResult(null);log("Loader failure: "+t.getClass().getSimpleName());
                    }
                }
            });
            XposedHelpers.findAndHookMethod(extender,"getContentUri",new XC_MethodHook(){
                @Override protected void afterHookedMethod(MethodHookParam p){if(installed)p.setResult(LEGACY);}
            });
            XposedHelpers.findAndHookMethod(extender,"isEnabled",Context.class,new XC_MethodHook(){
                @Override protected void afterHookedMethod(MethodHookParam p){if(installed)p.setResult(enabled((Context)p.args[0]));}
            });
            // Direct loader URI hook avoids relying on a tiny extender getter that ART may inline.
            XposedHelpers.findAndHookMethod(loaderClass,"getContentUri",Context.class,String.class,new XC_MethodHook(){
                @Override protected void beforeHookedMethod(MethodHookParam p){
                    if(installed){String q=(String)p.args[1];p.setResult(LEGACY.buildUpon().appendPath(q==null?"":q).appendQueryParameter("limit","3").build());log("Nearby loader URI set");}
                }
            });
            // Alternate trigger: the original method checks *fine* permission only and may inline isEnabled().
            // Use actual OS-granted fine OR coarse location; do not alter Android permissions.
            // The normal contact search, directories, and loader/cursor delivery remain native.
            XposedHelpers.findAndHookMethod(fragment,"loadNearbyPlacesCursor",new XC_MethodHook(){
                @Override protected void beforeHookedMethod(MethodHookParam p){ schedule(p, false); }
            });
            // Fallback for an inlined native loadNearbyPlacesCursor call from setQuery.
            XposedHelpers.findAndHookMethod(fragment,"setQuery",String.class,callType,new XC_MethodHook(){
                @Override protected void afterHookedMethod(MethodHookParam p){ schedule(p, true); }
            });
            XposedHelpers.findAndHookMethod(fragment,"onCreateLoader",int.class,Bundle.class,new XC_MethodHook(){
                @Override protected void afterHookedMethod(MethodHookParam p){if(installed&&((Integer)p.args[0])==1)log("Native nearby loader created");}
            });
            // Older DialtactsActivity/RegularSearchFragment uses this provider directly.
            // The newer loader calls the isolated bridge itself, not this provider, so it
            // never needs the legacy cursor format.
            XposedHelpers.findAndHookMethod(legacyProvider,"query",Uri.class,String[].class,String.class,String[].class,String.class,new XC_MethodHook(){
                @Override protected void beforeHookedMethod(MethodHookParam p){
                    if(!installed)return;
                    Uri u=(Uri)p.args[0];
                    if(u==null||!LEGACY.getAuthority().equals(u.getAuthority())||u.getPathSegments().isEmpty()||!"nearby".equals(u.getPathSegments().get(0)))return;
                    log("Legacy nearby provider query");
                    Context c=(Context)XposedHelpers.callMethod(p.thisObject,"getContext");
                    if(c==null)return;
                    Bundle st=status(c);
                    if(st==null||!st.getBoolean("enabled")||Settings.System.getInt(c.getContentResolver(),"enable_forward_lookup",1)==0)return;
                    String[] columns=LEGACY_COLS;
                    try{
                        Class<?> projectionClass=XposedHelpers.findClass("com.android.contacts.common.list.PhoneNumberListAdapter$PhoneQuery",cl);
                        columns=(String[])XposedHelpers.getStaticObjectField(projectionClass,"PROJECTION_PRIMARY");
                    }catch(Throwable ignored){log("Using verified legacy projection fallback");}
                    // Append module-only metadata. Existing Dialer projection indices stay unchanged.
                    columns=java.util.Arrays.copyOf(columns,columns.length+1);
                    columns[columns.length-1]="dialerplaces_place_id";
                    MatrixCursor rows=new MatrixCursor(columns);
                    // Never fall through into the discontinued Google endpoint when our module is enabled.
                    p.setResult(rows);
                    long generation=legacyGeneration.incrementAndGet();
                    try{
                        String q=u.getPathSegments().size()>1?u.getLastPathSegment():"";
                        boolean eligible=q!=null&&queryAllowed(q,st.getBoolean("prefix",true));
                        log("Legacy query gate: eligible="+eligible);
                        if(!eligible)return;
                        if(Looper.myLooper()==Looper.getMainLooper()){log("Legacy query unexpectedly on main thread; skipping");return;}
                        Thread.sleep(650);
                        if(generation!=legacyGeneration.get())return;
                        Location loc=location(c);
                        if(loc==null){log("Legacy query: no recent location");return;}
                        if(generation!=legacyGeneration.get())return;
                        Bundle args=new Bundle();args.putString("query",q);args.putDouble("lat",loc.getLatitude());args.putDouble("lon",loc.getLongitude());
                        log("Legacy query: location available; calling search service");
                        Bundle result=c.getContentResolver().call(BRIDGE,"search",null,args);
                        // In-flight requests may cause a rate refusal. Retry only that refusal,
                        // which has not consumed a request, and only if the query is still current.
                        for(int attempt=0;result!=null&&"rate".equals(result.getString("status"))&&attempt<5;attempt++){
                            Thread.sleep(1000);
                            if(generation!=legacyGeneration.get())return;
                            result=c.getContentResolver().call(BRIDGE,"search",null,args);
                        }
                        if(generation!=legacyGeneration.get())return;
                        if(result==null){log("Legacy search service returned null");return;}
                        String state=result.getString("status","unknown");
                        if(!"ok".equals(state)){log("Legacy search status: "+state);return;}
                        JSONArray json=new JSONArray(result.getString("rows","[]"));
                        int limit=3;
                        try{String raw=u.getQueryParameter("limit");if(raw!=null&&Integer.parseInt(raw)>0)limit=Math.min(3,Integer.parseInt(raw));}catch(NumberFormatException ignored){}
                        for(int i=0;i<json.length()&&i<limit;i++){
                            JSONObject row=json.getJSONObject(i);
                            String name=row.getString("name"),phone=row.getString("phone"),address=row.optString("address","");
                            String lookup=lookupFragment(builder,names,numbers,name,phone);
                            Object[] data=new Object[columns.length];
                            for(int k=0;k<columns.length;k++){
                                switch(columns[k]){
                                    case "_id":case "contact_id":data[k]=i+1L;break;
                                    case "data2":case "carrier_presence":data[k]=0;break;
                                    case "data3":data[k]="Google Maps · "+address;break;
                                    case "data1":data[k]=phone;break;
                                    case "display_name":case "display_name_alt":case "sort_key":data[k]=name;break;
                                    case "lookup":data[k]=lookup;break;
                                    case "photo_id":data[k]=0L;break;
                                    case "mimetype":data[k]="vnd.android.cursor.item/phone_v2";break;
                                    case "dialerplaces_place_id":data[k]=row.optString("placeId","");break;
                                    default:data[k]=null;
                                }
                            }
                            rows.addRow(data);
                        }
                        log("Legacy nearby results: "+rows.getCount());
                    }catch(Throwable e){log("Legacy query failure: "+e.getClass().getSimpleName());}
                }
            });
            installed=true;log("Hooks installed (AOSP Dialer 19.0)");
            // Optional UI enhancement: independent failure must never disable working search.
            try{MapsAction.install(cl);log("Maps action hooks installed");}
            catch(Throwable t){log("Maps action hook failure: "+t.getClass().getSimpleName());}
        }catch(Throwable t){installed=false;log("Unsupported build or hook failure: "+t.getClass().getSimpleName());}
    }
    private void schedule(XC_MethodHook.MethodHookParam p,boolean fallback){
        if(!installed)return;
        try{
            Object f=p.thisObject;
            Context c=(Context)XposedHelpers.callMethod(f,"getContext");
            if(c==null)return;
            if(XposedHelpers.getObjectField(f,"adapter")==null)return;
            boolean fine=c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;
            boolean coarse=c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED;
            Bundle b=status(c);
            int forward=Settings.System.getInt(c.getContentResolver(),"enable_forward_lookup",1);
            log((fallback?"Query fallback":"Search trigger")+": fine="+fine+" coarse="+coarse+" forward="+forward);
            if(b==null||!b.getBoolean("enabled")||forward==0||(!fine&&!coarse))return;
            String q=(String)XposedHelpers.getObjectField(f,"query");
            Runnable run=(Runnable)XposedHelpers.getObjectField(f,"loadNearbyPlacesRunnable");
            if(run==null)return;
            Handler h=(Handler)XposedHelpers.callStaticMethod(XposedHelpers.findClass("com.android.dialer.common.concurrent.ThreadUtil",f.getClass().getClassLoader()),"getUiThreadHandler");
            h.removeCallbacks(run);
            boolean eligible=q!=null&&queryAllowed(q,b.getBoolean("prefix",true));
            // Even an ineligible query restarts the loader to clear old rows; it does not send a request.
            h.postDelayed(run,eligible?450:0);
            log("Native nearby loader scheduled; eligible="+eligible);
            if(!fallback)p.setResult(null);
        }catch(Throwable e){log("Search trigger failure: "+e.getClass().getSimpleName());}
    }
    static boolean queryAllowed(String q,boolean prefix){
        if(prefix&&!q.regionMatches(true,0,"places:",0,7))return false;
        String s=q.regionMatches(true,0,"places:",0,7)?q.substring(7).trim():q.trim();
        return s.length()>=3&&s.length()<=80&&s.matches("(?s).*\\p{L}.*");
    }
    private static String lookupFragment(Class<?> builder,Class<?> names,Class<?> numbers,String name,String phone){
        try{
            int directoryType=XposedHelpers.getStaticIntField(builder,"FORWARD_LOOKUP");
            Object b=XposedHelpers.newInstance(builder,directoryType,phone,phone);
            XposedHelpers.callMethod(b,"setName",XposedHelpers.callStaticMethod(names,"createDisplayName",name));
            XposedHelpers.callMethod(b,"addPhoneNumber",XposedHelpers.callStaticMethod(numbers,"createMainNumber",phone));
            XposedHelpers.callMethod(b,"setIsBusiness",true);
            Object info=XposedHelpers.callMethod(b,"build");
            Uri u=(Uri)XposedHelpers.getObjectField(info,"lookupUri");
            if(u!=null&&u.getEncodedFragment()!=null)return u.getEncodedFragment();
        }catch(Throwable e){log("Encoded contact unavailable: "+e.getClass().getSimpleName());}
        // Minimal encoded contact without storing a contact in the user's address book.
        try{
            JSONObject content=new JSONObject().put("vnd.android.cursor.item/name",new JSONObject().put("data1",name))
                .put("vnd.android.cursor.item/phone_v2",new JSONObject().put("data1",phone).put("data2",0));
            return Uri.encode(new JSONObject().put("display_name",name).put("display_name_source",30).put("vnd.android.cursor.item/contact",content).toString());
        }catch(Exception ignored){return "";}
    }
    private static Location location(Context c){
        if(c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED&&
           c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED)return null;
        LocationManager lm=c.getSystemService(LocationManager.class);
        if(lm==null||!lm.isLocationEnabled())return null;
        Location best=null;
        for(String provider:lm.getProviders(true)){
            try{
                Location l=lm.getLastKnownLocation(provider);
                if(l!=null&&(best==null||l.getElapsedRealtimeNanos()>best.getElapsedRealtimeNanos()))best=l;
            }catch(Exception ignored){}
        }
        if(best!=null&&SystemClock.elapsedRealtimeNanos()-best.getElapsedRealtimeNanos()<TimeUnit.MINUTES.toNanos(15))return best;
        if(android.os.Build.VERSION.SDK_INT>=30){
            CancellationSignal cancel=new CancellationSignal();
            try{
                String provider=lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)?LocationManager.NETWORK_PROVIDER:LocationManager.GPS_PROVIDER;
                CountDownLatch latch=new CountDownLatch(1);AtomicReference<Location> ref=new AtomicReference<>();
                lm.getCurrentLocation(provider,cancel,Runnable::run,l->{ref.set(l);latch.countDown();});
                latch.await(3,TimeUnit.SECONDS);return ref.get();
            }catch(Exception ignored){return null;}finally{cancel.cancel();}
        }
        return null;
    }
}
