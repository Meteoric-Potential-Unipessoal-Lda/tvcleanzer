import 'package:flutter/material.dart';
import 'package:gap/gap.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../state/pro.dart' show kIsProBuild;
import '../l10n/l10n.dart';
import '../services/app_log.dart' show appVersion;
import '../theme/app_theme.dart';
import 'launcher_update_banner.dart' show rootTabRequest;

/// 1.3.307: «Что нового» — a card on the first tab after an update and a page behind «?».
/// The owner's idea (20.12.2026: «чтобы человек сразу понимал, что нового появилось»); a card
/// and not a window: nothing to close before the TV can be found.
///
/// A new version gets an entry only when there is something an owner would notice; a version
/// without one shows nothing. Texts are Russian keys of the common translations (tools/l10n).
class WhatsNewItem {
  final IconData icon;
  final String text;
  /// The tab «Открыть» leads to (null: nothing to open, a fix).
  final int? tab;
  /// 1.3.357: only for the app in Russian (the horoscope exists in Russian alone).
  final bool onlyRu;
  const WhatsNewItem(this.icon, this.text, {this.tab, this.onlyRu = false});
}

class WhatsNewEntry {
  /// The build number the entry came with (pubspec's «+N»): entries are compared by it.
  final int build;
  final String version;
  final String date;
  final List<WhatsNewItem> all;
  List<WhatsNewItem> get items =>
      appLanguage == 'ru' ? all : [for (final i in all) if (!i.onlyRu) i];
  /// The TV's launcher changed in this version: the card ends with «Обновить лаунчер».
  final String? launcher;
  const WhatsNewEntry(this.build, this.version, this.date, this.all, {this.launcher});
}

