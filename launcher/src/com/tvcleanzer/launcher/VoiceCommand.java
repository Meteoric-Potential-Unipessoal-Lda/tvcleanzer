package com.tvcleanzer.launcher;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 2.29: voice commands on the TV itself (phase 2). The same rules as the phone app's
 * lib/services/voice_commands.dart (phase 1), ported line for line: what Google's voice window
 * heard becomes one TV action. Offline, Russian phrases; anything that is not a command is
 * offered as a search.
 */
final class VoiceCommand {
    enum Kind {
        OPEN_APP, VOL_UP, VOL_DOWN, VOL_SET, MUTE, POWER, SLEEP, SLEEP_CANCEL, HDMI, SOURCE,
        HOME, BACK, PLAY_PAUSE, NEXT, PREV, FORWARD, REWIND, CH_UP, CH_DOWN, SETTINGS, SEARCH, UNKNOWN,
        // 2.60: the remote's own keys by voice, and live TV (as on the phone, 1.3.292)
        OK, UP, DOWN, LEFT, RIGHT, TV,
        // 2.60: a question for the TV's assistant («какая завтра погода»), not a film to look for
        ASK
    }

    final Kind kind;
    final String heard;
    final int n;          // steps / level / minutes / input number
    final AppEntry app;   // OPEN_APP; SEARCH inside this app (may be null)
    final String query;   // SEARCH

    private VoiceCommand(Kind kind, String heard, int n, AppEntry app, String query) {
        this.kind = kind;
        this.heard = heard;
        this.n = n;
        this.app = app;
        this.query = query == null ? "" : query;
    }

    /** Lower case, ё → е, no punctuation, single spaces. */
    static String norm(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT)
                .replace('ё', 'е')
                .replaceAll("[^\\p{L}\\p{N} ]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static final Map<String, Integer> UNITS = new HashMap<>();
    private static final Map<String, Integer> TENS = new HashMap<>();
    static {
        String[] u = {"ноль", "0", "один", "1", "одну", "1", "одна", "1", "раз", "1", "два", "2", "две", "2",
                "три", "3", "четыре", "4", "пять", "5", "шесть", "6", "семь", "7", "восемь", "8", "девять", "9",
                "десять", "10", "одиннадцать", "11", "двенадцать", "12", "тринадцать", "13", "четырнадцать", "14",
                "пятнадцать", "15", "шестнадцать", "16", "семнадцать", "17", "восемнадцать", "18", "девятнадцать", "19"};
        for (int i = 0; i < u.length; i += 2) UNITS.put(u[i], Integer.parseInt(u[i + 1]));
        String[] t = {"двадцать", "20", "тридцать", "30", "сорок", "40", "пятьдесят", "50", "шестьдесят", "60",
                "семьдесят", "70", "восемьдесят", "80", "девяносто", "90", "сто", "100"};
        for (int i = 0; i < t.length; i += 2) TENS.put(t[i], Integer.parseInt(t[i + 1]));
    }

    /** Digits and number words become digits: «двадцать пять» → «25». */
    static String numbers(String s) {
        String[] w = s.split(" ");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < w.length; i++) {
            String piece;
            Integer t = TENS.get(w[i]);
            if (t != null) {
                Integer un = i + 1 < w.length ? UNITS.get(w[i + 1]) : null;
                if (un != null && un < 10 && t < 100) {
                    piece = String.valueOf(t + un);
                    i++;
                } else {
                    piece = String.valueOf(t);
                }
            } else if (UNITS.containsKey(w[i]) && !"раз".equals(w[i])) {
                piece = String.valueOf(UNITS.get(w[i]));
            } else {
                piece = w[i];
            }
            if (out.length() > 0) out.append(' ');
            out.append(piece);
        }
        return out.toString();
    }

    private static Integer num(String s) {
        Matcher m = Pattern.compile("\\d+").matcher(s);
        if (!m.find()) return null;
        try { return Integer.parseInt(m.group()); } catch (NumberFormatException e) { return null; }
    }

