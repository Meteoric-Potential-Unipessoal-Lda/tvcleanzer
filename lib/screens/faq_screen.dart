import 'package:flutter/material.dart';
import 'package:gap/gap.dart';

import '../state/pro.dart' show kIsProBuild;
import '../l10n/l10n.dart';
import '../theme/app_theme.dart';

/// One question with its answer (both through [tr]).
class FaqItem {
  /// The Russian source strings: the helper (Assistant) searches every language's translation.
  final String ruQ, ruA;
  /// A tab of the app the answer is about (0 Очистка … 4 Пульт): «Открыть» in the helper.
  final int? tab;
  /// 1.3.350: what the helper can do itself for this answer («Сделать за меня»): see
  /// AssistantScreen._act. Kept to safe, undoable steps.
  final String? act;
  const FaqItem(this.ruQ, this.ruA, {this.tab, this.act});
  /// What the helper knows it by (kb.py).
  String get id => ruQ;
  String qIn(String lang) => trIn(lang, ruQ);
  String aIn(String lang) => trIn(lang, ruA);
  String get q => tr(ruQ);
  String get a => tr(ruA);
}

/// 1.3.351: a setting or a screen the helper can point to (helper_kb.dart). The answer is put
/// together from labels the app already shows: always translated, never a button that is not there.
class HelpItem extends FaqItem {
  @override
  final String id;
  /// The way in the phone app, and on the TV after the gear.
  final List<String> path, tv;
  final String hint;
  /// What the helper can set itself.
  final HelpSet? set;
  const HelpItem(this.id, {this.path = const [], this.tv = const [], this.hint = '', super.tab, super.act, this.set}) : super('', '');

  @override
  String qIn(String lang) => trIn(lang, path.isNotEmpty ? path.last : tv.last);
  @override
  String aIn(String lang) {
    String way(List<String> p) => p.map((s) => trIn(lang, s)).join(' → ');
    return [
      if (hint.isNotEmpty) trIn(lang, hint),
      if (path.isNotEmpty) trIn(lang, 'В приложении: {0}', [way(path)]),
      if (tv.isNotEmpty) trIn(lang, 'На телевизоре: ⚙ → {0}', [way(tv)]),
    ].join('\n\n');
  }

  @override
  String get q => qIn(appLanguage);
  @override
  String get a => aIn(appLanguage);
}

/// A launcher setting: the extra of ConfigReceiver ([type] ez | ei), from which launcher, its choices.
class HelpSet {
  final String type, key;
  final int need;
  final List<(int, String)> values;
  const HelpSet(this.type, this.key, this.need, this.values);
}

class FaqSection {
  final String title;
  final IconData icon;
  final List<FaqItem> items;
  const FaqSection(this.title, this.icon, this.items);
}

