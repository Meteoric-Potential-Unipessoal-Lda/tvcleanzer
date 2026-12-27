import 'package:flutter/material.dart';
import 'package:gap/gap.dart';

import '../models/horoscope.dart';
import '../theme/app_theme.dart';

/// 1.3.355: «Гороскоп» in the phone: the same settings as in the TV's own section (rowsHoro).
/// The launcher offers it only to Russian TVs, so the words stay Russian.
class HoroscopeSettings extends StatelessWidget {
  const HoroscopeSettings({super.key, required this.tv, required this.send});

  /// The launcher's state, as read from the TV.
  final Map<String, String> tv;
  final void Function(String type, String key, Object value) send;

  static const maxSigns = 4;
  static const places = ['Слева вверху', 'По центру вверху', 'Справа вверху', 'Слева', 'По центру', 'Справа',
    'Слева внизу', 'По центру внизу', 'Справа внизу'];

  static List<String> list(Map<String, String> tv, String key, String first) {
    // the launcher answers «aries+leo», what was just sent from here is «aries,leo»
    final v = (tv[key] ?? '').split(RegExp('[+,]')).where((s) => s.isNotEmpty).toList();
    return v.isEmpty ? [first] : v;
  }

  static String summary(Map<String, String> tv) => tv['horoOn'] != '1'
      ? 'Выключен'
      : [for (final s in HoroscopeSign.all) if (list(tv, 'horoSigns', 'aries').contains(s.id)) s.name].join(', ');

  int _i(String k, int def) => int.tryParse(tv[k] ?? '') ?? def;

  void _flip(BuildContext context, String key, List<String> now, String id, int max, List<String> order) {
    final next = [...now];
    if (next.contains(id)) {
      if (next.length == 1) return _say(context, 'Хотя бы один вариант должен остаться');
      next.remove(id);
    } else {
      if (next.length >= max) return _say(context, 'Можно не больше $max. Снимите один из выбранных');
      next.add(id);
    }
    send('es', key, order.where(next.contains).join(','));
  }

  void _say(BuildContext context, String s) => ScaffoldMessenger.of(context)
    ..hideCurrentSnackBar()
    ..showSnackBar(SnackBar(content: Text(s)));

