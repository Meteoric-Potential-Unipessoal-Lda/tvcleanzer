import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tvcleanzer/models/horoscope.dart';
import 'package:tvcleanzer/widgets/horoscope_settings.dart';

void main() {
  test('the phone and the launcher know the same signs, topics and drawings', () {
    final java = File('launcher/src/com/tvcleanzer/launcher/Horoscope.java').readAsStringSync();
    expect(HoroscopeSign.all.length, 12);
    expect(java, contains('SIGNS = {${HoroscopeSign.all.map((s) => '"${s.id}"').join(', ')}}'));
    expect(java, contains('SIGN_NAMES = {${HoroscopeSign.all.map((s) => '"${s.name}"').join(', ')}}'));
    expect(java, contains('TOPICS = {${horoscopeTopics.map((t) => '"${t.$1}"').join(', ')}}'));
    for (final s in HoroscopeSign.all) {
      expect(java, contains('"${s.path}"'));
    }
  });

  testWidgets('signs: four at most, one at least; a tap sends the list in the zodiac order', (t) async {
    t.view.physicalSize = const Size(400, 1600);
    t.view.devicePixelRatio = 1;
    addTearDown(t.view.reset);
    final sent = <String>[];
    var tv = {'horoOn': '1', 'horoSigns': 'leo'};
    late StateSetter set;
    await t.pumpWidget(MaterialApp(
      home: Scaffold(
        body: SingleChildScrollView(
          child: StatefulBuilder(builder: (_, s) {
            set = s;
            return HoroscopeSettings(tv: tv, send: (a, k, v) {
              sent.add('$a $k $v');
              set(() => tv = {...tv, k: '$v'});
            });
          }),
        ),
      ),
    ));
    await t.tap(find.text('Лев'));
    await t.pump();
    expect(sent, isEmpty, reason: 'the last sign stays');
    for (final n in ['Овен', 'Рыбы', 'Рак', 'Весы']) {
      await t.tap(find.text(n));
      await t.pump();
    }
    expect(sent, ['es horoSigns aries,leo', 'es horoSigns aries,leo,pisces', 'es horoSigns aries,cancer,leo,pisces']);
    expect(HoroscopeSettings.summary({'horoOn': '1', 'horoSigns': 'aries+leo'}), 'Овен, Лев');
    expect(HoroscopeSettings.summary({}), 'Выключен');
  });
}
