# UI

Material 3, light and dark. English and German.

## Look

- **Colours:** Monero GUI's palette (`components/Style.qml`, monero-gui 22d82174): neutral greys (dark background
  #181818, light #F5F5F5), #FA6800 main buttons, #333333 / #E7E7E7 secondary buttons, #2EB358 green. Different from
  the GUI: dark text (#1A0A00) on orange buttons, red for errors, darker orange, green and yellow text in the light
  theme. Every text pair is at least 4.5:1 (`PaletteContrastTest`). Values: `ui/Theme.kt`.
- **Fonts:** Roboto and Roboto Mono, bundled.
- **Shapes** (`ui/Components.kt`): buttons and fields 14 dp, the selected part inside a tab group 10 dp, cards 18 dp,
  sheets and pop-ups 26 dp. Settings rows sit in rounded groups (`ListGroup`); node rows have square corners.
- **Icons** (`AppIcons`): Font Awesome Free 5.15.3, copied unchanged by `scripts/update-icons.sh`. The drawings on the
  first screens are Monero GUI's.
- **Pop-ups** (`MDialog`): one style for confirmations, labels and passwords. The screen behind is blurred (Android
  12+) or dimmed (10 and 11). `PasswordPrompt` is the only password pop-up.
- **Choices** slide up from the bottom (`MSheet`, `ChoiceSheet`): accounts, language, auto-lock, priority.
- **Loading** (`ui/Loading.kt`): a page, a pop-up, or in place of a list. The pop-up appears after 150 ms.

## Start

- **First launch:** a four-step guide with drawings, Skip on each step. If signs of root are found, a warning first:
  Continue is enabled after "I understand the risk" is ticked. Shown once.
- **First screen:** four cards: Create, Restore, Open wallet, New multisig wallet.
- **Open wallet:** the wallets on this phone, "Open wallet file", Settings.
- **Later launches:** the password screen of the wallet used last. Exit forgets it; Lock, auto-lock and leaving the app
  keep it.
- **Create:** name, password, optional seed passphrase, seed, 3-word check. With a passphrase the shown words are the
  seed encrypted with it (`wallet2::get_seed(words, passphrase)`).
- **Restore:** from seed, view-only (main address, secret view key; or the view-only QR), multisig seed (hex, or from a
  file), or keys. A key that doesn't match the address is refused. A wrong seed passphrase gives a different, empty
  wallet with no error; the screen says so.
- **Restore height:** a block number or a date (`YYYY-MM-DD` or `YYYYMMDD`). Dates use Monero GUI's offline estimate
  (`js/Wizard.js` `getApproximateBlockchainHeight`, ported in `RestoreHeight`), which ends a month early; the screen
  shows the resulting block.
- **Open wallet file:** a `.keys` file, optionally its cache file, a name, the file's password.

## Locking

- Lock and Exit are manual.
- After 1, 5, 10, 15 or 30 minutes without input (default 10).
- In the background or with the screen off, once a running sync has finished. The sync keeps going in a foreground
  service with a "Syncing…" notification.
- While the system file picker is open, the lock waits once, up to 2 minutes; turning the screen off ends the wait.

## Frame

- **Header** on every wallet screen: the account's label ▾ (opens Accounts), sync icon, Lock, Exit.
- **Bottom navigation**, icons only: Home, Advanced, Settings. The merchant view has neither.
- **Sync icon:** two arrows with the percentage while syncing, purple through Tor, yellow over clearnet; a check when
  synced, purple through Tor, green over clearnet; a red cross when not syncing. Tapping it opens Settings › Node.

## Home

- Balance to 5 decimals, truncated. Tap: every decimal. With Hide balances on, masked until tapped.
- Send, Receive, Contacts, icons only, 2 : 2 : 1.
- Warnings when the balance may be wrong: a view-only wallet with missing key images, a multisig wallet with missing
  sync info.
- **Transactions:** collapsible, remembered. Pages of 10 rows. Confirmations as "3/10", from 10 on the number, nothing
  from 1000 on.
- **Filter** (`TransactionFilter`): type, status, date (7 days, 30 days, this year, from/to), amount (min/max). It
  filters at once; filters in use show as chips. Search looks at ID, address, note, amount and block.

## Accounts

Name, short address (tap copies it), balance to 2 decimals, truncated, and a pencil to rename. Tap selects. An account
without a name shows as "Account #2". The label is the one of subaddress {account, 0} (`wallet2::set_subaddress_label`).
Footer: total and unlocked balance over all accounts.

## Transaction details

A tap on a row unfolds it in place; several can be open. Fields and names are those of Monero GUI's Transactions page
(`pages/History.qml`):

- Sent/Received with "(Pending)" or "(Failed)" and every decimal · To (contact, address or "2 recipients") / In
- Fee, or "Mined: Yes" · Confirmations ("3/10", mined "3/60", then the number)
- Date · buttons: Transaction details, and for sent ones Create payment proof
- Description with a pencil · Transaction ID · Transaction key ("Tap to reveal", asks for the password) · Block height

A tap on a value copies it. "Transaction details" is a pop-up with everything written out. A non-standard unlock time
shows a warning. Ring members are not shown.

## Send

- Address (paste, `monero:` link, QR scan, contact) and amount in one box, "All", "+ Add" for more recipients,
  priority (Auto, Low, Normal, High, Highest), description. The description becomes the note of each transaction.
- Review is enabled only when the wallet is synced with the connected node.
- **Advanced ▾:** Outputs (coin control), Key images, Offline signing.
- **Review:** each transaction's recipients as rebuilt from the keys being paid, amounts, fee, totals. If they don't
  match what was entered, only Cancel is offered. Contact names stand above the full address. A fee above 3 times what
  the priority can cost under Monero's fee formula shows a warning.
- **Swipe to send**, then the wallet password. 55 % of the way or a quick flick is enough; letting go earlier cancels
  (`SwipeRule`). Screen readers get a normal button. View-only and multisig wallets save a file instead.
- **QR scanner:** CameraX image analysis and ZXing. The camera permission is asked for on the first tap.

## Send rules

- Recipient limit: `BULLETPROOF_MAX_OUTPUTS - 1`, read from wallet2 over JNI (15 in v0.18.5.5;
  `src/cryptonote_config.h:201`, `wallet2.cpp:11676`).
- wallet2 may split a payment into several transactions. Review says so and lists each one.
- One integrated address (payment ID) per transaction, checked before Review. wallet2 itself doesn't check this; the
  check upstream is in `src/wallet/api/wallet.cpp:1719` and simplewallet.
- When "+ Add" is off, the reason is shown: "Up to N recipients per transaction", or "Sending the full balance goes to
  one recipient".
- The same address twice shows a warning.

## Receive

- Tabs Address and Payment request. QR code (black on white in both themes, level M), label, address. Tap the address to
  copy it, touch and hold to select a part. Opens on #0.
- Payment request: amount, description, name; the URI is wallet2's `make_uri`, without a payment ID.
- Addresses: newest first, Used or Unused, "New", rename. The label of #0 is the account's.
- Copies are marked sensitive (Android 13+). The clipboard is never cleared automatically.

## Contacts

wallet2's address book, so contacts travel with the wallet file and appear in Monero GUI and CLI. Sorted by name, a
search field from 9 contacts, at most 1000. Tap a contact to send to it.

## Merchant view

Settings › Wallet. Amount (empty = any) → a fresh subaddress labelled "Sale <date time>" and a payment QR code. Status:
waiting, partial, paid, checked every 5 s. No balance, no history, screen kept on. The inactivity lock pauses; screen-off
and background locks still apply. Leaving needs the wallet password.

## Advanced

- **Prove:** "Prove a payment" (an empty address gives a spend proof), reserve proof, "Check a proof" (`ProofFormat`
  picks the check). Creating asks for the password.
- **Sign:** message or file (up to 16 MiB), sign or verify. Main address; spend key by default, view key by checkbox.
- **Offline**, by wallet type:
  - View-only (online phone): export outputs, import key images (needs a trusted node), create the transaction with
    Send, submit the signed file.
  - Full wallet (offline phone): import outputs, export key images, sign the unsigned file and save it. A warning shows
    when the wallet is connected to a node.
- **Multisig**, during setup: round k of R, this member's message (text, Copy and QR up to 1500 characters, longer as a
  file), group size and signers in the first round, one field per other member or "Load messages from files".
