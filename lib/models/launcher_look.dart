/// Fine settings of TVCleanzer Launcher on the TV (launcher 0.4+).
/// Values match Prefs.ANIM_* / Prefs.TILES_* in launcher/src.
class LauncherLook {
  /// 0 full, 1 soft, 2 off.
  final int anim;
  /// Focus ring in the skin's accent colour instead of white.
  final bool ringAccent;
  /// 0 compact (7 per row), 1 normal (6), 2 large (5).
  final int tiles;
  /// How much the own photo is darkened, percent 0–90.
  final int wallDim;
  /// 1.96: how dark the launcher's settings panel is over the home screen, 0 … 4.
  final int panelDim;
  /// 2.06: «Цветовая тема» — the owner's background / accent from LauncherPalette (-1 = the
  /// ready theme's) and the colour under the cursor (0 white, 1 accent, 2 light yellow, 3 light blue).
  final int themeBg;
  final int themeAccent;
  final int themeSel;
  /// Slowly drifting accent glow (skins without a photo).
  final bool ambient;
  final bool clock24;
  /// App names always under tiles (otherwise only on the focused one).
  final bool labels;
  /// HDMI/inputs row: 0 above favourites, 1 under all apps, 2 hidden (launcher 0.6+).
  final int inputs;
  /// Favourites: 0 one scrolling row, 4/5/6 a grid with that many per row (launcher 0.11+).
  final int favCols;
  /// Home screen look (launcher 0.7+): 0 tiles, 1 big clock with a dock, 2 «Витрина» (0.32+).
  final int style;
  /// Tile pictures (launcher 0.32+): 0 auto (icons in the dock and «Витрина», TV banners in
  /// the tiles), 1 the apps' own icons everywhere, 2 TV banners wherever an app has one,
  /// 3 small icons at their own size on the cards (launcher 0.48+).
  final int icons;
  /// «Витрина»: the focused app's name in large letters above the tiles (launcher 0.33+).
  final bool heroTitle;
  /// RAM pill on the TV home screen that frees memory when pressed (launcher 0.36+).
  final bool memPill;
  /// Only the gear up top, opening the TV's settings (hold: the launcher's) (launcher 0.49+).
  final bool cleanBar;
  /// Theme changes by itself (launcher 0.48+): 0 off, 1 every hour, 2 every day.
  final int skinAuto;
  /// Live background: seconds per drift, 0 = by the animation setting (launcher 0.48+).
  final int ambientSec;
  /// Clock style: 0 left, 1 centre.
  final int clockPos;
  /// Clock size, percent (60–180).
  final int clockSize;
  /// Clock font: 0 thin, 1 light, 2 regular, 3 condensed, 4 bold.
  final int clockFont;
  /// Weather on the home screen: city name ('' = off) and its coordinates.
  final String weatherCity;
  final double lat;
  final double lon;
  /// Tiles style: the app grid starts on the second screen (launcher 0.20+).
  final bool appsBelow;
  /// Top bar (launcher 0.61+): the «Добрый вечер» line, the clock's size (0 large, 1 medium,
  /// 2 small) and the date and weather on one line next to the clock.
  final bool greeting;
  final int barClock;
  final bool oneLine;
  /// Icon shape where the launcher draws icons (launcher 0.55+, settable from the phone 0.62+):
  /// 0 rounded squares, 1 circles. Small icons are always round, TV banners have no shape.
  final int iconShape;
  /// Bluetooth pill in the top bar: on/off, what is connected, OK switches it (launcher 0.63+).
  final bool btPill;
  /// Top bar (launcher 0.68+): 0 words, 1 round icons, 2 small icons in the corner (default).
  final int barStyle;
  /// One row of favourites (tiles home, 0.68+): 0 full width, 1 as wide as its tiles on the
  /// left (default), 2 in the middle.
  final int favAlign;
  /// Glass under the clock, date and weather (launcher 0.68+).
  final bool clockGlass;
  /// Every glass on the home screen: 0 light, 1 transparent, 2 dark (launcher 0.72+; before
  /// that only the favourites shelf, TV-side only).
  final int shelf;
  /// No names under the home screen's icons (launcher 0.83+): the dock gets lower.
  final bool noLabels;
  /// No frame round the selected app, it only grows (launcher 0.89+).
  final bool ringOff;
  /// A soft halo in the app's colour round the selected app (launcher 0.92+).
  final bool ringGlow;

