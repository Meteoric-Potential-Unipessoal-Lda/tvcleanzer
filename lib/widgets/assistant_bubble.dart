import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../l10n/l10n.dart';
import '../screens/assistant_screen.dart';
import '../services/assistant.dart';
import '../theme/app_theme.dart';

/// 1.3.348: the helper's round face over the app. Tap: the chat. Drag: anywhere, it rests at the
/// nearer side. Long press: fold it to a small tab at the edge or hide it (back from «Помощь» →
/// «Помощник»).
class AssistantBubble extends StatefulWidget {
  final bool visible;
  const AssistantBubble({super.key, required this.visible});
  @override
  State<AssistantBubble> createState() => _AssistantBubbleState();
}

class _AssistantBubbleState extends State<AssistantBubble> {
  final _look = AssistantLook.instance;
  Offset? _drag; // while it is being moved

  static const _size = 58.0, _tab = 26.0;

  @override
  void initState() {
    super.initState();
    if (!_look.loaded) _look.load();
  }

  void _options() {
    HapticFeedback.mediumImpact();
    showModalBottomSheet(
      context: context,
      backgroundColor: AppColors.bgCard,
      shape: const RoundedRectangleBorder(borderRadius: BorderRadius.vertical(top: Radius.circular(24))),
      builder: (ctx) => SafeArea(
        child: Column(mainAxisSize: MainAxisSize.min, children: [
          ListTile(
            leading: const Icon(Icons.chat_bubble_outline_rounded),
            title: Text(tr('Помощник')),
            onTap: () { Navigator.pop(ctx); AssistantScreen.open(context); },
          ),
          if (_look.state != 'mini')
            ListTile(
              leading: const Icon(Icons.unfold_less_rounded),
              title: Text(tr('Свернуть')),
              onTap: () { Navigator.pop(ctx); _look.setState('mini'); },
            )
          else
            ListTile(
              leading: const Icon(Icons.unfold_more_rounded),
              title: Text(tr('Развернуть')),
              onTap: () { Navigator.pop(ctx); _look.setState('shown'); },
            ),
          ListTile(
            leading: const Icon(Icons.visibility_off_outlined),
            title: Text(tr('Скрыть помощника')),
            onTap: () {
              Navigator.pop(ctx);
              _look.setState('hidden');
              ScaffoldMessenger.of(context)
                  .showSnackBar(SnackBar(content: Text(tr('Помощник скрыт. Вернуть: «Помощь» → «Помощник».'))));
            },
          ),
        ]),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: _look,
      builder: (context, _) {
        if (!_look.loaded || _look.state == 'hidden' || !widget.visible) return const SizedBox.shrink();
        return LayoutBuilder(builder: (context, c) {
          final mini = _look.state == 'mini';
          final w = mini ? _tab : _size;
          final right = _look.x >= .5;
          double left = right ? c.maxWidth - w - (mini ? 0 : 10) : (mini ? 0 : 10);
          double top = _look.y * c.maxHeight;
          if (_drag != null) {
            left = _drag!.dx.clamp(0, c.maxWidth - w);
            top = _drag!.dy.clamp(0, c.maxHeight - _size);
          }
          final face = ClipOval(child: Image.asset(_look.asset, fit: BoxFit.cover, width: _size, height: _size));
          return Stack(children: [
            AnimatedPositioned(
              duration: Duration(milliseconds: _drag != null ? 0 : 260),
              curve: Curves.easeOutCubic,
              left: left,
              top: top,
              child: GestureDetector(
                onTap: () {
                  if (mini) _look.setState('shown');
                  AssistantScreen.open(context);
                },
                onLongPress: _options,
                onPanStart: (d) => setState(() => _drag = Offset(left, top)),
                onPanUpdate: (d) => setState(() => _drag = _drag! + d.delta),
                onPanEnd: (_) {
                  final d = _drag!;
                  setState(() => _drag = null);
                  _look.place(d.dx + w / 2 > c.maxWidth / 2 ? 1 : 0, d.dy / c.maxHeight);
                },
                child: mini
                    ? Container(
                        width: _tab,
                        height: _size,
                        decoration: BoxDecoration(
                          color: AppColors.bgCard,
                          border: Border.all(color: AppColors.accent.withValues(alpha: .6)),
                          borderRadius: BorderRadius.horizontal(
                            left: Radius.circular(right ? 14 : 0),
                            right: Radius.circular(right ? 0 : 14),
                          ),
                          boxShadow: const [BoxShadow(color: Color(0x55000000), blurRadius: 10)],
                        ),
                        clipBehavior: Clip.antiAlias,
                        child: OverflowBox(
                          maxWidth: _size,
                          alignment: right ? Alignment.centerLeft : Alignment.centerRight,
                          child: Opacity(opacity: .9, child: face),
                        ),
                      )
                    : Container(
                        width: _size,
                        height: _size,
                        decoration: BoxDecoration(
                          shape: BoxShape.circle,
                          border: Border.all(color: Colors.white.withValues(alpha: .85), width: 2.5),
                          boxShadow: [
                            BoxShadow(color: AppColors.accent.withValues(alpha: .45), blurRadius: 16),
                            const BoxShadow(color: Color(0x66000000), blurRadius: 10, offset: Offset(0, 4)),
                          ],
                        ),
                        child: face,
                      ),
              ),
            ),
          ]);
        });
      },
    );
  }
}