/// Newest first. At most three lines an entry: the card must not push the TV search down.
const whatsNewLog = kIsProBuild ? <WhatsNewEntry>[] : [
  WhatsNewEntry(411, '1.3.380', '02.01.2027', [
    WhatsNewItem(Icons.bedtime_rounded, 'Таймер сна: исправлен запуск, в том числе на NVIDIA Shield', tab: 3),
    WhatsNewItem(Icons.bolt_rounded, 'После обновления лаунчер быстрее принимает настройки с телефона', tab: 1),
  ], launcher: '3.38'),
  WhatsNewEntry(409, '1.3.378', '01.01.2027', [
    WhatsNewItem(Icons.push_pin_rounded, 'Надёжное закрепление лаунчера на китайских Xiaomi (PatchWall)', tab: 1),
    WhatsNewItem(Icons.bedtime_rounded, 'Таймер сна показывает, сколько осталось', tab: 3),
  ], launcher: '3.37'),
  WhatsNewEntry(405, '1.3.374', '01.01.2027', [
    WhatsNewItem(Icons.bedtime_rounded, 'Таймер сна показывает, сколько минут осталось до выключения', tab: 3),
  ]),
  WhatsNewEntry(404, '1.3.373', '31.12.2026', [
    WhatsNewItem(Icons.tv_off_rounded, 'Кнопка «Выключить изображение» видит, погашен ли экран телевизора', tab: 3),
    WhatsNewItem(Icons.star_rounded, 'Избранные приложения больше не пропадают с главного экрана', tab: 1),
  ], launcher: '3.34'),
  WhatsNewEntry(403, '1.3.372', '31.12.2026', [
    WhatsNewItem(Icons.home_rounded, '«Всегда главный экран»: после включения открывается лаунчер, а не канал или HDMI', tab: 1),
    WhatsNewItem(Icons.system_update_rounded, 'Лаунчер можно обновить прямо на телевизоре, без телефона и отладки', tab: 1),
    WhatsNewItem(Icons.wifi_tethering_rounded, 'Телевизор находится и тогда, когда интернет ему раздаёт телефон', tab: 0),
  ], launcher: '3.33'),
  WhatsNewEntry(402, '1.3.371', '30.12.2026', [
    WhatsNewItem(Icons.home_rounded, 'Лаунчер возвращается сам, если телевизор закрыл его после выключения', tab: 1),
    WhatsNewItem(Icons.videocam_rounded, 'Проекторы JMGO: «Домой» всегда открывает наш лаунчер, HDMI запускается с главного экрана', tab: 1),
    WhatsNewItem(Icons.settings_rounded, 'Fire TV: снова открывается полное меню настроек', tab: 1),
  ], launcher: '3.32'),
  WhatsNewEntry(396, '1.3.365', '30.12.2026', [
    WhatsNewItem(Icons.view_agenda_rounded, 'Настройки лаунчера разложены по блокам: заголовки заметнее, названия короче. «Язык» и «Лёгкий режим» теперь в «Системе».', tab: 1),
    WhatsNewItem(Icons.bluetooth_rounded, 'Включить Bluetooth на ТВ', tab: 0),
  ], launcher: '3.26'),
  WhatsNewEntry(395, '1.3.364', '29.12.2026', [
    WhatsNewItem(Icons.apps_rounded, 'Значок любого приложения рядом с Wi-Fi: всегда на месте, открывается одним нажатием.', tab: 1),
    WhatsNewItem(Icons.zoom_in_rounded, 'Увеличение при выборе', tab: 1),
    WhatsNewItem(Icons.mic_rounded, 'Помощнику можно задать вопрос голосом'),
  ], launcher: '3.25'),
  WhatsNewEntry(394, '1.3.363', '29.12.2026', [
    WhatsNewItem(Icons.settings_remote_rounded, 'Пульт в телефоне отвечает быстрее', tab: 4),
    WhatsNewItem(Icons.grid_view_rounded, 'Расстояние между приложениями: Обычное, Среднее, Плотное', tab: 1),
  ], launcher: '3.24'),
  WhatsNewEntry(390, '1.3.359', '28.12.2026', [
    WhatsNewItem(Icons.volume_up_rounded, 'Живые обои: звук больше не пропадает при смене видео', tab: 1),
    WhatsNewItem(Icons.slideshow_rounded, 'Не гасить экран после заставки', tab: 1),
  ], launcher: '3.23'),
  WhatsNewEntry(389, '1.3.358', '27.12.2026', [
    WhatsNewItem(Icons.grid_view_rounded, 'Приложения на главном экране: можно поставить плотнее и сортировать по использованию', tab: 1),
    WhatsNewItem(Icons.highlight_alt_rounded, 'Лёгкий режим: работают все виды подсветки выбора', tab: 1),
    WhatsNewItem(Icons.memory_rounded, 'Освобождение памяти по «Домой» не мешает только что открытому приложению', tab: 1),
  ], launcher: '3.22'),
  WhatsNewEntry(388, '1.3.357', '27.12.2026', [
    WhatsNewItem(Icons.nights_stay_rounded, 'Гороскоп на главном экране телевизора: выберите знаки и темы', tab: 1, onlyRu: true),
    WhatsNewItem(Icons.playlist_remove_rounded, 'Продолжить просмотр: лишние приложения можно убрать из ряда насовсем', tab: 1),
  ], launcher: '3.21'),
  WhatsNewEntry(387, '1.3.356', '27.12.2026', [
    WhatsNewItem(Icons.movie_filter_rounded, 'Живые обои сменяются через плавное затемнение, без искажений', tab: 1),
    WhatsNewItem(Icons.music_note_rounded, 'Обои со звуком замолкают, пока играет другое приложение', tab: 1),
    WhatsNewItem(Icons.photo_rounded, 'Заставка: фото без тёмной полосы внизу', tab: 1),
  ], launcher: '3.20'),
  WhatsNewEntry(385, '1.3.354', '27.12.2026', [
    WhatsNewItem(Icons.schedule_rounded, 'Стеклянные цифры часов: контур без лишних линий внутри', tab: 1),
    WhatsNewItem(Icons.video_library_rounded, 'Живые обои: до 30 видео, с телефона можно выбрать сразу несколько', tab: 1),
    WhatsNewItem(Icons.add_photo_alternate_rounded, 'Своя картинка для любого приложения, не только из избранного', tab: 1),
  ], launcher: '3.18'),
  WhatsNewEntry(384, '1.3.353', '27.12.2026', [
    WhatsNewItem(Icons.tune_rounded, 'Настройки лаунчера в телефоне: те же разделы и названия, что на телевизоре', tab: 1),
    WhatsNewItem(Icons.translate_rounded, 'Язык лаунчера и исключения для часов поверх приложений теперь и с телефона', tab: 1),
    WhatsNewItem(Icons.auto_stories_rounded, 'Религии: отдельный раздел в настройках на телевизоре', tab: 1),
  ], launcher: '3.17'),
  WhatsNewEntry(383, '1.3.352', '27.12.2026', [
    WhatsNewItem(Icons.bedtime_rounded, 'Китайские Xiaomi: лаунчер остаётся главным и после режима ожидания', tab: 1),
    WhatsNewItem(Icons.visibility_rounded, 'Скрытые приложения можно вернуть с телефона', tab: 1),
    WhatsNewItem(Icons.mouse_rounded, 'Аэромышь прокручивает экран лаунчера у края', tab: 1),
  ], launcher: '3.16'),
  WhatsNewEntry(382, '1.3.351', '26.12.2026', [
    WhatsNewItem(Icons.psychology_rounded, 'Помощник понимает вопросы своими словами и сам меняет настройки', tab: 0),
    WhatsNewItem(Icons.celebration_rounded, 'Отсчёт до Нового года', tab: 1),
  ], launcher: '3.15'),
  WhatsNewEntry(381, '1.3.350', '26.12.2026', [
    WhatsNewItem(Icons.auto_fix_high_rounded, 'Помощник сам включает функции: кнопка «Сделать за меня»', tab: 0),
    WhatsNewItem(Icons.auto_stories_rounded, 'Религии: Экадаши и время намаза Дагестана', tab: 1),
    WhatsNewItem(Icons.schedule_rounded, 'Часы поверх приложений и цвет часов теперь настраиваются и с телефона', tab: 1),
  ], launcher: '3.14'),
  WhatsNewEntry(380, '1.3.349', '26.12.2026', [
    WhatsNewItem(Icons.support_agent_rounded, 'Ответы на вопросы о приложении, без интернета', tab: 0),
  ]),
  WhatsNewEntry(379, '1.3.348', '26.12.2026', [
    WhatsNewItem(Icons.add_photo_alternate_rounded, 'Ярлыки других приложений и своя картинка на любой плитке', tab: 1),
    WhatsNewItem(Icons.tv_off_rounded, 'Выключить изображение: экран чёрный, звук идёт', tab: 0),
  ], launcher: '3.12'),
  WhatsNewEntry(378, '1.3.347', '26.12.2026', [
    WhatsNewItem(Icons.auto_stories_rounded, 'Религии: христианские и католические праздники над часами', tab: 1),
    WhatsNewItem(Icons.translate_rounded, 'Язык системы, часовой пояс и сервер времени ТВ — с телефона', tab: 2),
    WhatsNewItem(Icons.power_settings_new_rounded, 'После включения ТВ открывается главный экран, а не тюнер', tab: 1),
  ], launcher: '3.11'),
  WhatsNewEntry(375, '1.3.344', '25.12.2026', [
    WhatsNewItem(Icons.celebration_rounded, 'Отсчёт до Нового года над часами лаунчера', tab: 1),
  ], launcher: '3.09'),
  WhatsNewEntry(374, '1.3.343', '25.12.2026', [
    WhatsNewItem(Icons.sports_esports_rounded, 'Геймпад в пульте: телефон как джойстик для эмуляторов на ТВ', tab: 0),
    WhatsNewItem(Icons.opacity_rounded, 'Панель настроек лаунчера можно сделать непрозрачной', tab: 1),
  ], launcher: '3.08'),
  WhatsNewEntry(372, '1.3.341', '25.12.2026', [
    WhatsNewItem(Icons.mosque_outlined, 'Время намаза: таблица Ингушетии (Назрань)', tab: 1),
  ], launcher: '3.07'),
  WhatsNewEntry(371, '1.3.340', '25.12.2026', [
    WhatsNewItem(Icons.home_rounded, 'Google TV на TCL: «Домой» открывает лаунчер и при плавной громкости', tab: 1),
  ], launcher: '3.06'),
  WhatsNewEntry(369, '1.3.338', '25.12.2026', [
    WhatsNewItem(Icons.home_rounded, 'Одно нажатие «Домой» больше не открывает недавние приложения на пультах TCL', tab: 1),
  ], launcher: '3.04'),
  WhatsNewEntry(368, '1.3.337', '25.12.2026', [
    WhatsNewItem(Icons.sd_storage_rounded, 'Исправлено ложное «мало места» на некоторых приставках'),
  ], launcher: '3.03'),
  WhatsNewEntry(367, '1.3.336', '25.12.2026', [
    WhatsNewItem(Icons.palette_rounded, 'Стиль иконок: единая подложка или цвет темы', tab: 1),
    WhatsNewItem(Icons.radar_rounded, 'Лаунчер сам замечает, что «Домой» перехватили, и подскажет, как исправить'),
    WhatsNewItem(Icons.mic_rounded, 'Google TV: голосовой поиск с пульта после надёжного закрепления'),
  ], launcher: '3.03'),
  WhatsNewEntry(366, '1.3.335', '25.12.2026', [
    WhatsNewItem(Icons.medical_services_rounded, 'Найдёт, что мешает лаунчеру, и исправит'),
    WhatsNewItem(Icons.build_circle_rounded, 'Исправления для Fire TV, Philips и китайских Xiaomi, кнопка «Открыть лаунчер на ТВ»', tab: 1),
  ], launcher: '3.02'),
  WhatsNewEntry(364, '1.3.333', '24.12.2026', [
    WhatsNewItem(Icons.wallpaper_rounded, 'Лаунчер: при затемнении обоев 0% видеообои и фото без тени, отчёт показывает входы телевизора', tab: 1),
  ], launcher: '3.00'),
  WhatsNewEntry(363, '1.3.332', '24.12.2026', [
    WhatsNewItem(Icons.schedule_rounded, 'Лаунчер: часы и погода строкой поверх приложений, цвет часов, значок флешки, «Удалить» на плитке', tab: 1),
    WhatsNewItem(Icons.restore_rounded, 'История: любое приложение можно вернуть отдельно'),
    WhatsNewItem(Icons.cleaning_services_rounded, '«Память телевизора»: можно очистить только кэш, вход и настройки останутся'),
  ], launcher: '2.99'),
  WhatsNewEntry(362, '1.3.331', '24.12.2026', [
    WhatsNewItem(Icons.open_with_rounded, 'Аэромышь: держите палец на панели мыши и водите телефоном, курсор следует за ним', tab: 3),
  ]),
  WhatsNewEntry(361, '1.3.330', '24.12.2026', [
    WhatsNewItem(Icons.video_library_rounded, 'Живые обои по кругу: добавьте несколько видео в «Лаунчер» → «Обои»', tab: 1),
    WhatsNewItem(Icons.history_rounded, 'История по телевизорам: фильтр сверху, если телевизоров несколько'),
    WhatsNewItem(Icons.power_settings_new_rounded, 'Лаунчер: в меню питания сразу выбрано «Выключить», заряд пульта у Bluetooth, в «Значках» видны оба значка сети', tab: 1),
  ], launcher: '2.98'),
  WhatsNewEntry(360, '1.3.329', '23.12.2026', [
    WhatsNewItem(Icons.home_rounded, 'Лаунчер предупредит, если «Домой» перестанет его открывать', tab: 1),
  ], launcher: '2.97'),
  WhatsNewEntry(359, '1.3.328', '23.12.2026', [
    WhatsNewItem(Icons.system_update_rounded, 'Обновление скачивается и ставится прямо из приложения'),
    WhatsNewItem(Icons.settings_remote_rounded, 'Лаунчер не мешает Xiaomi привязывать пульт, подсветка HDMI с сигналом', tab: 1),
    WhatsNewItem(Icons.ac_unit_rounded, '«Только украшения»: снег и гирлянда без оформления, живой фон заметнее', tab: 1),
  ], launcher: '2.96'),
  WhatsNewEntry(358, '1.3.327', '23.12.2026', [
    WhatsNewItem(Icons.mosque_outlined, 'Время намаза: таблица Чечни, как в мечетях Грозного', tab: 1),
    WhatsNewItem(Icons.tune_rounded, 'Громкость звука оформления, подсветка витрины, избранное во «Все приложения»', tab: 1),
    WhatsNewItem(Icons.power_settings_new_rounded, 'Кнопка «Выкл» пульта с телефона выключает и TCL'),
  ], launcher: '2.95'),
  WhatsNewEntry(357, '1.3.326', '23.12.2026', [
    WhatsNewItem(Icons.sd_storage_outlined, '«Память телевизора»: кто занимает место, с очисткой данных и удалением файлов'),
    WhatsNewItem(Icons.play_circle_outline_rounded, '«Продолжить просмотр» открывает каталог, из которого запущен фильм', tab: 1),
    WhatsNewItem(Icons.wb_cloudy_outlined, 'Описание погоды у часов можно скрыть', tab: 1),
  ], launcher: '2.94'),
  WhatsNewEntry(350, '1.3.320', '22.12.2026', [
    WhatsNewItem(Icons.timer_outlined, 'Детский режим: своё время в день для каждого приложения'),
    WhatsNewItem(Icons.blur_on_rounded, 'Стеклянные цифры часов и прозрачность стекла в процентах', tab: 1),
    WhatsNewItem(Icons.music_note_rounded, 'В «Диканьке» играет «Щедрик», а части оформления включаются и выключаются с телефона', tab: 1),
  ], launcher: '2.88'),
  WhatsNewEntry(346, '1.3.319', '21.12.2026', [
    WhatsNewItem(Icons.set_meal_rounded, 'Новое оформление «Аквариум»: рыбы плавают и разворачиваются как живые', tab: 1),
    WhatsNewItem(Icons.visibility_rounded, 'Новое оформление «Воин»: его красные глаза следят за выбранным приложением', tab: 1),
    WhatsNewItem(Icons.celebration_rounded, 'Оформление можно поставить поверх своих обоев, а снег, гирлянду и другие украшения отключать по одному', tab: 1),
  ], launcher: '2.87'),
  WhatsNewEntry(331, '1.3.307', '20.12.2026', [
    WhatsNewItem(Icons.settings_remote_rounded,
        'Пульт: яркость меняется сразу, кнопки громкости и каналов отзываются вибрацией', tab: 3),
    WhatsNewItem(Icons.speed_rounded, 'Ускорение не включает анимации, если вы их выключили'),
    WhatsNewItem(Icons.tv_rounded, 'Лаунчер: исправления громкости, кнопки «Домой» и плитки «ТВ»'),
  ], launcher: '2.73'),
];