  /// launcher 1.23: «Точка» — a blue dot beside the selected app
  final bool ringDot;
  /// The memory numbers beside the memory icon while it is selected (launcher 0.99+).
  final bool memLabel;

  /// launcher 1.22: clock, date and weather on the home screen
  final bool showClock;

  /// launcher 1.38: the weather block's date bold or thin
  final bool dateBold;

  /// launcher 1.41: the city's name beside the weather
  final bool showCity;

  /// launcher 2.94: the sky's word («пасмурно») beside the temperature
  final bool showSky;

  /// launcher 1.42: a power button in the top corner
  final bool powerIcon;

  /// launcher 1.46 «Дополнительно»: the remote's charge by the Bluetooth icon, the «Сейчас
  /// играет» card, rain / snow / fog over the wallpaper.
  final bool btBattery;
  final bool nowPlaying;
  final bool weatherFx;

  /// launcher 2.31 «Продолжить просмотр»: the row of what was left unfinished (1.3.282: off by default),
  /// where it stands (0 above the favourites, 1 below), picture-only cards.
  final bool watchRow;
  final int watchPos;
  final bool watchCompact;
  /// launcher 2.33: how many cards — 0 Авто (by the TV's size), else 3–5.
  final int watchMax;
  /// launcher 2.39: the kids' time — minutes a day (0: none), bedtime from / to (minutes after
  /// midnight, from -1: none), warn minutes before the end (0: no).
  final int kidsLimit;
  final int kidsBedFrom;
  final int kidsBedTo;
  final int kidsWarn;

  /// launcher 1.46: ⚙ and ⋯ in the clock home's dock (off: in the top right corner).
  final bool dockButtons;
  /// launcher 0.25 (phone 1.3.259): with [appsBelow], the favourites sit at the bottom of the
  /// first screen, over the photo («На втором экране, избранное внизу»).
  final bool favBottom;
  /// 2.08: «Время намаза» — the column beside the big clock, a plate and a sound at each prayer.
  /// method: 0 MWL, 1 Egypt, 2 Umm al-Qura, 3 ISNA, 4 Karachi; sound: 0 none, 1 signal, 2 own azan;
  /// bells: bits by prayer (0 Fajr, 2 Dhuhr, 3 Asr, 4 Maghrib, 5 Isha); fix: minutes added to all.
  final bool prayerOn;
  /// 1.3.346 (launcher 3.10): «Религии» — the Christian (Orthodox) and the Catholic holidays
  /// over the clock, «Сегодня: …» / «Завтра: …».
  final bool holOrth;
  final bool holCath;
  final int prayerMethod;
  final bool prayerHanafi;
  final bool prayerSunrise;
  final int prayerSound;
  final int prayerBells;
  final int prayerFix;
  /// launcher 2.23: minutes per time, «f,s,d,a,m,i» (Fajr, sunrise, Zuhr, Asr, Maghrib, Isha).
  final String prayerAdj;
  /// launcher 2.11: the column's ground 0 glass, 1…5 black 20…95 %; size 0…4 = 80…160 %;
  /// shift −6…6 steps of 16 dp (− up).
  final int prayerBg;
  final int prayerSize;
  final int prayerShift;
  /// launcher 2.20: round icons up top 46 dp, and on the clock's line instead of above it.
  final bool topBig;
  final bool topLevel;

