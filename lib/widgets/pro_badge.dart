import 'package:flutter/material.dart';

import '../theme/app_theme.dart';

/// The small «PRO» beside the logo of TVCleanzer Pro.
class ProBadge extends StatelessWidget {
  const ProBadge({super.key, this.size = 10});
  final double size;

  @override
  Widget build(BuildContext context) => Container(
        padding: EdgeInsets.symmetric(horizontal: size * .7, vertical: size * .28),
        decoration: BoxDecoration(
          borderRadius: BorderRadius.circular(size * .6),
          gradient: const LinearGradient(colors: [Color(0xFFF2DDB2), Color(0xFFC9A566)]),
        ),
        child: Text('PRO',
            style: TextStyle(
                fontFamily: AppFonts.body, fontSize: size, height: 1.25, fontWeight: FontWeight.w800,
                letterSpacing: size * .1, color: const Color(0xFF1A140A))),
      );
}
