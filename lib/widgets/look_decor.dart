import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter/scheduler.dart';

import '../l10n/l10n.dart';
import '../theme/app_theme.dart';

/// What a look draws over the screens: a garland along the top, snow, hanging baubles.
/// It never takes a touch, and with «уменьшить движение» on in the phone's settings it
/// stands still. A new [LookDecor] gets its case in [_OverlayPainter.paint].
class LookDecorLayer extends StatefulWidget {
  const LookDecorLayer({super.key, required this.child});
  final Widget child;

  @override
  State<LookDecorLayer> createState() => _LookDecorLayerState();
}

class _LookDecorLayerState extends State<LookDecorLayer> with SingleTickerProviderStateMixin {
  final _time = ValueNotifier<double>(0);
  Ticker? _ticker;

  void _sync(bool animate) {
    if (animate && _ticker == null) {
      _ticker = createTicker((d) => _time.value = d.inMicroseconds / 1e6)..start();
    } else if (!animate && _ticker != null) {
      _ticker!.dispose();
      _ticker = null;
      _time.value = 0;
    }
  }

  @override
  void dispose() {
    _ticker?.dispose();
    _time.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final decor = AppLookController.instance.current.decor;
    final mq = MediaQuery.of(context);
    // Minimal is drawn once; the others move unless the owner asked the phone not to
    _sync(decor != LookDecor.none && decor != LookDecor.minimal && !mq.disableAnimations);
    if (decor == LookDecor.none) return widget.child;
    return Stack(fit: StackFit.expand, children: [
      widget.child,
      IgnorePointer(
        child: RepaintBoundary(
          child: CustomPaint(painter: _OverlayPainter(decor, _time, mq.padding.top)),
        ),
      ),
    ]);
  }
}

class _OverlayPainter extends CustomPainter {
  _OverlayPainter(this.decor, this.time, this.topInset) : super(repaint: time);
  final LookDecor decor;
  final ValueNotifier<double> time;
  final double topInset;

  static const _warm = [Color(0xFFFBBF24), Color(0xFFF87171), Color(0xFFFCD34D), Color(0xFF6EE7B7)];
  static const _neon = [Color(0xFF22D3EE), Color(0xFFF472B6), Color(0xFFA78BFA), Color(0xFF5EEAD4)];

  @override
  void paint(Canvas canvas, Size size) {
    final t = time.value;
    switch (decor) {
      case LookDecor.cozy:
        _snow(canvas, size, t, const Color(0xFFFFFFFF), 16, glow: false);
        _garland(canvas, size, t, _warm, const Color(0xFF3E5A55), glow: false);
      case LookDecor.neon:
        _snow(canvas, size, t, const Color(0xFF67E8F9), 12, glow: true);
        _garland(canvas, size, t, _neon, const Color(0xFF1E3A5F), glow: true);
      case LookDecor.minimal:
        _baubles(canvas, size);
      case LookDecor.none:
        break;
    }
  }

  /// A wire in two sags across the top with a bulb every ~36 px; the bulbs blink in turn.
  /// It lives in the status-bar strip and hangs a few pixels below it, clear of the titles.
  void _garland(Canvas canvas, Size size, double t, List<Color> colors, Color wire, {required bool glow}) {
    final w = size.width;
    final y0 = math.max(6.0, topInset - 20);
    const sag = 11.0;
    final mid = Offset(w / 2, y0 + 3);
    final path = Path()
      ..moveTo(-6, y0)
      ..quadraticBezierTo(w / 4, y0 + sag * 2, mid.dx, mid.dy)
      ..quadraticBezierTo(w * 3 / 4, y0 + sag * 2, w + 6, y0);
    canvas.drawPath(path, Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = 1.3
      ..color = wire);
    final n = math.max(7, (w / 36).round());
    for (var i = 0; i < n; i++) {
      final s = (i + .5) / n * 2;
      final u = s < 1 ? s : s - 1;
      final p0 = s < 1 ? Offset(-6, y0) : mid;
      final c1 = Offset(s < 1 ? w / 4 : w * 3 / 4, y0 + sag * 2);
      final p1 = s < 1 ? mid : Offset(w + 6, y0);
      final x = (1 - u) * (1 - u) * p0.dx + 2 * u * (1 - u) * c1.dx + u * u * p1.dx;
      final y = (1 - u) * (1 - u) * p0.dy + 2 * u * (1 - u) * c1.dy + u * u * p1.dy;
      final c = colors[i % colors.length];
      // each third of the bulbs dims in its own moment
      final a = .55 + .45 * (.5 + .5 * math.cos(t * 2.6 + (i % 3) * 2.1));
      final bulb = Rect.fromCenter(center: Offset(x, y + 8), width: 7.5, height: 10.5);
      canvas.drawOval(
          bulb.inflate(glow ? 4 : 2.5),
          Paint()
            ..color = c.withValues(alpha: (glow ? .55 : .3) * a)
            ..maskFilter = MaskFilter.blur(BlurStyle.normal, glow ? 6 : 4));
      canvas.drawRRect(RRect.fromRectAndRadius(Rect.fromLTWH(x - 1.8, y, 3.6, 3.4), const Radius.circular(1)),
          Paint()..color = const Color(0xFF55617A));
      canvas.drawOval(bulb, Paint()..color = c.withValues(alpha: a));
    }
  }

