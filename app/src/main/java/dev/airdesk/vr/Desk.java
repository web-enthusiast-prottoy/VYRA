package dev.airdesk.vr;

import android.content.SharedPreferences;
import android.graphics.*;
import android.os.SystemClock;
import android.text.*;
import android.view.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** One scene, two optional views. Logical coordinates are shared by drawing and picking. */
final class Desk extends View {
    private enum Page { HOME, MAC, NOTES, WEB, CLOCK, APPS }
    private enum Hit { NONE, MOVE, CONTENT, ACTION, CAMERA, MODE, PIN, CENTER, SMALLER,
        LARGER, SCROLL, HOME, MAC, NOTES, WEB, CLOCK, APPS, PREV, NEXT, APP_BACK,
        SLOT0,SLOT1,SLOT2,SLOT3,SLOT4,SLOT5,SLOT6,SLOT7,SLOT8,SLOT9 }
    private static final int WHITE=0xffffffff, MUTED=0xffe4e6f7, MINT=0xffafffdd,
        INK=0xff1c1c37;
    private final Glass glass;
    private static final Hit[] hits=Hit.values();
    private final RectF plate=new RectF();
    private final Typeface heavy=Typeface.create("sans-serif",Typeface.BOLD);
    private long minute=-1, transition;
    private String now="",today="",noteText;
    private StaticLayout layout;
    private int noteWidth,noteLines;
    private final Runnable refresh=this::invalidate;
    private float reveal=1;
    private static final Hit[] dock={Hit.HOME,Hit.APPS,Hit.MAC,Hit.NOTES,Hit.WEB,Hit.CLOCK};
    private static final String[] names={"Home","Mac","Notes","Web","Clock","Apps"};
    private final DeskActivity host;
    private final SharedPreferences prefs;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final Typeface normal=Typeface.create("sans-serif",Typeface.NORMAL),medium=Typeface.create("sans-serif-medium",Typeface.NORMAL);
    private final EnumMap<Hit,RectF> boxes=new EnumMap<>(Hit.class);
    private final RectF panel=new RectF(), image=new RectF();
    private final SimpleDateFormat clock=new SimpleDateFormat("HH:mm",Locale.getDefault());
    private final SimpleDateFormat calendar=new SimpleDateFormat("EEEE, MMMM d",Locale.getDefault());
    private Page page=Page.HOME;
    private Hit held=Hit.NONE;
    private String camera="Camera off", status="USB connection";
    private float w,h,unit=1,eye,zoom=1,ipd;
    private float sx,sy,yaw,pitch,baseYaw,basePitch,ox,oy,dx,dy;
    private boolean fixed, poseReady, touching, pressed, tracked, control, scroll;
    private long lastSeen, lastMove, webDown;
    private float mx,my,gap,u,v,initialU,initialV;
    private boolean dragging;
    private Bitmap desktop;
    private boolean running, remotePress, webPress, appPress;
    boolean dual,hasPose;
    float cameraAspect=4f/3;

    Desk(DeskActivity host,SharedPreferences prefs){
        super(host);
        glass=new Glass(getResources());
        this.host=host;
        this.prefs=prefs;
        ipd=prefs.getFloat("ipd",0);
        setFocusable(true);
        setContentDescription("VYRA workspace. Touch or point and pinch to select.");
        for(Hit item:Hit.values()) boxes.put(item,new RectF());
    }

