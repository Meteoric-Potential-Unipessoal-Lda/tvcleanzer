/// Which TV this is — the one answer every model-specific decision in the phone app asks for.
///
/// The rule of the project (docs/MODELS.md): a fix made for one TV names that TV. It is written
/// as a scope («brand:tcl», «model:MiTV-MSSP1», «googletv») on a database entry or a quirk, and
/// never as a change of a condition every other TV also passes through.
///
/// [platform] is decided the same way as the launcher's Policy.platform (by who owns the home
/// screen), so the phone and the TV agree on what the TV is.
class TvProfile {
  /// yandex, sber, xiaomi-cn, xiaomi-gtv, xiaomi-atv, googletv, androidtv, box
  final String platform;

  /// ro.product.brand and ro.product.model, lower case («tcl», «mitv-mssp1»).
  final String brand;
  final String model;
  final int sdk;

  const TvProfile({required this.platform, this.brand = '', this.model = '', this.sdk = 0});

  static const yandex = 'yandex', sber = 'sber', xiaomiCn = 'xiaomi-cn', xiaomiGtv = 'xiaomi-gtv',
      xiaomiAtv = 'xiaomi-atv', googleTv = 'googletv', androidTv = 'androidtv', box = 'box';

  static const platforms = [yandex, sber, xiaomiCn, xiaomiGtv, xiaomiAtv, googleTv, androidTv, box];

  /// From what a scan knows: every package on the TV (hidden ones too) and the TV's own props.
  factory TvProfile.of({required Set<String> packages, String brand = '', String model = '', int sdk = 0}) {
    final b = brand.trim().toLowerCase();
    final m = model.trim().toLowerCase();
    String p;
    if (packages.contains('com.yandex.tv.home')) {
      p = yandex;
    } else if (packages.contains('ru.sberdevices.starlauncher')) {
      p = sber;
    } else {
      final gtv = packages.contains('com.google.android.apps.tv.launcherx');
      final atv = packages.contains('com.google.android.tvlauncher') ||
          packages.contains('com.google.android.leanbacklauncher');
      // the launcher asks Build.MANUFACTURER; over ADB the brand and Xiaomi's own TV packages say it
      final xiaomi = b.contains('xiaomi') || b.contains('redmi') ||
          packages.any((x) => x.startsWith('com.xiaomi.mitv.') || x.startsWith('com.mitv.'));
      if (xiaomi) {
        p = packages.contains('com.mitv.tvhome') && !gtv && !atv ? xiaomiCn : (gtv ? xiaomiGtv : xiaomiAtv);
      } else {
        p = gtv ? googleTv : (atv ? androidTv : box);
      }
    }
    return TvProfile(platform: p, brand: b, model: m, sdk: sdk);
  }

  @override
  String toString() => '$platform; brand $brand; model $model; sdk $sdk';
}

/// One scope a rule is written for, as a short word:
///   «googletv»            a platform ([TvProfile.platforms])
///   «brand:tcl»           the TV's brand, whole word
///   «model:MiTV-MSSP1»    the TV's model; a trailing * matches the rest («model:YNDX-*»)
///   «sdk:30» / «sdk:-28» / «sdk:31-»   an Android version, up to, or from
/// Several joined by «+» must all match: «brand:tcl+googletv».
class TvScope {
  TvScope._();

  /// How exact a scope is: a model beats a brand, a brand beats a platform. 0 = no match.
  static int match(String scope, TvProfile tv) {
    var score = 0;
    for (final raw in scope.split('+')) {
      final s = raw.trim().toLowerCase();
      if (s.isEmpty) return 0;
      int one;
      if (s.startsWith('model:')) {
        final want = s.substring(6);
        final ok = want.endsWith('*')
            ? tv.model.startsWith(want.substring(0, want.length - 1))
            : tv.model == want;
        one = ok && tv.model.isNotEmpty ? 8 : 0;
      } else if (s.startsWith('brand:')) {
        one = tv.brand.isNotEmpty && tv.brand == s.substring(6) ? 4 : 0;
      } else if (s.startsWith('sdk:')) {
        one = _sdk(s.substring(4), tv.sdk) ? 1 : 0;
      } else {
        one = tv.platform == s ? 2 : 0;
      }
      if (one == 0) return 0;
      score += one;
    }
    return score;
  }

  static bool _sdk(String want, int sdk) {
    if (sdk <= 0) return false;
    if (want.startsWith('-')) return sdk <= (int.tryParse(want.substring(1)) ?? -1);
    if (want.endsWith('-')) return sdk >= (int.tryParse(want.substring(0, want.length - 1)) ?? 1 << 30);
    return sdk == int.tryParse(want);
  }

  /// The value of the most exact scope of [byScope] that matches [tv]; null when none does.
  /// Equal scores: the first one written wins, so a table reads top to bottom.
  static T? pick<T>(Map<String, T> byScope, TvProfile tv) {
    T? best;
    var bestScore = 0;
    byScope.forEach((scope, value) {
      final s = match(scope, tv);
      if (s > bestScore) {
        bestScore = s;
        best = value;
      }
    });
    return best;
  }
}
