package dev.airdesk.vr

object Shaders {
    /** Full-screen triangle strip; vP = -1..1 */
    const val SCREEN_V = """#version 300 es
in vec2 aPos; out vec2 vP;
void main(){ vP = aPos*2.0; gl_Position = vec4(aPos*2.0, 0.0, 1.0); }"""

    private const val EQUIRECT = """
const float PI = 3.14159265;
vec2 equirect(vec3 d){ return vec2(atan(d.x, -d.z)/(2.0*PI)+0.5, asin(clamp(d.y,-1.0,1.0))/PI+0.5); }
"""

    private const val LIVE_ENV = """
float wHash(vec3 p){ uvec3 q=uvec3(ivec3(floor(p)))*uvec3(1597334673u,3812015801u,2798796415u); uint n=(q.x^q.y^q.z)*1597334673u; n^=n>>15; n*=2246822519u; n^=n>>13; return float(n)/4294967295.0; }
float wNoise(vec3 p){ vec3 i=floor(p), f=fract(p); f=f*f*(3.0-2.0*f);
  return mix(mix(mix(wHash(i),wHash(i+vec3(1,0,0)),f.x),mix(wHash(i+vec3(0,1,0)),wHash(i+vec3(1,1,0)),f.x),f.y),
             mix(mix(wHash(i+vec3(0,0,1)),wHash(i+vec3(1,0,1)),f.x),mix(wHash(i+vec3(0,1,1)),wHash(i+vec3(1,1,1)),f.x),f.y),f.z); }
float wMotes(vec3 d, float scale, vec3 vel, float t, float thresh){
  vec3 p = d * scale + vel * t;
  vec3 i = floor(p), f = fract(p);
  float h = wHash(i); if(h < thresh) return 0.0;
  vec3 c = 0.28 + 0.44 * vec3(wHash(i+11.0), wHash(i+23.0), wHash(i+37.0));
  c += 0.12 * sin(t * 1.6 + vec3(h * 41.0, h * 53.0, h * 67.0));
  float r = length(f - c);
  return smoothstep(0.32, 0.04, r) * (0.45 + 0.55 * sin(t * 2.5 + h * 59.0));
}
vec2 clampEqui(vec2 uv){ return vec2(uv.x, clamp(uv.y, 0.001, 0.999)); }
vec3 liveEnv(sampler2D envTex, vec3 d, int kind, float t){
  vec2 uv = equirect(d);
  vec2 duv = vec2(0.0);
  vec3 addCol = vec3(0.0);
  float mulCol = 1.0;

  if(kind == 0){ // Lake: animated shoreline water ripples, sun glints, slow sky cloud drift & twinkling stars
    if(d.y < -0.004){
      float wt = min(40.0, 1.0 / max(-d.y, 0.015));
      vec2 wp = d.xz * wt;
      float w1 = sin(wp.x * 2.4 + wp.y * 1.1 + t * 1.6);
      float w2 = cos(wp.y * 3.1 - wp.x * 1.3 - t * 2.1);
      float damp = min(1.0, 6.0 / wt) * smoothstep(-0.004, -0.05, d.y);
      duv = vec2(w1 * 0.0032 + w2 * 0.0018, w2 * 0.0045) * damp;
      vec3 sunDir = normalize(vec3(0.28, 0.07, -1.0));
      float sunCol = pow(max(dot(normalize(vec3(d.x, 0.0, d.z)), normalize(vec3(sunDir.x, 0.0, sunDir.z))), 0.0), 16.0);
      float glint = smoothstep(0.84, 0.99, 0.5 + 0.5 * w1 * w2) * sunCol * damp;
      addCol += vec3(1.0, 0.72, 0.45) * glint * 0.55;
    } else if(d.y > 0.05){
      float cloud = wNoise(vec3(d.xz / (d.y + 0.18) * 1.6, 0.0) + vec3(t * 0.025, 0.0, t * 0.012));
      mulCol = 1.0 + (cloud - 0.5) * 0.08 * smoothstep(0.05, 0.35, d.y);
      addCol += vec3(0.9, 0.94, 1.0) * wMotes(d, 72.0, vec3(0.0), t * 0.5, 0.985) * smoothstep(0.35, 0.85, d.y) * 0.35;
    }
  } else if(kind == 1){ // Moon: subtle twinkling starfield & cosmic nebula breath
    if(d.y > 0.04){
      float tw = wMotes(d, 90.0, vec3(0.0), t * 0.4, 0.982) * smoothstep(0.05, 0.30, d.y);
      float dust = wNoise(d * 3.5 + vec3(t * 0.012, -t * 0.008, t * 0.01));
      addCol += vec3(0.78, 0.88, 1.0) * tw * 0.45 + vec3(0.04, 0.05, 0.09) * dust * smoothstep(0.06, 0.5, d.y);
    }
  } else if(kind == 2){ // Dunes: desert horizon heat shimmer & golden blowing sand wisps
    float horiz = exp(-abs(d.y) * 18.0);
    duv.y = sin(d.y * 190.0 - t * 4.5 + d.x * 16.0) * 0.0014 * horiz;
    duv.x = cos(d.y * 120.0 + t * 2.2) * 0.0010 * horiz;
    float sand = wNoise(d * 5.2 + vec3(-t * 0.45, t * 0.06, t * 0.15));
    float wisp = smoothstep(0.58, 0.92, sand) * smoothstep(0.25, -0.35, d.y);
    addCol += vec3(0.95, 0.72, 0.50) * wisp * 0.11;
  } else if(kind == 4){ // Forest: swaying canopy wind, dappled sunbeams & golden fireflies
    float canopy = smoothstep(-0.12, 0.25, d.y);
    duv.x = sin(d.y * 20.0 + d.x * 14.0 + t * 1.1) * 0.0018 * canopy;
    duv.y = cos(d.z * 16.0 - t * 0.85) * 0.0012 * canopy;
    float rayGlow = wNoise(d * 4.0 + vec3(t * 0.05, t * 0.02, -t * 0.04));
    float firefly = wMotes(d, 34.0, vec3(0.18, -0.09, 0.12), t, 0.962) * smoothstep(0.65, -0.45, d.y);
    addCol += vec3(1.0, 0.86, 0.42) * firefly * 0.55 + vec3(0.14, 0.16, 0.08) * (rayGlow - 0.5) * 0.12 * smoothstep(0.0, 0.5, d.y);
  } else if(kind == 5){ // Meadow: rolling grass waves, gentle sky cloud breath & bright sunlit pollen
    float grass = smoothstep(0.12, -0.15, d.y);
    duv.x = sin(d.x * 26.0 + d.z * 18.0 - t * 2.1) * 0.0024 * grass;
    duv.y = cos(d.x * 18.0 - t * 1.7) * 0.0012 * grass;
    float pollen = wMotes(d, 42.0, vec3(0.28, -0.06, -0.18), t, 0.965);
    float gust = wNoise(vec3(d.xz * 3.8, 0.0) - vec3(t * 0.35, 0.0, t * 0.15));
    mulCol = 1.0 + (gust - 0.5) * 0.10 * grass;
    addCol += vec3(1.0, 0.95, 0.68) * pollen * 0.42;
  } else if(kind == 6){ // Rocks: misty ocean spray/canyon breeze & lively water reflection shimmer
    float low = smoothstep(0.06, -0.18, d.y);
    duv.x = sin(d.y * 55.0 - t * 1.9 + d.x * 12.0) * 0.0020 * low;
    duv.y = cos(d.x * 32.0 + t * 2.4) * 0.0014 * low;
    float mist = smoothstep(0.55, 0.88, wNoise(d * 4.5 + vec3(-t * 0.25, t * 0.04, t * 0.12)));
    float spray = wMotes(d, 56.0, vec3(-0.35, -0.10, 0.15), t, 0.972) * low;
    addCol += vec3(0.55, 0.68, 0.78) * mist * 0.09 * smoothstep(0.35, -0.3, d.y) + vec3(0.85, 0.92, 1.0) * spray * 0.28;
  } else if(kind == 7){ // Winter night: layered 3D falling snow + gentle water ripple under bridge
    float snow1 = wMotes(d, 40.0, vec3(0.10, 0.38, 0.06), t, 0.938);
    float snow2 = wMotes(d + vec3(0.37, 0.19, 0.61), 68.0, vec3(-0.08, 0.26, 0.05), t, 0.948) * 0.65;
    if(d.y < -0.02){
      float wt = smoothstep(-0.02, -0.16, d.y);
      duv.x = sin(d.y * 80.0 - t * 2.0 + d.x * 18.0) * 0.0020 * wt;
    }
    addCol += vec3(0.88, 0.93, 1.0) * (snow1 + snow2) * 0.55;
  } else if(kind == 8){ // Open sky: serene drifting high-altitude clouds & radiant solar shimmer
    float skyDrift = wNoise(d * 3.2 + vec3(-t * 0.06, t * 0.015, t * 0.04));
    float horizonBreeze = smoothstep(0.25, -0.15, d.y);
    duv.x = sin(d.y * 14.0 + t * 0.45) * 0.0012;
    mulCol = 1.0 + (skyDrift - 0.5) * 0.10;
    addCol += vec3(0.95, 0.97, 1.0) * smoothstep(0.62, 0.95, skyDrift) * 0.08 * (1.0 - horizonBreeze * 0.4);
  }

  vec3 base = textureLod(envTex, clampEqui(uv + duv), 0.0).rgb * mulCol;
  if(kind == 7){
    float warm = clamp((base.r - base.b) * 2.0, 0.0, 1.0);
    base *= 1.0 + warm * 0.10 * sin(t * 3.4 + d.x * 15.0 + d.z * 9.0);
  }
  return clamp(base + addCol, 0.0, 1.0);
}
"""

