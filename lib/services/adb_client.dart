import 'dart:async';
import 'dart:collection';
import 'dart:convert';
import 'dart:io';
import 'dart:isolate';
import 'dart:math';
import 'dart:typed_data';

import 'package:pointycastle/export.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'demo_tv.dart';
import 'pairing/adb_crypto.dart';

// ─── ADB protocol constants ───────────────────────────────────────────────────

const int _cmdCnxn = 0x4E584E43;
const int _cmdAuth = 0x48545541;
const int _cmdOpen = 0x4E45504F;
const int _cmdOkay = 0x59414B4F;
const int _cmdClse = 0x45534C43;
const int _cmdWrte = 0x45545257;
const int _cmdStls = 0x534C5453; // Wireless debugging: switch to TLS
const int _stlsVersion = 0x01000000;

const int _authToken = 1;
const int _authSignature = 2;
const int _authRsaPublicKey = 3;

const int _adbVersion = 0x01000000; // legacy version → checksums are sent
const int _maxPayload = 1 << 20; // 1 MB

/// DER prefix of a SHA-1 DigestInfo (PKCS#1 v1.5).
const List<int> _sha1DigestInfo = [
  0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
  0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
];

// ─── Exceptions ───────────────────────────────────────────────────────────────

class AdbException implements Exception {
  final String message;
  AdbException(this.message);
  @override
  String toString() => 'AdbException: $message';
}

class AdbAuthException extends AdbException {
  AdbAuthException(super.message);
  @override
  String toString() => 'AdbAuthException: $message';
}

// ─── Message ──────────────────────────────────────────────────────────────────

class _Msg {
  final int cmd, arg0, arg1;
  final Uint8List data;
  _Msg(this.cmd, this.arg0, this.arg1, [Uint8List? data])
      : data = data ?? Uint8List(0);

  Uint8List encode() {
    var sum = 0;
    for (final b in data) {
      sum = (sum + b) & 0xFFFFFFFF;
    }
    final out = Uint8List(24 + data.length);
    final hdr = ByteData.view(out.buffer, 0, 24);
    hdr.setUint32(0, cmd, Endian.little);
    hdr.setUint32(4, arg0, Endian.little);
    hdr.setUint32(8, arg1, Endian.little);
    hdr.setUint32(12, data.length, Endian.little);
    hdr.setUint32(16, sum, Endian.little);
    hdr.setUint32(20, cmd ^ 0xFFFFFFFF, Endian.little);
    out.setAll(24, data);
    return out;
  }
}

class _Keys {
  final BigInt n, e, d;
  _Keys(this.n, this.e, this.d);
}

Uint8List _cString(String s) => Uint8List.fromList(utf8.encode('$s\x00'));

// ─── ADB client ───────────────────────────────────────────────────────────────

/// Minimal ADB client over TCP (port 5555, "ADB over network").
///
///   final adb = AdbClient(host: '192.168.1.100');
///   await adb.connect();              // RSA auth; TV may ask "Allow debugging?"
///   final out = await adb.shell('pm list packages');
///   adb.close();
///
/// Incoming messages go into a single queue that is read in order, so nothing
/// is lost when several messages arrive in one TCP chunk.
class AdbClient {
  final String host;
  final int port;

  AdbClient({required this.host, this.port = 5555});

  /// The client for a TV: the built-in demo TV answers from memory.
  static AdbClient open({required String host, int port = 5555}) =>
      host == DemoTv.host ? DemoAdbClient() : AdbClient(host: host, port: port);

  Socket? _sock;
  StreamSubscription<Uint8List>? _sockSub;
  final List<int> _buf = [];
  final Queue<_Msg> _inbox = Queue<_Msg>();
  Completer<void>? _waiter;
  Object? _sockError;
  bool _sockClosed = false;
  int _nextLocalId = 1;
  int _peerMaxData = 4096; // from the TV's CNXN; safe default for old adbd

