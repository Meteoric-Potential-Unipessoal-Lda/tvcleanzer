import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:gap/gap.dart';

import '../l10n/l10n.dart';
import '../services/assistant.dart';
import '../services/support.dart';
import '../theme/app_theme.dart';
import '../widgets/launcher_update_banner.dart' show rootTabRequest;

/// 1.3.348 «Помощник»: a chat that answers from the app's own knowledge (see [Assistant]),
/// offline, in the language of the question.
class AssistantScreen extends StatefulWidget {
  const AssistantScreen({super.key});

  static Future<void> open(BuildContext context) {
    final look = AssistantLook.instance;
    if (look.state == 'hidden') look.setState('shown');
    return Navigator.of(context).push(MaterialPageRoute(fullscreenDialog: true, builder: (_) => const AssistantScreen()));
  }

  @override
  State<AssistantScreen> createState() => _AssistantScreenState();
}

class _Msg {
  final bool mine;
  final String text;
  final AssistantAnswer? answer;
  final List<AssistantAnswer> more;
  final bool support;
  _Msg(this.mine, this.text, {this.answer, this.more = const [], this.support = false});
}

class _AssistantScreenState extends State<AssistantScreen> {
  final _look = AssistantLook.instance;
  final _input = TextEditingController();
  final _scroll = ScrollController();
  final _msgs = <_Msg>[];
  bool _setup = false;

  @override
  void initState() {
    super.initState();
    _setup = !_look.chosen;
    if (!_setup) _greet();
  }

  @override
  void dispose() {
    _input.dispose();
    _scroll.dispose();
    super.dispose();
  }

  void _greet() {
    _msgs.add(_Msg(false, _look.isFemale
        ? tr('Привет! Я {0}, помощница TVCleanzer. Спроси, как что сделать, — например, «как поставить обои» или «как вернуть приложение». Можно на любом языке.', [_look.name])
        : tr('Привет! Я {0}, помощник TVCleanzer. Спроси, как что сделать, — например, «как поставить обои» или «как вернуть приложение». Можно на любом языке.', [_look.name])));
  }

  void _send([String? text]) {
    final q = (text ?? _input.text).trim();
    if (q.isEmpty) return;
    _input.clear();
    HapticFeedback.selectionClick();
    final found = Assistant.instance.ask(q);
    setState(() {
      _msgs.add(_Msg(true, q));
      if (found.isEmpty) {
        _msgs.add(_Msg(false, tr('Такого я пока не знаю. Напиши в чат TVCleanzer в Telegram — там помогут.'), support: true));
      } else if (found.first.score < 3 || (found.length > 1 && found[1].score > found.first.score * .85)) {
        // not sure: the closest ones to pick from
        _msgs.add(_Msg(false, tr('Точного ответа нет. Может, одно из этого?'), more: found));
      } else {
        _msgs.add(_Msg(false, found.first.a, answer: found.first, more: found.skip(1).where((a) => a.score > found.first.score * .5).toList()));
      }
    });
    _toEnd();
  }

  void _show(AssistantAnswer a) {
    setState(() {
      _msgs.add(_Msg(true, a.q));
      _msgs.add(_Msg(false, a.a, answer: a));
    });
    _toEnd();
  }

