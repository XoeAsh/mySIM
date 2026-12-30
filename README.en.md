# mySIM

[简体中文](README.md) · English

Keep physical SIMs and eSIM profiles in one offline Android wallet. See which cards expire next, which slot each card uses, and how long you have held it. When you move a removable eSIM to another phone, change one link to update its active profiles.

**[Download the latest APK](https://github.com/XoeAsh/mySIM/releases/latest)** · [User guide](docs/guide.en.md) · [Release notes](https://github.com/XoeAsh/mySIM/releases) · [Report an issue](https://github.com/XoeAsh/mySIM/issues)

Android 8.0 or later · No account required · Optional root access · English, Simplified Chinese and Traditional Chinese

## Add your first card

1. Tap **+** on the home screen. Enter the details or choose **Read system SIM**. Check the carrier, calling code and phone number. If a phone number or ICCID matches another card, review the warning before proceeding.
2. Choose a device slot for a physical SIM, or an eSIM medium for an eSIM profile. In **Settings → Manage devices**, you can name a slot or medium now and add its IMEI or EID later.
3. For a card with an expiry date, enable **Has expiry date** and enter the date, renewal cycle and fee. Choose the reminder time and how far ahead to be notified in Settings.

## Everyday tasks

| Task | Where to find it |
| --- | --- |
| Find a card | The earliest expiry comes first, including overdue cards. Cards without an expiry date follow, starting with the most recently acquired. Search by phone number, carrier, device, medium or notes. |
| Log a renewal | Open **Record renewal**. A positive amount deducts credit, a negative amount adds credit, and zero only updates the date. **Quick renewal** uses the saved cycle and fee. |
| Compare costs | **Holding costs** shows monthly totals by currency and each card’s fee per cycle, with daily, monthly and yearly averages. |
| Move a removable eSIM | Edit the medium’s linked slot in **Manage devices**. All linked, unarchived profiles update together. Physical cards keep their own slot assignments. |
| Copy identifiers | Tap the ICCID, EID, IMEI, Carrier ID or MCC / MNC in **Advanced information** on the card details page. |
| Keep activation details | Scan a QR code, read an image or enter the details manually. Generate a QR code again from the card details page. |
| Manage several cards | Long-press a card on the home screen to edit it or select several cards for archiving or deletion. |

### Archive and restore

Archiving keeps the card and its history, pauses reminders and excludes it from costs. The EID and IMEI are saved as a snapshot. Renaming, relinking or deleting devices leaves those values intact.

Restore a card from **Settings → Archived**. mySIM looks for compatible devices using the saved identifiers. If it cannot match a device or finds a conflicting link, it warns you before clearing the card’s device identifiers. You can select a device again after restoring. The card and its history stay intact. Older archives keep the identifiers stored at the time of upgrade.

### Next expiry widget

Go to **Tools → Add widget** to see the next card due on your home screen. The widget starts at 2×1 cells. Resize it to show the device name and how long you’ve held the card. Tap the widget to open the card. [See layout examples and privacy settings](docs/guide.en.md#next-expiry-widget).

### External tools

**Tools** shows the icons from your installed copies of [EasyEUICC](https://github.com/moon-cacke/OpenEUICC#readme) and [SIM Air](https://github.com/ken-0819/SIM-Air). Tap to launch the app. If it’s missing, mySIM shows a bundled icon and links to the project page. Logging a renewal in mySIM does not make a payment. Device links only affect the local wallet.

## Feature switches

Device management and trash are enabled by default. Under **Settings → Features → Feature switches**, turn off device management for independent card fields. Keep deleted cards for 7 or 30 days, or disable trash for immediate permanent deletion.

## Privacy and backups

- Only **Settings → About → Check for updates** contacts GitHub. No card data is sent. Phone numbers are partially hidden by default. You can block screenshots throughout the app. A browser or another app handles external links.
- Calendar sync is off by default. When enabled, it writes the card title and expiry date to the selected Android calendar. The calendar account may sync these events to the cloud.
- Before upgrading or switching phones, export your cards in **Settings → Backup & restore**. You can encrypt the file with a password and choose whether to include activation details. Keep the password safe. For phone transfers choose **Export all cards and settings**, then **Full restore**. The encrypted file includes devices, trash, private data and preferences.

The stable package is `top.isld.mysim`. It updates earlier releases signed with the same key. Preview uses `top.isld.mysim.preview` and has independent data and permissions.

## Build from source

Install JDK 21, Gradle 9.7.1, Android SDK Platform 37.2 and Build-Tools 37.0.0. Set `ANDROID_HOME` and run the following command from the repository root.

```sh
gradle testDebugUnitTest lintDebug assembleRelease
```

The APK is under `app/build/outputs/apk/release/`. Point `MYSIM_KEYS` to a directory containing `mysim.p12` and `mysim.pass` for signing. Without signing material the release APK is unsigned. Run `gradle assemblePreview` to build a separately installable preview.

## License and credits

Copyright © 2026 XoeAsh · [GNU GPL-3.0](LICENSE)

**Settings → About** links to the source and guide and includes offline license texts.

Built with [miuix](https://github.com/compose-miuix-ui/miuix) ([license](app/src/main/assets/LICENSE-miuix.txt)), AndroidX, [ZXing](https://github.com/zxing/zxing), [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) and calling-code data from [libphonenumber](https://github.com/google/libphonenumber). The theme settings draw on [KernelSU](https://github.com/tiann/KernelSU/blob/v3.3.2/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/colorpalette/ColorPaletteScreenMiuix.kt). Tool icons come from EasyEUICC v1.7.2-unpriv and SIM Air 3.0.0. Icons and trademarks belong to their respective owners.