    /** Some word starts at the beginning of [s] or after a space (Dart: RegExp('(^| )$w')). */
    private static boolean has(String s, String... words) {
        for (String w : words) {
            if (s.startsWith(w) || s.contains(" " + w)) return true;
        }
        return false;
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    /** Minutes in «через час», «через 30 минут», «через полтора часа», «через 2 часа». */
    private static Integer minutes(String s) {
        if (s.contains("полчаса")) return 30;
        if (s.contains("полтора")) return 90;
        Integer n = num(s);
        if (Pattern.compile("(^| )час").matcher(s).find()) return (n == null ? 1 : n) * 60;
        if (n != null && s.contains("мин")) return n;
        return n;
    }

    private static final Pattern LEVEL1 = Pattern.compile("громкост\\S* (?:на )?(\\d+)");
    private static final Pattern LEVEL2 = Pattern.compile("(?:поставь|сделай) (?:на )?(\\d+)");
    private static final Pattern HDMI = Pattern.compile(
            "(hdmi|хдми|эйч ?ди ?(?:эм ?ай|ми ?ай)|аш ?ди ?(?:эм ?ай|ми ?ай)|ашдимиай|эйчдимиай|hd ?mi)\\s*(\\d)?");
    private static final Pattern FIND = Pattern.compile(
            "^(?:найди|поищи|ищи|найти|поиск|покажи|хочу посмотреть|посмотреть)(?: мне)? (.+)$");
    private static final Pattern OPEN = Pattern.compile(
            "^(?:открой|открыть|запусти|запустить|включи|включить|зайди в|перейди в|давай|хочу)(?: приложение)? (.+)$");

    private static final Pattern ARROW = Pattern.compile(
            "^(?:нажми |жми |листай |иди |перейди |сдвинь )?(?:на )?(вверх|наверх|вниз|влево|налево|вправо|направо)(?: (?:на )?(\\d+))?(?: раз\\S*)?$");
    private static final Pattern TV = Pattern.compile(
            "^(?:(?:переключи(?:сь)?|перейди|вернись) на |включи |открой |покажи |запусти )?"
            + "(?:тв|телевизор|телевидение|эфир|каналы|телеканалы|тв каналы|телек|телик|кабельное|антенну)$");
    private static final Pattern PRESS = Pattern.compile(
            "^(?:нажми|нажать|жми|выбери|выбрать|кликни|тыкни)(?: на)?(?: кнопку)?(?: (.+))?$");
    private static final java.util.Set<String> OK_WORDS = new java.util.HashSet<>(java.util.Arrays.asList(
            "ок", "окей", "ok", "энтер", "enter", "подтверди", "смотреть", "открыть", "выбор"));
    private static final Pattern ASK = Pattern.compile(
            "(^| )(?:погод\\S*|прогноз погоды|температура|градус\\S*|курс (?:доллара|евро|валют\\S*|биткоина|рубля|юаня))( |$)"
            + "|^(?:который час|сколько (?:времени|время|сейчас времени|будет|стоит|лет|градусов|дней)|какое (?:сегодня|завтра) число|какой (?:сегодня|завтра) день|что такое|кто такой|кто такая|кто такие|расскажи|скажи|переведи|когда (?:будет|начнется|наступит))( |$)");
    private static final Pattern ORDER = Pattern.compile(
            "^(?:переключи|переключись|сделай|поставь|закрой|убери|смени|листай|прокрути|перейди|нажми|жми|выбери) ");

    static VoiceCommand parse(String heard, List<AppEntry> apps) {
        String s = numbers(norm(heard));
        if (s.isEmpty()) return new VoiceCommand(Kind.UNKNOWN, heard, 0, null, "");

        // sleep timer
        if ((has(s, "отмени", "отключи", "убери", "сбрось") && s.contains("таймер")) || s.contains("не выключай")) {
            return c(Kind.SLEEP_CANCEL, heard);
        }
        boolean off = has(s, "выключи", "выключись", "выключить", "усни", "спать", "таймер");
        if (off && (s.contains("через") || s.contains("таймер"))) {
            Integer m = minutes(s);
            if (m != null && m > 0 && m <= 600) return new VoiceCommand(Kind.SLEEP, heard, m, null, "");
        }

        // sound
        if (has(s, "без звука", "выключи звук", "отключи звук", "убери звук", "тишина", "замолчи",
                "включи звук", "верни звук", "звук включи")) {
            return c(Kind.MUTE, heard);
        }
        Matcher level = LEVEL1.matcher(s);
        boolean lv = level.find();
        if (!lv) { level = LEVEL2.matcher(s); lv = level.find(); }
        if (lv && !has(s, "громче", "тише")) {
            int v = Integer.parseInt(level.group(1));
            if (v <= 100) return new VoiceCommand(Kind.VOL_SET, heard, v, null, "");
        }
        if (has(s, "громче", "погромче", "прибавь", "увеличь громкость", "добавь громкость", "громкость выше", "громкость больше")) {
            Integer n = num(s);
            return new VoiceCommand(Kind.VOL_UP, heard, clamp(n == null ? 3 : n, 1, 30), null, "");
        }
        if (has(s, "тише", "потише", "убавь", "уменьши громкость", "громкость ниже", "громкость меньше")) {
            Integer n = num(s);
            return new VoiceCommand(Kind.VOL_DOWN, heard, clamp(n == null ? 3 : n, 1, 30), null, "");
        }

        // inputs
        Matcher hd = HDMI.matcher(s);
        if (hd.find()) {
            Integer n = null;
            if (hd.group(2) != null) n = Integer.parseInt(hd.group(2));
            if (n == null) n = num(s);
            return new VoiceCommand(Kind.HDMI, heard, clamp(n == null ? 1 : n, 1, 9), null, "");
        }
        if (has(s, "источник", "смени вход", "входы")) return c(Kind.SOURCE, heard);

        // power (without a time: at once)
        if (has(s, "выключи телевизор", "выключи тв", "выключись", "выключи телик", "выключи телек", "выключи экран")) {
            return c(Kind.POWER, heard);
        }

        // navigation and playback
        if (has(s, "домой", "на главный", "главный экран", "на главную", "рабочий стол")) return c(Kind.HOME, heard);
        if (has(s, "перемотай назад", "отмотай")) return c(Kind.REWIND, heard);
        if (has(s, "перемотай", "вперед")) return c(Kind.FORWARD, heard);
        if ("назад".equals(s) || has(s, "вернись", "шаг назад")) return c(Kind.BACK, heard);
        if (has(s, "пауза", "стоп", "останови", "продолжи", "продолжай", "играй", "воспроизвед", "плей",
                "поставь на паузу", "сними с паузы")) {
            return c(Kind.PLAY_PAUSE, heard);
        }
        if (has(s, "следующ", "дальше")) return c(s.contains("канал") ? Kind.CH_UP : Kind.NEXT, heard);
        if (has(s, "предыдущ")) return c(s.contains("канал") ? Kind.CH_DOWN : Kind.PREV, heard);
        if (s.contains("канал") && has(s, "выше", "вверх", "плюс")) return c(Kind.CH_UP, heard);
        if (s.contains("канал") && has(s, "ниже", "вниз", "минус")) return c(Kind.CH_DOWN, heard);
        if (has(s, "настройки телевизора", "открой настройки", "настройки")) return c(Kind.SETTINGS, heard);

        // 2.60: the arrows, OK and live TV. «Нажми смотреть» and «переключи на ТВ» went to
        // YouTube's search as words to look for (TUVIO TD32FFBCV1, 14.12.2026).
        Matcher arrow = ARROW.matcher(s);
        if (arrow.find()) {
            int n = 1;
            try { if (arrow.group(2) != null) n = Integer.parseInt(arrow.group(2)); } catch (Throwable ignored) {}
            String d = arrow.group(1);
            Kind k = d.equals("вверх") || d.equals("наверх") ? Kind.UP : d.equals("вниз") ? Kind.DOWN
                    : d.equals("влево") || d.equals("налево") ? Kind.LEFT : Kind.RIGHT;
            return new VoiceCommand(k, heard, clamp(n, 1, 20), null, "");
        }
        if (TV.matcher(s).find()) return c(Kind.TV, heard);
        Matcher press = PRESS.matcher(s);
        if (press.find()) {
            // «нажми назад», «нажми паузу» are those keys; any other name is the button in focus
            String what = press.group(1) == null ? "" : press.group(1);
            if (what.startsWith("назад")) return c(Kind.BACK, heard);
            if (what.startsWith("пауз") || what.startsWith("плей") || what.startsWith("стоп")) return c(Kind.PLAY_PAUSE, heard);
            return c(Kind.OK, heard);
        }
        if (OK_WORDS.contains(s)) return c(Kind.OK, heard);

        // 2.60: a question goes to the TV's assistant (MECOOL KM6: «какая завтра погода» was
        // searched for in YouTube)
        if (ASK.matcher(s).find()) return new VoiceCommand(Kind.ASK, heard, 0, null, heard.trim());

        // search: «найди…», «поищи…», «включи … на ютубе»
        // what to look for keeps its words: «один дома», not «1 дома»
        String raw = norm(heard);
        Matcher find = FIND.matcher(s);
        if (find.find()) {
            Matcher fr = FIND.matcher(raw);
            Object[] in = inApp(fr.find() ? fr.group(1) : find.group(1), apps);
            return new VoiceCommand(Kind.SEARCH, heard, 0, (AppEntry) in[1], (String) in[0]);
        }

        // open an app: «открой кинопоиск», «запусти ютуб», «включи окко», or just its name
        Matcher open = OPEN.matcher(s);
        boolean opened = open.find();
        String name = opened ? open.group(1) : s;
        AppEntry app = matchApp(name, apps);
        if (app != null) return new VoiceCommand(Kind.OPEN_APP, heard, 0, app, "");
        // 2.60: an order that was not understood is not a film to look for
        if (ORDER.matcher(s).find()) return c(Kind.UNKNOWN, heard);
        // 3.25: an app was named that is not on the TV: said so, not looked for in YouTube
        if (opened && s.contains(" приложение ")) return c(Kind.UNKNOWN, heard);
        // anything else is something to watch: «Один дома 2» is searched for
        Matcher or = OPEN.matcher(raw);
        Object[] in = inApp(or.find() ? or.group(1) : raw, apps);
        if (!((String) in[0]).isEmpty()) return new VoiceCommand(Kind.SEARCH, heard, 0, (AppEntry) in[1], (String) in[0]);
        return c(Kind.UNKNOWN, heard);
    }

    private static VoiceCommand c(Kind k, String heard) { return new VoiceCommand(k, heard, 0, null, ""); }

    private static final Pattern IN_APP = Pattern.compile("^(.+?) (?:в|во|на|через) (.+)$");
    private static final Pattern YT = Pattern.compile("^(?:ютуб|ютюб|youtube)");

    /** «один дома 2 в кинопоиске» → {«один дома 2», Кинопоиск}; no app named → {all, null}. */
    private static Object[] inApp(String s, List<AppEntry> apps) {
        Matcher m = IN_APP.matcher(s);
        if (m.find()) {
            AppEntry app = matchApp(m.group(2), apps);
            if (app == null && YT.matcher(m.group(2)).find()) app = youtube(apps);
            if (app != null) return new Object[]{m.group(1).trim(), app};
        }
        return new Object[]{clean(s), null};
    }

    static AppEntry youtube(List<AppEntry> apps) {
        for (AppEntry a : apps) {
            if (a.pkg.contains("youtube") && !a.pkg.contains("kids") && !a.pkg.contains("music")) return a;
        }
        return null;
    }

    private static String clean(String q) {
        return q.replaceFirst(" (?:на|в) (?:ютуб\\S*|youtube)$", "").trim();
    }

    // ── apps by name ──

    /** What people say for apps whose names are Latin (the recognizer writes Russian). */
    private static final Map<String, String[]> ALIASES = new LinkedHashMap<>();
    static {
        ALIASES.put("youtube", new String[]{"ютуб", "ютюб", "ю туб", "ютьюб", "ютубчик"});
        ALIASES.put("netflix", new String[]{"нетфликс"});
        ALIASES.put("okko", new String[]{"окко", "око"});
        ALIASES.put("ivi", new String[]{"иви", "ив и"});
        ALIASES.put("kion", new String[]{"кион"});
        ALIASES.put("wink", new String[]{"винк"});
        ALIASES.put("premier", new String[]{"премьер"});
        ALIASES.put("start", new String[]{"старт"});
        ALIASES.put("kinopoisk", new String[]{"кинопоиск", "кино поиск"});
        ALIASES.put("more.tv", new String[]{"море тв", "мор тв", "мортв"});
        ALIASES.put("rutube", new String[]{"рутуб", "рутюб"});
        ALIASES.put("vk", new String[]{"вк", "вконтакте", "вк видео", "в контакте"});
        ALIASES.put("twitch", new String[]{"твич"});
        ALIASES.put("spotify", new String[]{"спотифай"});
        ALIASES.put("telegram", new String[]{"телеграм", "телега", "телеграмм"});
        ALIASES.put("smotreshka", new String[]{"смотрешка"});
        ALIASES.put("lime", new String[]{"лайм"});
        ALIASES.put("amediateka", new String[]{"амедиатека"});
        ALIASES.put("zona", new String[]{"зона"});
        ALIASES.put("hdrezka", new String[]{"резка", "рецка", "hd резка"});
        ALIASES.put("lampa", new String[]{"лампа"});
        ALIASES.put("kodi", new String[]{"коди"});
        ALIASES.put("vlc", new String[]{"влс", "vlc"});
        ALIASES.put("chrome", new String[]{"хром", "гугл хром"});
        ALIASES.put("browser", new String[]{"браузер"});
        ALIASES.put("tvgram", new String[]{"телеграм"});
        ALIASES.put("prime video", new String[]{"прайм", "амазон"});
        ALIASES.put("disney", new String[]{"дисней"});
        ALIASES.put("iptv", new String[]{"айпитиви", "ip тв", "iptv"});
        ALIASES.put("tiktok", new String[]{"тикток", "тик ток"});
        ALIASES.put("yandex", new String[]{"яндекс"});
        ALIASES.put("tvcleanzer", new String[]{"тв клинзер", "клинзер"});
    }

    private static final Map<Character, String> LAT = new HashMap<>();
    static {
        String[] p = {"а", "a", "б", "b", "в", "v", "г", "g", "д", "d", "е", "e", "ж", "zh", "з", "z", "и", "i", "й", "y",
                "к", "k", "л", "l", "м", "m", "н", "n", "о", "o", "п", "p", "р", "r", "с", "s", "т", "t", "у", "u",
                "ф", "f", "х", "h", "ц", "ts", "ч", "ch", "ш", "sh", "щ", "sch", "ъ", "", "ы", "y", "ь", "", "э", "e",
                "ю", "yu", "я", "ya"};
        for (int i = 0; i < p.length; i += 2) LAT.put(p[i].charAt(0), p[i + 1]);
    }

    static String latin(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            String l = LAT.get(ch);
            b.append(l != null ? l : String.valueOf(ch));
        }
        return b.toString();
    }

