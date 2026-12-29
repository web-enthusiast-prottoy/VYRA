package dev.airdesk.vr;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.*;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.graphics.drawable.GradientDrawable;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;
import android.net.Uri;

public final class DeskActivity extends Activity implements SensorEventListener {
    private FrameLayout root;
    private CameraRoom room;
    private Desk desk;
    private boolean active, asking;
    private SensorManager sensors;
    private Sensor rotation;
    private final float[] matrix=new float[9];
    private int displayAngle;
    private SharedPreferences prefs;
    private String code;
    private MacLink link;
    WebView web;
    AppDeck apps;
    private int generation;

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        prefs=getSharedPreferences("workspace",MODE_PRIVATE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root=new FrameLayout(this);
        root.setBackgroundColor(0xff0d1828);
        desk=new Desk(this,prefs);
        apps=new AppDeck(this,root,desk);
        root.addView(desk,new FrameLayout.LayoutParams(-1,-1));
        setContentView(root);
        sensors=getSystemService(SensorManager.class);
        rotation=sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        if(rotation==null) rotation=sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        desk.hasPose=rotation!=null;
        displayAngle=getWindowManager().getDefaultDisplay().getRotation();
        if(hasCameraPermission() && !prefs.contains("camera")) prefs.edit().putBoolean("camera",true).apply();
        if(!prefs.getBoolean("camera",false)) desk.cameraStatus("Camera off");
    }

    private boolean hasCameraPermission(){
        return checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED;
    }

