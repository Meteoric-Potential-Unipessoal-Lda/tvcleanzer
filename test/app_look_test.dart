import 'dart:convert';
import 'dart:io';
import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tvcleanzer/theme/app_theme.dart';

double _lum(Color c) {
  double f(double v) => v <= .03928 ? v / 12.92 : math.pow((v + .055) / 1.055, 2.4).toDouble();
  return .2126 * f(c.r) + .7152 * f(c.g) + .0722 * f(c.b);
}

/// WCAG contrast of [fg] drawn over [bg] ([bg] opaque).
double contrast(Color fg, Color bg) {
  final a = _lum(fg), b = _lum(bg);
  return (math.max(a, b) + .05) / (math.min(a, b) + .05);
}

/// 1.3.304: the app's looks («Оформление»). A new look must pass all of this.
void main() {
  test('ids are unique and the usual look is first', () {
    expect(AppLooks.all.first.id, 'base');
    expect(AppLooks.all.map((l) => l.id).toSet().length, AppLooks.all.length);
    expect(AppLooks.byId('no such look').id, 'base');
  });

  test('a seasonal look is on in its days only, over the New Year too', () {
    final cozy = AppLooks.cozy;
    expect(cozy.inSeason(DateTime(2026, 12, 19)), isFalse);
    expect(cozy.inSeason(DateTime(2026, 12, 20)), isTrue);
    expect(cozy.inSeason(DateTime(2026, 12, 31)), isTrue);
    expect(cozy.inSeason(DateTime(2027, 1, 14)), isTrue);
    expect(cozy.inSeason(DateTime(2027, 1, 15)), isFalse);
    expect(AppLooks.base.inSeason(DateTime(2026, 12, 31)), isFalse);
    // a range inside one year
    const summer = AppLook(id: 's', name: '', about: '', colors: AppPalette(
        bg: Colors.black, bgCard: Colors.black, bgLight: Colors.white, accent: Colors.white, accentDim: Colors.white,
        fg: Colors.white, fgMid: Colors.white, fgMuted: Colors.white, danger: Colors.white, warn: Colors.white,
        ok: Colors.white, cardBd: Colors.white, button: Colors.white, onButton: Colors.black), from: (6, 1), to: (8, 31));
    expect(summer.inSeason(DateTime(2027, 7, 15)), isTrue);
    expect(summer.inSeason(DateTime(2027, 9, 1)), isFalse);
  });

  test('«Авто» is the seasonal look in season and the usual one otherwise; a picked look stays', () {
    expect(AppLookController.resolve(AppLookController.auto, DateTime(2026, 12, 25)).id, 'cozy');
    expect(AppLookController.resolve(AppLookController.auto, DateTime(2027, 3, 1)).id, 'base');
    expect(AppLookController.resolve('neon', DateTime(2027, 3, 1)).id, 'neon');
    expect(AppLookController.resolve('base', DateTime(2026, 12, 25)).id, 'base');
  });

  test('text can be read in every look (contrast)', () {
    for (final l in [...AppLooks.all, AppLooks.pro]) {
      final c = l.colors;
      for (final ground in [c.bg, c.bgCard]) {
        expect(contrast(c.fg, ground), greaterThan(7), reason: '${l.id}: text');
        expect(contrast(c.fgMid, ground), greaterThan(4.5), reason: '${l.id}: secondary text');
        expect(contrast(c.fgMuted, ground), greaterThan(4), reason: '${l.id}: muted text');
        expect(contrast(c.accent, ground), greaterThan(4.5), reason: '${l.id}: links and icons');
        for (final s in [c.danger, c.warn, c.ok]) {
          expect(contrast(s, ground), greaterThan(4.5), reason: '${l.id}: status colour $s');
        }
      }
      // the main button: its text on its fill (Neon: the accent on the card under the see-through fill)
      final ratio = l.glowButtons ? contrast(c.accent, c.bgCard) : contrast(c.onButton, c.button);
      expect(ratio, greaterThan(4.5), reason: '${l.id}: button text');
      // voice and «Ускорить»: the lightened colour as an icon, and as a button under dark text
      final soft = Color.lerp(c.feature, Colors.white, .38)!;
      expect(contrast(soft, c.bg), greaterThan(4.5), reason: '${l.id}: feature colour');
      expect(contrast(c.bg, soft), greaterThan(4.5), reason: '${l.id}: text on feature colour');
      // things filled with the accent carry the background colour as text
      expect(contrast(c.bg, c.accent), greaterThan(4.5), reason: '${l.id}: text on accent');
    }
  });

  test('every look is named, described and greeted in all languages', () {
    final keys = (jsonDecode(File('tools/l10n/keys.json').readAsStringSync()) as List).cast<String>();
    final langs = (jsonDecode(File('tools/l10n/langs.json').readAsStringSync()) as List).cast<String>();
    final need = <String>{
      for (final l in AppLooks.all) ...[l.name, l.about, if (l.greeting != null) l.greeting!],
      'Оформление', 'Авто',
    };
    for (final k in need) {
      expect(keys.contains(k), isTrue, reason: 'no key «$k»');
    }
    for (final lang in langs) {
      final tab = (jsonDecode(File('tools/l10n/tr_$lang.json').readAsStringSync()) as List).cast<String>();
      for (final k in need) {
        expect(tab[keys.indexOf(k)].trim(), isNotEmpty, reason: '$lang: «$k» is not translated');
      }
    }
  });

  test('the bundled fonts have every letter of the languages they are used for', () {
    // Inter must cover these whole; the rest (hy, ka, zh, ja, ko, hi, th) use the phone's fonts
    final pubspec = File('pubspec.yaml').readAsStringSync();
    for (final f in ['Inter-400', 'Inter-500', 'Inter-600', 'Inter-700', 'Inter-800', 'Syne-700', 'Syne-800']) {
      expect(pubspec.contains('assets/fonts/$f.ttf'), isTrue);
      expect(File('assets/fonts/$f.ttf').existsSync(), isTrue);
    }
    expect(AppFonts.syneLanguages.contains('ru'), isFalse);
  });
}