- **Multisig**, once ready: save and import sync info; start a transaction with Send; open a transaction file, sign it,
  then send it or save it for another member. "Show my last setup message" and "Forget my last setup message" while it
  is kept.

## Settings

- **Node:** connection card (status, progress bar, "Blocks: 5000/4500" as node height/scanned, "What the status icons
  mean"), saved nodes, SOCKS proxy, "Go offline now".
  - Tapping a node connects to it ([CONSENT.md](CONSENT.md)). The connected node has a coloured left edge.
  - One address field takes a pasted link such as `https://node.example.org:18089` (`NodeLink`). What is missing is
    filled in and shown below it: HTTPS, or HTTP for .onion; for a bare host the network's usual port. `http://` is
    refused except for .onion.
  - Per node: login, "Only connect through the proxy" (always so for .onion), "Trusted node" (off by default).
  - Proxy: host and port, empty by default. Once set it carries every node.
- **Wallet:** merchant view, multisig switch, rename, change password, auto-lock, show seed, show keys, view-only QR,
  export wallet files, restore height, rescan, network, type, close, delete. Secrets ask for the password. A multisig
  seed over 1500 characters can be saved as a file.
- **Interface:** theme (automatic, dark, light), language (each in its own name; Android 13+ uses the system's per-app
  language), hide balances.
- **Log:** one line per request, newest first, selectable; Export (.txt) and Clear on top:
  `YYYY-MM-DD HH:MM:SS dest=my-node.onion:38081 via=tor rpc=/getblocks.bin sent=120 bytes=2202009 result=ok`
- **Info:** device security, licenses, report a bug (opens a GitHub issue in the browser after a pop-up), version, build
  commit, Monero version, network, license, source, donations.
  - Device security is a traffic light, tap for every check. Signs of root are red. No screen lock, security updates
    over 90 days old or USB debugging are yellow. All read locally, without a permission.

## Not included

RingDB, "Unmixable outputs".
