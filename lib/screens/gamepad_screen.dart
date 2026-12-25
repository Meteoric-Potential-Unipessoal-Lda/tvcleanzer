import 'dart:math';

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../l10n/l10n.dart';
import '../models/tv_device.dart';
import '../services/gamepad_link.dart';
import '../theme/app_theme.dart';

/// 1.3.342: «Геймпад» — the phone held sideways as a game controller for the TV (emulators of
/// old consoles). Buttons are held while the finger is on them, several at once.
///
/// Two ways to talk to the game:
///  - «RetroArch»: the keys RetroArch takes from a keyboard by default (arrows, X = A, Z = B,
///    S = X, A = Y, Q / W = L / R, Enter = Start, right Shift = Select, F1 = its menu) — works
///    there without setting anything up;
///  - «Геймпад»: gamepad buttons (BUTTON_A…), for games and emulators that want a controller.
class GamepadScreen extends StatefulWidget {
  const GamepadScreen({super.key, required this.tv});
  final TvDevice tv;

  /// On while the gamepad is open: the app's phone-wide frame (main.dart, 520 wide on screens
  /// wider than that) lets it have the whole screen — on a phone held sideways it squeezed the
  /// gamepad into the middle third.
  static final open = ValueNotifier<bool>(false);

  @override
  State<GamepadScreen> createState() => _GamepadScreenState();
}

class _Btn {
  const _Btn(this.kb, this.pad);
  final int kb; // keycode in the RetroArch (keyboard) way
  final int pad; // keycode in the gamepad way
}

// Android keycodes
const _up = _Btn(19, 19), _down = _Btn(20, 20), _left = _Btn(21, 21), _right = _Btn(22, 22);
const _a = _Btn(52, 96), _b = _Btn(54, 97), _x = _Btn(47, 99), _y = _Btn(29, 100);
const _l = _Btn(45, 102), _r = _Btn(51, 103);
const _start = _Btn(66, 108), _select = _Btn(60, 109), _menu = _Btn(131, 110), _back = _Btn(4, 4);

const _srcKeyboard = 0x101, _srcGamepad = 0x401, _srcDpad = 0x201;

class _GamepadScreenState extends State<GamepadScreen> {
  final _link = GamepadLink();
  bool _opening = true;
  String? _err;
  bool _pad = false; // false: RetroArch keys, true: gamepad buttons

  @override
  void initState() {
    super.initState();
    // after the frame: changing it now would rebuild the frame above while this is being built
    WidgetsBinding.instance.addPostFrameCallback((_) => GamepadScreen.open.value = true);
    SystemChrome.setPreferredOrientations([DeviceOrientation.landscapeLeft, DeviceOrientation.landscapeRight]);
    SystemChrome.setEnabledSystemUIMode(SystemUiMode.immersiveSticky);
    _link.onLost = () {
      if (mounted) setState(() => _err = tr('Связь с телевизором пропала.'));
    };
    SharedPreferences.getInstance().then((p) {
      if (mounted) setState(() => _pad = p.getBool('gamepadButtons') ?? false);
    });
    _open();
  }

  Future<void> _open() async {
    setState(() {
      _opening = true;
      _err = null;
    });
    final err = await _link.open(widget.tv);
    if (!mounted) {
      _link.close();
      return;
    }
    setState(() {
      _opening = false;
      _err = err;
    });
  }

  @override
  void dispose() {
    WidgetsBinding.instance.addPostFrameCallback((_) => GamepadScreen.open.value = false);
    _link.close();
    SystemChrome.setPreferredOrientations([DeviceOrientation.portraitUp, DeviceOrientation.portraitDown]);
    SystemChrome.setEnabledSystemUIMode(SystemUiMode.edgeToEdge);
    super.dispose();
  }

  int _code(_Btn b) => _pad ? b.pad : b.kb;
  int _src(_Btn b, {bool dpad = false}) => !_pad ? _srcKeyboard : (dpad ? _srcGamepad | _srcDpad : _srcGamepad);

  void _press(_Btn b, {bool dpad = false}) {
    HapticFeedback.selectionClick();
    _link.down(_code(b), _src(b, dpad: dpad));
  }

  void _release(_Btn b, {bool dpad = false}) => _link.up(_code(b), _src(b, dpad: dpad));

  Future<void> _setMode(bool pad) async {
    if (pad == _pad) return;
    // keys held in the old way are let go first: they would stay pressed
    for (final b in [_up, _down, _left, _right, _a, _b, _x, _y, _l, _r, _start, _select, _menu, _back]) {
      _release(b, dpad: true);
      _release(b);
    }
    setState(() => _pad = pad);
    (await SharedPreferences.getInstance()).setBool('gamepadButtons', pad);
  }

