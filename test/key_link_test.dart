import 'dart:async';
import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:tvcleanzer/services/key_link.dart';

void main() {
  late StreamController<List<int>> tv;
  late List<String> sent;
  late bool shut;
  KeyLink link() {
    tv = StreamController<List<int>>();
    sent = [];
    shut = false;
    return KeyLink(tv.stream, (b) async => sent.add(utf8.decode(b)), () => shut = true,
        wait: const Duration(milliseconds: 80));
  }

  test('a press is made when the TV answers', () async {
    final k = link();
    tv.add(utf8.encode('ok 2\n'));
    expect(await k.ready, isTrue);
    final a = k.tap(22), b = k.tap(22);
    tv.add(utf8.encode('p\np\n'));
    expect(await a, isTrue);
    expect(await b, isTrue);
    expect(sent, ['d 22 257\nu 22 257\np\n', 'd 22 257\nu 22 257\np\n']);
    expect(k.isOpen, isTrue);
  });

  test('no answer, a refusal or an old launcher: back to the ordinary way', () async {
    var k = link();
    final a = k.tap(22), b = k.tap(21);
    expect(await a, isFalse);
    expect(await b, isFalse);
    expect(k.isOpen, isFalse);
    expect(shut, isTrue);
    expect(await k.tap(20), isFalse);

    k = link();
    tv.add(utf8.encode('ok 1\n'));
    expect(await k.ready, isFalse);

    k = link();
    tv.add(utf8.encode('ok 2\n'));
    final c = k.tap(4);
    tv.add(utf8.encode('f 4 java.lang.SecurityException\np\n'));
    expect(await c, isFalse);
  });
}
