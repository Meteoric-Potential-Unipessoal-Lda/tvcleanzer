import 'package:flutter/material.dart';
import 'package:gap/gap.dart';

import '../l10n/l10n.dart';
import '../models/remote_layout.dart';
import '../theme/app_theme.dart';

/// 1.3.305: «Настроить пульт» — the blocks of the remote hidden and moved; single buttons hidden,
/// reordered and carried from one block to another.
class RemoteLayoutScreen extends StatefulWidget {
  const RemoteLayoutScreen({super.key});

  @override
  State<RemoteLayoutScreen> createState() => _RemoteLayoutScreenState();
}

class _RemoteLayoutScreenState extends State<RemoteLayoutScreen> {
  String? _open;

  /// What a block without buttons is called.
  static String blockName(String id) => switch (id) {
        'status' => tr('Карточка телевизора'),
        'mode' => '${tr('Кнопки')} / ${tr('Панель')} / ${tr('Мышь')}',
        'pad' => tr('Крестовина и тачпад'),
        'bright' => tr('Яркость экрана'),
        'favs' => tr('Избранное'),
        'text' => tr('Текст или поиск на ТВ'),
        'cast' => tr('Трансляция с телефона'),
        _ => id,
      };

  static IconData blockIcon(String id) => switch (id) {
        'status' => Icons.tv_rounded,
        'mode' => Icons.tune_rounded,
        'pad' => Icons.gamepad_rounded,
        'bright' => Icons.brightness_6_rounded,
        'favs' => Icons.star_rounded,
        'text' => Icons.keyboard_rounded,
        'cast' => Icons.cast_rounded,
        _ => Icons.widgets_rounded,
      };

  static (IconData, String) button(String id) => switch (id) {
        'back' => (Icons.arrow_back_rounded, tr('Назад')),
        'home' => (Icons.home_rounded, tr('Домой')),
        'menu' => (Icons.menu_rounded, tr('Меню')),
        'power' => (Icons.power_settings_new_rounded, tr('Питание')),
        'vol' => (Icons.add_rounded, 'VOL'),
        'mute' => (Icons.volume_off_rounded, tr('Без звука')),
        'input' => (Icons.input_rounded, tr('Источник')),
        'recents' => (Icons.view_carousel_rounded, tr('Запущенные')),
        'settings' => (Icons.settings_rounded, tr('Настройки')),
        'ch' => (Icons.keyboard_arrow_up_rounded, 'CH'),
        'prev' => (Icons.skip_previous_rounded, ''),
        'rewind' => (Icons.fast_rewind_rounded, ''),
        'play' => (Icons.play_arrow_rounded, ''),
        'forward' => (Icons.fast_forward_rounded, ''),
        'next' => (Icons.skip_next_rounded, ''),
        'sleep' => (Icons.bedtime_rounded, tr('Таймер сна')),
        'shot' => (Icons.screenshot_monitor_rounded, tr('Снимок')),
        'voice' => (Icons.mic_rounded, tr('Голос')),
        'gamepad' => (Icons.sports_esports_rounded, tr('Геймпад')),
        'screenoff' => (Icons.tv_off_rounded, tr('Выключить изображение')),
        _ => (Icons.circle_outlined, id),
      };

  /// A block of buttons is known by what is in it now: their icons (they move between blocks,
  /// so a fixed name would lie).
  Widget _icons(RemoteLayout lay, String block, {required bool shown, double size = 19}) {
    final parts = lay.partsOf(block).where(lay.showsButton).toList();
    return Wrap(spacing: 7, runSpacing: 4, crossAxisAlignment: WrapCrossAlignment.center, children: [
      for (final b in parts)
        button(b).$2 == 'VOL' || button(b).$2 == 'CH'
            ? Text(button(b).$2,
                style: TextStyle(
                    fontSize: 11.5, fontWeight: FontWeight.w800, color: shown ? AppColors.fg : AppColors.fgMuted))
            : Icon(button(b).$1, size: size, color: shown ? AppColors.fg : AppColors.fgMuted),
      if (parts.isEmpty) Text('—', style: TextStyle(color: AppColors.fgMuted)),
    ]);
  }

