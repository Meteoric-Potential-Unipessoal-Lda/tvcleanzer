import '../state/pro.dart' show kIsProBuild;
import '../widgets/update_dialog.dart';
import '../widgets/whats_new_card.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_animate/flutter_animate.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gap/gap.dart';
import 'package:share_plus/share_plus.dart';

import '../services/adb_package_manager.dart';
import '../services/app_log.dart';
import '../services/app_update.dart';
import '../services/package_db.dart';
import '../services/support.dart';
import '../services/supporter.dart';
import '../services/tip_jar.dart';
import '../state/current_tv.dart';
import '../theme/app_theme.dart';

import '../l10n/l10n.dart';
import '../widgets/look_sheet.dart';
import '../widgets/support_card.dart';
import '../widgets/support_sheet.dart';
import 'faq_screen.dart';
import 'assistant_screen.dart';
import 'diagnostics_screen.dart';
import '../data/tv_guides.dart';
import '../widgets/sheet_scroll.dart';

/// «Сообщить о проблеме» is collecting (1.3.241).
bool _reportBusy = false;

/// "How do I turn on debugging?" — step by step for each kind of TV.
class HelpScreen extends StatefulWidget {
  const HelpScreen({super.key});
  @override
  State<HelpScreen> createState() => _HelpScreenState();
}

class _HelpScreenState extends State<HelpScreen> {
  int _i = 0;

