import 'dart:async';
import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:in_app_purchase/in_app_purchase.dart';

import '../state/pro.dart';
import 'app_log.dart';
import 'support.dart';

/// TVCleanzer Pro bought in Google Play or the App Store: one one-time product, only in the store build of Pro
/// (--dart-define=PRO=true --dart-define=STORE=true). Nothing is unlocked before the store says
/// «purchased»; a new phone gets it back from the store by itself.
class ProStore extends ChangeNotifier {
  ProStore._();
  static final instance = ProStore._();

  /// The same id in Google Play Console and App Store Connect.
  static const productId = 'tvcleanzer_pro';
  static bool get supported => kIsProBuild && Support.storeBuild && (Platform.isAndroid || Platform.isIOS);

  ProductDetails? product;
  bool busy = false, pending = false;
  String? error;
  StreamSubscription<List<PurchaseDetails>>? _sub;

  Future<void> init() async {
    if (!supported) return;
    _sub ??= InAppPurchase.instance.purchaseStream.listen(_on, onError: (Object e) => AppLog.error('pro store', e));
    try {
      final iap = InAppPurchase.instance;
      if (!await iap.isAvailable()) return;
      final r = await iap.queryProductDetails({productId});
      if (r.error != null) AppLog.error('pro store', r.error!.message);
      product = r.productDetails.isEmpty ? null : r.productDetails.first;
      notifyListeners();
      // the App Store may ask for the password: there the owner taps «Восстановить покупку»
      if (Platform.isAndroid && !Pro.fromStore) await iap.restorePurchases();
    } catch (e) {
      AppLog.error('pro store', e);
    }
  }

  Future<void> buy() async {
    final p = product;
    if (p == null || busy) return;
    busy = true;
    error = null;
    notifyListeners();
    try {
      if (!await InAppPurchase.instance.buyNonConsumable(purchaseParam: PurchaseParam(productDetails: p))) busy = false;
    } catch (e) {
      AppLog.error('pro store', e);
      busy = false;
      error = '$e';
    }
    notifyListeners();
  }

  Future<void> restore() async {
    try {
      if (product == null) await init();
      await InAppPurchase.instance.restorePurchases();
    } catch (e) {
      AppLog.error('pro store', e);
    }
  }

  Future<void> _on(List<PurchaseDetails> list) async {
    for (final p in list) {
      if (p.productID == productId) {
        pending = p.status == PurchaseStatus.pending;
        if (p.status == PurchaseStatus.purchased || p.status == PurchaseStatus.restored) await Pro.setFromPlay();
        if (p.status == PurchaseStatus.error) {
          error = p.error?.message ?? 'error';
          AppLog.error('pro store', error!);
        }
      }
      if (p.pendingCompletePurchase) {
        try {
          await InAppPurchase.instance.completePurchase(p);
        } catch (e) {
          AppLog.error('pro store', e);
        }
      }
    }
    busy = false;
    notifyListeners();
  }
}
