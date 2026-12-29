package dev.airdesk.vr;

import android.content.res.Resources;
import android.graphics.*;

/** Wallpaper, frosted surfaces and symbols. No camera readback or per-frame bitmap creation. */
final class Glass {
    private final Bitmap sky, prism;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF screen=new RectF(), bounds=new RectF();
    private final Shader frost;
    private final Matrix transform=new Matrix();
    private final Path path=new Path();
    private final Shader shine=gradient(0x40ffffff,0x04ffffff);
    private final Shader edge=gradient(0xaaffffff,0x32ffffff);
    private final Shader[] colors={
        gradient(0xffbb97ff,0xff6744ed),gradient(0xff96ebff,0xff1271ed),
        gradient(0xffffe58e,0xfff6a813),gradient(0xff79e9ff,0xff1159eb),
        gradient(0xff475170,0xff0d1022),gradient(0xff56edd6,0xff008e98)};
    private float width,height;

    Glass(Resources res){
        sky=BitmapFactory.decodeResource(res,R.drawable.dusk);
        prism=BitmapFactory.decodeResource(res,R.drawable.prism);
        // A small filtered copy approximates defocus even on Android 9.
        Bitmap small=Bitmap.createScaledBitmap(sky,56,25,true);
        frost=new BitmapShader(small,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
    }
    private Shader gradient(int top,int bottom){
        return new LinearGradient(0,0,0,1,top,bottom,Shader.TileMode.CLAMP);
    }
    void background(Canvas c,float w,float h,boolean live){
        if(width!=w || height!=h){
            width=w;height=h;
            float s=Math.max(w*1.16f/sky.getWidth(),h/sky.getHeight());
            float x=sky.getWidth()*s*.5f,y=sky.getHeight()*s*.5f;
            screen.set(w/2-x,h/2-y,w/2+x,h/2+y);
            transform.setScale(screen.width()/56,screen.height()/25);
            transform.postTranslate(screen.left,screen.top);
            frost.setLocalMatrix(transform);
        }
        if(!live)c.drawBitmap(sky,null,screen,paint);
        c.drawColor(live?0x420b1024:0x1c0e0d2e);
    }
    void logo(Canvas c,float x,float y,float size){
        bounds.set(x-size/2,y-size/2,x+size/2,y+size/2);
        c.drawBitmap(prism,null,bounds,paint);
    }
    private void shade(Canvas c,RectF r,float rad,Shader shader,boolean outline){
        transform.setScale(1,r.height());transform.postTranslate(0,r.top);
        shader.setLocalMatrix(transform);
        paint.setColor(Color.WHITE);
        paint.setShader(shader);
        if(outline){paint.setStrokeWidth(.95f);paint.setStyle(Paint.Style.STROKE);}
        c.drawRoundRect(r,rad,rad,paint);
        paint.setStyle(Paint.Style.FILL);paint.setShader(null);
    }
    void surface(Canvas c,RectF r,float radius,boolean live){
        for(int i=3;i>=1;i--){
            bounds.set(r);bounds.inset(-i*2,-i*2);bounds.offset(0,i*2);
            paint.setColor(0x0c040720);c.drawRoundRect(bounds,radius+2*i,radius+2*i,paint);
        }
        if(!live){
            paint.setColor(Color.WHITE);paint.setShader(frost);
            c.drawRoundRect(r,radius,radius,paint);paint.setShader(null);
        }
        paint.setColor(live?0xd113162c:0x9f10132b);c.drawRoundRect(r,radius,radius,paint);
        shade(c,r,radius,shine,false);shade(c,r,radius,edge,true);
    }
    void tile(Canvas c,int slot,float x,float y,float side){
        c.save(); c.translate(x,y); c.scale(side/48,side/48);
        bounds.set(-24,-24,24,24);
        shade(c,bounds,12,colors[slot],false);shade(c,bounds,12,edge,true);
        paint.setColor(Color.WHITE);paint.setStrokeWidth(2.4f);
        paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStyle(Paint.Style.STROKE);
        switch(slot){
            case 0:
                path.rewind();path.moveTo(-14,-1);path.lineTo(0,-13);path.lineTo(14,-1);
                path.lineTo(11,-1);path.lineTo(11,11);path.lineTo(3,11);path.lineTo(3,3);
                path.lineTo(-3,3);path.lineTo(-3,11);path.lineTo(-11,11);path.lineTo(-11,-1);path.close();
                paint.setStyle(Paint.Style.FILL);c.drawPath(path,paint);break;
            case 1:
                c.drawRoundRect(-15,-12,15,7,3,3,paint);
                c.drawLine(0,7,0,12,paint);c.drawLine(-7,12,7,12,paint);break;
            case 2:
                paint.setStyle(Paint.Style.FILL);c.drawRoundRect(-23,-10,23,23,9,9,paint);
                c.drawRect(-23,-10,23,0,paint);
                paint.setColor(0xffb2b7c4);paint.setStrokeWidth(1.6f);
                for(int i=0;i<3;i++)c.drawLine(-15,-2+8*i,15,-2+8*i,paint);break;
            case 3:
                c.drawCircle(0,0,17,paint);c.rotate(39);
                paint.setStyle(Paint.Style.FILL);
                for(int i=0;i<2;i++){
                    paint.setColor(i==0?0xffff4f67:Color.WHITE);
                    path.rewind();path.moveTo(0,-15);path.lineTo(4,0);path.lineTo(-4,0);path.close();
                    c.drawPath(path,paint);c.rotate(180);
                }
                break;
            case 5:
                paint.setStyle(Paint.Style.FILL);
                for(int i=-1;i<=1;i+=2)for(int j=-1;j<=1;j+=2)
                    c.drawRoundRect(i*7-5,j*7-5,i*7+5,j*7+5,3,3,paint);
                break;
            case 4:
                paint.setStyle(Paint.Style.FILL);c.drawCircle(0,0,19,paint);
                paint.setColor(0xff202440);c.drawLine(0,0,-7,-8,paint);c.drawLine(0,0,10,-6,paint);
                paint.setColor(0xffff6031);paint.setStrokeWidth(1.4f);
                c.drawLine(0,0,0,15,paint);c.drawCircle(0,0,2,paint);break;
        }
        paint.setStyle(Paint.Style.FILL);paint.setColor(Color.WHITE);
        c.restore();
    }
    // Compact monochrome toolbar symbols, drawn in a 24-unit square.
    void symbol(Canvas c,String kind,float x,float y,int color){
        c.save();c.translate(x,y);
        paint.setColor(color);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.8f);
        paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
        switch(kind){
            case "Camera":case "Use camera":
                c.drawRoundRect(-10,-6,10,8,3,3,paint);c.drawCircle(0,1,3.8f,paint);
                c.drawLine(-3,-8,3,-8,paint);break;
            case "Pause":
                paint.setStrokeWidth(3);c.drawLine(-4,-7,-4,7,paint);c.drawLine(4,-7,4,7,paint);break;
            case "Pin":case "Follow":
                c.rotate(36);path.rewind();path.moveTo(-5,-9);path.lineTo(5,-9);path.lineTo(4,-2);
                path.lineTo(7,2);path.lineTo(-7,2);path.lineTo(-4,-2);path.close();c.drawPath(path,paint);
                c.drawLine(0,2,0,10,paint);break;
            case "Center":
                c.drawCircle(0,0,7,paint);c.drawCircle(0,0,1,paint);
                for(int i=0;i<4;i++){c.drawLine(0,7,0,10,paint);c.rotate(90);}break;
            case "Headset":
                path.rewind();path.moveTo(-11,2);path.quadTo(-11,-7,-6,-7);path.lineTo(6,-7);
                path.quadTo(11,-7,11,2);path.quadTo(11,10,3,5);path.quadTo(0,2,-3,5);
                path.quadTo(-11,10,-11,2);path.close();c.drawPath(path,paint);break;
            case "Single":case "Open Mac":case "Pair Mac":
                c.drawRoundRect(-10,-8,10,5,2,2,paint);c.drawLine(0,5,0,9,paint);
                c.drawLine(-5,9,5,9,paint);break;
            default:break;
        }
        paint.setStyle(Paint.Style.FILL);paint.setColor(Color.WHITE);c.restore();
    }
}
