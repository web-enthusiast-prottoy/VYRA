package dev.airdesk.vr;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.hardware.input.InputManager;
import android.os.Binder;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.view.*;
import java.lang.reflect.Method;

/**
 * Shizuku 13 UserService. One non-secure, own-content-only display. Never accepts
 * a target display, Intent or arbitrary key from the client. No primary-screen input.
 */
public final class AppDisplayService extends IAppDisplay.Stub {
    static final int WIDTH=1152, HEIGHT=720;
    private static final String TAG="VyraDisplay";
    private final Context context;
    private final int client;
    private VirtualDisplay display;
    private InputManager input;
    private Method target,send;
    private long down;
    private float x,y;

    public AppDisplayService(Context app) {
        context=app;
        client=app.getApplicationInfo().uid;
    }
    private void enforceClient(){
        if(Binder.getCallingUid()!=client || Process.myUid()!=2000)
            throw new SecurityException("Requires the VYRA client and Shizuku in ADB mode");
    }
    @Override public synchronized int open(Surface surface){
        enforceClient();
        long identity=Binder.clearCallingIdentity();
        try {
            release();
            if(surface==null || !surface.isValid()) return -1;
            Context shell=context.createPackageContext("com.android.shell",0);
            input=shell.getSystemService(InputManager.class);
            // These methods are platform interfaces available to the shell user service.
            target=InputEvent.class.getMethod("setDisplayId",int.class);
            send=InputManager.class.getMethod("injectInputEvent",InputEvent.class,int.class);
            DisplayManager manager=shell.getSystemService(DisplayManager.class);
            int flags=DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC |
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY |
                    platformFlag("DESTROY_CONTENT_ON_REMOVAL") | platformFlag("TRUSTED");
            // Keep VYRA focused during a drag or pinch on Android versions that
            // support independent displays. Older versions share window focus.
            try {
                flags|=platformFlag("OWN_FOCUS");
                flags|=platformFlag("STEAL_TOP_FOCUS_DISABLED");
            }
            catch(NoSuchFieldException ignored){}
            display=manager.createVirtualDisplay("VYRA Apps",WIDTH,HEIGHT,220,surface,flags);
            if(!valid()){ release(); return -1; }
            return display.getDisplay().getDisplayId();
        } catch(Exception failure){
            Log.w(TAG,"Android display unavailable",failure);
            release(); return -1;
        } finally {
            if(surface!=null)surface.release();
            Binder.restoreCallingIdentity(identity);
        }
    }
    private static int platformFlag(String name) throws ReflectiveOperationException {
        return DisplayManager.class.getField("VIRTUAL_DISPLAY_FLAG_"+name).getInt(null);
    }
    private boolean valid(){
        return display!=null && display.getDisplay().isValid() && display.getDisplay().getDisplayId()>0;
    }
    private void inject(InputEvent event){
        if(!valid())return;
        try{
            target.invoke(event,display.getDisplay().getDisplayId());
            send.invoke(input,event,0);
        }catch(ReflectiveOperationException e){Log.w(TAG,"Display input unavailable",e);}
    }
    private void motion(int action,long time){
        MotionEvent e=MotionEvent.obtain(down,time,action,x,y,0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { inject(e); } finally { e.recycle(); }
        if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL)down=0;
    }
    private void cancel(){
        if(down!=0)motion(MotionEvent.ACTION_CANCEL,SystemClock.uptimeMillis());
    }
    @Override public synchronized void pointer(int action,float u,float v,long time){
        enforceClient();
        if(!valid() || action<0 || action>MotionEvent.ACTION_CANCEL ||
                !Float.isFinite(u) || !Float.isFinite(v))return;
        long token=Binder.clearCallingIdentity();
        try {
            long now=SystemClock.uptimeMillis();
            time=Math.min(now,Math.max(time,now-500));
            if(action==MotionEvent.ACTION_DOWN){cancel();down=time;}
            if(down==0)return;
            x=Math.max(0,Math.min(WIDTH-1,u*WIDTH));
            y=Math.max(0,Math.min(HEIGHT-1,v*HEIGHT));
            motion(action,Math.max(time,down));
        } finally {Binder.restoreCallingIdentity(token);}
    }
    @Override public synchronized void back(){
        enforceClient();
        long token=Binder.clearCallingIdentity();
        try {
            cancel();
            long now=SystemClock.uptimeMillis();
            inject(new KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_BACK,0));
            inject(new KeyEvent(now,now,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_BACK,0));
        } finally { Binder.restoreCallingIdentity(token); }
    }
    private void release(){
        cancel();
        if(display!=null){ display.release(); display=null; }
    }
    @Override public synchronized void close(){
        enforceClient();
        long token=Binder.clearCallingIdentity();
        try {release();} finally {Binder.restoreCallingIdentity(token);}
    }
    @Override public synchronized void destroy(){
        int uid=Binder.getCallingUid();
        if(uid!=client && uid!=Process.myUid())return;
        release(); System.exit(0);
    }
}
