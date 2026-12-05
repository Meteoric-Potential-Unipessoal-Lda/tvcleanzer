import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../l10n/l10n.dart';
import '../models/tv_device.dart';
import '../services/adb_client.dart';
import '../services/adb_package_manager.dart';
import '../services/app_log.dart';
import '../theme/app_theme.dart';

/// 1.3.259: the photo frame's photos as they are on the TV — tick the ones to remove and
/// delete just those (testers asked for it for long: before, it was «Удалить все» or nothing).
/// Returns true when something was deleted.
class PhotoFrameEditScreen extends ConsumerStatefulWidget {
  final TvDevice tv;
  const PhotoFrameEditScreen({super.key, required this.tv});

  @override
  ConsumerState<PhotoFrameEditScreen> createState() => _PhotoFrameEditScreenState();
}

class _PhotoFrameEditScreenState extends ConsumerState<PhotoFrameEditScreen> {
  List<String>? _names;
  final Map<String, Uint8List?> _thumbs = {};
  final Set<String> _picked = {};
  String? _error;
  bool _deleting = false;
  bool _gone = false;

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void dispose() {
    _gone = true;
    super.dispose();
  }

  Future<void> _load() async {
    final api = ref.read(adbServiceProvider);
    try {
      final names = await api.photoNames(widget.tv);
      if (!mounted) return;
      setState(() {
        _names = names;
        _error = null;
      });
      await api.photoThumbs(widget.tv, names, (n, jpeg) {
        if (mounted) setState(() => _thumbs[n] = jpeg);
      }, cancelled: () => _gone);
    } catch (e) {
      AppLog.error('photo list', e);
      if (mounted && _names == null) {
        setState(() => _error = tr('Не получилось: телевизор не отвечает.'));
      }
    }
  }

  Future<void> _delete() async {
    if (_picked.isEmpty) return;
    setState(() => _deleting = true);
    try {
      await ref.read(adbServiceProvider).deletePhotos(widget.tv, _picked.toList());
      HapticFeedback.mediumImpact();
      if (mounted) Navigator.of(context).pop(true);
    } on AdbException catch (e) {
      AppLog.error('photo delete', e);
      _snack(e.message);
    } catch (e) {
      AppLog.error('photo delete', e);
      _snack(tr('Не получилось: телевизор не отвечает.'));
    }
    if (mounted) setState(() => _deleting = false);
  }

  void _snack(String t) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(t)));
  }

  @override
  Widget build(BuildContext context) {
    final names = _names;
    final all = names != null && names.isNotEmpty && _picked.length == names.length;
    return Scaffold(
      backgroundColor: AppColors.bg,
      appBar: AppBar(
        title: Text(tr('Фото на телевизоре')),
        actions: [
          if (names != null && names.isNotEmpty)
            TextButton(
              onPressed: _deleting
                  ? null
                  : () => setState(() => all ? _picked.clear() : _picked.addAll(names)),
              child: Text(all ? tr('Снять выбор') : tr('Выбрать все')),
            ),
        ],
      ),
      body: SafeArea(
        child: Column(children: [
          Expanded(child: _body(names)),
          if (names != null && names.isNotEmpty)
            Padding(
              padding: const EdgeInsets.fromLTRB(16, 8, 16, 12),
              child: SizedBox(
                width: double.infinity,
                child: FilledButton.icon(
                  style: FilledButton.styleFrom(backgroundColor: AppColors.danger, foregroundColor: Colors.white),
                  icon: _deleting
                      ? const SizedBox(width: 18, height: 18,
                          child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white))
                      : const Icon(Icons.delete_outline_rounded),
                  label: Text(_picked.isEmpty
                      ? tr('Отметьте фото, которые убрать')
                      : tr('Удалить выбранные: {0}', [_picked.length])),
                  onPressed: _picked.isEmpty || _deleting ? null : _delete,
                ),
              ),
            ),
        ]),
      ),
    );
  }

  Widget _body(List<String>? names) {
    if (_error != null) {
      return Center(child: Padding(
        padding: const EdgeInsets.all(24),
        child: Text(_error!, textAlign: TextAlign.center, style: const TextStyle(color: AppColors.fgMid)),
      ));
    }
    if (names == null) return const Center(child: CircularProgressIndicator());
    if (names.isEmpty) {
      return Center(child: Text(tr('На телевизоре нет фото'), style: const TextStyle(color: AppColors.fgMid)));
    }
    return GridView.builder(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 8),
      gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
          crossAxisCount: 3, mainAxisSpacing: 8, crossAxisSpacing: 8, childAspectRatio: 16 / 10),
      itemCount: names.length,
      itemBuilder: (_, i) {
        final n = names[i];
        final picked = _picked.contains(n);
        final has = _thumbs.containsKey(n);
        final jpeg = _thumbs[n];
        return GestureDetector(
          onTap: _deleting
              ? null
              : () {
                  HapticFeedback.selectionClick();
                  setState(() => picked ? _picked.remove(n) : _picked.add(n));
                },
          child: ClipRRect(
            borderRadius: BorderRadius.circular(10),
            child: Stack(fit: StackFit.expand, children: [
              Container(color: AppColors.bgCard),
              if (jpeg != null)
                Image.memory(jpeg, fit: BoxFit.cover, cacheWidth: 360, gaplessPlayback: true)
              else
                Center(child: has
                    ? Text('${i + 1}', style: const TextStyle(color: AppColors.fgMid, fontSize: 16))
                    : const SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2))),
              if (picked) Container(color: Colors.black.withValues(alpha: .45)),
              Positioned(
                top: 6, right: 6,
                child: Container(
                  width: 24, height: 24,
                  decoration: BoxDecoration(
                    shape: BoxShape.circle,
                    color: picked ? AppColors.danger : Colors.black.withValues(alpha: .35),
                    border: Border.all(color: Colors.white, width: 1.5),
                  ),
                  child: picked ? const Icon(Icons.check_rounded, size: 16, color: Colors.white) : null,
                ),
              ),
            ]),
          ),
        );
      },
    );
  }
}