  const LauncherLook({
    this.anim = 0,
    this.ringAccent = false,
    this.tiles = 1,
    this.wallDim = 40,
    this.panelDim = 2,
    this.themeBg = -1,
    this.themeAccent = -1,
    this.themeSel = 0,
    this.ambient = true,
    this.clock24 = true,
    this.labels = false,
    this.inputs = 0,
    this.favCols = 0,
    this.style = 0,
    this.clockPos = 1,
    this.clockSize = 100,
    this.clockFont = 0,
    this.weatherCity = '',
    this.lat = 0,
    this.lon = 0,
    this.appsBelow = false,
    this.icons = 0,
    this.heroTitle = true,
    this.memPill = true,
    this.cleanBar = false,
    this.skinAuto = 0,
    this.ambientSec = 0,
    this.greeting = true,
    this.barClock = 0,
    this.oneLine = false,
    this.iconShape = 0,
    this.btPill = true,
    this.barStyle = 2,
    this.favAlign = 1,
    this.clockGlass = false,
    this.shelf = 0,
    this.noLabels = false,
    this.ringOff = false,
    this.ringGlow = false,
    this.ringDot = false,
    this.memLabel = true,
    this.showClock = true,
    this.dateBold = true,
    this.showCity = true,
    this.showSky = true,
    this.powerIcon = false,
    this.btBattery = false,
    this.nowPlaying = false,
    this.weatherFx = false,
    this.watchRow = false,
    this.watchPos = 0,
    this.watchCompact = false,
    this.watchMax = 0,
    this.kidsLimit = 0,
    this.kidsBedFrom = -1,
    this.kidsBedTo = 420,
    this.kidsWarn = 5,
    this.dockButtons = true,
    this.favBottom = false,
    this.prayerOn = false,
    this.holOrth = false,
    this.holCath = false,
    this.prayerMethod = 0,
    this.prayerHanafi = false,
    this.prayerSunrise = true,
    this.prayerSound = 1,
    this.prayerBells = 61,
    this.prayerFix = 0,
    this.prayerAdj = '0,0,0,0,0,0',
    this.prayerBg = 3,
    this.prayerSize = 1,
    this.prayerShift = 0,
    this.topBig = false,
    this.topLevel = false,
  });