    /** Samples the environment (equirectangular texture or live rear camera frame). */
    const val SKY_F = """#version 300 es
precision highp float;
in vec2 vP; out vec4 o;
uniform sampler2D uEnv; uniform mat4 uHead; uniform vec4 uTan; uniform float uFade, uTime;
uniform int uCamera, uLiveKind; uniform vec2 uCamTan; uniform int uFlip; uniform int uMirror; uniform mat3 uCamReproj;
$EQUIRECT
$LIVE_ENV
void main(){
  vec2 t = mix(uTan.xy, uTan.zw, vP*0.5+0.5);
  if(uCamera==1){
    vec3 cv = uCamReproj * vec3(t, -1.0);
    vec2 cTan = cv.xy / max(-cv.z, 0.05);
    vec2 uv = cTan / uCamTan * 0.5 + 0.5;
    vec2 inside = smoothstep(vec2(-0.004), vec2(0.025), uv) * smoothstep(vec2(-0.004), vec2(0.025), 1.0 - uv);
    float inMask = inside.x * inside.y;
    vec2 suv = clamp(vec2(uv.x, 1.0 - uv.y), vec2(0.002), vec2(0.998));
    if(uMirror==1) suv.x = 1.0 - suv.x;
    if(uFlip==1) suv = 1.0 - suv;
    vec3 sharp = textureLod(uEnv, suv, 0.0).rgb;
    vec3 amb = textureLod(uEnv, suv, 4.5).rgb * 0.42;
    o = vec4(mix(amb, sharp, inMask) * uFade, 1.0);
  } else {
    vec3 d = normalize(mat3(uHead)*vec3(t,-1.0));
    if(uCamera==2){
      vec4 c = textureLod(uEnv, equirect(d), 0.0);
      if(c.a<0.99){
        vec2 uv = equirect(d);
        for(float l=4.0;l<11.5;l+=1.5){ vec4 s = textureLod(uEnv, uv, l); c += (1.0-c.a)*s*min(1.0,0.35+s.a); }
        c.rgb = mix(vec3(0.16,0.165,0.18), c.rgb/max(c.a,0.004), smoothstep(0.0,0.05,c.a));
      }
      o = vec4(c.rgb*uFade, 1.0);
    } else {
      o = vec4(liveEnv(uEnv, d, uLiveKind, uTime)*uFade, 1.0);
    }
  }
}"""

