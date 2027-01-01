import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:url_launcher/url_launcher.dart';

import '../state/pro.dart';
import '../theme/app_theme.dart';
import '../l10n/l10n.dart';

const _price = '4,99 €';
const _botUrl = 'https://t.me/dayava_bot';

/// v0.1 of TVCleanzer Pro: unlock by a key from the Telegram bot (offline-verified),
/// or — once the paid listing is live — by a Google Play purchase.
class ProUnlockScreen extends StatefulWidget {
  const ProUnlockScreen({super.key});
  @override
  State<ProUnlockScreen> createState() => _ProUnlockScreenState();
}

class _ProUnlockScreenState extends State<ProUnlockScreen> {
  final _key = TextEditingController();
  int _method = 1; // 0 = Google Play, 1 = Telegram
  String? _error;
  bool _busy = false;

  @override
  void dispose() { _key.dispose(); super.dispose(); }

  Future<void> _activate() async {
    setState(() { _busy = true; _error = null; });
    final ok = await Pro.activate(_key.text);
    if (!mounted) return;
    setState(() => _busy = false);
    if (!ok) { setState(() => _error = tr('Ключ не подошёл. Проверьте, что скопировали его целиком.')); return; }
    HapticFeedback.mediumImpact();
  }

  Future<void> _openBot() async {
    try { await launchUrl(Uri.parse(_botUrl), mode: LaunchMode.externalApplication); } catch (_) {}
  }