  /// Bytes per WRTE when uploading: every packet waits for the TV's OKAY, so bigger packets
  /// mean far fewer round trips (a 100 MB APK in 64 KB packets was 1,600 waits; with old
  /// adbd's 4 KB, 25,000). Never more than the TV accepts.
  int get _uploadChunk => min(_peerMaxData, 256 * 1024);

  // ── Public API ──────────────────────────────────────────────────────────────

  /// Connects and authenticates; returns the device banner properties.
  /// The first time this phone connects, the TV shows an "Allow debugging?"
  /// dialog; we wait up to [pairingTimeout] for the user to accept it.
  Future<Map<String, String>> connect({
    Duration timeout = const Duration(seconds: 10),
    Duration pairingTimeout = const Duration(seconds: 60),
    void Function()? onAwaitingApproval,
  }) async {
    final keys = await _keys();

    _sock = await Socket.connect(host, port, timeout: timeout);
    _sock!.setOption(SocketOption.tcpNoDelay, true);
    _sockSub = _sock!.listen(
      _onData,
      onError: (Object e) {
        _sockError = e;
        _wake();
      },
      onDone: () {
        _sockClosed = true;
        _wake();
      },
      cancelOnError: true,
    );

    _send(_Msg(_cmdCnxn, _adbVersion, _maxPayload, _cString('host::')));

    var msg = await _read(timeout,
        'TV did not respond. Make sure network debugging is enabled.');
    if (msg.cmd == _cmdStls) {
      // Wireless debugging (Android 11+): TLS with our paired certificate.
      await _startTls();
      msg = await _read(timeout, 'TV did not accept the paired key. Pair again.');
    }
    if (msg.cmd == _cmdCnxn) return _parseCnxn(msg); // auth disabled on TV / TLS done
    if (msg.cmd != _cmdAuth || msg.arg0 != _authToken) {
      throw AdbAuthException(
          'Expected AUTH token, got 0x${msg.cmd.toRadixString(16)}');
    }

    // Known key → TV answers CNXN. Unknown key → TV sends a new token.
    _send(_Msg(_cmdAuth, _authSignature, 0, _sign(msg.data, keys)));
    msg = await _read(timeout, 'No auth response from TV.');
    if (msg.cmd == _cmdCnxn) return _parseCnxn(msg);

    if (msg.cmd == _cmdAuth && msg.arg0 == _authToken) {
      _send(_Msg(_cmdAuth, _authRsaPublicKey, 0, _androidPublicKey(keys)));
      // the TV now shows «Allow USB debugging?»: the onboarding tells the owner what to press
      onAwaitingApproval?.call();
      msg = await _read(pairingTimeout,
          'Timed out waiting for approval on the TV. Tap "Allow" and try again.');
      if (msg.cmd == _cmdCnxn) return _parseCnxn(msg);
      throw AdbAuthException('TV rejected the connection.');
    }

    throw AdbAuthException(
        'Unexpected auth response: 0x${msg.cmd.toRadixString(16)}');
  }

  Future<void> _startTls() async {
    final id = await tlsIdentity();
    _send(_Msg(_cmdStls, _stlsVersion, 0));
    await _sock!.flush();
    _sockSub?.pause(); // the plain-text stream stops here
    final ctx = SecurityContext(withTrustedRoots: false)
      ..useCertificateChainBytes(utf8.encode(id.certPem))
      ..usePrivateKeyBytes(utf8.encode(id.keyPem));
    final secure = await SecureSocket.secure(_sock!,
        host: host, context: ctx, onBadCertificate: (_) => true);
    _buf.clear();
    _sock = secure;
    _sockSub = secure.listen(
      _onData,
      onError: (Object e) {
        _sockError = e;
        _wake();
      },
      onDone: () {
        _sockClosed = true;
        _wake();
      },
      cancelOnError: true,
    );
  }

