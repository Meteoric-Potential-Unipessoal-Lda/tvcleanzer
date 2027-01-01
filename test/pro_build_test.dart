import 'package:flutter_test/flutter_test.dart';
import 'package:tvcleanzer/screens/faq_screen.dart';
import 'package:tvcleanzer/services/app_update.dart';
import 'package:tvcleanzer/state/pro.dart';
import 'package:tvcleanzer/theme/app_theme.dart';
import 'package:tvcleanzer/widgets/whats_new_card.dart';

/// TVCleanzer Pro: flutter test --dart-define=PRO=true test/pro_build_test.dart
void main() {
  test('Pro: no festive looks, religions, or the free app offered as an update', () {
    final now = DateTime(2027, 1, 1);
    for (final c in ['auto', 'cozy', 'neon']) {
      expect(AppLookController.resolve(c, now).id, 'pro');
    }
    expect(AppLooks.pro.decor, LookDecor.none);
    expect(AppLooks.pro.greeting, isNull);
    expect(AppUpdate.supported, isFalse);
    expect(whatsNewLog, isEmpty);
    final q = [for (final s in faqSections()) for (final i in s.items) i.ruQ].join(' ');
    for (final w in ['намаз', 'Экадаши', 'живые обои']) {
      expect(q.contains(w), isFalse, reason: w);
    }
  }, skip: !kIsProBuild);
}