  @override
  Widget build(BuildContext context) {
    final g = tvGuides[_i];
    return Scaffold(
      appBar: AppBar(title: Text(tr('Как включить отладку'))),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(16, 4, 16, 32),
        children: [
          Text(tr('Выберите свой телевизор:'),
              style: TextStyle(color: AppColors.fgMid, fontSize: 13)),
          const Gap(10),
          Wrap(spacing: 8, runSpacing: 8, children: [
            for (var i = 0; i < tvGuides.length; i++)
              ChoiceChip(
                label: Text(tvGuides[i].brand),
                selected: i == _i,
                onSelected: (_) {
                  HapticFeedback.selectionClick();
                  setState(() => _i = i);
                },
                selectedColor: AppColors.accentDim,
                labelStyle: TextStyle(
                  color: i == _i ? AppColors.accent : AppColors.fg,
                  fontWeight: i == _i ? FontWeight.w700 : FontWeight.w500,
                ),
                side: BorderSide(color: i == _i ? AppColors.accent : AppColors.cardBd),
                backgroundColor: AppColors.bgCard,
                showCheckmark: false,
              ),
          ]),
          const Gap(20),
          AnimatedSwitcher(
            duration: const Duration(milliseconds: 250),
            child: Column(
              key: ValueKey(_i),
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(g.brand,
                    style: AppFonts.syne(
                        fontSize: 22, fontWeight: FontWeight.w800, color: AppColors.fg)),
                const Gap(2),
                Text(g.hint, style: TextStyle(color: AppColors.fgMuted, fontSize: 13)),
                const Gap(16),
                for (var s = 0; s < g.steps.length; s++)
                  _step(s + 1, g.steps[s], g.supported)
                      .animate(delay: (s * 60).ms)
                      .fadeIn(duration: 220.ms)
                      .slideX(begin: .05, end: 0),
                if (g.note != null) ...[
                  const Gap(6),
                  _note(g.note!, g.supported ? AppColors.warn : AppColors.danger),
                ],
                if (g.supported) ...[
                  const Gap(18),
                  _note(
                    tr('Телефон и телевизор должны быть в одной Wi-Fi сети. При первом подключении на ТВ появится «Разрешить отладку?» — отметьте «Всегда разрешать» и нажмите «Разрешить».'),
                    AppColors.accent,
                  ),
                ],
                const Gap(10),
                TextButton.icon(
                  icon: const Icon(Icons.public_rounded, size: 18),
                  label: Text(tr('Инструкции на сайте {0}', [Support.siteShort])),
                  onPressed: () => SupportCard.openLink(context, Support.siteUrl(g.web ?? '#guides')),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _step(int n, String text, bool supported) => Padding(
        padding: const EdgeInsets.only(bottom: 10),
        child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Container(
            width: 28,
            height: 28,
            alignment: Alignment.center,
            decoration: BoxDecoration(
              color: supported ? AppColors.accentDim : AppColors.cardBd,
              shape: BoxShape.circle,
            ),
            child: Text('$n',
                style: TextStyle(
                    color: supported ? AppColors.accent : AppColors.fgMid,
                    fontWeight: FontWeight.w700)),
          ),
          const Gap(12),
          Expanded(
            child: Padding(
              padding: const EdgeInsets.only(top: 4),
              child: Text(text,
                  style: TextStyle(color: AppColors.fg, fontSize: 15, height: 1.45)),
            ),
          ),
        ]),
      );

  Widget _note(String text, Color color) => Container(
        padding: const EdgeInsets.all(14),
        decoration: BoxDecoration(
          color: color.withValues(alpha: .08),
          borderRadius: BorderRadius.circular(14),
          border: Border.all(color: color.withValues(alpha: .25)),
        ),
        child: Text(text, style: TextStyle(color: color, fontSize: 13, height: 1.45)),
      );
}

/// «Сообщить о проблеме»: collects the report (the TV's model, the journal, what the
/// launcher's service did last), copies it and shows it to read and share.
// 1.3.239: something shows at once, and the journal opens to read and share — before,
// the TV's part could take up to a minute with nothing on the screen (a tester:
// «нажимаю — ничего не происходит», he wanted to look at the log)
// one at a time: repeated taps queued «Скопировано» five times (a tester)
Future<void> reportProblem(BuildContext context, WidgetRef ref) async {
  if (_reportBusy) return;
  _reportBusy = true;
  final messenger = ScaffoldMessenger.of(context);
  messenger.showSnackBar(SnackBar(
      content: Text(tr('Собираем журнал…')), duration: const Duration(seconds: 45)));
  final tv = ref.read(currentTvProvider);
  var text = AppLog.report(tv: tv);
  if (tv != null) {
    // what the launcher's Home-key service did last (why Home or an input ended where it did)
    // 1.3.369: a slow TV did not make it in 20 s and the report came empty (three owners on
    // 30.12.2026): twice the time, and what is known by then goes in anyway
    var part = '';
    text += await ref
        .read(adbServiceProvider)
        .launcherServiceLog(tv, partial: (s) => part = s)
        .timeout(const Duration(seconds: 45), onTimeout: () => '$part--- launcher: the TV did not answer in 45 s ---\n');
  }
  await Clipboard.setData(ClipboardData(text: text));
  messenger.hideCurrentSnackBar();
  _reportBusy = false;
  if (!context.mounted) return;
  await showDialog<void>(
    context: context,
    builder: (d) => AlertDialog(
      backgroundColor: AppColors.bgCard,
      title: Text(tr('Журнал ошибок'), style: TextStyle(color: AppColors.fg, fontSize: 17)),
      content: SizedBox(
        width: double.maxFinite,
        height: MediaQuery.of(d).size.height * 0.55,
        child: SingleChildScrollView(
          child: SelectableText(text,
              style: TextStyle(color: AppColors.fgMid, fontSize: 11, fontFamily: 'monospace', height: 1.35)),
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => SharePlus.instance.share(ShareParams(text: text)),
          child: Text(tr('Поделиться')),
        ),
        TextButton(
          onPressed: () => Navigator.pop(d),
          child: Text(tr('Закрыть')),
        ),
      ],
    ),
  );
  messenger.showSnackBar(SnackBar(
    content: Text(tr('Скопировано. Вставьте в чат TVCleanzer в Telegram и допишите, что случилось.')),
    duration: const Duration(seconds: 5),
  ));
}

/// The same, as a small button under an error: the owner sends the report from where it broke.
class ReportButton extends ConsumerWidget {
  const ReportButton({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) => Align(
        alignment: AlignmentDirectional.centerStart,
        child: TextButton.icon(
          icon: Icon(Icons.bug_report_rounded, size: 16, color: AppColors.warn),
          label: Text(tr('Сообщить о проблеме'), style: TextStyle(color: AppColors.warn, fontSize: 13)),
          style: TextButton.styleFrom(padding: EdgeInsets.zero, visualDensity: VisualDensity.compact),
          onPressed: () => reportProblem(context, ref),
        ),
      );
}

/// «?» and «♥» for every tab's header (1.3.303: they were on «Очистка» only).
class HelpButton extends ConsumerWidget {
  const HelpButton({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) => ListenableBuilder(
        listenable: Listenable.merge([TipJar.instance, Supporter.instance, diagProblems]),
        builder: (context, _) => Row(mainAxisSize: MainAxisSize.min, children: [
          if (canSupport)
            IconButton(
              icon: Icon(Supporter.instance.level > 0 ? Icons.favorite_rounded : Icons.favorite_border_rounded),
              color: Supporter.instance.level > 0 ? AppColors.danger : AppColors.fgMid,
              tooltip: tr('Поддержать автора'),
              onPressed: () => showSupportSheet(context),
            ),
          // 1.3.335: a labelled «Помощь» instead of a bare «?» (owners did not notice the icon),
          // with a red dot when «Диагностика» found something
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 4),
            child: Stack(clipBehavior: Clip.none, children: [
              OutlinedButton.icon(
                style: OutlinedButton.styleFrom(
                  foregroundColor: AppColors.warn,
                  side: BorderSide(color: AppColors.warn, width: 1.3),
                  padding: const EdgeInsets.symmetric(horizontal: 12),
                  visualDensity: VisualDensity.compact,
                  shape: const StadiumBorder(),
                ),
                icon: const Icon(Icons.help_outline_rounded, size: 18),
                label: Text(tr('Помощь'), maxLines: 1),
                onPressed: () => showHelpSheet(context, ref),
              ),
              if (diagProblems.value > 0)
                Positioned(
                  right: 2,
                  top: 2,
                  child: Container(width: 10, height: 10,
                      decoration: BoxDecoration(color: AppColors.danger, shape: BoxShape.circle)),
                ),
            ]),
          ),
        ]),
      );
}

/// Bottom sheet behind the "?" button: guide + problem report.
Future<void> showHelpSheet(BuildContext context, WidgetRef ref) {
  return showModalBottomSheet(
    isScrollControlled: true,
    context: context,
    backgroundColor: AppColors.bgCard,
    shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(24))),
    builder: (ctx) => SheetScroll(child: SafeArea(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 12, 16, 16),
        child: Column(mainAxisSize: MainAxisSize.min, children: [
          Container(width: 40, height: 4, decoration: BoxDecoration(
              color: AppColors.cardBd, borderRadius: BorderRadius.circular(2))),
          const Gap(12),
          // 1.3.335: «Диагностика» — the launcher's problems found and fixed in one place
          ListTile(
            leading: Icon(Icons.medical_services_rounded, color: AppColors.warn),
            title: Text(tr('Диагностика')),
            subtitle: Text(tr('Найдёт, что мешает лаунчеру, и исправит')),
            onTap: () {
              Navigator.pop(ctx);
              Navigator.push(context, MaterialPageRoute(builder: (_) => const DiagnosticsScreen()));
            },
          ),
          // 1.3.303: first in the list — owners did not find it at the bottom
          ListTile(
            leading: Icon(Icons.bug_report_rounded, color: AppColors.warn),
            title: Text(tr('Сообщить о проблеме')),
            subtitle: Text(tr('Скопирует модель ТВ и журнал ошибок')),
            onTap: () {
              Navigator.pop(ctx);
              reportProblem(context, ref);
            },
          ),
          // 1.3.304: the app's looks — seasonal, festive, and whatever comes next
          if (!kIsProBuild) ListTile(
            leading: Icon(Icons.palette_rounded, color: AppColors.accent),
            title: Text(tr('Оформление')),
            subtitle: Text(tr(AppLookController.instance.choice == AppLookController.auto
                ? 'Авто'
                : AppLookController.instance.current.name)),
            onTap: () {
              Navigator.pop(ctx);
              showLookSheet(context);
            },
          ),
          // 1.3.307: what the last versions brought (the card on the first tab leads here too)
          if (whatsNewLog.isNotEmpty)
            ListTile(
              leading: Icon(Icons.auto_awesome_rounded, color: AppColors.accent),
              title: Text(tr('Что нового')),
              subtitle: Text(tr('Что нового в {0}', [whatsNewLog.first.version])),
              onTap: () {
                Navigator.pop(ctx);
                Navigator.push(context, MaterialPageRoute(builder: (_) => const WhatsNewScreen()));
              },
            ),
          // 1.3.348: the helper — also the way back when its face was hidden
          ListTile(
            leading: Icon(Icons.support_agent_rounded, color: AppColors.accent),
            title: Text(tr('Помощник')),
            subtitle: Text(tr('Ответы на вопросы о приложении, без интернета')),
            onTap: () {
              Navigator.pop(ctx);
              AssistantScreen.open(context);
            },
          ),
          ListTile(
            leading: Icon(Icons.quiz_rounded, color: AppColors.accent),
            title: Text(tr('Частые вопросы')),
            subtitle: Text(tr('Подключение, очистка, лаунчер — ответы сразу')),
            onTap: () {
              Navigator.pop(ctx);
              Navigator.push(context, MaterialPageRoute(builder: (_) => const FaqScreen()));
            },
          ),
          ListTile(
            leading: Icon(Icons.menu_book_rounded, color: AppColors.accent),
            title: Text(tr('Как включить отладку на ТВ')),
            subtitle: Text(tr('Пошагово для вашего бренда')),
            onTap: () {
              Navigator.pop(ctx);
              Navigator.push(context, MaterialPageRoute(builder: (_) => const HelpScreen()));
            },
          ),
          ListTile(
            leading: Icon(Icons.healing_rounded, color: AppColors.danger),
            title: Text(tr('Чёрный экран после чистки?')),
            subtitle: Text(tr('Как вернуть главный экран и настройки')),
            onTap: () {
              Navigator.pop(ctx);
              SupportCard.openLink(context, Support.siteUrl('#g-rescue'));
            },
          ),
          ListTile(
            leading: Icon(Icons.public_rounded, color: AppColors.accent),
            title: Text(tr('Сайт {0}', [Support.siteShort])),
            subtitle: Text(tr('Инструкции, новости и все версии приложения')),
            onTap: () {
              Navigator.pop(ctx);
              SupportCard.openLink(context, Support.siteUrl());
            },
          ),
          // 1.3.190: Sergey «не нашёл кнопки проверки и обновления версии» (Telegram build, Android)
          if (AppUpdate.supported)
            ListTile(
              leading: Icon(Icons.system_update_rounded, color: AppColors.accent),
              title: Text(tr('Проверить обновления')),
              subtitle: const Text('TVCleanzer $appVersion'),
              onTap: () async {
                final messenger = ScaffoldMessenger.of(context);
                Navigator.pop(ctx);
                final u = await AppUpdate.check();
                if (u == null) {
                  messenger.showSnackBar(SnackBar(content: Text(tr('У вас последняя версия'))));
                } else if (context.mounted) {
                  await runAppUpdate(context, u); // 1.3.328: downloads and installs in the app
                }
              },
            ),
          const Gap(4),
          const SupportCard(compact: true),
          const Gap(6),
          Text(
              tr('TVCleanzer {0} · база {1}версия {2} · на основе CleanYourTV (MIT)', [appVersion, PackageDb.count > 0 ? tr('{0} приложений, ', [PackageDb.count]) : '', PackageDb.version]),
              textAlign: TextAlign.center,
              style: TextStyle(color: AppColors.fgMuted, fontSize: 11)),
        ]),
      ),
    )),
  );
}
