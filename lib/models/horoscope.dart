/// 1.3.355: «Гороскоп»: the signs and topics, the same ids as in the launcher (Horoscope.java).
/// Russian only by design: the forecasts are written in Russian, so these words are not translated.
class HoroscopeSign {
  const HoroscopeSign(this.id, this.name, this.path);
  final String id, name;

  /// One line in a 24 × 24 box: «M x y», «L x y», «C x1 y1 x2 y2 x y».
  final String path;

  static const all = [
    HoroscopeSign('aries', 'Овен', 'M 12 20 L 12 9 C 12 5 9.5 3.5 7.5 3.5 C 5.5 3.5 4.5 5 4.5 7 C 4.5 9 5.7 10 7 10 M 12 9 C 12 5 14.5 3.5 16.5 3.5 C 18.5 3.5 19.5 5 19.5 7 C 19.5 9 18.3 10 17 10'),
    HoroscopeSign('taurus', 'Телец', 'M 5 4 C 6 8 8.5 10 12 10 C 15.5 10 18 8 19 4 M 7 15 C 7 20.77 17 20.77 17 15 C 17 9.23 7 9.23 7 15'),
    HoroscopeSign('gemini', 'Близнецы', 'M 6 4 C 10 5.5 14 5.5 18 4 M 6 20 C 10 18.5 14 18.5 18 20 M 9.5 5 L 9.5 19 M 14.5 5 L 14.5 19'),
    HoroscopeSign('cancer', 'Рак', 'M 5 9 C 5 11.89 10 11.89 10 9 C 10 6.11 5 6.11 5 9 M 14 15 C 14 17.89 19 17.89 19 15 C 19 12.11 14 12.11 14 15 M 5 8 C 8 4 14 3.5 19 6 M 19 16 C 16 20 10 20.5 5 18'),
    HoroscopeSign('leo', 'Лев', 'M 5 14 C 5 17.46 11 17.46 11 14 C 11 10.54 5 10.54 5 14 M 10.5 12.5 C 9 9 8 4.5 12.5 4.5 C 17 4.5 17 9 15 13 C 13 17 14 20 18 19'),
    HoroscopeSign('virgo', 'Дева', 'M 4 5 C 5.5 5 6 6 6 7 L 6 17 M 6 8 C 6 6 10 5 10 8 L 10 17 M 10 8 C 10 6 14 5 14 8 L 14 16 C 14 18 15.5 20 18 20 M 14 11 C 16 8 19 9.5 18.5 12.5 C 18 15.5 15 18 12 20'),
    HoroscopeSign('libra', 'Весы', 'M 4 20 L 20 20 M 4 16 L 9 16 C 7.5 15 6.5 13.3 6.5 11.3 C 6.5 4.95 17.5 4.95 17.5 11.3 C 17.5 13.3 16.5 15 15 16 L 20 16'),
    HoroscopeSign('scorpio', 'Скорпион', 'M 4 5 C 5.5 5 6 6 6 7 L 6 17 M 6 8 C 6 6 10 5 10 8 L 10 17 M 10 8 C 10 6 14 5 14 8 L 14 16 C 14 18 15 19 17 19 L 20 19 M 18 17 L 20 19 L 18 21'),
    HoroscopeSign('sagittarius', 'Стрелец', 'M 5 19 L 19 5 M 12 5 L 19 5 L 19 12 M 7 12 L 12 17'),
    HoroscopeSign('capricorn', 'Козерог', 'M 4 5 C 6 5 7 7 7 9 L 7 15 M 7 9 C 7 6 12 5 12 9 L 12 16 C 12 19 10.5 20.5 8.5 20.5 M 12 15 C 12 16.76 13.44 18.2 15.2 18.2 C 13.5 18.2 12 17 12 15'),
    HoroscopeSign('aquarius', 'Водолей', 'M 3 10 L 6.5 7 L 10 10 L 13.5 7 L 17 10 L 20.5 7 M 3 17 L 6.5 14 L 10 17 L 13.5 14 L 17 17 L 20.5 14'),
    HoroscopeSign('pisces', 'Рыбы', 'M 6 4 C 9.5 9 9.5 15 6 20 M 18 4 C 14.5 9 14.5 15 18 20 M 5 12 L 19 12'),
  ];
}

const horoscopeTopics = [('general', 'Общий'), ('love', 'Любовь'), ('money', 'Деньги'), ('work', 'Работа')];