    void resume(){ running=true; recenter(); invalidate(); }
    void pause(){ running=false;removeCallbacks(refresh);cancel();tracked=false;desktop=null;control=false; }
    void cameraStatus(String state){ camera=state;invalidate(); }
    void frame(Bitmap bitmap,String state,boolean enabled){
        if(!enabled && remotePress) cancel();
        if(!status.equals(state) || (bitmap==null)!=(desktop==null))
            setContentDescription("VYRA workspace. Mac "+state+(bitmap==null?"":" · "+bitmap.getWidth()+" by "+bitmap.getHeight()));
        desktop=bitmap;status=state;control=enabled;invalidate();
    }
    void pose(float nextYaw,float nextPitch){
        yaw=nextYaw; pitch=nextPitch;
        if(!poseReady){baseYaw=yaw;basePitch=pitch;poseReady=true;}
        if(fixed) postInvalidateOnAnimation();
    }
    void recenter(){
        baseYaw=yaw;basePitch=pitch;
        sx=sy=0;
        invalidate();
    }
    float eyeOffset(int i){return dual ? (i==0?-1:1)*ipd*getWidth()/2 : 0;}
    private void go(Page next){
        cancel();
        if(page!=next && !dual && android.animation.ValueAnimator.areAnimatorsEnabled())
            transition=SystemClock.uptimeMillis();
        if(page==Page.APPS)host.apps.close();
        if(next==Page.APPS)host.apps.refresh();
        page=next; recenter();
        if(host.web!=null){
            if(next==Page.WEB) host.web.onResume();
            else host.web.onPause();
        }
    }
    boolean inBrowser(){return page==Page.WEB;}
    boolean back(){
        if(page==Page.APPS && host.apps.selected!=null){cancel();host.apps.close();return true;}
        if(dual){toggleMode();return true;}
        if(page!=Page.HOME){go(Page.HOME);return true;}
        return false;
    }
    private void toggleMode(){
        cancel();transition=0;dual=!dual;recenter();host.restart();
    }
    private void activate(Hit hit){
        if(hit.ordinal()>=Hit.SLOT0.ordinal()){
            host.apps.choose(hit.ordinal()-Hit.SLOT0.ordinal());return;
        }
        switch(hit){
            case APPS:go(Page.APPS);break;
            case PREV:host.apps.page=Math.max(0,host.apps.page-1);break;
            case NEXT:host.apps.page=Math.min(host.apps.pages()-1,host.apps.page+1);break;
            case APP_BACK:host.apps.back();break;
            case HOME: go(Page.HOME);break;
            case MAC: go(Page.MAC);break;
            case NOTES: go(Page.NOTES);break;
            case WEB: go(Page.WEB);break;
            case CLOCK: go(Page.CLOCK);break;
            case CAMERA: host.cameraToggle();break;
            case MODE: toggleMode();break;
            case CENTER: recenter();zoom=1;break;
            case PIN:
                if(!hasPose){host.toast("No rotation sensor · following your view");break;}
                fixed=!fixed;recenter();break;
            case LARGER: case SMALLER:
                float delta=hit==Hit.LARGER?1:-1;
                if(dual && page==Page.HOME){
                    ipd=limit(ipd+delta*.01f,-.08f,.08f);
                    prefs.edit().putFloat("ipd",ipd).apply();host.adjust();
                }else zoom=limit(zoom+delta*.12f,.78f,1.12f);
                break;
            case ACTION:
                switch(page){
                    case HOME: if(!host.cameraOn()) host.cameraToggle();else go(Page.MAC);break;
                    case APPS:
                        if(host.apps.selected==null)host.apps.setup();else host.apps.close();
                        break;
                    case WEB: host.browser();break;
                    case NOTES: host.note();break;
                    case MAC: host.pair();break;
                    default:break;
                }
                break;
            case SCROLL: scroll=!scroll;break;
            default:break;
        }
        invalidate();
    }