  /// Our RSA key as a TLS client identity (Wireless debugging) and the
  /// ADB public key string sent during pairing.
  static Future<AdbIdentity>? _identity;
  static Future<AdbIdentity> tlsIdentity() => _identity ??= () async {
        final k = await _keys();
        final (cert, _) = AdbCrypto.selfSignedCert(k.n, k.e, k.d);
        final pkcs8 = AdbCrypto.pkcs8(k.n, k.e, k.d);
        return AdbIdentity(
          certDer: cert,
          pkcs8: pkcs8,
          pkcs1: AdbCrypto.pkcs1(k.n, k.e, k.d),
          publicKey: _androidPublicKey(k),
          certPem: AdbCrypto.pem('CERTIFICATE', cert),
          keyPem: AdbCrypto.pem('PRIVATE KEY', pkcs8),
        );
      }().catchError((Object e) {
        _identity = null;
        throw e;
      });

  String? _shim;
  String? _setShim;
  /// `settings` as a command of its own: at the start, or after ; | & ( and the like.
  static final _setWord = RegExp(r'(^|[;|&({]\s*|\bthen\s+|\bdo\s+|\belse\s+)settings\s');
  static final _shimWords = RegExp(r'\b(head|tail|wc)\b');

  /// head -N [file], tail -N and wc -c for a shell that has none of them (mksh builtins, cat,
  /// dd and grep only). wc -c: dd reports «N bytes transferred», the number comes first.
  static const _shimText =
      r'head(){ n=${1#-}; if [ -n "$2" ]; then head -$n < "$2"; return; fi; i=0; '
      r'while [ $i -lt $n ] && IFS= read -r l; do print -r -- "$l"; i=$((i+1)); done; cat >/dev/null; }; '
      r'tail(){ n=${1#-}; set -A a; c=0; while IFS= read -r l; do a[$((c%n))]=$l; c=$((c+1)); done; '
      r'i=0; [ $c -gt $n ] && i=$((c-n)); while [ $i -lt $c ]; do print -r -- "${a[$((i%n))]}"; i=$((i+1)); done; }; '
      r'wc(){ dd of=/dev/null 2>&1 | grep bytes; }; ';

  /// Runs [command] via the `shell:` service and returns its full output.
  /// [timeout] is an inactivity timeout between messages.
  Future<String> shell(String command,
      {Duration timeout = const Duration(seconds: 30)}) async {
    // 1.3.212: Android 5 ships a shell without head, tail and wc (a Philips QM152E: «head: not
    // found», memory 0 МБ, free space 0 МБ, «Фото не дошло до телевизора целиком» — every one
    // of them a command of ours that ended in a tool the TV does not have). Asked once per
    // connection; where they are missing, the same names are defined as shell functions.
    if (_shim == null && _shimWords.hasMatch(command)) {
      _shim = '';
      try {
        final has = await shell('command -v head >/dev/null 2>&1 && command -v tail >/dev/null 2>&1 '
            '&& command -v wc >/dev/null 2>&1 && echo tools-ok');
        if (!has.contains('tools-ok')) _shim = _shimText;
      } catch (_) {}
    }
    final shim = _shim ?? '';
    if (shim.isNotEmpty && _shimWords.hasMatch(command)) command = '$shim$command';
    // 1.3.301: a box whose `settings` cannot be run by the shell (KinHank BA003, Android 11:
    // «sh: settings: can't execute: Permission denied», while `cmd settings` and `content query`
    // answer). Asked for alone, such a command is closed before it starts — «TV refused the
    // command» — and the scan, the setup and the launcher's Home service all stopped on it.
    // Asked once per connection; where it cannot run, the word itself is rewritten to `cmd settings`.
    // 1.3.302: rewritten, not a shell function put in front (1.3.301): this box also closes any
    // command that BEGINS with «settings», and the function's own text began with it — «TV refused
    // the command: settings(){ cmd settings "$@"; }; settings get secure …» in the owner's report.
    if (_setShim == null && _setWord.hasMatch(command)) {
      _setShim = '';
      try {
        // refused outright counts too: then only `cmd` can tell whether there is a way round
        var own = 'rc=126';
        try {
          own = await shell('true; settings get global device_provisioned >/dev/null 2>&1; echo rc=\$?');
        } on AdbException catch (_) {}
        if (RegExp(r'rc=12[67]').hasMatch(own)) {
          final viaCmd = await shell('cmd settings get global device_provisioned >/dev/null 2>&1; echo rc=\$?');
          if (viaCmd.contains('rc=0')) _setShim = 'cmd';
        }
      } catch (_) {}
    }
    final setShim = _setShim ?? '';
    if (setShim.isNotEmpty) command = command.replaceAllMapped(_setWord, (m) => '${m[1]}cmd settings ');
    final localId = _nextLocalId++;
    _send(_Msg(_cmdOpen, localId, 0, _cString('shell:$command')));

    int? remoteId;
    final out = BytesBuilder(copy: false);
    while (true) {
      final m = await _read(timeout, 'Shell command timed out: $command');
      if (m.arg1 != localId) continue; // belongs to another stream
      switch (m.cmd) {
        case _cmdOkay:
          remoteId ??= m.arg0;
        case _cmdWrte:
          remoteId ??= m.arg0;
          out.add(m.data);
          _send(_Msg(_cmdOkay, localId, remoteId));
        case _cmdClse:
          if (remoteId == null) {
            throw AdbException('TV refused the command: $command');
          }
          return utf8.decode(out.takeBytes(), allowMalformed: true);
      }
    }
  }

