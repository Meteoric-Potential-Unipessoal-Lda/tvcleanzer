import json,unicodedata,sys,re,collections
import numpy as np
sys.path.insert(0,'/mnt/user-data/outputs/asst')
import kb,none
from tokenizers import Tokenizer
T=json.load(open('e5pt/tokenizer.json'));V=T['model']['vocab'];print(len(V),T['normalizer'].keys() if T['normalizer'] else None,str(T['normalizer'])[:200],T['pre_tokenizer'],T['model']['unk_id'],[a['content'] for a in T['added_tokens']])
def script(tok):
    s=set()
    for c in tok:
        if c=='▁' or not c.isalpha() and unicodedata.category(c)[0] not in 'M': continue
        n=unicodedata.name(c,'?').split()[0]; s.add(n)
    return s
cap={'LATIN':26000,'CYRILLIC':16000,'GREEK':2500,'ARMENIAN':1500,'GEORGIAN':1500,'DEVANAGARI':2500,'THAI':2500,'CJK':5000,'HIRAGANA':2500,'KATAKANA':2500,'HANGUL':3500,'KATAKANA-HIRAGANA':10}
# every token the app's own texts and the knowledge need stays
tk=Tokenizer.from_file('e5pt/tokenizer.json');o=json.load(open('tr_all.json'))
need=collections.Counter();kbn=set()
txt=[x for k,v in o.items() for x in (v if isinstance(v,list) else v.values())]+[a for it in kb.ITEMS for a in it['A'].split('|')]+[a for v in kb.FAQ.values() for a in v.split('|')]+none.NONE
for e in tk.encode_batch([t.lower() for t in txt if t],add_special_tokens=False): need.update(set(e.ids))
kbt=[a for it in kb.ITEMS for a in it['A'].split('|')]+[a for v in kb.FAQ.values() for a in v.split('|')]+none.NONE+[i for i in kb.FAQ]
for e in tk.encode_batch([t.lower() for t in kbt],add_special_tokens=False): kbn|=set(e.ids)
keep=[];cnt=collections.Counter()
for i,(t,s) in enumerate(V):
    if i<4: keep.append(i);continue
    lower=t==t.lower()
    if not lower: continue            # questions are lower-cased first
    sc=script(t)
    if i in kbn or need[i]>=25: keep.append(i);continue
    if len(sc)==0:
        if len(t)<=3 and i<60000: keep.append(i)
        continue
    if len(sc)>1 and not sc<={'CJK','HIRAGANA','KATAKANA'}: continue
    k=sorted(sc)[0]
    if k in cap and cnt[k]<cap[k]: cnt[k]+=1;keep.append(i)
    elif k in cap and len(t.strip('▁'))==1: keep.append(i)
print(len(keep),cnt)
T['model']['vocab']=[V[i] for i in keep]
T['added_tokens']=[a for a in T['added_tokens'] if a['id']<4]
json.dump(T,open('tok_small.json','w'),ensure_ascii=False)
np.save('keep.npy',np.array(keep))
t2=Tokenizer.from_file('tok_small.json')
for q in ['у меня телек еле ворочается','телевізор дуже гальмує','电视很卡','टीवी बहुत धीमा है','clock over apps','리모컨 분실']:print(t2.encode(q).tokens)