  Widget _title(String s, [String? sub]) => Padding(
        padding: const EdgeInsets.only(top: 14, bottom: 8),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(s, style: TextStyle(fontSize: 13, color: AppColors.fgMid)),
          if (sub != null) ...[
            const Gap(2),
            Text(sub, style: TextStyle(fontSize: 12, height: 1.4, color: AppColors.fgMuted)),
          ],
        ]),
      );

  /// The same look as the launcher tab's own choices (_Pill there).
  Widget _chip(String label, bool on, VoidCallback tap) => Semantics(
        button: true,
        selected: on,
        child: Material(
          color: on ? AppColors.accentDim : Colors.transparent,
          shape: StadiumBorder(side: BorderSide(color: on ? AppColors.accent : AppColors.cardBd)),
          clipBehavior: Clip.antiAlias,
          child: InkWell(
            onTap: tap,
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 9),
              child: Text(label,
                  style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600, color: on ? AppColors.accent : AppColors.fg)),
            ),
          ),
        ),
      );

  @override
  Widget build(BuildContext context) {
    final on = tv['horoOn'] == '1';
    final signs = list(tv, 'horoSigns', 'aries'), topics = list(tv, 'horoTopics', 'general');
    final place = _i('horoPlace', 2).clamp(0, 8), dx = _i('horoDx', 0), dy = _i('horoDy', 0);
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
      SwitchListTile(
        contentPadding: EdgeInsets.zero,
        dense: true,
        title: Text('Показывать на телевизоре', style: TextStyle(fontSize: 14, color: AppColors.fg)),
        subtitle: Text('Новый прогноз каждый день от «Астролегенды». ОК на виджете открывает его целиком.',
            style: TextStyle(fontSize: 12, color: AppColors.fgMuted)),
        value: on,
        onChanged: (v) => send('ez', 'horoOn', v),
      ),
      if (on) ...[
        _title('Знаки', 'До $maxSigns знаков для всей семьи. Виджет показывает их по очереди.'),
        LayoutBuilder(builder: (_, box) {
          final w = (box.maxWidth - 3 * 8) / 4;
          return Wrap(spacing: 8, runSpacing: 8, children: [
            for (final s in HoroscopeSign.all)
              _SignTile(s, signs.contains(s.id), w,
                  () => _flip(context, 'horoSigns', signs, s.id, maxSigns, [for (final x in HoroscopeSign.all) x.id])),
          ]);
        }),
        _title('Темы'),
        Wrap(spacing: 8, runSpacing: 8, children: [
          for (final (id, name) in horoscopeTopics)
            _chip(name, topics.contains(id),
                () => _flip(context, 'horoTopics', topics, id, horoscopeTopics.length, [for (final x in horoscopeTopics) x.$1])),
        ]),
        _title('Сколько текста'),
        Wrap(spacing: 8, runSpacing: 8, children: [
          for (final (i, name) in const ['Одна строка', 'Кратко', 'Полностью'].indexed)
            _chip(name, _i('horoSize', 1) == i, () => send('ei', 'horoSize', i)),
        ]),
        _title('Место на экране', 'Нажмите на экран, виджет встанет туда. Стрелками можно подвинуть точнее.'),
        _screen(place),
        const Gap(8),
        Row(children: [
          for (final (icon, name, key, v) in [
            (Icons.arrow_back_rounded, 'Левее', 'horoDx', dx - 1),
            (Icons.arrow_upward_rounded, 'Выше', 'horoDy', dy - 1),
            (Icons.arrow_downward_rounded, 'Ниже', 'horoDy', dy + 1),
            (Icons.arrow_forward_rounded, 'Правее', 'horoDx', dx + 1),
          ])
            Expanded(
              child: IconButton(
                  tooltip: name, icon: Icon(icon), onPressed: v.abs() > 12 ? null : () => send('ei', key, v)),
            ),
        ]),
        _title('Фон виджета', 'Если текст плохо видно на фото, сделайте фон темнее.'),
        Wrap(spacing: 8, runSpacing: 8, children: [
          for (final (i, name) in const ['Стекло', '20%', '40%', '60%', '80%', '95%'].indexed)
            _chip(name, _i('horoBg', 3) == i, () => send('ei', 'horoBg', i)),
        ]),
      ],
    ]);
  }

  /// The TV's screen in nine parts.
  Widget _screen(int place) => AspectRatio(
        aspectRatio: 16 / 9,
        child: Container(
          padding: const EdgeInsets.all(6),
          decoration: BoxDecoration(
            color: AppColors.bgCard,
            borderRadius: BorderRadius.circular(14),
            border: Border.all(color: AppColors.fgMuted, width: 2),
          ),
          child: Column(children: [
            for (var r = 0; r < 3; r++)
              Expanded(
                child: Row(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                  for (var c = 0; c < 3; c++)
                    Expanded(
                      child: Padding(
                        padding: const EdgeInsets.all(3),
                        child: Semantics(
                          button: true,
                          selected: place == r * 3 + c,
                          label: places[r * 3 + c],
                          child: InkWell(
                            borderRadius: BorderRadius.circular(8),
                            onTap: () => send('ei', 'horoPlace', r * 3 + c),
                            child: DecoratedBox(
                              decoration: BoxDecoration(
                                color: place == r * 3 + c ? AppColors.accent : null,
                                borderRadius: BorderRadius.circular(8),
                                border: Border.all(color: place == r * 3 + c ? AppColors.accent : AppColors.cardBd),
                              ),
                              child: const SizedBox.expand(),
                            ),
                          ),
                        ),
                      ),
                    ),
                ]),
              ),
          ]),
        ),
      );
}

class _SignTile extends StatelessWidget {
  const _SignTile(this.sign, this.on, this.width, this.tap);
  final HoroscopeSign sign;
  final bool on;
  final double width;
  final VoidCallback tap;

  @override
  Widget build(BuildContext context) {
    final ink = on ? AppColors.accent : AppColors.fg;
    return Semantics(
      button: true,
      selected: on,
      child: InkWell(
        borderRadius: BorderRadius.circular(14),
        onTap: tap,
        child: Container(
          width: width,
          padding: const EdgeInsets.symmetric(vertical: 10, horizontal: 2),
          decoration: BoxDecoration(
            color: on ? AppColors.accent.withValues(alpha: .14) : null,
            borderRadius: BorderRadius.circular(14),
            border: Border.all(color: on ? AppColors.accent : AppColors.cardBd),
          ),
          child: Column(children: [
            CustomPaint(size: const Size(28, 28), painter: _SignPainter(sign.path, ink)),
            const Gap(6),
            FittedBox(fit: BoxFit.scaleDown, child: Text(sign.name, style: TextStyle(fontSize: 12, color: ink))),
          ]),
        ),
      ),
    );
  }
}

class _SignPainter extends CustomPainter {
  _SignPainter(this.path, this.color);
  final String path;
  final Color color;

  @override
  void paint(Canvas canvas, Size size) {
    final p = Path();
    final t = path.split(' ');
    for (var k = 0; k < t.length;) {
      final op = t[k++];
      final n = op == 'C' ? 6 : 2;
      final v = [for (var j = 0; j < n; j++) double.parse(t[k++])];
      switch (op) {
        case 'M':
          p.moveTo(v[0], v[1]);
        case 'L':
          p.lineTo(v[0], v[1]);
        default:
          p.cubicTo(v[0], v[1], v[2], v[3], v[4], v[5]);
      }
    }
    canvas.scale(size.width / 24, size.height / 24);
    canvas.drawPath(
        p,
        Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = 1.7
          ..strokeCap = StrokeCap.round
          ..strokeJoin = StrokeJoin.round
          ..color = color);
  }

  @override
  bool shouldRepaint(_SignPainter old) => old.color != color || old.path != path;
}