  void _play() {
    showDialog(context: context, builder: (c) => AlertDialog(
      backgroundColor: AppColors.bgCard,
      title: Text(tr('Покупка в Google Play')),
      content: Text(tr('Появится после публикации платного листинга. Пока разблокируй через Telegram-бота.')),
      actions: [TextButton(onPressed: () => Navigator.pop(c), child: Text(tr('Понятно')))],
    ));
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: Text(tr('TVCleanzer Pro'))),
      body: ValueListenableBuilder<bool>(
        valueListenable: Pro.unlocked,
        builder: (c, pro, _) => ListView(
          padding: const EdgeInsets.fromLTRB(18, 8, 18, 32),
          children: [
            _crown(pro),
            const SizedBox(height: 18),
            if (pro) _active() else ..._buy(),
          ],
        ),
      ),
    );
  }

  Widget _crown(bool pro) => Column(children: [
    Container(width: 64, height: 64, decoration: BoxDecoration(
      borderRadius: BorderRadius.circular(18),
      gradient: LinearGradient(colors: pro ? [AppColors.ok, AppColors.ok] : [const Color(0xffffd479), const Color(0xffffb020)]),
    ), child: Icon(pro ? Icons.verified_rounded : Icons.workspace_premium_rounded, color: Colors.black87, size: 36)),
    const SizedBox(height: 14),
    Text('TVCleanzer Pro', style: TextStyle(color: AppColors.fg, fontSize: 26, fontWeight: FontWeight.w800)),
    const SizedBox(height: 4),
    Text(pro ? tr('Активировано') : tr('Разовая покупка · {0} · навсегда', [_price]),
        style: TextStyle(color: pro ? AppColors.ok : AppColors.fgMid, fontSize: 15)),
  ]);

  Widget _active() => Container(
    padding: const EdgeInsets.all(18),
    decoration: BoxDecoration(color: AppColors.bgCard, borderRadius: BorderRadius.circular(16), border: Border.all(color: AppColors.cardBd)),
    child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      Text(tr('Чистый лаунчер, премиум-оформление и все функции включены.'), style: TextStyle(color: AppColors.fgMid, fontSize: 14, height: 1.4)),
      const SizedBox(height: 14),
      Align(alignment: Alignment.centerRight, child: TextButton(
        onPressed: () => Pro.clear(),
        child: Text(tr('Сбросить (для теста)'), style: TextStyle(color: AppColors.fgMuted)),
      )),
    ]),
  );

  List<Widget> _buy() => [
    // method switch
    Container(
      padding: const EdgeInsets.all(5),
      decoration: BoxDecoration(color: AppColors.bgCard, borderRadius: BorderRadius.circular(14)),
      child: Row(children: [
        _seg(0, Icons.play_arrow_rounded, 'Google Play'),
        _seg(1, Icons.send_rounded, 'Telegram'),
      ]),
    ),
    const SizedBox(height: 18),
    if (_method == 0) ..._playBody() else ..._tgBody(),
  ];

  Widget _seg(int i, IconData ic, String label) => Expanded(child: InkWell(
    onTap: () => setState(() => _method = i),
    borderRadius: BorderRadius.circular(10),
    child: Container(
      padding: const EdgeInsets.symmetric(vertical: 11),
      decoration: BoxDecoration(
        color: _method == i ? AppColors.bgLight : Colors.transparent,
        borderRadius: BorderRadius.circular(10),
      ),
      child: Row(mainAxisAlignment: MainAxisAlignment.center, children: [
        Icon(ic, size: 18, color: _method == i ? AppColors.fg : AppColors.fgMuted),
        const SizedBox(width: 8),
        Text(label, style: TextStyle(color: _method == i ? AppColors.fg : AppColors.fgMuted, fontWeight: FontWeight.w700)),
      ]),
    ),
  ));

  List<Widget> _playBody() => [
    _step(1, tr('Оплата картой или балансом Google — в один тап.')),
    _step(2, tr('Покупка привязана к аккаунту и работает на всех твоих телевизорах.')),
    const SizedBox(height: 16),
    FilledButton(
      onPressed: _play,
      style: FilledButton.styleFrom(backgroundColor: AppColors.accent, minimumSize: const Size.fromHeight(52)),
      child: Text(tr('Купить — {0}', [_price]), style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 16)),
    ),
  ];

  List<Widget> _tgBody() => [
    _step(1, tr('Открой бота @dayava_bot в Telegram.')),
    _step(2, tr('Оплати через Lava.top — карта РФ и мир, крипта.')),
    _step(3, tr('Бот пришлёт ключ — вставь его сюда.')),
    const SizedBox(height: 12),
    OutlinedButton.icon(
      onPressed: _openBot,
      icon: const Icon(Icons.send_rounded, size: 18),
      label: Text(tr('Открыть @dayava_bot')),
      style: OutlinedButton.styleFrom(foregroundColor: AppColors.fg, minimumSize: const Size.fromHeight(48), side: BorderSide(color: AppColors.cardBd)),
    ),
    const SizedBox(height: 14),
    TextField(
      controller: _key,
      style: TextStyle(color: AppColors.fg, fontFamily: 'monospace'),
      decoration: InputDecoration(
        hintText: 'TVCLZ1.…',
        hintStyle: TextStyle(color: AppColors.fgMuted),
        filled: true, fillColor: AppColors.bgCard,
        errorText: _error,
        border: OutlineInputBorder(borderRadius: BorderRadius.circular(12), borderSide: BorderSide(color: AppColors.cardBd)),
        enabledBorder: OutlineInputBorder(borderRadius: BorderRadius.circular(12), borderSide: BorderSide(color: AppColors.cardBd)),
        suffixIcon: IconButton(
          icon: Icon(Icons.paste_rounded, color: AppColors.fgMuted),
          onPressed: () async { final d = await Clipboard.getData('text/plain'); if (d?.text != null) _key.text = d!.text!.trim(); },
        ),
      ),
    ),
    const SizedBox(height: 12),
    FilledButton(
      onPressed: _busy ? null : _activate,
      style: FilledButton.styleFrom(backgroundColor: AppColors.accent, minimumSize: const Size.fromHeight(52)),
      child: _busy
          ? const SizedBox(width: 22, height: 22, child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white))
          : Text(tr('Активировать'), style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 16)),
    ),
  ];

  Widget _step(int n, String text) => Padding(
    padding: const EdgeInsets.only(bottom: 12),
    child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
      Container(width: 26, height: 26, alignment: Alignment.center,
        decoration: BoxDecoration(color: AppColors.accentDim, shape: BoxShape.circle),
        child: Text('$n', style: TextStyle(color: AppColors.accent, fontWeight: FontWeight.w700, fontSize: 13))),
      const SizedBox(width: 12),
      Expanded(child: Padding(padding: const EdgeInsets.only(top: 3),
        child: Text(text, style: TextStyle(color: AppColors.fgMid, fontSize: 14.5, height: 1.35)))),
    ]),
  );
}