class WhatsNew {
  static const _seenKey = 'whatsNewSeenBuild';

  /// What the card shows now (null: no card).
  static final card = ValueNotifier<WhatsNewEntry?>(null);

  /// Called once at start, before anything else writes settings. A first install has nothing
  /// to compare with: it is marked as having seen everything and gets no card.
  static Future<void> init() async {
    try {
      final p = await SharedPreferences.getInstance();
      if (whatsNewLog.isEmpty) return;
      final latest = whatsNewLog.first.build;
      var seen = p.getInt(_seenKey);
      if (seen == null) {
        if (p.getKeys().isEmpty) {
          await p.setInt(_seenKey, latest);
          return;
        }
        seen = 0;
      }
      card.value = pending(seen);
    } catch (_) {}
  }

  /// The entries newer than [seen], as one: the newest one's title, their lines together (three
  /// at most) — a person who skipped versions sees one card, not a row of them.
  static WhatsNewEntry? pending(int seen, [List<WhatsNewEntry> log = whatsNewLog]) {
    final fresh = [for (final e in log) if (e.build > seen) e];
    if (fresh.isEmpty) return null;
    if (fresh.length == 1) return fresh.first;
    String? launcher;
    for (final e in fresh) {
      launcher ??= e.launcher;
    }
    return WhatsNewEntry(fresh.first.build, fresh.first.version, fresh.first.date,
        [for (final e in fresh) ...e.items].take(3).toList(), launcher: launcher);
  }