  /// Runs [command] via the `exec:` service and returns its raw output bytes
  /// (`adb exec-out`: no terminal in between, so binary data such as a
  /// `screencap -p` PNG arrives intact).
  Future<Uint8List> execOut(String command,
      {Duration timeout = const Duration(seconds: 30)}) async {
    final localId = _nextLocalId++;
    _send(_Msg(_cmdOpen, localId, 0, _cString('exec:$command')));
    int? remoteId;
    final out = BytesBuilder(copy: false);
    while (true) {
      final m = await _read(timeout, 'Command timed out: $command');
      if (m.arg1 != localId) continue;
      switch (m.cmd) {
        case _cmdOkay:
          remoteId ??= m.arg0;
        case _cmdWrte:
          remoteId ??= m.arg0;
          out.add(m.data);
          _send(_Msg(_cmdOkay, localId, remoteId));
        case _cmdClse:
          if (remoteId == null) throw AdbException('TV refused the command: $command');
          return out.takeBytes();
      }
    }
  }

  /// Runs [command] via the `exec:` service and streams [input] to its stdin,
  /// e.g. `cmd package install -S <size>` with the APK bytes (Android 7+).
  /// Returns everything the command printed.
  /// [onProgress] gets the bytes sent so far (throttled); [answerTimeout] is how long the
  /// command may stay silent after the upload (an install of a big app: verification and
  /// dex compilation on a slow TV can take minutes).
  Future<String> execWithInput(String command, Uint8List input,
      {Duration timeout = const Duration(seconds: 60),
      Duration? answerTimeout,
      void Function(int sent)? onProgress}) async {
    final localId = _nextLocalId++;
    _send(_Msg(_cmdOpen, localId, 0, _cString('exec:$command')));
    final out = BytesBuilder(copy: false);

    // Wait for the stream to open.
    int? remoteId;
    while (remoteId == null) {
      final m = await _read(timeout, 'Command timed out: $command');
      if (m.arg1 != localId) continue;
      if (m.cmd == _cmdOkay) {
        remoteId = m.arg0;
      } else if (m.cmd == _cmdClse) {
        throw AdbException('TV refused the command: $command');
      }
    }

    // Send the data chunk by chunk; every WRTE must be acknowledged with OKAY.
    final chunk = _uploadChunk;
    var off = 0;
    var told = 0;
    while (off < input.length) {
      final end = min(off + chunk, input.length);
      _send(_Msg(_cmdWrte, localId, remoteId, Uint8List.sublistView(input, off, end)));
      off = end;
      while (true) {
        final m = await _read(timeout, 'Upload timed out: $command');
        if (m.arg1 != localId) continue;
        if (m.cmd == _cmdOkay) break;
        if (m.cmd == _cmdWrte) {
          out.add(m.data);
          _send(_Msg(_cmdOkay, localId, remoteId));
        } else if (m.cmd == _cmdClse) {
          return utf8.decode(out.takeBytes(), allowMalformed: true); // ended early
        }
      }
      if (onProgress != null && (off - told >= 512 * 1024 || off == input.length)) {
        told = off;
        onProgress(off);
      }
    }

    // Read the command's answer until the TV closes the stream.
    while (true) {
      final m = await _read(answerTimeout ?? timeout, 'Command timed out: $command');
      if (m.arg1 != localId) continue;
      if (m.cmd == _cmdWrte) {
        out.add(m.data);
        _send(_Msg(_cmdOkay, localId, remoteId));
      } else if (m.cmd == _cmdClse) {
        return utf8.decode(out.takeBytes(), allowMalformed: true);
      }
    }
  }

