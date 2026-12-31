import 'dart:async';
import 'dart:io';

import 'package:shared_preferences/shared_preferences.dart';

import '../models/tv_device.dart';
import 'adb_package_manager.dart';
import 'app_log.dart';
import 'manual_tvs.dart';

// ─── TV Discovery via ADB port 5555 ──────────────────────────────────────────

/// Scans the local Wi-Fi subnet for hosts with ADB port 5555 open,
/// then authenticates via ADB to retrieve device information.
///
/// Option A — no TV app required. TV just needs:
///   Settings → Developer Options → ADB over network → ON
class TvDiscovery {
  static const int _adbPort      = 5555;
  static const int _concurrency  = 32;  // parallel port-check sockets
  static const Duration _portTimeout = Duration(milliseconds: 500);
  // Long enough for the user to tap "Allow" on the TV on first connect.
  static const Duration _adbTimeout  = Duration(seconds: 75);

  final AdbPackageManager _adb;
  TvDiscovery(this._adb);

  /// Yields discovered [TvDevice] objects as they are found.
  /// Completes when all IPs in the subnet have been probed.
  Stream<TvDevice> discover() async* {
    final subnet = await _subnetBase();
    // Candidate hosts: the phone's /24 (1-254 without the router .1) plus the addresses
    // the owner typed in by hand (another subnet, a mesh node, a wider network).
    final cands = <(String, int)>[
      if (subnet != null) for (var i = 2; i <= 254; i++) ('$subnet$i', _adbPort),
    ];
    for (final m in await ManualTvs.load()) {
      if (!cands.contains(m)) cands.add(m);
    }
    await _withoutOwn(cands);
    if (cands.isEmpty) return;

    // ── Phase 1: parallel port check ────────────────────────────────────────
    final open = await openPorts(cands);

    // ── Phase 2: ADB connect to each responding host ─────────────────────────
    for (final (ip, port) in open) {
      try {
        final device = await _adb
            .getDeviceInfo(ip, port: port)
            .timeout(_adbTimeout);
        yield device;
      } catch (e) {
        // Not an ADB device or auth failed: skip, but keep it for reports
        AppLog.error('connect $ip', e);
      }
    }
  }

  // ── Helpers ──────────────────────────────────────────────────────────────

  /// Candidate hosts for a search: the phone's /24 plus addresses typed in by hand.
  static Future<List<(String, int)>> candidates() async {
    final subnet = await subnetBase();
    final cands = <(String, int)>[
      if (subnet != null) for (var i = 2; i <= 254; i++) ('$subnet$i', _adbPort),
    ];
    for (final m in await ManualTvs.load()) {
      if (!cands.contains(m)) cands.add(m);
    }
    await _withoutOwn(cands);
    return cands;
  }

  /// Hosts among [cands] with the ADB port open (one quick pass).
  static Future<List<(String, int)>> openPorts(List<(String, int)> cands) async {
    // Addresses typed in by hand get a longer look, and first: a VPN on the phone and on the TV
    // (Boom Indonesia, iPhone): the search never found the TV while «Ввести IP» connected at
    // once — and after a restart the saved TV was gone again, its 0.5 s probe too short.
    final manual = (await ManualTvs.load()).toSet();
    final open = <(String, int)>[];
    await Future.wait([
      for (final c in cands.where(manual.contains))
        isPortOpen(c.$1, c.$2, timeout: _manualTimeout).then((ok) { if (ok) open.add(c); }),
    ]);
    await _inBatches(cands.where((c) => !manual.contains(c)).toList(), _concurrency, (c) async {
      if (await isPortOpen(c.$1, c.$2)) open.add(c);
    });
    return open;
  }

  static const Duration _manualTimeout = Duration(seconds: 3);

  /// A VPN is up on the phone (its traffic may not reach the home network).
  static bool _vpnSaid = false;

  static Future<bool> vpnActive() async {
    try {
      final ifaces = await NetworkInterface.list(type: InternetAddressType.any);
      const vpn = ['tun', 'utun', 'ipsec', 'ppp', 'wg', 'tap', 'wireguard', 'openvpn', 'tailscale'];
      // 1.3.335: a real tunnel address only. iOS 27 keeps system tunnels with link-local or
      // 192.0.0.x addresses, and ipsec* is Wi-Fi calling there: «VPN включён» with every VPN,
      // blocker and relay removed (Ruslan, iPhone, iOS 27.2.1)
      bool real(InternetAddress a) =>
          a.type == InternetAddressType.IPv4 && !a.address.startsWith('169.254.') && !a.address.startsWith('192.0.0.');
      for (final i in ifaces) {
        final n = i.name.toLowerCase();
        final hit = n.startsWith('utun')
            ? i.addresses.any(real) // iOS keeps utun0..3 for the system
            : n.startsWith('ipsec')
                ? !Platform.isIOS && i.addresses.any(real)
                : vpn.any(n.startsWith) && i.addresses.isNotEmpty;
        if (hit) {
          if (!_vpnSaid) {
            _vpnSaid = true;
            AppLog.error('vpn', '${i.name}: ${i.addresses.map((a) => a.address).join(', ')}');
          }
          return true;
        }
      }
      return false;
    } catch (_) {
      return false;
    }
  }

