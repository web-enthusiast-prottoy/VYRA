package dev.airdesk.vr;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.FrameLayout;
import java.util.*;
import java.util.concurrent.*;
import rikka.shizuku.Shizuku;

/** Launcher discovery and one foreground, user-selected app session. */
final class AppDeck implements TextureView.SurfaceTextureListener {
    static final int COUNT=10, W=AppDisplayService.WIDTH, H=AppDisplayService.HEIGHT;
    static final class Item {
        final ComponentName component;
        final String name;
        final Bitmap icon;
        Item(PackageManager pm,ResolveInfo r){
            component=new ComponentName(r.activityInfo.packageName,r.activityInfo.name);
            name=r.loadLabel(pm).toString().replaceAll("[\\p{Cntrl}\\p{Cf}]"," ").trim();
            Drawable d=r.loadIcon(pm);
            icon=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888);
            d.setBounds(0,0,96,96);d.draw(new Canvas(icon));
        }
    }
    private final DeskActivity host;
    private final FrameLayout root;
    private final Desk desk;
    private final ExecutorService loader=Executors.newSingleThreadExecutor();
    private final ArrayList<Item> apps=new ArrayList<>();
    private volatile int revision;
    private boolean loading;
    int page;
    String issue;
    Item selected;
    TextureView texture;
    private IAppDisplay display;
    private ServiceConnection connection;
    private final Shizuku.UserServiceArgs args;
    private final Shizuku.OnBinderReceivedListener available=this::stateChanged;
    private final Shizuku.OnBinderDeadListener lost=this::stateChanged;
    private void stateChanged(){
        if(host.isDestroyed())return;
        if(selected!=null && !ready())fail("Shizuku disconnected.");
        else desk.invalidate();
    }
    private final Runnable timeout=()->fail("App display timed out. Restart Shizuku and try again.");
    private final Shizuku.OnRequestPermissionResultListener permission=(code,result)->{
        if(code!=417 || selected==null)return;
        if(result==PackageManager.PERMISSION_GRANTED) connect();
        else fail("Access declined. Allow VYRA in Shizuku to use apps.");
    };

    AppDeck(DeskActivity host,FrameLayout root,Desk desk){
        this.host=host;this.root=root;this.desk=desk;
        args=new Shizuku.UserServiceArgs(new ComponentName(host,AppDisplayService.class))
                .daemon(false).processNameSuffix("apps").version(3);
        Shizuku.addRequestPermissionResultListener(permission);
        Shizuku.addBinderReceivedListener(available);
        Shizuku.addBinderDeadListener(lost);
    }
    void refresh(){
        int ticket=++revision;
        loading=true; issue=null;
        loader.execute(()->{
            PackageManager pm=host.getPackageManager();
            ArrayList<Item> found=new ArrayList<>();
            HashSet<ComponentName> unique=new HashSet<>();
            Intent main=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for(ResolveInfo r:pm.queryIntentActivities(main,0)){
                if(ticket!=revision || Thread.currentThread().isInterrupted()) return;
                ActivityInfo a=r.activityInfo;
                if(!a.exported || a.packageName.equals(host.getPackageName()) ||
                    a.packageName.equals("dev.airdesk.vr") || a.packageName.equals("dev.airdesk.vr.lab") ||
                    a.packageName.equals("moe.shizuku.privileged.api"))continue;
                try{
                    Item item=new Item(pm,r);
                    if(unique.add(item.component))found.add(item);
                }catch(RuntimeException ignored){ /* Uninstalled while loading. */ }
            }
            found.sort((a,b)->a.name.compareToIgnoreCase(b.name));
            desk.post(()->{
                if(revision!=ticket)return;
                desk.cancel();
                loading=false; apps.clear();apps.addAll(found);
                page=Math.min(page,pages()-1); desk.invalidate();
            });
        });
    }
    int pages(){return Math.max(1,(apps.size()+COUNT-1)/COUNT);}
    Item item(int slot){
        int index=page*COUNT+slot;
        return index<apps.size()?apps.get(index):null;
    }
    boolean supported(){return Build.VERSION.SDK_INT>=30;}
    boolean ready(){return supported() && Shizuku.pingBinder();}
    String hint(){
        if(issue!=null)return issue;
        if(loading)return "Finding apps…";
        if(apps.isEmpty())return "No launchable apps found";
        if(!supported())return "VR apps require Android 11 or later";
        if(!ready())return "Start Shizuku on this phone to open apps in VR";
        return "Select an app to open it in VR";
    }
    void setup(){
        Intent manager=host.getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
        host.showSheet(new AlertDialog.Builder(host).setTitle("Android apps in VR")
            .setMessage("Install Shizuku 13+ and start it with Wireless debugging on Android 11+. Return here and select an app.\n\nShizuku grants VYRA powerful ADB access. VYRA uses it to create a local display and send your gestures there. Only grant access if you trust this build. You can revoke it in Shizuku.\n\nUse single view for permission prompts. Some apps and protected video may be unavailable.")
            .setNegativeButton("Close",null)
            .setNeutralButton("Setup guide",(d,w)->{
                try{host.startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://shizuku.rikka.app/guide/setup/")));}
                catch(ActivityNotFoundException e){host.toast("Open shizuku.rikka.app on your phone");}
            })
            .setPositiveButton(manager==null?"Get Shizuku":"Open Shizuku",(d,w)->{
                try{host.startActivity(manager!=null?manager:new Intent(Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://shizuku.rikka.app/download/")));}
                catch(ActivityNotFoundException e){host.toast("Install Shizuku from shizuku.rikka.app");}
            }));
    }
    void choose(int slot){
        if(selected!=null || item(slot)==null)return;
        if(!ready()){setup();return;}
        issue=null;
        selected=item(slot);
        try{
            if(Shizuku.getVersion()<13 || Shizuku.getUid()!=2000){
                fail("Use Shizuku 13+ in wireless debugging mode.");return;
            }
            if(Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED){
                host.showSheet(new AlertDialog.Builder(host).setTitle("Allow apps in VR?")
                    .setMessage("Shizuku gives VYRA broad ADB privileges on this phone. VYRA uses them for a second display and your taps, drags and Back actions. Only continue if you trust this build. You can revoke access in Shizuku.")
                    .setNegativeButton("Cancel",(d,w)->close())
                    .setOnCancelListener(d->close())
                    .setPositiveButton("Continue",(d,w)->{
                        if(selected==null)return;
                        try{Shizuku.requestPermission(417);}
                        catch(RuntimeException e){fail("Restart Shizuku and try again.");}
                    }));
            }else connect();
        }catch(RuntimeException e){fail("Check VYRA access in Shizuku.");}
    }
    private void connect(){
        if(selected==null || connection!=null)return;
        texture=new TextureView(host);
        texture.setOpaque(false);
        texture.setSurfaceTextureListener(this);
        texture.setTranslationX(-5000);
        root.addView(texture,0,new FrameLayout.LayoutParams(W,H));
        desk.postDelayed(timeout,9000);
        desk.invalidate();
        connection=new ServiceConnection(){
            public void onServiceConnected(ComponentName n,IBinder b){
                if(connection!=this)return;
                display=IAppDisplay.Stub.asInterface(b); start();
            }
            public void onServiceDisconnected(ComponentName n){
                if(connection==this)fail("Shizuku disconnected.");
            }
        };
        try{ Shizuku.bindUserService(args,connection); }
        catch(RuntimeException e){fail("Unable to connect to Shizuku.");}
    }
    private boolean running;
    boolean running(){return running;}
    private void start(){
        if(Build.VERSION.SDK_INT<30 || display==null || texture==null ||
                !texture.isAvailable() || running)return;
        Surface surface=new Surface(texture.getSurfaceTexture());
        try{
            int id=display.open(surface);
            if(id<=0){fail("This phone could not create an app display.");return;}
            Intent intent=Intent.makeMainActivity(selected.component).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            if(!host.getSystemService(ActivityManager.class).isActivityStartAllowedOnDisplay(host,id,intent)){
                fail("Android blocked this app on a second display.");return;
            }
            ActivityOptions options=ActivityOptions.makeBasic().setLaunchDisplayId(id);
            host.startActivity(intent,options.toBundle());
            running=true;
            desk.removeCallbacks(timeout);desk.invalidate();
        }catch(RemoteException|RuntimeException e){
            Log.w("VyraApps","Start failed",e);
            fail("Cannot open this app here. Try another app.");
        }finally{surface.release();}
    }
    void pointer(int action,float u,float v){
        if(!running)return;
        try{display.pointer(action,u,v,SystemClock.uptimeMillis());}
        catch(RemoteException|RuntimeException e){desk.post(()->fail("App display disconnected."));}
    }
    void back(){
        if(!running)return;
        try{display.back();}catch(RemoteException|RuntimeException e){fail("App display disconnected.");}
    }
    private void fail(String message){close();issue=message;desk.invalidate();}
    void close(){
        desk.removeCallbacks(timeout);
        running=false;selected=null;
        if(display!=null){
            try{display.close();}catch(RemoteException|RuntimeException ignored){}
            display=null;
        }
        if(connection!=null){
            ServiceConnection previous=connection;connection=null;
            try{Shizuku.unbindUserService(args,previous,true);}catch(RuntimeException ignored){}
        }
        if(texture!=null){
            texture.setSurfaceTextureListener(null);
            root.removeView(texture);texture=null;
        }
        desk.invalidate();
    }
    void destroy(){
        ++revision;loader.shutdownNow();
        Shizuku.removeRequestPermissionResultListener(permission);
        Shizuku.removeBinderReceivedListener(available);
        Shizuku.removeBinderDeadListener(lost);
        close();
    }
    public void onSurfaceTextureAvailable(SurfaceTexture s,int w,int h){start();}
    public void onSurfaceTextureSizeChanged(SurfaceTexture s,int w,int h){}
    public void onSurfaceTextureUpdated(SurfaceTexture s){desk.postInvalidateOnAnimation();}
    public boolean onSurfaceTextureDestroyed(SurfaceTexture s){
        if(texture!=null)desk.post(()->{if(texture!=null&&!texture.isAvailable())close();});
        return true;
    }
}
