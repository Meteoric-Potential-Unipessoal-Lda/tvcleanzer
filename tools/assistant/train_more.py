# the second stage: goes on from r600.pt (train.py stopped at step 600), smaller distil batch
import sys,json,random,time,copy,numpy as np,torch,torch.nn as nn,torch.nn.functional as F
sys.path.insert(0,'/mnt/user-data/outputs/asst')
import kb,none,evalset
from tokenizers import Tokenizer
from transformers import AutoModel
torch.set_num_threads(2);random.seed(7);torch.manual_seed(7)
LAY=[int(x) for x in sys.argv[1].split(',')];STEPS=int(sys.argv[2]);OUT=sys.argv[3]
big=Tokenizer.from_file('e5pt/tokenizer.json');sm=Tokenizer.from_file('tok_small.json');keep=np.load('keep.npy')
teach=AutoModel.from_pretrained('e5pt').eval()
stu=copy.deepcopy(teach)
stu.embeddings.word_embeddings=nn.Embedding.from_pretrained(teach.embeddings.word_embeddings.weight[torch.tensor(keep)].clone(),freeze=True,padding_idx=1)
stu.encoder.layer=nn.ModuleList([stu.encoder.layer[i] for i in LAY])
def enc(m,tk,texts):
    e=tk.encode_batch(['query: '+t.lower() for t in texts]);n=min(40,max(len(x.ids) for x in e))
    ids=torch.full((len(e),n),1);am=torch.zeros((len(e),n),dtype=torch.long)
    for i,x in enumerate(e): k=min(n,len(x.ids));ids[i,:k]=torch.tensor(x.ids[:k]);am[i,:k]=1
    h=m(input_ids=ids,attention_mask=am).last_hidden_state
    return F.normalize((h*am[...,None]).sum(1)/am.sum(1,keepdim=True),dim=-1)
o=json.load(open('tr_all.json'));ix={k:i for i,k in enumerate(o['keys'])};langs=[l for l in o if l!='keys' and not l.startswith('L_')]
def trs(s):
    r=[]
    for l in langs:
        v=(o[l][ix[s]] if s in ix else o['L_'+l].get(s));
        if v: r.append(v)
    return r
cls={}
for it in kb.ITEMS:
    t=(it.get('P') or it['T'])[-1]
    cls[it['id']]=(it['A'].split('|')+[t],trs(t) if len(t)>4 else [])
for q,a in kb.FAQ.items(): cls[q]=([q]+a.split('|'),trs(q))
cls['NONE']=(none.NONE,[])
names=list(cls);print(len(names),'classes')
corpus=[x for k,v in o.items() for x in (v if isinstance(v,list) else v.values()) if x and 6<len(x)<60]
allask=[a for c in cls.values() for a in c[0]]
corpus+=allask*12;random.shuffle(corpus);print('corpus',len(corpus))
pre=['','','','','как ','хочу ','помоги ','а как ','можно ли ','слушай ','не могу понять ','подскажи ','мне надо ']
syn=[('телевизор','телек'),('телевизор','телик'),('телевизор','тв'),('телевизора','телека'),('телевизоре','телеке'),('приложение','программа'),('приложения','программы'),('убрать','убери'),('включить','включи'),('поставить','поставь'),('показать','покажи'),('сделать','сделай'),('выключить','выключи')]
def aug(s):
    if random.random()<.35:
        a,b=random.choice(syn);s=s.replace(a,b)
    if any('а'<=c<='я' for c in s) : s=random.choice(pre)+s
    w=s.split()
    if len(w)>3 and random.random()<.25: w.pop(random.randrange(len(w)))
    s=' '.join(w)
    if len(s)>8 and random.random()<.15: i=random.randrange(1,len(s)-1);s=s[:i]+s[i+1:]
    return s
par=[p for p in stu.parameters() if p.requires_grad];opt=torch.optim.AdamW(par,lr=2e-4,weight_decay=.01)
BS=16
stu.load_state_dict(torch.load('r600.pt'));t0=time.time()
def evalu():
    stu.eval()
    with torch.no_grad():
        dt=[(n,a) for n in names for a in cls[n][0]];D=torch.cat([enc(stu,sm,[a for _,a in dt[i:i+64]]) for i in range(0,len(dt),64)])
        S=(enc(stu,sm,[q for q,_ in evalset.Q])@D.T).numpy()
    t1=t3=n=nn_=0
    for i,(q,ok) in enumerate(evalset.Q):
        r=[]
        for j in np.argsort(-S[i]):
            if dt[j][0] not in r: r.append(dt[j][0])
            if len(r)==3:break
        if ok=='NONE': nn_+=r[0]=='NONE';continue
        n+=1;h=[any(k.startswith(x) for x in ok.split(',')) for k in r];t1+=h[0];t3+=any(h)
    stu.train();return t1,t3,n,nn_
ci=0
for st in range(STEPS):
    lr=1.6e-4*min(1,(st+1)/50)*max(.03,1-st/STEPS)
    for g in opt.param_groups:g['lr']=lr
    b=corpus[ci:ci+BS];ci=(ci+BS)%(len(corpus)-BS)
    with torch.no_grad(): t=enc(teach,big,b)
    z=enc(stu,sm,b);loss=(1-(z*t).sum(-1)).mean()*8+F.mse_loss(z@z.T,t@t.T)*20
    if st>-1:
        c=random.sample(names,24);x=[];y=[]
        for i,n in enumerate(c):
            a=cls[n][0];x+= [aug(q) for q in random.sample(a,min(2,len(a)))]
            y+=[i]*min(2,len(a))
            if cls[n][1]: x.append(random.choice(cls[n][1]));y.append(i)
        e=enc(stu,sm,x);y=torch.tensor(y);s=e@e.T/.05;s.fill_diagonal_(-1e9);pos=(y[:,None]==y[None]).float();pos.fill_diagonal_(0)
        lp=s-torch.logsumexp(s,1,keepdim=True);loss=loss+ .5*(-(lp*pos).sum(1)/pos.sum(1).clamp(min=1)).mean()
    opt.zero_grad();loss.backward();nn.utils.clip_grad_norm_(par,1.);opt.step()
    if st%200==199: print(st+1,round(loss.item(),3),evalu(),f'{time.time()-t0:.0f}s',flush=True);torch.save(stu.state_dict(),OUT)
torch.save(stu.state_dict(),OUT)
