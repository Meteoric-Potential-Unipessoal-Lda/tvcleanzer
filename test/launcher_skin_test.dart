import 'package:flutter_test/flutter_test.dart';
import 'package:tvcleanzer/models/launcher_skin.dart';

void main() {
  test('all cinematic themes are available and resolve by stable id', () {
    const added = ['lagoon', 'sapphire', 'sakura', 'amber', 'jade', 'moon'];
    final ids = LauncherSkin.all.map((skin) => skin.id).toList();

    expect(ids, hasLength(16));
    expect(ids.toSet(), hasLength(ids.length));
    expect(ids, containsAll(added));
    for (final id in added) {
      expect(LauncherSkin.byId(id).id, id);
    }
  });
}