    /** Virtual environment over the real world: a soft-edged window starting from the gaze direction. */
    const val BLEND_F = """#version 300 es
precision highp float;
in vec2 vP; out vec4 o;
uniform sampler2D uEnv; uniform mat4 uHead; uniform vec4 uTan; uniform float uFade, uAmount, uTime; uniform vec3 uCenter;
uniform int uLiveKind;
$EQUIRECT
$LIVE_ENV
void main(){
  vec2 t = mix(uTan.xy, uTan.zw, vP*0.5+0.5);
  vec3 d = normalize(mat3(uHead)*vec3(t,-1.0));
  float ang = acos(clamp(dot(d,uCenter),-1.0,1.0));
  float edge = uAmount*3.75;
  float a = 1.0-smoothstep(edge-0.6, edge, ang);
  if(a<=0.002) discard;
  o = vec4(liveEnv(uEnv, d, uLiveKind, uTime)*uFade, a);
}"""

    /** Paints the live camera frame into the surround texture using the direction it was captured from. */
    const val ROOM_F = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 vP; out vec4 o; uniform samplerExternalOES uTex; uniform mat4 uLive; uniform vec4 uLens;
uniform int uFlip; uniform int uMirror;
void main(){
  float az=vP.x*3.14159265, el=vP.y*1.57079633; vec3 d=vec3(sin(az)*cos(el),sin(el),-cos(az)*cos(el));
  vec3 v = transpose(mat3(uLive))*d; if(v.z>-0.05) discard;
  vec2 p = vec2(uLens.z+uLens.x*v.x/-v.z, uLens.w-uLens.y*v.y/-v.z);
  vec2 e = smoothstep(vec2(0.0),vec2(0.06),p)*smoothstep(vec2(0.0),vec2(0.06),1.0-p);
  float a = e.x*e.y; if(a<=0.0) discard;
  vec2 sp = p;
  if(uMirror==1) sp.x = 1.0-sp.x;
  if(uFlip==1) sp = 1.0-sp;
  o = vec4(texture(uTex,sp).rgb*a, a);
}"""

    /** What the camera sees right now, at full sharpness without the intermediate texture. */
    // ARCore supplies display-correct texture corners. Use the identical transform for
    // the headset, phone background and the image handed to the landmark detector.
    const val HAND_F = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 vP; out vec4 o;
uniform samplerExternalOES uTex;
uniform vec2 uUv[4];
uniform vec4 uView, uBounds;
uniform int uFlip, uMirror, uReadback;
uniform float uFade;
uniform mat3 uCamReproj;
void main(){
  vec2 p = vP*0.5+0.5;
  if(uReadback==1) {
    p.y=1.0-p.y;
    p = (mix(uView.xy,uView.zw,p)-uBounds.xy)/(uBounds.zw-uBounds.xy);
    if(any(lessThan(p,vec2(0.0))) || any(greaterThan(p,vec2(1.0)))) discard;
    if(uFlip==1) p=1.0-p;
    if(uMirror==1) p.x=1.0-p.x;
    vec2 uv=mix(mix(uUv[0],uUv[1],p.x),mix(uUv[2],uUv[3],p.x),p.y);
    o=vec4(texture(uTex,uv).rgb*uFade,1.0);
    return;
  }
  vec2 t = mix(uView.xy, uView.zw, p);
  vec3 cv = uCamReproj * vec3(t, -1.0);
  vec2 rp = cv.xy / max(-cv.z, 0.05);
  vec2 fp = (rp - uBounds.xy) / (uBounds.zw - uBounds.xy);
  if(any(lessThan(fp,vec2(0.0))) || any(greaterThan(fp,vec2(1.0)))) {
    vec2 cp = clamp(fp, vec2(0.002), vec2(0.998));
    if(uFlip==1) cp=1.0-cp;
    if(uMirror==1) cp.x=1.0-cp.x;
    vec2 cuv=mix(mix(uUv[0],uUv[1],cp.x),mix(uUv[2],uUv[3],cp.x),cp.y);
    vec2 dist = max(vec2(0.0), max(-fp, fp - 1.0));
    float fade = exp(-dot(dist, dist) * 18.0) * 0.45;
    o = vec4(texture(uTex, cuv).rgb * fade * uFade, 1.0);
    return;
  }
  if(uFlip==1) fp=1.0-fp;
  if(uMirror==1) fp.x=1.0-fp.x;
  vec2 uv=mix(mix(uUv[0],uUv[1],fp.x),mix(uUv[2],uUv[3],fp.x),fp.y);
  o=vec4(texture(uTex,uv).rgb*uFade,1.0);
}"""

