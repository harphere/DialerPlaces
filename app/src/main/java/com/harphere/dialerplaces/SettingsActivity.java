package com.harphere.dialerplaces;

import android.app.Activity;
import android.os.Bundle;
import android.content.SharedPreferences;
import android.text.InputType;
import android.view.View;
import android.widget.*;

public final class SettingsActivity extends Activity {
    private TextView usage;
    private void refreshUsage(){if(usage!=null)usage.setText("Used this UTC month: "+Config.used(this)+" • daily hard cap: 30 requests");}
    @Override protected void onResume(){super.onResume();refreshUsage();}
    @Override public void onCreate(Bundle savedInstanceState){
        super.onCreate(savedInstanceState);
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,android.view.WindowManager.LayoutParams.FLAG_SECURE);
        SharedPreferences p=Config.prefs(this);
        ScrollView scroll=new ScrollView(this);
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(20*getResources().getDisplayMetrics().density);panel.setPadding(pad,pad,pad,pad);
        scroll.addView(panel);setContentView(scroll);
        TextView title=new TextView(this);title.setText("DialerPlaces");title.setTextSize(26);panel.addView(title);
        TextView info=new TextView(this);info.setText("Experimental • AOSP Dialer 19.0\nGoogle Maps business search sends the typed query and phone location to Google. Results are not saved by this module. Enable only if you accept this.");panel.addView(info);
        CheckBox enabled=new CheckBox(this);enabled.setText("Enable Google Places search");enabled.setChecked(p.getBoolean("enabled",false));panel.addView(enabled);
        CheckBox prefix=new CheckBox(this);prefix.setText("Require places: prefix (privacy mode)");prefix.setChecked(p.getBoolean("prefix",true));panel.addView(prefix);
        TextView note=new TextView(this);note.setText("When unchecked, eligible names typed in the dialer can be sent to Google, including personal contact names.");panel.addView(note);
        EditText key=new EditText(this);key.setSingleLine(true);key.setHint(p.contains("secret")?"API key saved — leave blank to keep":"Enter your Places API (New) key");
        key.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);panel.addView(key);
        EditText limit=new EditText(this);limit.setSingleLine(true);limit.setHint("Monthly cap (1–300)");limit.setInputType(InputType.TYPE_CLASS_NUMBER);limit.setText(String.valueOf(p.getInt("limit",100)));panel.addView(limit);
        usage=new TextView(this);refreshUsage();panel.addView(usage);
        TextView signature=new TextView(this);
        try{signature.setText("Android package: "+getPackageName()+"\nSHA-1: "+Config.fingerprint(this));}catch(Exception e){signature.setText("Signing fingerprint unavailable");}
        signature.setTextIsSelectable(true);panel.addView(signature);
        Button save=new Button(this);save.setText("Save settings");panel.addView(save);
        save.setOnClickListener(v->{
            try{
                String entered=key.getText().toString().trim();
                if(enabled.isChecked()&&entered.isEmpty()&&!p.contains("secret")){key.setError("Enter an API key first");return;}
                int n=Integer.parseInt(limit.getText().toString());
                if(n<1||n>Config.MAX_MONTH){limit.setError("Choose 1–300");return;}
                Config.store(this,entered,enabled.isChecked(),n,prefix.isChecked());
                key.setText("");key.setHint("API key saved — leave blank to keep");
                Toast.makeText(this,"Saved. Force stop and reopen Dialer.",Toast.LENGTH_LONG).show();
            }catch(Exception e){Toast.makeText(this,"Could not save settings",Toast.LENGTH_LONG).show();}
        });
        TextView testInfo=new TextView(this);testInfo.setText("Direct API test (one request, no device location). Enter a business and city, e.g. Costco in Austin, TX. Save settings first.");panel.addView(testInfo);
        EditText testQuery=new EditText(this);testQuery.setSingleLine(true);testQuery.setHint("Business and city");panel.addView(testQuery);
        Button test=new Button(this);test.setText("Test Google API");panel.addView(test);
        TextView testStatus=new TextView(this);panel.addView(testStatus);
        test.setOnClickListener(v->{
            String q=testQuery.getText().toString().trim();
            if(q.length()<3){testQuery.setError("Enter a business and city");return;}
            test.setEnabled(false);testStatus.setText("Testing…");
            new Thread(()->{
                String message;
                try{
                    Bundle args=new Bundle();args.putString("query",q);
                    Bundle b=getContentResolver().call(android.net.Uri.parse("content://com.harphere.dialerplaces.search"),"test",null,args);
                    String state=b==null?"no response":b.getString("status","unknown");
                    message="API test: "+state;
                    if(b!=null&&"ok".equals(state))message+=" • raw places: "+b.getInt("rawCount")+" • callable results: "+b.getInt("count");
                }catch(Exception e){message="API test failed: "+e.getClass().getSimpleName();}
                String finalMessage=message;
                runOnUiThread(()->{testStatus.setText(finalMessage);test.setEnabled(true);refreshUsage();});
            },"DialerPlaces-test").start();
        });
        Button forget=new Button(this);forget.setText("Disable and forget key");panel.addView(forget);
        forget.setOnClickListener(v->{p.edit().remove("secret").remove("iv").putBoolean("enabled",false).commit();enabled.setChecked(false);key.setText("");key.setHint("Enter your Places API (New) key");});
    }
}
