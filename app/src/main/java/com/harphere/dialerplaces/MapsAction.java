package com.harphere.dialerplaces;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ListView;
import android.widget.Toast;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** Adds an explicit, user-initiated map action without modifying normal tap-to-call. */
final class MapsAction {
    private static final String PLACE_ID="dialerplaces_place_id";
    private static final String ATTRIBUTION="Google Maps · ";
    private static final String MAPS_PACKAGE="com.google.android.apps.maps";

    static void install(ClassLoader cl){
        // The user's Dialer is confirmed to use the legacy search implementation.
        Class<?> regular=XposedHelpers.findClass("com.android.dialer.app.list.RegularSearchFragment",cl);
        XposedHelpers.findAndHookMethod(regular,"onCreateView",LayoutInflater.class,ViewGroup.class,new XC_MethodHook(){
            @Override protected void afterHookedMethod(MethodHookParam p){
                try{
                    ListView list=(ListView)XposedHelpers.callMethod(p.thisObject,"getListView");
                    if(list==null)return;
                    AdapterView.OnItemLongClickListener previous=list.getOnItemLongClickListener();
                    if(previous instanceof BusinessLongClick)return;
                    list.setOnItemLongClickListener(new BusinessLongClick(previous));
                }catch(Throwable e){log("Legacy Maps listener: "+e.getClass().getSimpleName());}
            }
        });
        // Also support the newer search view, if active on another compatible build.
        try{
            Class<?> holder=XposedHelpers.findClass("com.android.dialer.searchfragment.nearbyplaces.NearbyPlaceViewHolder",cl);
            Class<?> cursor=XposedHelpers.findClass("com.android.dialer.searchfragment.common.SearchCursor",cl);
            XposedHelpers.findAndHookMethod(holder,"bind",cursor,String.class,new XC_MethodHook(){
                @Override protected void afterHookedMethod(MethodHookParam p){
                    try{
                        View view=(View)XposedHelpers.getObjectField(p.thisObject,"itemView");
                        Target t=p.args[0] instanceof Cursor?fromCursor((Cursor)p.args[0]):null;
                        if(t!=null)view.setOnLongClickListener(v->{show(v.getContext(),t);return true;});
                        else {
                            // This holder only represents nearby places, not personal contacts.
                            view.setOnLongClickListener(null);view.setLongClickable(false);
                        }
                    }catch(Throwable e){log("New Maps listener: "+e.getClass().getSimpleName());}
                }
            });
        }catch(Throwable e){log("Optional newer Maps hook unavailable: "+e.getClass().getSimpleName());}
    }

    private static final class BusinessLongClick implements AdapterView.OnItemLongClickListener {
        private final AdapterView.OnItemLongClickListener previous;
        BusinessLongClick(AdapterView.OnItemLongClickListener previous){this.previous=previous;}
        @Override public boolean onItemLongClick(AdapterView<?> parent,View view,int position,long id){
            try{
                Object item=parent.getItemAtPosition(position);
                if(item instanceof Cursor){
                    Target t=fromCursor((Cursor)item);
                    if(t!=null){show(view.getContext(),t);return true;}
                }
            }catch(Throwable e){log("Maps row action: "+e.getClass().getSimpleName());}
            return previous!=null&&previous.onItemLongClick(parent,view,position,id);
        }
    }

    private static final class Target {
        final String name,address,placeId;
        Target(String name,String address,String placeId){this.name=name;this.address=address;this.placeId=placeId;}
    }
    private static String field(Cursor c,String field){
        int i=c.getColumnIndex(field);
        return i<0||c.isNull(i)?"":c.getString(i);
    }
    private static Target fromCursor(Cursor c){
        if(c==null||c.isClosed()||c.getColumnIndex(PLACE_ID)<0)return null;
        String label=field(c,"data3");
        // Only rows produced by this module may show a Maps action.
        if(!label.startsWith(ATTRIBUTION))return null;
        String name=field(c,"display_name"),address=label.substring(ATTRIBUTION.length()).trim(),id=field(c,PLACE_ID);
        if(name.isEmpty()||(address.isEmpty()&&id.isEmpty()))return null;
        return new Target(name,address,id);
    }
    private static void show(Context c,Target t){
        new AlertDialog.Builder(c).setTitle(t.name)
            .setMessage(t.address.isEmpty()?"Open this business location":t.address)
            .setPositiveButton("Open in Google Maps",(d,w)->open(c,t))
            .setNegativeButton("Cancel",null).show();
    }
    private static void open(Context c,Target t){
        // Place ID identifies the exact branch; full name and address are the fallback.
        Uri.Builder b=Uri.parse("https://www.google.com/maps/search/").buildUpon()
            .appendQueryParameter("api","1").appendQueryParameter("query",(t.name+" "+t.address).trim());
        if(!t.placeId.isEmpty())b.appendQueryParameter("query_place_id",t.placeId);
        Uri url=b.build();
        try{c.startActivity(new Intent(Intent.ACTION_VIEW,url).setPackage(MAPS_PACKAGE));}
        catch(ActivityNotFoundException|SecurityException e){
            try{c.startActivity(new Intent(Intent.ACTION_VIEW,url));}
            catch(ActivityNotFoundException|SecurityException ignored){Toast.makeText(c,"No app available to open Google Maps",Toast.LENGTH_SHORT).show();}
        }
    }
    private static void log(String s){XposedBridge.log("DialerPlaces: "+s);android.util.Log.i("DialerPlaces",s);}
}