  @override
  Widget build(BuildContext context) {
    return ValueListenableBuilder<RemoteLayout>(
      valueListenable: RemoteLayout.current,
      builder: (context, lay, _) => Scaffold(
        appBar: AppBar(
          title: FittedBox(fit: BoxFit.scaleDown, alignment: Alignment.centerLeft, child: Text(tr('Настроить пульт'))),
        ),
        body: ReorderableListView.builder(
          padding: const EdgeInsets.fromLTRB(16, 4, 16, 32),
          buildDefaultDragHandles: false,
          header: Padding(
            padding: const EdgeInsets.fromLTRB(4, 4, 4, 14),
            child: Text(
              tr('Скройте лишнее и перетащите блоки в нужном порядке. Нажмите на блок, чтобы скрыть отдельные кнопки. Настройка одна для всех телевизоров.'),
              style: TextStyle(fontSize: 13, height: 1.4, color: AppColors.fgMid),
            ),
          ),
          // under the list, not in the title bar: there it cut the title to «Настроить п…»
          footer: lay.isStandard
              ? null
              : Padding(
                  padding: const EdgeInsets.only(top: 6),
                  child: Center(
                    child: TextButton.icon(
                      onPressed: () => RemoteLayout.set(RemoteLayout.standard),
                      icon: const Icon(Icons.restart_alt_rounded, size: 18),
                      label: Text(tr('Вернуть как было')),
                    ),
                  ),
                ),
          itemCount: lay.order.length,
          onReorder: (from, to) => RemoteLayout.set(lay.moved(from, to)),
          itemBuilder: (context, i) => _tile(lay, lay.order[i], i),
        ),
      ),
    );
  }

