import 'package:flutter/material.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../l10n/l10n.dart';
import '../state/pro.dart' show kIsProBuild;

/// The colours of one look. Every screen takes its colours from [AppColors], which reads
/// the look that is on now — a new look is a new [AppPalette], no screen is touched.
class AppPalette {
  final Color bg, bgCard, bgLight, accent, accentDim, fg, fgMid, fgMuted, danger, warn, ok, cardBd;

  /// The main («filled») button and its text. Apart from [accent]: a look may keep a calm
  /// button and a bright colour for links and icons (Minimal: emerald button, gold links).
  final Color button, onButton;

  /// The colour of the two «special» actions, voice and «Ускорить телевизор». Violet unless
  /// the look names its own: violet next to pine green and gold looks foreign.
  final Color feature;

  const AppPalette({
    required this.bg,
    required this.bgCard,
    required this.bgLight,
    required this.accent,
    required this.accentDim,
    required this.fg,
    required this.fgMid,
    required this.fgMuted,
    required this.danger,
    required this.warn,
    required this.ok,
    required this.cardBd,
    required this.button,
    required this.onButton,
    this.feature = const Color(0xFF7C5CFF),
  });
}

/// What is drawn over the screens of a look (see widgets/look_decor.dart).
enum LookDecor { none, cozy, neon, minimal }

/// One look of the app: colours, the shape of its buttons, its decorations and, for a
/// seasonal one, the days of the year it comes on by itself.
///
/// To add a look: one more entry in [AppLooks.all] (and its name in tools/l10n). A seasonal
/// look gets [from] and [to]; a look for any time of year leaves them out.
class AppLook {
  final String id;

  /// Russian name and one line about it — the keys of their translations.
  final String name, about;
  final AppPalette colors;
  final LookDecor decor;

  /// The main button glows and is see-through (Neon) instead of being filled.
  final bool glowButtons;
  final double buttonRadius;

  /// Russian text of the look's greeting («С Новым годом!») — the key of its translations;
  /// null = the look greets nobody.
  final String? greeting;

  /// (month, day) the look comes on and goes off by itself, both included; the range may
  /// run over the New Year (20 Dec … 14 Jan).
  final (int, int)? from, to;

  const AppLook({
    required this.id,
    required this.name,
    required this.about,
    required this.colors,
    this.decor = LookDecor.none,
    this.glowButtons = false,
    this.buttonRadius = 12,
    this.greeting,
    this.from,
    this.to,
  });

  bool get seasonal => from != null && to != null;

  bool inSeason(DateTime now) {
    if (!seasonal) return false;
    final d = now.month * 100 + now.day, a = from!.$1 * 100 + from!.$2, b = to!.$1 * 100 + to!.$2;
    return a <= b ? (d >= a && d <= b) : (d >= a || d <= b);
  }
}

class AppLooks {
  AppLooks._();

  /// The app as it always was.
  static const base = AppLook(
    id: 'base',
    name: 'Обычный вид',
    about: 'Тёмно-синий фон, бирюзовые кнопки',
    colors: AppPalette(
      bg: Color(0xFF0B1120),
      bgCard: Color(0xFF111827),
      bgLight: Color(0xFFF3F6FB),
      accent: Color(0xFF00CFA8),
      accentDim: Color(0x1A00CFA8),
      fg: Color(0xFFE2E8F0),
      fgMid: Color(0xFF94A3B8),
      fgMuted: Color(0xFF718096), // ≥4:1 on bgCard: owners could not read the old grey
      danger: Color(0xFFEF4444),
      warn: Color(0xFFF59E0B),
      ok: Color(0xFF22C55E),
      cardBd: Color(0x14FFFFFF),
      button: Color(0xFF00CFA8),
      onButton: Color(0xFF0B1120),
    ),
  );

  static const cozy = AppLook(
    id: 'cozy',
    greeting: 'С Новым годом!',
    name: 'Уютный',
    about: 'Хвойный фон, золотые кнопки, гирлянда и снег',
    decor: LookDecor.cozy,
    buttonRadius: 16,
    from: (12, 20),
    to: (1, 14),
    colors: AppPalette(
      bg: Color(0xFF0F2529),
      bgCard: Color(0xFF16353A),
      bgLight: Color(0xFFFBF3E0),
      accent: Color(0xFFF2C46D),
      accentDim: Color(0x29F2C46D),
      fg: Color(0xFFFBF3E0),
      fgMid: Color(0xFFB7C6BE),
      fgMuted: Color(0xFF9DB0A8),
      danger: Color(0xFFFF8A80),
      warn: Color(0xFFFFB74D),
      ok: Color(0xFF6EE7A0),
      cardBd: Color(0x47F2C46D),
      button: Color(0xFFF2C46D),
      onButton: Color(0xFF3A2905),
      feature: Color(0xFFE0655A),
    ),
  );

