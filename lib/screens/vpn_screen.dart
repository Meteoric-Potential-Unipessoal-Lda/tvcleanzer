import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gap/gap.dart';

import '../l10n/l10n.dart';
import '../models/tv_device.dart';
import '../services/adb_client.dart';
import '../services/adb_package_manager.dart';
import '../services/app_log.dart';
import '../services/partner_vpn.dart';
import '../services/support.dart';
import '../state/current_tv.dart';
import '../theme/app_theme.dart';

enum _Stage { loading, offer, code, delivering, done, failed }

/// «Защищённое соединение» — the partner's service through its API (see [PartnerVpn]). The
/// screen is in every build; no text on it says «VPN» or names the partner, and the store builds
/// show no prices or trial (the owner's decision, 03.12.2026).
/// Offer → a 4-digit code confirmed in the Telegram bot → Happ installed on the TV and the
/// subscription handed to it → (if that did not show up) the 5-character code from the TV.
class VpnScreen extends ConsumerStatefulWidget {
  const VpnScreen({super.key});
  @override
  ConsumerState<VpnScreen> createState() => _VpnScreenState();
}

class _VpnScreenState extends ConsumerState<VpnScreen> with WidgetsBindingObserver {
  _Stage _stage = _Stage.loading;
  VpnConfig? _cfg;
  VpnSession? _session;
  String? _error;
  String _step = '';
  bool _confirmed = false;
  bool _polling = false;
  Timer? _timer;
  String _pkg = '';
  DateTime? _periodEnd;
  bool _routingBusy = false;
  String? _routingMsg;
  final _tvCode = TextEditingController();
  bool _codeBusy = false;
  String? _codeMsg;
  bool _codeOk = false;
  // 1.3.300: whether Happ on the TV took the profile — the partner's poll says so («imported»).
  // null: still asked; false: 15 s after the link went and nothing — the code from the TV is offered.
  bool? _imported;
  Timer? _importTimer;
  DateTime? _sentAt;
  String _sentLink = '';
  bool _freshHapp = false, _resent = false, _resent2 = false;
  final _codeFocus = FocusNode();