    private static final java.util.Set<String> NOISE = new java.util.HashSet<>(java.util.Arrays.asList(
            "tv", "тв", "hd", "android", "андроид", "for", "app", "приложение", "smart"));

    /** The label without «TV», «HD», «for Android TV»: «Кинопоиск HD» is said «кинопоиск». */
    private static String labelKey(String label) {
        StringBuilder b = new StringBuilder();
        for (String w : norm(label).split(" ")) {
            if (w.isEmpty() || NOISE.contains(w)) continue;
            if (b.length() > 0) b.append(' ');
            b.append(w);
        }
        return b.toString().trim();
    }

    /** The app the owner named, or null. Exact names first, then aliases, then a close spelling. */
    /** The consonants of a Latin word, near ones made one, doubles and vowels gone. */
    static String skeleton(String lat) {
        String w = lat.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        w = w.replace("ph", "f").replaceAll("[cq]", "k").replace("w", "v").replace("x", "ks").replaceAll("[aeiouyj]", "");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < w.length(); i++) if (i == 0 || w.charAt(i) != w.charAt(i - 1)) b.append(w.charAt(i));
        return b.toString();
    }

    static AppEntry matchApp(String said, List<AppEntry> apps) {
        String q = norm(said).replaceFirst("^(?:в |на )", "");
        if (q.isEmpty()) return null;
        String qLat = latin(q).replace(" ", "");
        AppEntry best = null;
        double bestScore = 0;
        for (AppEntry a : apps) {
            String label = norm(a.label);
            String key = labelKey(a.label);
            String pkg = a.pkg.toLowerCase(Locale.ROOT);
            double score = 0;
            if (label.equals(q) || key.equals(q)) {
                score = 1.0;
            } else if (!key.isEmpty() && (q.equals(key) || (key.length() >= 3 && q.startsWith(key + " "))
                    || (q.length() >= 4 && key.startsWith(q)))) {
                score = 0.9;
            } else {
                outer:
                for (Map.Entry<String, String[]> e : ALIASES.entrySet()) {
                    if (label.contains(e.getKey()) || pkg.contains(e.getKey().replace(" ", ""))) {
                        for (String v : e.getValue()) {
                            if (q.equals(v) || q.startsWith(v + " ") || q.endsWith(" " + v)
                                    || (v.length() >= 4 && q.startsWith(v) && q.length() - v.length() <= 2)) {
                                score = 0.85;
                                break outer;
                            }
                        }
                    }
                }
                if (score == 0) {
                    // 2.51: one word of a longer name
                    for (String w : key.split(" ")) {
                        if (w.length() >= 4 && (w.equals(q) || latin(w).equals(qLat))) { score = 0.88; break; }
                    }
                }
                if (score == 0) {
                    String lLat = latin(key).replace(" ", "");
                    if (lLat.length() >= 3 && qLat.length() >= 3) {
                        int d = lev(qLat, lLat);
                        double r = 1 - (double) d / Math.max(qLat.length(), lLat.length());
                        if (r >= 0.7) score = r * 0.8;
                    }
                }
                if (score == 0) {
                    // 2.51: by the sound's skeleton («тивимейт» → TiviMate, «фмплей» → FMPLAY)
                    String qs = skeleton(qLat);
                    if (qs.length() >= 3) {
                        java.util.List<String> words = new java.util.ArrayList<>();
                        words.add(latin(key).replace(" ", ""));
                        words.addAll(java.util.Arrays.asList(latin(key).split(" ")));
                        words.addAll(java.util.Arrays.asList(pkg.split("\\.")));
                        for (String w : words) {
                            if (w.length() >= 3 && skeleton(w).equals(qs)) { score = 0.76; break; }
                        }
                    }
                }
            }
            if (score > bestScore) {
                bestScore = score;
                best = a;
            }
        }
        return best;
    }

    private static int lev(String a, String b) {
        int[] prev = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int[] cur = new int[b.length() + 1];
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + cost);
            }
            prev = cur;
        }
        return prev[b.length()];
    }
}
