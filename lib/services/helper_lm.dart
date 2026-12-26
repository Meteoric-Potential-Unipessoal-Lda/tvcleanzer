import 'dart:async';
import 'dart:convert';
import 'dart:isolate';
import 'dart:math' as math;
import 'dart:typed_data';

import 'package:flutter/services.dart' show rootBundle;

/// 1.3.351: the helper's language model — a small transformer that turns a question into its
/// meaning (a vector) and finds the nearest way of asking it knows. Runs on the phone itself:
/// no internet, no key, no native library (plain Dart in its own isolate, the same on Android
/// and iPhone). It never writes text, so it cannot invent a button: the answers are ours.
///
/// Made from intfloat/multilingual-e5-small (MIT): half of the layers, the words of the app's 30
/// languages only, taught on tools/assistant/kb.py. File: assets/assistant/words.bin, written by
/// tools/assistant/export.py (see README there).
class HelperLm {
  HelperLm._();
  static final instance = HelperLm._();

  static const _asset = 'assets/assistant/words.bin';

  Future<SendPort?>? _port;
  Isolate? _iso;
  Timer? _idle;

  /// Loads the model; called when the chat opens, so the first answer is quick.
  Future<void> warmUp() async {
    _idle?.cancel();
    await (_port ??= _start());
  }

  Future<SendPort?> _start() async {
    final rx = ReceivePort();
    try {
      final data = await rootBundle.load(_asset);
      final bytes = TransferableTypedData.fromList([data]);
      _iso = await Isolate.spawn(_main, (rx.sendPort, bytes), onError: rx.sendPort, onExit: rx.sendPort);
      final first = await rx.first.timeout(const Duration(seconds: 20));
      if (first is SendPort) return first;
    } catch (_) {
      // no model: the word search still answers
    }
    rx.close();
    return null;
  }

  /// The nearest topics with how near they are (0…1), best first; empty when there is no model.
  Future<List<(String, double)>> ask(String question, {int max = 6}) async {
    _idle?.cancel();
    final port = await (_port ??= _start());
    if (port == null) return const [];
    final rx = ReceivePort();
    port.send((question, max, rx.sendPort));
    try {
      final r = await rx.first.timeout(const Duration(seconds: 12));
      return r is List<(String, double)> ? r : const [];
    } on TimeoutException {
      return const [];
    } finally {
      rx.close();
    }
  }

  /// The chat is closed: the memory goes back to the phone in a minute.
  void release() {
    _idle?.cancel();
    _idle = Timer(const Duration(minutes: 1), () {
      _iso?.kill(priority: Isolate.immediate);
      _iso = null;
      _port = null;
    });
  }

  static void _main((SendPort, TransferableTypedData) a) {
    final m = HelperModel(a.$2.materialize().asUint8List());
    final rx = ReceivePort();
    a.$1.send(rx.sendPort);
    rx.listen((msg) {
      final (String q, int max, SendPort back) = msg as (String, int, SendPort);
      try {
        back.send(m.nearest(q, max));
      } catch (_) {
        back.send(const <(String, double)>[]);
      }
    });
  }
}

/// The model itself; public for the test.
class HelperModel {
  late final int _h, _heads, _pos;
  late final Map<String, int> _ids;
  late final Float32List _score, _embScale, _posEmb, _n0w, _n0b;
  late final Uint8List _emb; // two 4-bit numbers a byte
  int _maxLen = 1;
  final _ls = <_Layer>[];
  late final List<String> _topics;
  late final Uint16List _docTopic;
  late final Int8List _docs;

  HelperModel(Uint8List file) {
    final r = _Reader(file);
    if (r.i32() != 0x314D4C54) throw const FormatException('words.bin');
    final v = r.i32();
    _h = r.i32();
    final layers = r.i32();
    _heads = r.i32();
    final inter = r.i32();
    _pos = r.i32();
    final nTopics = r.i32(), nDocs = r.i32(), h = _h;
    final words = r.text().split('\n');
    _ids = {for (var i = 0; i < words.length; i++) words[i]: i};
    for (final w in words) {
      if (w.length > _maxLen) _maxLen = w.length;
    }
    _score = r.f32(v);
    _embScale = r.f32(v);
    _emb = r.u8(v * h ~/ 2);
    _posEmb = r.f32(_pos * h);
    _n0w = r.f32(h);
    _n0b = r.f32(h);
    for (var i = 0; i < layers; i++) {
      final q = r.lin(h, h), k = r.lin(h, h), va = r.lin(h, h), o = r.lin(h, h);
      final n1w = r.f32(h), n1b = r.f32(h);
      final f1 = r.lin(h, inter), f2 = r.lin(inter, h);
      _ls.add(_Layer(q, k, va, o, n1w, n1b, f1, f2, r.f32(h), r.f32(h)));
    }
    _topics = r.text().split('\n');
    if (_topics.length != nTopics) throw const FormatException('words.bin topics');
    _docTopic = r.u16(nDocs);
    _docs = r.i8(nDocs * h);
  }

