import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:gap/gap.dart';

import '../l10n/l10n.dart';
import '../services/tv_system.dart';
import '../state/current_tv.dart';
import '../theme/app_theme.dart';

/// 1.3.346: «Язык и время телевизора», see [TvSystem].
class TvSystemScreen extends ConsumerStatefulWidget {
  const TvSystemScreen({super.key});
  @override
  ConsumerState<TvSystemScreen> createState() => _TvSystemScreenState();
}

/// Languages by their own names: nothing to translate.
const _langs = <(String, String)>[
  ('ru-RU', 'Русский'), ('uk-UA', 'Українська'), ('be-BY', 'Беларуская'), ('kk-KZ', 'Қазақ тілі'),
  ('uz-UZ', 'Oʻzbekcha'), ('ky-KG', 'Кыргызча'), ('az-AZ', 'Azərbaycan'), ('hy-AM', 'Հայերեն'),
  ('ka-GE', 'ქართული'), ('en-US', 'English (US)'), ('en-GB', 'English (UK)'), ('de-DE', 'Deutsch'),
  ('fr-FR', 'Français'), ('es-ES', 'Español'), ('it-IT', 'Italiano'), ('pt-PT', 'Português'),
  ('pt-BR', 'Português (Brasil)'), ('pl-PL', 'Polski'), ('tr-TR', 'Türkçe'), ('ro-RO', 'Română'),
  ('cs-CZ', 'Čeština'), ('el-GR', 'Ελληνικά'), ('hu-HU', 'Magyar'), ('nl-NL', 'Nederlands'),
  ('sv-SE', 'Svenska'), ('zh-CN', '中文 (简体)'), ('ja-JP', '日本語'), ('ko-KR', '한국어'),
  ('hi-IN', 'हिन्दी'), ('id-ID', 'Bahasa Indonesia'), ('vi-VN', 'Tiếng Việt'), ('th-TH', 'ไทย'),
];

/// Zones as the TV names them, with the usual offset beside them.
const _zones = <(String, String)>[
  ('Europe/Kaliningrad', '+2'), ('Europe/Moscow', '+3'), ('Europe/Samara', '+4'), ('Asia/Yekaterinburg', '+5'),
  ('Asia/Omsk', '+6'), ('Asia/Novosibirsk', '+7'), ('Asia/Krasnoyarsk', '+7'), ('Asia/Irkutsk', '+8'),
  ('Asia/Yakutsk', '+9'), ('Asia/Vladivostok', '+10'), ('Asia/Magadan', '+11'), ('Asia/Kamchatka', '+12'),
  ('Europe/Kyiv', '+2'), ('Europe/Minsk', '+3'), ('Europe/Chisinau', '+2'), ('Asia/Almaty', '+5'),
  ('Asia/Tashkent', '+5'), ('Asia/Bishkek', '+6'), ('Asia/Dushanbe', '+5'), ('Asia/Baku', '+4'),
  ('Asia/Yerevan', '+4'), ('Asia/Tbilisi', '+4'), ('Europe/Riga', '+2'), ('Europe/Vilnius', '+2'),
  ('Europe/Tallinn', '+2'), ('Europe/Warsaw', '+1'), ('Europe/Berlin', '+1'), ('Europe/Prague', '+1'),
  ('Europe/Rome', '+1'), ('Europe/Madrid', '+1'), ('Europe/Paris', '+1'), ('Europe/Lisbon', '0'),
  ('Europe/London', '0'), ('Europe/Istanbul', '+3'), ('Asia/Dubai', '+4'), ('Asia/Shanghai', '+8'),
  ('America/New_York', '−5'), ('America/Chicago', '−6'), ('America/Los_Angeles', '−8'),
];

const _ntps = ['pool.ntp.org', 'time.google.com', 'ru.pool.ntp.org', 'time.cloudflare.com', 'ntp.ix.ru'];

String _zoneName(String id) => id.split('/').last.replaceAll('_', ' ');

