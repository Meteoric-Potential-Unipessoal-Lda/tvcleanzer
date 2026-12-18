import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:gap/gap.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../l10n/l10n.dart';
import '../services/support.dart';
import '../services/supporter.dart';
import '../services/tip_jar.dart';
import '../theme/app_theme.dart';
import 'sheet_scroll.dart';

/// Is there a way to support the author in this build? Store builds: only once the
/// store's products are there — the Telegram sign-in is shown only next to them (the same
/// levels must be sold in the app, App Store 3.1.3(b)).
bool get canSupport => Support.storeBuild ? TipJar.instance.products.isNotEmpty : true;

/// The supporter's level as a small pill: «♥ Друг проекта». Nothing at level 0.
class SupporterBadge extends StatelessWidget {
  const SupporterBadge({super.key});

  static const colors = [Color(0xFF00CFA8), Color(0xFF60A5FA), Color(0xFFFBBF24)];

  @override
  Widget build(BuildContext context) => ListenableBuilder(
        listenable: Supporter.instance,
        builder: (context, _) {
          final s = Supporter.instance;
          if (s.level <= 0) return const SizedBox.shrink();
          final c = colors[(s.level - 1).clamp(0, 2)];
          return Container(
            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
            decoration: BoxDecoration(
              color: c.withValues(alpha: .12),
              borderRadius: BorderRadius.circular(20),
              border: Border.all(color: c.withValues(alpha: .4)),
            ),
            child: Row(mainAxisSize: MainAxisSize.min, children: [
              Icon(Icons.favorite_rounded, size: 13, color: c),
              const Gap(6),
              Flexible(
                child: Text(s.title,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(fontSize: 12, fontWeight: FontWeight.w600, color: c)),
              ),
            ]),
          );
        },
      );
}

/// «Помогло?» / «Нравится оформление?»: a card that asks for a thank-you after something
/// went well — at most once in 30 days over the whole app, and never for a supporter.
class ThanksCard extends StatefulWidget {
  final String title;
  const ThanksCard({super.key, required this.title});

  static const _key = 'thanksCardAt';
  static const _period = Duration(days: 30);

  @override
  State<ThanksCard> createState() => _ThanksCardState();
}

class _ThanksCardState extends State<ThanksCard> {
  bool _show = false;

  @override
  void initState() {
    super.initState();
    _check();
  }

  Future<void> _check() async {
    if (!canSupport || Supporter.instance.level > 0) return;
    final sp = await SharedPreferences.getInstance();
    final at = sp.getInt(ThanksCard._key) ?? 0;
    final now = DateTime.now().millisecondsSinceEpoch;
    if (now - at < ThanksCard._period.inMilliseconds) return;
    await sp.setInt(ThanksCard._key, now);
    if (mounted) setState(() => _show = true);
  }

  @override
  Widget build(BuildContext context) {
    if (!_show) return const SizedBox.shrink();
    return Container(
      margin: const EdgeInsets.only(bottom: 12),
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: AppColors.accentDim,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: AppColors.accent.withValues(alpha: .3)),
      ),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(widget.title,
            style: const TextStyle(fontSize: 15, fontWeight: FontWeight.w700, color: AppColors.fg)),
        const Gap(6),
        Text(tr('TVCleanzer бесплатный, без рекламы и подписок. Его делает один человек. Поддержка идёт на тестовые телевизоры и новые функции.'),
            style: const TextStyle(fontSize: 13, color: AppColors.fgMid, height: 1.4)),
        const Gap(10),
        Row(children: [
          Expanded(
            child: FilledButton.icon(
              icon: const Icon(Icons.favorite_border_rounded, size: 16),
              label: Text(tr('Сказать спасибо')),
              onPressed: () {
                setState(() => _show = false);
                showSupportSheet(context);
              },
            ),
          ),
          TextButton(
            onPressed: () => setState(() => _show = false),
            child: Text(tr('Не сейчас'), style: const TextStyle(color: AppColors.fgMid)),
          ),
        ]),
      ]),
    );
  }
}

/// «Поддержать автора»: the levels, the optional Telegram sign-in, the account.
Future<void> showSupportSheet(BuildContext context) {
  HapticFeedback.selectionClick();
  return showModalBottomSheet<void>(
    isScrollControlled: true,
    context: context,
    backgroundColor: AppColors.bgCard,
    shape: const RoundedRectangleBorder(borderRadius: BorderRadius.vertical(top: Radius.circular(24))),
    builder: (c) => const SheetScroll(child: SafeArea(child: _SupportBody())),
  );
}

