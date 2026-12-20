import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tvcleanzer/widgets/whats_new_card.dart';

void main() {
  const a = WhatsNewEntry(10, '1.0.10', 'd', [WhatsNewItem(Icons.add, 'a1'), WhatsNewItem(Icons.add, 'a2')]);
  const b = WhatsNewEntry(12, '1.0.12', 'd', [WhatsNewItem(Icons.add, 'b1'), WhatsNewItem(Icons.add, 'b2')], launcher: '2.0');
  const log = [b, a];

  test('nothing newer: no card', () => expect(WhatsNew.pending(12, log), isNull));
  test('one newer entry is shown as it is', () => expect(WhatsNew.pending(10, log), same(b)));
  test('skipped versions make one card of three lines', () {
    final e = WhatsNew.pending(0, log)!;
    expect(e.version, '1.0.12');
    expect(e.items.map((i) => i.text), ['b1', 'b2', 'a1']);
    expect(e.launcher, '2.0');
  });
  test('the log is newest first, three lines an entry at most', () {
    for (var i = 0; i < whatsNewLog.length; i++) {
      expect(whatsNewLog[i].items.length, inInclusiveRange(1, 3));
      if (i > 0) expect(whatsNewLog[i].build, lessThan(whatsNewLog[i - 1].build));
    }
  });
}