    void cameraToggle(){
        if(room!=null){
            prefs.edit().putBoolean("camera",false).apply();
            closeCamera();
            desk.cameraStatus("Camera off");
        } else if(!hasCameraPermission()){
            asking=true;
            requestPermissions(new String[]{Manifest.permission.CAMERA},7);
        } else {
            prefs.edit().putBoolean("camera",true).apply();
            restart();
        }
    }

    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(request,permissions,grants);
        if(request!=7) return;
        asking=false;
        prefs.edit().putBoolean("camera",hasCameraPermission()).apply();
        if(!hasCameraPermission()) desk.cameraStatus("Camera denied · touch mode");
        restart();
    }

    void restart(){
        closeCamera();
        int ticket=++generation;
        root.post(()->{
            if(active && ticket==generation && root.getWidth()>0 && !asking &&
                    hasCameraPermission() && prefs.getBoolean("camera",false)){
                desk.cameraStatus("Starting camera");
                room=new CameraRoom(this,root,desk);
            }
        });
    }
    boolean cameraOn(){return room!=null;}
    void adjust(){if(room!=null) room.layout();}
    private void closeCamera(){
        generation++;
        if(room!=null){ room.close();room=null; }
    }

    @Override protected void onResume(){
        super.onResume();
        active=true;
        if(rotation!=null) sensors.registerListener(this,rotation,SensorManager.SENSOR_DELAY_GAME);
        root.post(this::restart);
        desk.resume();
        if(code!=null) startLink();
        if(web!=null && desk.inBrowser()) web.onResume();
    }

    @Override protected void onPause(){
        active=false;
        desk.pause();
        sensors.unregisterListener(this);
        closeCamera();
        stopLink();
        if(web!=null) web.onPause();
        super.onPause();
    }
    @Override protected void onStop(){
        apps.close();
        super.onStop();
    }
    @Override protected void onDestroy(){
        apps.destroy();
        if(web!=null){ root.removeView(web);web.destroy(); }
        super.onDestroy();
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(focus) getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        // A pointer down can transfer focus to the embedded app immediately.
        // Cancelling here breaks long presses and drags. onPause always cancels.
        else if(desk!=null && (apps==null || !apps.running())) desk.cancel();
    }

    @Override public void onSensorChanged(SensorEvent event){
        int angle=getWindowManager().getDefaultDisplay().getRotation();
        if(displayAngle!=angle){
            displayAngle=angle;
            adjust();
            desk.recenter();
        }
        SensorManager.getRotationMatrixFromVector(matrix,event.values);
        // Camera looks down device -Z. World axes are east, north, up.
        desk.pose((float)Math.atan2(-matrix[2],-matrix[5]),
                (float)Math.asin(Math.max(-1,Math.min(1,-matrix[8]))));
    }
    @Override public void onAccuracyChanged(Sensor s,int accuracy){}

    void pair(){
        if(code!=null){
            stopLink();
            code=null;
            desk.frame(null,"Disconnected",false);
            return;
        }
        edit("Connect to Mac","Enter the eight digits on your Mac. USB forwarding must be running.",
                "",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD,8,
                value->{
                    code=value;
                    startLink();
                });
    }

    boolean paired(){return code!=null;}
    private void startLink(){
        stopLink();
        if(!active || code==null) return;
        desk.frame(null,"Connecting over USB",false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        link=new MacLink(code,(image,state,enabled)->{
            desk.frame(image,state,enabled);
            if(state.equals("Check the pairing code")){ code=null;stopLink();desk.invalidate(); }
        });
    }
    private void stopLink(){ if(link!=null) {link.close();link=null;} }
    void input(String kind,float x,float y,int dy){ if(link!=null)link.event(kind,x,y,dy); }

    void note(){
        edit("Quick note","Saved on this phone",prefs.getString("note",""),
                InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE,500,
                text->{ prefs.edit().putString("note",text).apply();desk.invalidate(); });
    }
    void browser(){
        edit("Open a website","HTTPS address",web==null?"":web.getUrl(),
                InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI,2048,
                address->{
                    String url=address.trim();
                    if(!url.contains("://")) url="https://"+url;
                    Uri uri=Uri.parse(url);
                    if(!"https".equals(uri.getScheme())||uri.getHost()==null){
                        toast("Enter an HTTPS address");
                        return;
                    }
                    if(web==null){
                        web=new WebView(this);
                        web.setWebViewClient(new WebViewClient(){
                            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest r){
                                return !"https".equals(r.getUrl().getScheme());
                            }
                        });
                        web.getSettings().setAllowFileAccess(false);
                        web.getSettings().setAllowContentAccess(false);
                        web.getSettings().setJavaScriptEnabled(true);
                        web.getSettings().setDomStorageEnabled(true);
                        web.getSettings().setLoadWithOverviewMode(true);
                        web.getSettings().setUseWideViewPort(true);
                        // Keep a real WebView attached for layout; Desk composites it into each eye.
                        web.setTranslationX(-5000);
                        root.addView(web,0,new FrameLayout.LayoutParams(1280,800));
                    }
                    web.loadUrl(url);
                });
    }

    private void styleSheet(AlertDialog dialog){
        int pad=(int)(24*getResources().getDisplayMetrics().density);
        GradientDrawable sheet=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xf2383959,0xf51b203b});
        sheet.setCornerRadius(pad);
        sheet.setStroke(Math.max(1,pad/24),0x54ffffff);
        dialog.getWindow().setBackgroundDrawable(sheet);
        dialog.getWindow().setDimAmount(0.36f);
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    void showSheet(AlertDialog.Builder builder){
        AlertDialog dialog=builder.create();
        styleSheet(dialog);
        dialog.show();
        for(int id:new int[]{AlertDialog.BUTTON_POSITIVE,AlertDialog.BUTTON_NEGATIVE,AlertDialog.BUTTON_NEUTRAL})
            dialog.getButton(id).setAllCaps(false);
    }

    private void edit(String title,String description,String initial,int input,int limit,
                      java.util.function.Consumer<String> accept){
        EditText field=new EditText(this);
        field.setInputType(input);
        field.setMaxLines(limit==500?5:1);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        field.setText(initial);
        field.selectAll();
        field.setSaveEnabled(false);
        int pad=(int)(24*getResources().getDisplayMetrics().density);
        FrameLayout container=new FrameLayout(this);
        container.setPadding(pad,0,pad,0);
        GradientDrawable well=new GradientDrawable();
        well.setColor(0x22ffffff);
        well.setCornerRadius(pad*0.56f);
        well.setStroke(Math.max(1,pad/24),0x48ffffff);
        field.setBackground(well);
        field.setPadding(pad*2/3,pad/2,pad*2/3,pad/2);
        field.setTextColor(0xfffafaff);
        if(limit==8) field.setLetterSpacing(0.24f);
        if(limit!=500) field.setImeOptions(EditorInfo.IME_ACTION_DONE|EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        container.addView(field);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(title).setMessage(description)
                .setView(container).setNegativeButton("Cancel",null)
                .setPositiveButton(limit==8?"Connect":limit==500?"Save":"Open",null).create();
        styleSheet(dialog);
        dialog.setOnShowListener(d->{
            android.widget.Button submit=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            submit.setTextColor(0xffcfdaff);
            submit.setAllCaps(false);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setAllCaps(false);
            submit.setOnClickListener(v->{
                String value=field.getText().toString();
                if(limit==8&&!value.matches("[0-9]{8}")){
                    field.setError("Enter all eight digits");
                    return;
                }
                dialog.dismiss();
                accept.accept(value);
            });
            field.setOnEditorActionListener((v,action,event)->{
                if(action!=EditorInfo.IME_ACTION_DONE) return false;
                submit.performClick();
                return true;
            });
            field.requestFocus();
            field.post(()->getSystemService(InputMethodManager.class).showSoftInput(field,0));
        });
        dialog.show();
    }
    void toast(String message){ Toast.makeText(this,message,Toast.LENGTH_SHORT).show(); }
    @Override public void onBackPressed(){
        if(desk.inBrowser() && web!=null && web.canGoBack()) web.goBack();
        else if(!desk.back()) super.onBackPressed();
    }
}