    private static float limit(float x,float a,float b){return Math.max(a,Math.min(b,x));}
    private void rect(Canvas c,RectF r,float radius,int color){
        p.setColor(color);p.setStyle(Paint.Style.FILL);
        c.drawRoundRect(r,radius,radius,p);
    }
    private void text(Canvas c,String title,float x,float y,float size,int color,boolean center){
        p.setColor(color);p.setTextSize(size);p.setStyle(Paint.Style.FILL);
        p.setTypeface(color==MUTED?normal:medium);
        p.setTextAlign(center?Paint.Align.CENTER:Paint.Align.LEFT);
        c.drawText(title,x,y-(p.ascent()+p.descent())/2,p);
    }
    private void surface(Canvas c,float x,float y,float width,float height,float radius){
        plate.set(x-width/2,y-height/2,x+width/2,y+height/2);
        glass.surface(c,plate,radius,host.cameraOn());
    }
    private void button(Canvas c,Hit item,String label,float x,float y,float width,float height,boolean selected){
        RectF r=boxes.get(item);
        r.set(x-width/2,y-height/2,x+width/2,y+height/2);
        boolean over=(tracked||touching)&&r.contains(mx,my);
        boolean showIcon=item==Hit.MODE || item==Hit.CENTER || item==Hit.CAMERA || item==Hit.PIN ||
                (item==Hit.ACTION && page==Page.HOME);
        boolean primary=item==Hit.ACTION && selected;
        int ink=selected?INK:WHITE;
        if(held==item && pressed) rect(c,r,height/2,selected?0xffc9d7ff:0x55ffffff);
        else if(selected || over) rect(c,r,height/2,selected?0xfff7f8ff:0x26ffffff);
        float size=primary?Math.min(17,height*.39f):item==Hit.LARGER||item==Hit.SMALLER?23:15;
        if(showIcon){
            p.setTypeface(medium);p.setTextSize(size);
            glass.symbol(c,label,x-p.measureText(label)/2-5,y,ink);
        }
        text(c,label,x+(showIcon?15:0),y,size,ink,true);
    }
    private void chrome(Canvas c,float cx,float top,float foot){
        surface(c,cx,top,448,49,25);
        button(c,Hit.CAMERA,host.cameraOn()?"Pause":"Camera",cx-161,top,114,39,host.cameraOn());
        button(c,Hit.PIN,fixed?"Follow":"Pin",cx-51,top,96,39,fixed);
        button(c,Hit.CENTER,"Center",cx+53,top,104,39,false);
        button(c,Hit.MODE,dual?"Single":"Headset",cx+163,top,112,39,dual);
        float side=dual?Math.min(340,cx-105):cx-118;
        String info=tracked?(pressed?"Pinching":"Hand ready"):camera;
        if(info.length()>20) info=info.substring(0,18)+"…";
        surface(c,cx-side,top,185,42,21);
        p.setColor(tracked?MINT:host.cameraOn()?0xffa0d8ff:0xffe3d6f6);
        c.drawCircle(cx-side-72,top,4.5f,p);
        text(c,info,cx-side-59,top,14,WHITE,false);
        surface(c,cx+side+33,top,119,42,21);
        glass.logo(c,cx+side+5,top,22);
        text(c,now,cx+side+48,top,16,WHITE,true);

        surface(c,cx,foot,462,77,26);
        for(int i=0;i<dock.length;i++){
            float x=cx+(i-2.5f)*74;
            int slot=dock[i].ordinal()-Hit.HOME.ordinal();
            RectF r=boxes.get(dock[i]);
            r.set(x-34,foot-33,x+34,foot+33);
            boolean hover=(tracked||touching)&&r.contains(mx,my);
            if(page.ordinal()==slot || hover)rect(c,r,18,hover?0x36ffffff:0x26ffffff);
            glass.tile(c,slot,x,foot-8,held==dock[i]?35:hover?43:39);
            text(c,names[slot],x,foot+22,12.5f,WHITE,true);
        }
        surface(c,cx+329,foot,158,46,23);
        button(c,Hit.SMALLER,"−",cx+276,foot,49,42,false);
        text(c,dual && page==Page.HOME?"Lens":"Size",cx+329,foot,14,WHITE,true);
        button(c,Hit.LARGER,"+",cx+382,foot,49,42,false);
    }
    private void metrics(){
        eye=getWidth()/(dual?2f:1);
        unit=Math.min(eye/940,getHeight()/485f);
        w=eye/unit;h=getHeight()/unit;
    }
    @Override protected void onDraw(Canvas c){
        if(!running || getWidth()<2 || getHeight()<2) return;
        metrics();
        if(tracked && SystemClock.uptimeMillis()-lastSeen>220) cancelHand();
        long current=System.currentTimeMillis()/60000;
        if(current!=minute){
            Date date=new Date();minute=current;now=clock.format(date);today=calendar.format(date);
        }
        float remaining=limit(1-(SystemClock.uptimeMillis()-transition)/200f,0,1);
        reveal=1-remaining*remaining*remaining;
        for(Hit item:hits) boxes.get(item).setEmpty();
        for(int i=0;i<(dual?2:1);i++){
            c.save();
            c.clipRect(i*eye,0,(i+1)*eye,getHeight());
            c.translate(i*eye+eyeOffset(i),0);c.scale(unit,unit);
            drawEye(c);
            c.restore();
        }
        if(dragging && SystemClock.uptimeMillis()-lastMove>650){
            host.input("move",u,v,0);lastMove=SystemClock.uptimeMillis();
        }
        removeCallbacks(refresh);
        if(reveal<1)postInvalidateOnAnimation();
        else if(page==Page.WEB && host.web!=null)postDelayed(refresh,42);
        else if(tracked || dragging)postDelayed(refresh,tracked?90:500);
        // Fresh camera, sensor, touch and desktop events already invalidate the view.
        // While idle, redraw only for the next minute on the clock.
        else postDelayed(refresh,60000-System.currentTimeMillis()%60000);
    }

