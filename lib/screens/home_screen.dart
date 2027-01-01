import 'dart:io' show Platform;

import 'package:flutter/material.dart';
import 'package:flutter_animate/flutter_animate.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gap/gap.dart';
import 'package:shared_preferences/shared_preferences.dart';
import '../models/tv_device.dart';
import '../services/adb_package_manager.dart';
import '../services/app_update.dart';
import '../services/demo_tv.dart';
import '../services/manual_tvs.dart';
import '../services/tv_discovery.dart';
import '../state/current_tv.dart';
import '../state/pro.dart';
import 'pro_unlock_screen.dart';
import '../widgets/look_decor.dart';
import '../widgets/pro_badge.dart';
import '../theme/app_theme.dart';
import '../widgets/whats_new_card.dart';
import '../widgets/launcher_update_banner.dart';
import '../widgets/manual_connect.dart';
import '../widgets/tv_card.dart';
import '../widgets/update_dialog.dart';
import 'help_screen.dart';
import 'pair_screen.dart';
import 'scan_screen.dart';

import '../l10n/l10n.dart';
import 'faq_screen.dart';
import 'onboarding_screen.dart';
// ─── Providers ───────────────────────────────────────────────────────────────

/// Singleton TvDiscovery — reuses the shared AdbPackageManager instance.
final tvDiscoveryProvider = Provider<TvDiscovery>(
  (ref) => TvDiscovery(ref.read(adbServiceProvider)),
);

final discoveryProvider = StateNotifierProvider<DiscoveryNotifier, DiscoveryState>(
  (ref) => DiscoveryNotifier(ref),
);

class DiscoveryState {
  final List<TvDevice> devices;
  final bool scanning;
  final String? error;
  const DiscoveryState({this.devices = const [], this.scanning = false, this.error});
}

class DiscoveryNotifier extends StateNotifier<DiscoveryState> {
  DiscoveryNotifier(this._ref) : super(const DiscoveryState());
  final Ref _ref;

  /// Adds a TV connected another way (wireless debugging by code). The same TV paired again
  /// gets a new port each time: it replaces its old card instead of adding another one
  /// (a chat report: "one device, one IP, a new device after every new code").
  void add(TvDevice d) {
    state = DiscoveryState(
      devices: [d, ...state.devices.where((e) => e.id != d.id && e.ipAddress != d.ipAddress)],
      scanning: state.scanning,
      error: state.error,
    );
  }

  /// Re-reads a TV's memory after the owner comes back from its screens, so the card
  /// doesn't keep showing the free RAM measured at discovery, before any cleaning
  /// (a chat report: «Стало 220 МБ», then the card said «197 МБ свободно»).
  Future<void> refresh(TvDevice d) async {
    if (d.isDemo) return;
    try {
      final fresh = await _ref
          .read(adbServiceProvider)
          .getDeviceInfo(d.ipAddress, port: d.port)
          .timeout(const Duration(seconds: 6));
      if (!mounted) return;
      state = DiscoveryState(
        devices: [for (final e in state.devices) e.id == d.id ? fresh : e],
        scanning: state.scanning,
        error: state.error,
      );
      if (_ref.read(currentTvProvider)?.id == d.id) {
        await _ref.read(currentTvProvider.notifier).select(fresh);
      }
    } catch (_) {
      // TV asleep or gone: keep the old card
    }
  }

  /// «Remove from the list» on a TV card (an old address, a TV that is gone).
  Future<void> remove(TvDevice d) async {
    state = DiscoveryState(
      devices: state.devices.where((e) => e.id != d.id).toList(),
      scanning: state.scanning,
      error: state.error,
    );
    await ManualTvs.forget(d.ipAddress);
    await TvDiscovery.hideIfOwn(d.ipAddress);
    if (_ref.read(currentTvProvider)?.id == d.id) await _ref.read(currentTvProvider.notifier).forget();
  }

