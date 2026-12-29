import 'package:flutter_test/flutter_test.dart';
import 'package:tvcleanzer/models/tv_device.dart';
import 'package:tvcleanzer/services/voice_commands.dart';

void main() {
  const apps = [
    TvApp(pkg: 'mobi.zona', label: 'Zona', user: true, launchable: true),
    TvApp(pkg: 'com.google.android.youtube.tv', label: 'YouTube', user: false, launchable: true),
  ];
  VoiceKind kind(String s) => VoiceCommands.parse(s, apps).kind;

  test('an order is not a film to look for (TUVIO, 14.12.2026)', () {
    expect(kind('нажми смотреть'), VoiceKind.ok);
    expect(kind('Нажми на кнопку смотреть'), VoiceKind.ok);
    expect(kind('смотреть'), VoiceKind.ok);
    expect(kind('ок'), VoiceKind.ok);
    expect(kind('Переключи на ТВ'), VoiceKind.tv);
    expect(kind('включи телевизор'), VoiceKind.tv);
    expect(kind('каналы'), VoiceKind.tv);
    expect(kind('переключи на первый канал'), VoiceKind.unknown);
    expect(kind('сделай что нибудь'), VoiceKind.unknown);
  });

  test('arrows, with a count', () {
    expect(kind('вниз'), VoiceKind.down);
    expect(kind('нажми вправо'), VoiceKind.right);
    final c = VoiceCommands.parse('влево три раза', apps);
    expect(c.kind, VoiceKind.left);
    expect(c.n, 3);
  });

  test('questions go to the assistant, films do not', () {
    expect(kind('какая завтра погода'), VoiceKind.ask);
    expect(kind('Который час'), VoiceKind.ask);
    expect(kind('курс доллара'), VoiceKind.ask);
    expect(kind('сколько будет 15 умножить на 4'), VoiceKind.ask);
    expect(kind('что такое квазар'), VoiceKind.ask);
    expect(kind('Как приручить дракона'), VoiceKind.search);
    expect(kind('Кто я'), VoiceKind.search);
    expect(kind('Когда Гарри встретил Салли'), VoiceKind.search);
  });

  test('what worked before still does', () {
    expect(kind('Открой зону'), VoiceKind.openApp);
    expect(kind('домой'), VoiceKind.home);
    expect(kind('нажми домой'), VoiceKind.home);
    expect(kind('нажми назад'), VoiceKind.back);
    expect(kind('нажми паузу'), VoiceKind.playPause);
    expect(kind('выключи телевизор'), VoiceKind.power);
    expect(kind('включи hdmi 2'), VoiceKind.hdmi);
    expect(kind('следующий канал'), VoiceKind.chUp);
    expect(kind('перемотай вперед'), VoiceKind.forward);
    expect(kind('Один дома 2'), VoiceKind.search);
    expect(kind('найди мультики про динозавров'), VoiceKind.search);
    expect(kind('посмотреть один дома'), VoiceKind.search);
    expect(kind('включи ютуб'), VoiceKind.openApp);
    // kein2007, TCL, 28.12.2026: searched for in YouTube
    expect(kind('открыть приложение зона'), VoiceKind.openApp);
    expect(kind('открыть приложение яндекс'), VoiceKind.unknown);
    expect(kind('открой приложение аврора'), VoiceKind.unknown);
    expect(kind('включить один дома'), VoiceKind.search);
  });
}