    private void drawEye(Canvas c){
        boolean live=host.cameraOn();
        glass.background(c,w,h,live);
        float cx=w/2,cy=h/2;
        float top=dual?Math.max(40,cy-310):40, foot=h-top-15;
        float a=(float)Math.atan2(Math.sin(yaw-baseYaw),Math.cos(yaw-baseYaw));
        ox=fixed?-a*w*.75f:0;oy=fixed?(pitch-basePitch)*w*.75f:0;
        float ph=Math.min(foot-top-85,(foot-top-122)*zoom);
        float pw=Math.min(w-116,ph*(page==Page.HOME?2.30f:1.88f));
        if(page==Page.HOME) ph=pw/2.30f;
        if(page==Page.APPS)pw=Math.max(442,pw);
        if(page==Page.APPS && host.apps.selected!=null){
            ph=Math.min(foot-top-76,(foot-top-94)*zoom);
            pw=Math.min(w-96,(ph-54)*AppDeck.W/AppDeck.H+16);
        }
        float px=cx+sx+ox,py=(top+foot)/2-7+sy+oy+(1-reveal)*9;
        panel.set(px-pw/2,py-ph/2,px+pw/2,py+ph/2);
        glass.surface(c,panel,30,live);
        float t=panel.top;
        boxes.get(Hit.MOVE).set(panel.left,t,panel.right,t+46);
        if(page!=Page.HOME) text(c,names[page.ordinal()],panel.left+22,t+23,17,WHITE,false);
        if(page!=Page.APPS || pw>530 || host.apps.selected!=null){
            p.setColor(0x75ffffff);c.drawRoundRect(px-25,t+13,px+25,t+17,3,3,p);
        }
        if(page==Page.HOME) drawHome(c,px,py);
        else if(page==Page.APPS)drawApps(c);
        else if(page==Page.CLOCK){
            text(c,now,px,py,ph*.37f,WHITE,true);
            text(c,today,px,py+ph*.29f,ph*.085f,MUTED,true);
        }else if(page==Page.NOTES){
            button(c,Hit.ACTION,"Edit",panel.right-58,t+23,90,34,true);
            String note=prefs.getString("note","");
            int lines=Math.max(1,(int)((ph-70)/26));
            if(!note.equals(noteText) || noteWidth!=(int)pw || lines!=noteLines){
                noteLines=lines;
                noteText=note; noteWidth=(int)pw;
                TextPaint pen=new TextPaint(Paint.ANTI_ALIAS_FLAG);
                pen.setTextSize(20); pen.setColor(WHITE);
                if(note.isEmpty())note="Tap Edit to write a note. It stays on this phone.";
                layout=StaticLayout.Builder.obtain(note,0,note.length(),pen,noteWidth-52)
                    .setEllipsize(TextUtils.TruncateAt.END).setMaxLines(lines).build();
            }
            c.save();c.translate(panel.left+26,t+52);layout.draw(c);c.restore();
        }else if(page==Page.WEB){
            button(c,Hit.ACTION,"Address",panel.right-65,t+23,106,34,true);
            if(host.web==null || host.web.getWidth()==0) text(c,"Open an HTTPS website",px,py,22,MUTED,true);
            else {
                fit(1280,800);
                c.save();c.clipRect(image);c.translate(image.left,image.top);
                c.scale(image.width()/1280,image.height()/800);
                host.web.draw(c);c.restore();
            }
        }else {
            if(desktop!=null) button(c,Hit.ACTION,"Unpair",panel.right-58,t+23,90,34,false);
            if(desktop!=null){
                fit(desktop.getWidth(),desktop.getHeight());
                c.drawBitmap(desktop,null,image,p);
                text(c,status,panel.left+72,t+23,15,MUTED,false);
                if(control)button(c,Hit.SCROLL,scroll?"Scroll":"Click",panel.right-153,t+23,84,34,scroll);
            } else {
                glass.tile(c,1,px,py-ph*.22f,ph*.18f);
                text(c,host.paired()?status:status.startsWith("Check")?status:"Connect your Mac",px,py-ph*.032f,ph*.096f,WHITE,true);
                text(c,"Connect USB and start sharing in VYRA on your Mac.",px,py+ph*.105f,ph*.061f,MUTED,true);
                button(c,Hit.ACTION,host.paired()?"Cancel":"Pair Mac",px,py+ph*.308f,138,ph*.16f,true);
            }
        }
        chrome(c,cx,top,foot);
        if(tracked || touching){
            p.setColor(0x99030b17);c.drawCircle(mx,my,16,p);
            p.setColor(pressed?MINT:WHITE);c.drawCircle(mx,my,pressed?10:5,p);
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(3);
            c.drawCircle(mx,my,pressed?13:13+limit(gap-.3f,0,.7f)*7,p);
            p.setStyle(Paint.Style.FILL);
        }
    }

