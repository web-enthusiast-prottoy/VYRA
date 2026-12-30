// VYRA launch studies. Orthographic camera, rounded solids, procedural studio lights.
#include <cmath>
#include <cstdio>
#include <algorithm>
#include <vector>
#include <cstdlib>
using namespace std;
using F=float;
struct V{
 F x,y,z;
 V(F a=0):x(a),y(a),z(a){}
 V(F x,F y,F z=0):x(x),y(y),z(z){}
 V operator+(V b)const{return {x+b.x,y+b.y,z+b.z};}
 V operator-(V b)const{return {x-b.x,y-b.y,z-b.z};}
 V operator*(V b)const{return {x*b.x,y*b.y,z*b.z};}
 V operator/(V b)const{return {x/b.x,y/b.y,z/b.z};}
 F dot(V b)const{return x*b.x+y*b.y+z*b.z;}
 F len()const{return sqrtf(dot(*this));}
 V unit()const{return *this/max(.00001f,len());}
 V rx(F a)const{return {x,y*cosf(a)-z*sinf(a),y*sinf(a)+z*cosf(a)};}
 V ry(F a)const{return {x*cosf(a)+z*sinf(a),y,z*cosf(a)-x*sinf(a)};}
 V rz(F a)const{return {x*cosf(a)-y*sinf(a),x*sinf(a)+y*cosf(a),z};}
};
V absV(V a){return {fabsf(a.x),fabsf(a.y),fabsf(a.z)};}
V hi(V a,V b){return {max(a.x,b.x),max(a.y,b.y),max(a.z,b.z)};}
V lo(V a,V b){return {min(a.x,b.x),min(a.y,b.y),min(a.z,b.z)};}
F sat(F a){return clamp(a,0.f,1.f);}
F sq(F a){return a*a;}
F g(F x){return expf(-x*x);}
F spot(F x,F y){return expf(-x*x-y*y);}
F sm(F a,F b,F t){F j=sat((t-a)/(b-a));return j*j*(3-2*j);}
F ease(F a,F b,F t){F j=sat((t-a)/(b-a));return j*j*j*(j*(j*6-15)+10);}
F out(F a,F b,F t){F j=1-sat((t-a)/(b-a));return 1-sq(j)*j;}
V mix(V a,V b,F t){return a+(b-a)*t;}
V C(unsigned c){return V(c>>16,(c>>8)&255,c&255)/255;}
F noise(int x,int y){unsigned k=unsigned(x)*0x96de1b17u+unsigned(y)*0x4e12c09fu;k^=k>>16;k*=0x45d9f3bu;k^=k>>16;return F(k&65535)/65535.f;}
F sd(F x,F y){return min(0.f,max(x,y))+sqrtf(sq(max(x,0.f))+sq(max(y,0.f)));}
F line(F x,F y,F a,F b,F c,F d){
 F t=sat(((x-a)*(c-a)+(y-b)*(d-b))/(sq(c-a)+sq(d-b)));
 return sqrtf(sq(x-a-t*(c-a))+sq(y-b-t*(d-b)));
}
F mark(F x,F y){
 int i=int(floorf(x/1.65f+2));x-=(i-1.5f)*1.65f;y+=.5f;
 if(i==0)return line(fabsf(x),y,0,0,.44,1);
 if(i==1)return min(line(fabsf(x),y,0,.43,.43,1),line(x,y,0,.43,0,0));
 if(i==2){
 F k=min(line(x,y,-.35,0,-.35,1),line(x,y,-.04,.41,.36,0));
 if(x>.06)return min(k,fabsf(sqrtf(sq(x-.06)+sq(y-.705))-.295f));
 return min(k,line(x,min(y,1.41f-y),-.35,.41,.06,.41));}
 if(i==3)return min(line(fabsf(x),y,0,1,.45,0),line(x,y,-.32,.28,.32,.28));
 return 2;
}
struct Solid{
 V c,u,v,w,b,extent; F r,bev,layer,side;
 V world(V p)const{return u*p.x+v*p.y+w*p.z;}
 V local(V p)const{return {u.dot(p),v.dot(p),w.dot(p)};}
 F map(V p)const{
  V q=absV(p)-b;
  return sd(sd(q.x+r,q.y+r)-r+bev,q.z+bev)-bev;
 }
 bool hit(V p,F& z,V& q,V& n)const{
  if(fabsf(p.x-c.x)>extent.x||fabsf(p.y-c.y)>extent.y||c.z+extent.z<z)return false;
  V o=local(p-c),d={u.z,v.z,w.z},inv=V(1)/V(d.x+1.e-9f,d.y+1.e-9f,d.z+1.e-9f);
  V a=(V()-b-o)*inv,h=(b-o)*inv,l=lo(a,h),m=hi(a,h);
  F t=min(m.x,min(m.y,m.z)),end=max(z,max(l.x,max(l.y,l.z)));
  if(t<end)return false;
  for(int k=0;k<40;k++){
   V pt=o+d*t; F f=map(pt);
   if(f<.00007f){
    z=t;q=pt;V e(.00012,0,0),j(0,.00012,0),i(0,0,.00012);
    n=world(V(map(q+e)-map(q-e),map(q+j)-map(q-j),map(q+i)-map(q-i)).unit());return true;
   }
   t-=f;if(t<end)return false;
  }
  return false;
 }
};
struct Scene{
 vector<Solid> obj;
 int id; F t,move,sw,sz,cy,tilt,roll,turn,bring,sky,join;
 Scene(int num,F time):id(num),t(time){
 move=ease(.015,.68,t);sw=sm(.1,.86,t);sz=1;cy=.086;tilt=roll=turn=bring=0;
 sky=sm(.03,.76,t);join=ease(.01,.34,t);
 int count=id==2?18:1;
 for(int k=0;k<count;k++)for(int s:{-1,1}){
  F l=count==1?0:float(k)/(count-1);
  F a=.514,off=0,dx=0,dy=0,dz=0,twist=0,deep=.096,width=.18,len=.552,rad=.154,bevel=.074;
  if(id==1||id==6){
   F lock=ease(-.14+.055*s,.63+.045*s,t);
   turn=-.83*(1-move);tilt=.24*(1-move);roll=.24*(1-move);
   twist=s*(1-lock)*1.32;dx=s*.74*(1-lock);dy=-s*.18*(1-lock);a+=.33*(1-lock);
   sz=1+.24*(1-move);dz=s*.102;
   if(id==6){
    // Keep the rotating arms clear of the peaks as they settle above the valley.
    sz*=.76+.20*move;
    cy=.386-.20*move;
   }
  }
  if(id==2){
   F lock=ease(-.18+.29*l,.58+.23*l,t);
   F stack=sm(.3,.87,t);
   turn=-1.18+1.05*out(.06,.81,t);tilt=-.52+.43*move;
   roll=-.34*(1-sw);dz=-l*(1.26-.96*stack)+.009*s;
   a+=.36*(1-lock);dx=s*(1-lock)*.24;dy=.26*(1-lock);
   deep=.008;rad=.126;bevel=.0056;sz=1.05+.24*(1-sw);
   off=-.67*(1-sw);
  }
  if(id==3){
   turn=-.38*(1-move);cy=-.86+1.06*ease(-.10,.69,t);
   sz=.89+.11*sw;dz=s*.086;deep=.08;bevel=.04;rad=.14;
  }
  if(id==4){
   F rise=ease(.09+.065*s,.72+.03*s,t);
   turn=.08*(1-move);tilt=-.26*(1-move);roll=.10*(1-move);
   dy=-.055*(1-rise);deep=.06;bevel=.049;rad=.145;dz=.065*s;
   sz=1.13-.13*move;
  }
  if(id==5){
   F grow=out(.33,.75,t);
   width=.145;rad=.143;deep=.143;bevel=.142;len=.145+.446*grow;
   twist=s*.55*(1-grow);dz=s*.03*grow;
   dx=s*.97*(1-join);dy=.55*(1-join);a=.55;
   if(t<.33)dz=s*.03*(1-join);
  }
  F h=len-rad;
  V pos(s*sinf(a)*h+dx,cosf(a)*h-.34f+dy,dz);
  auto orient=[&](V v){return v.ry(twist).rz(-s*a).ry(turn).rx(tilt).rz(roll);};
  Solid o;o.c=pos.ry(turn).rx(tilt).rz(roll)*sz+V(off,cy);o.u=orient({1,0,0});o.v=orient({0,1,0});o.w=orient({0,0,1});
  o.b=V(width,len,deep)*sz;o.r=rad*sz;o.bev=bevel*sz;o.layer=l;o.side=s;
  o.extent=absV(o.u)*o.b.x+absV(o.v)*o.b.y+absV(o.w)*o.b.z;
  obj.push_back(o);
 }
 }
 F ridge(F x,int i)const{
  F amp=.12f;F h=0; x+=i*57;
  for(int j=0;j<9;j++){int k=floorf(x);F u=x-k;h+=amp*((1-u)*noise(k,i)+u*noise(k+1,i)-.5f);amp*=.53f;x*=2.13f;}
  return h*1.32f;
 }
 F horizon(F x)const{return -.479+.12*(1-sky)+.093*x*x;}
 V bg(F x,F y)const{
  F d=x*x+y*y;
  if(id==1){
   V c=C(0x050711)+C(0x10173a)*expf(-d*1.4f);
   c=c+C(0x164759)*spot((x+.81-.45*sw)/.83,(y-.1)/.64)*(.32+.4*move);
   c=c+C(0x522280)*spot((x-.68)/.7,(y+.02)/.53)*.54;
   F h=y+.55;
   c=c+(C(0x085074)*g((x+.27)/.46)+C(0x432084)*g((x-.25)/.34))*g(h/.1)*.36*move;
   return c;
  }
  if(id==2){
   F s=x*.44+y-.08;
   V c=C(0x080807)+C(0x3a281c)*spot(x*.83-.32,s*1.5)*(.6+.23*sw);
   return c+C(0x554034)*spot((x+.45)*1.37,(y+.48)*12)*.33;
  }
  if(id==3||id==6){
   F v=y-horizon(x);
   V c=mix(C(0x080c25),C(0x545cbd),g((v-.09)/.74)*(.45+.55*sky));
   c=mix(c,C(0xe890a3),g(v/.34)*(.35+.65*sky));
   c=c+C(0xffcc7d)*spot(x/(.34+.62*sky),v/.125)*(.36+.34*sky);
   c=c+C(0xffade5)*g(v/.024)*g(x/.74)*.30;
   int u=floorf(x*36),w=floorf(y*36);
   if(noise(u,w)>.93)c=c+V(1)*spot((x*36-u-noise(w,u+13))/.037,(y*36-w-noise(w+4,u))/.037)*sm(.16,.86,v)*.6;
   return c;
  }
  if(id==4){
   F r=sqrtf(sq(x*.91)+sq(y-.09));
   V c=mix(C(0xfaf9f6),C(0xc6cad6),sat(.36+.17*x-.28*y));
   for(int i=0;i<5;i++){
    F e=r-.74f-i*.182f-.57*sm(.17+i*.053,.87+i*.025,t)+.34*(1-out(-.12,.48,t));
    F k=.74*sm(.0,.34,t)+.26;
    c=c+(V(.091)*g(e/.024)-C(0x332b22)*g((e-.067)/.084))*k*sat(.61+.24*x-.27*y);
   }
   return c;
  }
  V c=C(0x020909)+C(0x083f35)*spot(x,y*1.3f)*(.28+.21*join);
  F r=sqrtf(x*x+sq(y+.254)*1.75f);
  for(int i=0;i<3;i++){
   F k=sat((t-.296-.038*i)*1.64f),e=r-(2.65*(1-sq(1-k)));
   c=c+C(0x56ffca)*(.34*g(e/.004)+.13*g(e/.031)+.082*g((e+.11)/.116))*sm(0,.05,k)*(1-k)*g((y+.25)/.77);
  }
  return c+C(0x30edc4)*spot(x*1.45,(y+.25)*11)*g((t-.33)/.09)*.48;
 }
 V surface(V p,V q,V n,const Solid& o,V under)const{
  F x=p.x,y=p.y-cy,s=o.side,L=o.layer,u=q.x/o.b.x,v=q.y/o.b.y;
  F edge=1-sat(n.z),H=n.dot(V(-.53,.72,.55));
  V R=n*(2*n.z)-V(0,0,1);
  F field=R.x+.32*R.y+.25*y+.34*x;
  F sweep=x-.42*y+1.04-1.95*sw;
  F lineLight=.72*g((field+.58)/.064)+.5*g((field-.68)/.11)+.3*g((R.y-.83)/.12);
  if(id==1||id==6){
   F z=sat(.54+.4*v-.22*u);
   V a=s<0?C(0x1bdcea):C(0x383dfe), b=s<0?C(0xb6deff):C(0xc93bfb);
   V glow=mix(a,b,z);
   F rim=sd(fabsf(q.x)-o.b.x+o.r,fabsf(q.y)-o.b.y+o.r)-o.r;
   F caustic=g((rim+.025+.006*sinf(v*4))/.008)+.6*g((rim+.076)/.013);
   F band=sin(3.67*u+3.9*v+3.46*sw+1.72*R.x);
   V c=glow*(.57+.25*band+.16*cosf(v*5-u*3)+.24*g(sweep/.22));
   c=mix(c,under,.20f);
   c=c+mix(a,V(1),.42)*(.28*g((u+.42*v+.25)/.52)+.42*caustic);
   c=c+mix(b,C(0xffffff),.53)*(.24*g((field+.14)/.18)+.38*g((sweep+.22*u)/.17));
   c=c*(1-.54*edge)+glow*edge*.4;
   c=c+V(.85,.97,1)*(lineLight+.54*g((R.y-.54)/.25)+.91*sq(edge)+.27*g((sweep+.15)/.046));
   c=c+mix(C(0x13dffd),C(0xff6ad3),sat(.5+u))*(.7*g((R.x+.84)/.09)+.47*g((R.y+.77)/.08));
   return c;
  }
  if(id==2){
   F spec=field+.45f-.89*sw+.21*L;
   F edgeBand=.44+.44*sin(9*L+11*y+2.6*sw+5*x);
   V metal=mix(C(0x9e5535),C(0xffd398),sat(.5+H));
   V c=metal*(.08+.44*edgeBand+.38*sat(H+.17));
   c=c+C(0xffdeac)*(.62*g((spec+.28)/.14)+.65*g((spec-.41)/.033)+.18*g((R.y-.35)/.23));
   c=c+C(0xfff6da)*(lineLight*.84+.62*sq(edge)+.26*g((sweep-.29)/.18));
   if(L==0)c=c+V(.06,.036,.012)*sinf(420*q.y+7*q.x);
   return c*(1-.50*L)*(.70+.22*sw);
  }
  if(id==3){
   F k=sat(-y*1.3+.22+.19*R.y+.17*u);
   V c=mix(C(0x282569),C(0xf27b95),k);
   c=mix(c,C(0xffdcab),g((y+.25)/.12)*.65);
   c=c+C(0x8898f9)*g((y+.04+.07*s*u)/.37)*.37;
   c=c+C(0x848cca)*(.28*g((field-.2)/.32)+.25*g(sweep/.25));
   return c+V(.96,.88,.75)*(.74*lineLight+.44*edge+.28*g((R.y-.65)/.3));
  }
  if(id==4){
   F rise=ease(.09+.065*s,.72+.03*s,t);
   F ao=(s<0?g((x-.17*y-.04)/.21)*sm(.11,-.35,y):0);
   V c=mix(C(0x9b9aaf),C(0xfffdf8),sat(.41+.53*H+.16*y-.075*x));
   c=c-C(0x4a443f)*ao*rise+V(.1)*g((R.y-.45)/.5)+V(.09)*g(sweep/.29)*rise;
   return mix(c,C(0x919fe1),.23*sm(.03,-.45,y))* (.92+.08*rise);
  }
  F r=field+.34*sinf(3.2*v+sw);
  F stripe=g((r-.26)/.32)+.72*g((r+.8)/.22);
  V c=mix(C(0x052426),C(0x2ce8b1),.66*stripe+.28*g((R.y-.31)/.4));
  c=c+C(0xb8ffed)*(.68*lineLight+.72*g((r+.44)/.084)+.78*g((R.y-.78)/.2)+.66*sq(edge));
  return c+C(0xb3fff2)*(.32*g((r-.06)/.2)+.63*g((v+1-2.2*out(.32,.92,t))/.31)+.4*g(sweep/.19));
 }
 V pixel(F x,F y)const{
  V p(x,y),c=bg(x,y);
  F z=-100;
  if(id==4)for(auto& o:obj){
    F k=sm(.02,.68,t);
    V a=o.local(p-o.c-V(.055,-.086)*k);
    F r=o.r,d=sd(fabsf(a.x)-o.b.x+r,fabsf(a.y)-o.b.y+r)-r;
    c=c-C(0x484035)*(.52*g(max(d,0.f)/(.026+.104*k))+.18*g(max(d,0.f)/.028))*(.36+.44*k);
  }
  if(id==5)for(auto& o:obj){
    V a=o.local(p-o.c);
    F d=sd(fabsf(a.x)-o.b.x+o.r,fabsf(a.y)-o.b.y+o.r)-o.r;
    c=c+C(0x19e6bd)*(.24*g(d/.021)+.14*g(d/.16));
  }
  if(id==2){
   V closestQ,closestN;const Solid* nearest=nullptr;
   for(auto& o:obj)if(o.hit(p,z,closestQ,closestN))nearest=&o;
   if(nearest)c=surface(p,closestQ,closestN,*nearest,c);
  }else for(auto& o:obj){
    V q,n;
    if(o.hit(p,z,q,n))c=surface(p,q,n,o,c);
  }
  if(id==3||id==6){
   F v=y-horizon(x);
   c=c+C(0xff8e61)*spot(x/.64,v/.10)*(.65-.46*sky);
   for(int i=0;i<5;i++){
    F h=horizon(x)-.04*i+(.026+i*.006)*cosf(x*5+i*2.5)+.25*(1-sky)*i*.14;
    if(y>h+.41)continue;
    h+=ridge(x*1.6+2*i,i);
    if(y<h){
     V m=mix(C(0x9c607b),C(0x0a0d23),sm(-.5,3.9,i));
     c=mix(m,C(0x070c21),sm(0,.21,h-y));
     c=c+C(0xff957e)*spot(x/.53,(y+.458)/.131)*(.5-.1*i);
    }
   }
  }
  F word=sm(.45,.79,t);
  F yy=(id==3||id==6?-.773f:-.65f)-.026f*(1-word);
  if(fabsf(y-yy)<.074&&fabsf(x)<.43&&word>0){
   F scale=id==2?.086:.076;
   F d=mark(x/scale,(y-yy)/scale);
   V ink=id==4?C(0x4c4b59):id==2?C(0xffdeb0):id==5?C(0xc9fff1):C(0xf6f7ff);
   c=mix(c,ink,sm(.086,.045,d)*word);
  }
  return c;
 }
};
int main(int argc,char**argv){
 int id=atoi(argv[1]),w=atoi(argv[2]),h=w*9/20,frames=atoi(argv[3]),ss=atoi(argv[4]);
 vector<unsigned char> pix(w*h*3);
 for(int f=0;f<frames;f++){
  F t=frames==1?atof(argv[5]):F(f)/(frames-1);
  Scene scene(id,t);
  #pragma omp parallel for schedule(dynamic,4)
  for(int j=0;j<h;j++)for(int i=0;i<w;i++){
   V color;
   for(int a=0;a<ss;a++)for(int b=0;b<ss;b++){
    F x=(2*(i+(a+.5f)/ss)-w)/h,y=1-2*(j+(b+.5f)/ss)/h;
    color=color+lo(V(1),hi(0,scene.pixel(x,y)));
   }
   F grain=(noise(i,j)-.5f)*.011;
   color=lo(V(1),hi(0,color/(ss*ss)+grain))*255;
   int k=(j*w+i)*3;pix[k]=color.x+.5;pix[k+1]=color.y+.5;pix[k+2]=color.z+.5;
  }
  fwrite(pix.data(),1,pix.size(),stdout);
 }
}
