#version 300 es
precision highp float;

layout(location=0) in vec3 pos;
layout(location=1) in vec3 normal;
uniform float yaw;
out vec3 n,p;
out float height;
void main(){
 float c=cos(yaw),s=sin(yaw);
 mat3 rot=mat3(c,0.,-s,0.,1.,0.,s,0.,c);
 vec3 v=rot*(pos/160.)-vec3(0.,-345.,605.);
 mat3 cam=mat3(1.,0.,0.,0.,.879,-.477,0.,.477,.879);
 p=cam*v;n=cam*rot*normal;
 height=pos.y/160.;
 gl_Position=vec4(3.666667*p.xy,-p.z*1.6-1080.,-p.z);
}