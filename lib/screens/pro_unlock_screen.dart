import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../services/pro_access.dart';
import '../services/pro_store.dart';
import '../services/support.dart';
import '../services/supporter.dart' show LoginStep;
import '../state/pro.dart';
import '../theme/app_theme.dart';
import '../l10n/l10n.dart';

const _price = '4,99 €';

/// What Pro is, buying it (the store's purchase in store builds, the bot elsewhere) and the sign-in
/// through Telegram for those who bought it in the bot.
class ProUnlockScreen extends StatefulWidget {
  const ProUnlockScreen({super.key});
  @override
  State<ProUnlockScreen> createState() => _ProUnlockScreenState();
}

class _ProUnlockScreenState extends State<ProUnlockScreen> {
  final _key = TextEditingController();
  String? _error;
  bool _busy = false;

  @override
  void dispose() { _poll?.cancel(); _key.dispose(); super.dispose(); }

  Future<void> _activate() async {
    setState(() { _busy = true; _error = null; });
    final ok = await Pro.activate(_key.text);
    if (!mounted) return;
    setState(() => _busy = false);
    if (!ok) { setState(() => _error = tr('Ключ не подошёл. Проверьте, что скопировали его целиком.')); return; }
    HapticFeedback.mediumImpact();
  }

  // ── the sign-in through Telegram ──
  Timer? _poll;
  bool _waiting = false, _polling = false;
  String? _loginMsg;