  /// Small flakes drifting down, each with its own speed and sway (placed by its index, so
  /// the picture is the same on every run).
  void _snow(Canvas canvas, Size size, double t, Color color, int count, {required bool glow}) {
    for (var i = 0; i < count; i++) {
      final r1 = _rand(i * 3 + 1), r2 = _rand(i * 3 + 2), r3 = _rand(i * 3 + 3);
      final speed = 9 + r1 * 14; // px a second
      final x = r2 * size.width + math.sin(t * (.25 + r3 * .3) + i) * 9;
      final y = (r3 * size.height + t * speed) % (size.height + 12) - 6;
      final radius = 1.1 + r1 * 1.4;
      final paint = Paint()..color = color.withValues(alpha: .22 + r2 * .4);
      if (glow) paint.maskFilter = const MaskFilter.blur(BlurStyle.normal, 1.6);
      canvas.drawCircle(Offset(x, y), radius, paint);
    }
  }

  /// Four thin threads with a bauble each, hanging from the very top into the status bar.
  void _baubles(Canvas canvas, Size size) {
    const gold = Color(0xFFD9B36C), white = Color(0xFFE2E8F0);
    final room = math.max(18.0, topInset - 4);
    final spots = <(double, double, double, Color)>[
      (.16, .62, 4.2, gold),
      (.29, .36, 3.4, white),
      (.71, .44, 3.8, white),
      (.84, .74, 4.6, gold),
    ];
    for (final (fx, fy, r, c) in spots) {
      final x = size.width * fx, y = room * fy;
      canvas.drawLine(Offset(x, 0), Offset(x, y), Paint()
        ..color = white.withValues(alpha: .4)
        ..strokeWidth = 1);
      canvas.drawCircle(Offset(x, y + r), r, Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.3
        ..color = c);
    }
  }

  static double _rand(int i) {
    final x = math.sin(i * 12.9898) * 43758.5453;
    return x - x.floorToDouble();
  }

  @override
  bool shouldRepaint(_OverlayPainter old) => old.decor != decor || old.topInset != topInset;
}

/// The small mark beside the «TVCleanzer» logo: holly (Уютный), a neon tree (Неон), a
/// snowflake (Минимализм). Nothing in the usual look.
class LookLogoMark extends StatelessWidget {
  const LookLogoMark({super.key, this.size = 22});
  final double size;

  @override
  Widget build(BuildContext context) {
    final decor = AppLookController.instance.current.decor;
    if (decor == LookDecor.none) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsetsDirectional.only(start: 8),
      child: SizedBox(width: size, height: size, child: CustomPaint(painter: _MarkPainter(decor))),
    );
  }
}

class _MarkPainter extends CustomPainter {
  _MarkPainter(this.decor);
  final LookDecor decor;

