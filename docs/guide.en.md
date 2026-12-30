# mySIM user guide

[Project home](../README.en.md) · [简体中文](guide.md) · [Download the latest release](https://github.com/XoeAsh/mySIM/releases/latest)

## Add a card

Tap **+** on the home screen. The default type is physical SIM. Enter the calling code and local phone number side by side. For a shared calling code, choose the country or region on the next row. Choose eSIM to link an eSIM medium and store activation details.

Entering the carrier name suggests a logo. You can choose another logo from the library or open the gallery from inside the library. A manually selected logo takes precedence.

### Read a system SIM

Tap **Read system SIM** on the add or edit page. Select a profile, review the changes and fill in the draft. Changes to the card and device library take effect together when you save the card.

| Mode | What it reads |
| --- | --- |
| Standard | Active SIMs that Android makes available to the app. Fields depend on permissions and the device. |
| Root | Active and inactive profiles from the phone database, plus the IMEI when available for an active slot. Enable root in Settings after granting access to `su`. |

- mySIM prefers the name on the SIM over the current network name. When available, the root list shows the calling code and last four digits of the phone number and ICCID. Inactive profiles may include removed cards.
- If a phone number or ICCID matches another card, review the matching names and fields. The check includes archived cards and excludes the card being edited. Sharing an EID or IMEI alone does not trigger a duplicate warning.
- If both EID and IMEI are available, the confirmation shows new records, empty fields to fill, and any links to remove or create. A partial read does not automatically change an eSIM link.
- Expand **Advanced information** to edit Carrier ID, MCC, MNC and ICCID. EID and IMEI come from the device library on active profiles. Tap the copy icon beside the EID to copy it. Tap the row to change the eSIM medium.

<details>
<summary>How root access works</summary>

The [reader script](../app/src/main/assets/read-telephony.sh) checks common paths for the Android user 0 telephony database. The app queries a temporary copy in its private cache and removes the files after reading. The next launch cleans up any copy left behind by an interrupted process. Keep the script output private.

Only reading a system SIM or importing devices from cards uses this database workflow. You can switch off root access and continue using standard reads or manual entry.

</details>

## Slots, IMEIs and eSIM media

Open **Settings → Manage devices**. Give each device a name and one to eight slots numbered from Card 1 or SIM0. Each IMEI is optional. After scanning a barcode or reading an image, select the destination slot. Drag the handle to move a slot together with its cards and eSIM medium.

- For a **physical SIM**, tap the unbound slot in card details to link it.
- For an **eSIM**, tap the medium or EID in card details to switch media. Edit the medium in device management to change its slot. A slot can hold one medium.
- IMEI, EID and ICCID validation warnings allow saving and do not affect matching.

### Merge devices

Open the source device, tap **Merge into another device** and pick the destination. Assign a different destination position to each source slot. Missing slots are created automatically. Cancel an overwrite prompt to pick another position. A blank source IMEI preserves the destination IMEI. If both slots have an eSIM medium, accepting the change unlinks the previous destination medium. Review all positions before confirming the merge. Archived cards keep their identifiers.

### Move a removable eSIM

1. Add the destination slot in **Manage devices** or choose an existing slot.
2. Open the eSIM medium and change **Linked slot**. Choose **Unlinked** to detach it.
3. If another medium already uses that slot, check which link will be removed before you save.

Unarchived profiles on that medium update together. The displaced medium becomes unlinked. Physical SIMs, archived identifiers, phone numbers, balances, expiry dates and history stay unchanged. This only updates local records.

### Import a device list

Use a UTF-8 CSV or TXT file. Each row contains the 15-digit IMEI, device name and optionally a 32-digit EID. The header is optional. These identifiers are examples.

```csv
IMEI,name,EID
123456789012345,Phone,
123456789012346,Phone,89000000000000000000000000000001
```

A blank EID preserves an existing link. To unlink a medium, edit it in **Manage devices**.

## Sorting, archiving and restoring

The home, batch management and holding costs lists show dated cards in ascending order of expiry. Cards without an expiry date come last, with the shortest holding time first. The costs list only includes eligible cards.

Archive a card from its details, or long-press a card on the home screen to manage several cards. Archiving pauses reminders, removes synced expiry events and excludes the card from costs. Card details and history remain. The device links are removed, but the EID and IMEI at the time of archiving are still available under **Advanced information**. Older archives keep the identifiers stored when you upgraded.

To restore, open the card under **Settings → Archived** and choose restore.

- Physical SIMs match a slot by IMEI. eSIMs match a medium by EID and check any saved IMEI against the current link. Restoring cannot move other profiles.
- If the medium remains unlinked and the old slot has been deleted, only the medium is restored.
- If the device is missing or the link conflicts, the confirmation warns you that the card’s device identifiers will be cleared. Cancel to keep the archive intact. After confirming, edit the card to select a device again. The ICCID, number, balance and history remain.

## Reminders and calendar sync

Enable **Has expiry date** on a card and set the reminder lead time and hour in Settings. When the lead time exceeds one day, mySIM also reminds you one day before expiry and on the expiry date. Android battery controls may delay delivery.

Calendar sync is optional. After you grant permission and choose a writable calendar, mySIM adds an all-day event for each eligible card. You can exclude individual cards. Renewals update the event. Archiving or disabling sync removes it. Disable sync and let cleanup finish before revoking calendar permissions.

Events may include the carrier and card nickname. The calendar account may sync them to other devices. Changing a calendar event does not change the card.

## Renewals, balances and holding costs

Tap the current balance in card details to adjust it, top up or record spending. A blank balance starts in adjustment mode. A recorded balance, including zero, starts in top-up mode. Quick renewal is available from the long-press menu. The filter icon to the left of the eye highlights when filters are active. Sorting alone keeps its usual color.

The renewal method describes what to do, such as sending a text or topping up. The renewal rule chooses the starting date. Days are fixed intervals. Months and years follow the calendar.

For example, a card expires on May 20 and you renew it on May 10 for 30 days. Extending the old expiry date gives June 19. Starting from the operation date gives June 9. The latter option also lets you enter an earlier operation date.

| Entry | Effect |
| --- | --- |
| `10` | Deducts 10 from the balance. |
| `-10` | Adds 10 to the balance as a top-up. |
| `0` or blank | Updates the expiry date without changing the balance. |
| Quick renewal | Uses the saved cycle and fee. A blank balance skips the deduction. Insufficient funds cancel the operation. |

Tap **Quick renewal** once to preview the change and again within four seconds to confirm. Cards without an expiry date have no renewal action. Review and edit notes in the transaction history. After you manually reset the balance, removing an older entry will no longer reverse its balance change.

**Holding costs** includes unarchived cards that have started and have not expired. Monthly totals are grouped by currency. Averages use 365 days and 12 months per year. Balance changes do not affect these rates.

## Next expiry widget

Tap **Tools → Add widget**. Some launchers add it immediately. Others ask for confirmation. If your launcher doesn’t support this shortcut, touch and hold an empty area on your home screen and select **mySIM → Next expiry** in the widget picker.

The widget shows one card, starting with cards due today and then the next upcoming expiry. Ties follow the order on the Home tab. Expired, archived and non-expiring cards are skipped. Tap the widget to open the card. After a renewal, the widget checks which card is due next.

The smallest layout takes 2×1 cells. Widen the widget for the full card layout, including the device name and holding period. Increasing only the height puts those details on an extra line. These examples use sample data and the Chinese interface.

<img src="widget-small.png" alt="Compact widget" width="180"> <img src="widget-large.png" alt="Wide widget" width="360">

The number follows the visibility setting on the Home tab. Blocking screenshots in mySIM also masks the number in the widget. The operator, card label and device name may still be visible on your home screen. The stable and Preview widgets each use their own wallet.

## Activation and tools

Scan a QR code, read an image or type the activation details. The generated QR code uses the `LPA:` prefix. Activation details and generated codes respect the global screenshot setting. The camera scanner always blocks screenshots.

Under **Tools → External tools**, installed apps use their own icons. Tap to open the app. If it’s missing, mySIM displays a bundled icon and opens the corresponding GitHub page.

- [EasyEUICC](https://github.com/moon-cacke/OpenEUICC#readme) manages profiles on compatible removable eSIMs. See the [upstream releases](https://gitea.angry.im/PeterCxy/OpenEUICC/releases) for downloads.
- [SIM Air](https://github.com/ken-0819/SIM-Air) lets you view, change or restore the SIM country code and carrier name for each slot.

## Feature switches

Both features are enabled by default under **Settings → Features → Feature switches**. Trash keeps cards for 7 or 30 days. Shortening the period can remove expired items after confirmation. Disabling trash clears it and makes future deletions permanent.

Turning off device management copies device names, IMEIs, eSIM media names and EIDs into each card. The library stays intact. Card edits and SIM reads are independent. Turn management back on to match identifiers and create missing devices and media. Review conflicts before confirming. Archived identifiers stay unchanged.

## Backup and transfer

Use **Export all cards** to save cards, transactions and the device library. For a new phone use **Export all cards and settings**. This export requires a password. It includes archived cards, trash, activation details, private fields including PINs and PUKs, the automatic backup password, app preferences and widget styles. Verify your identity to export private data.

Choose **Full restore** on the new phone. Check the proposed replacements before confirming. Add-only and merge modes leave settings and private fields alone. Grant permissions and root access again if needed. Select a calendar and backup folder and add widgets to the launcher. Saved styles can be reapplied. System credentials and widget positions stay on the original phone.

## Updates

Tap **Settings → About → Check for updates** to query GitHub for the latest stable release. No card data is sent. Use the release page to review changes and download the APK.
