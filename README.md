# ImgPrev

> **⚠️ Warning:** **Imgur is blocked in the UK**, so Imgur images won't load for UK players. Postimages, ImgBB and Catbox work in the UK and are supported. **Klipy page links** (`klipy.com/gifs/…`) can't be converted. Right-click the GIF and copy its image address instead.

Hover previews for image links in Minecraft chat, for Fabric on Minecraft 26.2 and 26.3.

ImgPrev turns image links into short tokens you can send without the link text. Anyone with ImgPrev sees a small label such as `[▶ GIF]` or `[⧈ Image]`, and hovering over it shows the image or animated GIF. Players without the mod see the token as plain text, so nothing breaks for them.

Tokens look like `<~GXJtM2nNFCzT3etvzOBK~>`. They contain no links, so chat filters and link-blocking won't touch them. Since 0.3.0, tokens are shorter, and players need 0.3.0 or newer to preview them. Tokens from older versions still work.

## Features

- **Previews** for Giphy, Imgur, Tenor, Discord emoji, stickers and attachments, Gyazo, Klipy, Postimages, ImgBB, Catbox and Litterbox, and FixTweet tweet GIFs (`gif.fxtwitter.com`). Still images, animated GIFs, animated WebP and animated PNG (APNG, which Discord stickers use) are all supported.
- **Share page links work too.** Postimages (`postimg.cc/…`) and ImgBB (`ibb.co/…`) page links are looked up when you convert them, so you don't need to find the direct image address.
- **Full-resolution drawing.** Previews are decoded at your screen's resolution and scaled smoothly.
- **Images in chat (optional).** Show each image, shrunk down, right under its message, with the rest of the chat moving up to make room. Off by default.
- **Full-screen viewer.** Double-click any image or GIF in chat to open it full screen, then zoom in and drag around to look closely.
- **Auto-convert links.** Optionally turns links you send into tokens automatically. This also works in commands such as party chat (`/pc`) or `/msg`.
- **Saved images.** Save a GIF under a name with `/img save funnycat <link>`, then send it any time with `/img funnycat`, or optionally by typing `:funnycat:` in a message.
- **Share screenshots without leaving the game.** Click [Share] on the screenshot message and ImgPrev uploads it for you, temporarily or permanently, as you choose.
- **Settings screen** with `/imgprev settings` or through Mod Menu, plus `/imgprev` chat commands for quick changes.
- **Label colours.** Each kind of label (GIF, Image, Emoji, Sticker, Discord) has its own colour. Pick a preset or type any hex colour.
- **Client-side only.** Works on any server. The server only ever sees the token text.

## Installation

