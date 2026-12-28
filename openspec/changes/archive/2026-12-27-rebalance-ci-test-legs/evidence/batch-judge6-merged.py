# usage: python3 -I judge6.py <new/> <weights.tsv> ; replays finished runs on 5 and 6 backend groups
# Tables come from main runs. Splits are judged on pull request runs, which build no table.
import sys,glob,os
import xml.etree.ElementTree as ET
from statistics import mean,median
S,W=sys.argv[1:3]
def load(p):
    d={}
    for l in open(p):
        l=l.strip()
        if l and not l.startswith('#'):
            a=l.split('\t'); d[a[0]]=float(a[1])
    return d
def lpt(names,w,bins,default):
    out=[[] for _ in range(bins)]; loads=[0.0]*bins
    for n in sorted(set(names),key=lambda n:(-w.get(n,default),n)):
        i=min(range(bins),key=lambda i:(loads[i],i)); loads[i]+=w.get(n,default); out[i].append(n)
    return out
def xml(pattern):
    for f in sorted(glob.glob(f'{S}/{pattern}')):
        x=ET.parse(f).getroot(); yield f.split('/'),x.get('name'),float(x.get('time'))
def read(root):
    T={(p[-3],int(p[-2]),n):t for p,n,t in xml(f'{root}junit/*/*/*.xml')}; step={}
    for p in glob.glob(f'{S}/{root}win-*.tsv'):
        for l in open(p):
            a=l.rstrip().split('\t'); step[p.split('win-')[1][:-4],int(a[0][9:-1])]=int(a[4])
    return T,step
def p75(w): v=sorted(w.values()); return v[-(-3*len(v)//4)-1]
def med(w): v=sorted(w.values()); return v[len(v)//2]
setup=load(os.path.join(os.path.dirname(W),'test-suite-setup.tsv'))
def table(T):
    b={}
    for (_,_,n),t in T.items(): b.setdefault(n,[]).append(t)
    return {n:mean(v)+max(1.0,setup.get(n,1.0)) for n,v in b.items()}
w=load(W); M,Ms=read(''); P,Ps=read('pr/')
last=max(r for r,_ in Ms); main={n for (r,_,n) in M if r==last}
J=table(P); base=table(M)
miss=[n for n in main if n not in J]
for n in miss: J[n]=base[n]
print('newest main run',last,'suites',len(main),'| without a row in the given table',len([n for n in main if n not in w]),'| judged from main because no PR run has them',len(miss))
for lab,St in(('main',Ms),('PR',Ps)):
    R={r for r,_ in St}; mx=[max(St[r,g] for g in range(5)) for r in R]
    print('MEASURED (5 groups)',lab,'runs',len(R),'slowest step per run: median',round(median(mx)),'max',max(mx),'over 700:',sum(x>700 for x in mx),'over 840:',sum(x>840 for x in mx))
# work that is not on main yet: CI reports where a run exists, else the lane's local reports scaled to CI speed
Q={(p[-3],int(p[-2]),n):t for p,n,t in xml('open/junit/*/*/*.xml')}; TQ=table(Q)
L={n:(p[-2],t) for p,n,t in xml('open-local/*/*.xml')}
both=[n for n in L if n in TQ and L[n][0]=='HEL-2271' and L[n][1]>1]
raw={n:t for (_,_,n),t in Q.items()}; k=sum(raw[n] for n in both)/sum(L[n][1] for n in both)
new={}
for (_,_,n) in P:
    if n not in main: new[n]=J[n]
for n in TQ:
    if n not in main and n not in new: new[n]=TQ[n]
grown={}
for n,(tk,t) in L.items():
    est=t*k+1.0
    if n not in main: new.setdefault(n,est)
    elif est>J[n]: grown[n]=est-J[n]
print('local to CI factor',round(k,2),'| suites not on main',len(new),'seconds',round(sum(new.values())),'| growth of existing suites on open branches',round(sum(grown.values())))
JL={**J,**new}; 
for n,x in grown.items(): JL[n]+=x
act={}
for T in (M,P):
    for (r,g,n) in T: act.setdefault((r,g),[]).append(n)
den={q:sum(JL[n] if n in new else J.get(n,base.get(n,0)) for n in v) for q,v in act.items()}
allS={**Ms,**Ps}; R=sorted({r for r,_ in allS})
def replay(ld):
    mx=[]
    for r in R:
        s=[30+(allS[r,g]-30)*ld[g]/den[r,g] for g in range(5)]
        if len(ld)==6: s.append(30+(median(allS[r,g] for g in range(5))-30)*ld[5]/mean(den[r,g] for g in range(5)))
        mx.append(max(s))
    return f'median {median(mx):.0f} max {max(mx):.0f}, over 700: {sum(x>700 for x in mx)} of {len(mx)}, over 840: {sum(x>840 for x in mx)}'
wl={**w,**{n:JL[n] for n in new}}
for tree,ns,j,tabs in(('main',main,J,(('given table',w),)),('open branches landed',main|set(new),JL,(('given table (p75 for new suites)',w),('table with rows for them',wl)))):
    for lab,t in tabs:
        for b in(5,6):
            ld=[sum(j[n] for n in g) for g in lpt(ns,t,b,p75(t))]
            print(tree,'|',lab,'|',b,'groups',[round(x) for x in ld],'heaviest/mean',round(max(ld)/mean(ld),3),'| slowest step per run:',replay(ld))

# HEL-2271 batch: the merged tree itself. argv[3] lists suites with no row, argv[4] test files the batch changed.
# Existing suites are judged as above (pull request runs that built no table); the batch's new suites from their own CI runs
# (their rows); a suite with no CI run at the planner's default; a suite the batch changed at the larger of the two.
tbl = load(W)
norow = [l.split()[1] for l in open(sys.argv[3]) if l.startswith('missing')]
names = set(tbl) | set(norow)
own = {(p[-3], int(p[-2]), n): t for p, n, t in xml('../../HEL-2271/weights/junit/*/*/*.xml')}
batch = table(own)
Jm = dict(J)
for n in names:
    if n not in main:
        Jm[n] = tbl.get(n, p75(tbl))
changed = {l.strip().split('/scala/')[1][:-6].replace('/', '.') for l in open(sys.argv[4]) if l.strip().endswith('.scala')}
for n in names & main & changed:
    Jm[n] = max(Jm.get(n, base.get(n, 0)), batch.get(n, 0))
JL.update(Jm)
for b in (5, 6):
    ld = [sum(Jm.get(n, base.get(n, 0)) for n in g) for g in lpt(names, tbl, b, p75(tbl))]
    print('MERGED BATCH TREE |', len(names), 'suites, no row:', len(norow), '|', b, 'groups', [round(x) for x in ld],
          'heaviest/mean', round(max(ld) / mean(ld), 3), '| slowest step per run:', replay(ld))