  /// Leaves the demo: the demo TV disappears, the last real TV comes back.
  Future<void> exitDemo() async {
    state = DiscoveryState(
      devices: state.devices.where((d) => !d.isDemo).toList(),
      scanning: state.scanning,
      error: state.error,
    );
    if (_ref.read(currentTvProvider)?.isDemo ?? false) {
      await _ref.read(currentTvProvider.notifier).restoreSaved();
    }
    DemoTv.reset();
    if (!state.scanning) await startScan();
  }

  static Future<bool> _pairedWithoutAdb(String host) async {
    try {
      final sp = await SharedPreferences.getInstance();
      return sp.getString('noadb_atv_$host') == '1' || sp.getString('noadb_lan_$host') != null;
    } catch (_) {
      return false;
    }
  }

  Future<void> startScan() async {
    // Wireless-debugging TVs aren't on port 5555: keep the one we paired with.
    final cur = _ref.read(currentTvProvider);
    // 1.3.164: a TV paired without ADB (Google's remote / the launcher's Wi-Fi remote) stays in the
    // list though the ADB search can't find it (Haier tester: «закрыл приложение, повторно не
    // подключается» — «Телевизоры не найдены» with debugging off)
    final noAdb = cur != null && !cur.isDemo && await _pairedWithoutAdb(cur.ipAddress);
    if (!mounted) return;
    state = DiscoveryState(scanning: true, devices: [if (cur != null && (cur.isWireless || cur.isDemo || noAdb)) cur]);
    // Store screenshots (--dart-define=TVC_DEMO_ONLY=true): never show real TVs.
    if (const bool.fromEnvironment('TVC_DEMO_ONLY')) {
      state = DiscoveryState(devices: state.devices);
      return;
    }
    final discovery = _ref.read(tvDiscoveryProvider);
    try {
      await for (final d in discovery.discover()) {
        if (!mounted) return;
        // Avoid duplicates by IP
        final existing = state.devices.any((e) => e.ipAddress == d.ipAddress);
        final current = _ref.read(currentTvProvider);
        if (current == null || current.isDemo || (current.ipAddress == d.ipAddress && !current.isWireless)) {
          _ref.read(currentTvProvider.notifier).select(d); // Remote & Launcher use it
        }
        if (!existing) {
          state = DiscoveryState(devices: [...state.devices, d], scanning: true);
        }
      }
    } catch (e) {
      if (!mounted) return;
      state = DiscoveryState(devices: state.devices, scanning: false, error: e.toString());
      return;
    }
    if (!mounted) return;
    state = DiscoveryState(devices: state.devices, scanning: false);
  }
}

// ─── Screen ──────────────────────────────────────────────────────────────────

