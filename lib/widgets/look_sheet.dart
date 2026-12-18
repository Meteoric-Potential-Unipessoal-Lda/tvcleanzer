import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:gap/gap.dart';

import '../l10n/l10n.dart';
import '../theme/app_theme.dart';
import 'sheet_scroll.dart';

/// «Оформление»: every look of the app with a small preview in its own colours, and
/// «Авто» — the seasonal look in its days, the usual one the rest of the year.
Future<void> showLookSheet(BuildContext context) {
  HapticFeedback.selectionClick();
  return showModalBottomSheet<void>(
    isScrollControlled: true,
    context: context,
    builder: (c) => const SheetScroll(child: SafeArea(child: _LookList())),
  );
}

class _LookList extends StatelessWidget {
  const _LookList();

  @override
  Widget build(BuildContext context) => ListenableBuilder(
        listenable: AppLookController.instance,
        builder: (context, _) {
          final ctl = AppLookController.instance;
          final today = AppLooks.forDate(DateTime.now());
          return Padding(
            padding: const EdgeInsets.fromLTRB(16, 12, 16, 12),
            child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
              Center(
                child: Container(width: 40, height: 4, decoration: BoxDecoration(
                    color: AppColors.cardBd, borderRadius: BorderRadius.circular(2))),
              ),
              const Gap(14),
              Text(tr('Оформление'),
                  style: TextStyle(fontSize: 17, fontWeight: FontWeight.w700, color: AppColors.fg)),
              const Gap(6),
              Text(tr('Меняет фон, карточки, кнопки и нижнее меню на всех вкладках.'),
                  style: TextStyle(fontSize: 13, color: AppColors.fgMid, height: 1.4)),
              const Gap(12),
              _LookTile(
                look: today,
                title: tr('Авто'),
                about: tr('Праздничное в свои дни, обычное в остальное время'),
                selected: ctl.choice == AppLookController.auto,
                onTap: () => ctl.select(AppLookController.auto),
              ),
              for (final l in AppLooks.all)
                _LookTile(
                  look: l,
                  title: tr(l.name),
                  about: tr(l.about),
                  selected: ctl.choice == l.id,
                  onTap: () => ctl.select(l.id),
                ),
            ]),
          );
        },
      );
}

class _LookTile extends StatelessWidget {
  const _LookTile({required this.look, required this.title, required this.about, required this.selected, required this.onTap});
  final AppLook look;
  final String title, about;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) => Padding(
        padding: const EdgeInsets.only(bottom: 8),
        child: Material(
          color: selected ? AppColors.accentDim : Colors.transparent,
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(16),
            side: BorderSide(color: selected ? AppColors.accent : AppColors.cardBd, width: selected ? 1.6 : 1),
          ),
          clipBehavior: Clip.antiAlias,
          child: InkWell(
            onTap: () {
              HapticFeedback.selectionClick();
              onTap();
            },
            child: Padding(
              padding: const EdgeInsets.all(12),
              child: Row(children: [
                _Preview(look: look),
                const Gap(14),
                Expanded(
                  child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                    Text(title, style: TextStyle(fontSize: 15, fontWeight: FontWeight.w600, color: AppColors.fg)),
                    const Gap(2),
                    Text(about, style: TextStyle(fontSize: 12, color: AppColors.fgMid, height: 1.35)),
                  ]),
                ),
                if (selected) ...[const Gap(8), Icon(Icons.check_rounded, color: AppColors.accent)],
              ]),
            ),
          ),
        ),
      );
}

/// A tiny screen in the look's own colours: background, a card line, the main button.
class _Preview extends StatelessWidget {
  const _Preview({required this.look});
  final AppLook look;

  @override
  Widget build(BuildContext context) {
    final c = look.colors;
    return Container(
      width: 76,
      height: 54,
      padding: const EdgeInsets.fromLTRB(8, 8, 8, 7),
      decoration: BoxDecoration(
        color: c.bg,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: AppColors.cardBd),
      ),
      child: Column(children: [
        Row(children: [
          for (final dot in [c.accent, c.ok, c.warn]) ...[
            Container(width: 6, height: 6, decoration: BoxDecoration(color: dot, shape: BoxShape.circle)),
            const Gap(4),
          ],
        ]),
        const Spacer(),
        Container(
          height: 9,
          decoration: BoxDecoration(
            color: c.bgCard,
            borderRadius: BorderRadius.circular(4),
            border: Border.all(color: c.cardBd),
          ),
        ),
        const Gap(5),
        Container(
          height: 10,
          decoration: BoxDecoration(
            color: look.glowButtons ? c.accent.withValues(alpha: .18) : c.button,
            borderRadius: BorderRadius.circular(5),
            border: look.glowButtons ? Border.all(color: c.accent) : null,
          ),
        ),
      ]),
    );
  }
}
