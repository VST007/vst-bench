#!/usr/bin/env python3
"""Checks result files from phones ("Share all results"), apart from the app: python3 -I ci/check_results.py folder-or-files
Works out every score of today's CPU test again from the raw speeds. "DISAGREEMENTS 0" means the app shows the right numbers.
After a new 1,000 mark or JOBS_VERSION, change O, A, MARK and JOBS here too. Never put result files in the repo."""
import json,os,math,datetime,sys
O=[1214.1979766604916,478.3596235776123,7591.9422723893495,4082.522815823644]
A=[6027.539917282143,1988.3832606322617,41282.65411933936,15698.645790429227]
MARK="S25 Ultra, version 2"; JOBS=2
sc=lambda r,m:1000*math.exp(sum(math.log(x/y) for x,y in zip(r,m))/4)
avg=lambda v:sum(v)/len(v)
def heat(s):
    w=[avg(s[i:i+3]) for i in range(len(s)-2)]; p=max(w); a=avg(s[-max(3,len(s)//10):])
    t=next((i for i in range(len(s)-2) if all(x<.9*p for x in s[i:i+3])),None)
    return round(p),round(a),round(100*a/p),round(100*min(w)/p),t,w.index(p)
T={"SM-S948B":"S26U","SM-S938B":"S25U","Pixel-10-Pro":"Pixel","PMX110":"OPPO","M098FE":"Redmi"}
allbad=0
F=[os.path.join(a,x) for a in sys.argv[1:] if os.path.isdir(a) for x in os.listdir(a) if "vst-bench-result" in x]+[a for a in sys.argv[1:] if os.path.isfile(a)]
for f in sorted(F):
    n=f.split("_")[-1][:-4]; L=[l for l in open(f) if l.strip()]; R=[]
    for l in L:
        try:R.append(json.loads(l))
        except Exception as e:print("BAD LINE",e)
    times=[r["time"] for r in R]
    print("\n=====",T.get(n,n),len(R),"results; double times:",len(times)-len(set(times)),"in order:",times==sorted(times),"apps:",sorted({r["app"] for r in R}))
    p=R[-1]["phone"]; print("android",p["android"],p["build"],"patch",p["patch"],"max",p["max_mhz"])
    for r in R:
        if r.get("jobs")!=JOBS: continue
        d=datetime.datetime.fromtimestamp(r["time"]/1000,datetime.timezone(datetime.timedelta(hours=2))).strftime("%d %b %H:%M"); b=r["before"]
        head=f'{d} {r["app"]} {r["test"]:5}{r.get("power_mode","-"):7} start {b["battery_c"]}°C {b["level"]}% hr {b["headroom"]} chg {b["charging"]}'
        if r["test"]=="cpu":
            if r["ended"]!="complete": print(head,"ENDED",r["ended"]); continue
            o,a=sc(r["one_core_rates"],O),sc(r["all_cores_rates"],A)
            new=r["reference"]==MARK; ok=(round(o),round(a))==(r["one_core"],r["all_cores"])
            if new and not ok: allbad+=1
            print(head,f"one {o:.1f} all {a:.1f}", ("app agrees" if ok else "APP DIFFERS") if new else "(old mark in file)")
        elif r["test"]=="heat":
            S=[sc(x["rates"],A) for x in r["samples"]]
            print(head,r["seconds_planned"],"s",r["ended"],"n",len(S))
            if len(S)<3: continue
            p_,a_,k,lo,t,pi=heat(S); ts=None if t is None else (0 if t==0 else r["samples"][t-1]["t"])
            print(f"    peak {p_} (samples {pi+1}-{pi+3}) after {a_} keeps {k} lowest {lo} throttles {ts} avg {avg(S):.0f}")
            if "work_mhz" in r["samples"][0]:
                got=[r.get(x) for x in("peak","after","keeps","lowest","throttles_after")]
                ok=got==[p_,a_,k,lo,ts]; allbad+=not ok; print("    app:",got,"method",r["method"],"AGREES" if ok else "DIFFERS")
                m=r["phone"]["max_mhz"]; W=[x.get("work_mhz") for x in r["samples"]]; la=max(3,len(S)//10)
                pr=avg(S[-la:])/avg(S[:3]); print(f"    points end/start {pr:.3f}; first scores {[round(x) for x in S[:8]]} last {[round(x) for x in S[-5:]]}")
                dr=[]
                for q in sorted(set(m),reverse=True):
                    c=[i for i,x in enumerate(m) if x==q]; g=[avg([w[i] for i in c]) for w in W]; I=[avg([x["mhz"][i] for i in c]) for x in r["samples"]]
                    s,e=avg(g[:3]),avg(g[-la:]); dr.append(e/s); print(f"    {len(c)}x max {q}: {s:.0f} -> {e:.0f} ({e/s:.3f}) min/max {min(g):.0f}/{max(g):.0f} | resting read {avg(I[:3]):.0f} -> {avg(I[-la:]):.0f} | core spread {max(max(w[i] for i in c)-min(w[i] for i in c) for w in W)}")
                print("    fits:",min(dr)-.08<=pr<=max(dr)+.08,"zeros",sum(x==0 for w in W for x in w),"gap/s",round((r["samples"][-1]["t"])/len(S),2))
                print("    battery",b["battery_c"],"->",max(x["battery_c"] for x in r["samples"]),"warn",[ (x["t"],x["thermal_status"]) for x in r["samples"] if x["thermal_status"]][:1],"max headroom",max((x["headroom"] or 0) for x in r["samples"]))
print("\nDISAGREEMENTS",allbad)