  /// Streams [input] into [command]'s stdin and closes the stream, like
  /// `adb exec-in`: closing is what gives the command its end-of-file
  /// (`cat > file` would otherwise wait forever). No output is returned —
  /// check the result with a separate command (e.g. the file size).
  Future<void> execIn(String command, Uint8List input,
          {Duration timeout = const Duration(seconds: 90), void Function(int sent)? onProgress}) =>
      execInStream(command, Stream.value(input), timeout: timeout, onProgress: onProgress);

  /// [execIn] from a stream (a big video read from disk piece by piece: it never has to fit
  /// in the phone's memory).
  Future<void> execInStream(String command, Stream<List<int>> input,
      {Duration timeout = const Duration(seconds: 90), void Function(int sent)? onProgress}) async {
    final localId = _nextLocalId++;
    _send(_Msg(_cmdOpen, localId, 0, _cString('exec:$command')));

    int? remoteId;
    while (remoteId == null) {
      final m = await _read(timeout, 'Command timed out: $command');
      if (m.arg1 != localId) continue;
      if (m.cmd == _cmdOkay) {
        remoteId = m.arg0;
      } else if (m.cmd == _cmdClse) {
        throw AdbException('TV refused the command: $command');
      }
    }
    final rid = remoteId;

    final chunk = _uploadChunk;
    var told = 0;
    var sent = 0;
    Future<void> put(Uint8List piece) async {
      _send(_Msg(_cmdWrte, localId, rid, piece));
      sent += piece.length;
      while (true) {
        final m = await _read(timeout, 'Upload timed out: $command');
        if (m.arg1 != localId) continue;
        if (m.cmd == _cmdOkay) break;
        if (m.cmd == _cmdWrte) {
          _send(_Msg(_cmdOkay, localId, rid));
        } else if (m.cmd == _cmdClse) {
          throw AdbException('The TV closed the upload early: $command');
        }
      }
      if (onProgress != null && sent - told >= 512 * 1024) {
        told = sent;
        onProgress(sent);
      }
    }

    // pieces of exactly [chunk] bytes, whatever sizes the stream hands us
    final pending = BytesBuilder(copy: false);
    await for (final data in input) {
      var d = data is Uint8List ? data : Uint8List.fromList(data);
      if (pending.isEmpty && d.length >= chunk) {
        var off = 0;
        while (d.length - off >= chunk) {
          await put(Uint8List.sublistView(d, off, off + chunk));
          off += chunk;
        }
        d = Uint8List.sublistView(d, off);
      }
      pending.add(d);
      while (pending.length >= chunk) {
        final all = pending.takeBytes();
        var off = 0;
        while (all.length - off >= chunk) {
          await put(Uint8List.sublistView(all, off, off + chunk));
          off += chunk;
        }
        if (off < all.length) pending.add(Uint8List.sublistView(all, off));
      }
    }
    if (pending.isNotEmpty) await put(pending.takeBytes());
    onProgress?.call(sent);

    // Close our side: the TV closes the command's stdin, the command finishes.
    _send(_Msg(_cmdClse, localId, rid));
    try {
      while (true) {
        final m = await _read(const Duration(seconds: 5), 'close');
        if (m.arg1 == localId && m.cmd == _cmdClse) break;
      }
    } on AdbException {
      // Some adbd versions don't answer the close: the data is already there.
    }
  }