  AdbPackageManager get _api => ref.read(adbServiceProvider);

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _loadConfig();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _timer?.cancel();
    _importTimer?.cancel();
    _tvCode.dispose();
    _codeFocus.dispose();
    super.dispose();
  }

  /// Back from Telegram: asked at once, not at the next tick.
  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed && _stage == _Stage.code) _poll();
  }

  String _plain(Object e) {
    if (e is PartnerVpnException) {
      switch (e.kind) {
        case PartnerVpnError.network:
          return tr('Нет связи с сервисом. Проверьте интернет на телефоне и попробуйте ещё раз.');
        case PartnerVpnError.busy:
          return tr('Сервис сейчас занят. Попробуйте через минуту.');
        case PartnerVpnError.off:
          return tr('Подключение временно недоступно.');
        case PartnerVpnError.download:
          return tr('Не удалось скачать Happ. Проверьте интернет на телефоне и попробуйте ещё раз.');
        case PartnerVpnError.server:
          return tr('Сервис ответил ошибкой. Попробуйте позже.');
      }
    }
    if (e is AdbException) return e.message;
    return tr('Телевизор не отвечает. Проверьте, что он включён и в той же Wi-Fi сети.');
  }

  Future<void> _loadConfig() async {
    setState(() { _stage = _Stage.loading; _error = null; });
    try {
      final cfg = await PartnerVpn.config();
      if (!mounted) return;
      setState(() { _cfg = cfg; _stage = _Stage.offer; });
    } catch (e) {
      AppLog.error('vpn config', e);
      if (mounted) setState(() { _stage = _Stage.failed; _error = _plain(e); });
    }
  }

  Future<void> _start() async {
    HapticFeedback.mediumImpact();
    _importTimer?.cancel();
    setState(() { _stage = _Stage.loading; _error = null; _confirmed = false; _imported = null; });
    try {
      final s = await PartnerVpn.start();
      if (!mounted) return;
      setState(() { _session = s; _stage = _Stage.code; });
      _schedule(3000);
    } catch (e) {
      AppLog.error('vpn start', e);
      if (mounted) setState(() { _stage = _Stage.failed; _error = _plain(e); });
    }
  }

  void _schedule(int ms) {
    _timer?.cancel();
    _timer = Timer(Duration(milliseconds: ms), _poll);
  }

  Future<void> _poll() async {
    final s = _session;
    if (s == null || _polling || _stage != _Stage.code) return;
    _polling = true;
    _timer?.cancel();
    try {
      final p = await PartnerVpn.poll(s.pollToken);
      if (!mounted || _stage != _Stage.code) return;
      if (p.status == 'ready') {
        if (p.deepLink.isEmpty) {
          AppLog.error('vpn poll', 'ready without a usable link');
          setState(() { _stage = _Stage.failed; _error = tr('Сервис ответил ошибкой. Попробуйте позже.'); });
          return;
        }
        _periodEnd = p.periodEnd;
        await _deliver(p.deepLink);
        return;
      }
      if (p.status == 'expired') {
        setState(() { _stage = _Stage.failed; _error = tr('Время на подтверждение вышло. Начните заново.'); });
        return;
      }
      if (p.confirmed != _confirmed) setState(() => _confirmed = p.confirmed);
      _schedule(p.pollAfterMs);
    } catch (e) {
      // one lost answer is not the end of the session: asked again, a little later
      AppLog.error('vpn poll', e is PartnerVpnException ? e.kind.name : e.runtimeType);
      if (mounted && _stage == _Stage.code) _schedule(6000);
    } finally {
      _polling = false;
    }
  }

  Future<void> _openTelegram() async {
    final s = _session;
    if (s == null) return;
    HapticFeedback.selectionClick();
    if (s.tgDeepLink.isNotEmpty && await Support.open(s.tgDeepLink)) return;
    if (s.botUrl.isNotEmpty && await Support.open(s.botUrl)) return;
    if (!mounted) return;
    ScaffoldMessenger.of(context)
        .showSnackBar(SnackBar(content: Text(tr('Telegram не открылся. Попробуйте ссылку «Настроить вручную» ниже.'))));
  }

  Future<void> _deliver(String deepLink) async {
    final tv = ref.read(currentTvProvider);
    final cfg = _cfg;
    if (tv == null || cfg == null) return;
    setState(() { _stage = _Stage.delivering; _step = tr('Проверяем Happ на телевизоре…'); });
    try {
      var pkg = await _api.installedOf(tv, [cfg.packageId, ...cfg.legacyPackageIds]);
      _freshHapp = pkg == null;
      if (pkg == null) {
        if (cfg.apkUrl.isEmpty) throw PartnerVpnException(PartnerVpnError.download, 'no apk url');
        final apk = await PartnerVpn.downloadApk(cfg.apkUrl, onProgress: (got, total) {
          if (!mounted) return;
          final mb = (got / 1048576).toStringAsFixed(0);
          setState(() => _step = total > 0
              ? tr('Скачиваем Happ: {0} из {1} МБ…', [mb, (total / 1048576).toStringAsFixed(0)])
              : tr('Скачиваем Happ: {0} МБ…', [mb]));
        });
        await _api.installApk(tv, 'Happ.apk', apk, onStep: (s) { if (mounted) setState(() => _step = s); });
        pkg = await _api.installedOf(tv, [cfg.packageId, ...cfg.legacyPackageIds]) ?? cfg.packageId;
      }
      _pkg = pkg;
      if (mounted) setState(() => _step = tr('Настраиваем Happ на телевизоре…'));
      await _api.viewLinkIn(tv, pkg, deepLink);
      if (mounted) setState(() => _stage = _Stage.done);
      _sentLink = deepLink;
      _watchImport();
    } catch (e) {
      AppLog.error('vpn deliver', e is AdbException ? e.message : (e is PartnerVpnException ? e.toString() : e.runtimeType));
      if (!mounted) return;
      // the subscription is paid for or on trial already: the code from the TV still gets it there
      setState(() { _stage = _Stage.done; _error = _plain(e); });
    }
  }

  /// 1.3.300: after the link went to the TV — has Happ taken it? The partner (17.12.2026): a
  /// quarter of the TVs never imported it, the link «отрабатывает молча», while the code from
  /// the TV's screen worked every time; our screen said «отправлен» with a green tick and the
  /// code stood two cards below. Asked every few seconds for the 3 minutes the server keeps
  /// answering; 15 s without it — the code is offered. A Happ installed just now gets the link
  /// once more at 8 s (a guess: its first start may drop it).
  void _watchImport() {
    _importTimer?.cancel();
    _sentAt = DateTime.now();
    _resent = false;
    _resent2 = false;
    if (mounted) setState(() => _imported = null);
    _importTimer = Timer(const Duration(seconds: 3), _askImported);
  }

  Future<void> _askImported() async {
    final s = _session, at = _sentAt;
    if (s == null || at == null || !mounted || _stage != _Stage.done) return;
    final waited = DateTime.now().difference(at);
    var next = 3000;
    // the answer just received says «not imported» (a lost answer says nothing)
    var notYet = false;
    try {
      final p = await PartnerVpn.poll(s.pollToken);
      if (!mounted || _stage != _Stage.done) return;
      notYet = true;
      if (p.status == 'ready' && p.imported) {
        setState(() => _imported = true);
        // 1.3.306: Happ is put in front on the TV, so that the steps below («кнопка включения»)
        // are about what the owner sees there. The partner (20.12.2026): one in ten imports the
        // profile and never switches it on; Happ for TV has no documented «connect» link.
        final tv = ref.read(currentTvProvider);
        if (tv != null && _pkg.isNotEmpty) {
          try {
            await _api.openApp(tv, _pkg);
          } catch (e) {
            AppLog.error('vpn front', e is AdbException ? e.message : e.runtimeType);
          }
        }
        return;
      }
      if (p.status == 'expired') {
        if (_imported == null) setState(() => _imported = false);
        return;
      }
      next = p.pollAfterMs;
    } catch (e) {
      AppLog.error('vpn imported', e is PartnerVpnException ? e.kind.name : e.runtimeType);
      next = 6000;
    }
    if (!mounted || _stage != _Stage.done) return;
    // 1.3.306: sent again to every TV that has not taken it, not only to a Happ installed just
    // now, and once more at 25 s. The partner (20.12.2026): a third of the new version's
    // accounts still end with no device in Happ, and almost nobody goes on to the code.
    // The partner on the timing (20.12.2026): their side takes a repeat safely (one TV, one
    // HWID), but a Happ that took the first link at 5–6 s is reported «imported» only some
    // seconds later (3 s between answers, 2 s of their cache), and a repeat in that gap can add
    // a second line to its list. So not before 12 s, and only straight after an answer that
    // still says «not imported».
    final again = !_resent && waited.inSeconds >= 12 || _resent && !_resent2 && waited.inSeconds >= 25;
    if (again && notYet && _sentLink.isNotEmpty && _pkg.isNotEmpty) {
      final first = !_resent;
      _resent = true;
      if (!first) _resent2 = true;
      final tv = ref.read(currentTvProvider);
      if (tv != null) {
        try {
          await _api.viewLinkIn(tv, _pkg, _sentLink);
          AppLog.error('vpn deliver', 'link sent again (${first ? (_freshHapp ? 'first, Happ installed just now' : 'first') : 'second'})');
        } catch (_) {}
      }
    }
    if (_imported == null && waited.inSeconds >= 12) {
      setState(() => _imported = false);
      // the owner is told at once and the field is ready: nothing to look for on the screen
      HapticFeedback.mediumImpact();
      _codeFocus.requestFocus();
    }
    if (waited.inSeconds < 180) _importTimer = Timer(Duration(milliseconds: next), _askImported);
  }

  Future<void> _routing() async {
    final tv = ref.read(currentTvProvider);
    final cfg = _cfg;
    if (tv == null || cfg == null || cfg.routingB64.isEmpty || _pkg.isEmpty) return;
    setState(() { _routingBusy = true; _routingMsg = null; });
    try {
      await _api.viewLinkIn(tv, _pkg, 'happ://routing/onadd/${cfg.routingB64}');
      if (mounted) setState(() => _routingMsg = tr('Отправлено. Подтвердите на телевизоре, если Happ спросит.'));
    } catch (e) {
      AppLog.error('vpn routing', e is AdbException ? e.message : e.runtimeType);
      if (mounted) setState(() => _routingMsg = _plain(e));
    } finally {
      if (mounted) setState(() => _routingBusy = false);
    }
  }

  Future<void> _sendTvCode() async {
    final s = _session;
    if (s == null || _codeBusy) return;
    FocusScope.of(context).unfocus();
    setState(() { _codeBusy = true; _codeMsg = null; });
    String msg;
    var ok = false;
    try {
      switch (await PartnerVpn.sendTvCode(s.pollToken, _tvCode.text)) {
        case VpnCodeResult.sent:
          ok = true;
          msg = tr('Отправлено. Профиль должен появиться в Happ на телевизоре. Ничего не появилось — обновите код на экране ТВ и введите новый.');
        case VpnCodeResult.badFormat:
          msg = tr('Код состоит из 5 букв и цифр, как на экране телевизора.');
        case VpnCodeResult.rejected:
          msg = tr('Happ не принял код: он устарел или введён с ошибкой. Обновите код на экране ТВ и введите новый.');
        case VpnCodeResult.notReady:
          msg = tr('Профиль ещё не готов. Завершите подключение в Telegram-боте и попробуйте снова.');
        case VpnCodeResult.expired:
          msg = tr('Время сессии вышло. Начните подключение заново.');
        case VpnCodeResult.limit:
          msg = tr('Попытки закончились. Начните подключение заново.');
        case VpnCodeResult.later:
          msg = tr('Сервис сейчас занят. Попробуйте через минуту.');
      }
    } catch (e) {
      msg = _plain(e);
    }
    if (mounted) setState(() { _codeBusy = false; _codeMsg = msg; _codeOk = ok; });
    // the code went: asked again whether the profile has come, so the tick turns green by itself
    if (ok && _imported != true) {
      _importTimer?.cancel();
      _sentAt = DateTime.now();
      _resent = true;
      _resent2 = true;
      _importTimer = Timer(const Duration(seconds: 3), _askImported);
    }
  }

  // ── UI ────────────────────────────────────────────────────────────────────

  @override
  Widget build(BuildContext context) {
    final tv = ref.watch(currentTvProvider);
    return Scaffold(
      appBar: AppBar(title: Text(tr('Защищённое соединение'))),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(16, 8, 16, 32),
        children: [
          if (tv == null)
            _note(tr('Сначала выберите телевизор на вкладке «Очистка».'))
          else
            ..._body(tv),
        ],
      ),
    );
  }

  List<Widget> _body(TvDevice tv) {
    switch (_stage) {
      case _Stage.loading:
        return [const Gap(80), const Center(child: CircularProgressIndicator())];
      case _Stage.failed:
        return [
          _note(_error ?? ''),
          const Gap(16),
          FilledButton(onPressed: _cfg == null ? _loadConfig : _start, child: Text(tr('Попробовать снова'))),
        ];
      case _Stage.offer:
        return _offer(tv);
      case _Stage.code:
        return _code();
      case _Stage.delivering:
        return [
          const Gap(60),
          const Center(child: CircularProgressIndicator()),
          const Gap(20),
          Text(_step, textAlign: TextAlign.center, style: const TextStyle(fontSize: 15)),
          const Gap(8),
          Text(tr('Не закрывайте приложение и не выключайте телевизор.'),
              textAlign: TextAlign.center, style: TextStyle(color: AppColors.fgMid, fontSize: 13)),
        ];
      case _Stage.done:
        return _done();
    }
  }

  Widget _card(Widget child) => Container(
        width: double.infinity,
        padding: const EdgeInsets.all(16),
        decoration: BoxDecoration(
          color: AppColors.bgCard,
          borderRadius: BorderRadius.circular(16),
          border: Border.all(color: AppColors.cardBd),
        ),
        child: child,
      );

  Widget _note(String text) => _card(Text(text, style: const TextStyle(fontSize: 15, height: 1.35)));

  String _planTitle(VpnPlan p) {
    final months = (p.days / 30).round();
    return months >= 12 ? tr('12 месяцев') : tr('{0} мес.', [months]);
  }

  List<Widget> _offer(TvDevice tv) {
    final cfg = _cfg!;
    return [
      _card(Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(tr('Защищённое соединение для телевизора'), style: Theme.of(context).textTheme.titleLarge),
        const Gap(6),
        Text(tr('Зарубежные приложения на телевизоре работают стабильно, российские идут напрямую. TVCleanzer поставит на телевизор приложение Happ и сам его настроит: на телевизоре ничего вводить не нужно.'),
            style: const TextStyle(fontSize: 15, height: 1.35)),
        if (PartnerVpn.showPrices && cfg.trialDays > 0) ...[
          const Gap(12),
          Text(tr('{0} дней бесплатно, до {1} устройств', [cfg.trialDays, cfg.trialDevices]),
              style: TextStyle(fontSize: 16, fontWeight: FontWeight.w700, color: AppColors.accent)),
        ],
      ])),
      if (PartnerVpn.showPrices && cfg.plans.isNotEmpty) ...[
        const Gap(12),
        _card(Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(tr('Потом, если понравится'), style: TextStyle(color: AppColors.fgMid, fontSize: 13)),
          const Gap(8),
          for (final p in cfg.plans)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 4),
              child: Row(children: [
                Expanded(child: Text(_planTitle(p), style: const TextStyle(fontSize: 15))),
                Text(tr('{0} ₽', [p.priceRub]), style: const TextStyle(fontSize: 15, fontWeight: FontWeight.w600)),
                if (p.perMonthRub > 0 && p.days > 31) ...[
                  const Gap(8),
                  Text(tr('{0} ₽/мес', [p.perMonthRub]), style: TextStyle(color: AppColors.fgMid, fontSize: 13)),
                ],
              ]),
            ),
        ])),
      ],
      const Gap(16),
      FilledButton(
        onPressed: _start,
        style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(52)),
        child: Text(tr('Подключить')),
      ),
      const Gap(12),
      Text(
          tr('Это партнёрский сервис, не часть TVCleanzer: условия и поддержка на его стороне, в его Telegram-боте. Телевизор: {0}.',
              [tv.shortName]),
          style: TextStyle(color: AppColors.fgMid, fontSize: 12.5, height: 1.35)),
    ];
  }

  List<Widget> _code() {
    final s = _session!;
    return [
      _card(Column(children: [
        Text(tr('Выберите этот код в Telegram-боте'),
            textAlign: TextAlign.center, style: TextStyle(fontSize: 15, color: AppColors.fgMid)),
        const Gap(10),
        FittedBox(
          child: Text(s.confirmCode.split('').join(' '),
              style: TextStyle(
                  fontSize: 72, fontWeight: FontWeight.w800, letterSpacing: 4, color: AppColors.accent)),
        ),
        const Gap(6),
        Text(tr('Запомните 4 цифры: бот покажет четыре кнопки, нажмите ту, где этот код.'),
            textAlign: TextAlign.center, style: const TextStyle(fontSize: 13.5, height: 1.35)),
      ])),
      const Gap(16),
      FilledButton.icon(
        onPressed: _openTelegram,
        style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(52)),
        icon: const Icon(Icons.send_rounded),
        label: Text(tr('Открыть Telegram')),
      ),
      if (s.webFallbackUrl.isNotEmpty)
        TextButton(
          onPressed: () => Support.open(s.webFallbackUrl),
          child: Text(tr('Нет Telegram? Настроить вручную'), style: const TextStyle(fontSize: 13)),
        ),
      const Gap(8),
      Row(mainAxisAlignment: MainAxisAlignment.center, children: [
        const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2)),
        const Gap(10),
        Flexible(
          child: Text(
              _confirmed
                  ? tr('Код подтверждён. Завершите подключение в боте…')
                  : tr('Ждём подтверждения в боте…'),
              style: const TextStyle(fontSize: 14)),
        ),
      ]),
      const Gap(16),
      Center(child: TextButton(onPressed: _start, child: Text(tr('Получить новый код')))),
    ];
  }

  List<Widget> _done() {
    final cfg = _cfg!;
    final failed = _error != null;
    final until = _periodEnd;
    // 1.3.300: what is really known — sent, taken by Happ, or not taken — and the code right under it
    final taken = !failed && _imported == true, missing = !failed && _imported == false;
    final codeCard = _card(Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(tr('Профиль не появился в Happ? Введите код из 5 символов'), style: const TextStyle(fontSize: 15, fontWeight: FontWeight.w700)),
        const Gap(4),
        Text(tr('В Happ на телевизоре: «+» → «Поделиться с ТВ» → «Поделиться через Веб». Если профилей ещё нет, этот экран откроется сам. Сайт открывать не нужно — введите 5 символов сюда.'),
            style: TextStyle(fontSize: 13.5, height: 1.35, color: AppColors.fgMid)),
        const Gap(10),
        Row(children: [
          Expanded(
            child: TextField(
              controller: _tvCode,
              focusNode: _codeFocus,
              maxLength: 5,
              textCapitalization: TextCapitalization.characters,
              autocorrect: false,
              enableSuggestions: false,
              inputFormatters: [FilteringTextInputFormatter.allow(RegExp(r'[A-Za-z0-9]'))],
              style: const TextStyle(fontSize: 22, letterSpacing: 6, fontWeight: FontWeight.w700),
              decoration: const InputDecoration(counterText: '', hintText: 'A1B2C'),
              onSubmitted: (_) => _sendTvCode(),
            ),
          ),
          const Gap(12),
          FilledButton(onPressed: _codeBusy ? null : _sendTvCode, child: Text(_codeBusy ? '…' : tr('Отправить'))),
        ]),
        if (_codeMsg != null) ...[
          const Gap(8),
          Text(_codeMsg!, style: TextStyle(fontSize: 13.5, height: 1.35, color: _codeOk ? AppColors.ok : AppColors.warn)),
        ],
      ]));
    return [
      _card(Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Row(children: [
          if (!failed && _imported == null)
            const SizedBox(width: 22, height: 22, child: CircularProgressIndicator(strokeWidth: 2.4))
          else
            Icon(taken ? Icons.check_circle_rounded : Icons.info_outline_rounded,
                color: taken ? AppColors.ok : AppColors.warn),
          const Gap(10),
          Expanded(
            child: Text(
                failed
                    ? tr('Профиль готов, но на телевизор не дошёл')
                    : taken
                        ? tr('Профиль добавлен в Happ')
                        : missing
                            ? tr('Профиль не появился в Happ')
                            : tr('Отправили на телевизор. Проверяем, появился ли профиль…'),
                style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w700)),
          ),
        ]),
        const Gap(8),
        if (failed || missing)
          Text('${failed ? '${_error!}\n' : ''}${tr('Введите ниже код с экрана Happ на телевизоре — профиль придёт по нему.')}',
              style: const TextStyle(fontSize: 14.5, height: 1.35))
        else if (!taken)
          // 1.3.306: no steps while it is not known whether the profile came. They sent the owner
          // to the TV at once: where it had not come, Happ was empty there and the code field
          // stayed on a phone nobody was looking at (425 polls against 1 code in 29 hours)
          Text(tr('Не уходите с этого экрана: через несколько секунд станет ясно, дошёл ли профиль.'),
              style: const TextStyle(fontSize: 14.5, height: 1.35))
        else
          Text(tr('1. Откройте Happ на телевизоре.\n2. Нажмите большую кнопку включения.\n3. В запросе на подключение нажмите OK.'), style: const TextStyle(fontSize: 16.5, height: 1.5, fontWeight: FontWeight.w600)),
        if (until != null) ...[
          const Gap(8),
          Text(tr('Действует до {0}', ['${until.day.toString().padLeft(2, '0')}.${until.month.toString().padLeft(2, '0')}.${until.year}']),
              style: TextStyle(color: AppColors.fgMid, fontSize: 13)),
        ],
      ])),
      if (!taken) ...[const Gap(12), codeCard],
      if (!failed && cfg.routingB64.isNotEmpty && _pkg.isNotEmpty) ...[
        const Gap(12),
        _card(Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(tr('Умная маршрутизация'), style: const TextStyle(fontSize: 15, fontWeight: FontWeight.w700)),
          const Gap(4),
          Text(tr('Российские сервисы идут напрямую, зарубежные через защищённое соединение.'),
              style: TextStyle(fontSize: 13.5, color: AppColors.fgMid)),
          const Gap(10),
          OutlinedButton(
            onPressed: _routingBusy ? null : _routing,
            child: Text(_routingBusy ? tr('Отправляем…') : tr('Добавить на телевизор')),
          ),
          if (_routingMsg != null) ...[const Gap(8), Text(_routingMsg!, style: const TextStyle(fontSize: 13.5))],
        ])),
      ],
      if (taken) ...[const Gap(12), codeCard],
      const Gap(16),
      Center(child: TextButton(onPressed: () => Navigator.of(context).maybePop(), child: Text(tr('Готово')))),
    ];
  }
}