    private final TextPaint labelPaint=new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private String trim(String value,float width,float size){
        labelPaint.setTextSize(size);labelPaint.setTypeface(medium);
        int n=labelPaint.breakText(value,true,width,null);
        if(n==value.length())return value;
        return TextUtils.ellipsize(value,labelPaint,width,TextUtils.TruncateAt.END).toString();
    }
    private void drawApps(Canvas c){
        AppDeck apps=host.apps;
        float y=panel.top+23, right=panel.right,cx=panel.centerX();
        if(apps.selected!=null){
            button(c,Hit.ACTION,"Close",right-52,y,86,34,true);
            if(apps.running())button(c,Hit.APP_BACK,"Back",right-140,y,76,34,false);
            float room=panel.width()/2-115;
            if(room>40)text(c,trim(apps.selected.name,room,15),panel.left+78,y,15,MUTED,false);
            fit(AppDeck.W,AppDeck.H);
            rect(c,image,6,0xff111326);
            if(!apps.running())text(c,"Opening app…",cx,image.centerY(),18,WHITE,true);
            if(apps.texture!=null){
                c.save();c.clipRect(image);c.translate(image.left,image.top);
                c.scale(image.width()/AppDeck.W,image.height()/AppDeck.H);
                apps.texture.draw(c);c.restore();
            }
            return;
        }
        button(c,Hit.ACTION,"Setup",right-51,y,82,34,true);
        if(apps.page>0)button(c,Hit.PREV,"‹",right-209,y,44,36,true);
        text(c,(apps.page+1)+" / "+apps.pages(),right-164,y,13,WHITE,true);
        if(apps.page+1<apps.pages())button(c,Hit.NEXT,"›",right-119,y,44,36,true);
        float tw=(panel.width()-32)/5, th=(panel.height()-85)/2;
        float size=Math.min(tw*.55f,th*.57f),font=Math.min(14,th*.20f);
        for(int i=0;i<AppDeck.COUNT;i++){
            AppDeck.Item item=apps.item(i);
            if(item==null)break;
            Hit hit=hits[Hit.SLOT0.ordinal()+i];
            float x=cx+(i%5-2)*tw,top=panel.top+46+(i/5)*th;
            RectF box=boxes.get(hit);
            box.set(x-tw/2+2,top,x+tw/2-2,top+th-2);
            if((tracked||touching)&&box.contains(mx,my))rect(c,box,16,held==hit?0x55ffffff:0x2fffffff);
            float r=size*(held==hit?.44f:.5f),cy=top+th*.37f;
            plate.set(x-r,cy-r,x+r,cy+r);c.drawBitmap(item.icon,null,plate,p);
            text(c,trim(item.name,tw-9,font),x,top+th*.80f,font,WHITE,true);
        }
        text(c,trim(apps.hint(),panel.width()-28,14),cx,panel.bottom-20,14,MUTED,true);
    }