  void _toEnd() {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (_scroll.hasClients) {
        _scroll.animateTo(_scroll.position.maxScrollExtent + 200, duration: const Duration(milliseconds: 300), curve: Curves.easeOut);
      }
    });
  }

  Future<void> _menu(String v) async {
    switch (v) {
      case 'change':
        setState(() => _setup = true);
      case 'mini':
        _look.setState('mini');
        if (mounted) Navigator.pop(context);
      case 'hide':
        _look.setState('hidden');
        if (!mounted) return;
        final m = ScaffoldMessenger.of(context);
        Navigator.pop(context);
        m.showSnackBar(SnackBar(content: Text(tr('Помощник скрыт. Вернуть: «Помощь» → «Помощник».'))));
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: AppColors.bg,
      appBar: AppBar(
        titleSpacing: 0,
        title: _setup
            ? Text(tr('Выберите помощника'))
            : Row(children: [
                _Face(asset: _look.asset, size: 36),
                const Gap(10),
                Expanded(
                  child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                    Text(_look.name, maxLines: 1, overflow: TextOverflow.ellipsis,
                        style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w700)),
                    Text(tr('Ответы на вопросы о приложении, без интернета'), maxLines: 1, overflow: TextOverflow.ellipsis,
                        style: TextStyle(fontSize: 11.5, color: AppColors.fgMuted)),
                  ]),
                ),
              ]),
        actions: [
          if (!_setup)
            PopupMenuButton<String>(
              onSelected: _menu,
              itemBuilder: (_) => [
                PopupMenuItem(value: 'change', child: Text(tr('Сменить помощника'))),
                PopupMenuItem(value: 'mini', child: Text(tr('Свернуть'))),
                PopupMenuItem(value: 'hide', child: Text(tr('Скрыть помощника'))),
              ],
            ),
        ],
      ),
      body: _setup ? _Setup(onDone: () => setState(() { _setup = false; _msgs.clear(); _greet(); })) : _chat(),
    );
  }

  Widget _chat() => Column(children: [
        Expanded(
          child: ListView.builder(
            controller: _scroll,
            padding: const EdgeInsets.fromLTRB(12, 12, 12, 12),
            itemCount: _msgs.length,
            itemBuilder: (_, i) => _bubble(_msgs[i]),
          ),
        ),
        SafeArea(
          top: false,
          child: Padding(
            padding: const EdgeInsets.fromLTRB(12, 4, 12, 10),
            child: Row(children: [
              Expanded(
                child: TextField(
                  controller: _input,
                  textInputAction: TextInputAction.send,
                  minLines: 1,
                  maxLines: 4,
                  onSubmitted: (_) => _send(),
                  decoration: InputDecoration(
                    hintText: tr('Напишите вопрос'),
                    filled: true,
                    fillColor: AppColors.bgCard,
                    isDense: true,
                    contentPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
                    border: OutlineInputBorder(borderRadius: BorderRadius.circular(22), borderSide: BorderSide(color: AppColors.cardBd)),
                    enabledBorder: OutlineInputBorder(borderRadius: BorderRadius.circular(22), borderSide: BorderSide(color: AppColors.cardBd)),
                  ),
                ),
              ),
              const Gap(8),
              IconButton.filled(
                onPressed: _send,
                icon: const Icon(Icons.send_rounded),
                style: IconButton.styleFrom(backgroundColor: AppColors.accent, foregroundColor: AppColors.onButton),
              ),
            ]),
          ),
        ),
      ]);

  Widget _bubble(_Msg m) {
    final maxW = MediaQuery.sizeOf(context).width * .8;
    if (m.mine) {
      return Align(
        alignment: Alignment.centerRight,
        child: Container(
          constraints: BoxConstraints(maxWidth: maxW),
          margin: const EdgeInsets.only(bottom: 10, left: 40),
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
          decoration: BoxDecoration(
            color: AppColors.accent,
            borderRadius: const BorderRadius.only(
                topLeft: Radius.circular(18), topRight: Radius.circular(18), bottomLeft: Radius.circular(18), bottomRight: Radius.circular(4)),
          ),
          child: Text(m.text, style: TextStyle(color: AppColors.onButton, fontSize: 14.5, height: 1.35)),
        ),
      );
    }
    final a = m.answer;
    return Padding(
      padding: const EdgeInsets.only(bottom: 12, right: 24),
      child: Row(crossAxisAlignment: CrossAxisAlignment.end, children: [
        _Face(asset: _look.asset, size: 30),
        const Gap(8),
        Flexible(
          child: Container(
            constraints: BoxConstraints(maxWidth: maxW),
            padding: const EdgeInsets.fromLTRB(14, 10, 14, 10),
            decoration: BoxDecoration(
              color: AppColors.bgCard,
              border: Border.all(color: AppColors.cardBd),
              borderRadius: const BorderRadius.only(
                  topLeft: Radius.circular(18), topRight: Radius.circular(18), bottomRight: Radius.circular(18), bottomLeft: Radius.circular(4)),
            ),
            child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              if (a != null) ...[
                Text(a.q, style: TextStyle(color: AppColors.fg, fontWeight: FontWeight.w700, fontSize: 14.5, height: 1.3)),
                const Gap(6),
              ],
              SelectableText(m.text, style: TextStyle(color: a == null ? AppColors.fg : AppColors.fgMid, fontSize: 14, height: 1.45)),
              if (a?.item.tab != null) ...[
                const Gap(8),
                FilledButton.tonalIcon(
                  icon: const Icon(Icons.open_in_new_rounded, size: 18),
                  label: Text(tr('Открыть')),
                  onPressed: () {
                    rootTabRequest.value = a!.item.tab!;
                    Navigator.pop(context);
                  },
                ),
              ],
              if (m.support) ...[
                const Gap(8),
                FilledButton.tonalIcon(
                  icon: const Icon(Icons.telegram, size: 18),
                  label: Text(tr('Чат в Telegram')),
                  onPressed: () => Support.open(Support.telegram),
                ),
              ],
              if (m.more.isNotEmpty) ...[
                const Gap(10),
                if (a != null)
                  Text(tr('Ещё похожее:'), style: TextStyle(color: AppColors.fgMuted, fontSize: 12)),
                const Gap(4),
                Wrap(spacing: 6, runSpacing: 6, children: [
                  for (final o in m.more)
                    ActionChip(
                      label: Text(o.q, style: const TextStyle(fontSize: 12.5)),
                      onPressed: () => _show(o),
                    ),
                ]),
              ],
            ]),
          ),
        ),
      ]),
    );
  }
}