  Future<void> _open(String url) async {
    if (!await Support.open(url)) {
      await Clipboard.setData(ClipboardData(text: url));
      if (mounted) ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(tr('Ссылка скопирована: {0}', [url]))));
    }
  }

  Future<void> _login() async {
    if (_busy || _waiting) return;
    setState(() { _busy = true; _loginMsg = null; });
    final url = await ProAccess.instance.startLogin();
    if (!mounted) return;
    setState(() {
      _busy = false;
      _waiting = url != null;
      if (url == null) _loginMsg = tr('Не получилось начать вход. Проверьте интернет и попробуйте ещё раз.');
    });
    if (url == null) return;
    await _open(url);
    _poll?.cancel();
    _poll = Timer.periodic(const Duration(seconds: 2), (_) => _tick());
  }

  Future<void> _tick() async {
    if (_polling) return;
    _polling = true;
    final step = await ProAccess.instance.pollLogin();
    _polling = false;
    if (!mounted || step == LoginStep.pending) return;
    _poll?.cancel();
    setState(() {
      _waiting = false;
      _loginMsg = switch (step) {
        LoginStep.done => null,
        LoginStep.expired => tr('Время на вход вышло. Попробуйте ещё раз.'),
        LoginStep.denied => tr('Вход отменён.'),
        _ => tr('Не получилось войти. Попробуйте ещё раз.'),
      };
    });
  }

  Future<void> _delete() async {
    final yes = await showDialog<bool>(
      context: context,
      builder: (d) => AlertDialog(
        title: Text(tr('Удалить аккаунт и данные?')),
        content: Text(tr('Доступ, купленный через этот аккаунт, пропадёт без возможности вернуть.')),
        actions: [
          TextButton(onPressed: () => Navigator.pop(d, false), child: Text(tr('Отмена'))),
          TextButton(onPressed: () => Navigator.pop(d, true), child: Text(tr('Удалить'), style: TextStyle(color: AppColors.danger))),
        ],
      ),
    );
    if (yes != true) return;
    final ok = await ProAccess.instance.deleteAccount();
    if (mounted) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(
          content: Text(ok ? tr('Аккаунт и данные удалены.') : tr('Не получилось удалить. Попробуйте позже.'))));
    }
  }

  Widget _account() => ListenableBuilder(
    listenable: ProAccess.instance,
    builder: (_, __) {
      final a = ProAccess.instance;
      if (!a.signedIn) {
        return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          OutlinedButton.icon(
            onPressed: _busy || _waiting ? null : _login,
            icon: _waiting
                ? const SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2))
                : const Icon(Icons.login_rounded, size: 18),
            label: Text(tr('Войти через Telegram')),
            style: OutlinedButton.styleFrom(foregroundColor: AppColors.fg, minimumSize: const Size.fromHeight(50), side: BorderSide(color: AppColors.cardBd)),
          ),
          const SizedBox(height: 8),
          Text(_loginMsg ?? (_waiting ? tr('Подтвердите вход в Telegram и вернитесь в приложение.') : tr('Если доступ уже есть на вашем аккаунте.')),
              textAlign: TextAlign.center, style: TextStyle(color: _loginMsg != null ? AppColors.warn : AppColors.fgMuted, fontSize: 12.5)),
        ]);
      }
      return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(tr('Вы вошли: {0}', [a.name.isEmpty ? 'Telegram' : a.name]), style: TextStyle(color: AppColors.fgMid, fontSize: 14)),
        if (a.empty && !Pro.unlocked.value) ...[
          const SizedBox(height: 6),
          Text(tr('На этом аккаунте нет доступа к Pro.'), style: TextStyle(color: AppColors.warn, fontSize: 13)),
        ],
        Wrap(spacing: 4, children: [
          TextButton(onPressed: a.refresh, child: Text(tr('Проверить'))),
          TextButton(onPressed: a.signOut, child: Text(tr('Выйти'))),
          TextButton(onPressed: _delete, child: Text(tr('Удалить аккаунт'), style: TextStyle(color: AppColors.fgMuted))),
        ]),
      ]);
    },
  );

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
            if (pro) ...[_active(), if (ProAccess.instance.signedIn) ...[const SizedBox(height: 16), _account()]] else ..._buy(),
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
    Text(pro ? tr('Активировано') : Support.storeBuild ? tr('Разовая покупка, навсегда') : tr('Разовая покупка · {0} · навсегда', [_price]),
        style: TextStyle(color: pro ? AppColors.ok : AppColors.fgMid, fontSize: 15)),
  ]);

  Widget _active() => Container(
    padding: const EdgeInsets.all(18),
    decoration: BoxDecoration(color: AppColors.bgCard, borderRadius: BorderRadius.circular(16), border: Border.all(color: AppColors.cardBd)),
    child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      Text(tr('Pro включён. Премиум-вид для телевизора: вкладка «Лаунчер» → «Применить премиум-вид».'), style: TextStyle(color: AppColors.fgMid, fontSize: 14, height: 1.4)),
      const SizedBox(height: 14),
    ]),
  );

  /// What the money is for: only what the free TVCleanzer does not have.
  List<Widget> _what() => [
    _plus(Icons.layers_rounded, tr('Копии и сцены'), tr('Все настройки лаунчера под именем: вернуть в одно нажатие, перенести на другой ТВ.')),
    _plus(Icons.auto_awesome_rounded, tr('Премиум-вид телевизора'), tr('Большая картинка приложения, плитки с наклоном, тёмное стекло.')),
    _plus(Icons.cleaning_services_rounded, tr('Ничего лишнего'), tr('Без праздничных картинок, гороскопа, религий и живых обоев.')),
    _plus(Icons.palette_rounded, tr('Все темы открыты'), tr('Весь набор тем лаунчера, без ограничений.')),
    const SizedBox(height: 10),
  ];

  Widget _plus(IconData ic, String t, String d) => Padding(
    padding: const EdgeInsets.only(bottom: 14),
    child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
      Icon(ic, color: AppColors.accent, size: 22),
      const SizedBox(width: 14),
      Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(t, style: TextStyle(color: AppColors.fg, fontWeight: FontWeight.w700, fontSize: 15)),
        const SizedBox(height: 2),
        Text(d, style: TextStyle(color: AppColors.fgMid, fontSize: 13.5, height: 1.35)),
      ])),
    ]),
  );

  /// Store builds sell through the store only and say nothing of the bot; every other build through the bot.
  List<Widget> _buy() => [
    ..._what(),
    ...(Support.storeBuild ? _playBody() : _tgBody()),
    const SizedBox(height: 14),
    _account(),
    if (kProTestKey) ..._testKey(),
  ];

  List<Widget> _playBody() => [
    ListenableBuilder(listenable: ProStore.instance, builder: (_, __) {
      final st = ProStore.instance;
      return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        FilledButton(
          onPressed: st.product == null || st.busy ? null : st.buy,
          style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(52)),
          child: Text(st.product == null ? tr('Магазин не ответил') : tr('Купить: {0}', [st.product!.price])),
        ),
        if (st.pending) Padding(padding: const EdgeInsets.only(top: 10),
            child: Text(tr('Платёж обрабатывается. Pro включится сам.'), style: TextStyle(color: AppColors.warn))),
        if (st.error != null) Padding(padding: const EdgeInsets.only(top: 10),
            child: Text(tr('Покупка не прошла. Попробуйте ещё раз.'), style: TextStyle(color: AppColors.danger))),
        TextButton(onPressed: st.restore, child: Text(tr('Восстановить покупку'))),
      ]);
    }),
  ];

  List<Widget> _tgBody() => [
    FilledButton.icon(
      onPressed: () => _open(ProAccess.buyUrl),
      icon: const Icon(Icons.send_rounded, size: 18),
      label: Text(tr('Купить в Telegram — {0}', [_price])),
      style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(52)),
    ),
  ];

  /// Testers' builds only, never translated.
  List<Widget> _testKey() => [
    const SizedBox(height: 24),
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
      style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(52)),
      child: _busy
          ? const SizedBox(width: 22, height: 22, child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white))
          : Text(tr('Активировать'), style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 16)),
    ),
  ];

}
