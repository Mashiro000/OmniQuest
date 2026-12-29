// Android sends only page and presentation mode. No account or pairing data.
const art=document.getElementById('art')
let page=-1,phase=0
function present(next,mode){
 phase=mode
 if(page!==next){
  page=next
  picture()
 }

}
let renderer
try{renderer=new T.WebGLRenderer({alpha:true,antialias:true,preserveDrawingBuffer:false})}catch(e){console.warn(e)}
const cam=new T.PerspectiveCamera(32,1,.1,70)
cam.position.z=20
let scene,root,updates,epoch,yaw=0,pitch=0,drag=null
const pi=Math.PI,sin=Math.sin,cos=Math.cos,clamp=x=>Math.max(0,Math.min(1,x)),ease=x=>clamp(x)**2*(3-2*clamp(x))
function group(p,x=0,y=0,z=0){let g=new T.Group();p.add(g);g.position.set(x,y,z);return g}
function mesh(p,geo,mat,x=0,y=0,z=0){let m=new T.Mesh(geo,typeof mat==='object'?mat:new T.MeshStandardMaterial({color:mat,roughness:.3,metalness:.15}));m.position.set(x,y,z);p.add(m);return m}
// Directional studio softboxes reflected in polished bevels, tinted transmitted light through the body.
function crystal(hue,depth=1){return new T.ShaderMaterial({
uniforms:{tint:{value:new T.Color(hue).convertLinearToSRGB()},density:{value:depth}},
vertexShader:`varying vec3 N,V,P;
void main(){vec4 v=modelViewMatrix*vec4(position,1.);N=normalMatrix*normal;V=-v.xyz;P=v.xyz;gl_Position=projectionMatrix*v;}`,
fragmentShader:`varying vec3 N,V,P;uniform vec3 tint;uniform float density;
float strip(float v,float width){return exp(-v*v/width);}
void main(){
 vec3 n=normalize(N),v=normalize(V),r=reflect(-v,n),tr=refract(-v,n,0.67);
 float mu=clamp(dot(n,v),0.,1.), rim=pow(1.-mu,2.);
 vec3 D=r+P*.104;
 float a=dot(D,vec3(.84,.54,0.)),b=dot(D,vec3(-.46,.89,0.));
 float soft=strip(a+.48,.062)*.28+strip(b-.47,.018)*.22;
 float light=strip(a+.75,.001)*.91+strip(b+.63,.002)*.86+strip(b-.85,.005)*.99+strip(a-.9,.0006)*.74;
 float edge=strip(mu-.36,.002)*.7+strip(mu-.85,.0009)*.29;
 float f=dot(tr,vec3(-.69,.68,.27))+dot(P.xy,vec2(.151,.09));
 float caustic=strip(f+.04,.015)*.19+strip(f+.66,.001)*.32;
 vec3 transmitted=mix(tint*vec3(.66,.69,.82),tint*1.04+.07,.47+.35*sin(f*5.+.5)+.18*sin(P.y*1.25+tr.x*6.));
 float lens=sin(P.y*1.86+P.x*1.38+tr.y*6.);
 transmitted=mix(transmitted,vec3(.32,.37,.69)+.16*vec3(1.,1.1,1.3)*cos(.59*P.x-.59*P.y+tr.x*2.),.17);
 transmitted*=.93+.066*lens;
 vec3 col=transmitted*(.9-.53*sin((1.-mu)*3.14)) + vec3(.86,.93,1.)*(soft*.74+light*(1.-.81*pow(mu,9.))+edge*.84+caustic+rim*.87)*density;
 gl_FragColor=vec4(col,1.);
}`})}
function shape(p,s,d,bevel,mat,x=0,y=0,z=0){
 let geo=new T.ExtrudeGeometry(s,{depth:d,bevelThickness:bevel,bevelSize:bevel,bevelSegments:7,steps:1,curveSegments:16});geo.translate(0,0,-d/2);return mesh(p,geo,mat,x,y,z)}
function round(p,w,h,d,r,m,x=0,y=0,z=0,b=.05){
 let a=w/2-b,k=h/2-b,q=Math.min(a,k,Math.max(.001,r-b)),s=new T.Shape()
 s.moveTo(-a+q,-k);s.lineTo(a-q,-k);s.absarc(a-q,-k+q,q,-pi/2,0);s.lineTo(a,k-q);s.absarc(a-q,k-q,q,0,pi/2);s.lineTo(-a+q,k);s.absarc(-a+q,k-q,q,pi/2,pi);s.lineTo(-a,-k+q);s.absarc(-a+q,-k+q,q,pi,pi*1.5);s.closePath()
 let pts=s.getPoints(15).filter((pt,i,a)=>!i||pt.distanceTo(a[i-1])>1e-5)
 if(pts[0].distanceTo(pts.at(-1))<1e-5)pts.pop()
 return shape(p,new T.Shape(pts),d,b,m,x,y,z)}
