/// Packages TVCleanzer never removes, whatever the database says.
/// Ported from tv-kit (Test-Protected) plus lessons from real TVs:
/// home screens, inputs/HDMI, remote/Bluetooth, keyboards, updates,
/// Google core, setup wizards. On top of this, scan() also protects every
/// package that the TV itself reports as a HOME screen.
class Protection {
  Protection._();

  static final List<RegExp> _rules = [
    r'^android$',
    r'^com\.android\.(systemui|settings|providers\..*|shell|phone|bluetooth|packageinstaller|permissioncontroller|inputdevices|externalstorage|webview|networkstack.*|tv\.settings|tv\.remote.*|keychain|location\.fused|se|nfc|server\..*|captiveportallogin|certinstaller|documentsui|vpndialogs|wallpaperbackup|backupconfirm|proxyhandler|sharedstoragebackup|dynsystem|localtransport|statementservice|tv)$',
    r'^com\.google\.android\.(gms|gsf|gsf\.login|ext\..*|webview|packageinstaller|permissioncontroller|tv\.remote\.service|tvlauncher|apps\.tv\.launcherx|leanbacklauncher|inputmethod\..*|tts|configupdater|networkstack.*|modulemetadata|overlay\..*)$',
    r'^com\.android\.vending$',
    // Mainline modules of Android 13–14: pm refuses them ("not installed for 0", "still enabled"),
    // so they only cluttered the list with errors (Philips Google TV report).
    r'^com\.(google\.)?android\.(adservices\.api|ondevicepersonalization\.services|federatedcompute|health\.connect\.backuprestore)$',
    // Philips firmware keeps these on whatever pm says (same report).
    r'^org\.droidtv\.(ipcontrol|control4adapterservice|matter)$',
    // Philips 50PUS8506/60 (Artem, 5.12.2026): org.droidtv.xtvsystem depends on nettvregistration —
    // with it hidden the system service crashed and restarted in a loop, filling the logs.
    r'^org\.droidtv\.(nettvregistration|xtvsystem)$',
    // Live Channels: on many Android TVs (Xiaomi Mi TV 4S and others) it is the antenna/cable player
    // behind «Live TV»; without it Live TV only shows the last HDMI input (MiTV L55M5-5ARU report).
    r'^com\.google\.android\.tv$',
    r'inputmethod|keyboard|sogou|latinime|leanbackime|(^|[._])ime([._]|$)',
    r'bluetooth|(^|[._])\w*remote\w*([._]|$)|(^|[._])(rcu\w*|autopair|btmanager)([._]|$)',
    r'(^|[._])(mediatek|realtek|amlogic|rtk|mstar|hisilicon|novatek)([._]|$)',
    r'(^|[._])(tvcenter|tvplayer|livetv|playtv|tvservice|tvmanager|tvinput\w*|tis|hdmi\w*|cec|dtv\w*|tuner\w*|atv\.service)([._]|$)',
    r'^org\.droidtv\.(settings|tvsettings|tvsystemui|systemui|channels|epg|euinstallersat|euinstallertc|tvplayer|playtv)$',
    r'(^|[._])\w*(update|upgrade)\w*([._]|$)|(^|[._])f?ota([._]|$)',
    r'setupwraith|setupwizard|partnercustomizer',
    r'^mitv\.service$',
    r'^com\.mitv\.overseaservice$',
    r'vpn|proxy',
    // 9.12.2026: the Bluetooth pairing request (a soundbar, a Yandex Station) hung with nothing to
    // press on a Xiaomi and a TCL; putting back Passpoint sign-in and TCL's StartandroidService
    // fixed it (two chat owners)
    r'^com\.android\.hotspot2\.osulogin$',
    r'^com\.tcl\.xian\.StartandroidService$',
    r'webview',
    r'tclhome|smarttvhome|litehome|tvhome_master',
    r'^com\.mitv\.tvhome(\.atv)?$',
    r'^com\.amazon\.tv\.launcher$',
    // 1.3.335: Fire OS refuses to disable or remove these («Cannot disable a protected package»,
    // DELETE_FAILED_INTERNAL_ERROR on an AFTKRT): never offered, the cleaning only failed on them
    r'^com\.amazon\.(device\.sync|bueller\.photos|tv\.oobe|tcomm\.client|diode|whisperlink\.core\.android)$',
    r'^com\.tvcleanzer\.',
    // 1.3.346: the Google DFU service updates the firmware of Bluetooth remotes (Kickpi KP1, SEI,
    // Android 14: the remote went silent after a cleaning, Владимир, chat)
    r'^com\.google\.android\.tv\.dfuservice$',
    // Projectors: optics, keystone/focus, sensors, and the vendor services behind
    // the remote and the projection settings (CleanYourTV projector lists).
    r'keystone|autokst|focus|(^|[._])tof([._]|$)|dewarp|(^|[._])ptz([._]|$)|imaging|projector|projection|screenfit|obstacle|optical|lightengine',
    r'^com\.xgimi\.(xrmservice|xgimiservice|misckey|windowsystem|uiconfiguration|tvinput|simpservice|soundermodeservice|bluetoothservice|starmirror|autoinstall|overseas\..*)$',
    r'^com\.sdmc\.(kt|service|btservice|globalkey|remotecontrolservice|keyburn|standbyserver|sdmcplatform|sdmcservicehelper|bluetoothconnect)$',
    r'^com\.zhixin\.(nebulasmart|apphelper|remoteautopair|nebulasetupwizard)$',
    r'^com\.oceanwing\.(nebulalinker|receiver)$',
    r'^com\.hysd\.',
    r'^com\.htc\.magcubicos$',
    r'^com\.softwinner\.(awsource|vis|awlivetv|tv\..*)$',
    r'^com\.android\.(ytb|nfx)$',
    r'^com\.epson\.(droidsettings|flexiblepicture|installation|warningui|bizmodeui)$',
    r'^com\.benq\.(benqnewrc|appsmanager)$',
    r'^com\.inspur\.benq\.remoterc$',
    r'^com\.droidlogic\.(tv\..*|tvinput|android\.tv)$',
    r'^com\.fengmi\.(platform|fmsettings)$',
    r'^com\.jmgo\.(hippo|autobrightness|android\.tv\..*)$',
    // Yandex TV (YaOS): home, account/system glue, settings, inputs, keyboard, remote, store/payment/player.
    // Efir (com.yandex.tv.input.efir) stays optional: HDMI and the tuner live in the vendor TV input.
    r'^com\.yandex\.tv\.(home|services.*|settings.*|setupwizard|input\.(?!efir).*|live|keyboard|vendor\.config)$',
    r'^com\.yandex\.(io\.sdk|webview|server\..*|devices\.(appstore|payment|player)|launcher\.updaterapp)$',
    r'^com\.yandex_uni\.rro\.',
    r'^ru\.yandex\.(bleremotecontrol|androidkeyboard\.tv)$',
    // Sber (Salute TV / StarOS): platform service + assistant, HDMI inputs, keyboard, WebView, settings, the
    // app catalogue (the only way apps get updated), overlays (CleanYourTV sber-salute-tv-at30a6, pb766).
    r'^ru\.sberdevices\.(services(\..*)?|assistant|tvinputs|app\..*|webview|systemui|sberdevicesservicesystem|location\..*|settings|starlauncher|starmarket|updater|tvfactoryhelper)$',
    r'^ru\.sberdevices\..*(overlay|\.rro|resources?)',
    r'^com\.sberbank\.settings$',
    // CVTE/MStar boards (Yandex, Sber, Haier, Hi, Leff…): factory menu and test tools, firmware updates, TV API.
    r'factory|(^|[._])fac([._]|$)|hisensefac|hkcfac|(^|[._])aging([._]|$)|autotest|(^|[._])burn([._]|$)|license\.at$',
    r'^com\.cvte\.tv\.(setting|api.*|tools)$',
    // A CVTE/Amlogic «Wisdom Share» TV (HX-50U01FB, Android 15) hung on its boot logo after
    // com.cvte.industries and com.android.managedprovisioning were hidden along with 11 harmless
    // apps (Егор, 5.12.2026). The vendor's «industries» service and Android's provisioning both
    // run at boot: neither is offered any more.
    r'^com\.cvte\.industries$',
    r'^com\.android\.managedprovisioning$',
    r'^com\.cultraview\.osupdate$',
    r'^com\.example\.upgrad$',
    // TCL Google TV: «Quick Panel» is what the remote's ⚙ and Source keys open; the shortcut menu
    // and TCL's own TV player sit behind them too (TCL C7L / Smart TV Pro owners lost both keys).
    r'^com\.tcl\.(suspension|common\.shortcutmenu|tv|sourcemenu)$',
    // TCL BeyondTV (UK firmware, Android 11): programmes stopped switching after the Freeview
    // set was hidden (5.12.2026). tifbridge brings the tuner's channels into Android's TV input
    // framework; the distributor, config and MDS client run it. The Freeview players stay offered.
    r'^uk\.co\.freeview\.(tifbridge|systemdistributor|fvpconfigauth|mdsclient)$',
    r'tifbridge',
    // Homatics Box R 4K Plus (SEI/NES firmware, Maks Makarov, 22.12.2026): the front light stayed off
    // after a cleaning removed com.nes.coreservice; `install-existing` brought it back. The vendor's
    // core service drives the LED and other hardware: never offered.
    r'^com\.nes\.coreservice$',
  ].map((p) => RegExp(p, caseSensitive: false)).toList();

