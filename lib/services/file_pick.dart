import 'dart:io';
import 'dart:typed_data';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/services.dart';

/// A file the owner picked on the phone, ready to be read.
class PickedFile {
  final String name;
  final String? path;
  final PlatformFile? _pf;
  PickedFile._(this.name, this.path, this._pf);

  File? get _file => path == null ? null : File(path!);

  Future<int?> length() async => _file != null ? await _file!.length() : await _pf?.length();
  Future<Uint8List> readAsBytes() async => _file != null ? await _file!.readAsBytes() : await _pf!.readAsBytes();
  Stream<List<int>> readAsByteStream() => _file != null ? _file!.openRead() : _pf!.readAsByteStream();
}

/// 1.3.325: on Android our own pick (MainActivity, «tvcleanzer/files»). The picker plugin could
/// not read a file chosen in «Загрузки» of the system Files app (a Xiaomi M2101K6G: only
/// «unknown_path»; the same file chosen through «Телефон → Download» worked). Elsewhere the plugin.
class FilePick {
  static const _ch = MethodChannel('tvcleanzer/files');

  /// null when the owner closed the picker; a [PlatformException] when the file could not be read.
  static Future<PickedFile?> pick() async {
    if (Platform.isAndroid) {
      try {
        final m = await _ch.invokeMapMethod<String, Object?>('pick');
        if (m == null) return null;
        return PickedFile._(m['name'] as String, m['path'] as String, null);
      } on MissingPluginException {
        // an engine without our channel: the plugin as before
      }
    }
    final f = await FilePicker.pickFile(type: FileType.any);
    if (f == null) return null;
    return PickedFile._(f.name, f.path, f);
  }
}