  static const neon = AppLook(
    id: 'neon',
    greeting: 'С Новым годом!',
    name: 'Неон',
    about: 'Тёмно-синий фон, светящиеся рамки и кнопки',
    decor: LookDecor.neon,
    glowButtons: true,
    buttonRadius: 14,
    from: (12, 20),
    to: (1, 14),
    colors: AppPalette(
      bg: Color(0xFF050A18),
      bgCard: Color(0xFF0A1730),
      bgLight: Color(0xFFE6FBFF),
      accent: Color(0xFF67E8F9),
      accentDim: Color(0x2422D3EE),
      fg: Color(0xFFE6FBFF),
      fgMid: Color(0xFF8FB4C4),
      fgMuted: Color(0xFF7FA3B4),
      danger: Color(0xFFFB7185),
      warn: Color(0xFFFBBF24),
      ok: Color(0xFF5EEAD4),
      cardBd: Color(0x8C67E8F9),
      button: Color(0xFF67E8F9),
      onButton: Color(0xFF050A18),
    ),
  );

  static const minimal = AppLook(
    id: 'minimal',
    greeting: 'С Новым годом!',
    name: 'Минимализм',
    about: 'Графит, изумрудные кнопки, золотые линии',
    decor: LookDecor.minimal,
    from: (12, 20),
    to: (1, 14),
    colors: AppPalette(
      bg: Color(0xFF101418),
      bgCard: Color(0xFF171D23),
      bgLight: Color(0xFFF5F5F4),
      accent: Color(0xFFD9B36C),
      accentDim: Color(0x1FD9B36C),
      fg: Color(0xFFFFFFFF),
      fgMid: Color(0xFFA3ADB7),
      fgMuted: Color(0xFF8C97A2),
      danger: Color(0xFFF87171),
      warn: Color(0xFFF59E0B),
      ok: Color(0xFF34D399),
      cardBd: Color(0x12FFFFFF),
      button: Color(0xFF0B7A5E),
      onButton: Color(0xFFFFFFFF),
      feature: Color(0xFFD9B36C),
    ),
  );

  /// TVCleanzer Pro: near-black graphite, light buttons, champagne accents, no decorations. The only
  /// look of the Pro app, so it is not in [all] (the free app's list).
  static const pro = AppLook(
    id: 'pro',
    name: 'Pro',
    about: '',
    buttonRadius: 14,
    colors: AppPalette(
      bg: Color(0xFF08090C),
      bgCard: Color(0xFF13151B),
      bgLight: Color(0xFFF4F2EE),
      accent: Color(0xFFE3C48D),
      accentDim: Color(0x1FE3C48D),
      fg: Color(0xFFF4F2EE),
      fgMid: Color(0xFFABAEB8),
      fgMuted: Color(0xFF8A8E9A),
      danger: Color(0xFFF2777A),
      warn: Color(0xFFEFAE5B),
      ok: Color(0xFF6CCB9A),
      cardBd: Color(0x17FFFFFF),
      button: Color(0xFFF4F2EE),
      onButton: Color(0xFF0C0D11),
      feature: Color(0xFF9C7F4E),
    ),
  );

  /// Every look, in the order of the «Оформление» list. [base] stays first.
  static const all = <AppLook>[base, cozy, neon, minimal];

  static AppLook byId(String? id) => all.firstWhere((l) => l.id == id, orElse: () => base);

  /// The look that comes on by itself today: the first seasonal one in season, else [base].
  static AppLook forDate(DateTime now) => all.firstWhere((l) => l.inSeason(now), orElse: () => base);
}

/// Which look is on. The owner's choice is 'auto' (the seasonal look in its days, the usual
/// one the rest of the year) or a look's id, kept on the phone.
class AppLookController extends ChangeNotifier {
  AppLookController._();
  static final instance = AppLookController._();

  static const auto = 'auto';
  static const _key = 'appLook';

  String choice = auto;
  AppLook current = kIsProBuild ? AppLooks.pro : AppLooks.base;