  @override
  void paint(Canvas canvas, Size size) {
    final s = size.width / 24;
    canvas.scale(s);
    switch (decor) {
      case LookDecor.cozy:
        final leaf = Paint()..color = const Color(0xFF22A355);
        canvas.drawPath(
            Path()
              ..moveTo(1, 14)
              ..quadraticBezierTo(6, 3, 12, 11)
              ..quadraticBezierTo(6, 18, 1, 14),
            leaf);
        canvas.drawPath(
            Path()
              ..moveTo(23, 14)
              ..quadraticBezierTo(18, 3, 12, 11)
              ..quadraticBezierTo(18, 18, 23, 14),
            Paint()..color = const Color(0xFF15803D));
        for (final (dx, dy, c) in const [(10.2, 13.0, 0xFFDC2626), (13.8, 13.0, 0xFFEF4444), (12.0, 9.8, 0xFFB91C1C)]) {
          canvas.drawCircle(Offset(dx, dy), 2.5, Paint()..color = Color(c));
        }
      case LookDecor.neon:
        const c = Color(0xFF5EEAD4);
        final tree = Path()
          ..moveTo(12, 3)
          ..lineTo(7, 10)
          ..lineTo(9.6, 10)
          ..lineTo(5, 16)
          ..lineTo(8.4, 16)
          ..lineTo(4, 21)
          ..lineTo(20, 21)
          ..lineTo(15.6, 16)
          ..lineTo(19, 16)
          ..lineTo(14.4, 10)
          ..lineTo(17, 10)
          ..close();
        canvas.drawPath(tree, Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = 2.4
          ..color = c.withValues(alpha: .5)
          ..maskFilter = const MaskFilter.blur(BlurStyle.normal, 2.5));
        canvas.drawPath(tree, Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = 1.3
          ..strokeJoin = StrokeJoin.round
          ..color = c);
        canvas.drawCircle(const Offset(12, 2.4), 1.6, Paint()..color = const Color(0xFFFBBF24));
      case LookDecor.minimal:
        _flake(canvas, const Offset(12, 12), 9, Paint()
          ..color = const Color(0xFFD9B36C)
          ..strokeWidth = 1.3
          ..strokeCap = StrokeCap.round);
      case LookDecor.none:
        break;
    }
  }

  static void _flake(Canvas canvas, Offset c, double r, Paint p) {
    for (var k = 0; k < 3; k++) {
      final a = k * math.pi / 3;
      final d = Offset(math.cos(a), math.sin(a)) * r;
      canvas.drawLine(c - d, c + d, p);
    }
  }

  @override
  bool shouldRepaint(_MarkPainter old) => old.decor != decor;
}

/// «С Новым годом!» — the look's greeting as a small plate; nothing where the look has none.
class LookGreeting extends StatelessWidget {
  const LookGreeting({super.key});

  @override
  Widget build(BuildContext context) {
    final greeting = AppLookController.instance.current.greeting;
    if (greeting == null) return const SizedBox.shrink();
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
      decoration: BoxDecoration(color: AppColors.accentDim, borderRadius: BorderRadius.circular(14)),
      child: Row(mainAxisSize: MainAxisSize.min, children: [
        Icon(Icons.auto_awesome_rounded, size: 15, color: AppColors.accent),
        const SizedBox(width: 8),
        Flexible(
          child: Text(tr(greeting),
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600, color: AppColors.accent)),
        ),
      ]),
    );
  }
}

/// The festive frame of the big round mark on the result screen: a wreath with a bow
/// (Уютный), a glass bauble (Неон), a small bow under it (Минимализм). [child] is the mark
/// itself, [size] its diameter.
class LookBadgeFrame extends StatelessWidget {
  const LookBadgeFrame({super.key, required this.child, required this.size});
  final Widget child;
  final double size;

  @override
  Widget build(BuildContext context) {
    final decor = AppLookController.instance.current.decor;
    if (decor == LookDecor.none) return child;
    final pad = decor == LookDecor.minimal ? 0.0 : size * .2;
    return CustomPaint(
      foregroundPainter: _BadgePainter(decor, size),
      child: Padding(
        padding: EdgeInsets.fromLTRB(pad, pad, pad, decor == LookDecor.minimal ? size * .22 : pad),
        child: child,
      ),
    );
  }
}

class _BadgePainter extends CustomPainter {
  _BadgePainter(this.decor, this.d);
  final LookDecor decor;
  final double d;