  List<String> get topics => _topics;

  /// The question in the pieces the model knows: the likeliest split (Viterbi).
  List<int> tokens(String text) {
    final s = '▁${'query: ${text.toLowerCase()}'.replaceAll(RegExp(r'\s+'), ' ').trim().replaceAll(' ', '▁')}';
    final c = s.runes.map(String.fromCharCode).toList();
    final n = c.length;
    final best = List<double>.filled(n + 1, -1e18)..[0] = 0;
    final from = List<int>.filled(n + 1, 0), id = List<int>.filled(n + 1, 3);
    for (var i = 0; i < n; i++) {
      final b = StringBuffer();
      for (var j = i; j < n && b.length <= _maxLen; j++) {
        b.write(c[j]);
        final w = _ids[b.toString()];
        if (w != null && w > 3 && best[i] + _score[w] > best[j + 1]) {
          best[j + 1] = best[i] + _score[w];
          from[j + 1] = i;
          id[j + 1] = w;
        }
      }
      if (best[i] - 30 > best[i + 1]) {
        best[i + 1] = best[i] - 30;
        from[i + 1] = i;
        id[i + 1] = 3; // a sign it does not know
      }
    }
    final out = <int>[];
    for (var i = n; i > 0; i = from[i]) {
      if (id[i] == 3 && out.isNotEmpty && out.last == 3) continue;
      out.add(id[i]);
    }
    return [0, ...out.reversed.take(_pos - 2), 2];
  }

  /// The meaning of a text: a vector of length 1.
  Float32List embed(String text) {
    final ids = tokens(text);
    final n = ids.length, h = _h;
    var x = Float32List(n * h);
    for (var t = 0; t < n; t++) {
      final w = ids[t], sc = _embScale[w], at = w * h ~/ 2;
      for (var k = 0; k < h; k += 2) {
        final b = _emb[at + (k >> 1)];
        x[t * h + k] = ((b & 15) - 8) * sc + _posEmb[t * h + k];
        x[t * h + k + 1] = ((b >> 4) - 8) * sc + _posEmb[t * h + k + 1];
      }
    }
    _norm(x, n, _n0w, _n0b);
    final hd = h ~/ _heads, div = 1 / math.sqrt(hd);
    final att = Float64List(n);
    for (final l in _ls) {
      final q = l.q.run(x, n), k = l.k.run(x, n), v = l.v.run(x, n);
      final o = Float32List(n * h);
      for (var off = 0; off < h; off += hd) {
        for (var i = 0; i < n; i++) {
          final qi = i * h + off;
          var top = -1e30;
          for (var j = 0; j < n; j++) {
            final kj = j * h + off;
            var s = 0.0;
            for (var d = 0; d < hd; d++) {
              s += q[qi + d] * k[kj + d];
            }
            s *= div;
            att[j] = s;
            if (s > top) top = s;
          }
          var sum = 0.0;
          for (var j = 0; j < n; j++) {
            att[j] = math.exp(att[j] - top);
            sum += att[j];
          }
          for (var j = 0; j < n; j++) {
            final p = att[j] / sum, vj = j * h + off;
            for (var d = 0; d < hd; d++) {
              o[qi + d] += p * v[vj + d];
            }
          }
        }
      }
      final y = l.o.run(o, n);
      for (var i = 0; i < y.length; i++) {
        y[i] += x[i];
      }
      _norm(y, n, l.n1w, l.n1b);
      final f = l.f1.run(y, n);
      for (var i = 0; i < f.length; i++) {
        f[i] = _gelu(f[i]);
      }
      x = l.f2.run(f, n);
      for (var i = 0; i < x.length; i++) {
        x[i] += y[i];
      }
      _norm(x, n, l.n2w, l.n2b);
    }
    final m = Float32List(h);
    for (var i = 0; i < x.length; i++) {
      m[i % h] += x[i];
    }
    var s = 0.0;
    for (final e in m) {
      s += e * e;
    }
    s = 1 / math.sqrt(s + 1e-12);
    for (var k = 0; k < h; k++) {
      m[k] *= s;
    }
    return m;
  }