1. Install [Fabric Loader](https://fabricmc.net/use/) 0.19.3 or newer for Minecraft 26.2 or 26.3.
2. Put [Fabric API](https://modrinth.com/mod/fabric-api) in your `mods` folder: 0.161.0+26.2 or newer for Minecraft 26.2, or 0.166.2+26.3 or newer for 26.3.
3. Download the jar for your Minecraft version from the [releases page](https://github.com/CJWM-Dev/imgprev/releases) and put it in your `mods` folder: `imgprev-<version>+26.2.jar` for 26.2, or `imgprev-<version>+26.3.jar` for 26.3.
4. Optional, for the settings screen: add [Cloth Config](https://modrinth.com/mod/cloth-config) (26.2.155 for 26.2, 26.3.159 for 26.3). Add [Mod Menu](https://modrinth.com/mod/modmenu) (20.0.3 for 26.2, 21.0.1 for 26.3) to open it from the Mods list as well.

Requires Java 25.

## Using it

**Sending an image:** Use `/imglink <link>` to copy a token to your clipboard, or `/imglink chat <link>` to put the token straight into the chat box. If auto-convert is on, you can just paste a link and press Enter.

**Saved images:** Keep the GIFs you use most under short names. They're stored in `config/imgprev-saved.json`, which you can back up or give to a friend. After changing that file while the game is running, type `/imgprev reload`.

| Command | What it does |
|---|---|
| `/img save <name> <link>` | Save an image. Leave out the link to use the one you copied. Names use up to 32 letters, numbers, `_` and `-`, and capitals don't matter |
| `/img <name>` | Put the saved image in the chat box, ready to send |
| `/img` or `/img list` | List your saved images. Hover one to preview it, or click it to put it in the chat box |
| `/img remove <name>` | Delete a saved image |
| `/imgprev instantsend on` | Make `/img <name>` send straight away instead |
| `/imgprev shortcuts on` | Typing `:name:` in a message sends that saved image. Works in chat and in the commands auto-convert covers, such as `/pc` |

Both settings are off by default and are also in the settings screen under Sending.

**Sharing screenshots:** Press F2 to take a screenshot, then click **[Share]** on the "Saved screenshot as…" message and press Enter. ImgPrev uploads it and puts the token in your chat box, so you never leave the game. Or type `/img upload` for your newest screenshot, or `/img upload <file>` for another one from your screenshots folder.

Uploads are anonymous and need no account. **Anyone with the link can see an upload.** Choose where they go in the settings screen (Sending → Screenshot uploads), or with a command:

| Command | Where uploads go |
|---|---|
| `/imgprev uploads temporary [1h\|12h\|24h\|72h]` | **Temporary** (the default): [Litterbox](https://litterbox.catbox.moe) deletes them after the time you pick, 24 hours unless you choose otherwise |
| `/imgprev uploads permanent` | **Permanent**: [Catbox](https://catbox.moe) keeps them, and anonymous uploads can't be deleted |

**Upload every screenshot:** turn on "Upload every screenshot" in the same place, or type `/imgprev uploads auto on`. Each screenshot you take is then uploaded straight away and its link copied to your clipboard, ready to paste anywhere. Click **[Put in chat]** on the message to send it as a token instead. This is off by default, since anyone with the link can see the screenshot.

Only images in your screenshots folder can be uploaded. Screenshots over 8 MB are scaled down and sent as JPEG; GIF and WebP files over 8 MB can't be uploaded. Players need ImgPrev 1.1.0 or newer to preview temporary uploads; Catbox uploads also work for 1.0.

**Settings:** Type `/imgprev settings` to open the settings screen (needs Cloth Config), or open it from Mod Menu. Type `/imgprev` for the current status. Useful commands:

| Command | What it does |
|---|---|
| `/imgprev settings` | Open the settings screen |
| `/imgprev on` / `off` | Turn previews on or off |
| `/imgprev shift on` | Only show previews while holding Shift |
| `/imgprev chatimages on` / `off` / `<lines>` | Show images in chat under their message, and how many lines tall |
| `/imgprev autoconvert on` | Convert links when you send them |
| `/imgprev site <name> on` / `off` | Turn a site's previews on or off |
| `/imgprev colour <gif\|image\|emoji\|sticker\|discord> <colour>` | Set a label colour: a preset such as `gold` or `orange`, or a hex colour like `#FF8800` |
| `/imgprev colour reset` | Put every label colour back to its default |
| `/imgprev scale <25-400>` | Make previews bigger or smaller, as a percentage |
| `/imgprev cache clear` | Free the image cache |
| `/imgprev reload` | Read the settings and saved images from their files again |

**Images in chat:** `/imgprev chatimages on` (or "Show images in chat" in the settings screen) draws images in chat under their message instead of only on hover. They're shrunk to 5 chat lines tall by default (`/imgprev chatimages <2-20>` changes it), animate, fade out with their message, and scroll with chat. Hover one with chat open to see it full size. Up to 4 images show per message. This is off by default because **every image downloads as soon as it appears**, so its site sees your IP address even if you never look. Image space counts toward chat's 100-line history, so less older chat stays scrollable.

**Full-screen viewer:** with chat open, double-click a label or an image in chat to open it full screen. Images load at up to twice your screen's resolution, and once you're zoomed in far enough, pixels are drawn sharp so you can inspect details.

| Control | What it does |
|---|---|
| Scroll wheel | Zoom in or out, towards the cursor |
| `+` / `-` | Zoom in or out, towards the middle of the screen |
| Drag, or the arrow keys | Move around a zoomed-in image |
| Double-click | Zoom in to real size, or back out to the whole image |
| `0` or `R` | Back to the whole image |
| `Space` | Pause or play a GIF; `,` and `.` step back and forward a frame |
| `C` / `O` | Copy the image's link / open it in your browser |
| `Esc` | Back to chat, where you left it |

**Klipy page links** (`klipy.com/gifs/…`) can't be converted, because Klipy only gives out the GIF's address through an API that needs a key. Right-click the GIF on the page and copy its image address (`static.klipy.com/…`) instead. That works for everyone, with no setup.

## Limits

These are adjustable in the settings screen:

- **Largest download:** 32 MB by default, up to 128 MB.
- **Image memory:** 256 MB by default. Older previews are dropped when this fills up.
- **Preview scale:** 100% by default, 25–400% (`/imgprev scale <percent>`). Makes previews bigger or smaller, small images included.
- **Preview size:** up to 256 GUI pixels by default. Previews are never bigger than half the screen's width or 60% of its height.

## Building from source

```
./gradlew build
```

The jar is written to `build/libs/`. Unit tests run as part of the build, which also compiles the in-game tests. Those need a display and the live sites, so run them separately with `./gradlew runClientGameTest`. Add `-Poffline` to skip the checks that download from the image sites.

That builds for Minecraft 26.2. Add `-Pmc=26.3` to any of these commands to build or test for 26.3 instead. Both jars come from the same source. Each Minecraft version has a file in `versions/` listing its Minecraft, Fabric API, Mod Menu and Cloth Config versions, and CI builds every version listed there and attaches all the jars to each release. To add a Minecraft version, add a file for it.

## Dependencies

| Dependency | Required | Notes |
|---|---|---|
| Minecraft 26.2 or 26.3 | yes | Each has its own jar |
| Fabric Loader 0.19.3+ | yes | |
| Fabric API 0.161.0+26.2 or 0.166.2+26.3, or newer | yes | |
| Java 25 | yes | |
| Mod Menu 20.0.3 (26.2) or 21.0.1 (26.3) | no | Opens the settings screen from the Mods list |
| Cloth Config 26.2.155 (26.2) or 26.3.159 (26.3) | no | Needed for the settings screen |
| TwelveMonkeys ImageIO 3.15.3 | bundled | WebP support, included in the jar (BSD-3, see `META-INF/licenses`) |

## Contact

Author: **ElongateArms**. Get in touch on Discord: **ElongateArms**.

Bug reports and feature requests are welcome on the [issue tracker](https://github.com/CJWM-Dev/imgprev/issues).

## License

All rights reserved. The bundled TwelveMonkeys library is under its own BSD-3 license.