  static Future<void> close() async {
    card.value = null;
    try {
      final p = await SharedPreferences.getInstance();
      if (whatsNewLog.isNotEmpty) await p.setInt(_seenKey, whatsNewLog.first.build);
    } catch (_) {}
  }
}

Widget _row(WhatsNewItem it, {bool compact = false, bool open = false}) => Padding(
      padding: EdgeInsets.only(top: compact ? 8 : 12),
      child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Padding(padding: const EdgeInsets.only(top: 1), child: Icon(it.icon, size: 18, color: AppColors.accent)),
        const Gap(10),
        Expanded(child: Text(tr(it.text), style: TextStyle(color: AppColors.fg, fontSize: 13.5, height: 1.35))),
        if (open && it.tab != null) ...[
          const Gap(8),
          InkWell(
            borderRadius: BorderRadius.circular(8),
            onTap: () => rootTabRequest.value = it.tab!,
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 2),
              child: Text(tr('Открыть'),
                  style: TextStyle(color: AppColors.accent, fontSize: 13, fontWeight: FontWeight.w700)),
            ),
          ),
        ],
      ]),
    );

/// The card: closed with ✕ until the next entry, «Все изменения» opens the page.
class WhatsNewCard extends StatelessWidget {
  final WhatsNewEntry entry;
  const WhatsNewCard({super.key, required this.entry});

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.fromLTRB(16, 12, 6, 10),
      decoration: BoxDecoration(
        color: AppColors.bgCard,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: AppColors.accent.withValues(alpha: .35)),
      ),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Row(children: [
          Icon(Icons.auto_awesome_rounded, size: 18, color: AppColors.accent),
          const Gap(8),
          Expanded(
            child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              // 1.3.372: a version with nothing to tell has no entry, and the last entry's number was taken
              // for the version installed (RODION: «обновил на 1.3.369, а показывает 1.3.365»)
              Text(entry.version == appVersion ? tr('Что нового в {0}', [entry.version]) : tr('Что нового'),
                  style: TextStyle(color: AppColors.fg, fontSize: 15.5, fontWeight: FontWeight.w700)),
              if (entry.version != appVersion)
                Text(tr('Установлена версия {0}', [appVersion]),
                    style: TextStyle(color: AppColors.fgMuted, fontSize: 12)),
            ]),
          ),
          IconButton(
            visualDensity: VisualDensity.compact,
            tooltip: MaterialLocalizations.of(context).closeButtonTooltip,
            icon: Icon(Icons.close_rounded, size: 20, color: AppColors.fgMid),
            onPressed: WhatsNew.close,
          ),
        ]),
        Padding(
          padding: const EdgeInsets.only(right: 10),
          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            for (final it in entry.items) _row(it, compact: true, open: true),
          ]),
        ),
        const Gap(10),
        Padding(
          padding: const EdgeInsets.only(right: 10),
          child: Wrap(
            alignment: WrapAlignment.spaceBetween,
            crossAxisAlignment: WrapCrossAlignment.center,
            spacing: 8,
            children: [
              if (entry.launcher != null)
                FilledButton.icon(
                  style: FilledButton.styleFrom(
                      padding: const EdgeInsets.symmetric(horizontal: 14), visualDensity: VisualDensity.compact),
                  onPressed: () => rootTabRequest.value = 1, // «Лаунчер»: its update button is there
                  icon: const Icon(Icons.tv_rounded, size: 17),
                  label: Text(tr('Обновить лаунчер на ТВ')),
                ),
              TextButton(
                style: TextButton.styleFrom(
                    padding: const EdgeInsets.symmetric(horizontal: 8), visualDensity: VisualDensity.compact),
                onPressed: () =>
                    Navigator.push(context, MaterialPageRoute(builder: (_) => const WhatsNewScreen())),
                child: Text(tr('Все изменения')),
              ),
            ],
          ),
        ),
      ]),
    );
  }
}

