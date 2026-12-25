# HEL-2267: profile and leg plan. Usage (from anywhere): python3 -I plan.py <scratch> <old-weights.tsv>
# <scratch> holds what fetch-junit.sh wrote, weights-main5.tsv (generator output) and rows604.tsv (HEL-604's rows);
# <old-weights.tsv> is main's version before this change: git show d398d6561:backend/project/test-suite-weights.tsv
import sys, glob, os
import xml.etree.ElementTree as ET
S=sys.argv[1]
# HEL-2264's suites, not on main: its lane's local JUnit seconds + 1.0
r2264={'com.helio.domain.connectors.'+n:v for n,v in (('SqlStepLimitGuardSpec',12.412),('SqlStepLimitReadSpec',12.748),
    ('SqlStepLimitTestAndCancelSpec',20.383),('SqlStepLimitTlsSpec',3.918),('SqlOpenConnectionSpec',5.060))}
def load(p):
    d={}
    for l in open(p):
        l=l.strip()
        if l and not l.startswith('#'):
            a=l.split('\t'); d[a[0]]=float(a[1])
    return d
def lpt(names,w,bins):
    v=sorted(w.values()); med=v[len(v)//2]
    out=[[] for _ in range(bins)]; loads=[0.0]*bins
    for n in sorted(set(names),key=lambda n:(-w.get(n,med),n)):
        i=min(range(bins),key=lambda i:(loads[i],i)); loads[i]+=w.get(n,med); out[i].append(n)
    return out,med
old=load(sys.argv[2]); new=load(S+'/weights-main5.tsv')
r604=load(S+'/rows604.tsv')
runs=[os.path.basename(p) for p in sorted(glob.glob(S+'/junit/*'))]
steps={}
for r in runs:
    for l in open(f'{S}/win-{r}.tsv'):
        a=l.rstrip().split('\t'); steps[r,a[0][9:-1]]=int(a[4])
obs={}
for r in runs:
    for leg in '0123':
        for f in glob.glob(f'{S}/junit/{r}/{leg}/*.xml'):
            x=ET.parse(f).getroot(); obs[r,leg,x.get('name')]=float(x.get('time'))
suites={r:{n for (q,l,n) in obs if q==r} for r in runs}
latest=suites['51824757211']
print('suites in run',{r:len(suites[r]) for r in runs},'missing weight today',len([n for n in latest if n not in old]),'today median',lpt([],old,1)[1],'new median',lpt([],new,1)[1])
print('suite legs constant:',sum(1 for n in latest if len({l for (q,l,m) in obs if m==n})==1),'of',len(latest))
# speed factor per leg-run: median ratio of suite time to its mean over runs
mean={}
for (r,l,n),t in obs.items(): mean.setdefault(n,[]).append(t)
mean={n:sum(v)/len(v) for n,v in mean.items()}
print('run leg step_s sum_junit speed(sum/sum mean) weight_sum weight/2 step-weight/2')
for (r,l),s in sorted(steps.items()):
    ns=[n for (q,k,n) in obs if (q,k)==(r,l)]
    j=sum(obs[r,l,n] for n in ns); m=sum(mean[n] for n in ns); w=sum(new.get(n,0) for n in ns)
    print(r,l,s,round(j),round(j/m,3),round(w),round(w/2),round(s-w/2), round(s/(w/2),3))
print('unweighted total s', round(sum(new[n] for n in latest if n not in old)))
print('planned weight per leg, and seconds = weight/2 x 1.11 (median step/half seen) and x 1.36 (slowest seen)')
for label,extra in (('main now',{}),('main+604',r604),('main+604+2264',{**r604,**r2264})):
    w={**new,**extra}
    for wl,ww in (('old weights',{**old,**extra}),('new',w)):
        for k in (4,5):
            bins,_=lpt(latest|set(extra),ww,k)
            loads=[sum(w[n] for n in b) for b in bins]
            print(label,wl,k,'legs',[round(x) for x in loads],'median s',[round(x/2*1.11) for x in loads],'slowest-seen s',[round(x/2*1.36) for x in loads])
print('top',sorted(new.items(),key=lambda x:-x[1])[:20])