  LauncherLook copyWith({int? anim, bool? ringAccent, int? tiles, int? wallDim, int? panelDim, int? themeBg, int? themeAccent, int? themeSel,
          bool? ambient, bool? clock24, bool? labels, int? inputs, int? favCols, int? style, int? clockPos,
          int? clockSize, int? clockFont, String? weatherCity, double? lat, double? lon, bool? appsBelow, int? icons, bool? heroTitle, bool? memPill, bool? cleanBar, int? skinAuto, int? ambientSec,
          bool? greeting, int? barClock, bool? oneLine, int? iconShape, bool? btPill,
          int? barStyle, int? favAlign, bool? clockGlass, int? shelf, bool? noLabels, bool? ringOff, bool? ringGlow, bool? ringDot, bool? memLabel, bool? showClock, bool? dateBold, bool? showCity, bool? showSky, bool? powerIcon, bool? btBattery, bool? nowPlaying, bool? weatherFx, bool? watchRow, int? watchPos, bool? watchCompact, int? watchMax, int? kidsLimit, int? kidsBedFrom, int? kidsBedTo, int? kidsWarn, bool? dockButtons, bool? favBottom,
          bool? prayerOn, bool? holOrth, bool? holCath, int? prayerMethod, bool? prayerHanafi, bool? prayerSunrise, int? prayerSound, int? prayerBells, int? prayerFix, String? prayerAdj, int? prayerBg, int? prayerSize, int? prayerShift, bool? topBig, bool? topLevel}) =>
      LauncherLook(
        anim: anim ?? this.anim,
        ringAccent: ringAccent ?? this.ringAccent,
        tiles: tiles ?? this.tiles,
        wallDim: wallDim ?? this.wallDim,
        panelDim: panelDim ?? this.panelDim,
        themeBg: themeBg ?? this.themeBg,
        themeAccent: themeAccent ?? this.themeAccent,
        themeSel: themeSel ?? this.themeSel,
        ambient: ambient ?? this.ambient,
        clock24: clock24 ?? this.clock24,
        labels: labels ?? this.labels,
        inputs: inputs ?? this.inputs,
        favCols: favCols ?? this.favCols,
        style: style ?? this.style,
        clockPos: clockPos ?? this.clockPos,
        clockSize: clockSize ?? this.clockSize,
        clockFont: clockFont ?? this.clockFont,
        weatherCity: weatherCity ?? this.weatherCity,
        lat: lat ?? this.lat,
        lon: lon ?? this.lon,
        appsBelow: appsBelow ?? this.appsBelow,
        icons: icons ?? this.icons,
        heroTitle: heroTitle ?? this.heroTitle,
        memPill: memPill ?? this.memPill,
        cleanBar: cleanBar ?? this.cleanBar,
        skinAuto: skinAuto ?? this.skinAuto,
        ambientSec: ambientSec ?? this.ambientSec,
        greeting: greeting ?? this.greeting,
        barClock: barClock ?? this.barClock,
        oneLine: oneLine ?? this.oneLine,
        iconShape: iconShape ?? this.iconShape,
        btPill: btPill ?? this.btPill,
        barStyle: barStyle ?? this.barStyle,
        favAlign: favAlign ?? this.favAlign,
        clockGlass: clockGlass ?? this.clockGlass,
        shelf: shelf ?? this.shelf,
        noLabels: noLabels ?? this.noLabels,
        ringOff: ringOff ?? this.ringOff,
        ringGlow: ringGlow ?? this.ringGlow,
        ringDot: ringDot ?? this.ringDot,
        memLabel: memLabel ?? this.memLabel,
        showClock: showClock ?? this.showClock,
        dateBold: dateBold ?? this.dateBold,
        showCity: showCity ?? this.showCity,
        showSky: showSky ?? this.showSky,
        powerIcon: powerIcon ?? this.powerIcon,
        btBattery: btBattery ?? this.btBattery,
        nowPlaying: nowPlaying ?? this.nowPlaying,
        weatherFx: weatherFx ?? this.weatherFx,
        watchRow: watchRow ?? this.watchRow,
        watchPos: watchPos ?? this.watchPos,
        watchCompact: watchCompact ?? this.watchCompact,
        watchMax: watchMax ?? this.watchMax,
        kidsLimit: kidsLimit ?? this.kidsLimit,
        kidsBedFrom: kidsBedFrom ?? this.kidsBedFrom,
        kidsBedTo: kidsBedTo ?? this.kidsBedTo,
        kidsWarn: kidsWarn ?? this.kidsWarn,
        dockButtons: dockButtons ?? this.dockButtons,
        favBottom: favBottom ?? this.favBottom,
        prayerOn: prayerOn ?? this.prayerOn,
        holOrth: holOrth ?? this.holOrth,
        holCath: holCath ?? this.holCath,
        prayerMethod: prayerMethod ?? this.prayerMethod,
        prayerHanafi: prayerHanafi ?? this.prayerHanafi,
        prayerSunrise: prayerSunrise ?? this.prayerSunrise,
        prayerSound: prayerSound ?? this.prayerSound,
        prayerBells: prayerBells ?? this.prayerBells,
        prayerFix: prayerFix ?? this.prayerFix,
        prayerAdj: prayerAdj ?? this.prayerAdj,
        prayerBg: prayerBg ?? this.prayerBg,
        prayerSize: prayerSize ?? this.prayerSize,
        prayerShift: prayerShift ?? this.prayerShift,
        topBig: topBig ?? this.topBig,
        topLevel: topLevel ?? this.topLevel,
      );

