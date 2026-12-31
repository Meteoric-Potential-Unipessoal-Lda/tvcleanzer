import 'package:flutter/material.dart';
import 'package:shared_preferences/shared_preferences.dart';

/// 1.3.346: a blue dot on what is new — on the bottom tab, and on the group or button itself —
/// until the owner opens it once (the owner: «всё новое что добавляем, должно синей точкой на
/// разделах с новинками показывать, что там что-то новое»).
///
/// A new feature gets one line in [marks]: its id and the tab it lives in (0 «Очистка»,
/// 1 «Лаунчер», 2 «Приложения», 3 «История», 4 «Пульт»), then `mark: '<id>'` on its group or a
/// [NewDot] next to its button, and `NewMarks.instance.seen('<id>')` where it is opened.
class NewMarks extends ChangeNotifier {
  NewMarks._();
  static final instance = NewMarks._();

  static const marks = <String, int>{
    'hiddenapps': 1, // «Лаунчер» → «Настроить…» → «Избранное» → «Скрытые приложения», 1.3.352
    'ekadashi': 1, // «Лаунчер» → «Религии»: Ekadashi and Dagestan, 1.3.350 (was 'religion', 1.3.346)
    'bigfocus': 1, // «Лаунчер» → «Внешний вид» → «Увеличение при выборе», 1.3.364
    'topapp': 1, // «Лаунчер» → «Верхняя строка» → «Приложение вверху», 1.3.364
    'anyart': 1, // «Лаунчер» → «Настроить…» → «Избранное» → «Своя картинка», 1.3.354
    'manylive': 1, // «Лаунчер» → «Настроить…» → «Обои»: several videos at once, 1.3.354
    'horoscope': 1, // «Лаунчер» → «Гороскоп», 1.3.355; only where the TV offers it (see [offer])
    'watchskip': 1, // «Лаунчер» → «Плеер и история» → «Не показывать эти приложения», 1.3.357
    'clearplate': 1, // «Лаунчер» → «Главный экран» → «Прозрачность подложки» 100 %, «Что открывать по «ТВ»», 1.3.364
    'favinput': 1, // «Лаунчер» → «Настроить…» → «Избранное» → «Добавить»: ТВ и HDMI, 1.3.364
    'xiaomihard': 1, // «Лаунчер» → «Жёсткое закрепление (китайский Xiaomi)», 1.3.360; only where com.mitv.tvhome is present (see [offer])
    'homealways': 1, // «Лаунчер» → «Настроить…» → «При включении ТВ открывать» → «Всегда главный экран», 1.3.372
    'updtell': 1, // «Лаунчер» → «Система» → «Обновление лаунчера», 1.3.372
    'gamepad': 4, // «Пульт» → «Геймпад», 1.3.342
    'tvsystem': 2, // «Приложения» → «Язык и время телевизора», 1.3.346
  };

  static const _key = 'newMarksSeen';
  Set<String> _seen = {};
  bool _loaded = false;

  Future<void> load() async {
    if (_loaded) return;
    try {
      final p = await SharedPreferences.getInstance();
      _seen = (p.getStringList(_key) ?? const []).toSet();
    } catch (_) {}
    _loaded = true;
    notifyListeners();
  }

  /// Not on every TV: no dot (nor one on the tab, with nothing behind it) until it is on screen.
  static const _some = {'horoscope', 'xiaomihard'};
  final Set<String> _offered = {};

  void offer(String id) {
    if (_offered.add(id)) WidgetsBinding.instance.addPostFrameCallback((_) => notifyListeners());
  }

  bool isNew(String id) =>
      _loaded && marks.containsKey(id) && !_seen.contains(id) && (!_some.contains(id) || _offered.contains(id));

  bool tabHasNew(int tab) => marks.entries.any((e) => e.value == tab && isNew(e.key));

  Future<void> seen(String id) async {
    if (!isNew(id)) return;
    _seen.add(id);
    notifyListeners();
    try {
      final p = await SharedPreferences.getInstance();
      await p.setStringList(_key, _seen.toList());
    } catch (_) {}
  }
}

/// The blue dot itself; nothing once [mark] has been seen.
class NewDot extends StatelessWidget {
  const NewDot({super.key, required this.mark, this.or = const [], this.size = 8});
  final String mark;
  final List<String> or; // one dot for several new things behind the same button
  final double size;

  static const color = Color(0xFF3B82F6);

  @override
  Widget build(BuildContext context) => ListenableBuilder(
        listenable: NewMarks.instance,
        builder: (_, __) => NewMarks.instance.isNew(mark) || or.any(NewMarks.instance.isNew)
            ? Container(
                width: size,
                height: size,
                decoration: const BoxDecoration(color: color, shape: BoxShape.circle),
              )
            : const SizedBox.shrink(),
      );
}