function disk(p,r,d,m,x,y,z){let o=mesh(p,new T.CylinderGeometry(r,r,d,64),m,x,y,z);o.rotation.x=pi/2;return o}
function oval(p,w,h,d,m,x=0,y=0,z=0){let o=mesh(p,new T.SphereGeometry(1,48,32),m,x,y,z);o.scale.set(w,h,d);return o}
function poly(p,pts,m,d=.3,b=.09){let s=new T.Shape(pts.map(([x,y])=>new T.Vector2(x,y)));s.closePath();return shape(p,s,d,b,m)}
function tube(p,pts,r,m){return mesh(p,new T.TubeGeometry(new T.CatmullRomCurve3(pts.map(a=>new T.Vector3(...a))),72,r,14,false),m)}
function surface(p,w,h,x,y,z,paint,size=600){
 let cv=document.createElement('canvas');cv.width=size;cv.height=Math.round(size*h/w)
 let c=cv.getContext('2d'),tex=new T.CanvasTexture(cv);tex.colorSpace=T.SRGBColorSpace;tex.anisotropy=4
 const plane=mesh(p,new T.PlaneGeometry(w,h),new T.MeshBasicMaterial({map:tex,transparent:true,depthWrite:false}),x,y,z)
 function redraw(fn){c.clearRect(0,0,cv.width,cv.height);c.save();fn(c,cv.width,cv.height);c.restore();tex.needsUpdate=true}
 redraw(paint);return redraw}