  /// Pro: no garlands, snow or festive looks.
  static AppLook resolve(String choice, DateTime now) =>
      kIsProBuild ? AppLooks.pro : choice == auto ? AppLooks.forDate(now) : AppLooks.byId(choice);

  /// Before the first frame: what the owner picked, or today's seasonal look.
  Future<void> init() async {
    try {
      final sp = await SharedPreferences.getInstance();
      choice = sp.getString(_key) ?? auto;
    } catch (_) {}
    current = resolve(choice, DateTime.now());
    notifyListeners();
  }

  Future<void> select(String id) async {
    choice = id;
    current = resolve(id, DateTime.now());
    notifyListeners();
    try {
      final sp = await SharedPreferences.getInstance();
      await sp.setString(_key, id);
    } catch (_) {}
  }

  /// For tests and previews: a look without touching the settings.
  @visibleForTesting
  void preview(AppLook look) {
    current = look;
    notifyListeners();
  }
}

/// The colours of the look that is on. Not constants: a widget that uses them cannot be
/// `const` — the whole screen is rebuilt when the look changes (see [RebuildOnLook]).
class AppColors {
  AppColors._();
  static AppPalette get _p => AppLookController.instance.current.colors;
  static Color get bg => _p.bg;
  static Color get bgCard => _p.bgCard;
  static Color get bgLight => _p.bgLight;
  static Color get accent => _p.accent;
  static Color get accentDim => _p.accentDim;
  static Color get fg => _p.fg;
  static Color get fgMid => _p.fgMid;
  static Color get fgMuted => _p.fgMuted;
  static Color get danger => _p.danger;
  static Color get warn => _p.warn;
  static Color get ok => _p.ok;
  static Color get cardBd => _p.cardBd;
  static Color get button => _p.button;
  static Color get onButton => _p.onButton;
  static Color get feature => _p.feature;

  /// [feature] lightened: icons and small text in that colour on a dark ground.
  static Color get featureSoft => Color.lerp(_p.feature, Colors.white, .38)!;
}

/// The app's fonts, shipped inside it (assets/fonts): no download at start, and Russian,
/// Ukrainian, Kazakh, Greek and Vietnamese are drawn in the same typeface as English.
/// Before 1.3.304 the fonts came from the network and had no Cyrillic at all — Russian text
/// was drawn in whatever the phone had.
class AppFonts {
  AppFonts._();

  /// Text, buttons, numbers: Inter.
  static const body = 'Inter';

  /// Headings: Syne where it has every letter of the interface language, Inter elsewhere.
  /// Syne has Latin and Greek only: in Russian a heading was half Syne (digits, «?», a TV's
  /// model name) and half another font. Checked against tools/l10n: these languages need no
  /// letter Syne lacks.
  static const title = 'Syne';
  static const syneLanguages = {
    'en', 'es', 'pt', 'de', 'fr', 'it', 'tr', 'pl', 'ro', 'id', 'nl', 'cs', 'el', 'hu', 'sv',
  };
  static const titleFallback = <String>[body];

  static String get _titleFamily => syneLanguages.contains(appLanguage) ? title : body;

  /// A heading's style (what `GoogleFonts.syne(…)` was).
  static TextStyle syne({
    double? fontSize,
    FontWeight? fontWeight,
    Color? color,
    double? letterSpacing,
    double? height,
    List<Shadow>? shadows,
  }) =>
      TextStyle(
        fontFamily: _titleFamily,
        fontFamilyFallback: titleFallback,
        fontSize: fontSize,
        fontWeight: fontWeight,
        color: color,
        letterSpacing: letterSpacing,
        height: height,
        shadows: shadows,
      );

  /// The «TVCleanzer» logo: always Syne, whatever the language.
  static TextStyle logo({double? fontSize, FontWeight? fontWeight, Color? color, double? letterSpacing}) => TextStyle(
        fontFamily: title,
        fontFamilyFallback: titleFallback,
        fontSize: fontSize,
        fontWeight: fontWeight,
        color: color,
        letterSpacing: letterSpacing,
      );
}

class AppTheme {
  AppTheme._();
  static ThemeData buildTheme() => _buildTheme(AppLookController.instance.current);
}

