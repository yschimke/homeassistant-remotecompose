"""Records the made-up home in every Terrazzo look: one dashboard per look. rec.py OUT W H FONTSCALE [look...]"""
import copy,json,sys,types,importlib,urllib.request,urllib.error,time,math,concurrent.futures as cf
from pathlib import Path
import os;R=os.environ.get("TERRAZZO_REPO","/home/user/homeassistant-remotecompose")
p=types.ModuleType("terrazzo_rules");p.__path__=[R+"/custom_components/terrazzo"];sys.modules[p.__name__]=p
sys.dont_write_bytecode=True
w=importlib.import_module("terrazzo_rules.wall_api")
S="https://ha.coo.ee"
out=Path(sys.argv[1]);W,H=int(sys.argv[2]),int(sys.argv[3]);F=float(sys.argv[4]);only=sys.argv[5:]
out.mkdir(parents=True,exist_ok=True)
def s(v,n,**a):return {"state":v,"attributes":{"friendly_name":n,**a}}
def T(e,n,**k):return {"type":"tile","entity":e,"name":n,**k}
def Hd(t):return {"type":"heading","heading":t}
def clim(n,t,now,act):return s("heat",n,temperature=t,current_temperature=now,hvac_action=act,hvac_modes=["off","heat"],min_temp=7,max_temp=30,target_temp_step=0.5,supported_features=385)
ST={"light.sofa":s("on","Sofa lamp",brightness=180,color_mode="brightness",supported_color_modes=["brightness"]),
"cover.garage":s("closed","Garage door",device_class="garage",supported_features=15,current_position=0),
"switch.coffee":s("off","Coffee"),"climate.hall":clim("Hall",21,19.5,"heating"),"climate.bedroom":clim("Bedroom",18,18.5,"idle"),
"sensor.temperature":s("21.4","Temperature",unit_of_measurement="°C",device_class="temperature"),
"sensor.humidity":s("47","Humidity",unit_of_measurement="%",device_class="humidity"),
"sensor.power":s("640","Power",unit_of_measurement="W",device_class="power"),
"binary_sensor.door":s("on","Back door",device_class="door"),
"weather.home":s("partlycloudy","Home",temperature=8.4,temperature_unit="°C",humidity=71,wind_speed=14,wind_speed_unit="km/h",pressure=1014,pressure_unit="hPa")}
HIST={"sensor.temperature":[f"{20+1.8*math.sin(i/7)+0.5*math.sin(i/2.3):.1f}" for i in range(48)]}
SECT=[
 [Hd("Living room"),T("light.sofa","Sofa lamp"),T("cover.garage","Garage door"),T("climate.hall","Hall",state_content=["hvac_action","current_temperature"]),T("sensor.temperature","Temperature")],
 [{"type":"weather-forecast","entity":"weather.home","show_current":True,"show_forecast":False}],
 [{"type":"entities","title":"Around the house","entities":["sensor.humidity","light.sofa","switch.coffee","binary_sensor.door"]}],
 [{"type":"gauge","entity":"sensor.power","min":0,"max":3000},{"type":"gauge","entity":"sensor.humidity","min":0,"max":100}],
 [{"type":"button","entity":"switch.coffee"},{"type":"button","entity":"light.sofa"}],
 [{"type":"light","entity":"light.sofa"}],
 [{"type":"thermostat","entity":"climate.hall"}],
 [{"type":"history-graph","title":"Temperature","hours_to_show":24,"entities":[{"entity":"sensor.temperature"}]}],
]
NAMES=["tiles","weather","entities","gauges","buttons","light","thermostat","graph"]
def ask(path,body=None):
    r=urllib.request.Request(S+path,json.dumps(body).encode() if body else None,{"Content-Type":"application/json","User-Agent":"terrazzo-wall-sample"})
    for n in range(4):
        try:return urllib.request.urlopen(r,timeout=60).read()
        except urllib.error.HTTPError as e:
            if e.code not in(429,502,503) or n==3:raise
        except OSError:
            if n==3:raise
        time.sleep(3*2**n)
def one(a):
    st,dark,name,sect=a
    card=w.panel_card({"type":"vertical-stack","cards":pack(sect)},(1.0,F,W,H,"androidx"))
    ents=[e for e,_ in w.slot_entries(card)]
    b={"card":w.strip_wrapper_meta(card),"states":{e:ST[e] for e in ents if e in ST},"cardStyle":st,"dark":dark,"timeZone":"UTC",
       "player":{"display":{"density":1,"fontScale":F,"width":W,"height":H},"profile":"androidx","colors":w.card_colors("#000000",dark)}}
    if name=="graph":b["history"]=HIST
    try:
        m=json.loads(ask("/api/cards/resolve",b));rc=ask(m["blob"]);(out/f"{m['sha256'][:16]}.rc").write_bytes(rc)
        return st,dark,name,ents,m,len(rc),None
    except urllib.error.HTTPError as e:return st,dark,name,ents,None,0,f"{e.code} {e.read()[:160]}"
def pack(cards):
    o=[];row=[]
    for c in cards:
        if c["type"] in("tile","button","gauge"):
            row.append(c)
            if len(row)==2:o.append({"type":"horizontal-stack","cards":row});row=[]
        else:o.append(c)
    return o+row
looks=[(i,m=="dark") for i,_,ms in w.THEMES for m in ms if not only or i in only]
jobs=[(st,d,n,x) for st,d in looks for n,x in zip(NAMES,SECT)]
res={}
with cf.ThreadPoolExecutor(5) as ex:
    for st,d,n,ents,m,size,err in ex.map(one,jobs):
        res[st,d,n]=(ents,m,size)
        if err:print("FAIL",st,"dark" if d else "light",n,err,flush=True)
        elif not m.get("exact"):print("inexact",st,d,n)
dash=[]
for st,d in looks:
    sc=[]
    for n in NAMES:
        ents,m,size=res[st,d,n]
        if m:sc.append({"id":f"v0.p{NAMES.index(n)}-{NAMES.index(n)}","slots":ents,"fixed":m["bindings"],"changes":{},"designs":[{"when":{},"sha":m["sha256"]}]})
    u=f"{st}-{'dark' if d else 'light'}"
    dash.append({"url_path":u,"title":u,"views":[{"title":u,"path":"home","screens":sc}]})
    print(u,sum(res[st,d,n][2] for n in NAMES),[res[st,d,n][2] for n in NAMES])
(out/"sample.json").write_text(json.dumps({"entities":{},"dashboards":dash},ensure_ascii=False))
# The dark looks alone, for the board, whose flash is small.
import shutil
small=out.parent/(out.name+"-dark");small.mkdir(exist_ok=True)
dash=[d for d in dash if d["url_path"].endswith("-dark")]
for d in dash:
    for x in d["views"][0]["screens"]:shutil.copy(out/f"{x['designs'][0]['sha'][:16]}.rc",small)
(small/"sample.json").write_text(json.dumps({"entities":{},"dashboards":dash},ensure_ascii=False))