/// The questions people ask most in the chat and in store reviews, with the answers that
/// worked for them. The same facts as Volodka's knowledge base (claude/volodka/knowledge):
/// change both together.
List<FaqSection> faqSections() => [
      FaqSection(tr('Подключение'), Icons.wifi_rounded, [
        FaqItem('Приложение не находит телевизор',
            'Телефон и телевизор должны быть в одной сети Wi‑Fi: не гостевой, а если у роутера две сети (2,4 и 5 ГГц) — подключите оба к одной. Выключите VPN на телефоне. На ТВ должна быть включена отладка (кнопка «Как включить отладку на моём ТВ?»). Можно ввести IP телевизора вручную: он есть в настройках сети на ТВ.', tab: 0, act: 'scan'),
        FaqItem('Телевизор спрашивает «Разрешить отладку?»',
            'Это TVCleanzer. Отметьте «Всегда разрешать с этого компьютера» и нажмите «ОК» — тогда вопрос больше не появится.'),
        FaqItem('TCL не подключается',
            'В «Для разработчиков» включите не только «Отладку по USB», но и «Заводская разблокировка», затем снова нажмите поиск в TVCleanzer.'),
        FaqItem('Китайский Xiaomi подключался, а после перезагрузки — нет',
            'На китайских прошивках отладка по сети выключается при каждой перезагрузке. Включите её снова: Настройки → 账号与安全 (Аккаунт и безопасность) → ADB调试. Если пункта нет — «О телевизоре», 7 раз нажмите ОК на «Модель».'),
        FaqItem('Samsung, LG, Hisense, Huawei — почему не работает?',
            'Это не Android: Samsung — Tizen, LG — webOS, Hisense — VIDAA, Huawei Vision — HarmonyOS. Отладки по ADB там нет. TVCleanzer работает с Android TV, Google TV, Яндекс ТВ, Салют ТВ, приставками и проекторами на Android.'),
      ]),
      FaqSection(tr('Очистка и возврат'), Icons.cleaning_services_rounded, [
        FaqItem('Что безопасно убирать?',
            '«Рекомендуем убрать» — реклама, обновлялки и сборщики данных, проверенные по спискам для разных моделей. «На ваше усмотрение» — функции вроде голоса и трансляции: отмечайте, только если не пользуетесь. Систему, входы HDMI, пульт и главный экран TVCleanzer не трогает.'),
        FaqItem('После очистки что-то перестало работать',
            'Ничего не удаляется навсегда. Откройте «Историю» и нажмите «Вернуть» у нужной очистки или «Вернуть всё скрытое», потом перезагрузите телевизор. Если приложение выключил сам телевизор, появится кнопка «Открыть» — на ТВ откроется его страница, там нажмите «Включить».', tab: 3),
        FaqItem('Телевизор сам выключается или гаснет во время фильма',
            'Это таймер экрана: через сколько-то минут без пульта экран гаснет, а если заставки нет — телевизор выключается. Видео-приложения обычно этого не допускают, но IPTV-плееры и браузер — допускают. «⋮» у телевизора → «Экран и сон» → поставьте 2–4 часа.'),
        FaqItem('Перестал работать VPN',
            'VPN — ваш выбор, TVCleanzer его не запрещает. Верните скрытое через «Историю» и перезагрузите ТВ; если не помогло — переустановите VPN-приложение. Пока телефон подключается к ТВ, VPN на телефоне лучше выключить.'),
        FaqItem('Китайский Xiaomi завис на логотипе',
            'Выньте вилку, зажмите на пульте ОК и «Назад» и вставьте вилку — откроется меню восстановления. Выберите «Reboot», а если не помогло — «Wipe user data» (сбросит настройки). На китайских прошивках TVCleanzer больше не трогает приложения Xiaomi.'),
        FaqItem('Флешка не видна, пока включена отладка',
            'Так устроены некоторые прошивки (например, Xiaomi MOOQ1): пока включена отладка, порт USB занят ею. Когда закончите, нажмите «⋮» у телевизора → «Выключить отладку на ТВ» — флешка появится.'),
        FaqItem('Поиск печатает иероглифы, меню на чужом языке',
            '«⋮» у телевизора → «Язык и клавиатура ТВ»: выберите клавиатуру с русским языком и язык системы. Если в прошивке нет русского перевода, надёжнее English.'),
      ]),
      FaqSection(tr('Возможности'), Icons.auto_awesome_rounded, [
        FaqItem('Как закинуть IPTV-плейлист или фильм без флешки?',
            'Вкладка «Apps» → «Отправить файл на ТВ» → «Выбрать файл». Файл появится на телевизоре в «Загрузки» → «TVCleanzer». Плейлист потом добавьте в IPTV-приложении: «Добавить плейлист» → «Файл».'),
        FaqItem('Как искать голосом?',
            '«Пульт» → микрофон в поле текста → скажите, что найти. Поиск откроется в приложении, которое сейчас на экране ТВ (YouTube, VK Видео…). Кнопка ➤ набирает текст в поле ввода на телевизоре.'),
        FaqItem('Как включить музыку в фоторамке?',
            'Вкладка «Лаунчер» → «Фоторамка» → «Добавить музыку». Музыка играет, пока на экране фоторамка, а без фото — под часы. Громкость — пультом телевизора.'),
        FaqItem('Как убрать приветствие, уменьшить часы или скрыть память?',
            'Вкладка «Лаунчер» → «Верхняя строка»: «Приветствие», «Размер», «Дата и погода», «Память». То же на телевизоре: шестерёнка → настройки лаунчера.'),
        FaqItem('Как сделать круглые значки?',
            'Вкладка «Лаунчер» → «Главный экран» → «Форма» → «Круглые». В «Авто» круглыми станут только значки в доке и «Витрине»; чтобы везде — в «Виде» выберите «Иконки». На телевизоре: шестерёнка → настройки лаунчера → «Форма».'),
        FaqItem('Что значат цвета значка сети?',
            'Зелёный — интернет есть, синий — работает VPN, оранжевый — сеть есть, а интернета нет (роутер, провайдер или VPN), красный — нет сети.'),
      ]),
      FaqSection(tr('Лаунчер'), Icons.dashboard_rounded, [
        FaqItem('Как обновить лаунчер на телевизоре?',
            'Обычно он обновляется сам: откройте TVCleanzer, когда на ТВ открыт наш лаунчер. Если на вкладке «Лаунчер» есть оранжевая кнопка «Обновить лаунчер на ТВ» — нажмите её. Настройки и избранное сохранятся.', tab: 1),
        FaqItem('«Домой» открывает не наш лаунчер',
            'Вкладка «Лаунчер» → «Сделать главным ещё раз». На Xiaomi, Google TV, Яндекс ТВ и Салют ТВ родной экран остаётся, а «Домой» к нам ведёт служба «TVCleanzer: кнопка Домой» — не выключайте её в специальных возможностях ТВ.', tab: 1, act: 'rebind'),
        FaqItem('Громкость при зажатии меняется по одному делению',
            'Обновите лаунчер. Затем на ТВ: шестерёнка → настройки лаунчера → «Громкость при зажатии» → «Как у телевизора».'),
        FaqItem('«ТВ» открывает не эфир',
            'В «Источниках» на главном экране удерживайте ОК на «ТВ» и выберите приложение эфира — обычно в названии есть TV, Live или «Эфир».'),
        FaqItem('Как переставить, скрыть или добавить в избранное?',
            'На ТВ удерживайте ОК на приложении: «Добавить в избранное», «Переместить» (стрелками, ОК — готово), «Скрыть с главного экрана». Скрытые возвращаются в настройках лаунчера → «Скрытые приложения».', tab: 1, act: 'launcherEdit'),
        FaqItem('Как вернуть родной главный экран?',
            'Вкладка «Лаунчер» → «Лаунчер на телевизоре» → «Вернуть стандартный лаунчер». Не удаляйте наш лаунчер в настройках ТВ: если родной экран был выключен, останется чёрный экран.', tab: 1),
      ]),
      // 1.3.349: the helper's answers on the launcher and the remote (also shown here)
      FaqSection(tr('Лаунчер и пульт'), Icons.dashboard_customize_rounded, [
        if (!kIsProBuild) FaqItem('Как показать праздники или время намаза?',
            'Вкладка «Лаунчер» → «Религии»: включите христианские или католические праздники или время намаза. Праздник появится над часами в этот день и накануне. На телевизоре: шестерёнка → «Религии».', tab: 1),
        if (!kIsProBuild) FaqItem('Как показать Экадаши?',
            'Вкладка «Лаунчер» → «Религии» → «Экадаши». Напоминание появится над часами в день поста и накануне. На телевизоре: шестерёнка → «Религии».', tab: 1, act: 'ekadashi'),
        FaqItem('Как сменить язык или часовой пояс телевизора?',
            'Вкладка «Apps» → «Язык и время телевизора». Там же сервер точного времени. Помогает на ТВ и проекторах, где в настройках этого нет. На некоторых ТВ язык меняется после перезагрузки.', tab: 2, act: 'tvSystem'),
        FaqItem('Как играть с телефона как с геймпадом?',
            'Вкладка «Пульт» → кнопка «Геймпад». Телефон станет джойстиком для эмуляторов и игр на ТВ; держите его горизонтально.', tab: 4, act: 'gamepad'),
        FaqItem('Как добавить ярлык папки или канала на главный экран?',
            'В приложении на телевизоре выберите «Добавить на домашний экран» — например, у папки в файловом менеджере. Ярлык встанет в избранное. Новые ярлыки Android 8+ работают, когда лаунчер TVCleanzer — главный экран ТВ. Удалить: удерживайте ОК на ярлыке → «Удалить ярлык».', tab: 1),
        FaqItem('Как поставить свою картинку на плитку приложения?',
            'Вкладка «Лаунчер» → «Настроить: избранное, детям, обои» → «Избранное» → значок картинки у приложения → «Выбрать фото». На телевизоре: удерживайте ОК на плитке → «Своя картинка». Там же можно вернуть стандартную.', tab: 1, act: 'launcherEdit'),
        FaqItem('Как выключить изображение, но оставить звук?',
            'Вкладка «Пульт» → кнопка «Выключить изображение»: экран станет чёрным, звук продолжит играть. Любая кнопка пульта возвращает картинку. Можно повесить на кнопку пульта: шестерёнка на ТВ → «Пульт и кнопки» → «Кнопки пульта».', tab: 4, act: 'blackout'),
        FaqItem('Как показать часы и погоду поверх приложений?',
            'На телевизоре: шестерёнка → «Верхняя строка» → «Часы поверх приложений». Часы с погодой встанут в угол поверх IPTV, YouTube и входов HDMI; на главном экране их нет.', tab: 1, act: 'clockOver'),
        if (!kIsProBuild) FaqItem('Как поставить свои обои или живые обои?',
            'Вкладка «Лаунчер» → «Настроить: избранное, детям, обои» → «Обои»: выберите фото или видео с телефона. На телевизоре: шестерёнка → «Обои и фоторамка» — фото с флешки или из памяти ТВ.', tab: 1, act: 'launcherEdit'),
        FaqItem('Как включить детский режим?',
            'Вкладка «Лаунчер» → «Настроить: избранное, детям, обои» → «Детям»: задайте PIN, выберите приложения для детей и включите режим. Время и лимиты — в группе «Детский режим». Выйти из режима можно только по PIN.', tab: 1, act: 'launcherEdit'),
        FaqItem('Как открыть приложение кнопкой пульта?',
            'На телевизоре: шестерёнка → «Пульт и кнопки» → «Кнопки пульта» → нажмите свободную кнопку пульта (Netflix, Prime Video и т. п.) и выберите приложение, вход HDMI, голос или «Выключить изображение».', tab: 1),
        FaqItem('Как сделать снимок экрана телевизора?',
            'Вкладка «Пульт» → кнопка «Снимок». Снимок откроется на телефоне: его можно сохранить в галерею или отправить.', tab: 4),
        FaqItem('Как поставить таймер сна?',
            'Вкладка «Пульт» → кнопка «Таймер сна»: выберите, через сколько минут выключить телевизор.', tab: 4, act: 'sleep'),
        FaqItem('Как узнать, что мешает лаунчеру?',
            'Кнопка «Помощь» на вкладке «Очистка» → «Диагностика». Она проверит службу «Домой», другие перехватчики кнопок и место на ТВ и предложит исправить в одно нажатие.', tab: 0, act: 'diagnose'),
        FaqItem('Как открывать приложение сразу при включении ТВ?',
            'Вкладка «Лаунчер» → «Настроить: избранное, детям, обои» → «Избранное» → «При включении ТВ открывать»: выберите приложение или вход HDMI. На телевизоре: удерживайте ОК на приложении → «Открывать при включении ТВ».', tab: 1, act: 'launcherEdit'),
      ]),
    ];