  /// Extras for `am broadcast … com.tvcleanzer.launcher.APPLY`.
  String get extras => '--ei anim $anim --ez ringAccent $ringAccent --ei tiles $tiles '
      '--ei wallDim $wallDim --ei panelDim $panelDim --ei themeBg $themeBg --ei themeAccent $themeAccent --ei themeSel $themeSel --ez ambient $ambient --ez clock24 $clock24 --ez labels $labels '
      '--ei inputs $inputs --ei favCols $favCols --ei style $style --ei clockPos $clockPos --ei clockSize $clockSize '
      '--ei clockFont $clockFont --ez appsBelow $appsBelow --ei icons $icons --ez heroTitle $heroTitle --ez memPill $memPill --ez cleanBar $cleanBar --ei skinAuto $skinAuto --ei ambientSec $ambientSec --ez greeting $greeting --ei barClock $barClock --ez oneLine $oneLine --ei iconShape $iconShape --ez btPill $btPill --ei barStyle $barStyle --ei favAlign $favAlign --ez clockGlass $clockGlass --ei shelf $shelf --ez noLabels $noLabels --ez ringOff $ringOff --ez ringGlow $ringGlow --ez ringDot $ringDot --ez memLabel $memLabel --ez showClock $showClock --ez dateBold $dateBold --ez showCity $showCity --ez showSky $showSky --ez powerIcon $powerIcon --ez btBattery $btBattery --ez nowPlaying $nowPlaying --ez weatherFx $weatherFx --ez watchRow $watchRow --ei watchPos $watchPos --ez watchCompact $watchCompact --ei watchMax $watchMax --ei kidsLimit $kidsLimit --ei kidsBedFrom $kidsBedFrom --ei kidsBedTo $kidsBedTo --ei kidsWarn $kidsWarn --ez dockButtons $dockButtons --ez favBottom $favBottom '
      '--ez prayerOn $prayerOn --ez holOrth $holOrth --ez holCath $holCath --ei prayerMethod $prayerMethod --ez prayerHanafi $prayerHanafi --ez prayerSunrise $prayerSunrise '
      '--ei prayerSound $prayerSound --ei prayerBells $prayerBells --ei prayerFix $prayerFix --es prayerAdj $prayerAdj --ei prayerBg $prayerBg --ei prayerSize $prayerSize --ei prayerShift $prayerShift --ez topBig $topBig --ez topLevel $topLevel --es weatherCity ${_q(weatherCity)}'
      '${weatherCity.isEmpty ? '' : ' --ef lat ${lat.toStringAsFixed(4)} --ef lon ${lon.toStringAsFixed(4)}'}';

  /// 1.3.236: only what changed since [old]. Sending everything put the phone's stale values
  /// back on the TV — «Время намаза» switched on in the TV's own settings went off again as soon
  /// as anything was changed on the phone (a tester). The city and its coordinates go together.
  String extrasSince(LauncherLook old) {
    Map<String, String> parts(String e) {
      final m = <String, String>{};
      for (final x in RegExp(r"--e[iszf] (\S+) ('(?:[^']|'\\'')*'|\S+)").allMatches(e)) {
        m[x.group(1)!] = x.group(0)!;
      }
      return m;
    }
    final now = parts(extras), was = parts(old.extras);
    final changed = <String>[];
    now.forEach((k, v) {
      if (was[k] != v) changed.add(v);
    });
    if (now['weatherCity'] != was['weatherCity'] || now['lat'] != was['lat'] || now['lon'] != was['lon']) {
      for (final k in ['weatherCity', 'lat', 'lon']) {
        final v = now[k];
        if (v != null && !changed.contains(v)) changed.add(v);
      }
    }
    return changed.join(' ');
  }

  /// Single-quoted for the TV's shell (city names may have spaces or apostrophes).
  static String _q(String s) => s.isEmpty ? '""' : "'${s.replaceAll("'", "'\\''")}'";

