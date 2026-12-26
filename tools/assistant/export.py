#!/usr/bin/env python3
"""Packs the taught model into assets/assistant/words.bin (4-bit words, 8-bit weights) and checks it."""
import sys,json,struct,os,numpy as np,torch
sys.path.insert(0,os.path.dirname(os.path.abspath(__file__)))
import kb,none
from tokenizers import Tokenizer
from transformers import AutoConfig,AutoModel
ck,out=sys.argv[1],sys.argv[2]
sd=torch.load(ck);S={k:v.numpy() for k,v in sd.items()}
T=json.load(open('tok_small.json'));V=T['model']['vocab'];sm=Tokenizer.from_file('tok_small.json')
N=1+max(int(k.split('.')[2]) for k in S if k.startswith('encoder.layer'));H=384;P=64
E=S['embeddings.word_embeddings.weight'];assert len(E)==len(V)
sc=np.abs(E).max(1)/7+1e-9;err=np.full(len(E),1e9);sb=sc.copy()
for f in np.linspace(.45,1.05,13):
    s=sc*f;q=np.clip(np.round(E/s[:,None]),-8,7);e=((q*s[:,None]-E)**2).sum(1);m=e<err;err[m]=e[m];sb[m]=s[m]
Q=np.clip(np.round(E/sb[:,None]),-8,7).astype(np.int32)+8
print('words: relative error',round(float(np.sqrt(err.sum()/(E**2).sum())),3))
pk=(Q[:,0::2]|(Q[:,1::2]<<4)).astype(np.uint8)
def lin(n):
    W=S[n+'.weight'];s=np.abs(W).max(1)/127;return s.astype('<f4').tobytes()+S[n+'.bias'].astype('<f4').tobytes()+np.round(W/s[:,None]).astype(np.int8).tobytes()
fl=lambda n:S[n].astype('<f4').tobytes()
pos=S['embeddings.position_embeddings.weight'][:P]+S['embeddings.token_type_embeddings.weight'][0]
c=AutoConfig.from_pretrained('e5pt');c.num_hidden_layers=N;c.vocab_size=len(E)
m=AutoModel.from_config(c,add_pooling_layer=any('pooler' in k for k in sd)).eval()
sd['embeddings.word_embeddings.weight']=torch.tensor((Q-8)*sb[:,None],dtype=torch.float32)
for k in sd:
    if k.startswith('encoder') and k.endswith('.weight') and 'LayerNorm' not in k:
        W=sd[k];s=W.abs().max(1,keepdim=True)[0]/127;sd[k]=torch.round(W/s)*s
m.load_state_dict(sd)
def emb(ts):
    o=[]
    for t in ts:
        ids=sm.encode('query: '+t.lower()).ids[:P]
        with torch.no_grad(): h=m(input_ids=torch.tensor([ids]),attention_mask=torch.ones(1,len(ids),dtype=torch.long)).last_hidden_state[0].mean(0)
        o.append((h/h.norm()).numpy())
    return np.array(o)
topics=[i['id'] for i in kb.ITEMS]+list(kb.FAQ)+['NONE'];docs=[]
for i,it in enumerate(kb.ITEMS): docs+=[(i,a) for a in it['A'].split('|')+[(it.get('P') or it['T'])[-1]]]
b=len(kb.ITEMS)
for i,(q,a) in enumerate(kb.FAQ.items()): docs+=[(b+i,x) for x in [q]+a.split('|')]
docs+=[(len(topics)-1,x) for x in none.NONE]
D=emb([d for _,d in docs]);Dq=np.round(D/np.abs(D).max(1,keepdims=True)*127).astype(np.int8)
t=lambda s:struct.pack('<i',len(s.encode()))+s.encode()
with open(out,'wb') as w:
    w.write(struct.pack('<9i',0x314D4C54,len(V),H,N,12,1536,P,len(topics),len(docs)))
    w.write(t('\n'.join(v[0] for v in V)));w.write(np.array([v[1] for v in V],'<f4').tobytes());w.write(sb.astype('<f4').tobytes());w.write(pk.tobytes())
    w.write(pos.astype('<f4').tobytes());w.write(fl('embeddings.LayerNorm.weight')+fl('embeddings.LayerNorm.bias'))
    for i in range(N):
        p=f'encoder.layer.{i}.'
        w.write(b''.join(lin(p+x) for x in ('attention.self.query','attention.self.key','attention.self.value','attention.output.dense')))
        w.write(fl(p+'attention.output.LayerNorm.weight')+fl(p+'attention.output.LayerNorm.bias')+lin(p+'intermediate.dense')+lin(p+'output.dense')+fl(p+'output.LayerNorm.weight')+fl(p+'output.LayerNorm.bias'))
    w.write(t('\n'.join(topics)));w.write(np.array([i for i,_ in docs],'<u2').tobytes());w.write(Dq.tobytes())
import evalset
print(round(os.path.getsize(out)/1e6,1),'MB',len(docs),'ways of asking')
def score(Qs,name):
    X=emb([q for q,_ in Qs]);SS=X@(Dq/np.linalg.norm(Dq.astype(float),axis=1,keepdims=True)).T;t1=t3=n=nn=nt=0;rows=[]
    for i,(q,ok) in enumerate(Qs):
        r=[]
        for j in np.argsort(-SS[i]):
            k=topics[docs[j][0]]
            if k not in [a for a,_ in r]: r.append((k,round(float(SS[i,j]),2)))
            if len(r)==4:break
        if ok=='NONE':
            nt+=1;nn+=r[0][0]=='NONE';rows.append((q,ok,r[0][0]=='NONE',r));continue
        n+=1;h=[any(k.startswith(x) for x in ok.split(',')) for k,_ in r[:3]];t1+=h[0];t3+=any(h);rows.append((q,ok,h[0],r))
    print(name,f'first {t1}/{n}, in three {t3}/{n}, off-topic {nn}/{nt}')
    if 'v' in sys.argv:
        for q,ok,h,r in rows:
            if not h: print('  ',q,[(k[:20],s) for k,s in r[:3]])
    return rows
R=score(evalset.Q,'dev')
if 'blind' in sys.argv:
    import evalset2;R+=score(evalset2.Q,'blind')
json.dump(R,open('rows.json','w'),ensure_ascii=False)
json.dump([[q,emb([q])[0][:8].tolist(),sm.encode('query: '+q.lower()).ids] for q in ['у меня телек еле ворочается','телевізор дуже гальмує','电视很卡','टीवी बहुत धीमा है','clock over apps','ma télé est lente ☹']],open('check.json','w'))
