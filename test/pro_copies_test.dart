import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:tvcleanzer/state/pro_copies.dart';

void main() {
  const data = 'H4sIAAAAAAAA_-abcdefghijklmnop';
  test('copies are kept, renamed, removed, and survive a restart', () async {
    SharedPreferences.setMockInitialValues({});
    ProCopies.reset();
    await ProCopies.add('Вечер', 'Sony', 'a', data);
    await ProCopies.add('Дети', 'Sony', 'a', data);
    await ProCopies.rename(ProCopies.list.value.last, 'Ночь');
    ProCopies.reset();
    await ProCopies.load();
    expect([for (final c in ProCopies.list.value) c.name], ['Дети', 'Ночь']);
    await ProCopies.remove(ProCopies.list.value.first);
    expect(ProCopies.list.value.single.name, 'Ночь');
  });

  test('a code carries the name and the data; anything else is refused', () {
    final c = ProCopy(id: '1', name: 'Дача · 2', tv: '', tvId: '', data: data, at: DateTime(2027));
    expect(ProCopy.fromCode('вот: ${c.code}\n'), ('Дача · 2', data));
    expect(ProCopy.fromCode('TVCB1-.x'), isNull);
    expect(ProCopy.fromCode('привет'), isNull);
    expect(ProCopy.validData("$data'; reboot"), isFalse);
  });
}
