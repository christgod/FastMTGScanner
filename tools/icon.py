import math,random,os,sys
random.seed(11)
cx=cy=54
def eye(w,h,k=.5):
    # almond with pointed corners
    return f"M{cx-w},{cy}C{cx-w*k:.1f},{cy-h*1.28:.1f} {cx+w*k:.1f},{cy-h*1.28:.1f} {cx+w},{cy}C{cx+w*k:.1f},{cy+h*1.28:.1f} {cx-w*k:.1f},{cy+h*1.28:.1f} {cx-w},{cy}z"
def flames(w,h,n,lo,hi,lean):
    # closed ring of curved tongues around an ellipse
    p=[];d=""
    for i in range(n):
        a0=2*math.pi*i/n; a1=2*math.pi*(i+1)/n; am=(a0+a1)/2
        pt=lambda a,s:(cx+w*s*math.cos(a),cy+h*s*math.sin(a))
        L=random.uniform(lo,hi)*(1+.18*abs(math.cos(am)))
        x0,y0=pt(a0,1);x1,y1=pt(a1,1)
        tx,ty=pt(am+lean,1); r=math.hypot(tx-cx,ty-cy); tx+= (tx-cx)/r*L; ty+=(ty-cy)/r*L
        c0=pt(a0+(a1-a0)*.1,1+.45*L/r); c1=pt(a0+(a1-a0)*.75,1.0+.05)
        if i==0: d=f"M{x0:.1f},{y0:.1f}"
        d+=f"Q{c0[0]:.1f},{c0[1]:.1f} {tx:.1f},{ty:.1f}Q{c1[0]:.1f},{c1[1]:.1f} {x1:.1f},{y1:.1f}"
    return d+"z"
slit="M54,35.5C56.6,41 58,47.5 58,54C58,60.5 56.6,67 54,72.5C51.4,67 50,60.5 50,54C50,47.5 51.4,41 54,35.5z"
def g(id,r,stops): return dict(id=id,r=r,stops=stops)
layers=[ # name, path, gradient
 ("outer",flames(25,16,22,5,12,.10),g("a",38,[(0,"#FFE0401A"),(.6,"#FFB3200F"),(1,"#FF5A0A0A")])),
 ("inner",flames(23,14,18,3,7,-.08),g("b",32,[(0,"#FFFFB02E"),(.65,"#FFFF7A1A"),(1,"#FFD93A12")])),
 ("eye",eye(28,16),g("c",28,[(0,"#FFFFF3B0"),(.35,"#FFFFC93C"),(.7,"#FFFF8A1F"),(1,"#FFC22A0E")])),
 ("halo","M54,36.5a17.5,17.5 0 1 1 0,35a17.5,17.5 0 1 1 0,-35z",g("d",17.5,[(0,"#FFFFF8D0"),(.45,"#FFFFD24A"),(.8,"#88FF9A20"),(1,"#00FF8A1F")])),
]
bg=g("z",76,[(0,"#FF4A120C"),(.45,"#FF1E0B0D"),(1,"#FF0A0708")])
def svg():
    def grad(q):
        return f'<radialGradient id="{q["id"]}" gradientUnits="userSpaceOnUse" cx="54" cy="54" r="{q["r"]}">'+''.join(f'<stop offset="{o}" stop-color="#{c[3:]}" stop-opacity="{int(c[1:3],16)/255:.2f}"/>' for o,c in q["stops"])+'</radialGradient>'
    body='<rect width="108" height="108" fill="url(#z)"/>'+''.join(f'<path d="{p}" fill="url(#{q["id"]})"/>' for _,p,q in layers)+f'<path d="{slit}" fill="#120506"/>'
    defs=grad(bg)+''.join(grad(q) for *_,q in layers)
    # launcher masks show the middle 72 units
    def tile(x,s,clip): return f'<svg x="{x}" y="10" width="{s}" height="{s}" viewBox="18 18 72 72"><g clip-path="url(#{clip})">{body}</g></svg>'
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="900" height="420"><defs>{defs}<clipPath id="ci"><circle cx="54" cy="54" r="36"/></clipPath><clipPath id="sq"><rect x="18" y="18" width="72" height="72" rx="20"/></clipPath></defs><rect width="900" height="420" fill="#8a94a6"/>'+tile(10,400,"sq")+tile(420,300,"ci")+tile(740,96,"sq")+tile(850,48,"ci")+'</svg>'
def vec(items):
    o='<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    xmlns:aapt="http://schemas.android.com/aapt"\n    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n'
    for name,p,q in items:
        if isinstance(q,str): o+=f'    <!-- {name} -->\n    <path android:fillColor="{q}" android:pathData="{p}" />\n'; continue
        o+=f'    <!-- {name} -->\n    <path android:pathData="{p}">\n        <aapt:attr name="android:fillColor">\n            <gradient android:type="radial" android:centerX="54" android:centerY="54" android:gradientRadius="{q["r"]}">\n'
        o+=''.join(f'                <item android:offset="{a}" android:color="{c}" />\n' for a,c in q["stops"])
        o+='            </gradient>\n        </aapt:attr>\n    </path>\n'
    return o+'</vector>\n'
open('icon.svg','w').write(svg())
if len(sys.argv)>1:
    d=sys.argv[1]
    open(d+'/ic_bg.xml','w').write(vec([("dark glow","M0,0h108v108h-108z",bg)]))
    open(d+'/ic_fg.xml','w').write(vec(layers+[("pupil",slit,"#FF120506")]))
    # single colour version for themed icons: flames with the eye and pupil cut out
    ring=eye(28,16)
    m=vec([("flames",layers[0][1]+ring,"#FFFFFFFF"),("iris","M54,42a12,12 0 1 1 0,24a12,12 0 1 1 0,-24z"+slit,"#FFFFFFFF")]).replace('<path ','<path android:fillType="evenOdd" ')
    open(d+'/ic_mono.xml','w').write(m)
    open(d+'/ic_launcher.xml','w').write('<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n    <background android:drawable="@drawable/ic_bg" />\n    <foreground android:drawable="@drawable/ic_fg" />\n    <monochrome android:drawable="@drawable/ic_mono" />\n</adaptive-icon>\n')
