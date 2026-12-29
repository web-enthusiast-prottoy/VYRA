package dev.airdesk.vr;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.*;
import android.hardware.camera2.*;
import android.hardware.camera2.params.*;
import android.media.*;
import android.os.*;
import android.util.Size;
import android.view.*;
import android.widget.*;
import java.util.*;

/** One rear camera shared by the preview surfaces and a latest-only YUV stream. */
final class CameraRoom extends CameraDevice.StateCallback implements TextureView.SurfaceTextureListener {
    private final Activity host;
    private final FrameLayout room;
    private final Desk desk;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final TextureView[] eyes;
    private final List<Surface> preview = new ArrayList<>();
    private final CameraManager manager;
    private CameraDevice camera;
    private ImageReader reader;
    private Hands hands;
    private int sensor;
    private boolean stopped, opening;
    private Size size;

    CameraRoom(Activity activity, FrameLayout room, Desk desk) {
        this.room=room;
        this.desk=desk;
        host=activity;
        manager=host.getSystemService(CameraManager.class);
        eyes=new TextureView[desk.dual ? 2 : 1];
        for(int i=0;i<eyes.length;i++){
            TextureView v=eyes[i]=new TextureView(host);
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(room.getWidth()/eyes.length,-1);
            lp.leftMargin=i*lp.width;
            room.addView(v,0,lp);
            v.setSurfaceTextureListener(this);
        }
    }

    private int rotation() {
        return (sensor-90*host.getWindowManager().getDefaultDisplay().getRotation()+360)%360;
    }

    private Size choose(CameraCharacteristics info) {
        StreamConfigurationMap map=info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        List<Size> textures=Arrays.asList(map.getOutputSizes(SurfaceTexture.class));
        Size selected=null;
        int best=Integer.MAX_VALUE;
        for(Size s:map.getOutputSizes(ImageFormat.YUV_420_888)){
            if (!textures.contains(s)) continue;
            int cost=Math.abs(s.getWidth()-640)+Math.abs(s.getHeight()-480);
            if (cost<best) { selected=s; best=cost; }
        }
        if(selected==null) throw new IllegalStateException("No matching preview format");
        return selected;
    }

    @SuppressLint("MissingPermission")
    public void onSurfaceTextureAvailable(SurfaceTexture surface, int w,int h) {
        if (opening || stopped) return;
        for(TextureView v:eyes) if(!v.isAvailable()) return;
        opening=true;
        try {
            for(String id:manager.getCameraIdList()){
                CameraCharacteristics info=manager.getCameraCharacteristics(id);
                if(!Integer.valueOf(1).equals(info.get(CameraCharacteristics.LENS_FACING))) continue;
                sensor=info.get(CameraCharacteristics.SENSOR_ORIENTATION);
                size=choose(info);
                for(TextureView v:eyes){
                    v.getSurfaceTexture().setDefaultBufferSize(size.getWidth(),size.getHeight());
                    preview.add(new Surface(v.getSurfaceTexture()));
                }
                layout();
                reader=ImageReader.newInstance(size.getWidth(),size.getHeight(),ImageFormat.YUV_420_888,4);
                hands=new Hands(host,new Hands.Listener(){
                    public void onHand(float x,float y,float gap,boolean down,float[] points,long time) {
                        ui.post(()->{ if(!stopped) desk.hand(x,y,gap,down,points); });
                    }
                    public void onHandError(String message) {
                        ui.post(()->{ if(!stopped) desk.cameraStatus(message); });
                    }
                });
                reader.setOnImageAvailableListener(r->{
                    if(stopped) return;
                    Image image=r.acquireLatestImage();
                    if(image!=null) hands.offer(image,rotation());
                },ui);
                manager.openCamera(id,this,ui);
                return;
            }
            fail("No rear camera");
        } catch(Exception e){ fail("Camera unavailable"); }
    }

    void layout() {
        if(stopped || size==null) return;
        int angle=rotation();
        float width=angle%180==0?size.getWidth():size.getHeight();
        float height=angle%180==0?size.getHeight():size.getWidth();
        for(int i=0;i<eyes.length;i++){
            TextureView v=eyes[i];
            float w=v.getWidth(), h=v.getHeight();
            if(w<=0 || h<=0) continue;
            float scale=Math.max(w/width,h/height);
            float dx=(w-width*scale)/2+desk.eyeOffset(i),dy=(h-height*scale)/2;
            float[] src={0,0,w,0,w,h,0,h};
            float[] dst=new float[8];
            for(int k=0;k<4;k++){
                int q=(k+angle/90)%4;
                dst[k*2]=dx+src[q*2]/w*width*scale;
                dst[k*2+1]=dy+src[q*2+1]/h*height*scale;
            }
            Matrix matrix=new Matrix();
            matrix.setPolyToPoly(src,0,dst,0,4);
            v.setTransform(matrix);
            desk.cameraAspect=width/height;
        }
    }
    public void onOpened(CameraDevice c){
        if(stopped){c.close();return;}
        camera=c;
        configure(true);
    }
    private void configure(boolean visible) {
        try {
            List<OutputConfiguration> outputs=new ArrayList<>();
            Surface yuv=reader.getSurface();
            outputs.add(new OutputConfiguration(yuv));
            CaptureRequest.Builder builder=camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            builder.addTarget(yuv);
            if(visible) {
                OutputConfiguration view=new OutputConfiguration(preview.get(0));
                if(preview.size()>1){
                    view.enableSurfaceSharing();
                    view.addSurface(preview.get(1));
                }
                outputs.add(view);
                for(Surface s:preview) builder.addTarget(s);
            }
            CameraCaptureSession.StateCallback callback=new CameraCaptureSession.StateCallback(){
                public void onConfigured(CameraCaptureSession session){
                    if(stopped){ session.close();return; }
                    try{
                        session.setRepeatingRequest(builder.build(),null,ui);
                        desk.cameraStatus(visible?"Point to aim":"Preview unavailable · point to aim");
                    } catch(Exception e){ onConfigureFailed(session); }
                }
                public void onConfigureFailed(CameraCaptureSession session){
                    if(!stopped) {
                        if(visible) configure(false);
                        else fail("Camera setup failed");
                    }
                }
            };
            camera.createCaptureSession(new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                    outputs,host.getMainExecutor(),callback));
        }catch(Exception e){
            if(visible) configure(false);
            else fail("No camera stream");
        }
    }
    public void onDisconnected(CameraDevice c){ c.close();fail("Camera disconnected"); }
    public void onError(CameraDevice c,int code){ c.close();fail("Camera busy"); }
    public void onSurfaceTextureSizeChanged(SurfaceTexture s,int w,int h){ layout(); }
    public boolean onSurfaceTextureDestroyed(SurfaceTexture s){ return true; }
    public void onSurfaceTextureUpdated(SurfaceTexture s){}
    private void fail(String message){
        if(!stopped){ desk.cameraStatus(message+" · touch mode"); close(); }
    }
    void close(){
        if(stopped) return;
        stopped=true;
        if(camera!=null) camera.close();
        if(hands!=null) hands.close();
        if(reader!=null) reader.close();
        for(Surface s:preview) s.release();
        for(TextureView v:eyes) room.removeView(v);
        desk.cancelHand();
    }
}