/// «Частые вопросы»: sections with expandable answers and a search over both.
class FaqScreen extends StatefulWidget {
  const FaqScreen({super.key});
  @override
  State<FaqScreen> createState() => _FaqScreenState();
}

class _FaqScreenState extends State<FaqScreen> {
  String _q = '';

  bool _hit(FaqItem i) {
    if (_q.isEmpty) return true;
    final q = _q.toLowerCase();
    return i.q.toLowerCase().contains(q) || i.a.toLowerCase().contains(q);
  }

  @override
  Widget build(BuildContext context) {
    final sections = faqSections();
    final shown = [
      for (final s in sections)
        if (s.items.any(_hit)) FaqSection(s.title, s.icon, s.items.where(_hit).toList()),
    ];
    return Scaffold(
      appBar: AppBar(title: Text(tr('Частые вопросы'))),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(16, 4, 16, 32),
        children: [
          TextField(
            decoration: InputDecoration(
              prefixIcon: const Icon(Icons.search_rounded),
              hintText: tr('Поиск по вопросам'),
              isDense: true,
              border: OutlineInputBorder(borderRadius: BorderRadius.circular(14)),
            ),
            onChanged: (v) => setState(() => _q = v.trim()),
          ),
          const Gap(12),
          if (shown.isEmpty)
            Padding(
              padding: const EdgeInsets.only(top: 24),
              child: Text(tr('Ничего не нашлось. Нажмите «?» вверху главного экрана и пришлите отчёт — разберёмся.'),
                  style: TextStyle(color: AppColors.fgMid, height: 1.4)),
            ),
          for (final s in shown) ...[
            Padding(
              padding: const EdgeInsets.only(top: 12, bottom: 4),
              child: Row(children: [
                Icon(s.icon, size: 18, color: AppColors.accent),
                const Gap(8),
                Text(s.title,
                    style: AppFonts.syne(fontSize: 16, fontWeight: FontWeight.w700, color: AppColors.fg)),
              ]),
            ),
            for (final i in s.items)
              Theme(
                data: Theme.of(context).copyWith(dividerColor: Colors.transparent),
                child: ExpansionTile(
                  key: PageStorageKey(i.q),
                  initiallyExpanded: _q.isNotEmpty,
                  tilePadding: EdgeInsets.zero,
                  childrenPadding: const EdgeInsets.only(bottom: 12),
                  iconColor: AppColors.fgMid,
                  collapsedIconColor: AppColors.fgMuted,
                  title: Text(i.q, style: TextStyle(color: AppColors.fg, fontSize: 14, fontWeight: FontWeight.w600)),
                  children: [
                    Align(
                      alignment: Alignment.centerLeft,
                      // 1.3.204: its own storage key. The answer's scroll offset (a double) was read
                      // back from the tile's slot, where ExpansionTile keeps its open/closed bool:
                      // every answer showed «Ошибка на экране» («type 'bool' is not a subtype of
                      // type 'double?'», 1.3.201)
                      child: SelectableText(i.a,
                          key: PageStorageKey('a:${i.q}'),
                          style: TextStyle(color: AppColors.fgMid, fontSize: 13.5, height: 1.5)),
                    ),
                  ],
                ),
              ),
          ],
        ],
      ),
    );
  }
}