  /// Opens a long-lived stream to [service] (e.g. `shell:` for an interactive shell with a
  /// terminal on the TV, like `adb shell`). Use a separate client for it: the stream reads
  /// every message of this connection.
  Future<AdbStream> openStream(String service,
      {Duration timeout = const Duration(seconds: 10)}) async {
    final localId = _nextLocalId++;
    _send(_Msg(_cmdOpen, localId, 0, _cString(service)));
    int? remoteId;
    while (remoteId == null) {
      final m = await _read(timeout, 'The TV did not open $service');
      if (m.arg1 != localId) continue;
      if (m.cmd == _cmdOkay) {
        remoteId = m.arg0;
      } else if (m.cmd == _cmdClse) {
        throw AdbException('TV refused: $service');
      }
    }
    final st = AdbStream._(this, localId, remoteId);
    st._pump();
    return st;
  }

  void close() {
    _sockSub?.cancel();
    _sock?.destroy();
    _sock = null;
    _sockClosed = true;
    _wake();
  }

  // ── Socket plumbing ─────────────────────────────────────────────────────────

  void _send(_Msg msg) => _sock?.add(msg.encode());

  void _onData(Uint8List chunk) {
    _buf.addAll(chunk);
    while (_buf.length >= 24) {
      final hdr = ByteData.sublistView(Uint8List.fromList(_buf.sublist(0, 24)));
      final cmd = hdr.getUint32(0, Endian.little);
      final magic = hdr.getUint32(20, Endian.little);
      final len = hdr.getUint32(12, Endian.little);
      if (magic != (cmd ^ 0xFFFFFFFF) || len > _maxPayload) {
        _sockError = AdbException('Corrupted ADB stream');
        _wake();
        close();
        return;
      }
      if (_buf.length < 24 + len) break;
      final data = Uint8List.fromList(_buf.sublist(24, 24 + len));
      _buf.removeRange(0, 24 + len);
      _inbox.add(_Msg(cmd, hdr.getUint32(4, Endian.little),
          hdr.getUint32(8, Endian.little), data));
    }
    _wake();
  }

  void _wake() {
    final w = _waiter;
    if (w != null && !w.isCompleted) w.complete();
  }

  Future<_Msg> _read(Duration timeout, String timeoutMessage) async {
    final deadline = DateTime.now().add(timeout);
    while (true) {
      if (_inbox.isNotEmpty) return _inbox.removeFirst();
      if (_sockError != null) throw AdbException('Connection error: $_sockError');
      if (_sockClosed) throw AdbException('TV closed the connection.');
      final left = deadline.difference(DateTime.now());
      if (left <= Duration.zero) throw AdbException(timeoutMessage);
      final w = _waiter = Completer<void>();
      try {
        await w.future.timeout(left);
      } on TimeoutException {
        throw AdbException(timeoutMessage);
      } finally {
        _waiter = null;
      }
    }
  }

  Map<String, String> _parseCnxn(_Msg msg) {
    if (msg.arg1 > 0) _peerMaxData = msg.arg1;
    // Banner: "device::ro.product.name=…;ro.product.model=…;features=…"
    final raw =
        utf8.decode(msg.data, allowMalformed: true).replaceAll('\x00', '');
    final body = raw.contains('::') ? raw.split('::').last : raw;
    final props = <String, String>{};
    for (final part in body.split(';')) {
      final eq = part.indexOf('=');
      if (eq > 0) {
        props[part.substring(0, eq).trim()] = part.substring(eq + 1).trim();
      }
    }
    return props;
  }

  // ── Signing ─────────────────────────────────────────────────────────────────
  //
  // adbd verifies with RSA_verify(NID_sha1, token, …): the 20-byte token is
  // used AS the digest, it must not be hashed again. So we build the
  // PKCS#1 v1.5 block by hand: 00 01 FF…FF 00 DigestInfo(SHA-1) token.

  static Uint8List _sign(Uint8List token, _Keys k) {
    const len = 256; // 2048-bit key
    final t = [..._sha1DigestInfo, ...token];
    final em = Uint8List(len);
    em[1] = 0x01;
    final sep = len - t.length - 1;
    for (var i = 2; i < sep; i++) {
      em[i] = 0xFF;
    }
    em.setAll(sep + 1, t);
    return _toBytes(_fromBytes(em).modPow(k.d, k.n), len);
  }