    const val WALL_V = """#version 300 es
in vec2 aPos; out vec2 vP; uniform mat4 uModel, uViewProj;
void main(){ vP=aPos; gl_Position=uViewProj*uModel*vec4(aPos.x,0.0,aPos.y,1.0); }"""
    const val WALL_F = """#version 300 es
precision highp float;
in vec2 vP; out vec4 o; uniform float uAlpha;
void main(){
  float r = length(fract(vP/0.12)-0.5)*0.12; float w = fwidth(r)+0.0005;
  o = vec4(0.75,0.88,1.0,(0.07+0.75*(1.0-smoothstep(0.007,0.007+w,r)))*uAlpha);
}"""

    const val QUAD_V = """#version 300 es
in vec2 aPos; out vec2 vP; out vec2 vUv; out vec3 vW;
uniform mat4 uModel, uViewProj; uniform vec2 uSize; uniform float uPad; uniform vec3 uEye;
void main(){
  vP = aPos*(uSize+2.0*uPad); vUv = vP/uSize+0.5;
  vec4 w = uModel*vec4(vP,0.0,1.0); vW = w.xyz-uEye; gl_Position = uViewProj*w;
}"""

    const val SOLID = 0
    const val IMAGE = 1
    const val GLASS = 2
    const val SHADOW = 3
    const val RING = 4
    const val VOICE = 5

