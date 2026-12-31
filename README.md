# MindTranslator

**Version 2.6.0** · requires **Mindustry build 160+** (built against v160.8)

A chat translation mod for Mindustry that translates every chat message in place, showing the
**original text followed by the translation in parentheses**:

```
yemek yiyeceğim (i will eat food)
```

Everything is configurable **in-game** through a draggable logo button — no file editing required.

## Features

- **Works on any server** — the mod is fully client-side: your client translates your outgoing
  chat before sending it and translates incoming messages before showing them. Nothing needs to
  be installed on servers, and nothing runs on them.
- **Local language detection** — incoming/outgoing messages marked `Auto` are detected offline
  with a small pure-Java model (26 supported languages); only messages that actually need
  translation are sent to a translation provider. Short or uncertain messages still fall back
  to the provider's detector. Can be turned off with the **Detect languages locally** setting.
- **Player-based settings** (see [Usage](#usage)):
  1. **Language my messages are translated to** — the language your outgoing messages are shown in.
  2. **Language I write in** — your source language (used for accurate detection); `Auto` lets
     the provider detect it.
  3. **Language incoming messages are translated to** — the language every incoming message from
     other players is translated into; `Off` shows everything as written.
- **No double translation** — messages that already carry the mod's suffix
  translation marker or a legacy `TR→EN` style language tag (see
  [Translation protocol](#translation-protocol)) are never translated a second
  time. Already-translated-looking text from other tools is left untouched
  instead of being re-translated (no more doubled `(translation) (translation)`).
- **Passive mode** — one checkbox tells the mod the *server* already translates
  (e.g. foo-client servers): your messages are sent as written and incoming
  messages are shown untouched, so servers and client never translate the same
  message twice.
- **Works alongside Mindustry Tool** — packets are matched with `instanceof`, so the
  subclasses Tool's `PacketReplacer` installs are still intercepted, and the
  installed `Net` proxy mirrors the vanilla `Net` fields so Tool features that
  inspect the network by reflection keep working (see
  [Compatibility with Mindustry Tool](#compatibility-with-mindustry-tool)).
- **Resilient** — a failed translation never disables the mod permanently;
  translation pauses for 30 seconds and resumes automatically. A selected
  provider that cannot work (e.g. public LibreTranslate without an API key) is
  skipped automatically.
- **In-game settings panel** — instant toasts; all settings are written to
  `config.json`.
- **Rate limited** — Google translation requests are throttled (1.2 s apart) so chat stays
  responsive.

## Installation

1. Download the latest `MindTranslator.jar` (from **Releases**, the GitHub Actions
   artifact, or a local build) and drop it into Mindustry's **mods** folder:
   - Windows: `%USERPROFILE%\AppData\Roaming\Mindustry\mods`
   - Linux: `~/.local/share/Mindustry/mods`
   - macOS: `~/Library/Application Support/Mindustry/mods`
2. Open the main menu → **Mods → MindTranslator → Enable**.
3. Done — nothing is installed on servers; the mod works on any server, even ones without it.

If you are upgrading from an older version, close the game and replace the old jar
(`MindTranslator.jar` / `MindTranslatorDesktop.jar`) with the new one.

## Usage

Open the settings panel with the **logo button** on the screen. Drag the button to move it anywhere;
its position is remembered and clamped to the screen after resizes.

### Settings

| Setting | What it does | Default |
|---|---|---|
| **Translation enabled** | Master switch for translation. | `true` |
| **Language my messages are translated to** | The language your outgoing messages are shown in. `Off` disables translation of your messages. | `Off` |
| **Language I write in** | Your source language, used when translating your messages. `Auto` uses the offline local detector when confident, otherwise the provider detects it. | `Auto` |
| **Language incoming messages are translated to** | The language other players' messages are translated into for you. `Off` shows them as written. | `Off` |
| **Detect languages locally (offline)** | Detect the source language on your device when `Auto` is used. When off, the translation provider detects the language instead. | `true` |
| **Min. message length to translate** | Messages shorter than this are not translated. | `3` |
| **Server already translates (mod stays passive)** | The server handles all translation (e.g. foo-client servers): your messages are sent as written and incoming messages are shown untouched. | `false` |
| **Translation provider** | Which backend translates your chat: Google (free, no key), MyMemory (free, no key), DeepL (requires your own free/pro API key) or LibreTranslate (key required on the public instance; keyless when self-hosted). | `Google (free, no key)` |
| **DeepL / LibreTranslate API key** | Required for DeepL and for the public LibreTranslate instance (portal.libretranslate.com). Stored in `config.json` in plain text. | *(empty)* |
| **LibreTranslate URL** | Override the default public instance (e.g. your self-hosted `https://libretranslate.example.com/translate`); leave empty to use `libretranslate.com`. | *(empty)* |

**Example:** you write in Turkish, want your messages to appear in English and incoming messages
translated to Russian — set **Language my messages are translated to = English**,
**Language I write in = Turkish**, **Language incoming messages are translated to = Russian**.

All changes take effect immediately and are saved to `config.json`. Turning **Translation
enabled** off immediately stops translating both your own and incoming messages, including
cancelling translation results that are still in flight. Already-translated text sent by other
players, the server or another mod is still shown as sent while MindTranslator is off.

### Translation providers

| Provider | Key needed | Notes |
|---|---|---|
| **Google** (default) | No | Free unofficial endpoint via Google's Chrome-extension API (more forgiving than the rate-limited `translate.googleapis.com`, which frequently returns HTTP 429), with automatic fallback to the `gtx` endpoint. The mod waits 1.2 s between requests and retries once before pausing. |
| **MyMemory** | No | Keyless fallback provider (free anonymous quota). Lower translation quality than Google, but very reliable — used automatically when Google is rate-limited on your network. |
| **DeepL** | Yes (your own) | Free keys end in `:fx`. Sign up at deepl.com, paste the key into the settings. Codes are sent upper-case; with local detection a detected source language is sent, otherwise `Auto` omits the source language. |
| **LibreTranslate** | Yes (public instance) | The public instance (`libretranslate.com`) now requires an API key from portal.libretranslate.com. Self-hosting your own instance is still completely keyless — set its `/translate` URL in the settings. |

If the selected provider fails (e.g. Google returns HTTP 429 on your network), the mod **automatically falls back** to the other available providers in the background, so chat keeps translating without you having to switch. A provider that fails is skipped for 30 seconds, then retried. In 2.4, a selected provider with missing required credentials (DeepL without a key, public LibreTranslate without a key or custom URL) is skipped immediately instead of producing errors on every message.

## Configuration (config.json)

The file is auto-generated in the mod's config folder and written by the in-game panel; manual
editing is optional. It stores a single local profile — there are no server settings.

```json
{
  "enabled": true,
  "target": "off",
  "source": "auto",
  "othersTarget": "off",
  "minLength": 3,
  "serverTranslates": false,
  "localDetection": true,
  "provider": "google",
  "apiKey": "",
  "apiUrl": ""
}
```

| Field | Description | Default |
|---|---|---|
| `enabled` | Translation on/off | `true` |
| `target` | Language your messages are translated to (`off` = none) | `off` |
| `source` | Language you write in (`auto` = detect) | `auto` |
| `othersTarget` | Language incoming messages are translated to (`off` = none) | `off` |
| `minLength` | Minimum message length to translate | `3` |
| `serverTranslates` | Passive mode — the server handles all translation | `false` |
| `localDetection` | Detect `Auto` source language locally/offline (falls back to provider when uncertain) | `true` |
| `provider` | Translation backend: `google`, `mymemory`, `deepl` or `libre` | `google` |
| `apiKey` | DeepL/LibreTranslate API key (plain text) | *(empty)* |
| `apiUrl` | Custom LibreTranslate `/translate` URL | *(empty)* |

Old server-style fields (`targetLang`, `writeLang`, `othersTargetLang`, `minMessageLength`)
are still read for compatibility and mapped onto the new keys. The old `showDetectedLang`
field is ignored (language tag prefixes were removed in 2.6.0).

Supported language codes: `tr, en, ru, de, fr, es, it, pt, nl, pl, uk, el, ar, zh, ja, ko, hi,
sv, cs, fi, no, id, th, ro, bg, vi`.

## Translation protocol

Every translation produced by this mod carries a marker at the very end of the message so
other translation mods (and future versions of this one) can tell that a message was
already translated, in which language, and by which provider:

```
original[gray] (translation)[] [#XYYZZZ].[#WWWWWWWW].
```

Example: `merhaba[gray] (hello)[] [#001007].[#1A2B3C4D].`

Both hex blocks start with `#`, so Mindustry parses them as color markup tags — `[#XYYZZZ]`
(6 hex digits, RGB) and `[#WWWWWWWW]` (8 hex digits, RGBA) — and hides them in chat;
color-stripping (for example in `[Chat]` logs) removes them as well. Readers still accept
markers without `#` when parsing older output. Both dots are mandatory, and the marker is
always at the end of the message.

**For other translator mod authors:** see
[`ForOtherTranslators.md`](ForOtherTranslators.md) for the full specification — field layout,
provider registry, frozen language index table, reader/writer rules, the exact `clean()`
algorithm, legacy 2.5.x compatibility and test vectors.

## Compatibility with Mindustry Tool

Mindustry Tool's `PacketReplacer` swaps the vanilla chat packet providers for
subclasses (`SendTranslatedMessageCallPacket2`). MindTranslator's `Net` proxy
therefore matches packets with `instanceof` instead of an exact class check, so
those subclassed packets are intercepted as well and MindTranslator keeps
translating chat even when Tool's feature is installed (and even when Tool's own
translation feature is disabled, which still replaces the packet classes).

Both mods can run at the same time; if both translate incoming messages, turn
off one of the two translation features (or enable MindTranslator's passive
mode) to avoid duplicate translations. Since MindTranslator is fully
client-side, no server-side interaction exists.

Additionally, the installed proxy mirrors every field of the vanilla `Net`
class (`provider`, `packetProvs`, `packetQueue`, `clientListeners`, ...,
including the v160 `packetIdTextureStream`) with values copied at install time
and kept in sync, so Tool features that inspect the network stack by reflection
(`Reflect.get(Vars.net, ...)`) keep working unchanged. (Fixed in 2.0; v160
fields added in 2.4.)

## Changelog

### 2.6.0
- **New translation marker protocol** — translated messages now end with a verifiable
  suffix marker instead of an invisible middle tag:
  `original[gray] (translation)[] [#XYYZZZ].[#WWWWWWWW].`
  The leading `#` makes both blocks valid Mindustry color tags so the codes stay hidden in
  chat and are stripped from logs. `X` is the provider id (`0` for MindTranslator), `YY` the
  target language index, `ZZZ` the original text length in hex (the offset where `[gray]`
  starts) and `WWWWWWWW` a CRC32 checksum of the cleaned original text. Both dots are
  mandatory and the marker is always at the end of the message.
- **Removed the `TR→EN` language tag prefix** — translated messages no longer get a colored
  language tag in front, and the **Show language tags** setting is gone. The target language
  is carried inside the marker instead.
- **Legacy messages still readable** — 2.5.x messages using the old `[#XXYYZZ]` middle marker
  or `[gray] (…)[]` suffix are still recognized, but new messages only use the suffix format.
- **Instant off switch** — disabling translation now bypasses all queueing and marker parsing and
  discards in-flight translation results, so messages cannot appear translated after the master
  switch is turned off. Toggling the switch is also logged.
- **Skips non-text messages** — messages containing only punctuation, symbols or emoji (e.g. `,..`)
  are not sent to the translation provider, so they no longer produce unnecessary requests/logs.

### 2.5.4
- **Fixed: re-translated incoming chat kept the old plain-text payload** — the displayed chat was
  updated, but the packet's unformatted text still carried the host's previous translation, so the
  console `[Chat]` log, overhead player text and chat-event listeners showed stale text. The
  unformatted payload now matches the new translation. Any old translation tail left after the
  replaced original region is also removed.
- **Fixed: changing a setting no longer crashes the game when `config.json` is not writable** —
  the mod logs the error and shows a toast instead.

### 2.5.3
- **Fixed: Android startup crash introduced in 2.5.2** — 2.5.2 replaced `Core.input` globally,
  which conflicts with the Android renderer's `AndroidInput` cast and crashed on launch. Mobile
  host chat is now hooked through a `ChatFragment` subclass instead, leaving `Core.input`
  untouched.

### 2.5.2
- **Fixed: host messages not translating on mobile** — hosts on Android/iOS submit chat through
  the native text-input dialog instead of the desktop chat field, so their own messages bypassed
  translation and could overwrite other players' translations. The chat input is now intercepted
  there too.
- **Fixed: empty or malformed Google responses** — a blank translation response no longer causes
  an error or gets treated as a successful translation; it now falls back to the next provider
  and retry flow correctly.

### 2.5.1
- **Host / LAN chat translation** — when you host a game yourself, your own chat messages
  are translated to your target language and other players' messages are translated to the
  "others" language before being displayed, instead of only working on remote servers.
- **Fixed: PlayerConnect / Mindustry Tool connection issues** — the `Net` proxy now
  re-synchronizes the active provider whenever Mindustry Tool swaps it for its PlayerConnect
  relay, so connecting, spawning and chat interception keep working alongside PlayerConnect.
- **Fixed: incoming chat before the world loads** — chat packets received before the client
  has finished loading are queued as in vanilla instead of being dropped.
- **Mindustry Tool warning** — the settings menu now shows a small warning when Mindustry
  Tool is installed and enabled, noting that the two mods can conflict.
- **Reduced log noise** — per-message diagnostic logs moved to debug level; errors and
  warnings are still logged.

### 2.5
- **New logo button** — the on-screen settings button now shows the white MindTranslator logo
  (with the same black background and hover-gray style as the old gear), bundled as `icon.png`
  inside the mod jar; falls back to the gear icon if the texture is unavailable.
- **Draggable settings button** — drag the button anywhere on screen; its position is remembered
  and clamped to the screen boundaries after resizes.
- **Local language detection** — `Auto` source text is detected offline on your device
  (26 languages) before contacting a translation provider, so messages already in the target
  language skip translation entirely. Controlled by the **Detect languages locally** setting
  (`localDetection`).
- **Settings dialog polish** — language pickers expand/collapse inline inside the single scroll
  pane, removing the nested-scrolling issue on desktop and mobile.
- **Fixed: failure cooldown not cleared** — a successful result where translation is not
  needed (for example, text already in the target language) now properly clears the failure
  cooldown instead of leaving translation paused.

### 2.4
- **Mindustry 160 support** — built against v160.8 and requires game build 160+.
- **Fixed: chat was not translated when Mindustry Tool was installed** — Tool's
  `PacketReplacer` replaces the vanilla chat packet providers with subclasses, so the old
  exact-class check in the `Net` proxy never matched them. Packets are now detected with
  `instanceof`, so translation works again with Tool installed regardless of whether Tool's
  own translation feature is enabled.
- **Fixed: unconfigured providers spammed errors** — selecting public LibreTranslate
  without an API key (or DeepL without a key) no longer sends a doomed request for every
  message; the provider is skipped and the automatic fallback chain is used.
- **v160 `Net` field mirror** — the proxy now also mirrors `packetIdTextureStream`
  introduced in v160.
- **README refresh** — installation, provider and compatibility sections updated for 2.4.

### 2.3
- **Choose your translation provider** — settings now have a provider selector: keep
  Google (free, no key) or switch to **DeepL** (your own free `:fx` or Pro API key) or
  **LibreTranslate** (public instance with a key, or your own self-hosted instance).
- **Automatic provider fallback** — if your selected provider fails (e.g. Google returns
  HTTP 429 on your network), the mod silently tries the other providers in turn, so chat
  keeps translating without manual switching; a failing provider is skipped for 30 s.
- **Google now uses the Chrome-extension endpoint** (`clients5.google.com … dict-chrome-ex`),
  which avoids the aggressive HTTP 429 rate-limiting of `translate.googleapis.com` while
  keeping full Google translation quality.
- **Google multi-endpoint resilience** — if the Chrome-extension endpoint fails it retries
  against the legacy `gtx` endpoint before giving up.
- **Fixed: Google translations silently returned nothing** — the Chrome-extension response
  (`[["text","detected"]]`) was being mis-parsed, so translations could fail even though
  Google answered correctly; both response shapes are parsed correctly now and responses are
  logged instead of silently dropped.
- **New keyless fallback: MyMemory** — verified translator backend (free, no key, autodetect
  supported) added to the provider list and the automatic fallback chain, so chat keeps
  translating even when Google is rate-limited.
- **Google rate-limit resilience** — requests throttled to 1.2 s apart with a retry after
  a rate-limit response, and the failure pause dropped from 60 s to 30 s so chat recovers
  faster.
- New `provider`, `apiKey` and `apiUrl` config fields (backward compatible — old configs
  load fine and default to Google).

### 2.2
- **Vietnamese (vi) added** — now one of 27 supported languages, available in all three
  language pickers.
- **Settings panel adapts to your screen** — language pickers are now multi-column grids
  (2–3 columns depending on window width) instead of long single-column lists, so every
  language fits without endless scrolling; picker heights share the dialog space and the
  dialog is clamped to the screen with DPI-consistent sizes, working on narrow windows and
  phones.

### 2.1
- **Settings dialog no longer closes accidentally on ESC** — it can only be dismissed with the
  Close button or the Android back key; ESC keeps its in-game meaning while the menu is open.
- **Fixed: settings dialog size was far too small or huge depending on UI scale** — sizes were
  being scaled twice (once by the mod, once by the UI system); the dialog now uses single-scaled
  sizes capped to the screen, so it fits on phones and tablets too.
- **Fixed: configuration race between the settings UI and the translator thread** — config fields
  are now volatile, so toggles take effect reliably.
- **Fixed: chat could stall when the translation queue was full** — overflowing messages are now
  sent immediately and untranslated instead of piling up.
- **Fixed: `Net` reflection mirror failed when `Vars.net` was a subclass** — field lookup now
  walks the whole class hierarchy.

### 2.0
- **Passive mode** (`serverTranslates`): one setting makes the mod fully passive
  on servers that already translate (e.g. foo-client servers) — no double
  translation, no double chat lines.
- **Fixed: commands were being translated** — `/commands` are now always sent as
  written; the outgoing translation eligibility check is actually enforced now.
- **Fixed: `(translation) (translation)` duplication** — already-translated text
  that no longer carries the tag/marker (reformatted by servers or produced by
  other tools) is shown as-is instead of being translated a second time.
- **Fixed: translation permanently disabled after one error** — a failed Google
  request now pauses translation for 60 seconds and resumes automatically.
- **Mindustry Tool compatibility** — the `Net` proxy mirrors the vanilla `Net`
  fields, ending `NoSuchFieldException` crashes in tools that reflect over
  `Vars.net`.

### 1.0
- Initial release: player-based settings (target / source / incoming target),
  in-game settings panel, invisible translation marker protocol, tag parsing.

## Building

Requirements: **Java 17 or newer** (the project targets Java 17 bytecode).

```bash
./gradlew clean jar
```

Output: `build/libs/MindTranslatorDesktop.jar` — desktop/PC testing only, it will **not** work on Android
(mobile needs the dexed version, see below).

## Building with GitHub Actions

This repository is set up with GitHub Actions CI to automatically build the mod on every commit.
To get a jar that works on **every platform** (PC + Android):

1. Push to the repository — the "Build Mod" workflow runs automatically.
2. Open the **Actions** tab on your repository page and select the most recent run in the list.
   If it completed successfully, there is a download link under the **Artifacts** section.
3. Download the artifact (named after the repository) and import the `MindTranslator.jar`
   contained within into Mindustry — this version works both on Android and Desktop.

### Building locally with Android support

1. Download the Android SDK, unzip it and set the `ANDROID_HOME` environment variable to its location.
2. Install a recent platform (e.g. API level 30+) — the build picks the newest `android.jar` available.
3. Add a `build-tools` folder to your PATH (e.g. `$ANDROID_HOME/build-tools/34.0.0`) so `d8` is available.
4. Run `./gradlew deploy`. If everything is set up correctly, this creates `MindTranslator.jar`
   in the `build/libs` directory that runs on both Android and desktop.

## Releasing

1. Bump `version` in `mod.json` and add the release notes to the changelog above.
2. Build the all-platform jar with `./gradlew deploy` (or download the CI artifact).
3. Create a GitHub release with tag `2.6.0` and attach the generated `MindTranslator.jar`.

## Dependencies

- [Mindustry v160.8](https://github.com/Anuken/Mindustry/releases) — `compileOnly`
- [language-detection (langdetect 1.1)](https://github.com/shuyo/language-detection) and
  [JSONIC 1.2.7](http://jsonic.osdn.jp/) — Apache 2.0, bundled for offline language detection
- Translation is provided by Google's free Chrome-extension endpoint (backed by MyMemory when
  rate-limited); selected via the in-game provider menu. Your client requires an internet
  connection.