  Map<String, Object> toJson() => {
        'anim': anim, 'ringAccent': ringAccent, 'tiles': tiles, 'wallDim': wallDim, 'panelDim': panelDim, 'themeBg': themeBg, 'themeAccent': themeAccent, 'themeSel': themeSel,
        'ambient': ambient, 'clock24': clock24, 'labels': labels, 'inputs': inputs, 'favCols': favCols,
        'style': style, 'clockPos': clockPos, 'clockSize': clockSize, 'clockFont': clockFont,
        'weatherCity': weatherCity, 'lat': lat, 'lon': lon, 'appsBelow': appsBelow, 'icons': icons, 'heroTitle': heroTitle, 'memPill': memPill,
        'cleanBar': cleanBar, 'skinAuto': skinAuto, 'ambientSec': ambientSec,
        'greeting': greeting, 'barClock': barClock, 'oneLine': oneLine, 'iconShape': iconShape, 'btPill': btPill,
        'barStyle': barStyle, 'favAlign': favAlign, 'clockGlass': clockGlass, 'shelf': shelf,
        'noLabels': noLabels,
        'ringOff': ringOff,
        'ringGlow': ringGlow,
        'ringDot': ringDot,
        'memLabel': memLabel,
        'showClock': showClock,
        'dateBold': dateBold,
        'showCity': showCity,
        'showSky': showSky,
        'powerIcon': powerIcon,
        'btBattery': btBattery,
        'nowPlaying': nowPlaying,
        'weatherFx': weatherFx,
        'watchRow': watchRow,
        'watchPos': watchPos,
        'watchCompact': watchCompact,
        'watchMax': watchMax,
        'kidsLimit': kidsLimit,
        'kidsBedFrom': kidsBedFrom,
        'kidsBedTo': kidsBedTo,
        'kidsWarn': kidsWarn,
        'dockButtons': dockButtons,
        'favBottom': favBottom,
        'prayerOn': prayerOn,
        'holOrth': holOrth,
        'holCath': holCath,
        'prayerMethod': prayerMethod,
        'prayerHanafi': prayerHanafi,
        'prayerSunrise': prayerSunrise,
        'prayerSound': prayerSound,
        'prayerBells': prayerBells,
        'prayerFix': prayerFix,
        'prayerAdj': prayerAdj,
        'prayerBg': prayerBg,
        'prayerSize': prayerSize,
        'prayerShift': prayerShift,
        'topBig': topBig,
        'topLevel': topLevel,
      };

  /// TVCleanzer Pro premium preset (v0.2b): the "Витрина" showcase home from the Pro prototype —
  /// large hero banner, TV-art cards, dark glass, soft focus glow, clean top bar; namaz/holidays off.
  /// Applied in one tap from the Pro build ("Применить премиум-вид"). The owner can still change any
  /// of these afterwards; "Вернуть вид по умолчанию" returns to the plain look.
  static const LauncherLook proPremium = LauncherLook(
    style: 2, // Витрина (showcase)
    heroTitle: true,
    icons: 2, // TV banners where an app has one
    tiles: 2, // large cards
    shelf: 2, // dark glass
    clockGlass: true,
    cleanBar: true,
    barStyle: 2, // small corner icons
    ringOff: true, // no hard frame
    ringGlow: true, // soft halo on the focused app
    ambient: true,
    greeting: true,
    watchRow: true, // «Продолжить просмотр»
    prayerOn: false,
    holOrth: false,
    holCath: false,
  );

  /// The six per-prayer minutes from «f,s,d,a,m,i» (anything odd → 0).
  static List<int> adjOf(Object? v) {
    final s = (v ?? '').toString().split(',');
    return [for (var i = 0; i < 6; i++) i < s.length ? (int.tryParse(s[i].trim()) ?? 0).clamp(-90, 90).toInt() : 0];
  }

  static int _i(Object? v, int def, int lo, int hi) =>
      (v is num ? v.toInt() : int.tryParse('$v') ?? def).clamp(lo, hi);
  static bool _b(Object? v, bool def) =>
      v is bool ? v : (v == null ? def : '$v' == '1' || '$v' == 'true');