function text2(c,s,x,y,size,color='#fff',weight=550){c.fillStyle=color;c.font=weight+' '+size+'px -apple-system,"PingFang SC",sans-serif';c.fillText(s,x,y)}
function rect(c,x,y,w,h,r,col){c.fillStyle=col;c.beginPath();c.roundRect(x,y,w,h,r);c.fill()}
function studio(){
 scene=new T.Scene();root=group(scene);updates=[];epoch=performance.now();yaw=pitch=0;drag=null;lastTime=epoch;motionTime=0;idleSpeed=1
 let h=new T.HemisphereLight(0xfffaff,0x8075a6,1.75);scene.add(h)
 for(let [x,y,z,col,i] of [[-4,7,5,0xffffff,2.3],[4,1,-4,0xc2f7ff,4],[1,-4,2,0xd9caff,.63]]){let l=new T.DirectionalLight(col,i);l.position.set(x,y,z);scene.add(l)}
 
}
function shield(p,m){let s=new T.Shape();s.moveTo(0,3.45);s.bezierCurveTo(.7,2.93,2.14,2.45,2.74,2.45);s.bezierCurveTo(2.84,-.52,2.7,-2.1,0,-3.64);s.bezierCurveTo(-2.7,-2.1,-2.84,-.52,-2.74,2.45);s.bezierCurveTo(-2.14,2.45,-.7,2.93,0,3.45);return shape(p,s,.37,.19,m)}
function tick(p,m){let g=group(p),s=new T.Shape()
s.moveTo(-2.59,-.03);s.bezierCurveTo(-2.96,.34,-2.41,.87,-2.05,.51);s.lineTo(-.7,-.84);s.lineTo(2.27,2.13);s.bezierCurveTo(2.63,2.49,3.17,1.95,2.81,1.59);s.lineTo(-.43,-1.65);s.quadraticCurveTo(-.7,-1.92,-.97,-1.65);s.closePath();shape(g,s,.45,.16,m);return g}
function emblem(end){
 let g=group(root),m=crystal(end?'#736ce1':'#7465eb'),ice=crystal('#bfecff')
 if(end){
 let o=tick(g,crystal('#79a6f4'));o.scale.setScalar(.83);o.position.y=-.1
 let rim=mesh(g,new T.TorusGeometry(2.72,.17,18,120,pi*1.61),m);rim.rotation.z=1.27;rim.position.z=-.34
 }else{
 round(g,4.95,4.95,.59,1.36,m,0,0,0,.27)
 const ring=new T.Shape();ring.absellipse(0,0,1.72,1.15,0,2*pi);let hole=new T.Path();hole.absellipse(0,0,1.36,.8,0,pi*2,true);ring.holes.push(hole)
 shape(g,ring,.19,.085,ice,0,.08,.67);round(g,1.23,.43,.23,.21,ice,1.24,-.97,.74,.076).rotation.z=-.8
 }
 let items=[]
 for(let j=0;j<6;j++){
 let s=group(root);items.push(s);let mat=crystal(['#7b9aff','#44ceb9','#66bcff','#c587f8','#ffa976','#f098eb'][j])
 if(j===0){round(s,1.45,.81,.31,.32,mat);for(let k=-1;k<=1;k++)round(s,.108,.42,.08,.05,ice,k*.39,0,.25,.018)}
 if(j===1)shield(s,mat).scale.setScalar(.19)
 if(j===2){round(s,.8,1.49,.22,.18,mat);round(s,.32,.06,.03,.03,ice,0,-.58,.19,.01)}
 if(j===3){for(let k=0;k<3;k++)round(s,1.24,.21,.25,.092,mat,0,(k-1)*.36,0,.04)}
 if(j===4){round(s,1.11,1.11,.94,.18,mat).rotation.set(.45,.61,0)}
 if(j===5){for(let k of [-1,1]){round(s,1.42,.19,.16,.09,mat,0,k*.29,0,.05);disk(s,.22,.32,mat,k*.32,k*.29,.05)}}
 }
 updates.push(t=>{g.rotation.set(.17+.1*sin(t),-.31+.33*sin(.85*t),-.13+.08*sin(t));items.forEach((s,j)=>{let a=pi*2*j/6+.34-t*.125;s.position.set(4.35*cos(a),4.32*sin(a),.87*sin(a*2));s.rotation.set(.29*sin(t+j),.68*cos(t+j),.17*cos(t+j));s.scale.setScalar(.94*ease((t-j*.061)/.59))})})
}
// Draw all three pulses in one pass. No scaled CSS layers or WebView tile edges.
function scanWaves(){
 const clock={value:0},strength={value:phase===0?1:0}
 const material=new T.ShaderMaterial({
  uniforms:{clock,strength},transparent:true,depthWrite:false,
  vertexShader:`varying vec2 point;
   void main(){point=position.xy;gl_Position=vec4(point,.999,1.);}`,
  fragmentShader:`varying vec2 point;
   uniform float clock,strength;
   float pulse(float d,float t){
    float r=d/(.19+.79*t);
    float halo=smoothstep(.52,.95,r)*.26;
    float rim=smoothstep(.88,.966,r)*.46;
    float fade=smoothstep(0.,.22,t)*(1.-smoothstep(.22,1.,t));
    return (halo+rim)*(1.-smoothstep(.966,1.,r))*fade;
   }
   void main(){
    float d=length(point);
    float a=pulse(d,fract(clock))+pulse(d,fract(clock+.333333))+pulse(d,fract(clock+.666667));
    gl_FragColor=vec4(.67,.95,1.,a*strength);
   }`
 })
 const plane=mesh(scene,new T.PlaneGeometry(2,2),material)
 plane.frustumCulled=false
 plane.renderOrder=-1
 let last=performance.now()
 updates.push(()=>{
  const now=performance.now(),dt=(now-last)/1000
  last=now
  clock.value=((now-epoch)%2150)/2150
  strength.value+=((phase===0?1:0)-strength.value)*(1-Math.exp(-10*dt))
  plane.visible=strength.value>.001
 })
}
function handset(){
 scanWaves()
 let g=group(root,-.34,0),steel=crystal('#a3b3c9'),dark=0x0c1323
 round(g,4.17,8.53,.37,.72,steel,0,0,0,.084)
 round(g,4.08,8.45,.057,.68,dark,0,0,.245,.045)
 for(let [side,y,h] of [[1,.55,1.23],[-1,1.73,.85],[-1,.63,.85]])round(g,.105,h,.15,.049,steel,side*2.097,y,0,.022)
 for(let y of [3.13,-3.13])for(let x of [-2.084,2.084])round(g,.032,.06,.34,.01,0x3e4454,x,y,0,.006)
 let paint=(c,w,h)=>{
 c.beginPath();c.roundRect(0,0,w,h,92);c.clip()
 let gradient=c.createLinearGradient(0,0,420,h);gradient.addColorStop(0,'#243556');gradient.addColorStop(.52,'#101629');gradient.addColorStop(1,'#254399');c.fillStyle=gradient;c.fillRect(0,0,w,h)
 text2(c,'9:41',50,58,24);rect(c,490,39,46,18,5,'#fff');for(let k=0;k<4;k++)rect(c,432+k*11,55-k*5,7,6+k*5,2,'#fff')
 text2(c,'‹',38,169,58);text2(c,'无线调试',94,168,39)
 rect(c,27,227,546,117,47,'#38557c');text2(c,'使用无线调试',64,299,31);rect(c,447,261,88,50,25,'#60efcf');rect(c,489,267,38,38,20,'#10384c')
 text2(c,'配对设备',45,432,24,'#9fc9ff')
 rect(c,27,462,546,164,32,'#ffffff13')
 text2(c,'使用配对码配对设备',58,536,32);text2(c,'在另一台设备上输入六位数字',58,582,22,'#bdc8e2',400)
 text2(c,'›',511,562,48,'#98caff')
 rect(c,196,h-23,208,7,4,'#ffffffbb')
 let gloss=c.createLinearGradient(0,0,540,380);gloss.addColorStop(0,'#ffffff23');gloss.addColorStop(.68,'#ffffff02');gloss.addColorStop(.71,'#ffffff0e');gloss.addColorStop(1,'#ffffff00');c.fillStyle=gloss;c.fillRect(0,0,w,h)
 }
 surface(g,3.88,8.22,0,0,.327,paint)
 disk(g,.119,.027,0x020408,0,3.81,.342);disk(g,.052,.028,0x263552,0,3.81,.357)
 let frame=round(g,3.57,1.09,.012,.23,new T.MeshBasicMaterial({color:0x62d9ff,transparent:true,opacity:.15}),0,.59,.348,.005)
 round(g,1.72,1.77,.17,.45,steel,1,3.11,-.332)
 for(let [x,y] of [[.62,3.45],[1.36,2.78],[.61,2.74]]){disk(g,.32,.19,0x111624,x,y,-.47);disk(g,.19,.05,steel,x,y,-.57)}
 updates.push(t=>{g.rotation.set(-.08+.06*sin(t),-.37+.32*sin(1.21*t-.8),-.129+.044*sin(t*.83));frame.material.opacity=phase!==0?0:.09+.1*sin(t*4)})
}
function visor(){
 const holder=group(root),g=group(holder,0,0,3.7),white=new T.MeshStandardMaterial({color:0xe7e6e5,roughness:.48}),edge=0x62616b,black=0x101016,foam=new T.MeshStandardMaterial({color:0x24232c,roughness:.96}),body=new T.MeshStandardMaterial({color:0x282733,roughness:.52})
 const fabric=new T.MeshStandardMaterial({color:0xd4d3d3,roughness:.94})
 const grain=new Uint8Array(128*128*4)
 for(let k=0;k<16384;k++){let x=k%128,y=k>>7,a=163+45*sin(x*pi/2+.4*cos(y*pi/2))+23*cos(y*pi/2);grain.set([a,a,a,255],4*k)}
 let tex=new T.DataTexture(grain,128,128);tex.wrapS=tex.wrapT=T.RepeatWrapping;tex.repeat.set(8,2);tex.magFilter=T.LinearFilter;tex.needsUpdate=true;fabric.bumpMap=tex;fabric.bumpScale=.029
 function skin(parent,rows,cols,fn,material){
 let pts=[],uv=[],idx=[]
 for(let j=0;j<=rows;j++)for(let i=0;i<=cols;i++){
 let u=i/cols,v=j/rows;pts.push(...fn(u,v));uv.push(u,v)
 if(i&&j){let k=j*(cols+1)+i;idx.push(k-cols-2,k-cols-1,k,k-cols-2,k,k-1)}
 }
 let geom=new T.BufferGeometry();geom.setAttribute('position',new T.Float32BufferAttribute(pts,3));geom.setAttribute('uv',new T.Float32BufferAttribute(uv,2));geom.setIndex(idx);geom.computeVertexNormals()
 let m=mesh(parent,geom,material);m.material.side=T.DoubleSide;return m}
 const pow=(x,p)=>Math.sign(x)*Math.abs(x)**p
 function section(u){let t=u*2*pi,x=pow(cos(t),.773),y=pow(sin(t),.775);return [x*3.54*(1-.024*y),y*1.83+.07*(1-x*x)]}
 function front(x,y){return 1.36-.051*x*x-.038*y*y-.0016*x**4}
 function shell(layers,mat){skin(g,layers.length-1,128,(u,v)=>{
 let [x,y]=section(u),[s,z,curv=1,nose=0,cheek=0]=layers[Math.round(v*(layers.length-1))]
 let dip=Math.max(0,-y/1.76)**3*Math.exp(-x*x*1.02)*Math.min(1,s*2)
 return [x*s,y*s+dip*nose,1.36+z+curv*(front(x*s,y*s)-1.36)-cheek*(x/3.54)**2+dip*nose*.34]},mat)}
 shell([[.00001,0],[.06,0],[.12,0],[.25,0],[.4,0],[.53,0],[.67,0],[.78,0],[.87,0],[.924,0],[.95,-.02],[.967,-.065],[.975,-.116]],white)
 shell([[.974,-.111],[.98,-.155],[.984,-.17]],edge)
 shell([[.984,-.166],[.993,-.2],[1,-.27,.98],[1.008,-.37,.95,.05],[1.012,-.54,.89,.16],[1.008,-.81,.74,.45],[.997,-1.11,.56,.75],[.978,-1.31,.4,.95],[.965,-1.4,.38,1.05],[.94,-1.46,.38,1.11],[.86,-1.46,.38,1.11]],white)
 shell([[.94,-1.43,.38,1.08],[.935,-1.55,.38,1.08],[.91,-1.93,.34,1.04,.3],[.886,-2.28,.23,1.01,.66],[.86,-2.45,.1,.98,.94]],body)
 shell([[.875,-2.27,.23,.95,.7],[.91,-2.41,.1,.94,.89],[.926,-2.51,.1,.94,1.03],[.925,-2.66,.08,.94,1.18],[.894,-2.79,.08,.88,1.24],[.84,-2.89,.08,.86,1.24],[.761,-2.89,.1,.81,1.24],[.71,-2.74,.15,.76,1.18],[.7,-2.5,.2,.73,.98],[.71,-2.27,.24,.69,.74],[.72,-1.88,.25,.63,.35],[.7,-1.55,.2,.52,.15],[0,-1.54,0,.03,0]],foam)
 for(let i of [-1,1]){
 let lens=group(g,i*1.32,.01,-.64);lens.rotation.y=i*.085
 disk(lens,1.145,.29,black,0,0,0);disk(lens,1.038,.095,edge,0,0,-.155);disk(lens,1.01,.11,black,0,0,-.2)
 oval(lens,.93,.95,.165,crystal('#799abc',.53),0,0,-.25)
 let side=group(g,i*3.39,-.77,.004);side.rotation.y=i*1.17;side.rotation.x=.34
 disk(side,.142,.07,black,0,0,.04);disk(side,.085,.064,0x222735,0,0,.06)
 }
 for(let i of [-1,0,1]){
 let x=i*1.435,y=-.768,m=group(g,x,y,front(x,y)-.018)
 m.rotation.y=i*.188;m.rotation.x=.061;m.rotation.z=-i*.02
 round(m,.693,1.395,.065,.345,white,0,0,.017,.058)
 round(m,.574,1.275,.034,.286,0x08080f,0,0,.096,.023)
 if(i)for(let j of [-1,1]){
 disk(m,.212,.013,0x24232e,0,j*.34,.133);disk(m,.174,.016,0x0e0c19,0,j*.34,.147)
 disk(m,.112,.02,0x1f2033,0,j*.34,.159);disk(m,.069,.019,0x060714,0,j*.34,.17)
 disk(m,.028,.009,0x6c85a3,-.053,j*.34+.059,.181)}
 else {round(m,.49,.43,.008,.065,0x141423,0,-.05,.139,.005);disk(m,.044,.012,0x313244,0,.36,.146)}
 }
 let mark=[];for(let k=0;k<=64;k++){let a=2*pi*k/64;mark.push([.235*sin(a),1.4+.106*sin(2*a),1.296])}
 tube(g,mark,.026,0xffffff)
 const harness=group(g)
 for(let i of [-1,1]){
 let clip=group(harness,1.72*i,.02,-9.72);clip.rotation.y=.44*i
 round(clip,.66,1.43,.18,.115,fabric,0,0,0,.052)
 }
 function strap(points,w,axis,thickness=.052){
 let curve=new T.CatmullRomCurve3(points.map(p=>new T.Vector3(...p)))
 skin(harness,16,80,(u,v)=>{let pt=curve.getPoint(u),a=new T.Vector3(...axis),t=curve.getTangent(u),n=t.clone().cross(a).normalize(),b=n.clone().cross(t).normalize()
 return pt.addScaledVector(b,w*.5*pow(sin(v*pi*2),.32)).addScaledVector(n,thickness*pow(cos(v*pi*2),.48)).toArray()},fabric)}
 strap([[-3.72,.36,-2.73],[-3.95,.32,-5.9],[-3.48,.21,-8.2],[-1.95,.05,-9.63],[0,.01,-10.06],[1.95,.05,-9.63],[3.48,.21,-8.2],[3.95,.32,-5.9],[3.72,.36,-2.73]],1.28,[0,1,0])
 strap([[0,1.62,-.18],[0,2.4,-1.13],[0,3.16,-3.2],[0,3.33,-4.68],[0,3.22,-5.83]],1.18,[1,0,0])
 for(let i of [-1,1]){
 strap([[i*.32,3.23,-5.65],[i*.38,3.10,-6.46],[i*.79,2.69,-7.75],[i*1.35,1.65,-9.08],[i*1.69,.65,-9.79],[i*1.69,-.58,-9.81]],.56,[1,0,0])
 let arm=group(harness,i*3.606,.365,-1.88);arm.rotation.y=i*pi/2
 round(arm,3.91,1.27,.205,.63,white,0,0,0,.084)
 round(arm,3.76,1.125,.016,.56,fabric,0,0,.145,.014)
 let port=group(arm,-i*1.31,0,.17)
 if(i>0){round(port,.58,.28,.025,.14,edge,0,0,.01,.012);round(port,.49,.19,.03,.09,black,0,0,.026,.012);round(port,.34,.052,.02,.02,edge,0,0,.052,.009)}
 else{disk(port,.138,.044,edge,0,0,0);disk(port,.097,.05,black,0,0,.013)}
 let butt=group(g,i*1.98,-1.501,.22);butt.rotation.x=pi/2;butt.rotation.y=.16*i
 round(butt,i<0?.91:.61,.284,.065,.14,edge,0,0,.093,.024);round(butt,i<0?.86:.56,.24,.08,.12,white,0,0,.112,.024)
 }
 for(let j=0;j<3;j++){let d=disk(g,.043,.05,edge,-1.34+j*.17,-1.741,.31);d.rotation.x=pi}
 let mix=0,last=0
 const desktop=group(root)
 let laptop=group(desktop,-.48,.94,-1),laptopShell=crystal('#94acd9')
 round(laptop,7.84,4.99,.21,.29,laptopShell);round(laptop,7.55,4.68,.08,.18,0x1b2254,0,0,.172)
 surface(laptop,7.2,4.3,0,0,.29,(c,w,h)=>{c.textAlign='center';text2(c,'Omni 小帮手',300,170,46);text2(c,'USB   /   等待激活',300,224,23,'#97dfff')})
 round(laptop,8,3.4,.15,.23,white,0,-2.44,1.63).rotation.x=-1.42
 tube(desktop,[[-4.31,-1.47,1],[-4.65,-2.33,1.4],[-3.3,-3.51,1.6],[-.82,-3.35,1.4],[0,-2.5,1.19]],.059,white)
 updates.push(t=>{
 const dt=Math.min(.05,t-last);last=t
 mix=clamp(mix+(phase===2?1:-1)*dt/.58)
 const f=ease(mix)
 desktop.visible=f>0
 desktop.scale.setScalar(.65+.35*f)
 desktop.position.set(0,1.5*(f-1),-7*(1-f))
 holder.scale.setScalar(.84-.41*f)
 holder.position.set(.34+.92*f,-.39-1.22*f,1.95*f)
 holder.rotation.set(.044+.28*sin(.85*t-2.3),-.60+.29*sin(.74*t-1.2),.083)

 })
}


