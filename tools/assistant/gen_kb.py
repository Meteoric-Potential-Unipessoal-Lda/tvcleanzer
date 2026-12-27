#!/usr/bin/env python3
"""tools/assistant/kb.py → lib/services/helper_kb.dart. Run from the repo root. Checks every label:
each one must be a string the app translates (tools/l10n/keys.json)."""
import json, os, re, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import kb
keys = set(json.load(open('tools/l10n/keys.json', encoding='utf-8')))
q = lambda s: "'" + s.replace('\\', '\\\\').replace("'", "\\'") + "'"
free = lambda s: s == '⋮' or re.match(r'^(\d|Google TV)', s)
bad = []
def ok(s):
    if s and s not in keys and not (s == '⋮' or re.match(r'^\d', s)): bad.append(s)
    return s
out = ["// Made by tools/assistant/gen_kb.py from kb.py — do not edit by hand.",
       "import '../screens/faq_screen.dart';", "", "/// Every setting and screen the helper can point to (labels: Russian sources of [tr]).",
       "const helperItems = <HelpItem>["]
seen = set()
for it in kb.ITEMS:
    assert it['id'] not in seen, it['id']; seen.add(it['id'])
    a = [q(it['id'])]
    if it.get('P'): a.append('path: [' + ', '.join(q(ok(s)) for s in it['P']) + ']')
    if it.get('T'): a.append('tv: [' + ', '.join(q(ok(s)) for s in it['T']) + ']')
    if it.get('H'): a.append('hint: ' + q(ok(it['H'])))
    if it.get('tab') is not None: a.append(f"tab: {it['tab']}")
    if it.get('act'): a.append('act: ' + q(it['act']))
    if it.get('S'):
        ty, key, need, vals = it['S']
        a.append(f"set: HelpSet({q(ty)}, {q(key)}, {need}, [" + ', '.join(f'({v}, {q(ok(l))})' for v, l in vals) + '])')
    out.append('  HelpItem(' + ', '.join(a) + '),')
out += ['];', '', "/// How people ask (Russian and English): for the word search only, never shown.",
        'const helperAsks = <String, String>{']
for it in kb.ITEMS: out.append(f"  {q(it['id'])}: {q(it['A'])},")
faq = open('lib/screens/faq_screen.dart', encoding='utf-8').read()
for k, v in kb.FAQ.items():
    assert q(k) in faq, 'no such FAQ question: ' + k
    out.append(f'  {q(k)}: {q(v)},')
out += ['};', '']
# «Гороскоп» is Russian on purpose: assistant.dart leaves it out of the app in other languages
bad = [b for b in bad if b not in ('Гороскоп', 'Показывать на телевизоре')]
if bad: sys.exit('not translated by the app: ' + repr(sorted(set(bad))))
open('lib/services/helper_kb.dart', 'w', encoding='utf-8', newline='\n').write('\n'.join(out))
print('helper_kb.dart:', len(kb.ITEMS), 'items,', len(kb.FAQ), 'long answers')