    private void drawHome(Canvas c,float x,float y){
        float k=panel.width()/616;
        c.save(); c.translate(x,y); c.scale(k,k);
        p.setColor(WHITE);p.setTextAlign(Paint.Align.LEFT);p.setTextSize(53);
        p.setTypeface(heavy);p.setLetterSpacing(.065f);
        c.drawText("VYRA",-265,-54,p);p.setLetterSpacing(0);
        text(c,host.cameraOn()?"Point with your index finger.":"Turn on hand tracking to point",-262,-16,19,WHITE,false);
        text(c,host.cameraOn()?"Pinch to select, then release.":"and pinch, or use touch.",-262,10,19,WHITE,false);
        // The mark stays still while the pointer moves.
        glass.logo(c,154,5,204);
        c.restore();
        button(c,Hit.ACTION,host.cameraOn()?"Open Mac":"Use camera",x-174*k,y+75*k,176*k,46*k,true);
    }
    private void fit(float iw,float ih){
        float s=Math.min((panel.width()-16)/iw,(panel.height()-54)/ih);
        float x=panel.centerX(),y=panel.centerY()+18;
        image.set(x-iw*s/2,y-ih*s/2,x+iw*s/2,y+ih*s/2);
        boxes.get(Hit.CONTENT).set(image);
    }
    private Hit hit(){
        // The dock and toolbar are painted above a dragged app panel.
        for(Hit nav:dock)if(boxes.get(nav).contains(mx,my))return nav;
        for(int i=Hit.LARGER.ordinal();i>=Hit.CAMERA.ordinal();i--){
            if(boxes.get(hits[i]).contains(mx,my))return hits[i];
        }
        for(int i=hits.length-1;i>0;i--){
            Hit result=hits[i];
            if(boxes.get(result).contains(mx,my))return result;
        }
        return Hit.NONE;
    }
    private void webEvent(int action){
        if(host.web==null)return;
        long now=SystemClock.uptimeMillis();
        if(action==MotionEvent.ACTION_DOWN)webDown=now;
        MotionEvent e=MotionEvent.obtain(webDown,now,action,u*1280,v*800,0);
        host.web.dispatchTouchEvent(e);e.recycle();
    }
    private void coords(){
        u=limit((mx-image.left)/image.width(),0,1);
        v=limit((my-image.top)/image.height(),0,1);
    }
    private void updatePress(boolean next) {
        if(next && !pressed){
            held=hit(); dx=mx-sx;dy=my-sy;
            if(held==Hit.CONTENT){
                coords();
                if(page==Page.APPS && host.apps.running()){
                    appPress=true; host.apps.pointer(MotionEvent.ACTION_DOWN,u,v);
                }else if(page==Page.MAC && control && !scroll){
                    remotePress=true;
                    dragging=false;
                    initialU=u; initialV=v;
                    lastMove=SystemClock.uptimeMillis();
                }else if(page==Page.WEB){webPress=true;webEvent(MotionEvent.ACTION_DOWN);}
            }
        }else if(next){
            if(held==Hit.MOVE){
                sx=limit(mx-dx,-w*.42f,w*.42f);sy=limit(my-dy,-h*.32f,h*.32f);
            }
            if(held==Hit.CONTENT){
                long now=SystemClock.uptimeMillis();
                if(appPress){coords();host.apps.pointer(MotionEvent.ACTION_MOVE,u,v);}
                else if(webPress){coords();webEvent(MotionEvent.ACTION_MOVE);}
                else if(now-lastMove>32){
                    float old=v;
                    coords();
                    if(remotePress){
                        // Do not emit a Mac click if tracking disappears mid-pinch.
                        if(!dragging && Math.hypot((u-initialU)*image.width(),
                                (v-initialV)*image.height())>6){
                            host.input("down",initialU,initialV,0);
                            dragging=true;
                        }
                        if(dragging)host.input("move",u,v,0);
                    }
                    else if(control&&scroll)host.input("scroll",u,v,(int)((old-v)*900));
                    lastMove=now;
                }
            }
        }else if(pressed){
            Hit action=held;
            boolean chosen=held!=Hit.CONTENT && held==hit();
            if(held==Hit.CONTENT)coords();
            finishPress(false);
            if(chosen && action!=Hit.NONE && action!=Hit.MOVE){
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                activate(action);
            }
        }
        pressed=next;
        invalidate();
    }
    private void finishPress(boolean cancel){
        if(remotePress && dragging) host.input("up",u,v,0);
        else if(remotePress && !cancel) host.input("click",initialU,initialV,0);
        dragging=false;
        if(appPress)host.apps.pointer(cancel?MotionEvent.ACTION_CANCEL:MotionEvent.ACTION_UP,u,v);
        appPress=false;
        if(webPress)webEvent(cancel?MotionEvent.ACTION_CANCEL:MotionEvent.ACTION_UP);
        remotePress=webPress=pressed=false;
        held=Hit.NONE;
    }
    void cancel(){finishPress(true);touching=false;invalidate();}
    void cancelHand(){
        if(tracked && !touching)cancel();
        tracked=false;
        invalidate();
    }
    void hand(float x,float y,float gap,boolean down,float[] points){
        if(!running || touching)return;
        // Some older phones give the app display sole focus even though the
        // workspace is still resumed. Pause and tracking loss still cancel.
        if(!hasWindowFocus() && !(page==Page.APPS && host.apps.running()))return;
        if(points.length==0){if(tracked)cancelHand();return;}
        if(!tracked && down)return;
        metrics();
        float scale=Math.max(w/cameraAspect,h);
        mx=w/2+(x-.5f)*scale*cameraAspect;
        my=h/2+(y-.5f)*scale;
        this.gap=gap;
        tracked=true;lastSeen=SystemClock.uptimeMillis();
        updatePress(down);
    }

    @Override public boolean onTouchEvent(MotionEvent e){
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_CANCEL || action==MotionEvent.ACTION_POINTER_DOWN){cancel();return true;}
        if(action==MotionEvent.ACTION_DOWN){ cancelHand();touching=true; }
        if(!touching)return true;
        int i=dual && e.getX()>=eye?1:0;
        mx=(e.getX()-eye*i-eyeOffset(i))/unit;my=e.getY()/unit;
        if(action==MotionEvent.ACTION_UP){
            updatePress(false);touching=false;performClick();
        }else if(action==MotionEvent.ACTION_DOWN || action==MotionEvent.ACTION_MOVE) updatePress(true);
        return true;
    }
    @Override public boolean performClick(){super.performClick();return true;}
    @Override public boolean onGenericMotionEvent(MotionEvent e){
        if(e.getActionMasked()==MotionEvent.ACTION_SCROLL && page==Page.MAC && control){
            host.input("scroll",.5f,.5f,(int)limit(-e.getAxisValue(MotionEvent.AXIS_VSCROLL)*80,-1200,1200));
            return true;
        }
        return super.onGenericMotionEvent(e);
    }
}