  /// From saved JSON or from the launcher's settings rows (strings).
  factory LauncherLook.fromMap(Map<String, Object?> m) => LauncherLook(
        anim: _i(m['anim'], 0, 0, 2),
        ringAccent: _b(m['ringAccent'], false),
        tiles: _i(m['tiles'], 1, 0, 2),
        wallDim: _i(m['wallDim'], 40, 0, 90),
        panelDim: _i(m['panelDim'], 2, 0, 4),
        themeBg: _i(m['themeBg'], -1, -1, 11),
        themeAccent: _i(m['themeAccent'], -1, -1, 11),
        themeSel: _i(m['themeSel'], 0, 0, 8),
        ambient: _b(m['ambient'], true),
        clock24: _b(m['clock24'], true),
        labels: _b(m['labels'], false),
        inputs: _i(m['inputs'], 0, 0, 2),
        favCols: const [4, 5, 6].contains(_i(m['favCols'], 0, 0, 6)) ? _i(m['favCols'], 0, 0, 6) : 0,
        style: _i(m['style'], 0, 0, 2),
        clockPos: _i(m['clockPos'], 1, 0, 1),
        clockSize: _i(m['clockSize'], 100, 60, 180),
        clockFont: _i(m['clockFont'], 0, 0, 4),
        weatherCity: m['weatherCity'] == null || '${m['weatherCity']}' == '-' ? '' : '${m['weatherCity']}',
        lat: double.tryParse('${m['lat'] ?? ''}') ?? 0,
        lon: double.tryParse('${m['lon'] ?? ''}') ?? 0,
        appsBelow: _b(m['appsBelow'], false),
        icons: _i(m['icons'], 0, 0, 3),
        heroTitle: _b(m['heroTitle'], true),
        memPill: _b(m['memPill'], true),
        cleanBar: _b(m['cleanBar'], false),
        skinAuto: _i(m['skinAuto'], 0, 0, 2),
        ambientSec: _i(m['ambientSec'], 0, 0, 300),
        greeting: _b(m['greeting'], true),
        barClock: _i(m['barClock'], 0, 0, 2),
        oneLine: _b(m['oneLine'], false),
        iconShape: _i(m['iconShape'], 0, 0, 1),
        btPill: _b(m['btPill'], true),
        barStyle: _i(m['barStyle'], 2, 0, 2),
        favAlign: _i(m['favAlign'], 1, 0, 2),
        clockGlass: _b(m['clockGlass'], false),
        shelf: _i(m['shelf'], 0, 0, 3),
        noLabels: _b(m['noLabels'], false),
        ringOff: _b(m['ringOff'], false),
        ringGlow: _b(m['ringGlow'], false),
        ringDot: _b(m['ringDot'], false),
        memLabel: _b(m['memLabel'], true),
        showClock: _b(m['showClock'], true),
        dateBold: _b(m['dateBold'], true),
        showCity: _b(m['showCity'], true),
        showSky: _b(m['showSky'], true),
        powerIcon: _b(m['powerIcon'], false),
        btBattery: _b(m['btBattery'], false),
        nowPlaying: _b(m['nowPlaying'], false),
        weatherFx: _b(m['weatherFx'], false),
        watchRow: _b(m['watchRow'], false),
        watchPos: _i(m['watchPos'], 0, 0, 1),
        watchCompact: _b(m['watchCompact'], false),
        watchMax: const [0, 3, 4, 5].contains(_i(m['watchMax'], 0, 0, 5)) ? _i(m['watchMax'], 0, 0, 5) : 0,
        kidsLimit: _i(m['kidsLimit'], 0, 0, 1440),
        kidsBedFrom: _i(m['kidsBedFrom'], -1, -1, 1439),
        kidsBedTo: _i(m['kidsBedTo'], 420, 0, 1439),
        kidsWarn: _i(m['kidsWarn'], 5, 0, 60),
        dockButtons: _b(m['dockButtons'], true),
        favBottom: _b(m['favBottom'], false),
        prayerOn: _b(m['prayerOn'], false),
        holOrth: _b(m['holOrth'], false),
        holCath: _b(m['holCath'], false),
        prayerMethod: _i(m['prayerMethod'], 0, 0, 8),
        prayerHanafi: _b(m['prayerHanafi'], false),
        prayerSunrise: _b(m['prayerSunrise'], true),
        prayerSound: _i(m['prayerSound'], 1, 0, 2),
        prayerBells: _i(m['prayerBells'], 61, 0, 61) & 61,
        prayerFix: _i(m['prayerFix'], 0, -15, 15),
        prayerAdj: adjOf(m['prayerAdj']).join(','),
        prayerBg: _i(m['prayerBg'], 3, 0, 5),
        prayerSize: _i(m['prayerSize'], 1, 0, 4),
        prayerShift: _i(m['prayerShift'], 0, -6, 6),
        topBig: _b(m['topBig'], false),
        topLevel: _b(m['topLevel'], false),
      );
}