  static final _launcher = RegExp('launcher', caseSensitive: false);
  static final _launcherOk = RegExp(
      r'launcher\.(recommendations|partnerwidget|customizer)$',
      caseSensitive: false);

  /// Factory menus and test tools of the TV (CVTE/MStar/Haier). Never offered to open:
  /// started by mistake, a Haier H55P751UG / Haier Android TV DVB went into «Factory Mode»
  /// (Source Test on a black screen, volume 79–81) that even a factory reset kept.
  static final _serviceTool = RegExp(
      r'^com\.cvte\.tv\.(fac|hkcfac)|^com\.at\.factory\.|factorymenu|factorytest|factorymode|\.aging(\.|$)|hkcfac|autotest',
      caseSensitive: false);

  static bool isServiceTool(String pkg) => _serviceTool.hasMatch(pkg);

  /// Voice search, assistants and the remote's microphone (Google's katniss, Alice, Salute, the
  /// vendors' own voice services). Hidden by a cleaning, the microphone button on the remote and
  /// voice search inside apps stop working, and putting the package back does not always bring
  /// them back (reports of 1 and 12.12.2026). Never ticked in advance: the owner decides.
  static final _voice = RegExp(
      r'katniss|voicesearch|speech\.pumpkin|googlequicksearchbox|wholenetsearch|\.mico\.'
      r'|(^|[._])(voice\w*|\w*voice|speech\w*|assistant|alice|micmanager|recognize)([._]|$)',
      caseSensitive: false);

  static bool isVoice(String pkg) => _voice.hasMatch(pkg);

  static bool isProtected(String pkg) {
    if (_launcher.hasMatch(pkg) && !_launcherOk.hasMatch(pkg)) return true;
    for (final r in _rules) {
      if (r.hasMatch(pkg)) return true;
    }
    return false;
  }
}