/// Picking the helper: a face and a name.
class _Setup extends StatefulWidget {
  final VoidCallback onDone;
  const _Setup({required this.onDone});
  @override
  State<_Setup> createState() => _SetupState();
}

class _SetupState extends State<_Setup> {
  final _look = AssistantLook.instance;
  late String _face = _look.chosen ? _look.face : 'f1';
  late final _name = TextEditingController(text: _look.chosen ? _look.name : AssistantLook.defaultName('f1'));
  bool _nameEdited = false;

  @override
  void dispose() {
    _name.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return ListView(padding: const EdgeInsets.fromLTRB(20, 16, 20, 24), children: [
      GridView.count(
        crossAxisCount: 2,
        shrinkWrap: true,
        physics: const NeverScrollableScrollPhysics(),
        mainAxisSpacing: 16,
        crossAxisSpacing: 16,
        children: [
          for (final f in AssistantLook.faces)
            GestureDetector(
              onTap: () => setState(() {
                _face = f;
                if (!_nameEdited) _name.text = AssistantLook.defaultName(f);
              }),
              child: AnimatedContainer(
                duration: const Duration(milliseconds: 200),
                padding: const EdgeInsets.all(5),
                decoration: BoxDecoration(
                  shape: BoxShape.circle,
                  border: Border.all(color: _face == f ? AppColors.accent : Colors.transparent, width: 4),
                  boxShadow: _face == f ? [BoxShadow(color: AppColors.accent.withValues(alpha: .35), blurRadius: 18)] : null,
                ),
                child: _Face(asset: 'assets/assistant/$f.jpg', size: double.infinity),
              ),
            ),
        ],
      ),
      const Gap(20),
      TextField(
        controller: _name,
        maxLength: 20,
        onChanged: (_) => _nameEdited = true,
        decoration: InputDecoration(labelText: tr('Имя'), border: OutlineInputBorder(borderRadius: BorderRadius.circular(14))),
      ),
      const Gap(8),
      FilledButton(
        onPressed: () {
          _look.choose(_face, _name.text);
          widget.onDone();
        },
        child: Text(tr('Готово')),
      ),
    ]);
  }
}

class _Face extends StatelessWidget {
  final String asset;
  final double size;
  const _Face({required this.asset, required this.size});
  @override
  Widget build(BuildContext context) => SizedBox(
        width: size == double.infinity ? null : size,
        height: size == double.infinity ? null : size,
        child: AspectRatio(
          aspectRatio: 1,
          child: ClipOval(child: Image.asset(asset, fit: BoxFit.cover, filterQuality: FilterQuality.medium)),
        ),
      );
}
