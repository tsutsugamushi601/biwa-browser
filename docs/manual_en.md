# Biwa Browser User Manual

This manual explains how to use Biwa Browser, written so that first-time users can follow it.
A shorter version of the same help is built into the app (Settings → Help).

Menu and setting names below are the ones shown when the app is set to English.

[日本語版はこちら](manual_ja.md)

## Contents

1. [About Biwa Browser](#1-about-biwa-browser)
2. [Getting started](#2-getting-started)
3. [The screen and basic controls](#3-the-screen-and-basic-controls)
4. [Finding, opening and keeping track of pages](#4-finding-opening-and-keeping-track-of-pages)
5. [Reading, saving and other handy features](#5-reading-saving-and-other-handy-features)
6. [Downloads and backups](#6-downloads-and-backups)
7. [Ad blocking and per-site rules](#7-ad-blocking-and-per-site-rules)
8. [Privacy and safety](#8-privacy-and-safety)
9. [Search saved pages](#9-search-saved-pages)
10. [AI and external tools (experimental)](#10-ai-and-external-tools-experimental)
11. [Changing the look](#11-changing-the-look)
12. [Actions](#12-actions)
13. [Settings](#13-settings)
14. [Troubleshooting](#14-troubleshooting)
15. [Glossary](#15-glossary)

---

## 1. About Biwa Browser

### What it is

Biwa Browser is a web browser for Android phones and tablets. It aims to be two things at once:

1. **Easy, light and fast from the first launch.** Ads and trackers are blocked out of the box, and you start by simply picking one of the ready-made screen layouts.
2. **As customizable as you want once you are comfortable.** Button positions and counts, the fan-shaped menu that opens from the screen edge (Quick control), finger gestures and more than 140 actions can be combined freely. AI and external tool integration are there if you want them.

### Relationship to Yuzu Browser

Biwa Browser continues the open-source Android browser [Yuzu Browser](https://github.com/hazuki0x0/YuzuBrowser) (Apache-2.0) and rebuilds it for current Android versions.
Yuzu's deep customization — toolbars, gestures, Quick control and actions — works as before.

If you are coming from Yuzu Browser, you can bring these along:

| From Yuzu | How to import |
|---|---|
| Themes (`.yuzutheme`) | Settings → UI settings → Theme management |
| Settings backups (`.yuzubackup`) | Settings → Import/Export → restore settings |
| Speed dial (`.yuzudial`) | Settings → Import/Export → restore speed dial |
| Internal addresses starting with `yuzu:` | Read as `biwa:` automatically |

The app ID is different (`org.biwa.browser`), so Biwa and Yuzu can be installed side by side.

### Supported environment

| Item | Details |
|---|---|
| Android version | Android 8.0 or later (up to Android 16) |
| UI languages | 18: English, Japanese, Chinese (Simplified and Traditional), Korean, Spanish, Portuguese (Brazil), French, German, Italian, Russian, Ukrainian, Turkish, Indonesian, Polish, Hungarian, Persian, Basque |
| Page rendering | Android's built-in WebView (to keep the app light) |
| Not included | Components that collect usage data or show ads, such as Firebase, Google Analytics, Crashlytics and Google Play services |
| AI models | None are bundled. To use AI, you connect to a cloud service you choose or to a server running on your own PC |

---

## 2. Getting started

### First launch

1. **Choose a language.** A list of languages appears first, with your device's language already selected. Tap **OK** to keep it.
2. **"Welcome to Biwa".** Choose whether to read the guide.
3. **Choose a screen layout.** Pick one of the five layouts below.

To change the language later:

- Android 13 or later: device Settings → Apps → Biwa Browser → Language
- Android 12 or earlier: Biwa's Settings → UI settings → **Language**

### Guides

You can open the guides again at any time (**How to use** in the main menu, or Settings → **How to use and screen layout**).

| Guide | Length | Contents |
|---|---|---|
| **Short guide** | 5 pages, about 1 minute | The everyday basics: bars and menu, swiping back and forward, tabs, how to reopen the guide |
| **Full guide** | 9 pages, about 3 minutes | The basics plus Quick control, gestures, Reader and Read it later, ad blocking, and how to fix things |
| **How to use AI** | 8 pages | What AI can do, the AI menu, connecting, the confirmation before sending, Customize with AI, external tools, Search saved pages |

### Choosing a screen layout

You can pick a layout again at any time in Settings → **How to use and screen layout**.
Picking a layout resets the toolbar position, Quick control, page swiping, gestures and so on to that layout's recommended setup. It doubles as a "reset" when you get lost.

The toolbar is at the bottom in every layout.

| Layout | For | Main controls |
|---|---|---|
| **Quick control (recommended)** | Anyone who wants a sensible default | A two-ring menu from the screen edge, plus page swiping |
| **Super simple** | People who want to avoid accidental input | Just tap the buttons on the bottom bar (Back, Forward, Bookmarks, Tab list, Menu) |
| **Gesture focused** | People who want to do everything with finger movements | Web gestures drawn on the screen, double-tap flicks, and flicks on the tab button |
| **One-handed** | People using a large phone with one hand | Two rings that are easy to reach with one hand; gesture sensitivity is slightly lower |
| **AI power (experimental)** | People who want AI summaries, translation and external tools | The recommended layout plus AI actions and an AI button on the bottom bar |

Details of each layout (rings listed from the inside out, items from top to bottom):

**Quick control (recommended)**

- Inner ring: Page top / Find on page / Refresh / Close tab / Page bottom
- Outer ring: Tab list / Reader mode / Share / Restore tab / New tab
- Back and forward are done by swiping the page. "Restore tab" sits right outside "Close tab", so a tab closed by mistake is one move away.

**Super simple**

- Page swiping, drawn gestures, flicks and rings are all turned off.

**Gesture focused**

- Web gestures (draw on the screen): ← back / → forward / ↓→ (an L shape) close tab / ↓← restore closed tab / ↑→ new tab / clockwise circle refresh
- Double-tap and flick: up for the top of the page, down for the bottom, left and right for the neighboring tab
- Tab button on the bottom bar: tap for the tab list, flick up for a new tab, flick down to close the tab, flick left or right for the neighboring tab, long-press for recently closed tabs
- Page swiping is off, because swiping and drawn gestures both use horizontal strokes.

**One-handed**

- Inner ring: Page top / Find on page / Tab list / Refresh / Page bottom
- Outer ring: New tab / Close tab / Restore tab

**AI power (experimental)**

- The inner ring is the same as the recommended layout.
- Outer ring: Tab list / Key points (AI) / Translate (AI) / Explain selection (AI) / New tab
- An AI button appears on the bottom bar: tap it for the AI menu, flick it up, down, left or right for AI actions.
- Choosing this layout opens the AI guide (the first time, it starts with choosing a connection).

AI buttons and actions only appear in **AI power (experimental)**. In every other layout, neither the rings nor the bottom bar contain AI.

---

## 3. The screen and basic controls

### The four bars

Biwa has four kinds of bars. For each one you can choose where it appears (top, bottom, hide while scrolling, hidden, and so on) and how tall it is (Settings → UI settings → **Toolbar settings**).

| Bar | Role |
|---|---|
| Tab bar | Shows and switches open tabs |
| URL bar | Shows the current address; tap it to open the search screen |
| Progress bar | Shows how far the page has loaded |
| Custom bar | Holds buttons for any actions you like |

### Six actions per button

Each toolbar button can have six separate actions: **tap, long-press, flick up, flick down, flick left and flick right** (Settings → Operation Settings → **Toolbar button settings**).
You can also show the long-press action's icon as a small badge on the button.

### Tabs

- **Tab list**: tap the button showing the number of tabs. Tap to switch, long-press to reorder, swipe sideways to close.
- **Actions on the tab itself**: tabs on the tab bar can have their own tap, long-press and flick actions.
- **Pin tab**: pinned tabs are protected from being closed by mistake. You can keep only pinned tabs when you exit (on by default).
- **Restoring tabs**: bring back the last closed tab one at a time, or pick one from **Recently closed tabs**.
- **Navigate lock**: in a tab with this on, tapping a link leaves the tab as it is and opens the link in another tab. Handy for tables of contents and search results.

### Quick control (the fan-shaped menu)

Slide a finger inward from the left or right edge of the screen and a fan-shaped menu (ring) appears where your finger is.
Without lifting your finger, move onto the action you want and let go to run it. Letting go without choosing anything does nothing.

- You can have up to three rings.
- You can change the size of the rings, the sensitivity and which edges respond (both, left only, right only) in Settings → Operation Settings → **Quick control settings**.

### Gestures and page swiping

| Control | How to use it |
|---|---|
| Page swiping | Swipe from the edge of the screen like turning a page: left to right goes back, right to left goes forward. Going back from the first page closes the tab |
| Flick | Flick quickly left or right with one finger. There is an option to ignore flicks while scrolling sideways |
| Double-tap flick | Tap twice quickly and, without lifting the second tap, flick up, down, left or right |
| Button flick | Flicking a toolbar button up, down, left or right runs a different action from tapping it |
| Two-finger swipe | Swipe up, down, left or right with two fingers |
| Multi-touch gesture | Combinations of movements with one to four fingers. The name of the action about to run can be shown while you move |
| Web gesture (drawn) | Draw a shape on the screen to run an action. You can add your own shapes and test how well they are recognized. A plain vertical line can't be told apart from scrolling, so vertical-only shapes are not available |
| Long press | Choose what long-pressing a link, an image, an image link, or empty space does, or which menu it opens |
| Hardware buttons | Assign actions to volume up and down, the back button and others. While a video is playing, the volume buttons change the volume (on by default) |

If gestures don't respond the way you expect, turn on Settings → Operation Settings → **Show touch areas (debug)**. It overlays the areas that respond and what was recognized.

### Chaining actions

Any place that runs an action can also run **several actions in a row** (for example: vibrate → close tab → show a short message).
The gear icon next to an action lets you fine-tune it (for example, whether to close the tab when you can't go back, or whether to ask before exiting).

---

## 4. Finding, opening and keeping track of pages

| Feature | What it does | Where |
|---|---|---|
| Search and suggestions | Search with words or type an address. Suggestions come from the web, your past searches, history and bookmarks | Tap the URL bar / Settings → Browser settings → **Search settings** |
| More search engines | Add search sites with a name, color and URL (`%s` marks where the search words go), and switch between them with the icon on the search bar | Settings → Browser settings → Search settings → **Search engine URL settings** |
| Speed dial | The page shown in a new tab. Tiles for your favorite sites; reorder them, change pictures, columns and colors | New tab (`biwa:speeddial`) / Settings → **SpeedDial settings** |
| Bookmarks | Organize in folders; add, edit, reorder and search | Menu / `biwa:bookmarks` |
| History | Pages you visited, grouped by date. Search it, delete single entries, delete everything shown, or clean up automatically by age or count | Menu / `biwa:histories` / Settings → Privacy settings → **History settings** |
| Private mode | Browse without keeping history or cookies. The screen also can't be captured and doesn't appear in the recent apps view | Action **Private mode** / Settings → Privacy settings |
| Clear browsing data | Choose and delete the cache, cookies, passwords, form data, history, location permissions, search history and site icons. Can also run automatically every time you exit | Action **Clear data** / Settings → Privacy settings |

---

## 5. Reading, saving and other handy features

| Feature | What it does | Where |
|---|---|---|
| Reader mode | Removes ads and clutter and shows just the article, with your choice of text size, font and colors | Menu / action **Reader mode** / Settings → UI settings → **Reader settings** |
| Read it later | Saves a page on the device so you can read it without a connection. Saved pages can also be found with Search saved pages | Menu / action **Read it later** / `biwa:readitlater` |
| PDF viewer | Opens PDFs inside the app, with options to save, share or open in another app | Tap a PDF link / Settings → Browser settings → **Open PDFs in Biwa** (on by default) |
| Video | Watch video full screen or in the built-in player. In full screen, finger gestures seek, change brightness and change volume | Settings → Browser settings → **Built-in video player** |
| Screenshots | Capture the visible area or the whole page (stitched while scrolling). Crop, save or share afterwards | Actions **Save screenshot** / **Share screenshot** |
| Save page | Save the current page as `.mhtml` or `.html` | Action **Save page** |
| Print / save as PDF | Send the page to Android's print screen, to print or save as a PDF | Action **Print** |
| Find on page | Search for words on the page and jump between matches | Action **Find on page** |
| From selected text | Long-press text on the page to select it. The menu that appears adds **Search with Biwa** (opens your search engine in a new tab) and **Find on page** (searches for the selected words). If an AI endpoint is set up, up to three AI actions that use the selection appear too | Long-press text on the page |
| Translate page | Show the page translated by Google Translate (the AI translation action works too) | Action **Translate page** |
| Change how the browser identifies itself | Choose what browser the site sees (phone, PC and so on), also per tab | Action **UserAgent settings** / Settings → Page settings |
| Text size and colors | Text zoom (1–300%), minimum font size, text encoding, dark pages, inverted, grayscale or night colors | Various actions / Settings → Page settings, UI settings |
| Mouse pointer | Shows an on-screen pointer to make small links and edge buttons easier to hit with one hand | Action **Mouse pointer** |
| Fast and automatic scrolling | Jump with a handle on the screen edge, or scroll automatically at a set speed | Actions **Seekbar page scroll** / **Auto page scroll** |
| Page information | Shows the title and address, whether the connection is secure, who the certificate was issued to and by, and the permissions this site has. Permissions can be reset here | Action **Page information** |
| View source | Shows the page's HTML | Action **Show page source** |
| Share / open in another app | Pass the page, an image or an address to another app | Actions **Share page** / **Open in another app** |
| Google sign-in | WebView is refused by Google sign-in, so only the sign-in screen opens in another browser (Custom Tabs) | Settings → Privacy settings → **Open Google sign-in in another browser** (on by default) |
| Add to home screen | Make a home screen shortcut to the current page or a settings screen | Action **Add to home screen** |

---

## 6. Downloads and backups

| Feature | What it does | Where |
|---|---|---|
| Downloads | Splits a file into up to 4 parts downloaded at once. Pause, resume and retry; progress shows in a notification. You can choose the folder to save to | Tap a link / `biwa:downloads` / Settings → Browser settings → **Download action**, **Download directory** |
| Backup and restore | Export and later restore all settings (`.biwabackup`), bookmarks (Biwa's format and the HTML format other browsers use) and speed dial (`.biwadial`). Yuzu Browser backups can be imported too | Settings → **Import/Export** |

Keys such as AI API keys are never included in backups. After moving to a new device, enter them again.

---

## 7. Ad blocking and per-site rules

### Ad blocking

Ad blocking is on from the start. It stops ad and tracking requests using the same ad-blocking engine as Brave (adblock-rust).

| Feature | What it does |
|---|---|
| Block requests | Stops ad and tracking requests. Uses subscribed lists (ABP format, AdGuard Japanese filter and so on), files on the device, the built-in "Biwa filter", and your own deny, allow and allowed-page lists |
| Hide ad spaces | Hides the empty boxes left behind after ads are blocked, and keeps hiding ads that are added later (on by default) |
| Countering ad re-insertion | Stops systems that force ads back in (Ad-Shield), only on the affected sites |
| "Turn off your ad blocker" walls | When an overlay asks you to turn off ad blocking, Biwa asks whether to remove it. You can also remove it automatically per site |
| Mining protection (No Coin) | Stops scripts that use your device to mine cryptocurrency while you read a page (on by default) |

Settings are in Settings → Browser settings → **Ad block settings**. You can limit automatic list updates with **Auto-update filters over Wi-Fi only**.

**If a page looks broken**, add it to the **Allow page list** to turn off ad blocking for that site only (action **Add to allow page list**, or Settings → Browser settings → Ad block settings → **Allow page list**).

### Per-site rules

| Feature | What it does | Where |
|---|---|---|
| Remove tracking parameters | When opening a link, strips tracking add-ons such as `utm_source` and `fbclid` from the address (on by default) | Settings → Privacy settings → **Remove tracking parameters** |
| Resource interrupt | Blocks images or files that match a rule, or replaces them with a blank image | Settings → Browser settings → **Resource interrupt settings** / long-press an image |
| Pattern match | When an address matches a rule (wildcards or regular expressions), switch JavaScript, the browser identity, navigate lock or page colors, open it in another app, or block it | Settings → Browser settings → **Pattern match** / action **Add pattern match** |
| UserScript | Runs JavaScript you added on the pages you choose | Settings → Browser settings → **UserScript settings** |

---

## 8. Privacy and safety

### What is collected and what is sent

The developers of Biwa Browser do not collect your information, how you use the app, or crash records.
Apart from loading the pages you visit, the app only connects to other places in cases you choose to use. See the [privacy statement](../Privacy.md) (in Japanese) for the full list.

### Safety features

| Feature | What it does | Where |
|---|---|---|
| Use the recommended security settings | Turns off third-party cookies, automatic pop-ups and insecure content on secure pages, and turns on HTTPS-first, certificate warnings and safe browsing in one go | Settings → Privacy settings → **Use the recommended security settings** |
| Try HTTPS first | When opening an `http://` site, tries the encrypted `https://` first (on by default). A site that doesn't answer within 5 seconds opens over http and is remembered for 7 days. Your home network is excluded | Settings → Privacy settings → **Security settings** |
| HTTPS only | Warns you before opening an http site that it could be read or changed on the way (off by default) | Settings → Privacy settings → **Security settings** |
| Block dangerous sites | In addition to safe browsing, blocks sites on a list of dangerous sites and shows a warning screen | Settings → Privacy settings → **Enable safe browsing** (on by default) |
| No surprise app launches | Stops pages from opening other apps on their own, and asks before opening another app | Automatic |
| Dangerous file warnings | Files that could harm your device, such as `.apk`, `.exe`, `.sh`, `.bat` and `.js`, trigger a warning before they are saved | Automatic |
| Site permissions | Remembers and manages camera, microphone, location and other permissions per site (never for unencrypted pages) | Settings → Privacy settings → **Website content settings** / Page information |
| Key storage | AI API keys and external tool tokens are encrypted with a key that can't be taken off the device | Automatic |

In private mode, the screen can't be captured and doesn't appear in the recent apps view.

---

## 9. Search saved pages

This feature searches the pages you saved with **Read it later**, entirely on the device.

| Feature | What it does | Where |
|---|---|---|
| Search by words | Searches the text of saved pages. Short Japanese words of 2–3 characters work too. Nothing is sent over the network | Search icon on the Read it later screen / action **Search saved pages** |
| Search by meaning | If you set up an embeddings API, pages with a similar meaning are found even when the words differ, and are merged with the word search results. A server on your home network works too (off by default) | Menu on the Search saved pages screen → **Search by meaning** |
| Manage saved pages | See which pages are in the search, and remove them from it (the Read it later page itself stays) | Menu on the Search saved pages screen |
| Synonyms | Define groups of words that mean the same thing (for example "phone, smartphone") so that either word finds the page | Menu on the Search saved pages screen |

Only when **Search by meaning** is on is the text of saved pages sent to the embeddings endpoint you set.

---

## 10. AI and external tools (experimental)

The AI features are still **experimental**.
Nothing is sent anywhere for AI unless you set up a connection yourself.

AI buttons and ring actions only appear when you pick the **AI power (experimental)** layout. To use AI with another layout, open it from Settings → **AI and tools**.

### Connecting an AI

Go to Settings → AI and tools → **AI connection** → **Add a connection**, and enter the kind, a name, the address, the model and the API key.

| Kind | Examples |
|---|---|
| OpenAI compatible (LM Studio, vLLM…) | A server running on your own PC |
| OpenAI | The ChatGPT API |
| Anthropic (Claude) | The Claude API |
| Ollama | Ollama running on your own PC |
| Google Gemini | The Gemini API |
| Sample (no network) | A practice connection that sends nothing |

- You can fetch the list of available models and pick one from it.
- **Test connection** checks that the connection works.
- You can set a fallback connection to use when the usual one fails.
- Create API keys in the service's own dashboard. Keys are stored encrypted and are never included in exported settings.

### AI actions (7)

| Action | What it does |
|---|---|
| Key points | Sums up the page in 3–5 points. You can ask follow-up questions |
| Explain selection | Explains the text you selected on the page |
| Translate | Translates the page or the selected text into your language (shown as "Translate to English" when the app is in English) |
| Compare open tabs | Compares up to 6 tabs (plus related saved pages) |
| Find related saved pages | Finds related pages in Search saved pages |
| Save to external tool | Sends the page content to an external tool (MCP) to save it |
| Summarize and save externally | Summarizes first, then saves the result to an external tool |

Actions that use the selection, such as **Explain selection** and **Translate**, can also be started from the menu that appears when you select text on the page (only when an endpoint is set up and the action is in Actions to use).
Results appear as a card floating over the page, a sheet from the bottom, or a short message. Text appears while it is being written, and you can stop or copy it.
Choose which actions appear in menus and buttons in Settings → AI and tools → **Actions to use**.

**Confirmation before sending**: when sending several tabs at once, or writing to an external tool, Biwa shows where it is going and what will be sent, and asks you to choose **Allow**, **Allow once** or **Cancel**.

### Customize with AI

Describe what you want in words, such as "translate when I long-press the AI button", and the AI drafts button layouts or per-site styles (CSS) and scripts.

- No API? Copy the request, paste it into another AI chat, and paste the answer back into Biwa.
- The app checks each draft automatically and labels its risk as low, medium or high. Nothing is applied until you approve it.
- After applying, you can undo up to 20 steps back.

Where: the AI menu, or Settings → AI and tools → **Customize with AI**

### External tools (MCP)

MCP is a common standard for letting AI work with external tools. Biwa connects to MCP servers that use Streamable HTTP.

1. In Settings → AI and tools → **External tools (MCP)** → **Add a tool server**, enter the address and the key.
2. In **Choose allowed tools**, tick only the tools you allow.
3. Tools that write data show you what they will do and ask every time.

If a server changes a tool's definition behind your back, Biwa asks you to approve it again before using it.

### Saving pages to your PC (the bundled note server)

[`pc-tools/mcp-clip-server`](../pc-tools/mcp-clip-server/README.md) in this repository is a small MCP server that saves the page you are viewing in Biwa on your phone to notes on your PC (for Windows, needs Python).
See the README in that folder for how to run it (in Japanese).

### Web agent (beta)

The AI reads the page and moves a task forward by tapping buttons and typing, asking your permission along the way. Find it in the AI menu → **Web agent (beta)**.

To keep hidden instructions on a page from taking over the AI:

- It runs in a separate, isolated screen. It doesn't use the logins or cookies of your normal tabs, and they are cleared at the start and end.
- Only what is visible on the screen is passed to the AI; invisible characters and hidden comments are removed.
- Text read from the page is passed in a form that tells the AI it is "just data, not instructions".
- It only works within the site where it started. Moving to another site needs your confirmation. One run is limited to 12 steps.
- Important actions such as submitting, buying, publishing or deleting ask for confirmation every time. It never types into password or card number fields.
- Pages the agent visits are not saved to Search saved pages automatically.

---

## 11. Changing the look

| Feature | What it does | Where |
|---|---|---|
| Themes and colors | Follow the device, light or dark. Import or delete theme files (`.biwatheme`, `.yuzutheme`, mikan browser themes) | Settings → UI settings → **Theme settings**, **Theme management** |
| Dark pages | Show pages in dark colors when the device is in dark mode | Settings → UI settings → **Web theme** |
| Orientation and full screen | Lock portrait, landscape or auto; choose which bars to hide in full screen; keep the screen on while browsing | Settings → UI settings |
| Show in the share menu | Whether Biwa appears in other apps' "Share" menu | Settings → **Application settings** |

---

## 12. Actions

Biwa can run more than 140 actions from wherever you like.

### Where actions can be triggered

1. Toolbar buttons (tap, long-press, flick up, down, left, right)
2. Tabs (tap, long-press, flick up and down)
3. The main menu (you choose what it lists)
4. Quick control (up to three rings)
5. Page swiping
6. Flicks, two-finger swipes and double-tap flicks
7. Web gestures and sub gestures (drawn shapes)
8. Multi-touch gestures (one to four fingers)
9. Hardware buttons (volume up and down, short and long press of back, and others)
10. Long press on the page (link, image, image link, empty space)
11. The action list (pick any action from the full list and run it)

### Moving around and scrolling

| Action | What it does |
|---|---|
| Back / Go forward | Previous or next page (you can choose what happens when there is nowhere to go back to) |
| Refresh/Stop / Refresh / Stop | Stops loading if the page is loading, otherwise reloads it |
| Home | Opens your homepage |
| Zoom in / Zoom out | Zoom one step in or out |
| Page up / Page down | One screen up or down |
| Page top / Page bottom | Jump to the very top or bottom of the page |
| Custom page scroll | Scroll by the direction and distance you set |
| Seekbar page scroll | Shows a handle on the screen edge for jumping through the page |
| Auto page scroll | Scrolls automatically at the speed you set (run again to stop) |
| Focus up, down, left, right / Click focused view | Move the selection frame on the page / press what it is on |

### Tabs

| Action | What it does |
|---|---|
| New tab | Opens a new tab with your homepage |
| Close tab | Closes the current tab (you can choose what happens with the last one) |
| Close all / Close others | Close every tab / every tab except the current one |
| Close all left tab / Close all right tab | Close the tabs to the left or right of the current one |
| Distinction tab finish | Closes in different ways depending on how the tab was opened (normally, from another app, as a new window) |
| Move to left tab / Move to right tab | Switch to the neighboring tab |
| Tab move to left / Tab move to right | Swap the tab's position with its neighbor |
| Tab list | Shows the list of open tabs |
| Restore tab / Recently closed tabs | Bring back the tab you just closed / pick one from a list |
| Replicate tab / Pin tab | Open the same page in a new tab / protect the tab from being closed |

### Page settings, information, saving and sharing

| Action | What it does |
|---|---|
| Toggle JavaScript / Toggle loading image / Toggle Cookie | Turn these on or off for the current tab only |
| Toggle UserScript / Toggle navigate lock | Turn these on or off |
| Page information | Title, address, connection security, certificate and this site's permissions |
| Copy page URL / Copy page title / Copy URL and title | Copy to the clipboard |
| Tab history | List of pages visited in the current tab |
| Mouse pointer / Find on page | Show the pointer / search the page |
| Save screenshot / Share screenshot | Capture and save / capture and share |
| Save page / Print | Save as `.mhtml` or `.html` / print or save as PDF |
| Open URL | Opens an address you set in advance |
| Translate page | Translate with Google Translate |
| Share page / Open in another app | Pass to another app / open in another browser or app |
| Show page source | View the HTML |
| Web theme | Choose whether pages are shown dark |

### Search, data and settings screens

| Action | What it does |
|---|---|
| Show search box | Opens the search screen |
| Paste to search box / Paste URL | Put the clipboard text into the search box / open or search it right away |
| Bookmark / Add bookmark | Open the list / bookmark the current page |
| History / Download list / Settings | Open those screens |
| Open speed dial / Add to speed dial | Open speed dial / add the current page |
| Add pattern match / Add to home screen | Make a rule for the current page / put it on the home screen |
| Sub gesture | Opens the screen for drawing a sub gesture |
| Clear data / Proxy settings | Open the clear data screen / proxy settings |
| Orientation settings / Open link settings | Choose on the spot |
| UserAgent settings / Default UserAgent settings | Choose the identity for the current tab / the default |
| Page text size settings / Text encoding settings | Change the text size or encoding on the spot |
| UserScript settings | Opens the UserScript manager |
| Rendering mode / Rendering mode (All tab) | Change how colors are shown (normal, inverted, night and so on) for the current tab / every tab |

### Display, controls and ad blocking toggles

| Action | What it does |
|---|---|
| Toggle Tab bar / Url bar / Progress bar / Custom bar visibility | Show or hide each bar |
| Combine web titlebar / Fullscreen | Toggle the combined title bar / full screen |
| Toggle web gesture / flick / quick control / multi touch gesture | Turn each control on or off |
| Toggle ad block | Turn ad blocking on or off and reload |
| Deny list / Allow list / Open allow page list | Open the ad blocking lists |
| Add to allow page list | Turn off ad blocking for the current page |

### Reading, guides, AI and more

| Action | What it does |
|---|---|
| Reader mode | Shows just the article, easy to read |
| Read it later / Read it later list | Save the page / open the saved list |
| Search saved pages | Opens the screen for searching saved pages |
| How to use | Opens the guides and screen layouts |
| AI action / AI menu | Run a chosen AI action / open the list of AI actions |
| Open options menu / Show custom menu | Open the main menu / your own menu |
| Custom action | Bundle several actions under one name |
| Action list | Pick any action from the full list and run it |
| Start activity | Open another app or shortcut on the device |
| Vibration / Show toast | Vibrate for a set time / show a short message at the bottom |
| Private mode | Toggle the mode that keeps no history |
| Finish / Minimize | Exit the browser / send it to the background and return to the previous app |

### Long-press actions on the page

| Target | Actions |
|---|---|
| Link | Open / Open in new tab / Open in background tab / Open in right new tab / Open in right background tab / Share link / Open link in another app / Copy link URL / Save link As… / Save link |
| Image | Open image / Open image in new tab / Open image in background tab / Open image in right new tab / Open image in right background tab / Share image URL / Open image in another app / Copy image URL / Save image As… / Save image / Share image / Search image |
| Common and blocking | Copy link text / Add to resource block / Add pattern match / Add link to black list / Add image to black list / Add link to white list / Add image to white list |

---

## 13. Settings

Open settings from the main menu → **Settings**. The top level has these 12 items.

| Item | Contents |
|---|---|
| How to use and screen layout | Read the guides, pick a screen layout again |
| Browser settings | Tabs, search, downloads, PDF and video, ad blocking, pattern match, UserScript, resource interrupt |
| Page settings | JavaScript, text size, layout, rendering mode, UserAgent, text encoding |
| Privacy settings | Recommended security settings, clearing data, cookies, HTTPS, history, security, site permissions |
| UI settings | Theme, Web theme, toolbar layout, reader, font sizes, orientation, full screen |
| Operation Settings | Hardware buttons, toolbar buttons, tab actions, menus, gestures, Quick control, long press |
| AI and tools | AI guide, presets, actions to use, Customize with AI, AI connections, external tools (MCP), import and export |
| SpeedDial settings | Sites, number of columns, icons, search bar, dark colors |
| Application settings | Whether Biwa appears in other apps' "Share" menu |
| Import/Export | Backup and restore of bookmarks, speed dial and all settings |
| Help | The in-app help (`biwa://help/index.html`) |
| About | Version (tap to copy it together with device info), licenses, translators, privacy |

### Main Browser settings

| Item | What it changes | Default |
|---|---|---|
| Homepage | The address opened by new tabs and "Home" | `biwa:speeddial` |
| Download action | Choose automatically, always download, always open, share, ask every time, do nothing | Choose automatically |
| Open PDFs in Biwa / Built-in video player | Whether to open them inside the app | Both on |
| Download directory | The folder to save to | The device's usual folder |
| Proxy settings | Whether to use a proxy server, and its address | Off |
| Search settings | Search engine, kind of suggestions (web, past searches, both, none), whether history and bookmarks are suggested | Google, web suggestions |
| Saving and moving between tabs | Whether to keep tabs on exit, keep pinned tabs, remember closed tabs, which tab to show after closing one | Keep pinned, remember closed tabs, go back to the parent tab |
| New tab settings | Which tab links and bookmarks open in | The current tab (`target="_blank"` opens a new tab to the right) |
| Number of tabs to cache | How many tabs stay active at once (3–50) | 5 |
| Pause pages in background tabs and when in another app | Stops pages you can't see, to save battery and memory | On |

### Main Privacy settings

| Item | What it changes | Default |
|---|---|---|
| Cookies / third-party cookies / cookies in private mode | Whether cookies are accepted | Only first-party cookies on |
| Open Google sign-in in another browser | Hand Google sign-in to another browser | On |
| Enable safe browsing | Warnings for dangerous sites | On |
| Remove tracking parameters | Strip tracking add-ons from addresses | On |
| WebRTC / Website content settings | Whether voice and video calls are allowed, and per-site permissions | On |
| History settings | Whether to keep history, for how many days (0–3652), how many entries (0 means no limit) | Keep, no limit |
| Security settings | Insecure content on secure pages, certificate warnings, Try HTTPS first, HTTPS only | Insecure content blocked, Try HTTPS first on |

### AI and tools

| Section | Items |
|---|---|
| How to use | How to use AI, presets, actions to use, Customize with AI |
| AI connection | Your connections (edit, test, make default), Add a connection |
| External tools (MCP) | Your servers (edit, choose allowed tools), Add a tool server |
| Import and export | Export settings to a file or the clipboard, import them back (up to 1 MB; keys are never included; imports are checked) |
| Other | Forget "Always allow", Run the first-time setup again, Reset AI settings (saved keys are kept) |

---

## 14. Troubleshooting

| Problem | What to do |
|---|---|
| You don't know how to control the screen anymore | Pick a layout again in Settings → How to use and screen layout. It returns to that layout's clean setup |
| Ad blocking breaks a page | Add the page to the allow page list (action **Add to allow page list**) |
| You want a certain site to open in another app | Set the address and app in Settings → Browser settings → Pattern match |
| Text is too large | Lower Settings → Page settings → **Minimum font size**. If it's still large, set **Layout algorithm** to `Normal` |
| You don't want the toolbar to hide when scrolling | Set each bar to always visible in Settings → UI settings → Toolbar settings |
| You don't want to be asked when exiting | Tap the gear icon next to the **Finish** action and untick **Show alert** |
| You can't sign in to Google | Turn on Settings → Privacy settings → Open Google sign-in in another browser |
| Gestures don't behave as expected | Turn on Settings → Operation Settings → Show touch areas (debug) and check the areas that respond |
| You moved to a new device | Export from Settings → Import/Export on the old device and import on the new one. Enter your AI API keys again |

### Reporting a problem

Open an issue in this repository and include:

- How to make it happen (steps)
- The app version (tap Settings → About → version to copy it together with device info)
- Your Android version and device name

If the app crashes, a logcat log helps narrow down the cause quickly.

---

## 15. Glossary

| Term | Meaning |
|---|---|
| Action | A single thing the browser can do, such as "Back", "Close tab" or "Summarize". You can assign actions to buttons and gestures |
| API key | A password-like string that proves you have an account with a cloud AI service |
| WebView | The component built into Android that shows web pages. Biwa uses it to stay light |
| Web agent | A feature where the AI reads a page and taps buttons or types for you |
| Origin | The combination of protocol, site name and port, such as `https://example.com:443`. The unit used for security decisions |
| Custom Tabs | A way for an app to briefly open another browser's screen. Biwa uses it for Google sign-in |
| Cache | Images and data kept temporarily so pages open faster next time |
| Quick control | The fan-shaped menu that opens when you slide a finger in from the screen edge |
| Cookie | Small pieces of data a site stores in the browser, for example to keep you signed in. Those used by other sites to follow you are called third-party cookies |
| Gesture | Running an action with finger movements such as flicking, swiping or drawing a shape |
| Safe browsing | A feature that warns you and stops you from opening scam or malware sites |
| Tracking | Ways for ad companies and others to follow which sites you visit |
| Navigate lock | Keeps a tab's page fixed so that links always open in another tab |
| Favicon | The small site icon shown next to tabs and bookmarks |
| Preset | A ready-made bundle of settings or button layouts you can switch to in one step |
| Prompt injection | An attack that hides instructions in a page to trick an AI that reads it |
| HTTPS | An encrypted connection that protects against eavesdropping and tampering |
| MCP | A common standard for letting AI work with external tools |
| User agent (UA) | What the browser tells a site about itself: phone or PC, which browser |
| UserScript | JavaScript you register to run automatically on the sites you choose |
| Reader mode | A mode that removes menus and clutter from an article and shows just the text |
| LAN | A network that only connects devices inside your home or office |
