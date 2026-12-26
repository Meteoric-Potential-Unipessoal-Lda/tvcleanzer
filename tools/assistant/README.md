# The helper (Помощник)

`kb.py` — what it knows: every setting and screen, how people ask for it, what it can switch itself.
Answers are put together from the app's own translated labels, so they are always in the app's language
and cannot name a button that does not exist.

After a change in `kb.py`:

    python3 tools/assistant/gen_kb.py          # lib/services/helper_kb.dart (fast, always)

New topics also need the model taught again (needs torch, about 40 minutes on two cores):

    # once: intfloat/multilingual-e5-small (MIT) into ./e5pt, all translations into tr_all.json
    python3 prune.py                           # the words of our 30 languages: tok_small.json, keep.npy
    python3 train.py 1,3,5,7,9,11 2600 s6.pt   # six layers of twelve; stopped at step 600 -> r600.pt
    python3 train_more.py 1,3,5,7,9,11 1400 s7.pt
    python3 export.py s7.pt words.bin blind    # assets/assistant/words.bin, and the check

`evalset.py` — questions worded differently from kb.py (used while teaching); `evalset2.py` — the blind
set, written before teaching and looked at once. Never copy their questions into kb.py.
The engine is `lib/services/helper_lm.dart`, plain Dart; `test/helper_test.dart` checks it against PyTorch.