ThemeData _buildTheme(AppLook look) {
  final c = look.colors;
  final base = ThemeData(brightness: Brightness.dark, useMaterial3: true, fontFamily: AppFonts.body);
  final text = base.textTheme.apply(fontFamily: AppFonts.body, bodyColor: c.fg, displayColor: c.fg);
  final buttonShape = RoundedRectangleBorder(borderRadius: BorderRadius.circular(look.buttonRadius));
  const buttonText = TextStyle(fontFamily: AppFonts.body, fontWeight: FontWeight.w600, fontSize: 15);
  const buttonPad = EdgeInsets.symmetric(horizontal: 24, vertical: 14);

  return base.copyWith(
    colorScheme: ColorScheme.dark(
      primary: c.accent,
      onPrimary: c.bg,
      // without these the selected part of a SegmentedButton stayed Material's teal in every look
      secondary: c.accent,
      onSecondary: c.bg,
      secondaryContainer: c.accent,
      onSecondaryContainer: c.bg,
      tertiary: c.accent,
      onTertiary: c.bg,
      surface: c.bgCard,
      onSurface: c.fg,
      error: c.danger,
    ),
    scaffoldBackgroundColor: c.bg,
    textTheme: text,
    cardTheme: CardThemeData(
      color: c.bgCard,
      elevation: 0,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(16),
        side: BorderSide(color: c.cardBd),
      ),
    ),
    appBarTheme: AppBarTheme(
      backgroundColor: c.bg,
      foregroundColor: c.fg,
      surfaceTintColor: Colors.transparent,
      elevation: 0,
      titleTextStyle: AppFonts.syne(fontSize: 20, fontWeight: FontWeight.w800, color: c.fg, letterSpacing: -0.5),
    ),
    filledButtonTheme: FilledButtonThemeData(
      style: look.glowButtons
          // Neon: a see-through button with a bright rim; the glow is the shadow in the rim's colour
          ? ButtonStyle(
              backgroundColor: WidgetStateProperty.resolveWith((s) =>
                  c.accent.withValues(alpha: s.contains(WidgetState.disabled) ? .05 : .14)),
              foregroundColor: WidgetStateProperty.resolveWith((s) =>
                  s.contains(WidgetState.disabled) ? c.fgMuted : c.accent),
              side: WidgetStateProperty.resolveWith((s) => BorderSide(
                  color: s.contains(WidgetState.disabled) ? c.cardBd.withValues(alpha: .25) : c.accent, width: 1.2)),
              shadowColor: WidgetStatePropertyAll(c.accent),
              elevation: WidgetStateProperty.resolveWith((s) => s.contains(WidgetState.disabled) ? 0 : 6),
              shape: WidgetStatePropertyAll(buttonShape),
              textStyle: const WidgetStatePropertyAll(buttonText),
              padding: const WidgetStatePropertyAll(buttonPad),
            )
          : FilledButton.styleFrom(
              backgroundColor: c.button,
              foregroundColor: c.onButton,
              shape: buttonShape,
              textStyle: buttonText,
              padding: buttonPad,
            ),
    ),
    snackBarTheme: SnackBarThemeData(
      backgroundColor: c.bgCard,
      contentTextStyle: TextStyle(fontFamily: AppFonts.body, color: c.fg, fontSize: 14),
      behavior: SnackBarBehavior.floating,
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12), side: BorderSide(color: c.cardBd)),
    ),
    dialogTheme: DialogThemeData(backgroundColor: c.bgCard, surfaceTintColor: Colors.transparent),
    bottomSheetTheme: BottomSheetThemeData(backgroundColor: c.bgCard, surfaceTintColor: Colors.transparent),
    dividerTheme: DividerThemeData(color: c.cardBd),
  );
}

/// Rebuilds everything under it when the look changes. Widgets read [AppColors] in their
/// `build`, and most of them are not told about the change in any other way — so every
/// element below is marked to be built again, and the screens keep their state and place.
class RebuildOnLook extends StatefulWidget {
  const RebuildOnLook({super.key, required this.builder});
  final WidgetBuilder builder;

  @override
  State<RebuildOnLook> createState() => _RebuildOnLookState();
}

class _RebuildOnLookState extends State<RebuildOnLook> {
  @override
  void initState() {
    super.initState();
    AppLookController.instance.addListener(_changed);
  }

  @override
  void dispose() {
    AppLookController.instance.removeListener(_changed);
    super.dispose();
  }

  void _changed() {
    if (!mounted) return;
    setState(() {});
    void visit(Element e) {
      e.markNeedsBuild();
      e.visitChildren(visit);
    }

    context.visitChildElements(visit);
  }

  @override
  Widget build(BuildContext context) => widget.builder(context);
}