  static Future<bool> isPortOpen(String ip, int port, {Duration? timeout}) async {
    try {
      final sock = await Socket.connect(ip, port, timeout: timeout ?? _portTimeout);
      sock.destroy();
      return true;
    } catch (_) {
      return false;
    }
  }

  /// Base of the phone's (or PC's) Wi-Fi /24 subnet, e.g. "192.168.1.".
  /// Uses dart:io directly (no plugin): prefers Wi-Fi interfaces
  /// (en*/wlan*) and skips cellular, VPN and virtual ones.
  static const _ownKey = 'hide_own_device';

  /// Addresses of this very device.
  static Future<Set<String>> ownIps() async {
    try {
      return {
        for (final i in await NetworkInterface.list(type: InternetAddressType.IPv4))
          for (final a in i.addresses) a.address,
      };
    } catch (_) {
      return const {};
    }
  }

  /// 1.3.373: a phone with network debugging on finds itself; «Убрать из списка» held only until the
  /// next search (TheKniaz, 30.12.2026). Once removed it stays away. Not hidden by itself: the app also
  /// runs on boxes and cleans the one it is on.
  static Future<void> hideIfOwn(String ip) async {
    if (!(await ownIps()).contains(ip)) return;
    try {
      await (await SharedPreferences.getInstance()).setBool(_ownKey, true);
    } catch (_) {}
  }

  static Future<void> _withoutOwn(List<(String, int)> cands) async {
    try {
      if ((await SharedPreferences.getInstance()).getBool(_ownKey) != true) return;
      final own = await ownIps();
      cands.removeWhere((c) => own.contains(c.$1));
    } catch (_) {}
  }

  Future<String?> _subnetBase() => subnetBase();

  static Future<String?> subnetBase() async {
    List<NetworkInterface> ifaces;
    try {
      ifaces = await NetworkInterface.list(type: InternetAddressType.IPv4);
    } catch (_) {
      return null;
    }
    const skip = ['lo', 'pdp_ip', 'rmnet', 'ccmni', 'utun', 'ipsec', 'tun',
                  'bridge', 'vmnet', 'awdl', 'llw', 'p2p',
                  // Windows: virtual / VPN adapters
                  'vethernet', 'virtualbox', 'vmware', 'hyper-v', 'bluetooth',
                  'tailscale', 'zerotier', 'radmin', 'hamachi', 'openvpn',
                  'wireguard', 'npcap', 'teredo', 'isatap'];
    // Phone: en*/wlan*; Windows: "Wi-Fi", "Ethernet", localized "Беспроводная сеть".
    bool preferred(String n) =>
        n.startsWith('en') || n.startsWith('wlan') || n.startsWith('wi-fi') ||
        n.startsWith('wifi') || n.startsWith('ethernet') || n.contains('беспровод');
    // 1.3.372: the phone's own hotspot, where it is the only network the TV is in: «ap0» on many
    // Androids, «bridge100» on an iPhone. It was skipped, and a box on 192.168.43.x with its debugging
    // open was never found (Игорь Ситро, X96mini, 31.12.2026). Only without a Wi-Fi of its own.
    bool shared(String n) =>
        !Platform.isWindows && n.startsWith('ap') || Platform.isIOS && n.startsWith('bridge');
    String? best, hotspot, fallback;
    for (final iface in ifaces) {
      final name = iface.name.toLowerCase();
      final own = shared(name);
      if (!own && skip.any(name.startsWith)) continue;
      for (final a in iface.addresses) {
        if (!_isPrivate(a.address)) continue;
        if (own) {
          hotspot ??= a.address;
        } else if (preferred(name)) {
          best ??= a.address;
        } else {
          fallback ??= a.address;
        }
      }
    }
    final ip = best ?? hotspot ?? fallback;
    if (ip == null) return null;
    final parts = ip.split('.');
    return '${parts[0]}.${parts[1]}.${parts[2]}.';
  }

  static bool _isPrivate(String ip) {
    final p = ip.split('.').map(int.tryParse).toList();
    if (p.length != 4 || p.contains(null)) return false;
    return p[0] == 10 ||
        (p[0] == 192 && p[1] == 168) ||
        (p[0] == 172 && p[1]! >= 16 && p[1]! <= 31);
  }

  static Future<void> _inBatches<T>(
    List<T> items,
    int concurrency,
    Future<void> Function(T) fn,
  ) async {
    final batches = <Future<void>>[];
    for (int i = 0; i < items.length; i++) {
      batches.add(fn(items[i]));
      if (batches.length >= concurrency) {
        await Future.wait(batches);
        batches.clear();
      }
    }
    if (batches.isNotEmpty) await Future.wait(batches);
  }
}
