import 'package:flutter/material.dart';

import '../l10n/l10n.dart';
import '../services/app_update.dart';
import '../theme/app_theme.dart';

/// 1.3.328: «Обновить» downloads the APK in the app and opens Android's installer
/// (january73, 4PDA), instead of sending the owner to the browser.
Future<void> runAppUpdate(BuildContext context, (String, String) u) async {
  final progress = ValueNotifier<double>(0);
  final messenger = ScaffoldMessenger.of(context);
  final nav = Navigator.of(context, rootNavigator: true);
  showDialog<void>(
    context: context,
    barrierDismissible: false,
    builder: (c) => AlertDialog(
      title: Text(tr('Вышла TVCleanzer {0}', [u.$1])),
      content: ValueListenableBuilder<double>(
        valueListenable: progress,
        builder: (c, v, _) => Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(tr('Скачиваю… {0}%', [(v * 100).round()]), style: TextStyle(color: AppColors.fgMid)),
          const SizedBox(height: 12),
          LinearProgressIndicator(value: v > 0 ? v : null, color: AppColors.accent),
        ]),
      ),
    ),
  );
  final r = await AppUpdate.install(u.$2, (v) => progress.value = v);
  if (nav.canPop()) nav.pop();
  progress.dispose();
  if (r == 'allow') {
    messenger.showSnackBar(SnackBar(
        duration: const Duration(seconds: 8),
        content: Text(tr('Разрешите установку из TVCleanzer и нажмите «Обновить» ещё раз'))));
  } else if (r == 'error') {
    messenger.showSnackBar(SnackBar(content: Text(tr('Не удалось обновить. Попробуйте ещё раз.'))));
  }
}
