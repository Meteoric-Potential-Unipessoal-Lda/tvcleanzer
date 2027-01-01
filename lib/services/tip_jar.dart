import 'dart:async';
import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:in_app_purchase/in_app_purchase.dart';

import '../state/pro.dart' show kIsProBuild;
import 'app_log.dart';
import 'support.dart';
import 'supporter.dart';

/// Support through the store's own in-app purchases (App Store / Google Play builds only:
/// the stores don't allow outside donation links). 1.3.303: three one-time, permanent
/// purchases — the supporter levels (see [Supporter]); the store restores them on a new
/// phone. Until the products exist in App Store Connect / Play Console, [products] stays
/// empty and nothing about support is shown.
class TipJar extends ChangeNotifier {
  TipJar._();
  static final instance = TipJar._();

  /// Same ids in App Store Connect and Google Play Console (non-consumable / one-time
  /// products, bought once). The value is the supporter level.
  static const levels = {'tvc_support_1': 1, 'tvc_support_2': 2, 'tvc_support_3': 3};

  List<ProductDetails> products = const [];
  bool busy = false;
  /// Bumped after every completed purchase, for the "thank you".
  int thanks = 0;
  StreamSubscription<List<PurchaseDetails>>? _sub;

  static bool get supported => !kIsProBuild && Support.storeBuild && (Platform.isIOS || Platform.isAndroid);

  static int levelOf(String productId) => levels[productId] ?? 0;

  Future<void> init() async {
    if (!supported || _sub != null) return;
    try {
      final iap = InAppPurchase.instance;
      _sub = iap.purchaseStream.listen(_onPurchases, onError: (Object e) => AppLog.error('tips', e));
      if (!await iap.isAvailable()) return;
      final r = await iap.queryProductDetails(levels.keys.toSet());
      if (r.error != null) AppLog.error('tips', r.error!.message);
      products = [...r.productDetails]..sort((a, b) => levelOf(a.id).compareTo(levelOf(b.id)));
      notifyListeners();
      // Google Play answers quietly; the App Store may ask for the password, so there the
      // owner taps «Восстановить покупки» himself.
      if (Platform.isAndroid && products.isNotEmpty) await iap.restorePurchases();
    } catch (e) {
      AppLog.error('tips', e);
    }
  }

  Future<void> buy(ProductDetails p) async {
    if (busy) return;
    busy = true;
    notifyListeners();
    try {
      await InAppPurchase.instance.buyNonConsumable(purchaseParam: PurchaseParam(productDetails: p));
    } catch (e) {
      AppLog.error('tips', e);
      busy = false;
      notifyListeners();
    }
  }

  /// «Восстановить покупки»: the store sends the bought levels again.
  Future<void> restore() async {
    if (!supported) return;
    try {
      await InAppPurchase.instance.restorePurchases();
    } catch (e) {
      AppLog.error('tips', e);
    }
  }

  Future<void> _onPurchases(List<PurchaseDetails> list) async {
    for (final p in list) {
      if (p.status == PurchaseStatus.pending) continue;
      if (p.status == PurchaseStatus.purchased || p.status == PurchaseStatus.restored) {
        if (p.status == PurchaseStatus.purchased) thanks++;
        await Supporter.instance.storeBought(levelOf(p.productID));
      }
      if (p.status == PurchaseStatus.error) AppLog.error('tips', p.error?.message ?? 'error');
      if (p.pendingCompletePurchase) {
        try {
          await InAppPurchase.instance.completePurchase(p);
        } catch (e) {
          AppLog.error('tips', e);
        }
      }
      busy = false;
    }
    notifyListeners();
  }
}