    fun quadF(external: Boolean) = """#version 300 es
${if (external) "#extension GL_OES_EGL_image_external_essl3 : require" else ""}
precision highp float;
in vec2 vP; in vec2 vUv; in vec3 vW; out vec4 o;
uniform int uMode; uniform vec2 uSize; uniform float uRadius, uAlpha, uHover, uParam, uPad, uFade;
uniform vec4 uColor; uniform vec4 uVoice; uniform vec2 uHit; uniform mat4 uTexM;
uniform ${if (external) "samplerExternalOES" else "sampler2D"} uTex;
uniform sampler2D uEnv; uniform int uCamera; uniform vec2 uCamTan; uniform mat4 uHeadInv;
uniform int uFlip; uniform int uMirror; uniform mat3 uCamReproj;
$EQUIRECT
float box(vec2 p, vec2 b, float r){ vec2 q=abs(p)-b+r; return length(max(q,0.0))+min(max(q.x,q.y),0.0)-r; }
vec3 blurred(vec3 w){
  if(uCamera==1){
    vec3 v = mat3(uHeadInv)*w;
    vec3 cv = uCamReproj * vec3(v.xy/max(-v.z,0.01), -1.0);
    vec2 uv = clamp(cv.xy/max(-cv.z,0.01)/uCamTan*0.5+0.5, 0.0, 1.0);
    vec2 suv = vec2(uv.x, 1.0-uv.y);
    if(uMirror==1) suv.x = 1.0-suv.x;
    if(uFlip==1) suv = 1.0-suv;
    return textureLod(uEnv, suv, 5.5).rgb;
  }
  vec4 e = textureLod(uEnv, equirect(normalize(w)), 6.0); return e.rgb/max(e.a,0.05);
}
vec4 image(vec2 uv){
  ${
        if (external) """
  vec2 dx=dFdx(uv), dy=dFdy(uv); vec4 s=vec4(0.0);
  s+=texture(uTex,(uTexM*vec4(clamp(uv+dx*0.125+dy*0.375,0.0,1.0),0.0,1.0)).xy);
  s+=texture(uTex,(uTexM*vec4(clamp(uv-dx*0.125-dy*0.375,0.0,1.0),0.0,1.0)).xy);
  s+=texture(uTex,(uTexM*vec4(clamp(uv+dx*0.375-dy*0.125,0.0,1.0),0.0,1.0)).xy);
  s+=texture(uTex,(uTexM*vec4(clamp(uv-dx*0.375+dy*0.125,0.0,1.0),0.0,1.0)).xy);
  return vec4(s.rgb*0.25,1.0);"""
        else "return texture(uTex, vec2(uv.x,1.0-uv.y), -0.6);"
    }
}
void main(){
  vec2 b = uSize*0.5; float d = box(vP,b,min(uRadius,min(b.x,b.y)));
  float aa = max(fwidth(d),1e-5); float m = 1.0-smoothstep(-aa,aa*0.2,d);
  vec4 c = uColor;
  if(uMode==$SHADOW){ float s = 1.0-smoothstep(-uPad*0.5,uPad,d); o = vec4(0.0,0.0,0.0,s*s*uColor.a*uAlpha); return; }
  if(uMode==$RING){
    float r = length(vP); float w = fwidth(r); float R=b.x;
    float ring = smoothstep(R*0.72-w,R*0.72,r)*(1.0-smoothstep(R-w,R,r));
    float a = atan(vP.x,vP.y)/(2.0*PI); a = a<0.0?a+1.0:a;
    o = vec4(uColor.rgb, ring*(a<uParam?1.0:0.22)*uColor.a*uAlpha); return;
  }
  if(uMode==$VOICE){
    // One quad per eye. The moving light stays behind the stationary prism.
    float time = uVoice.x;
    float level = uVoice.y;
    float listening = uVoice.z;
    float working = uVoice.w;
    vec2 p = vP / b.x;
    float r = length(p);
    float phase = time * (1.8 + listening * 2.7);
    float pulse = 0.5 + 0.5 * sin(phase);
    float radius = 0.61 + 0.022 * pulse + listening * (0.02 * pulse + 0.06 * level);
    float edge = r - radius;
    float feather = max(fwidth(r), 0.006);
    float disc = 1.0 - smoothstep(-feather, feather, edge);
    float glow = exp(-max(edge, 0.0) * 8.0) * (1.0 - smoothstep(0.82, 1.0, r));
    vec2 light = vec2(cos(time * 3.4), sin(time * 3.4));
    float sweep = pow(max(dot(p / max(r, 0.001), light), 0.0), 6.0);
    float rim = exp(-abs(edge) * 37.0);
    vec3 tint = uColor.rgb;
    vec3 base = mix(vec3(0.035, 0.09, 0.22), tint, 0.4 + 0.22 * p.y);
    base += vec3(0.28, 0.37, 0.45) * exp(-dot(p - vec2(-0.18, 0.22), p - vec2(-0.18, 0.22)) * 7.0);
    base += rim * (0.55 + working * sweep * 0.85);
    vec4 logo = image(clamp(p * 1.12 + 0.5, 0.0, 1.0));
    base = base * (1.0 - logo.a) + logo.rgb;
    float wave = listening * exp(-abs(edge - 0.045 - level * 0.13) * 50.0);
    float orbit = working * sweep * exp(-abs(edge - 0.055) * 38.0);
    float halo = glow * (0.20 + 0.12 * pulse + 0.34 * level + 0.28 * working * sweep);
    o = vec4(mix(tint + wave * 0.6 + orbit, base, disc), max(disc, halo + wave * 0.45 + orbit) * uAlpha);
    return;
  }
  if(uMode==$IMAGE){ vec4 t=image(vUv); ${if (external) "" else "if(t.a>0.001) t.rgb/=t.a;"} c = t*uColor; }
  if(uMode==$GLASS){
    vec3 g = blurred(vW)*uFade; float l = dot(g,vec3(0.3,0.59,0.11));
    g = mix(vec3(l),g,1.25)*0.72 + 0.085;
    g /= 1.0+1.5*max(dot(g,vec3(0.3,0.59,0.11))-0.30,0.0);
    g = mix(g, uColor.rgb, uColor.a);
    float wdt = max(0.0035, aa*1.2); float rim = smoothstep(-wdt,-wdt*0.2,d);
    float ny = abs(vP.y)/b.y; g += rim*(0.10+0.34*ny*ny);
    g += 0.035*(vP.y/b.y);
    c = vec4(g, 0.94);
  }
  if(uHover>0.001){ float h = length(vP-uHit)/max(0.09, min(b.x,b.y)*1.3); c.rgb += uHover*(0.07+0.20*exp(-h*h))*max(c.a,0.0); if(uMode==$SOLID) c.a=max(c.a,uHover*0.16); }
  o = vec4(c.rgb, c.a*m*uAlpha);
}"""