class HomeScreen extends ConsumerStatefulWidget {
  const HomeScreen({super.key});
  @override
  ConsumerState<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends ConsumerState<HomeScreen> {
  /// A newer APK on GitHub (Telegram builds for Android): (version, url).
  (String, String)? _update;

  @override
  void initState() {
    super.initState();
    AppUpdate.check().then((u) {
      if (u != null && mounted) setState(() => _update = u);
    });
    // Auto-start discovery on first load
    WidgetsBinding.instance.addPostFrameCallback((_) {
      ref.read(discoveryProvider.notifier).startScan();
    });
  }

  @override
  Widget build(BuildContext context) {
    final state = ref.watch(discoveryProvider);

    return Scaffold(
      body: CustomScrollView(
        slivers: [
          _buildAppBar(),
          SliverPadding(
            padding: const EdgeInsets.symmetric(horizontal: 16),
            sliver: SliverList(delegate: SliverChildListDelegate([
              const Gap(8),
              _proEntry(context),
              if (_update != null) ...[_buildUpdate(_update!), const Gap(12)],
              // 1.3.307: «Что нового» after an update, until closed (the owner's idea)
              ValueListenableBuilder<WhatsNewEntry?>(
                valueListenable: WhatsNew.card,
                builder: (c, w, _) => w == null
                    ? const SizedBox.shrink()
                    : Padding(padding: const EdgeInsets.only(bottom: 12), child: WhatsNewCard(entry: w)),
              ),
              LauncherUpdateBanner(devices: state.devices),
              _buildSearchStatus(state),
              if (AppLookController.instance.current.greeting != null) ...[
                const Gap(14),
                const Center(child: LookGreeting()),
              ],
              const Gap(24),
              if (state.devices.isNotEmpty) ...[
                _sectionLabel(tr('Телевизоры в сети')),
                const Gap(12),
                ...state.devices.asMap().entries.map((e) => Padding(
                  padding: const EdgeInsets.only(bottom: 12),
                  child: TvCard(device: e.value)
                    .animate(delay: (e.key * 80).ms)
                    .fadeIn(duration: 300.ms)
                    .slideY(begin: .15, end: 0, duration: 300.ms),
                )),
              ],
              if (!state.scanning && state.devices.isEmpty)
                _buildEmpty(state.error),
              if (!state.scanning && state.devices.any((d) => !d.isDemo))
                Center(child: TextButton.icon(
                  icon: const Icon(Icons.dialpad_rounded, size: 18),
                  label: Text(tr('Нет вашего телевизора? Ввести IP')),
                  onPressed: () => showManualConnect(context),
                )),
              if (!state.devices.any((d) => d.isDemo)) ...[
                const Gap(8),
                Center(child: TextButton.icon(
                  icon: const Icon(Icons.play_circle_outline_rounded, size: 18),
                  label: Text(tr('Нет телевизора рядом? Попробовать демо')),
                  onPressed: _openDemo,
                )),
              ],
              const Gap(24),
            ])),
          ),
        ],
      ),
    );
  }

  /// Pairing by code needs the native TLS channel (Android, iOS only for now).
  static bool get _canPair => Platform.isAndroid || Platform.isIOS;

  /// The built-in demo TV: every screen works without a real TV.
  void _openDemo() {
    final d = DemoTv.device();
    ref.read(discoveryProvider.notifier).add(d);
    ref.read(currentTvProvider.notifier).select(d);
    Navigator.push(context, MaterialPageRoute(builder: (_) => ScanScreen(device: d)));
  }

  void _openPair() => Navigator.push(context,
      MaterialPageRoute(builder: (_) => const PairScreen()));

  SliverAppBar _buildAppBar() => SliverAppBar(
    pinned: true,
    expandedHeight: 110,
    // 1.3.372: on a narrow screen the logo leaves as the header folds: the buttons stand in the same
    // line then and lay over it (Игорь Ситро, 31.12.2026)
    flexibleSpace: LayoutBuilder(builder: (c, box) {
      final folded = kToolbarHeight + MediaQuery.paddingOf(c).top;
      final open = ((box.maxHeight - folded) / (110 - kToolbarHeight)).clamp(0.0, 1.0);
      return FlexibleSpaceBar(
      title: Opacity(opacity: box.maxWidth < 560 ? Curves.easeIn.transform(open) : 1, child: Row(mainAxisSize: MainAxisSize.min, children: [
        Text('TVCleanzer',
          style: AppFonts.logo(
            fontWeight: FontWeight.w800,
            fontSize: 22,
            color: AppColors.fg,
            letterSpacing: -.5,
          ),
        ),
        // 1.3.304: the look's mark beside the logo (holly, a neon tree, a snowflake)
        const LookLogoMark(),
        if (kIsProBuild) const Padding(padding: EdgeInsets.only(left: 8), child: ProBadge()),
      ])),
      titlePadding: const EdgeInsetsDirectional.only(start: 16, bottom: 16),
      );
    }),
    actions: [
      if (_canPair)
        IconButton(
          icon: const Icon(Icons.pin_rounded),
          color: AppColors.fgMid,
          tooltip: tr('Подключить по коду'),
          onPressed: _openPair,
        ),
      const HelpButton(),
      IconButton(
        icon: const Icon(Icons.refresh_rounded),
        color: AppColors.accent,
        tooltip: tr('Найти снова'),
        onPressed: () => ref.read(discoveryProvider.notifier).startScan(),
      ),
      const Gap(8),
    ],
  );

  /// «Вышла TVCleanzer 1.3.X»: the browser downloads the APK, Android installs it over this one.
  Widget _proEntry(BuildContext context) => !kShowProEntry ? const SizedBox.shrink() : ValueListenableBuilder<bool>(
    valueListenable: Pro.unlocked,
    builder: (c, pro, _) => Padding(
      padding: const EdgeInsets.only(bottom: 12),
      child: InkWell(
        borderRadius: BorderRadius.circular(16),
        onTap: () => Navigator.push(context, MaterialPageRoute(builder: (_) => const ProUnlockScreen())),
        child: Container(
          padding: const EdgeInsets.all(14),
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(16),
            border: Border.all(color: pro ? AppColors.ok.withValues(alpha: .4) : const Color(0x55ffc85a)),
            gradient: LinearGradient(
              colors: pro
                  ? [AppColors.ok.withValues(alpha: .14), AppColors.ok.withValues(alpha: .05)]
                  : [const Color(0x26ffb020), const Color(0x168a5cff)],
            ),
          ),
          child: Row(children: [
            Container(width: 42, height: 42, decoration: BoxDecoration(
              borderRadius: BorderRadius.circular(12),
              gradient: LinearGradient(colors: pro ? [AppColors.ok, AppColors.ok] : [const Color(0xffffd479), const Color(0xffffb020)]),
            ), child: Icon(pro ? Icons.verified_rounded : Icons.workspace_premium_rounded, color: Colors.black87, size: 24)),
            const Gap(12),
            Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Text(pro ? tr('TVCleanzer Pro активен') : tr('TVCleanzer Pro'),
                  style: TextStyle(color: AppColors.fg, fontWeight: FontWeight.w800, fontSize: 15.5)),
              const Gap(2),
              Text(pro ? tr('Премиум-вид для ТВ: вкладка «Лаунчер»') : tr('Чистый премиум-лаунчер без лишнего'),
                  style: TextStyle(color: AppColors.fgMid, fontSize: 12.5)),
            ])),
            Icon(Icons.chevron_right_rounded, color: AppColors.fgMuted),
          ]),
        ),
      ),
    ),
  );

  Widget _buildUpdate((String, String) u) => Container(
    padding: const EdgeInsets.fromLTRB(16, 14, 8, 10),
    decoration: BoxDecoration(
      color: AppColors.accentDim,
      borderRadius: BorderRadius.circular(14),
      border: Border.all(color: AppColors.accent.withValues(alpha: .35)),
    ),
    child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      Row(children: [
        Icon(Icons.system_update_rounded, color: AppColors.accent, size: 20),
        const Gap(10),
        Expanded(child: Text(tr('Вышла TVCleanzer {0}', [u.$1]),
          style: TextStyle(color: AppColors.fg, fontWeight: FontWeight.w600, fontSize: 15))),
      ]),
      const Gap(6),
      Text(tr('Приложение скачает новую версию и откроет установку.'),
        style: TextStyle(color: AppColors.fgMid, fontSize: 12, height: 1.4)),
      Row(mainAxisAlignment: MainAxisAlignment.end, children: [
        TextButton(onPressed: () => setState(() => _update = null), child: Text(tr('Позже'))),
        FilledButton(onPressed: () => runAppUpdate(context, u), child: Text(tr('Обновить'))),
      ]),
    ]),
  ).animate().fadeIn(duration: 300.ms);

  Widget _buildSearchStatus(DiscoveryState state) {
    if (!state.scanning) return const SizedBox.shrink();
    return Container(
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
        color: AppColors.accentDim,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: AppColors.accent.withValues(alpha: .25)),
      ),
      child: Row(children: [
        SizedBox(
          width: 18, height: 18,
          child: CircularProgressIndicator(strokeWidth: 2, color: AppColors.accent),
        ),
        const Gap(12),
        Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(
            state.devices.isEmpty
              ? tr('Ищем телевизоры в сети…')
              : tr('Продолжаем поиск…'),
            style: TextStyle(color: AppColors.accent, fontWeight: FontWeight.w500),
          ),
          const Gap(4),
          Text(
            tr('Если на телевизоре появится запрос отладки — отметьте «Всегда разрешать» и нажмите «Разрешить».'),
            style: TextStyle(color: AppColors.fgMid, fontSize: 12, height: 1.4),
          ),
        ])),
        if (state.devices.isNotEmpty)
          Text(tr('{0} найдено', [state.devices.length]),
            style: TextStyle(color: AppColors.accent, fontSize: 12)),
      ]),
    ).animate().fadeIn(duration: 300.ms);
  }

  Widget _sectionLabel(String text) => Text(
    text.toUpperCase(),
    style: TextStyle(
      fontSize: 11, fontWeight: FontWeight.w600,
      letterSpacing: .08, color: AppColors.fgMuted,
    ),
  );

  Widget _buildEmpty([String? error]) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 48),
    child: Column(children: [
      const Text('📺', style: TextStyle(fontSize: 48)),
      const Gap(16),
      Text(tr('Телевизоры не найдены'),
        style: AppFonts.syne(fontSize: 18, fontWeight: FontWeight.w700, color: AppColors.fg)),
      const Gap(8),
      if (error != null)
        Text(error,
          textAlign: TextAlign.center,
          style: TextStyle(color: AppColors.danger, fontSize: 13))
      else
        Text(
          tr('Включите отладку по сети на телевизоре:\nНастройки → Параметры разработчика →\nОтладка по ADB (сеть) → ВКЛ'),
          textAlign: TextAlign.center,
          style: TextStyle(color: AppColors.fgMid, fontSize: 14, height: 1.6),
        ),
      const Gap(8),
      Text(tr('Телефон и телевизор — в одной сети, VPN на телефоне выключен.'),
          textAlign: TextAlign.center,
          style: TextStyle(color: AppColors.fgMuted, fontSize: 13, height: 1.4)),
      const Gap(4),
      // a review: found the TV only after moving the phone to the 5 GHz network
      Text(tr('Если роутер раздаёт две сети (2,4 и 5 ГГц), подключите телефон и телевизор к одной из них.'),
          textAlign: TextAlign.center,
          style: TextStyle(color: AppColors.fgMuted, fontSize: 13, height: 1.4)),
      const Gap(24),
      // the guide that stays until the TV is connected (brand → home screen → steps)
      FilledButton.icon(
        icon: const Icon(Icons.checklist_rounded),
        label: Text(tr('Пошаговое подключение')),
        onPressed: () => Navigator.push(context,
            MaterialPageRoute(builder: (_) => const OnboardingScreen())),
      ),
      const Gap(8),
      OutlinedButton.icon(
        icon: const Icon(Icons.refresh_rounded),
        label: Text(tr('Искать снова')),
        onPressed: () => ref.read(discoveryProvider.notifier).startScan(),
      ),
      const Gap(8),
      OutlinedButton.icon(
        icon: const Icon(Icons.dialpad_rounded, size: 18),
        label: Text(tr('Ввести IP телевизора')),
        onPressed: () => showManualConnect(context),
      ),
      if (_canPair) ...[
        const Gap(8),
        OutlinedButton.icon(
          icon: const Icon(Icons.pin_rounded, size: 18),
          label: Text(tr('Google TV / Android 11+: подключить по коду')),
          onPressed: _openPair,
        ),
      ],
      const Gap(4),
      TextButton.icon(
        icon: const Icon(Icons.menu_book_rounded, size: 18),
        label: Text(tr('Как включить отладку на моём ТВ?')),
        onPressed: () => Navigator.push(context,
            MaterialPageRoute(builder: (_) => const HelpScreen())),
      ),
      TextButton.icon(
        icon: const Icon(Icons.quiz_rounded, size: 18),
        label: Text(tr('Частые вопросы')),
        onPressed: () => Navigator.push(context,
            MaterialPageRoute(builder: (_) => const FaqScreen())),
      ),
    ]),
  );
}
