#version 300 es
precision highp float;
in vec3 n,p;
in float height;
uniform vec3 hue;
out vec4 color;
float band(float d,float k){float t=max(0.,1.-abs(d)*k);return t*t;}
void main(){
 vec3 N=normalize(n),V=normalize(-p);
 vec3 R=reflect(-V,N);
 float f=1.-abs(dot(N,V)); f=f*f;
 vec2 lamp=R.xy+p.xy*.0028;
 float sky=smoothstep(.59,1.39,lamp.y-.23*lamp.x);
 float glint=band(lamp.x-.31*lamp.y+.5,6.)*smoothstep(.3,1.,lamp.y);
 float lip=band(abs(N.z)-.62,7.5)*(.34+.66*abs(N.x));
 float strip=band(lamp.x+.42*lamp.y+.42,4.)*smoothstep(.35,1.,lamp.y)
   +band(lamp.x-.76,8.)+band(lamp.y+.72,9.);
 float rim=f*(.48+.48*abs(R.x));
 vec3 tint=mix(vec3(.068)+.242*hue,vec3(.345)+.525*hue,smoothstep(-155.,155.,height));
 vec3 rgb=tint*(.67+.33*max(N.z,0.));
 rgb=mix(rgb,vec3(.84)+.16*hue,sky*.73);
 rgb+=(vec3(.78)+.22*hue)*(.54*strip+rim+.23*glint+.52*lip);
 rgb+=(vec3(.14)+.28*hue)*band(lamp.y-.59,2.9)*band(lamp.x-.21,1.8);
 float alpha=clamp(.53+.26*lip+rim*.51+.3*strip+.11*sky,.52,.95);
 vec3 light=min(rgb,vec3(1.))*alpha;
 color=vec4(light,alpha);
}