    const val LENS_V = """#version 300 es
in vec2 aPos; in vec3 aUv; out vec3 vUv;
void main(){ vUv=aUv; gl_Position=vec4(aPos,0.0,1.0); }"""

    const val LENS_F = """#version 300 es
precision highp float;
in vec3 vUv; out vec4 o; uniform sampler2D uTex;
void main(){
  vec2 uv = clamp(vUv.xy,0.001,0.999);
  vec2 t = vec2((uv.x+vUv.z)*0.5,uv.y);
  vec2 dx = dFdx(t)*0.25, dy = dFdy(t)*0.25;
  vec3 c = texture(uTex,t+dx+dy).rgb+texture(uTex,t-dx-dy).rgb+texture(uTex,t+dx-dy).rgb+texture(uTex,t-dx+dy).rgb;
  o = vec4(c*0.25,1.0);
}"""

    /** Procedural Lake, Moon, and Dunes equirectangular environments. */
    const val ENV_F = """#version 300 es
precision highp float; precision highp int;
in vec2 vP; out vec4 o; uniform int uKind; uniform int uThumb;
const float PI=3.14159265;
float hash(vec3 p){ uvec3 q=uvec3(ivec3(floor(p)))*uvec3(1597334673u,3812015801u,2798796415u); uint n=(q.x^q.y^q.z)*1597334673u; n^=n>>15; n*=2246822519u; n^=n>>13; return float(n)/4294967295.0; }
float noise(vec3 p){ vec3 i=floor(p),f=fract(p); f=f*f*f*(f*(f*6.0-15.0)+10.0);
  return mix(mix(mix(hash(i),hash(i+vec3(1,0,0)),f.x),mix(hash(i+vec3(0,1,0)),hash(i+vec3(1,1,0)),f.x),f.y),
             mix(mix(hash(i+vec3(0,0,1)),hash(i+vec3(1,0,1)),f.x),mix(hash(i+vec3(0,1,1)),hash(i+vec3(1,1,1)),f.x),f.y),f.z); }
float fbm(vec3 p,int n){ float a=0.5,s=0.0; for(int i=0;i<n;i++){ s+=a*noise(p); p=p*2.03+17.1; a*=0.5; } return s; }
float ridged(vec3 p,int n){ float a=0.5,s=0.0; for(int i=0;i<n;i++){ float v=1.0-abs(2.0*noise(p)-1.0); s+=a*v*v; p=p*2.07+9.7; a*=0.5; } return s; }
float stars(vec3 d,float dens){ vec3 p=d*170.0; vec3 i=floor(p); float h=hash(i); if(h<dens) return 0.0;
  vec3 c=i+0.3+0.4*vec3(hash(i+7.0),hash(i+13.0),hash(i+29.0)); float r=length(p-c); return (1.0-smoothstep(0.0,0.38,r))*(0.25+0.75*hash(i+41.0)); }

vec3 lakeSky(vec3 d){
  vec3 sun=normalize(vec3(0.28,0.07,-1.0)); float y=max(d.y,0.0); float sd=max(dot(d,sun),0.0);
  vec3 c=mix(vec3(0.94,0.63,0.46),vec3(0.50,0.50,0.66),smoothstep(0.0,0.22,y));
  c=mix(c,vec3(0.15,0.22,0.42),smoothstep(0.12,0.75,y));
  c+=vec3(1.0,0.55,0.25)*(pow(sd,7.0)*0.28+pow(sd,60.0)*0.35);
  vec3 q=vec3(d.xz/(y+0.16),0.0)*1.1; float cl=smoothstep(0.50,0.80,fbm(vec3(q.x*0.7,q.y*1.5,3.0),6));
  vec3 cc=mix(vec3(0.60,0.50,0.60),vec3(1.0,0.76,0.60),pow(sd,2.0));
  c=mix(c,cc,cl*0.62*smoothstep(0.02,0.18,y));
  return c+stars(d,0.9975)*smoothstep(0.45,0.9,y)*0.6;
}
vec3 lakeLand(vec3 d){
  vec3 c=lakeSky(d); vec2 a=normalize(d.xz); float e=d.y/length(d.xz); float az=atan(d.x,-d.z);
  for(int i=0;i<4;i++){
    float f=float(i); vec3 p=vec3(a*(2.2+f*1.5),f*11.3);
    float h=(0.30-f*0.065)*ridged(p,7)*(0.6+0.7*noise(vec3(a*1.3,f*5.0)));
    if(i==0) h+=0.21*exp(-pow((az+0.42)*2.9,2.0))*(0.86+0.22*ridged(p*2.5,5));
    if(i==3) h=0.018+0.028*noise(vec3(a*9.0,2.0))+0.016*abs(fract(az*90.0+noise(vec3(a*60.0,1.0)))-0.5)*noise(vec3(a*170.0,4.0))*2.0;
    float w=0.0012; float m=1.0-smoothstep(h-w,h+w,e);
    float tex=ridged(vec3(a*(9.0+f*3.0),e*9.0+f*4.0),6);
    vec3 rock=mix(vec3(0.46,0.40,0.53),vec3(0.07,0.10,0.14),f/3.0)*(0.62+0.65*tex);
    if(i<2){ float sn=smoothstep(0.11+0.04*f,0.20,e+0.09*(tex-0.5)); rock=mix(rock,vec3(0.97,0.79,0.76)*(0.55+0.65*tex),sn*0.85); }
    float haze=(1.0-f/3.4)*0.42+0.30*exp(-e*28.0)*(1.0-f/3.2);
    c=mix(c,mix(rock,vec3(0.87,0.64,0.58),haze),m);
  }
  return c;
}
vec3 lake(vec3 d){
  if(d.y>=0.0) return lakeLand(d);
  float t=1.0/max(-d.y,0.004); vec2 p=d.xz*t; float k=min(1.0,9.0/t);
  vec2 n=vec2(noise(vec3(p*vec2(2.2,6.0),1.0))-0.5,noise(vec3(p*vec2(2.2,6.0),8.0))-0.5)*0.10*k+(vec2(fbm(vec3(p*0.6,2.0),4))-0.47)*0.05;
  vec3 r=normalize(vec3(d.x+n.x,-d.y+0.004+abs(n.y)*0.5,d.z+n.y)); float fr=0.30+0.62*pow(1.0-(-d.y),3.0);
  return mix(vec3(0.03,0.07,0.11),lakeLand(r)*0.92,fr);
}
vec3 moon(vec3 d){
  vec3 c=vec3(0.004,0.005,0.009)+stars(d,0.9945)*vec3(0.95,0.97,1.0);
  float mw=exp(-pow(dot(d,normalize(vec3(0.5,0.55,0.4)))*3.6,2.0)); c+=mw*fbm(d*5.0,6)*vec3(0.10,0.10,0.14);
  vec3 ed=normalize(vec3(-0.34,0.44,-1.0)); float R=0.125; vec3 er=normalize(cross(vec3(0,1,0),ed)), eu=cross(ed,er);
  vec2 q=vec2(dot(d,er),dot(d,eu))/R; float q2=dot(q,q);
  if(dot(d,ed)>0.0){
    if(q2<1.0){ vec3 n=vec3(q,sqrt(1.0-q2)); float l=max(dot(n,normalize(vec3(-0.75,0.35,0.55))),0.0);
      float land=smoothstep(0.50,0.56,fbm(n*2.1+3.0,6)); float cl=smoothstep(0.48,0.72,fbm(n*vec3(2.5,4.5,2.5)+9.0,6));
      vec3 e=mix(vec3(0.04,0.16,0.42),vec3(0.20,0.30,0.14),land); e=mix(e,vec3(0.95),cl); e+=vec3(0.15,0.35,0.8)*pow(1.0-n.z,3.0);
      c=mix(c,e*l*1.25,1.0-smoothstep(0.985,1.0,sqrt(q2))); }
    else c+=vec3(0.2,0.45,1.0)*exp(-(sqrt(q2)-1.0)*22.0)*0.35*max(0.0,dot(normalize(q),vec2(-0.85,0.45))+0.35);
  }
  vec2 a=normalize(d.xz); float el=d.y/length(d.xz); float h1=0.085*fbm(vec3(a*2.6,4.0),6)-0.005; float h2=0.05*fbm(vec3(a*5.0,9.0),6)-0.03;
  if(el<h1){ float s=fbm(vec3(a*18.0,el*40.0),5); c=vec3(0.36,0.355,0.35)*(0.35+0.8*s)*(0.6+3.5*max(el,0.0)); }
  if(el<h2){ float t=1.6/max(0.035-el,0.02); vec2 p=a*t; float g=fbm(vec3(p*1.4,1.0),7); float gx=fbm(vec3(p*1.4+vec2(0.05,0.02),1.0),7);
    float cr=0.0; for(int i=0;i<3;i++){ float sc=0.45*pow(2.3,float(i)); vec2 u=p*sc; vec2 id=floor(u); vec2 c0=id+0.35+0.3*vec2(hash(vec3(id,float(i))),hash(vec3(id,float(i)+5.0)));
      float rr=0.12+0.18*hash(vec3(id,float(i)+9.0)); vec2 v=(u-c0)/rr; float r=length(v); if(r<1.4) cr+=(r<1.0? dot(v,vec2(0.8,-0.5))*0.5*r : (1.4-r)*0.35)*(1.0/(1.0+0.4*float(i))); }
    float det=exp(-t*0.035); c=vec3(0.42,0.415,0.405)*(0.50+0.55*g+((g-gx)*5.0+cr*0.40)*det); }
  return c;
}
vec3 dunes(vec3 d){
  float y=max(d.y,0.0); vec3 sun=normalize(vec3(-0.45,0.16,-1.0)); float sd=max(dot(d,sun),0.0);
  vec3 c=mix(vec3(0.99,0.83,0.71),vec3(0.63,0.74,0.86),smoothstep(0.0,0.35,y)); c=mix(c,vec3(0.30,0.47,0.72),smoothstep(0.2,0.95,y));
  c+=vec3(1.0,0.75,0.5)*(pow(sd,10.0)*0.22+pow(sd,900.0)*0.9);
  c=mix(c,vec3(1.0,0.93,0.88),0.5*smoothstep(0.52,0.85,fbm(vec3(d.xz/(y+0.2)*vec2(0.5,1.6),5.0),6))*smoothstep(0.03,0.25,y));
  vec2 a=normalize(d.xz); float el=d.y/length(d.xz);
  for(int i=0;i<5;i++){ float f=float(i); float base=0.045-f*f*0.028; float amp=0.055+f*0.028; vec3 q=vec3(a*(3.4-f*0.45),f*7.7);
    float n=noise(q); float h=base+amp*(1.0-abs(2.0*n-1.0))*0.8+0.01*noise(q*3.0);
    float m=1.0-smoothstep(h-0.0012,h+0.0012,el); float dep=h-el; float n2=noise(q+vec3(a.y,-a.x,0.0)*0.06);
    float lit=0.5+0.5*clamp((n-n2)*26.0,-1.0,1.0); float crest=exp(-dep*(26.0-3.0*f));
    float rip=sin((dep*(260.0-40.0*f)+6.0*noise(vec3(a*22.0,dep*20.0)))*1.0)*0.018*smoothstep(1.0,3.0,f);
    vec3 s=mix(vec3(0.60,0.45,0.43),vec3(0.97,0.80,0.67),clamp(lit*0.62+crest*0.38+rip*4.0,0.0,1.0));
    s+=(hash(vec3(gl_FragCoord.xy,f))-0.5)*0.018; c=mix(c,mix(s,vec3(0.97,0.82,0.72),(1.0-f/4.0)*0.55),m); }
  return c;
}
void main(){
  vec3 d;
  if(uThumb==1) d=normalize(vec3(vP.x*0.9,0.14-vP.y*0.62,-1.0));
  else { float az=vP.x*PI, el=vP.y*PI*0.5; d=vec3(sin(az)*cos(el),sin(el),-cos(az)*cos(el)); }
  vec3 c = uKind==0?lake(d):uKind==1?moon(d):dunes(d);
  c = c/(1.0+max(c-0.85,0.0));
  c += (hash(vec3(gl_FragCoord.xy,3.0))-0.5)/170.0;
  o = vec4(clamp(c*(uKind==1?1.0:0.86),0.0,1.0),1.0);
}"""
}