  static BigInt _fromBytes(List<int> bytes) {
    var r = BigInt.zero;
    for (final b in bytes) {
      r = (r << 8) | BigInt.from(b);
    }
    return r;
  }

  static Uint8List _toBytes(BigInt v, int len) {
    final out = Uint8List(len);
    final mask = BigInt.from(0xFF);
    for (var i = len - 1; i >= 0; i--) {
      out[i] = (v & mask).toInt();
      v >>= 8;
    }
    return out;
  }

  // ── Keys ────────────────────────────────────────────────────────────────────
  //
  // One RSA-2048 key per phone install, kept in SharedPreferences. The TV
  // remembers it after "Always allow", so later connections need no dialog.

  static const _kN = 'adb_rsa_n';
  static const _kE = 'adb_rsa_e';
  static const _kD = 'adb_rsa_d';

  static Future<_Keys>? _keysFuture;

  /// Creates the RSA key ahead of time (first launch: a few seconds of work in
  /// a background isolate), so the first TV connection is fast.
  static Future<void> warmUp() => _keys();

  /// Whether this install already has its ADB key.
  static Future<bool> hasKeys() async {
    try {
      final sp = await SharedPreferences.getInstance();
      return sp.getString(_kN) != null;
    } catch (_) {
      return false;
    }
  }

  static Future<_Keys> _keys() =>
      _keysFuture ??= _loadOrGenerateKeys().catchError((Object e) {
        _keysFuture = null;
        throw e;
      });

  static Future<_Keys> _loadOrGenerateKeys() async {
    final sp = await SharedPreferences.getInstance();
    final n = sp.getString(_kN), e = sp.getString(_kE), d = sp.getString(_kD);
    if (n != null && e != null && d != null) {
      return _Keys(BigInt.parse(n, radix: 36), BigInt.parse(e, radix: 36),
          BigInt.parse(d, radix: 36));
    }
    // Key generation takes a few seconds in pure Dart — keep it off the UI thread.
    final parts = await Isolate.run(_generateKeyPair);
    await sp.setString(_kN, parts[0].toRadixString(36));
    await sp.setString(_kE, parts[1].toRadixString(36));
    await sp.setString(_kD, parts[2].toRadixString(36));
    return _Keys(parts[0], parts[1], parts[2]);
  }

  static List<BigInt> _generateKeyPair() {
    final seed = Random.secure();
    final rng = FortunaRandom()
      ..seed(KeyParameter(
          Uint8List.fromList(List.generate(32, (_) => seed.nextInt(256)))));
    final gen = RSAKeyGenerator()
      ..init(ParametersWithRandom(
          RSAKeyGeneratorParameters(BigInt.from(65537), 2048, 64), rng));
    final pair = gen.generateKeyPair();
    final priv = pair.privateKey as RSAPrivateKey;
    return [priv.modulus!, BigInt.from(65537), priv.privateExponent!];
  }

  // ── Android public key format ───────────────────────────────────────────────
  //
  // AOSP RSAPublicKey struct, little-endian:
  //   uint32 len (=64 words) | uint32 n0inv | uint32 n[64] | uint32 rr[64] | uint32 e
  // base64-encoded, followed by " user@host" and a NUL.

  static Uint8List _androidPublicKey(_Keys k) {
    const words = 64;
    final mask = BigInt.from(0xFFFFFFFF);
    final rr = (BigInt.one << 4096) % k.n; // R^2 mod n, R = 2^2048

    final bd = ByteData(4 + 4 + words * 4 * 2 + 4);
    var off = 0;
    void put(int v) {
      bd.setUint32(off, v, Endian.little);
      off += 4;
    }

    put(words);
    put(_n0inv((k.n & mask).toInt()));
    var t = k.n;
    for (var i = 0; i < words; i++, t >>= 32) {
      put((t & mask).toInt());
    }
    t = rr;
    for (var i = 0; i < words; i++, t >>= 32) {
      put((t & mask).toInt());
    }
    put(k.e.toInt());

    return _cString('${base64.encode(bd.buffer.asUint8List())} TVCleanzer@phone');
  }