  @override
  Widget build(BuildContext context) {
    final ready = !_opening && _err == null;
    return Scaffold(
      backgroundColor: const Color(0xFF101014),
      body: SafeArea(
        child: Stack(children: [
          // 1.3.342: sizes follow the screen (a phone on its side left the cross without its left
          // and right arms and put Y over A; L / R lay under the switch)
          Positioned.fill(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(12, 6, 12, 10),
              child: Column(children: [
                Row(children: [
                  _Pill(label: 'L', wide: true, onDown: () => _press(_l), onUp: () => _release(_l)),
                  const Spacer(),
                  SegmentedButton<bool>(
                    showSelectedIcon: false,
                    style: const ButtonStyle(visualDensity: VisualDensity.compact),
                    segments: [
                      const ButtonSegment(value: false, label: Text('RetroArch')),
                      ButtonSegment(value: true, label: Text(tr('Геймпад'))),
                    ],
                    selected: {_pad},
                    onSelectionChanged: (v) => _setMode(v.first),
                  ),
                  IconButton(
                    tooltip: tr('Закрыть'),
                    icon: const Icon(Icons.close_rounded, color: Colors.white70),
                    onPressed: () => Navigator.of(context).pop(),
                  ),
                  const Spacer(),
                  _Pill(label: 'R', wide: true, onDown: () => _press(_r), onUp: () => _release(_r)),
                ]),
                const SizedBox(height: 8),
                Expanded(
                  child: Row(children: [
                    Expanded(
                      child: FittedBox(
                        fit: BoxFit.scaleDown,
                        child: _DPad(onDown: (b) => _press(b, dpad: true), onUp: (b) => _release(b, dpad: true)),
                      ),
                    ),
                    SizedBox(
                      width: 160,
                      child: Column(mainAxisAlignment: MainAxisAlignment.end, children: [
                        Row(mainAxisAlignment: MainAxisAlignment.spaceEvenly, children: [
                          _Pill(label: 'SELECT', onDown: () => _press(_select), onUp: () => _release(_select)),
                          _Pill(label: 'START', onDown: () => _press(_start), onUp: () => _release(_start)),
                        ]),
                        const SizedBox(height: 12),
                        Row(mainAxisAlignment: MainAxisAlignment.spaceEvenly, children: [
                          _Pill(label: tr('Меню'), small: true, onDown: () => _press(_menu), onUp: () => _release(_menu)),
                          _Pill(label: tr('Назад'), small: true, onDown: () => _press(_back), onUp: () => _release(_back)),
                        ]),
                        const SizedBox(height: 8),
                      ]),
                    ),
                    Expanded(
                      child: FittedBox(
                        fit: BoxFit.scaleDown,
                        child: _FaceButtons(onDown: _press, onUp: _release),
                      ),
                    ),
                  ]),
                ),
              ]),
            ),
          ),
          if (!ready)
            Positioned.fill(
              child: Container(
                color: Colors.black.withValues(alpha: .72),
                alignment: Alignment.center,
                child: _opening
                    ? Column(mainAxisSize: MainAxisSize.min, children: [
                        const CircularProgressIndicator(),
                        const SizedBox(height: 14),
                        Text(tr('Подключаю геймпад…'), style: const TextStyle(color: Colors.white70)),
                      ])
                    : Column(mainAxisSize: MainAxisSize.min, children: [
                        Padding(
                          padding: const EdgeInsets.symmetric(horizontal: 40),
                          child: Text(_err!, textAlign: TextAlign.center, style: const TextStyle(color: Colors.white, fontSize: 15)),
                        ),
                        const SizedBox(height: 16),
                        Row(mainAxisSize: MainAxisSize.min, children: [
                          FilledButton(onPressed: _open, child: Text(tr('Повторить'))),
                          const SizedBox(width: 12),
                          TextButton(onPressed: () => Navigator.of(context).pop(), child: Text(tr('Закрыть'))),
                        ]),
                      ]),
              ),
            ),
        ]),
      ),
    );
  }
}

/// A button held while a finger is on it.
class _Hold extends StatefulWidget {
  const _Hold({required this.onDown, required this.onUp, required this.builder});
  final VoidCallback onDown, onUp;
  final Widget Function(bool pressed) builder;

  @override
  State<_Hold> createState() => _HoldState();
}

class _HoldState extends State<_Hold> {
  final _pointers = <int>{};

  void _down(PointerDownEvent e) {
    if (_pointers.isEmpty) widget.onDown();
    _pointers.add(e.pointer);
    setState(() {});
  }

  void _up(PointerEvent e) {
    if (!_pointers.remove(e.pointer)) return;
    if (_pointers.isEmpty) widget.onUp();
    setState(() {});
  }

  @override
  void dispose() {
    if (_pointers.isNotEmpty) widget.onUp();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Listener(
        behavior: HitTestBehavior.opaque,
        onPointerDown: _down,
        onPointerUp: _up,
        onPointerCancel: _up,
        child: widget.builder(_pointers.isNotEmpty),
      );
}

class _Pill extends StatelessWidget {
  const _Pill({required this.label, required this.onDown, required this.onUp, this.small = false, this.wide = false});
  final String label;
  final VoidCallback onDown, onUp;
  final bool small, wide;