  Widget _tile(RemoteLayout lay, String id, int index) {
    final shown = lay.shows(id);
    final hasParts = lay.hasParts(id);
    final open = _open == id && hasParts && shown;
    return Container(
      key: ValueKey(id),
      margin: const EdgeInsets.only(bottom: 10),
      decoration: BoxDecoration(
        color: AppColors.bgCard,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: AppColors.cardBd),
      ),
      child: Column(children: [
        InkWell(
          borderRadius: BorderRadius.circular(16),
          onTap: !hasParts || !shown ? null : () => setState(() => _open = open ? null : id),
          child: Padding(
            padding: const EdgeInsets.fromLTRB(6, 6, 8, 6),
            child: Row(children: [
              ReorderableDragStartListener(
                index: index,
                child: Padding(
                  padding: const EdgeInsets.all(10),
                  child: Icon(Icons.drag_indicator_rounded, color: AppColors.fgMuted),
                ),
              ),
              if (!hasParts) ...[
                Icon(blockIcon(id), size: 20, color: shown ? AppColors.accent : AppColors.fgMuted),
                const Gap(10),
              ],
              Expanded(
                child: hasParts
                    ? _icons(lay, id, shown: shown)
                    : Text(
                        blockName(id),
                        style: TextStyle(
                          fontSize: 14,
                          fontWeight: FontWeight.w600,
                          color: shown ? AppColors.fg : AppColors.fgMuted,
                        ),
                      ),
              ),
              if (hasParts && shown)
                Icon(open ? Icons.expand_less_rounded : Icons.expand_more_rounded, color: AppColors.fgMid),
              Switch(value: shown, onChanged: (_) => RemoteLayout.set(lay.toggled(id))),
            ]),
          ),
        ),
        if (open)
          Padding(
            padding: const EdgeInsets.fromLTRB(14, 0, 14, 14),
            child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Wrap(spacing: 8, runSpacing: 8, children: [
                for (final b in lay.partsOf(id)) _chip(lay, id, b),
              ]),
              const Gap(10),
              Text(tr('Удерживайте кнопку, чтобы переставить её или перенести в другой блок.'),
                  style: TextStyle(fontSize: 12, height: 1.35, color: AppColors.fgMuted)),
            ]),
          ),
      ]),
    );
  }

  Widget _chip(RemoteLayout lay, String block, String b) {
    final (icon, label) = button(b);
    final on = lay.showsButton(b);
    final movable = lay.blockOf(b) != null;
    final chip = FilterChip(
      selected: on,
      showCheckmark: false,
      avatar: Icon(icon, size: 18, color: on ? AppColors.bg : AppColors.fgMid),
      label: Text(label.isEmpty ? ' ' : label),
      labelStyle: TextStyle(fontSize: 13, fontWeight: FontWeight.w600, color: on ? AppColors.bg : AppColors.fgMid),
      selectedColor: AppColors.accent,
      backgroundColor: AppColors.bg,
      side: BorderSide(color: on ? AppColors.accent : AppColors.cardBd),
      onSelected: (_) => RemoteLayout.set(lay.toggled('b:$b')),
    );
    if (!movable) return chip;
    return GestureDetector(onLongPress: () => _move(b), child: chip);
  }

  /// Where the held button goes: a place to the left or right, or another block.
  void _move(String b) {
    showModalBottomSheet<void>(
      context: context,
      backgroundColor: AppColors.bgCard,
      showDragHandle: true,
      builder: (sheet) => ValueListenableBuilder<RemoteLayout>(
        valueListenable: RemoteLayout.current,
        builder: (_, lay, __) {
          final (icon, label) = button(b);
          final here = lay.blockOf(b);
          final row = here == null ? const <String>[] : lay.buttonsOf(here);
          final i = row.indexOf(b);
          return SafeArea(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(20, 0, 20, 16),
              child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
                Row(children: [
                  Icon(icon, color: AppColors.accent),
                  const Gap(10),
                  Expanded(
                    child: Text(label,
                        style: TextStyle(fontSize: 16, fontWeight: FontWeight.w700, color: AppColors.fg)),
                  ),
                ]),
                const Gap(14),
                Row(children: [
                  Expanded(
                    child: OutlinedButton.icon(
                      onPressed: i > 0 ? () => RemoteLayout.set(lay.shifted(b, -1)) : null,
                      icon: const Icon(Icons.arrow_back_rounded, size: 18),
                      label: Text(tr('Влево')),
                    ),
                  ),
                  const Gap(10),
                  Expanded(
                    child: OutlinedButton.icon(
                      onPressed: i >= 0 && i < row.length - 1 ? () => RemoteLayout.set(lay.shifted(b, 1)) : null,
                      icon: const Icon(Icons.arrow_forward_rounded, size: 18),
                      label: Text(tr('Вправо')),
                    ),
                  ),
                ]),
                const Gap(18),
                Text(tr('Перенести в блок'), style: TextStyle(fontSize: 12.5, color: AppColors.fgMid)),
                const Gap(8),
                for (final block in RemoteLayout.buttonBlocks)
                  if (block != here)
                    Padding(
                      padding: const EdgeInsets.only(bottom: 8),
                      child: Material(
                        color: AppColors.bg,
                        borderRadius: BorderRadius.circular(12),
                        child: InkWell(
                          borderRadius: BorderRadius.circular(12),
                          onTap: () {
                            RemoteLayout.set(lay.sentTo(b, block));
                            setState(() => _open = block);
                            Navigator.of(sheet).pop();
                          },
                          child: Padding(
                            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 13),
                            child: Row(children: [
                              Expanded(child: _icons(lay, block, shown: true)),
                              Icon(Icons.chevron_right_rounded, color: AppColors.fgMid),
                            ]),
                          ),
                        ),
                      ),
                    ),
              ]),
            ),
          );
        },
      ),
    );
  }
}