  /// The topics nearest to a question, best first.
  List<(String, double)> nearest(String text, int max) {
    final e = embed(text);
    final best = List<double>.filled(_topics.length, -1);
    for (var d = 0; d < _docTopic.length; d++) {
      var s = 0.0, l = 0.0;
      final at = d * _h;
      for (var k = 0; k < _h; k++) {
        final w = _docs[at + k];
        s += e[k] * w;
        l += w * w;
      }
      s /= math.sqrt(l);
      if (s > best[_docTopic[d]]) best[_docTopic[d]] = s;
    }
    final order = [for (var t = 0; t < best.length; t++) t]..sort((a, b) => best[b].compareTo(best[a]));
    return [for (final t in order.take(max)) (_topics[t], best[t])];
  }

  void _norm(Float32List x, int n, Float32List w, Float32List b) {
    for (var t = 0; t < n; t++) {
      final at = t * _h;
      var m = 0.0, v = 0.0;
      for (var k = 0; k < _h; k++) {
        m += x[at + k];
      }
      m /= _h;
      for (var k = 0; k < _h; k++) {
        final d = x[at + k] - m;
        v += d * d;
      }
      v = 1 / math.sqrt(v / _h + 1e-12);
      for (var k = 0; k < _h; k++) {
        x[at + k] = (x[at + k] - m) * v * w[k] + b[k];
      }
    }
  }

  /// x · Φ(x), Φ by the usual series (Abramowitz–Stegun 7.1.26, error under 2e-7).
  static double _gelu(double x) {
    final z = x.abs() * 0.7071067811865476;
    final t = 1 / (1 + 0.3275911 * z);
    final e = 1 -
        ((((1.061405429 * t - 1.453152027) * t + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * math.exp(-z * z);
    return x * .5 * (1 + (x < 0 ? -e : e));
  }
}

class _Layer {
  final _Lin q, k, v, o, f1, f2;
  final Float32List n1w, n1b, n2w, n2b;
  _Layer(this.q, this.k, this.v, this.o, this.n1w, this.n1b, this.f1, this.f2, this.n2w, this.n2b);
}

/// A matrix of 8-bit weights with one scale a row.
class _Lin {
  final int inN, outN;
  final Float32List scale, bias;
  final Int8List w;
  _Lin(this.inN, this.outN, this.scale, this.bias, this.w);

  Float32List run(Float32List x, int n) {
    final y = Float32List(n * outN);
    final row = Float32List(inN);
    final r4 = row.buffer.asFloat32x4List(), x4 = x.buffer.asFloat32x4List();
    final q = inN >> 2;
    for (var j = 0; j < outN; j++) {
      final at = j * inN, sc = scale[j];
      for (var k = 0; k < inN; k++) {
        row[k] = w[at + k] * sc;
      }
      for (var t = 0; t < n; t++) {
        final o = t * q;
        var s = Float32x4.zero();
        for (var k = 0; k < q; k++) {
          s += r4[k] * x4[o + k];
        }
        y[t * outN + j] = s.x + s.y + s.z + s.w + bias[j];
      }
    }
    return y;
  }
}

class _Reader {
  final Uint8List b;
  int p = 0;
  _Reader(this.b);

  int i32() {
    p += 4;
    return ByteData.sublistView(b, p - 4, p).getInt32(0, Endian.little);
  }

  Uint8List u8(int n) {
    p += n;
    return Uint8List.sublistView(b, p - n, p);
  }

  Int8List i8(int n) => Int8List.sublistView(u8(n));
  // copies: numbers in the file are not aligned
  Float32List f32(int n) => Uint8List.fromList(u8(n * 4)).buffer.asFloat32List();
  Uint16List u16(int n) => Uint8List.fromList(u8(n * 2)).buffer.asUint16List();
  String text() => utf8.decode(u8(i32()));
  _Lin lin(int i, int o) {
    final s = f32(o), bias = f32(o);
    return _Lin(i, o, s, bias, i8(i * o));
  }
}