  @override
  Widget build(BuildContext context) => _Hold(
        onDown: onDown,
        onUp: onUp,
        builder: (p) => AnimatedContainer(
          duration: const Duration(milliseconds: 60),
          width: wide ? 96 : (small ? 66 : 72),
          height: wide ? 40 : 34,
          alignment: Alignment.center,
          decoration: BoxDecoration(
            color: p ? AppColors.accent : const Color(0xFF2A2A33),
            borderRadius: BorderRadius.circular(20),
          ),
          child: Text(label,
              style: TextStyle(
                  color: p ? Colors.black : Colors.white70, fontWeight: FontWeight.w700, fontSize: small ? 11 : 13)),
        ),
      );
}

/// A, B, X, Y in the Nintendo places: X top, A right, B bottom, Y left.
class _FaceButtons extends StatelessWidget {
  const _FaceButtons({required this.onDown, required this.onUp});
  final void Function(_Btn) onDown, onUp;

  @override
  Widget build(BuildContext context) {
    Widget b(String t, _Btn k, Color c) => _Hold(
          onDown: () => onDown(k),
          onUp: () => onUp(k),
          builder: (p) => AnimatedContainer(
            duration: const Duration(milliseconds: 60),
            width: 70,
            height: 70,
            alignment: Alignment.center,
            decoration: BoxDecoration(
              shape: BoxShape.circle,
              color: p ? c : c.withValues(alpha: .28),
              border: Border.all(color: c, width: 2),
            ),
            child: Text(t, style: TextStyle(color: p ? Colors.black : c, fontSize: 24, fontWeight: FontWeight.w800)),
          ),
        );
    return SizedBox(
      width: 220,
      height: 220,
      child: Stack(children: [
        Align(alignment: Alignment.topCenter, child: b('X', _x, const Color(0xFF5AA9FF))),
        Align(alignment: Alignment.centerRight, child: b('A', _a, const Color(0xFFFF5A5A))),
        Align(alignment: Alignment.bottomCenter, child: b('B', _b, const Color(0xFFFFC94A))),
        Align(alignment: Alignment.centerLeft, child: b('Y', _y, const Color(0xFF4ADE80))),
      ]),
    );
  }
}

/// The cross: one finger, eight directions; sliding the finger changes direction without lifting
/// it, the way a real cross is played.
class _DPad extends StatefulWidget {
  const _DPad({required this.onDown, required this.onUp});
  final void Function(_Btn) onDown, onUp;

  @override
  State<_DPad> createState() => _DPadState();
}

class _DPadState extends State<_DPad> {
  static const _size = 210.0;
  int? _pointer;
  Set<_Btn> _held = {};

  void _set(Set<_Btn> next) {
    for (final b in _held.difference(next)) {
      widget.onUp(b);
    }
    for (final b in next.difference(_held)) {
      widget.onDown(b);
    }
    if (!setEquals(next, _held)) setState(() => _held = next);
  }

  Set<_Btn> _dirs(Offset p) {
    final d = p - const Offset(_size / 2, _size / 2);
    if (d.distance < _size * .12) return {};
    // eight sectors of 45°, a diagonal holds two directions
    final a = (atan2(d.dy, d.dx) * 180 / pi + 360) % 360; // 0 = right, 90 = down
    final s = ((a + 22.5) ~/ 45) % 8;
    return switch (s) {
      0 => {_right},
      1 => {_right, _down},
      2 => {_down},
      3 => {_down, _left},
      4 => {_left},
      5 => {_left, _up},
      6 => {_up},
      _ => {_up, _right},
    };
  }

  @override
  void dispose() {
    for (final b in _held) {
      widget.onUp(b);
    }
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    Widget arm(Alignment al, IconData icon, _Btn b) => Align(
          alignment: al,
          child: Container(
            width: 70,
            height: 70,
            decoration: BoxDecoration(
              color: _held.contains(b) ? AppColors.accent : const Color(0xFF2A2A33),
              borderRadius: BorderRadius.circular(14),
            ),
            child: Icon(icon, size: 38, color: _held.contains(b) ? Colors.black : Colors.white70),
          ),
        );
    return Listener(
      behavior: HitTestBehavior.opaque,
      onPointerDown: (e) {
        if (_pointer != null) return;
        _pointer = e.pointer;
        HapticFeedback.selectionClick();
        _set(_dirs(e.localPosition));
      },
      onPointerMove: (e) {
        if (e.pointer == _pointer) _set(_dirs(e.localPosition));
      },
      onPointerUp: (e) {
        if (e.pointer != _pointer) return;
        _pointer = null;
        _set({});
      },
      onPointerCancel: (e) {
        if (e.pointer != _pointer) return;
        _pointer = null;
        _set({});
      },
      child: SizedBox(
        width: _size,
        height: _size,
        child: Stack(children: [
          arm(Alignment.topCenter, Icons.keyboard_arrow_up_rounded, _up),
          arm(Alignment.bottomCenter, Icons.keyboard_arrow_down_rounded, _down),
          arm(Alignment.centerLeft, Icons.keyboard_arrow_left_rounded, _left),
          arm(Alignment.centerRight, Icons.keyboard_arrow_right_rounded, _right),
          Center(
            child: Container(
              width: 70,
              height: 70,
              color: const Color(0xFF2A2A33),
            ),
          ),
        ]),
      ),
    );
  }
}
