import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:gap/gap.dart';

import '../l10n/l10n.dart';
import '../services/support.dart';
import '../services/supporter.dart';
import '../services/tip_jar.dart';
import '../theme/app_theme.dart';
import 'support_sheet.dart';

/// A quiet line about the author (Telegram), and «Поддержать автора» where donations are allowed.
class SupportCard extends StatelessWidget {
  final bool compact;
  const SupportCard({super.key, this.compact = false});

  @override
  Widget build(BuildContext context) => ListenableBuilder(
        listenable: Listenable.merge([TipJar.instance, Supporter.instance]),
        builder: (context, _) => _build(context),
      );

  Widget _build(BuildContext context) {
    final author = InkWell(
      borderRadius: BorderRadius.circular(10),
      onTap: () => _open(context, Support.telegram),
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 6, horizontal: 4),
        child: Row(mainAxisSize: MainAxisSize.min, children: [
          const Icon(Icons.send_rounded, size: 14, color: AppColors.fgMuted),
          const Gap(6),
          Flexible(
            child: Text(tr('Автор — {0} · {1}', [tr(Support.author), Support.telegramShort]),
                style: const TextStyle(fontSize: 12, color: AppColors.fgMuted)),
          ),
        ]),
      ),
    );
    if (!canSupport) return Center(child: author);
    return Container(
      // 1.3.303: as wide as the cards above it (it shrank to the button on the result screen)
      width: double.infinity,
      padding: EdgeInsets.all(compact ? 10 : 14),
      decoration: BoxDecoration(
        color: AppColors.bgCard,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: AppColors.cardBd),
      ),
      child: Column(children: [
        if (Supporter.instance.level > 0) ...[
          const SupporterBadge(),
          const Gap(8),
        ] else if (!compact) ...[
          Text(tr('TVCleanzer бесплатный и без рекламы. Если он вам помог — можно поддержать автора.'),
              textAlign: TextAlign.center,
              style: const TextStyle(fontSize: 13, color: AppColors.fgMid, height: 1.4)),
          const Gap(10),
        ],
        OutlinedButton.icon(
          icon: const Icon(Icons.favorite_rounded, size: 16, color: AppColors.danger),
          label: Text(tr('Поддержать автора')),
          style: OutlinedButton.styleFrom(
            foregroundColor: AppColors.fg,
            side: const BorderSide(color: AppColors.cardBd),
            visualDensity: VisualDensity.compact,
          ),
          onPressed: () => showSupportSheet(context),
        ),
        const Gap(4),
        author,
      ]),
    );
  }

  /// Opens a link outside the app; if nothing can open it, copies it and says so.
  static Future<void> openLink(BuildContext context, String url) => _open(context, url);

  static Future<void> _open(BuildContext context, String url) async {
    HapticFeedback.selectionClick();
    if (!await Support.open(url)) {
      await Clipboard.setData(ClipboardData(text: url));
      if (context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
            SnackBar(content: Text(tr('Ссылка скопирована: {0}', [url]))));
      }
    }
  }
}