class _SupportBody extends StatefulWidget {
  const _SupportBody();
  @override
  State<_SupportBody> createState() => _SupportBodyState();
}

class _SupportBodyState extends State<_SupportBody> {
  final _s = Supporter.instance;
  final _jar = TipJar.instance;
  late final int _thanksSeen = _jar.thanks;
  Timer? _poll;
  bool _starting = false, _waiting = false, _polling = false, _deleting = false;
  String? _loginMsg;

  @override
  void initState() {
    super.initState();
    if (_s.signedIn) unawaited(_s.refresh()); // a donation made a minute ago shows at once
  }

  @override
  void dispose() {
    _poll?.cancel();
    super.dispose();
  }

  Future<void> _open(String url) async {
    if (!await Support.open(url)) {
      await Clipboard.setData(ClipboardData(text: url));
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(tr('Ссылка скопирована: {0}', [url]))));
      }
    }
  }

  Future<void> _login() async {
    if (_starting || _waiting) return;
    setState(() {
      _starting = true;
      _loginMsg = null;
    });
    final url = await _s.startLogin();
    if (!mounted) return;
    if (url == null) {
      setState(() {
        _starting = false;
        _loginMsg = tr('Не получилось начать вход. Проверьте интернет и попробуйте ещё раз.');
      });
      return;
    }
    setState(() {
      _starting = false;
      _waiting = true;
    });
    await _open(url);
    _poll?.cancel();
    _poll = Timer.periodic(const Duration(seconds: 2), (_) => _tick());
  }

  Future<void> _tick() async {
    if (_polling) return;
    _polling = true;
    final step = await _s.pollLogin();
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

  void _cancelLogin() {
    _poll?.cancel();
    setState(() => _waiting = false);
  }

  Future<void> _delete() async {
    final yes = await showDialog<bool>(
      context: context,
      builder: (d) => AlertDialog(
        backgroundColor: AppColors.bgCard,
        title: Text(tr('Удалить аккаунт и данные?'), style: const TextStyle(color: AppColors.fg, fontSize: 17)),
        content: Text(tr('Аккаунт и всё, что с ним связано, будет удалено без возможности вернуть. Знак благодарности, полученный через вход, пропадёт.'),
            style: const TextStyle(color: AppColors.fgMid, fontSize: 13, height: 1.4)),
        actions: [
          TextButton(onPressed: () => Navigator.pop(d, false), child: Text(tr('Отмена'))),
          TextButton(
            onPressed: () => Navigator.pop(d, true),
            child: Text(tr('Удалить'), style: const TextStyle(color: AppColors.danger)),
          ),
        ],
      ),
    );
    if (yes != true || !mounted) return;
    setState(() => _deleting = true);
    final ok = await _s.deleteAccount();
    if (!mounted) return;
    setState(() => _deleting = false);
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(
        content: Text(ok ? tr('Аккаунт и данные удалены.') : tr('Не получилось удалить. Попробуйте позже.'))));
  }

  static const _muted = TextStyle(fontSize: 12, color: AppColors.fgMuted, height: 1.4);
  static const _body = TextStyle(fontSize: 13, color: AppColors.fgMid, height: 1.4);

  @override
  Widget build(BuildContext context) => ListenableBuilder(
        listenable: Listenable.merge([_s, _jar]),
        builder: (context, _) => Padding(
          padding: const EdgeInsets.fromLTRB(16, 12, 16, 12),
          child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
            Center(
              child: Container(width: 40, height: 4, decoration: BoxDecoration(
                  color: AppColors.cardBd, borderRadius: BorderRadius.circular(2))),
            ),
            const Gap(14),
            Text(tr('Поддержать автора'),
                style: const TextStyle(fontSize: 17, fontWeight: FontWeight.w700, color: AppColors.fg)),
            if (_s.level > 0) ...[
              const Gap(8),
              const SupporterBadge(),
            ],
            const Gap(8),
            if (_s.level > 0 || _jar.thanks > _thanksSeen)
              Text(tr('Спасибо, что поддержали TVCleanzer'),
                  style: const TextStyle(fontSize: 14, fontWeight: FontWeight.w600, color: AppColors.ok))
            else
              Text(tr('TVCleanzer бесплатный, без рекламы и подписок. Его делает один человек. Поддержка идёт на тестовые телевизоры и новые функции.'),
                  style: _body),
            const Gap(6),
            Text(tr('В благодарность — знак в приложении и две темы лаунчера. Все функции остаются бесплатными.'),
                style: _muted),
            const Gap(12),
            if (Support.storeBuild) ..._store() else ..._outside(),
            const Gap(6),
            const Divider(color: AppColors.cardBd, height: 20),
            ..._account(),
          ]),
        ),
      );

  /// Store builds: the store's own purchases, and nothing else about paying.
  List<Widget> _store() => [
        for (final p in _jar.products) _levelRow(p.id, p.price, () => _jar.buy(p)),
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton(
            onPressed: _jar.restore,
            child: Text(tr('Восстановить покупки'), style: const TextStyle(color: AppColors.fgMid, fontSize: 13)),
          ),
        ),
      ];

  Widget _levelRow(String id, String price, VoidCallback onBuy) {
    final lvl = TipJar.levelOf(id);
    final have = _s.level >= lvl;
    final c = SupporterBadge.colors[(lvl - 1).clamp(0, 2)];
    return Padding(
      padding: const EdgeInsets.only(bottom: 8),
      child: Row(children: [
        Icon(Icons.favorite_rounded, size: 18, color: c),
        const Gap(10),
        Expanded(child: Text(Supporter.levelName(lvl), style: const TextStyle(fontSize: 15, color: AppColors.fg))),
        if (have)
          const Padding(
            padding: EdgeInsets.symmetric(horizontal: 18, vertical: 8),
            child: Icon(Icons.check_rounded, color: AppColors.ok),
          )
        else
          FilledButton(onPressed: _jar.busy ? null : onBuy, child: Text(price)),
      ]),
    );
  }

  /// Telegram and desktop builds: the author's bot, and the older ways.
  List<Widget> _outside() => [
        SizedBox(
          width: double.infinity,
          child: FilledButton.icon(
            icon: const Icon(Icons.send_rounded, size: 16),
            label: Text(tr('Открыть {0}', ['@dayava_bot'])),
            onPressed: () => _open(Supporter.donateUrl),
          ),
        ),
        const Gap(6),
        Text(tr('Уровни: «{0}», «{1}», «{2}» — по сумме поддержки. После поддержки войдите через Telegram, и знак появится в приложении.',
            [Supporter.levelName(1), Supporter.levelName(2), Supporter.levelName(3)]), style: _muted),
        if (Support.donations.isNotEmpty) ...[
          const Gap(8),
          Text(tr('Другие способы (без знака):'), style: _muted),
          Wrap(spacing: 4, children: [
            for (final (name, url) in Support.donations)
              TextButton(onPressed: () => _open(url), child: Text(name)),
          ]),
        ],
      ];

  List<Widget> _account() {
    if (_s.signedIn) {
      return [
        Text(_s.name.isEmpty ? tr('Вы вошли.') : tr('Вы вошли: {0}', [_s.name]),
            style: const TextStyle(fontSize: 14, color: AppColors.fg)),
        if (_s.serverLevel == 0) ...[
          const Gap(4),
          Text(tr('Знак благодарности появится после поддержки проекта.'), style: _muted),
        ],
        const Gap(4),
        Wrap(spacing: 4, children: [
          TextButton(onPressed: _s.signOut, child: Text(tr('Выйти из аккаунта'))),
          TextButton(
            onPressed: _deleting ? null : _delete,
            child: Text(tr('Удалить аккаунт и данные'), style: const TextStyle(color: AppColors.danger)),
          ),
        ]),
      ];
    }
    if (_waiting) {
      return [
        Row(children: [
          const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2)),
          const Gap(10),
          Expanded(child: Text(tr('Подтвердите вход в Telegram и вернитесь в приложение.'), style: _body)),
          TextButton(onPressed: _cancelLogin, child: Text(tr('Отмена'))),
        ]),
      ];
    }
    return [
      Text(tr('Уже поддержали проект?'), style: const TextStyle(fontSize: 14, color: AppColors.fg)),
      const Gap(8),
      SizedBox(
        width: double.infinity,
        child: OutlinedButton.icon(
          icon: const Icon(Icons.send_rounded, size: 16),
          label: Text(tr('Войти через Telegram')),
          style: OutlinedButton.styleFrom(foregroundColor: AppColors.fg, side: const BorderSide(color: AppColors.cardBd)),
          onPressed: _starting ? null : _login,
        ),
      ),
      const Gap(6),
      Text(_loginMsg ?? tr('Приложение узнает вас и покажет знак благодарности. Вход необязателен.'),
          style: _loginMsg == null ? _muted : _muted.copyWith(color: AppColors.warn)),
    ];
  }
}
