"""Render the launcher path from ic_launcher_omniquest.xml for desktop."""
from pathlib import Path
from PIL import Image, ImageDraw
d = Path("build/Helper.iconset")
d.mkdir(exist_ok=True, parents=True)
im = Image.new("RGBA", (2160,2160))
draw = ImageDraw.Draw(im)
draw.rounded_rectangle((160,160,2000,2000),340,fill="#111827")
pts = [(43,32),(65,32)]
for x1,y1,x2,y2,x3,y3 in [(77,32,83,39,82,50),(81,61,74,68,63,68),(63,68,45,68,45,68),
                             (34,68,27,61,26,50),(25,39,31,32,43,32)]:
    x,y = pts[-1]
    for i in range(1,101):
        t = i / 100
        u = 1-t
        pts.append(tuple(u**3*a+3*u*u*t*b+3*u*t*t*c+t**3*e for a,b,c,e in
                         [(x,x1,x2,x3),(y,y1,y2,y3)]))
for path in (pts,[(65,62),(77,74)]):
    draw.line([(round(x*20),round(y*20)) for x,y in path],fill="#67E8F9",width=150,joint="curve")
for x,y in [(65,62),(77,74)]:
    draw.ellipse((x*20-75,y*20-75,x*20+75,y*20+75),fill="#67E8F9")
for n in (16,32,128,256,512):
    for k in (1,2):
        im.resize((n*k,n*k),Image.Resampling.LANCZOS).save(d/f"icon_{n}x{n}{'@2x' if k==2 else ''}.png")
im.save("build/Helper.ico", sizes=[(n,n) for n in (16,32,48,64,128,256)])