  @override
  void paint(Canvas canvas, Size size) {
    final c = Offset(size.width / 2, decor == LookDecor.minimal ? d / 2 : size.height / 2);
    switch (decor) {
      case LookDecor.cozy:
        final r = d / 2 + d * .1;
        for (var i = 0; i < 18; i++) {
          final a = i * math.pi / 9;
          final p = c + Offset(math.cos(a), math.sin(a)) * r;
          canvas.save();
          canvas.translate(p.dx, p.dy);
          canvas.rotate(a + 1.2);
          canvas.drawOval(Rect.fromCenter(center: Offset.zero, width: d * .24, height: d * .12),
              Paint()..color = i.isOdd ? const Color(0xFF15803D) : const Color(0xFF22A355));
          canvas.restore();
        }
        for (final deg in const [40, 160, 250, 320]) {
          final a = deg * math.pi / 180;
          canvas.drawCircle(c + Offset(math.cos(a), math.sin(a)) * r, d * .04, Paint()..color = const Color(0xFFEF4444));
        }
        final top = c + Offset(0, -r);
        final bow = Paint()..color = const Color(0xFFDC2626);
        final k = d * .2;
        canvas.drawPath(
            Path()
              ..moveTo(top.dx, top.dy)
              ..lineTo(top.dx - k, top.dy - k * .55)
              ..lineTo(top.dx - k * .9, top.dy + k * .55)
              ..close()
              ..moveTo(top.dx, top.dy)
              ..lineTo(top.dx + k, top.dy - k * .55)
              ..lineTo(top.dx + k * .9, top.dy + k * .55)
              ..close(),
            bow);
        canvas.drawCircle(top, d * .055, Paint()..color = const Color(0xFFB91C1C));
      case LookDecor.neon:
        const cy = Color(0xFF67E8F9);
        final r = d / 2 + d * .12;
        final ring = Path()..addOval(Rect.fromCircle(center: c, radius: r));
        canvas.drawPath(ring, Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = 5
          ..color = const Color(0xFF22D3EE).withValues(alpha: .45)
          ..maskFilter = const MaskFilter.blur(BlurStyle.normal, 7));
        canvas.drawPath(ring, Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = 1.8
          ..color = cy);
        final cap = Rect.fromCenter(center: c + Offset(0, -r - d * .04), width: d * .16, height: d * .08);
        canvas.drawRRect(RRect.fromRectAndRadius(cap, const Radius.circular(2)), Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = 1.6
          ..color = cy);
        for (final (dy, col) in const [(-.34, Color(0xFFF472B6)), (.34, Color(0xFFA78BFA))]) {
          final y = c.dy + r * dy;
          final half = math.sqrt(r * r - (r * dy) * (r * dy)) - 3;
          canvas.drawPath(
              Path()
                ..moveTo(c.dx - half, y)
                ..quadraticBezierTo(c.dx, y + d * .13, c.dx + half, y),
              Paint()
                ..style = PaintingStyle.stroke
                ..strokeWidth = 1.2
                ..color = col.withValues(alpha: .8));
        }
      case LookDecor.minimal:
        const gold = Color(0xFFD9B36C);
        final o = Offset(c.dx, d + d * .06);
        final k = d * .2;
        final p = Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = 1.5
          ..strokeJoin = StrokeJoin.round
          ..color = gold;
        canvas.drawPath(
            Path()
              ..moveTo(o.dx, o.dy)
              ..lineTo(o.dx - k, o.dy - k * .55)
              ..lineTo(o.dx - k * .9, o.dy + k * .6)
              ..close()
              ..moveTo(o.dx, o.dy)
              ..lineTo(o.dx + k, o.dy - k * .55)
              ..lineTo(o.dx + k * .9, o.dy + k * .6)
              ..close(),
            p);
        canvas.drawCircle(o, 2.6, Paint()..color = gold);
      case LookDecor.none:
        break;
    }
  }

  @override
  bool shouldRepaint(_BadgePainter old) => old.decor != decor || old.d != d;
}

/// Snow lying on the top edge of a card (Уютный). Put it in a `Stack(clipBehavior: Clip.none)`
/// over the card; nothing in the other looks.
class LookSnowCap extends StatelessWidget {
  const LookSnowCap({super.key});

  @override
  Widget build(BuildContext context) {
    if (AppLookController.instance.current.decor != LookDecor.cozy) return const SizedBox.shrink();
    return Positioned(
      left: 10,
      right: 10,
      top: -7,
      height: 18,
      child: IgnorePointer(child: CustomPaint(painter: _CapPainter())),
    );
  }
}

class _CapPainter extends CustomPainter {
  @override
  void paint(Canvas canvas, Size size) {
    final paint = Paint()..color = const Color(0xFFF8FAFC);
    void cap(double from, double to) {
      final path = Path()..moveTo(from, 7);
      path.quadraticBezierTo((from + to) / 2, -3, to, 7);
      var x = to, i = 0;
      while (x > from + 1) {
        final step = math.min(18.0 + (i * 7) % 13, x - from);
        final drop = 6.0 + (i * 5) % 7;
        path.quadraticBezierTo(x - step / 2, 7 + drop, x - step, 7);
        x -= step;
        i++;
      }
      path.close();
      canvas.drawPath(path, paint);
    }

    cap(0, size.width * .42);
    cap(size.width * .7, size.width * .97);
  }

  @override
  bool shouldRepaint(_CapPainter old) => false;
}