/// «?» → «Что нового»: the versions with something to tell, newest first.
class WhatsNewScreen extends StatelessWidget {
  const WhatsNewScreen({super.key});

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: Text(tr('Что нового'))),
      body: ListView(padding: const EdgeInsets.fromLTRB(16, 8, 16, 32), children: [
        for (final e in whatsNewLog) ...[
          Container(
            padding: const EdgeInsets.fromLTRB(16, 14, 16, 16),
            decoration: BoxDecoration(
              color: AppColors.bgCard,
              borderRadius: BorderRadius.circular(16),
              border: Border.all(color: AppColors.cardBd),
            ),
            child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Row(children: [
                Text(e.version, style: TextStyle(color: AppColors.fg, fontSize: 16, fontWeight: FontWeight.w700)),
                const Gap(10),
                Text(e.date, style: TextStyle(color: AppColors.fgMid, fontSize: 13)),
                const Spacer(),
                if (e.launcher != null)
                  Container(
                    padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                    decoration: BoxDecoration(color: AppColors.accentDim, borderRadius: BorderRadius.circular(8)),
                    child: Text('${tr('Лаунчер')} ${e.launcher}',
                        style: TextStyle(color: AppColors.accent, fontSize: 12, fontWeight: FontWeight.w600)),
                  ),
              ]),
              for (final it in e.items) _row(it),
            ]),
          ),
          const Gap(12),
        ],
      ]),
    );
  }
}