function board(){
 const g=group(root,0,-.61),keys=[],rim=crystal('#ae94f1')
 round(g,9.25,4.65,.12,.57,rim,0,0,-.24,.08)
 round(g,9.15,4.55,.055,.53,0x292440,0,0,-.115,.045)
 let rows=['1234567890','qwertyuiop','asdfghjkl','⇧zxcvbnm⌫',['123','◎','空格','换行']]
 rows.forEach((row,y)=>{let cells=[...row],sizes=cells.map(c=>c==='空格'?4.26:c==='换行'?1.61:c==='123'?1.42:.78),pos=-(sizes.reduce((a,b)=>a+b)+.1*(cells.length-1))/2
 cells.forEach((c,x)=>{let w=sizes[x],h=y?.698:.51;let b=group(g,pos+w/2,1.71-y*.83,.02);pos+=w+.1
 let key=round(b,w,h,.066,h/2,0x5f5b77,0,0,0,.045)
 surface(b,w,h,0,0,.084,(ctx,W,H)=>{ctx.textAlign='center';text2(ctx,c,W/2,H*.65,H*(y===4?.42:.52),'#ffffff',450)},Math.round(105*w))
 let i=['n','i','h','a','o','空格'].indexOf(c);if(i>=0)keys.push({key,b,i})
 })})
 let panel=group(root,0,2.46,.15);round(panel,5.42,1.29,.14,.56,rim,0,0,0,.078)
 let drawWord=surface(panel,5.12,1.18,0,0,.155,()=>{}),last=-1
 updates.push(t=>{let tm=t%4;g.rotation.set(-.4+.082*sin(t),.17*sin(.84*t),.09);panel.rotation.z=.055
 let cur=0;for(let {key,b,i} of keys){let delta=tm-[.4,.8,1.2,1.6,2,2.6][i];if(delta>0)cur=Math.max(cur,i+1);let f=sin(pi*clamp(delta/.33));b.position.z=.02-.075*f;key.material.color.setHex(0x5f5b77).lerp(new T.Color(0xb488ff),f)}
 if(last!==cur){last=cur;drawWord((c,w,h)=>{text2(c,['','n','ni','nih','niha','nihao','你好'][cur],40,96,70);if(cur===5)text2(c,'你好',395,94,52);rect(c,548,39,4,66,2,'white')})}})
}
function parcel(){
 let g=group(root,0,-1.48),mat=crystal('#ff9852'),gold=crystal('#ffda99')
 g.rotation.x=.32;for(let i of [-1,1]){round(g,4.65,2.96,.16,.14,mat,0,0,i*2.26,.065);round(g,.17,2.95,4.41,.08,mat,i*2.24,0,0,.065)}
 let lid=group(g);round(lid,4.91,4.93,.66,.29,gold).rotation.x=-pi/2;round(lid,1.11,4.95,.68,.12,mat).rotation.x=-pi/2
 let app=group(g);round(app,2.33,2.33,.36,.56,0xfff6e7);app.rotation.y=.36
 poly(app,[[-.13,.76],[.13,.76],[.13,-.05],[.5,.28],[.67,.1],[0,-.59],[-.67,.1],[-.5,.28],[-.13,-.05]],crystal('#d87525'),.05,.025).position.z=.29
 updates.push(t=>{let a=ease((t%5-.3)/1.25)*(1-ease((t%5-3.1)/1.36));g.rotation.y=-.49+.19*sin(t);lid.position.set(-a*1.11,1.78+3.27*a,-a*.95);lid.rotation.z=a*.19;app.position.set(.35,2.65*a,.2+.6*a);app.rotation.y=.4+.22*sin(t*2)})
}
function controller(){
 const bytes=Uint8Array.from(atob(controllerData),a=>a.charCodeAt(0)),len=new DataView(bytes.buffer).getUint32(12,true),data=JSON.parse(new TextDecoder().decode(bytes.subarray(20,20+len))),base=28+len
 function attr(idx){let a=data.accessors[idx],v=data.bufferViews[a.bufferView],n={VEC2:2,VEC3:3,SCALAR:1}[a.type];return new T.BufferAttribute(new (a.componentType===5123?Uint16Array:Float32Array)(bytes.buffer,base+v.byteOffset+(a.byteOffset||0),a.count*n),n)}
 let img=data.bufferViews[data.images[0].bufferView],url=URL.createObjectURL(new Blob([bytes.slice(base+img.byteOffset,base+img.byteOffset+img.byteLength)],{type:'image/png'}))
 let tex=new T.TextureLoader().load(url,()=>URL.revokeObjectURL(url));tex.flipY=false;tex.colorSpace=T.SRGBColorSpace
 let mat=new T.MeshStandardMaterial({map:tex,roughness:.52,metalness:.025,side:T.DoubleSide}),btn
 function load(i,parent){let n=data.nodes[i],o=group(parent);if(n.translation)o.position.fromArray(n.translation);if(n.rotation)o.quaternion.fromArray(n.rotation);if(n.scale)o.scale.fromArray(n.scale)
 if(n.name==='a_button_pressed_value')btn=o
 if(n.mesh!=null)for(let prim of data.meshes[n.mesh].primitives){let geo=new T.BufferGeometry(),a=prim.attributes;geo.setAttribute('position',attr(a.POSITION));geo.setAttribute('normal',attr(a.NORMAL));geo.setAttribute('uv',attr(a.TEXCOORD_0));geo.setIndex(attr(prim.indices));mesh(o,geo,mat)}
 for(let c of n.children||[])load(c,o)}
 let g=group(root,-.61,.11),obj=group(g);load(30,obj)
 let bounds=new T.Box3().setFromObject(obj);obj.position.sub(bounds.getCenter(new T.Vector3()));g.scale.setScalar(9.8/bounds.getSize(new T.Vector3()).length()*1.23)
 const rest=btn.position.clone(),pressed=new T.Vector3().fromArray(data.nodes[7].translation)
 updates.push(t=>{g.rotation.set(1.52+.16*sin(t),-.43+.34*sin(t*1.28),-.49);btn.position.lerpVectors(rest,pressed,sin(pi*clamp((t%3.6-.86)/.5)))})
}
function dispose(){if(!scene)return;scene.traverse(o=>{if(o.isMesh){o.geometry.dispose();o.material.map?.dispose();o.material.dispose()}})}
function picture(){
 if(!renderer)return
 let prev=art.querySelector('.stage')
 if(prev){
 renderer.render(scene,cam) // Refresh only at transition for the outgoing snapshot.
 let snap=document.createElement('canvas');snap.width=snap.height=renderer.domElement.width;snap.getContext('2d').drawImage(renderer.domElement,0,0);renderer.domElement.replaceWith(snap)
 prev.className='leaving';prev.style.cssText='inset:0;pointer-events:none';prev.animate([{opacity:.52,transform:'scale(.98)'},{opacity:0,transform:'translateX(-65px) scale(.8)'}],{duration:270,easing:'ease-out',fill:'forwards'}).onfinish=()=>prev.remove()
 }

 dispose();studio()
 ;[()=>emblem(false),visor,()=>{let a=shield(root,crystal('#26b7a9'));let b=shield(root,crystal('#169484'));b.scale.set(.89,.89,.63);b.position.z=.34;let k=tick(root,crystal('#90fce8'));k.scale.setScalar(.57);k.position.z=.89;updates.push(t=>{root.rotation.y+=.46*sin(t*.9)-.25;root.rotation.z=.095; k.position.z=1.05+.17*sin(t*2)})},handset,board,parcel,controller,()=>emblem(true)][page]()
 const stage=document.createElement('div');stage.className='stage';art.append(stage)
 stage.innerHTML='<div class=shadow></div>'
 let cv=renderer.domElement;stage.append(cv)
 if(page===6)stage.insertAdjacentHTML('beforeend','<div class=popctrl>控制中心</div>')
 
 renderFrame()
}
// Bound the whole tilt vector, including diagonals. The slope is continuous at 24°.
const soft=24*pi/180, band=6*pi/180
function tilt(x,y){
 const r=Math.hypot(x,y)
 const scale=r<=soft?1:(soft+band*(r-soft)/(band+r-soft))/r
 yaw=x*scale
 pitch=y*scale
}
let lastTime=0,motionTime=0,idleSpeed=1
function renderFrame(){
 const now=performance.now(), dt=Math.min(.05,(now-lastTime)/1000)
 lastTime=now
 // Pause autonomous rotation under the pointer, then ease back independently of refresh rate.
 idleSpeed=drag?0:1-(1-idleSpeed)*Math.exp(-8*dt)
 motionTime+=dt*idleSpeed
 if(!drag){
  const decay=Math.exp(-5.5*dt)
  yaw*=decay
  pitch*=decay
 }
 root.rotation.set(pitch,yaw,0)
 root.position.y=.135*sin(motionTime*1.43)
 for(const fn of updates)fn(motionTime)
 renderer.render(scene,cam)
}
if(renderer){
 const size=Math.min(820,Math.ceil(innerWidth*devicePixelRatio))
 renderer.setSize(size,size,false)
 const cv=renderer.domElement
 cv.onpointerdown=e=>{
  if(drag||!e.isPrimary)return
  const r=Math.hypot(yaw,pitch)
  const inverse=r<=soft?1:(soft+band*(r-soft)/(soft+band-r))/r
  drag={id:e.pointerId,x:e.clientX,y:e.clientY,yaw:yaw*inverse,pitch:pitch*inverse,
        gain:2.3/Math.max(1,innerWidth)}
  cv.setPointerCapture(e.pointerId)
 }
 cv.onpointermove=e=>{
  if(drag?.id!==e.pointerId)return
  tilt(drag.yaw+(e.clientX-drag.x)*drag.gain,drag.pitch+(e.clientY-drag.y)*drag.gain)
 }
 cv.onpointerup=cv.onpointercancel=cv.onlostpointercapture=e=>{
  if(drag?.id===e.pointerId)drag=null
 }
 window.onblur=()=>{drag=null}
 renderer.setAnimationLoop(()=>{
  if(scene&&!document.hidden)renderFrame()
 })
}

window.onresize=()=>art.style.transform='scale('+innerWidth/660+')';window.onresize()