class _TvSystemScreenState extends ConsumerState<TvSystemScreen> {
  TvSysState? _st;
  String? _error;
  String? _busy; // which part is being changed
  String? _note;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    try {
      final s = await TvSystem.read(tv);
      if (mounted) setState(() { _st = s; _error = null; });
    } catch (_) {
      if (mounted) setState(() => _error = tr('Телевизор не ответил. Проверьте, что он включён и в той же Wi-Fi сети.'));
    }
  }

  Future<void> _do(String part, Future<String?> Function() f, String done) async {
    setState(() { _busy = part; _note = null; });
    String? err;
    try {
      err = await f();
    } catch (_) {
      err = tr('нет связи');
    }
    if (!mounted) return;
    setState(() {
      _busy = null;
      _note = err == null ? tr('Готово: {0}', [done]) : tr('Телевизор не дал сменить: {0}', [err]);
    });
    await _load();
  }

  Future<String?> _pick(String title, List<(String, String)> items, String current) => showModalBottomSheet<String>(
        context: context,
        isScrollControlled: true,
        backgroundColor: AppColors.bgCard,
        shape: const RoundedRectangleBorder(borderRadius: BorderRadius.vertical(top: Radius.circular(24))),
        builder: (c) => SafeArea(
          child: ConstrainedBox(
            constraints: BoxConstraints(maxHeight: MediaQuery.of(c).size.height * .75),
            child: Column(mainAxisSize: MainAxisSize.min, children: [
              Padding(
                padding: const EdgeInsets.all(16),
                child: Text(title, style: TextStyle(fontSize: 16, fontWeight: FontWeight.w700, color: AppColors.fg)),
              ),
              Flexible(
                child: ListView(shrinkWrap: true, children: [
                  for (final it in items)
                    ListTile(
                      title: Text(it.$2),
                      subtitle: Text(it.$1, style: TextStyle(color: AppColors.fgMuted, fontSize: 12)),
                      trailing: it.$1 == current ? Icon(Icons.check_rounded, color: AppColors.accent) : null,
                      onTap: () => Navigator.pop(c, it.$1),
                    ),
                ]),
              ),
            ]),
          ),
        ),
      );

  Future<void> _pickNtp() async {
    final ctl = TextEditingController(text: _st?.ntp ?? '');
    final v = await showDialog<String>(
      context: context,
      builder: (c) => AlertDialog(
        title: Text(tr('Сервер времени')),
        content: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
          Wrap(spacing: 8, runSpacing: 8, children: [
            for (final n in _ntps) ActionChip(label: Text(n), onPressed: () => ctl.text = n),
          ]),
          const Gap(12),
          TextField(controller: ctl, decoration: InputDecoration(labelText: tr('Адрес сервера'))),
        ]),
        actions: [
          TextButton(onPressed: () => Navigator.pop(c), child: Text(tr('Отмена'))),
          FilledButton(onPressed: () => Navigator.pop(c, ctl.text.trim()), child: Text(tr('Применить'))),
        ],
      ),
    );
    if (v == null || !mounted) return;
    final tv = ref.read(currentTvProvider);
    if (tv == null) return;
    await _do('ntp', () => TvSystem.setNtp(tv, v), v.isEmpty ? tr('как в прошивке') : v);
  }

  Widget _row(IconData icon, String title, String value, String part, VoidCallback onTap) => Card(
        color: AppColors.bgCard,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16), side: BorderSide(color: AppColors.cardBd)),
        child: ListTile(
          leading: Icon(icon, color: AppColors.accent),
          title: Text(title, style: TextStyle(fontWeight: FontWeight.w600, color: AppColors.fg)),
          subtitle: Text(tr('Сейчас: {0}', [value.isEmpty ? '—' : value]), style: TextStyle(color: AppColors.fgMid)),
          trailing: _busy == part
              ? const SizedBox(width: 20, height: 20, child: CircularProgressIndicator(strokeWidth: 2))
              : Icon(Icons.chevron_right_rounded, color: AppColors.fgMuted),
          onTap: _busy != null || _st == null ? null : onTap,
        ),
      );

  @override
  Widget build(BuildContext context) {
    final tv = ref.watch(currentTvProvider);
    final s = _st;
    final langName = s == null ? '' : _langs.firstWhere((l) => l.$1 == s.locale, orElse: () => (s.locale, s.locale)).$2;
    return Scaffold(
      backgroundColor: AppColors.bg,
      appBar: AppBar(title: Text(tr('Язык и время телевизора'))),
      body: tv == null
          ? Center(child: Text(tr('Сначала подключите телевизор.'), style: TextStyle(color: AppColors.fgMid)))
          : RefreshIndicator(
              onRefresh: _load,
              child: ListView(padding: const EdgeInsets.all(16), children: [
                Text(tr('Для ТВ и проекторов, где язык и часовой пояс нельзя поменять в настройках.'),
                    style: TextStyle(fontSize: 13, height: 1.4, color: AppColors.fgMid)),
                const Gap(12),
                if (_error != null)
                  Text(_error!, style: TextStyle(color: AppColors.warn))
                else if (s == null)
                  const Padding(padding: EdgeInsets.all(24), child: Center(child: CircularProgressIndicator()))
                else ...[
                  _row(Icons.translate_rounded, tr('Язык системы'), langName, 'lang', () async {
                    final v = await _pick(tr('Язык системы'), _langs, s.locale);
                    if (v == null) return;
                    await _do('lang', () => TvSystem.setLocale(tv, v), _langs.firstWhere((l) => l.$1 == v).$2);
                  }),
                  _row(Icons.public_rounded, tr('Часовой пояс'), s.timeZone.isEmpty ? '' : '${_zoneName(s.timeZone)} (${s.timeZone})', 'tz',
                      () async {
                    final v = await _pick(tr('Часовой пояс'),
                        [for (final z in _zones) (z.$1, '${_zoneName(z.$1)}  UTC${z.$2 == '0' ? '' : z.$2}')], s.timeZone);
                    if (v == null) return;
                    await _do('tz', () => TvSystem.setTimeZone(tv, v), _zoneName(v));
                  }),
                  _row(Icons.schedule_rounded, tr('Сервер времени'), s.ntp.isEmpty ? tr('как в прошивке') : s.ntp, 'ntp', _pickNtp),
                  const Gap(8),
                  Text(tr('Время на ТВ: {0}', [s.now]), style: TextStyle(fontSize: 13, color: AppColors.fgMid)),
                  if (_note != null) ...[
                    const Gap(8),
                    Text(_note!, style: TextStyle(fontSize: 13, color: AppColors.fg)),
                  ],
                  const Gap(12),
                  Text(tr('Язык меняется сразу, на некоторых ТВ — после перезагрузки.'),
                      style: TextStyle(fontSize: 12, height: 1.4, color: AppColors.fgMuted)),
                ],
              ]),
            ),
    );
  }
}