  /// -n0^-1 mod 2^32 (Newton iteration, 5 rounds = 32 bits).
  static int _n0inv(int n0) {
    final n = BigInt.from(n0);
    final m = BigInt.one << 32;
    var x = BigInt.one;
    for (var i = 0; i < 5; i++) {
      x = (x * (BigInt.two - n * x)) % m;
    }
    return ((m - x) % m).toInt();
  }
}

class AdbIdentity {
  final Uint8List certDer, pkcs8, pkcs1, publicKey;
  final String certPem, keyPem;
  const AdbIdentity({
    required this.certDer,
    required this.pkcs8,
    required this.pkcs1,
    required this.publicKey,
    required this.certPem,
    required this.keyPem,
  });
}


/// A long-lived ADB stream ([AdbClient.openStream]): bytes from the TV arrive on [data],
/// [write] sends bytes (one packet at a time, each acknowledged by the TV).
class AdbStream {
  AdbStream._(this._c, this._local, this._remote);

  final AdbClient _c;
  final int _local;
  final int _remote;
  final _data = StreamController<Uint8List>();
  final Queue<Uint8List> _pending = Queue<Uint8List>();
  Completer<void>? _ack;
  bool _closed = false;

  Stream<Uint8List> get data => _data.stream;
  bool get isClosed => _closed;

  void _pump() async {
    try {
      while (!_closed) {
        final m = await _c._read(const Duration(days: 1), 'idle');
        if (m.arg1 != _local) continue;
        if (m.cmd == _cmdWrte) {
          _data.add(m.data);
          _c._send(_Msg(_cmdOkay, _local, _remote));
        } else if (m.cmd == _cmdOkay) {
          _ack?.complete();
          _ack = null;
        } else if (m.cmd == _cmdClse) {
          break;
        }
      }
    } catch (e) {
      if (!_closed) _data.addError(e);
    }
    _finish();
  }

  /// One write after another (1.3.118): writes made at once (the mouse sends a line every
  /// 16 ms) all woke on the same OKAY, sent together and lost track of their OKAYs — on a slow
  /// network (Haier, Android 11) the pointer then stood still for up to 15 s.
  Future<void> _tail = Future<void>.value();

  /// Sends [bytes]; resolves when the TV has taken them. [chunk]: bytes per ADB message (a
  /// bulk stream such as screen mirroring wants the TV's maximum, not 4 KB).
  Future<void> write(List<int> bytes, {int chunk = 4096}) {
    final f = _tail.then((_) => _write(bytes, chunk));
    _tail = f.catchError((_) {});
    return f;
  }

  Future<void> _write(List<int> bytes, int chunk) async {
    if (_closed) throw AdbException('TV closed the connection.');
    final max = min(_c._peerMaxData, chunk);
    for (var off = 0; off < bytes.length; off += max) {
      final end = min(off + max, bytes.length);
      _pending.add(bytes is Uint8List ? Uint8List.sublistView(bytes, off, end) : Uint8List.fromList(bytes.sublist(off, end)));
    }
    while (_pending.isNotEmpty) {
      while (_ack != null) {
        await _ack!.future;
      }
      if (_closed) throw AdbException('TV closed the connection.');
      final a = _ack = Completer<void>();
      _c._send(_Msg(_cmdWrte, _local, _remote, _pending.removeFirst()));
      await a.future.timeout(const Duration(seconds: 15), onTimeout: () {
        _ack = null;
      });
    }
  }

  void _finish() {
    if (_closed) return;
    _closed = true;
    _ack?.complete();
    _ack = null;
    _data.close();
  }

  /// Ends the stream and the connection under it.
  void close() {
    if (!_closed) {
      try {
        _c._send(_Msg(_cmdClse, _local, _remote));
      } catch (_) {}
    }
    _finish();
    _c.close();
  }
}
